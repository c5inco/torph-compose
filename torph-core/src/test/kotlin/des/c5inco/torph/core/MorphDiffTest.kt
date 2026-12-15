package des.c5inco.torph.core

import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Port of upstream torph 0.2.0's `diff.test.ts`, `unique-ids.test.ts`, and `lcs.test.ts`,
 * plus Kotlin/Android-specific tests for contextual shaping, offsets, size caps, and invariants.
 */
class MorphDiffTest {
    private val en: Locale = Locale.ENGLISH

    private fun seg(text: String, plugins: List<MorphCutter> = listOf(NumbersCutter)): List<MorphSegment> =
        segmentMorph(text, en, SimpleSegmenter, plugins)

    private fun diff(
        old: List<MorphSegment>,
        newText: String,
        plugins: List<MorphCutter> = listOf(NumbersCutter),
        cursorIndex: Int? = null,
    ): MorphDiffResult = diffMorph(old, newText, en, SimpleSegmenter, plugins, cursorIndex)

    private fun ids(segments: List<MorphSegment>): List<String> = segments.map { it.id }

    private fun texts(segments: List<MorphSegment>): List<String> = segments.map { it.text }

    @Test
    fun `localized numbers keep grouping and align fractions from the decimal point`() {
        for ((tag, from, to) in listOf(
            Triple("ar-EG", "\u061C-١٬٢٣٤٫٥", "\u061C-١٬٢٨٤٫٥٥"),
            Triple("de-CH", "−1’234.5", "−1’284.55"),
            Triple("ru-RU", "−1\u00A0234,5", "−1\u00A0284,55"),
        )) {
            val locale = Locale.forLanguageTag(tag)
            val old = segmentMorph(from, locale)
            val next = diffMorph(old, to, locale).segments
            assertEquals(to, next.joinToString("") { it.text })
            assertEquals(listOf("digit", "symbol", "digit", "digit", "digit", "symbol", "digit", "digit"),
                next.takeLast(8).map { it.kind }, tag)
            val positions = ids(old.takeLast(7))
            assertEquals(listOf(0, 1, 2, -1, 4, 5, 6, -1), next.takeLast(8).map { positions.indexOf(it.id) }, tag)
        }
    }

    @Test
    fun `supplementary decimal digits keep UTF16 offsets and units alignment`() {
        val old = seg("𝟑𝟑")
        val next = diff(old, "𝟑𝟑𝟑").segments
        assertEquals(listOf(0, 2, 4), next.map { it.index })
        assertEquals(listOf(2, 4, 6), next.map { it.end })
        assertTrue(next.all { it.kind == "digit" })
        assertEquals(ids(old), ids(next.drop(1)))
        assertEquals(1.0, NumbersCutter.affinity("𝟑", "١٬٢٣٤٫٥"))
    }

    @Test
    fun `localized labels dates and nondecimal numerals stay outside the numbers cutter`() {
        for (word in listOf("v١٫٢", "١٢kg", "٢٠٢٤-٠١-٠١", "𝟑/𝟒", "²", "①", "١\u0301")) {
            val next = diffMorph(emptyList(), word, Locale.forLanguageTag("ar-EG")).segments
            assertTrue(next.none { it.kind == "digit" || it.kind == "symbol" }, word)
        }
    }

    private fun render(segments: List<MorphSegment>): String =
        segments.joinToString("") { it.text }.replace('\u00A0', ' ')

    private fun duplicateIds(segments: List<MorphSegment>): List<String> {
        val counts = LinkedHashMap<String, Int>()
        for (s in segments) counts[s.id] = (counts[s.id] ?: 0) + 1
        return counts.filterValues { it > 1 }.keys.toList()
    }

    private fun idAt(segments: List<MorphSegment>, needle: String): String? {
        val text = render(segments)
        val target = text.indexOf(needle)
        if (target < 0) return null
        var offset = 0
        for (s in segments) {
            val end = offset + s.text.length
            if (offset <= target && target < end) return s.id
            offset = end
        }
        return null
    }

    private fun assertDiffInvariants(old: List<MorphSegment>, newText: String, result: MorphDiffResult) {
        assertEquals(newText, result.segments.joinToString("") { it.text }, "exact reconstruction")
        assertEquals(emptyList(), duplicateIds(result.segments), "unique new IDs")

        var offset = 0
        for (s in result.segments) {
            assertEquals(offset, s.index, "contiguous offset for ${s.text}")
            assertEquals(s.text, newText.substring(s.index, s.end), "substring matches offset")
            offset = s.end
        }
        assertEquals(newText.length, offset)

        // Check splits expand their old segment contiguously.
        val oldById = old.associateBy { it.id }
        for ((oldId, parts) in result.splits) {
            val orig = oldById[oldId]
            assertNotNull(orig, "split key $oldId must exist in old")
            assertEquals(orig.text, parts.joinToString("") { it.text })
            var splitOffset = orig.index
            for (p in parts) {
                assertEquals(splitOffset, p.index)
                splitOffset = p.end
            }
            assertEquals(orig.end, splitOffset)
        }

        val effectiveOld = old.flatMap { result.splits[it.id] ?: listOf(it) }
        assertEquals(emptyList(), duplicateIds(effectiveOld), "unique effectiveOld IDs")

        // Partition invariants.
        assertEquals(result.segments.size, result.persist.size + result.enter.size)
        assertEquals(effectiveOld.size, result.persist.size + result.exit.size)
        assertTrue(result.persist.all { it.old.id == it.new.id })
        assertTrue(result.persist.all { it.was == (if (it.old.text != it.new.text) it.old.text else null) })

        val rebuiltNew = (result.persist.map { it.new } + result.enter).sortedBy { it.index }
        assertEquals(result.segments, rebuiltNew)

        val rebuiltOld = (result.persist.map { it.old } + result.exit).sortedBy { it.index }
        assertEquals(effectiveOld, rebuiltOld)

        // replaces / replacedBy bijection invariants.
        val enterById = result.enter.associateBy { it.id }
        val exitById = result.exit.associateBy { it.id }
        assertEquals(result.replaces.size, result.replacedBy.size)
        for ((enterId, leaving) in result.replaces) {
            assertTrue(enterId in enterById, "replaces key must be entering")
            assertTrue(leaving.id in exitById, "replaces value must be exiting")
            assertEquals(enterId, result.replacedBy[leaving.id]?.id)
        }
        for ((exitId, arriving) in result.replacedBy) {
            assertTrue(exitId in exitById, "replacedBy key must be exiting")
            assertTrue(arriving.id in enterById, "replacedBy value must be entering")
            assertEquals(exitId, result.replaces[arriving.id]?.id)
        }
    }

    // ── diff.test.ts: exact word matches ──

    @Test
    fun `persists matching words with same IDs`() {
        val old = seg("Transaction Safe")
        val r = diff(old, "Transaction Safe")
        assertTrue(r.splits.isEmpty())
        assertTrue(r.isEmpty)
        assertEquals(old.find { it.text == "Transaction" }?.id, r.segments.find { it.text == "Transaction" }?.id)
        assertDiffInvariants(old, "Transaction Safe", r)
    }

    @Test
    fun `handles word reordering Transaction Safe to Processing Transaction`() {
        val old = seg("Transaction Safe")
        val r = diff(old, "Processing Transaction")
        assertTrue(r.splits.isEmpty())
        assertEquals(old.find { it.text == "Transaction" }?.id, r.segments.find { it.text == "Transaction" }?.id)
        assertEquals("Processing", r.segments.find { it.text == "Processing" }?.id)
        assertNull(r.segments.find { it.text == "Safe" })
        assertDiffInvariants(old, "Processing Transaction", r)
    }

    @Test
    fun `handles reverse Processing Transaction to Transaction Safe`() {
        val old = seg("Processing Transaction")
        val r = diff(old, "Transaction Safe")
        assertTrue(r.splits.isEmpty())
        assertEquals(old.find { it.text == "Transaction" }?.id, r.segments.find { it.text == "Transaction" }?.id)
        assertNotNull(r.segments.find { it.text == "Safe" })
        assertNull(r.segments.find { it.text == "Processing" })
        assertDiffInvariants(old, "Transaction Safe", r)
    }

    // ── diff.test.ts: multi-cycle stability ──

    @Test
    fun `multi-cycle stability Transaction Safe and Processing Transaction across 4 cycles`() {
        var prev = seg("Processing Transaction")
        val txnId = prev.find { it.text == "Transaction" }!!.id

        val targets = listOf(
            "Transaction Safe",
            "Processing Transaction",
            "Transaction Safe",
            "Processing Transaction",
        )
        val cycles = targets.map { target ->
            val r = diff(prev, target)
            assertEquals(txnId, r.segments.find { it.text == "Transaction" }?.id)
            assertDiffInvariants(prev, target, r)
            prev = r.segments
            r
        }
        assertEquals(ids(cycles[0].segments), ids(cycles[2].segments))
        assertEquals(ids(cycles[1].segments), ids(cycles[3].segments))
    }

    @Test
    fun `space IDs do not persist between different texts with different offsets`() {
        val old = seg("Transaction Safe")
        val r = diff(old, "Processing Transaction")
        val oldSpaceIds = old.filter { it.text == " " }.map { it.id }.toSet()
        val newSpaceIds = r.segments.filter { it.text == " " }.map { it.id }
        for (newId in newSpaceIds) {
            assertFalse(newId in oldSpaceIds)
        }
    }

    // ── diff.test.ts: character morphing ──

    @Test
    fun `npm to pnpm splits word into chars and morphs`() {
        val old = seg("npm i torph")
        val r = diff(old, "pnpm add torph")

        assertTrue("npm" in r.splits)
        val charSegs = r.splits["npm"]!!
        assertEquals(listOf("n", "p", "m"), texts(charSegs))

        val pnpmChars = r.segments.filter { it.text != " " && it.text.length == 1 }
        assertEquals(listOf("p", "n", "p", "m"), texts(pnpmChars))
        assertNotNull(pnpmChars.find { it.text == "n" && it.id == charSegs[0].id })
        assertEquals("torph", r.segments.find { it.text == "torph" }?.id)
        assertNotNull(r.segments.find { it.text == "add" })
        assertDiffInvariants(old, "pnpm add torph", r)
    }

    @Test
    fun `pnpm to npm reverse morph`() {
        val old = seg("pnpm i torph")
        val r = diff(old, "npm i torph")

        assertTrue("pnpm" in r.splits)
        val morphedChars = r.segments.filter { it.text.length == 1 && it.id.startsWith("pnpm:") }
        assertEquals(listOf("n", "p", "m"), texts(morphedChars))
        assertNotNull(r.segments.find { it.text == "i" && it.id == "i" })
        // Only the leading 'p' exits from the split word, not the whole word "pnpm".
        assertEquals(listOf("p"), r.exit.filter { it.id.startsWith("pnpm:") }.map { it.text })
        assertDiffInvariants(old, "npm i torph", r)
    }

    @Test
    fun `does not morph dissimilar words`() {
        val old = seg("cat and dog")
        val r = diff(old, "fish and bird")
        assertTrue(r.splits.isEmpty())
        assertEquals("and", r.segments.find { it.text == "and" }?.id)
        assertNotNull(r.segments.find { it.text == "fish" })
        assertNotNull(r.segments.find { it.text == "bird" })
        assertDiffInvariants(old, "fish and bird", r)
    }

    @Test
    fun `multi-cycle morph npm to pnpm to npm`() {
        val initial = seg("npm i torph")
        val r1 = diff(initial, "pnpm i torph")
        assertTrue("npm" in r1.splits)
        assertDiffInvariants(initial, "pnpm i torph", r1)

        val r2 = diff(r1.segments, "npm i torph")
        val morphedChars = r2.segments.filter { it.text.length == 1 && it.text != " " && it.id != "i" }
        assertEquals(listOf("n", "p", "m"), texts(morphedChars))
        assertNotNull(r2.segments.find { it.text == "i" })
        assertNotNull(r2.segments.find { it.text == "torph" })
        assertDiffInvariants(r1.segments, "npm i torph", r2)
    }

    // ── diff.test.ts: granularity transitions ──

    @Test
    fun `persists chars when going from single word to multi word`() {
        val old = seg("hello")
        val r = diff(old, "hello world")
        assertTrue(r.splits.isEmpty())
        val newCharIds = r.segments.filter { it.text != " " && it.text.length == 1 }.map { it.id }.toSet()
        for (id in old.map { it.id }) assertTrue(id in newCharIds)
        assertNotNull(r.segments.find { it.text == "world" })
        assertDiffInvariants(old, "hello world", r)
    }

    @Test
    fun `persists word when going from multi word to single word, then splits fresh single words into letters`() {
        val old = seg("hello world")
        val r = diff(old, "hello")
        assertEquals(old.find { it.text == "hello" }?.id, r.segments.find { it.text == "hello" }?.id)
        assertNull(r.segments.find { it.text == "world" })
        assertDiffInvariants(old, "hello", r)

        // Identical text stays an empty diff.
        val rSame = diff(r.segments, "hello")
        assertTrue(rSame.isEmpty)
        assertEquals(r.segments.single().id, rSame.segments.single().id)

        // A fresh plain single word after that arrives as letters, matching segmentMorph and upstream.
        val rFresh = diff(r.segments, "Done")
        assertEquals(listOf("D", "o", "n", "e"), texts(rFresh.segments))
        assertDiffInvariants(r.segments, "Done", rFresh)
    }

    @Test
    fun `a single word replacing a single word is cut afresh, keeping only text-derived IDs`() {
        val letters = object : MorphCutter {
            override val name: String = "letters-only"
            override val letters: Boolean = true
        }
        // Each chain's persisted text, from upstream 0.2.0's diffSegments with its classic plugin
        // and with a letters plugin (as dissolve() sets).
        fun persisted(plugins: List<MorphCutter>, vararg values: String): List<String> {
            var segments = seg(values[0], plugins)
            return values.drop(1).map { next ->
                val r = diff(segments, next, plugins)
                assertDiffInvariants(segments, next, r)
                // A fresh box never takes an old ID unless it spells the same text.
                val old = segments.associateBy { it.id }
                for (s in r.segments) old[s.id]?.let { assertEquals(it.text, s.text) }
                segments = r.segments
                r.persist.joinToString("") { it.new.text }
            }
        }
        // Minted letter IDs: nothing of "Reconnecting" slides into "Connected".
        assertEquals(listOf("", ""), persisted(listOf(letters), "Signal lost", "Reconnecting", "Connected"))
        assertEquals(listOf("", ""), persisted(listOf(NumbersCutter), "Signal lost", "Reconnecting", "Connected"))
        // A whole word is not split to match the next one.
        assertEquals(listOf("hello", ""), persisted(listOf(NumbersCutter), "hello world", "hello", "help"))
        assertEquals(listOf("hello", "hel"), persisted(listOf(letters), "hello world", "hello", "help"))
        // Text-derived IDs persist; minted ones beside them are held.
        assertEquals(listOf("car", "car"), persisted(listOf(letters), "cart now", "card", "cars"))
        assertEquals(listOf("a", "a"), persisted(listOf(NumbersCutter), "a b", "ab", "abc"))
    }

    @Test
    fun `single-word grapheme diffs persist shared character IDs`() {
        fun assertPersistedChars(from: String, to: String, expectedPersisted: List<String>) {
            val old = seg(from)
            val r = diff(old, to)
            assertEquals(expectedPersisted, r.persist.map { it.new.text })
            assertDiffInvariants(old, to, r)
        }
        assertPersistedChars("cart", "card", listOf("c", "a", "r"))
        assertPersistedChars("Hello", "Help", listOf("H", "e", "l"))
        assertPersistedChars("café", "cafe", listOf("c", "a", "f"))
        assertPersistedChars(
            "abcdefghijklmnop",
            "abcmnopqrstuvwx",
            listOf("a", "b", "c", "m", "n", "o", "p"),
        )
    }

    @Test
    fun `uses segmentMorph when both old and new are single words`() {
        val old = seg("hello")
        val r = diff(old, "world")
        assertTrue(r.splits.isEmpty())
        assertTrue(r.segments.isNotEmpty())
        assertDiffInvariants(old, "world", r)
    }

    @Test
    fun `uses segmentMorph when old segments are empty`() {
        val r = diff(emptyList(), "hello world")
        assertTrue(r.splits.isEmpty())
        assertTrue(r.segments.isNotEmpty())
        assertDiffInvariants(emptyList(), "hello world", r)
    }

    // ── diff.test.ts: word reordering & repeated words ──

    @Test
    fun `persists both words when swapped and reports non-empty diff`() {
        val old = seg("hello world")
        val r = diff(old, "world hello")
        assertTrue(r.splits.isEmpty())
        assertEquals(old.find { it.text == "hello" }?.id, r.segments.find { it.text == "hello" }?.id)
        assertEquals(old.find { it.text == "world" }?.id, r.segments.find { it.text == "world" }?.id)
        assertFalse(r.isEmpty, "reordered words changed offsets even with no enter/exit")
        assertDiffInvariants(old, "world hello", r)
    }

    @Test
    fun `keeps a repeated word identity on the first occurrence`() {
        val old = seg("hello world")
        val r = diff(old, "hello there hello")
        val oldHello = old.find { it.text == "hello" }!!
        val hellos = r.segments.filter { it.text == "hello" }
        assertEquals(2, hellos.size)
        assertEquals(oldHello.id, hellos[0].id)
        assertNotEquals(oldHello.id, hellos[1].id)
    }

    @Test
    fun `matches the import line to the import line not a later usage`() {
        val old = seg("import { TextMorph } from 'torph'\n\nconst m = new TextMorph({});")
        val next = "import { TextMorph } from 'torph/vue'\n\n<script setup>\n  import { TextMorph } from 'torph/vue';\n</script>"
        val r = diff(old, next)
        val oldImport = old.find { it.text == "TextMorph" }!!
        assertEquals("TextMorph", oldImport.id)
        assertEquals(oldImport.id, idAt(r.segments, "TextMorph"))
        assertDiffInvariants(old, next, r)
    }

    // ── diff.test.ts: separators at edges ──

    @Test
    fun `a plain separator keeps the id but not the previous cutter's kind`() {
        val cutter = object : MorphCutter {
            override val name = "tagged"
            override fun whole(value: String, context: WholeContext) = listOf(
                MorphSegment("a", "a"), MorphSegment("gap", " ", kind = "custom"), MorphSegment("b", "b"),
            )
        }
        val old = seg("a b", listOf(cutter))
        val space = diff(old, "a c").segments.single { it.text == " " }
        assertEquals(old[1].copy(kind = null), space)
        val recut = diffMorph(old, "a c", en, SimpleSegmenter, emptyList(), recut = true)
        val gap = recut.persist.single { it.old.id == "gap" }
        assertEquals("custom", gap.old.kind)
        assertEquals("gap", gap.new.id)
        assertNull(gap.new.kind)
    }

    @Test fun `whole observes both namespace reads before explicit and derived ids`() {
        for (derived in listOf(false, true)) {
            val calls = mutableListOf<String>()
            val cutter = object : MorphCutter {
                override val name: String get() { calls.add("name"); return "test" }
                override fun whole(value: String, context: WholeContext): List<MorphSegment> {
                    calls.add("whole")
                    return listOf(MorphSegment(if (derived) context.id("slot") else "explicit", value))
                }
            }
            seg("a", listOf(cutter))
            assertEquals(listOf("name", "name", "whole"), calls)
        }
    }

    @Test
    fun `preserves leading and trailing separators and allocates unique IDs`() {
        val edgeCases = listOf(
            "\nHello world",
            " Hello world",
            "Hello world\n",
            "Hello world ",
            "\n\nHello world",
            "Hello world\n\n",
            "\n  Hello world  \n",
            "   ",
        )
        val old = seg("Hello world")
        for (value in edgeCases) {
            val r = diff(old, value)
            assertEquals(render(seg(value)), render(r.segments), "rendered mismatch for \"$value\"")
            assertEquals(emptyList(), duplicateIds(r.segments), "duplicate IDs for \"$value\"")
            assertDiffInvariants(old, value, r)
        }
    }

    @Test
    fun `keeps a trailing newline stable across repeated morphs`() {
        var current = seg("a\nb\n")
        for (next in listOf("a\nc\n", "a\nd\n", "a\nb\n")) {
            val r = diff(current, next)
            assertEquals(next, render(r.segments))
            assertDiffInvariants(current, next, r)
            current = r.segments
        }
    }

    // ── diff.test.ts: large values & size caps ──

    private fun manyWords(n: Int, salt: String): String =
        (0 until n).joinToString(" ") { "${salt}${it}word" }

    @Test
    fun `large values handle MAX_MORPH_PAIRINGS skip, MAX_LCS_CELLS bail, and mostly-persisting text`() {
        // Past MAX_MORPH_PAIRINGS (200 * 200 = 40,000 > 2,500).
        val old200 = seg(manyWords(200, "a"))
        val next200 = manyWords(200, "b")
        val r200 = diff(old200, next200)
        assertEquals(next200, render(r200.segments))
        assertEquals(emptyList(), duplicateIds(r200.segments))
        assertDiffInvariants(old200, next200, r200)

        // Past MAX_LCS_CELLS (1,050 * 1,050 = 1,102,500 > 1,000,000).
        val old1050 = seg(manyWords(1050, "a"))
        val next1050 = manyWords(1050, "b")
        val r1050 = diff(old1050, next1050)
        assertEquals(next1050, render(r1050.segments))
        assertEquals(emptyList(), duplicateIds(r1050.segments))
        assertDiffInvariants(old1050, next1050, r1050)

        // Large value that mostly persists keeps word matching.
        val base = manyWords(200, "a")
        val oldBase = seg(base)
        val rBase = diff(oldBase, "$base extra")
        val oldFirst = oldBase.find { it.text == "a0word" }!!
        assertEquals(oldFirst.id, idAt(rBase.segments, "a0word"))
    }

    // ── unique-ids.test.ts ──

    private val vanilla = """
import { TextMorph } from 'torph'

const textmorph = new TextMorph({
  element: document.getElementById('morph'),
  // options
});

textmorph.update('Hello world');
    """.trimIndent()

    private val react = """
import { TextMorph } from 'torph/react'

<TextMorph>Hello world</TextMorph>
    """.trimIndent()

    private val vue = """
import { TextMorph } from 'torph/vue'

<template>
  <TextMorph :text="Hello world" />
</template>

<script setup>
  import { TextMorph } from "torph/vue";
</script>
    """.trimIndent()

    private val svelte = """
import { TextMorph } from 'torph/svelte'

<TextMorph text="Hello world"/>
    """.trimIndent()

    @Test
    fun `segmentMorph produces unique IDs across multiline code examples and duplicate lines`() {
        for ((name, text) in mapOf("vanilla" to vanilla, "react" to react, "vue" to vue, "svelte" to svelte)) {
            assertEquals(emptyList(), duplicateIds(seg(text)), "duplicate IDs in $name")
        }
        assertEquals(emptyList(), duplicateIds(seg("hello world\nhello world")))
        assertEquals(emptyList(), duplicateIds(seg("a b\nc d")))
    }

    @Test
    fun `diffMorph keeps IDs unique across pairwise, chained, and recut code transitions`() {
        val examples = mapOf("vanilla" to vanilla, "react" to react, "vue" to vue, "svelte" to svelte)
        val pairs = listOf(
            "vanilla" to "vue",
            "vue" to "vanilla",
            "react" to "vue",
            "vue" to "svelte",
            "svelte" to "vanilla",
            "vanilla" to "react",
        )
        for ((from, to) in pairs) {
            val old = seg(examples[from]!!)
            val r = diff(old, examples[to]!!)
            assertEquals(emptyList(), duplicateIds(r.segments), "$from -> $to")
            assertEquals(examples[to]!!, render(r.segments))
            assertDiffInvariants(old, examples[to]!!, r)
        }

        // Does not steal an ID inherited by a later segment.
        val oldImport = seg("import a\n\nb")
        val rImport = diff(oldImport, "import a\n\nimport b")
        assertEquals(emptyList(), duplicateIds(rImport.segments))
        assertEquals("import a\n\nimport b", render(rImport.segments))

        // Chained without settling across 3 cycles.
        val order = listOf("react", "vanilla", "vue", "svelte")
        var current = seg(examples["react"]!!)
        repeat(3) {
            for (name in order) {
                val r = diff(current, examples[name]!!)
                assertEquals(emptyList(), duplicateIds(r.segments))
                assertEquals(examples[name]!!, render(r.segments))
                assertDiffInvariants(current, examples[name]!!, r)
                current = r.segments
            }
        }

        // Does not cut a word into letters an earlier cut of it left behind.
        val recutOrder = listOf("react", "vanilla", "svelte", "vanilla", "vue", "vanilla", "svelte", "vanilla", "svelte")
        var recut = seg(examples["react"]!!)
        for (name in recutOrder) {
            val r = diff(recut, examples[name]!!)
            assertEquals(emptyList(), duplicateIds(r.segments))
            assertDiffInvariants(recut, examples[name]!!, r)
            recut = r.segments
        }
    }

    // ── lcs.test.ts ──

    private fun longestLength(a: List<String>, b: List<String>): Int {
        var longest = 0
        for (mask in 0 until (1 shl a.size)) {
            var cursor = 0
            var length = 0
            for (i in a.indices) {
                if ((mask and (1 shl i)) == 0) continue
                var found = -1
                for (j in cursor until b.size) {
                    if (b[j] == a[i]) {
                        found = j
                        break
                    }
                }
                if (found < 0) {
                    length = -1
                    break
                }
                cursor = found + 1
                length++
            }
            if (length > longest) longest = length
        }
        return longest
    }

    @Test
    fun `lcsIndices preserves forward tie breaking and matches exhaustive optimal length`() {
        run {
            val (ai, bi) = lcsIndices(listOf("a"), listOf("a", "a"))
            assertContentEquals(intArrayOf(0), ai)
            assertContentEquals(intArrayOf(0), bi)
        }
        run {
            val (ai, bi) = lcsIndices(listOf("a", "b"), listOf("b", "a"))
            assertContentEquals(intArrayOf(1), ai)
            assertContentEquals(intArrayOf(0), bi)
        }
        run {
            val (ai, bi) = lcsIndices(listOf("a", "a", "b"), listOf("a", "b", "a"))
            assertContentEquals(intArrayOf(0, 2), ai)
            assertContentEquals(intArrayOf(0, 1), bi)
        }
        assertEquals(0, lcsIndices(emptyList(), listOf("a")).first.size)
        assertEquals(0, lcsIndices(listOf("a"), emptyList()).first.size)
        run {
            val (ai, bi) = lcsIndices(listOf("a", "b"), listOf("a", "b", "c"))
            assertContentEquals(intArrayOf(0, 1), ai)
            assertContentEquals(intArrayOf(0, 1), bi)
        }
        run {
            val (ai, bi) = lcsIndices(listOf("a", "b"), listOf("a", "b"))
            assertContentEquals(intArrayOf(0, 1), ai)
            assertContentEquals(intArrayOf(0, 1), bi)
        }

        val rnd = Random(1729)
        repeat(400) {
            val a = List(rnd.nextInt(9)) { rnd.nextInt(3).toString() }
            val b = List(rnd.nextInt(9)) { rnd.nextInt(3).toString() }
            val (ai, bi) = lcsIndices(a, b)
            assertEquals(longestLength(a, b), ai.size)
            assertEquals(ai.map { a[it] }, bi.map { b[it] })
            assertTrue((1 until ai.size).all { ai[it] > ai[it - 1] })
            assertTrue((1 until bi.size).all { bi[it] > bi[it - 1] })
        }
    }

    // ── Contextual shaping (deliberate Android/Compose requirement beyond upstream) ──

    @Test
    fun `words in shaping-sensitive scripts stay whole on single words, under letters, and during morphs`() {
        // Deliberate difference from upstream: upstream splits single words and letters=true text
        // into graphemes for all scripts. Here contextual shaping scripts stay whole per word.
        assertEquals(listOf("مرحبا"), texts(seg("مرحبا")))
        assertEquals(listOf("שלום"), texts(seg("שלום")))
        assertEquals(listOf("नमस्ते"), texts(seg("नमस्ते")))
        assertEquals(listOf("สวัสดี"), texts(seg("สวัสดี")))

        val lettersPlugin = object : MorphCutter {
            override val name: String = "letters-only"
            override val letters: Boolean = true
        }
        assertEquals(
            listOf("مرحبا", " ", "بالعالم"),
            texts(seg("مرحبا بالعالم", plugins = listOf(lettersPlugin))),
        )
        assertEquals(
            listOf("H", "e", "l", "l", "o", " ", "مرحبا"),
            texts(seg("Hello مرحبا", plugins = listOf(lettersPlugin))),
        )

        // Fresh Arabic word entering under letters=true also stays whole.
        val oldHello = seg("Hello", plugins = listOf(lettersPlugin))
        val addedArabic = diff(oldHello, "Hello مرحبا", plugins = listOf(lettersPlugin))
        assertEquals(listOf("H", "e", "l", "l", "o", " ", "مرحبا"), texts(addedArabic.segments))
        assertDiffInvariants(oldHello, "Hello مرحبا", addedArabic)

        // Similar Arabic words in a sentence must NOT char-morph (no split into isolated letters).
        val oldArabic = seg("مرحبا بالعالم")
        val morphedArabic = diff(oldArabic, "مرحبان بالعالم")
        assertTrue(morphedArabic.splits.isEmpty(), "Arabic word must not be split for char morph")
        assertEquals(listOf("مرحبان", " ", "بالعالم"), texts(morphedArabic.segments))
        assertEquals(
            oldArabic.find { it.text == "بالعالم" }?.id,
            morphedArabic.segments.find { it.text == "بالعالم" }?.id,
        )
        assertDiffInvariants(oldArabic, "مرحبان بالعالم", morphedArabic)
    }

    // ── Property / fuzz invariants ──

    @Test
    fun `random strings preserve all diff invariants across plugin modes`() {
        val rnd = Random(42)
        val alphabet = "abAB 1290,.$\n"
        val lettersPlugin = object : MorphCutter {
            override val name: String = "letters"
            override val letters: Boolean = true
        }
        val nearPlugin = object : MorphCutter {
            override val name: String = "near"
            override val maxShift: Int = 2
        }
        val caselessPlugin = object : MorphCutter {
            override val name: String = "caseless"
            override val fold: (String) -> String = { it.lowercase() }
            override fun affinity(from: String, to: String): Double? =
                if (from.equals(to, ignoreCase = true)) 1.0 else NumbersCutter.affinity(from, to)
        }
        val configs = listOf(
            listOf(NumbersCutter),
            emptyList(),
            listOf(lettersPlugin, NumbersCutter),
            listOf(nearPlugin, NumbersCutter),
            listOf(caselessPlugin, NumbersCutter),
        )

        for (plugins in configs) {
            repeat(150) {
                val a = (0 until rnd.nextInt(0, 16)).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
                val b = (0 until rnd.nextInt(0, 16)).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
                val o = seg(a, plugins)
                val r1 = diff(o, b, plugins)
                assertDiffInvariants(o, b, r1)
                val r2 = diff(r1.segments, a, plugins)
                assertDiffInvariants(r1.segments, a, r2)
            }
        }
    }

    @Test
    fun `single-word fast path does not misfire on NBSP separators or multi-grapheme whole-word IDs`() {
        // 1. NBSP-separated multi-word newText must not invoke claim on the combined string or bypass claiming.
        val claimedWords = mutableListOf<String>()
        val tagPlugin = object : MorphCutter {
            override val name: String = "tag"
            override fun claim(word: String, context: ClaimContext): Boolean {
                claimedWords.add(word)
                return word.startsWith("#")
            }
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> =
                listOf(MorphSegment(id = context.id(word), text = word, index = 0, kind = "tag"))
        }
        val oldHello = seg("hello", listOf(tagPlugin))
        claimedWords.clear()
        val toNbspTag = diff(oldHello, "hello\u00A0#tag", listOf(tagPlugin))
        assertTrue(claimedWords.none { "\u00A0" in it }, "claim must receive single words, got $claimedWords")
        assertTrue(toNbspTag.segments.any { it.text == "#tag" && it.kind == "tag" }, "tag plugin must claim #tag")
        assertDiffInvariants(oldHello, "hello\u00A0#tag", toNbspTag)

        // 2. Whole word preserved across NBSP separator ("hello world" -> "hello" -> "hello\u00A0world").
        val w1 = seg("hello world")
        val w2 = diff(w1, "hello")
        val w3 = diff(w2.segments, "hello\u00A0world")
        assertEquals(w2.segments.single { it.text == "hello" }.id, w3.segments.first { it.text == "hello" }.id)
        assertDiffInvariants(w2.segments, "hello\u00A0world", w3)

        // 3. Same-offset NBSP keeps its separator ID instead of churning ("a\u00A0" -> "b\u00A0").
        val aNbsp = seg("a\u00A0", emptyList())
        val bNbsp = diff(aNbsp, "b\u00A0", emptyList())
        assertEquals(aNbsp.last().id, bNbsp.segments.last().id)
        assertTrue(bNbsp.persist.any { it.new.text == "\u00A0" && it.old.id == it.new.id })
        assertDiffInvariants(aNbsp, "b\u00A0", bNbsp)

        // 4. Multi-grapheme whole-word ID ("a-1") must never be persisted as a single letter ("a") without NumbersCutter.
        val wholeWordSegmenter = object : Segmenter by SimpleSegmenter {
            override fun words(text: String, locale: Locale): List<IntRange> =
                if (text.isEmpty()) emptyList() else listOf(0 until text.length)
        }
        val s1 = segmentMorph("foo a-1", en, wholeWordSegmenter, emptyList())
        val s2 = diffMorph(s1, "a-1", en, wholeWordSegmenter, emptyList())
        val wordId = s2.segments.single().id
        assertEquals("a-1", wordId)
        val s3 = diffMorph(s2.segments, "aa", en, wholeWordSegmenter, emptyList())
        assertTrue(s3.persist.isEmpty(), "whole word 'a-1' must not persist as letter 'a': ${s3.persist}")
        assertTrue(s3.segments.none { it.id == wordId }, "fresh 'aa' must not reuse held whole-word ID 'a-1': ${s3.segments}")
        assertDiffInvariants(s2.segments, "aa", s3)
    }
}
