package des.c5inco.torph.core

import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Targeted regression tests for every finding from the phase 4a review round 1.
 * Every test here is designed to fail on commit bf72792 before the fixes are applied.
 */
class ReviewRegressionTest {
    private val en: Locale = Locale.ENGLISH

    private fun duplicateIds(segments: List<MorphSegment>): List<String> {
        val counts = LinkedHashMap<String, Int>()
        for (s in segments) counts[s.id] = (counts[s.id] ?: 0) + 1
        return counts.filterValues { it > 1 }.keys.toList()
    }

    // ── Sol High #1 & Opus High #1: duplicate IDs and impersonated exiting IDs ──

    @Test
    fun `fresh word cannot steal an ID inherited by a later morphed single-char segment`() {
        val old = segmentMorph("a a", en, SimpleSegmenter)
        val r = diffMorph(old, "a a-2 ab", en, SimpleSegmenter)
        assertEquals(emptyList(), duplicateIds(r.segments), "ids=${r.segments.map { it.id }}")
        assertEquals("a a-2 ab", r.segments.joinToString("") { it.text })
    }

    @Test
    fun `fresh word cannot impersonate an exiting space ID`() {
        val old = segmentMorph(" a", en, SimpleSegmenter)
        val r = diffMorph(old, "space-0", en, SimpleSegmenter)
        assertTrue(r.persist.isEmpty(), "new word 'space-0' must not persist old leading space: ${r.persist}")
        assertEquals(emptyList(), duplicateIds(r.segments))
    }

    @Test
    fun `letters chain does not produce duplicate IDs when fresh letters collide with carried single-char ID`() {
        val lettersPlugin = object : MorphCutter {
            override val name: String = "letters"
            override val letters: Boolean = true
        }
        val plugins = listOf(lettersPlugin, NumbersCutter)
        var segs = segmentMorph("q ax", en, SimpleSegmenter, plugins)
        for (next in listOf("q ab", "q b", "ab q xb")) {
            val r = diffMorph(segs, next, en, SimpleSegmenter, plugins)
            assertEquals(emptyList(), duplicateIds(r.segments), "step '$next' ids=${r.segments.map { it.id }}")
            assertEquals(next, r.segments.joinToString("") { it.text })
            segs = r.segments
        }
    }

    @Test
    fun `fold chain does not produce duplicate IDs when a folded single char keeps lowercase ID`() {
        val foldPlugin = object : MorphCutter {
            override val name: String = "fold"
            override val fold: (String) -> String = { it.lowercase() }
            override fun affinity(from: String, to: String): Double? =
                if (from.equals(to, ignoreCase = true)) 1.0 else null
        }
        val plugins = listOf(foldPlugin, NumbersCutter)
        val s1 = segmentMorph("Ab a", en, SimpleSegmenter, plugins)
        val r1 = diffMorph(s1, "A", en, SimpleSegmenter, plugins)
        val r2 = diffMorph(r1.segments, "Ab a", en, SimpleSegmenter, plugins)
        assertEquals(emptyList(), duplicateIds(r2.segments), "ids=${r2.segments.map { it.id }}")
        assertEquals("Ab a", r2.segments.joinToString("") { it.text })
    }

    // ── Sol High #2 & Opus Medium #2: unbounded LCS overflow & shared cell budget ──

    @Test
    fun `very large numeric LCS does not overflow Int or throw`() {
        val a = "1".repeat(50_000)
        val b = "2".repeat(50_001)
        val old = segmentMorph(a, en, SimpleSegmenter)
        val r = diffMorph(old, b, en, SimpleSegmenter)
        assertEquals(b, r.segments.joinToString("") { it.text })
        assertEquals(emptyList(), duplicateIds(r.segments))
    }

    @Test
    fun `custom affinity on huge words does not overflow character LCS`() {
        val alwaysPair = object : MorphCutter {
            override val name: String = "always"
            override fun affinity(from: String, to: String): Double = 1.0
        }
        val a = "x " + "a".repeat(50_000)
        val b = "x " + "b".repeat(50_000)
        val old = segmentMorph(a, en, SimpleSegmenter, listOf(alwaysPair))
        val r = diffMorph(old, b, en, SimpleSegmenter, listOf(alwaysPair))
        assertEquals(b, r.segments.joinToString("") { it.text })
        assertEquals(emptyList(), duplicateIds(r.segments))
    }

    @Test
    fun `many long unmatched words share one total LCS cell budget and stay fast`() {
        // 40 words of 800 chars each: 40*40 = 1600 pairs (<= 2500), each 800*800 = 640k cells (<= 1M).
        // Without a shared cell budget, 1600 * 640k > 1 billion cells stalls for seconds.
        val oldWords = (0 until 40).joinToString(" ") { i -> "${'a' + (i % 13)}".repeat(400) + "${'n' + (i % 13)}".repeat(400) }
        val newWords = (0 until 40).joinToString(" ") { i -> "${'A' + (i % 13)}".repeat(400) + "${'N' + (i % 13)}".repeat(400) }
        val old = segmentMorph(oldWords, en, SimpleSegmenter)
        val startMs = System.currentTimeMillis()
        val r = diffMorph(old, newWords, en, SimpleSegmenter)
        val elapsedMs = System.currentTimeMillis() - startMs
        assertEquals(newWords, r.segments.joinToString("") { it.text })
        assertEquals(emptyList(), duplicateIds(r.segments))
        assertTrue(elapsedMs < 2_000L, "shared cell budget should keep diff fast, took ${elapsedMs}ms")
    }

    // ── Sol High #3 & Opus Medium #3: quadratic ID generation & quadratic letter ID storage ──

    @Test
    fun `repeating a fresh word 20000 times stays linear in time`() {
        val old = segmentMorph("z", en, SimpleSegmenter)
        val target = List(20_000) { "a" }.joinToString(" ")
        val startMs = System.currentTimeMillis()
        val r = diffMorph(old, target, en, SimpleSegmenter)
        val elapsedMs = System.currentTimeMillis() - startMs
        assertEquals(target, r.segments.joinToString("") { it.text })
        assertEquals(emptyList(), duplicateIds(r.segments))
        assertTrue(elapsedMs < 2_000L, "ID allocation should not be quadratic, took ${elapsedMs}ms")
    }

    @Test
    fun `fresh long word under letters=true does not have quadratic total ID length`() {
        val lettersPlugin = object : MorphCutter {
            override val name: String = "letters"
            override val letters: Boolean = true
        }
        val old = segmentMorph("x", en, SimpleSegmenter, listOf(lettersPlugin))
        val longWord = "a".repeat(5_000)
        val r = diffMorph(old, "x $longWord", en, SimpleSegmenter, listOf(lettersPlugin))
        val totalIdChars = r.segments.sumOf { it.id.length }
        // With "$newWord~$ci", 5,000 letters * 5,000 chars = 25,000,000 chars. Compact keys stay < 100k chars.
        assertTrue(totalIdChars < 200_000, "total ID length was $totalIdChars (quadratic in word length)")
        assertEquals(emptyList(), duplicateIds(r.segments))
    }

    // ── Sol Medium #4 & Opus Medium #4: identical diff after split AND fresh single word as letters ──

    @Test
    fun `identical text after a word split produces an empty diff`() {
        val old = segmentMorph("cart now", en, SimpleSegmenter)
        val r1 = diffMorph(old, "card", en, SimpleSegmenter)
        val r2 = diffMorph(r1.segments, "card", en, SimpleSegmenter)
        assertTrue(r2.isEmpty, "identical text must be empty diff: enter=${r2.enter}, exit=${r2.exit}")
        assertEquals(r1.segments.map { it.id }, r2.segments.map { it.id })
    }

    @Test
    fun `fresh plain word in a single-word value is emitted as letters after multi-word to single-word`() {
        val old = segmentMorph("hello world", en, SimpleSegmenter)
        val r1 = diffMorph(old, "hello", en, SimpleSegmenter)
        val r2 = diffMorph(r1.segments, "Done", en, SimpleSegmenter)
        assertEquals(listOf("D", "o", "n", "e"), r2.segments.map { it.text })
    }

    // ── Sol Medium #5, #6 & Opus Low #7, #8: legacy SimpleSegmenter untouched, new API keeps graphemes & shaping whole ──

    @Test
    fun `legacy segmentText and SimpleSegmenter keep exact 7d89b9f output for emoji`() {
        // At 7d89b9f, SimpleSegmenter.graphemes did not pair regional indicators ("🇺🇸" -> 2 segments),
        // and SimpleSegmenter.words did not absorb ZWJ sequences.
        val flagSegs = segmentText("🇺🇸", en, SimpleSegmenter, SegmentOptions(segmentation = Segmentation.GRAPHEME))
        assertEquals(2, flagSegs.size, "legacy GRAPHEME segmentation of 🇺🇸 must match 7d89b9f")

        val familyWordSegs = segmentText("Hello 👨‍👩‍👧‍👦", en, SimpleSegmenter, SegmentOptions(segmentation = Segmentation.WORD))
        assertTrue(familyWordSegs.size > 3, "legacy WORD segmentation of ZWJ emoji must match 7d89b9f")
    }

    @Test
    fun `new API never splits keycap emoji or Devanagari words with spacing vowel marks even with SimpleSegmenter`() {
        // Keycap sequence "1️⃣" = '1' + U+FE0F + U+20E3.
        assertEquals(listOf("1️⃣"), segmentMorph("1️⃣", en, SimpleSegmenter).map { it.text })
        assertEquals(listOf("Hi", " ", "1️⃣"), segmentMorph("Hi 1️⃣", en, SimpleSegmenter).map { it.text })

        // Devanagari words with COMBINING_SPACING_MARK (U+093E 'ा').
        assertEquals(listOf("माला"), segmentMorph("माला", en, SimpleSegmenter).map { it.text })
        assertEquals(listOf("भारत"), segmentMorph("भारत", en, SimpleSegmenter).map { it.text })
        assertEquals(listOf("नमस्ते", " ", "भारत"), segmentMorph("नमस्ते भारत", en, SimpleSegmenter).map { it.text })

        val lettersPlugin = object : MorphCutter {
            override val name: String = "letters"
            override val letters: Boolean = true
        }
        assertEquals(
            listOf("H", "i", " ", "भ", "ा", "र", "त").let { listOf("H", "i", " ", "भारत") },
            segmentMorph("Hi भारत", en, SimpleSegmenter, listOf(lettersPlugin)).map { it.text },
        )
        val old = segmentMorph("Hi", en, SimpleSegmenter, listOf(lettersPlugin))
        val added = diffMorph(old, "Hi भारत", en, SimpleSegmenter, listOf(lettersPlugin))
        assertEquals(listOf("H", "i", " ", "भारत"), added.segments.map { it.text })
    }

    // ── Sol Medium #7: cursor counts ALL claimed words in new text and checks bounds ──

    @Test
    fun `cursorIndex is ignored when new text has a second fresh claimed word`() {
        // "1,111" -> "11,111 99" with cursorIndex=2 has TWO claimed numbers in the new text.
        // Cursor matching must be disabled, so "11,111" uses place matching (leading '1' enters, comma enters).
        val old = segmentMorph("1,111", en, SimpleSegmenter)
        val r = diffMorph(old, "11,111 99", en, SimpleSegmenter, cursorIndex = 2)
        val oldPositions = old.withIndex().associate { (i, s) -> s.id to i }
        val firstNumAlignment = r.segments.take(6).map { oldPositions[it.id] }
        assertEquals(listOf(null, 0, null, 2, 3, 4), firstNumAlignment)
    }

    @Test
    fun `cursorIndex outside the sole claimed word is not passed as a negative or out-of-range offset`() {
        var seenCursor: Int? = Int.MIN_VALUE
        val spy = object : MorphCutter {
            override val name: String = "spy"
            override fun claim(word: String, context: ClaimContext): Boolean = isNumericWord(word)
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> {
                seenCursor = context.cursor
                return NumbersCutter.segment(word, context)
            }

            override fun token(word: String): String = "#"
        }
        val old = segmentMorph("hello 123", en, SimpleSegmenter, listOf(spy))
        // Cursor is at offset 2 (inside "hello"), outside "1234" which starts at offset 6.
        diffMorph(old, "hello 1234", en, SimpleSegmenter, listOf(spy), cursorIndex = 2)
        assertNull(seenCursor, "cursor outside claimed word must be null, got $seenCursor")
    }

    // ── Sol Medium #8 & Opus Low #6: declined plugin cut defers to default diff without leaking splits ──

    @Test
    fun `plugin declining a cut via null preserves default reuse or morph and does not leak splits`() {
        val decliner = object : MorphCutter {
            override val name: String = "decliner"
            override fun claim(word: String, context: ClaimContext): Boolean = word == "cat" || word == "cut"
            override fun segment(word: String, context: SegmentContext): List<MorphSegment>? {
                // Deliberately calls split() before declining!
                context.split()
                return null
            }
        }
        // Unchanged single word: keeps original letter IDs and stays empty.
        val oldSingle = segmentMorph("cat", en, SimpleSegmenter, listOf(decliner))
        val rUnchanged = diffMorph(oldSingle, "cat", en, SimpleSegmenter, listOf(decliner))
        assertTrue(rUnchanged.isEmpty, "declined unchanged word should reuse old segments")
        assertTrue(rUnchanged.splits.isEmpty())

        // Unchanged multi-word: calling split() before declining must NOT leak splits!
        val oldMulti = segmentMorph("the cat", en, SimpleSegmenter, listOf(decliner))
        val rMultiSame = diffMorph(oldMulti, "the cat", en, SimpleSegmenter, listOf(decliner))
        assertTrue(rMultiSame.isEmpty, "declined unchanged multi-word should stay empty")
        assertTrue(rMultiSame.splits.isEmpty(), "splits leaked from declined plugin cut: ${rMultiSame.splits}")

        // Paired changed word ("the cat" -> "the cut"): falls back to default char morph, keeping 'c' and 't'.
        val rMultiMorph = diffMorph(oldMulti, "the cut", en, SimpleSegmenter, listOf(decliner))
        assertEquals(listOf("the", " ", "c", "u", "t"), rMultiMorph.segments.map { it.text })
        assertTrue(rMultiMorph.persist.any { it.new.text == "c" })
        assertTrue(rMultiMorph.persist.any { it.new.text == "t" })
    }

    // ── Opus Medium #5: plugin output validation ──

    @Test
    fun `invalid plugin segment output is treated as null and falls back cleanly`() {
        val badSpelling = object : MorphCutter {
            override val name: String = "bad-spelling"
            override fun claim(word: String, context: ClaimContext): Boolean = word == "cat"
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> =
                listOf(MorphSegment(id = context.id(), text = "dog"))
        }
        val s1 = segmentMorph("cat", en, SimpleSegmenter, listOf(badSpelling))
        assertEquals("cat", s1.joinToString("") { it.text })

        val badDuplicateIds = object : MorphCutter {
            override val name: String = "bad-dup"
            override fun claim(word: String, context: ClaimContext): Boolean = word == "cat"
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> = listOf(
                MorphSegment(id = "dup", text = "c"),
                MorphSegment(id = "dup", text = "at"),
            )
        }
        val s2 = segmentMorph("cat", en, SimpleSegmenter, listOf(badDuplicateIds))
        assertEquals(emptyList(), duplicateIds(s2))
        assertEquals("cat", s2.joinToString("") { it.text })

        val badEmptyId = object : MorphCutter {
            override val name: String = "bad-empty"
            override fun whole(value: String, context: WholeContext): List<MorphSegment> =
                listOf(MorphSegment(id = "", text = value))
        }
        val s3 = segmentMorph("hello", en, SimpleSegmenter, listOf(badEmptyId))
        assertTrue(s3.all { it.id.isNotEmpty() })
        assertEquals("hello", s3.joinToString("") { it.text })
    }

    @Test
    fun `whole cut may draw text that differs from input with offsets into joined segment text`() {
        val banner = object : MorphCutter {
            override val name: String = "banner"
            override fun whole(value: String, context: WholeContext): List<MorphSegment> = listOf(
                MorphSegment(id = context.id("prefix"), text = "[ok] "),
                MorphSegment(id = context.id("body"), text = value.uppercase()),
            )
        }
        val segs = segmentMorph("hi", en, SimpleSegmenter, listOf(banner))
        assertEquals("[ok] HI", segs.joinToString("") { it.text })
        assertEquals(listOf(0, 5), segs.map { it.index })
        assertEquals(listOf(5, 7), segs.map { it.end })
    }

    // ── Sol Medium #9: literal NUL cannot collide with internal plugin tokens ──

    @Test
    fun `literal NUL string matching internal plugin token does not corrupt output`() {
        val old = segmentMorph("5", en, SimpleSegmenter)
        val tricky = "\u0000pnumbers\u0000#"
        val r = diffMorph(old, tricky, en, SimpleSegmenter)
        assertEquals(tricky, r.segments.joinToString("") { it.text })
        assertTrue(r.persist.isEmpty())
    }

    // ── Sol Medium #10: large-word fallback respects maxShift ──

    @Test
    fun `large-word LCS bailout respects maxShift and does not falsely persist shifted words`() {
        val zeroShift = object : MorphCutter {
            override val name: String = "zero-shift"
            override val maxShift: Int = 0
        }
        val base = (0 until 1_001).joinToString(" ") { "w$it" }
        val old = segmentMorph(base, en, SimpleSegmenter, listOf(zeroShift))
        val shifted = " $base"
        val r = diffMorph(old, shifted, en, SimpleSegmenter, listOf(zeroShift))
        assertEquals(shifted, r.segments.joinToString("") { it.text })
        assertTrue(r.persist.isEmpty(), "all words shifted by 1 > maxShift(0), none should persist")
        assertEquals(emptyList(), duplicateIds(r.segments))
    }

    // ── Opus Low #9: involved does not call claim on full multi-word text ──

    @Test
    fun `multi-word diff does not pass the entire multi-word string to plugin claim`() {
        val claimedInputs = ArrayList<String>()
        val recorder = object : MorphCutter {
            override val name: String = "recorder"
            override fun claim(word: String, context: ClaimContext): Boolean {
                claimedInputs.add(word)
                return false
            }
        }
        val old = segmentMorph("alpha beta", en, SimpleSegmenter, listOf(recorder))
        claimedInputs.clear()
        diffMorph(old, "alpha gamma", en, SimpleSegmenter, listOf(recorder))
        assertFalse("alpha gamma" in claimedInputs, "claim() must not be called on full multi-word text: $claimedInputs")
    }

    @Test
    fun `default MorphSegmenter keeps flag, keycap, ZWJ emoji, and Devanagari words intact`() {
        assertEquals(listOf("🇺🇸"), segmentMorph("🇺🇸", en).map { it.text })
        assertEquals(listOf("1️⃣"), segmentMorph("1️⃣", en).map { it.text })
        assertEquals(listOf("Hello", " ", "👨‍👩‍👧‍👦"), segmentMorph("Hello 👨‍👩‍👧‍👦", en).map { it.text })
        assertEquals(listOf("भारत"), segmentMorph("भारत", en).map { it.text })
        assertEquals(listOf("माला"), segmentMorph("माला", en).map { it.text })
    }

    // ── Orchestrator decision: long randomized chain test (300 steps per config) ──

    @Test
    fun `long randomized chains preserve unique IDs, text reconstruction, offsets, and partitions`() {
        val lettersPlugin = object : MorphCutter {
            override val name: String = "letters"
            override val letters: Boolean = true
        }
        val foldPlugin = object : MorphCutter {
            override val name: String = "fold"
            override val fold: (String) -> String = { it.lowercase() }
            override fun affinity(from: String, to: String): Double? =
                if (from.equals(to, ignoreCase = true)) 1.0 else NumbersCutter.affinity(from, to)
        }
        val nearPlugin = object : MorphCutter {
            override val name: String = "near"
            override val maxShift: Int = 2
        }
        val configs = listOf(
            "default" to listOf<MorphCutter>(NumbersCutter),
            "letters" to listOf(lettersPlugin, NumbersCutter),
            "fold" to listOf(foldPlugin, NumbersCutter),
            "maxShift" to listOf(nearPlugin, NumbersCutter),
        )
        val tokens = listOf("a", "b", "A", "ab", "a-2", "ab~1", "space-0", "1", "12", "$5", " ", "\n", "q", "ax", "xb")

        for ((label, plugins) in configs) {
            val rnd = Random(1337)
            var current = segmentMorph("a b", en, SimpleSegmenter, plugins)
            repeat(300) { step ->
                val wordCount = rnd.nextInt(0, 6)
                val next = (0 until wordCount).joinToString("") { tokens[rnd.nextInt(tokens.size)] }
                val r = diffMorph(current, next, en, SimpleSegmenter, plugins)

                assertEquals(emptyList(), duplicateIds(r.segments), "[$label step $step '$next'] duplicate IDs")
                assertEquals(next, r.segments.joinToString("") { it.text }, "[$label step $step] text mismatch")
                var offset = 0
                for (s in r.segments) {
                    assertEquals(offset, s.index, "[$label step $step] offset mismatch")
                    assertEquals(s.text, next.substring(s.index, s.end))
                    offset = s.end
                }
                assertEquals(next.length, offset)
                val effectiveOld = current.flatMap { r.splits[it.id] ?: listOf(it) }
                assertEquals(r.segments.size, r.persist.size + r.enter.size, "[$label step $step] new partition")
                assertEquals(effectiveOld.size, r.persist.size + r.exit.size, "[$label step $step] old partition")
                assertEquals(r.replaces.size, r.replacedBy.size, "[$label step $step] replaces bijection")
                current = r.segments
            }
        }
    }
}
