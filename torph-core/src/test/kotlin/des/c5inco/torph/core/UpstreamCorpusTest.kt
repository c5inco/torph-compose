package des.c5inco.torph.core

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Port of upstream torph 0.2.0's shared text corpus (`packages/test-cases/src/cases.ts`,
 * `verify.ts`, and `packages/torph/src/lib/text-morph/utils/__tests__/cases.test.ts`).
 *
 * Every expectation is derived from upstream's case definitions.
 */
class UpstreamCorpusTest {
    private val en: Locale = Locale.ENGLISH
    private var activeSegmenter: Segmenter = MorphSegmenter

    private data class Result(val pass: Boolean, val detail: String)

    private data class CorpusCase(
        val label: String,
        val values: List<String>,
        val verify: () -> Result,
    )

    private fun seg(value: String): List<MorphSegment> =
        segmentMorph(value, en, activeSegmenter)

    private fun diff(old: List<MorphSegment>, to: String): MorphDiffResult =
        diffMorph(old, to, en, activeSegmenter)

    private fun segOf(segments: List<MorphSegment>, value: String): MorphSegment? =
        segments.find { it.text == value }

    private fun renderSegments(segments: List<MorphSegment>): String =
        segments.joinToString("") { it.text }.replace('\u00A0', ' ')

    private fun combineResults(vararg results: Result): Result =
        Result(
            pass = results.all { it.pass },
            detail = results.joinToString("; ") { it.detail },
        )

    private fun verifyWordPersistence(from: String, to: String, word: String): Result {
        val old = seg(from)
        val newSegs = diff(old, to).segments
        val oldSeg = segOf(old, word)
        val newSeg = segOf(newSegs, word)
        if (oldSeg == null || newSeg == null) {
            return Result(false, "\"$word\" missing in ${if (oldSeg == null) "old" else "new"}")
        }
        val pass = oldSeg.id == newSeg.id
        return Result(
            pass,
            if (pass) "\"$word\" ID persists" else "\"$word\" ID changed: ${oldSeg.id} -> ${newSeg.id}",
        )
    }

    private fun verifyWordAbsent(from: String, to: String, word: String): Result {
        val found = segOf(diff(seg(from), to).segments, word)
        return Result(
            found == null,
            if (found != null) "\"$word\" unexpectedly present" else "\"$word\" correctly absent",
        )
    }

    private fun verifyCharMorph(from: String, to: String, splitWord: String): Result {
        val splits = diff(seg(from), to).splits
        val pass = splitWord in splits
        return Result(
            pass,
            if (pass) "\"$splitWord\" split into chars" else "\"$splitWord\" was NOT split (splits=${splits.keys})",
        )
    }

    private fun verifyNoMorph(from: String, to: String): Result {
        val splits = diff(seg(from), to).splits
        val pass = splits.isEmpty()
        return Result(
            pass,
            if (pass) "No char splits (correct)" else "Unexpected splits: ${splits.keys.joinToString(", ")}",
        )
    }

    private fun verifyGraphemeMorph(from: String, to: String, sharedChars: List<String>): Result {
        val old = seg(from)
        val result = diff(old, to)
        val persistedTexts = result.persist
            .filter { it.old.text == it.new.text }
            .map { it.new.text }
            .toSet()
        val missing = sharedChars.filter { it !in persistedTexts }
        return Result(
            missing.isEmpty(),
            if (missing.isNotEmpty()) {
                "Shared chars did not persist through diff: $missing (persisted=$persistedTexts)"
            } else {
                "Shared chars $sharedChars persisted through diff"
            },
        )
    }

    private fun verifyCycleStability(a: String, b: String, word: String): Result {
        var prev = seg(a)
        val originalId = segOf(prev, word)?.id
            ?: return Result(false, "\"$word\" not found in \"$a\"")
        for (i in 0 until 4) {
            val next = diff(prev, if (i % 2 == 0) b else a).segments
            val found = segOf(next, word)
            if (found == null || found.id != originalId) {
                return Result(false, "\"$word\" ID changed at cycle ${i + 1}")
            }
            prev = next
        }
        return Result(true, "\"$word\" ID stable across 4 cycles")
    }

    private fun verifyIdsKeepText(from: String, to: String): Result {
        val old = seg(from)
        val was = old.filter { it.kind == null }.associate { it.id to it.text }
        val newSegs = diff(old, to).segments
        val changed = newSegs.filter { it.kind == null && it.id in was && was[it.id] != it.text }
        return Result(
            changed.isEmpty(),
            if (changed.isNotEmpty()) {
                changed.joinToString(", ") { "\"${was[it.id]}\" -> \"${it.text}\" under ID \"${it.id}\"" }
            } else {
                "every kept ID keeps its text"
            },
        )
    }

    private fun textAlignment(from: String, to: String): List<Int?> {
        val old = seg(from)
        val newSegs = diff(old, to).segments
        val positions = old.withIndex().associate { (i, s) -> s.id to i }
        return newSegs.map { positions[it.id] }
    }

    private fun verifyTextPlaces(from: String, to: String, pairs: List<Pair<Int, Int?>>): Result {
        val places = textAlignment(from, to)
        val wrong = pairs.filter { (newIndex, oldIndex) -> places.getOrNull(newIndex) != oldIndex }
        return Result(
            wrong.isEmpty(),
            if (wrong.isNotEmpty()) {
                wrong.joinToString("; ") { (newIndex, oldIndex) ->
                    "at $newIndex should come from ${oldIndex ?: "nowhere"}, came from ${places.getOrNull(newIndex) ?: "nowhere"} (places=$places)"
                }
            } else {
                "${pairs.size} places held"
            },
        )
    }

    private fun verifyKinds(value: String, expected: List<String?>): Result {
        val kinds = seg(value).map { it.kind }
        val pass = kinds == expected
        return Result(
            pass,
            if (pass) "$kinds as expected" else "expected $expected, got $kinds",
        )
    }

    private fun verifyKindsAfterMorph(from: String, to: String, expected: List<String?>): Result {
        val kinds = diff(seg(from), to).segments.map { it.kind }
        val pass = kinds == expected
        return Result(
            pass,
            if (pass) "$kinds as expected" else "expected $expected, got $kinds",
        )
    }

    private val cases: List<CorpusCase> = listOf(
        // ── Basics: word persistence, enter, exit, reorder ──
        CorpusCase(
            label = "Word reorder + exit",
            values = listOf("Transaction Safe", "Processing Transaction"),
            verify = { verifyWordPersistence("Transaction Safe", "Processing Transaction", "Transaction") },
        ),
        CorpusCase(
            label = "Same word, reversed order",
            values = listOf("hello world", "world hello"),
            verify = {
                combineResults(
                    verifyWordPersistence("hello world", "world hello", "hello"),
                    verifyWordPersistence("hello world", "world hello", "world"),
                )
            },
        ),
        CorpusCase(
            label = "Add word",
            values = listOf("hello", "hello world"),
            verify = {
                val old = seg("hello")
                val segments = diff(old, "hello world").segments
                val newIds = segments.map { it.id }.toSet()
                val lost = old.filter { it.id !in newIds }
                val worldEnters = segments.any { it.text == "world" }
                Result(
                    lost.isEmpty() && worldEnters,
                    when {
                        lost.isNotEmpty() -> "Lost IDs: ${lost.map { it.id }}"
                        worldEnters -> "hello chars persist; world enters"
                        else -> "world missing"
                    },
                )
            },
        ),
        CorpusCase(
            label = "Remove word",
            values = listOf("hello world", "hello"),
            verify = {
                combineResults(
                    verifyWordPersistence("hello world", "hello", "hello"),
                    verifyWordAbsent("hello world", "hello", "world"),
                )
            },
        ),
        CorpusCase(
            label = "Dissimilar word replacement",
            values = listOf("cat and dog", "fish and bird"),
            verify = {
                combineResults(
                    verifyNoMorph("cat and dog", "fish and bird"),
                    verifyWordPersistence("cat and dog", "fish and bird", "and"),
                )
            },
        ),
        CorpusCase(
            label = "Resemblance across a surviving word",
            values = listOf("Copy Address", "Address Copied"),
            verify = {
                combineResults(
                    verifyNoMorph("Copy Address", "Address Copied"),
                    verifyWordPersistence("Copy Address", "Address Copied", "Address"),
                )
            },
        ),
        CorpusCase(
            label = "Multi-word persist",
            values = listOf("the quick brown fox", "the slow brown dog", "a quick brown fox jumps"),
            verify = {
                combineResults(
                    verifyWordPersistence("the quick brown fox", "the slow brown dog", "brown"),
                    verifyWordPersistence("the quick brown fox", "the slow brown dog", "the"),
                )
            },
        ),
        CorpusCase(
            label = "Duplicate words",
            values = listOf("the cat and the dog", "the big and the small"),
            verify = {
                val old = seg("the cat and the dog")
                val segments = diff(old, "the big and the small").segments
                val oldThes = old.filter { it.text == "the" }
                val newThes = segments.filter { it.text == "the" }
                val bothPersist = oldThes.size == 2 && newThes.size == 2 &&
                    oldThes[0].id == newThes[0].id && oldThes[1].id == newThes[1].id
                val distinct = newThes.size == 2 && newThes[0].id != newThes[1].id
                val andPersists = old.find { it.text == "and" }?.id == segments.find { it.text == "and" }?.id
                Result(
                    bothPersist && distinct && andPersists,
                    "bothPersist=$bothPersist distinct=$distinct andPersists=$andPersists",
                )
            },
        ),

        // ── Character morph ──
        CorpusCase(
            label = "Character morph (add prefix)",
            values = listOf("npm i torph", "pnpm i torph"),
            verify = { verifyCharMorph("npm i torph", "pnpm i torph", "npm") },
        ),
        CorpusCase(
            label = "Character morph + word swap",
            values = listOf("npm i torph", "pnpm add torph"),
            verify = {
                combineResults(
                    verifyCharMorph("npm i torph", "pnpm add torph", "npm"),
                    verifyWordPersistence("npm i torph", "pnpm add torph", "torph"),
                )
            },
        ),
        CorpusCase(
            label = "Reverse character morph",
            values = listOf("pnpm i torph", "npm i torph"),
            verify = { verifyCharMorph("pnpm i torph", "npm i torph", "pnpm") },
        ),
        CorpusCase(
            label = "Single character change",
            values = listOf("cart", "card"),
            verify = { verifyGraphemeMorph("cart", "card", listOf("c", "a", "r")) },
        ),
        CorpusCase(
            label = "Case change",
            values = listOf("Hello World", "hello world"),
            verify = { verifyCharMorph("Hello World", "hello world", "Hello") },
        ),
        CorpusCase(
            label = "Punctuation",
            values = listOf("Hello, world!", "Hello world"),
            verify = {
                val old = seg("Hello, world!")
                val r = diff(old, "Hello world")
                val oldIds = buildSet {
                    old.forEach { add(it.id) }
                    r.splits.values.flatten().forEach { add(it.id) }
                }
                val persisted = r.segments.filter { it.id in oldIds }
                combineResults(
                    Result(persisted.size == 10, "${persisted.size} char IDs persisted (expected 10)"),
                    verifyIdsKeepText("Hello, world!", "Hello world"),
                )
            },
        ),
        CorpusCase(
            label = "Numbers morph by place",
            values = listOf("$1,234", "$12,345,678", "$99"),
            verify = {
                verifyTextPlaces(
                    "$1,234",
                    "$12,345,678",
                    listOf(0 to 0, 1 to null, 7 to null),
                )
            },
        ),
        CorpusCase(
            label = "Number inside a sentence",
            values = listOf("3 unread messages", "13 unread messages", "9 unread messages"),
            verify = {
                verifyTextPlaces(
                    "3 unread messages",
                    "13 unread messages",
                    listOf(0 to null, 1 to 0, 3 to 2, 5 to 4),
                )
            },
        ),
        CorpusCase(
            label = "Digits and symbols are told apart",
            values = listOf("$1,234", "$5,678"),
            verify = {
                verifyKinds(
                    "$1,234",
                    listOf("symbol", "digit", "symbol", "digit", "digit", "digit"),
                )
            },
        ),
        CorpusCase(
            label = "Version strings stay text",
            values = listOf("v1.2.3", "v1.3.0", "v2.0.0"),
            verify = { verifyKinds("v1.2.3", List(6) { null }) },
        ),
        CorpusCase(
            label = "Two numbers, one sentence",
            values = listOf("2 of 10 done", "2 of 15 done", "7 of 15 done"),
            verify = {
                verifyTextPlaces(
                    "2 of 10 done",
                    "2 of 15 done",
                    listOf(0 to 0, 4 to 4, 5 to null, 7 to 7),
                )
            },
        ),
        CorpusCase(
            label = "No-break space before a symbol",
            values = listOf("1,156.11\u00A0€", "1,198.40\u00A0€", "987.65\u00A0€"),
            verify = {
                verifyTextPlaces(
                    "1,156.11\u00A0€",
                    "1,198.40\u00A0€",
                    listOf(0 to 0, 2 to 2, 3 to null, 9 to 9),
                )
            },
        ),
        CorpusCase(
            label = "Emptying a number to its affix",
            values = listOf("$4", "$", "$4", "$420"),
            verify = {
                combineResults(
                    verifyTextPlaces("$4", "$", listOf(0 to 0)),
                    verifyTextPlaces("$", "$420", listOf(0 to 0)),
                )
            },
        ),
        CorpusCase(
            label = "A number never claims a word",
            values = listOf("5 items", "five items"),
            verify = {
                combineResults(
                    verifyTextPlaces("5 items", "five items", listOf(0 to null, 2 to 2)),
                    verifyWordPersistence("5 items", "five items", "items"),
                )
            },
        ),
        CorpusCase(
            label = "Affixes hold while digits churn",
            values = listOf("(1,234)", "(5,678)", "12%", "97%"),
            verify = {
                verifyTextPlaces("(1,234)", "(5,678)", listOf(0 to 0, 2 to 2, 6 to 6))
            },
        ),
        CorpusCase(
            label = "A digit pushed into the middle",
            values = listOf("123,456", "1,234,576"),
            verify = {
                verifyTextPlaces(
                    "123,456",
                    "1,234,576",
                    listOf(0 to 0, 2 to 1, 3 to 2, 4 to 4, 6 to 5, 8 to 6, 7 to null),
                )
            },
        ),
        CorpusCase(
            label = "A number holds across a new line",
            values = listOf("1,234", "Total\n1,234"),
            verify = {
                combineResults(
                    verifyTextPlaces(
                        "1,234",
                        "Total\n1,234",
                        listOf(2 to 0, 3 to 1, 4 to 2, 5 to 3, 6 to 4),
                    ),
                    verifyKindsAfterMorph(
                        "1,234",
                        "Total\n1,234",
                        listOf(null, null, "digit", "symbol", "digit", "digit", "digit"),
                    ),
                )
            },
        ),
        CorpusCase(
            label = "A number changes as a line arrives",
            values = listOf("1,234", "Total\n5,678"),
            verify = {
                verifyTextPlaces("1,234", "Total\n5,678", listOf(2 to null, 3 to 1))
            },
        ),
        CorpusCase(
            label = "A number on a middle line updates",
            values = listOf("a\n1,234\nb", "a\n5,678\nb"),
            verify = {
                combineResults(
                    verifyTextPlaces(
                        "a\n1,234\nb",
                        "a\n5,678\nb",
                        listOf(0 to 0, 1 to 1, 3 to 3, 7 to 7, 8 to 8),
                    ),
                    verifyKindsAfterMorph(
                        "a\n1,234\nb",
                        "a\n5,678\nb",
                        listOf(null, null, "digit", "symbol", "digit", "digit", "digit", null, null),
                    ),
                )
            },
        ),
        CorpusCase(
            label = "A number swaps lines with its label",
            values = listOf("text\n1,234", "1,234\ntext"),
            verify = {
                verifyTextPlaces(
                    "text\n1,234",
                    "1,234\ntext",
                    listOf(0 to 2, 1 to 3, 4 to 6, 6 to 0),
                )
            },
        ),
        CorpusCase(
            label = "Dates stay text",
            values = listOf("2024-01-01", "2024-02-01"),
            verify = { verifyKinds("2024-01-01", List(10) { null }) },
        ),
        CorpusCase(
            label = "Long word char morph",
            values = listOf("abcdefghijklmnop", "abcmnopqrstuvwx"),
            verify = {
                verifyGraphemeMorph(
                    "abcdefghijklmnop",
                    "abcmnopqrstuvwx",
                    listOf("a", "b", "c", "m", "n", "o", "p"),
                )
            },
        ),

        // ── Multiline ──
        CorpusCase(
            label = "Multiline basic",
            values = listOf("hello\nworld", "hello\nuniverse"),
            verify = { verifyWordPersistence("hello\nworld", "hello\nuniverse", "hello") },
        ),
        CorpusCase(
            label = "Multiline add line",
            values = listOf("hello world\ngoodbye", "hello world\ngoodbye\nfarewell"),
            verify = {
                combineResults(
                    verifyWordPersistence("hello world\ngoodbye", "hello world\ngoodbye\nfarewell", "hello"),
                    verifyWordPersistence("hello world\ngoodbye", "hello world\ngoodbye\nfarewell", "goodbye"),
                )
            },
        ),
        CorpusCase(
            label = "Multiline remove line",
            values = listOf("hello world\nfoo bar\ngoodbye moon", "hello world\ngoodbye moon"),
            verify = {
                combineResults(
                    verifyWordPersistence("hello world\nfoo bar\ngoodbye moon", "hello world\ngoodbye moon", "hello"),
                    verifyWordPersistence("hello world\nfoo bar\ngoodbye moon", "hello world\ngoodbye moon", "goodbye"),
                    verifyWordAbsent("hello world\nfoo bar\ngoodbye moon", "hello world\ngoodbye moon", "foo"),
                )
            },
        ),
        CorpusCase(
            label = "Multiline reorder",
            values = listOf("alpha bravo\ncharlie delta", "charlie delta\nalpha bravo"),
            verify = {
                combineResults(
                    verifyWordPersistence("alpha bravo\ncharlie delta", "charlie delta\nalpha bravo", "alpha"),
                    verifyWordPersistence("alpha bravo\ncharlie delta", "charlie delta\nalpha bravo", "charlie"),
                )
            },
        ),
        CorpusCase(
            label = "Multiline with edits",
            values = listOf(
                "the quick brown fox\njumps over the lazy dog",
                "the slow red fox\nleaps over the happy cat",
            ),
            verify = {
                val from = "the quick brown fox\njumps over the lazy dog"
                val to = "the slow red fox\nleaps over the happy cat"
                combineResults(
                    verifyWordPersistence(from, to, "the"),
                    verifyWordPersistence(from, to, "fox"),
                    verifyWordPersistence(from, to, "over"),
                )
            },
        ),
        CorpusCase(
            label = "Multiline <-> single line",
            values = listOf("hello\nworld", "hello world"),
            verify = {
                combineResults(
                    verifyWordPersistence("hello\nworld", "hello world", "hello"),
                    verifyWordPersistence("hello\nworld", "hello world", "world"),
                    verifyWordPersistence("hello world", "hello\nworld", "hello"),
                    verifyWordPersistence("hello world", "hello\nworld", "world"),
                )
            },
        ),
        CorpusCase(
            label = "Empty lines",
            values = listOf("hello\n\nworld", "hello\nworld"),
            verify = {
                combineResults(
                    verifyWordPersistence("hello\n\nworld", "hello\nworld", "hello"),
                    verifyWordPersistence("hello\n\nworld", "hello\nworld", "world"),
                )
            },
        ),
        CorpusCase(
            label = "Multiline empty transition",
            values = listOf("hello\nworld", "", "foo\nbar"),
            verify = {
                val out = diff(seg("hello\nworld"), "")
                val back = diff(emptyList(), "foo\nbar")
                val breaks = back.segments.filter { it.text == "\n" }
                val pass = out.segments.isEmpty() &&
                    back.segments.any { it.text == "foo" } &&
                    back.segments.any { it.text == "bar" } &&
                    breaks.size == 1
                Result(pass, "out=${out.segments.size}, back=${renderSegments(back.segments)}")
            },
        ),

        // ── Edge cases ──
        CorpusCase(
            label = "Empty to text",
            values = listOf("", "hello world", ""),
            verify = {
                val into = diff(emptyList(), "hello world")
                val back = diff(seg("hello world"), "")
                val pass = into.segments.any { it.text == "hello" } && back.segments.isEmpty()
                Result(pass, "into=${into.segments.size}, back=${back.segments.size}")
            },
        ),
        CorpusCase(
            label = "Single character",
            values = listOf("a", "b", "c"),
            verify = { verifyWordAbsent("a", "b", "a") },
        ),
        CorpusCase(
            label = "Complete replacement",
            values = listOf("abcdef", "xyz"),
            verify = {
                val old = seg("abcdef")
                val r = diff(old, "xyz")
                val rendered = renderSegments(r.segments)
                val oldIds = old.map { it.id }.toSet()
                val carried = r.segments.filter { it.id in oldIds }
                combineResults(
                    Result(rendered == "xyz", "rendered=$rendered"),
                    Result(r.splits.isEmpty(), "splits=${r.splits.keys}"),
                    Result(carried.isEmpty(), "carried=${carried.size}"),
                )
            },
        ),
        CorpusCase(
            label = "Whitespace normalization",
            values = listOf("hello world", "hello  world", "hello world"),
            verify = {
                val r = diff(seg("hello world"), "hello  world")
                val rendered = renderSegments(r.segments)
                combineResults(
                    Result(rendered == "hello  world", "rendered=\"$rendered\""),
                    verifyWordPersistence("hello world", "hello  world", "hello"),
                    verifyWordPersistence("hello world", "hello  world", "world"),
                )
            },
        ),

        // ── Unicode & i18n ──
        CorpusCase(
            label = "Emoji",
            values = listOf("Hello 👋", "Goodbye 👋"),
            verify = { verifyWordPersistence("Hello 👋", "Goodbye 👋", "👋") },
        ),
        CorpusCase(
            label = "Compound emoji",
            values = listOf("Hello 👨‍👩‍👧‍👦", "Goodbye 👨‍👩‍👧‍👦"),
            verify = { verifyWordPersistence("Hello 👨‍👩‍👧‍👦", "Goodbye 👨‍👩‍👧‍👦", "👨‍👩‍👧‍👦") },
        ),
        CorpusCase(
            label = "Unicode accents",
            values = listOf("café", "cafe"),
            verify = { verifyGraphemeMorph("café", "cafe", listOf("c", "a", "f")) },
        ),
        CorpusCase(
            label = "RTL text (Arabic)",
            values = listOf("مرحبا بالعالم", "مرحبا يا صديقي"),
            verify = { verifyWordPersistence("مرحبا بالعالم", "مرحبا يا صديقي", "مرحبا") },
        ),
        CorpusCase(
            label = "RTL text (Hebrew)",
            values = listOf("שלום עולם", "שלום חברים"),
            verify = { verifyWordPersistence("שלום עולם", "שלום חברים", "שלום") },
        ),

        // ── Stress & stability ──
        CorpusCase(
            label = "Long sentence overlap",
            values = listOf(
                "the quick brown fox jumps over the lazy dog",
                "the quick red fox leaps over the happy cat",
            ),
            verify = {
                val from = "the quick brown fox jumps over the lazy dog"
                val to = "the quick red fox leaps over the happy cat"
                combineResults(
                    verifyWordPersistence(from, to, "quick"),
                    verifyWordPersistence(from, to, "fox"),
                    verifyWordPersistence(from, to, "over"),
                )
            },
        ),
        CorpusCase(
            label = "Long paragraph",
            values = listOf(
                "The quick brown fox jumps over the lazy dog\nwhile the sun sets behind the distant mountains",
                "The slow gray wolf runs under the bright moon\nwhile the rain falls across the nearby valleys",
            ),
            verify = {
                val from = "The quick brown fox jumps over the lazy dog\nwhile the sun sets behind the distant mountains"
                val to = "The slow gray wolf runs under the bright moon\nwhile the rain falls across the nearby valleys"
                combineResults(
                    verifyWordPersistence(from, to, "while"),
                    verifyWordPersistence(from, to, "the"),
                )
            },
        ),
        CorpusCase(
            label = "Multi-cycle stability",
            values = listOf("Transaction Safe", "Processing Transaction"),
            verify = { verifyCycleStability("Transaction Safe", "Processing Transaction", "Transaction") },
        ),
        CorpusCase(
            label = "Rapid spam (auto-cycle)",
            values = listOf("Transaction Safe", "Processing Transaction"),
            verify = { verifyCycleStability("Transaction Safe", "Processing Transaction", "Transaction") },
        ),
    )

    @Test
    fun `all 51 upstream text corpus cases pass on MorphSegmenter and SimpleSegmenter`() {
        assertEquals(51, cases.size)
        for (segmenter in listOf<Segmenter>(MorphSegmenter, SimpleSegmenter)) {
            activeSegmenter = segmenter
            for (c in cases) {
                val result = c.verify()
                assertTrue(result.pass, "[$segmenter][${c.label}] ${result.detail}")
            }
        }
    }

    @Test
    fun `every step in the corpus keeps text for every persisted plain-text ID and maintains offsets`() {
        for (segmenter in listOf<Segmenter>(MorphSegmenter, SimpleSegmenter)) {
            activeSegmenter = segmenter
            for (c in cases) {
                for (i in 1 until c.values.size) {
                    val from = c.values[i - 1]
                    val to = c.values[i]
                    val result = verifyIdsKeepText(from, to)
                    assertTrue(result.pass, "[$segmenter][${c.label}: \"$from\" -> \"$to\"] ${result.detail}")

                    val old = seg(from)
                    val d = diff(old, to)
                    assertEquals(to, d.text, "[$segmenter][${c.label}] exact text reconstruction")
                    assertContiguousOffsets(d.segments, to, "$segmenter / ${c.label}: \"$from\" -> \"$to\"")
                    assertEquals(d.segments.size, d.segments.map { it.id }.toSet().size, "[$segmenter][${c.label}] unique IDs")
                }
            }
        }
    }

    private fun assertContiguousOffsets(segments: List<MorphSegment>, source: String, label: String) {
        var offset = 0
        for (s in segments) {
            assertEquals(offset, s.index, "[$label] offset mismatch for ${s.text}")
            assertEquals(s.text, source.substring(s.index, s.end), "[$label] substring mismatch")
            offset = s.end
        }
        assertEquals(source.length, offset, "[$label] total length mismatch")
    }
}
