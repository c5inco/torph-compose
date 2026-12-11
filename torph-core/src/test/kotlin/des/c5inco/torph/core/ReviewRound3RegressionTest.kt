package des.c5inco.torph.core

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ReviewRound3RegressionTest {
    private val en: Locale = Locale.ENGLISH

    // ── Sol High #1: declined plugin cuts must not rescan held IDs quadratically ──

    @Test
    fun `declined plugin cuts with many held IDs stay linear in probes`() {
        val heldCount = 2_000
        val decliner = object : MorphCutter {
            override val name: String = "slot-decliner"
            var shouldDecline = false
            override fun claim(word: String, context: ClaimContext): Boolean = true
            override fun segment(word: String, context: SegmentContext): List<MorphSegment>? {
                if (!shouldDecline) {
                    return word.map { ch -> MorphSegment(id = context.id("slot"), text = ch.toString()) }
                }
                // Allocates one staged derived ID, then declines.
                context.id("slot")
                return null
            }
        }

        val old = segmentMorph("x".repeat(heldCount), en, MorphSegmenter, listOf(decliner))
        assertEquals(heldCount, old.size)

        decliner.shouldDecline = true
        val newText = (0 until 500).joinToString(" ") { "w$it" }
        val metrics = diffMorphWithMetrics(old, newText, en, MorphSegmenter, listOf(decliner))
        assertEquals(newText, metrics.result.text)
        assertTrue(
            metrics.idSuffixProbes <= heldCount * 3L,
            "declined cuts must not rescan $heldCount held IDs per word; made ${metrics.idSuffixProbes} probes",
        )
    }

    // ── Sol Med #1 & Opus Med #1: declined plugin cut matches exact default diff ──

    @Test
    fun `declined plugin cut preserves default identities on swapped words`() {
        val petDecliner = object : MorphCutter {
            override val name: String = "pet-decliner"
            override fun claim(word: String, context: ClaimContext): Boolean = word == "cat" || word == "dog"
            override fun token(word: String): String = "PET"
            override fun segment(word: String, context: SegmentContext): List<MorphSegment>? = null
        }

        val old = segmentMorph("cat dog", en, MorphSegmenter, listOf(petDecliner))
        val catId = old.single { it.text == "cat" }.id
        val dogId = old.single { it.text == "dog" }.id

        val r = diffMorph(old, "dog cat", en, MorphSegmenter, listOf(petDecliner))
        assertEquals(dogId, r.segments.single { it.text == "dog" }.id, "dog must keep its default identity")
        assertEquals(catId, r.segments.single { it.text == "cat" }.id, "cat must keep its default identity")
        assertTrue(r.splits.isEmpty())
    }

    @Test
    fun `declined plugin cut does not char-morph across surviving anchor gaps`() {
        val hashDecliner = object : MorphCutter {
            override val name: String = "hash-decliner"
            override fun claim(word: String, context: ClaimContext): Boolean = word.startsWith("#")
            override fun token(word: String): String = "#"
            override fun segment(word: String, context: SegmentContext): List<MorphSegment>? = null
        }

        val old = segmentMorph("#cat a b c", en, MorphSegmenter, listOf(hashDecliner))
        val r = diffMorph(old, "a b c #cut", en, MorphSegmenter, listOf(hashDecliner))
        assertTrue(r.splits.isEmpty(), "declined #cut across gaps must not split #cat: splits=${r.splits}")
        assertEquals(listOf("a", " ", "b", " ", "c", " ", "#cut"), r.segments.map { it.text })
    }

    // ── Sol Med #2 & Opus Low #4: large-input fallback preserves separators and unchanged numeric boxes ──

    @Test
    fun `large-input fallback preserves renamed separator IDs and unchanged numeric boxes`() {
        val baseWords = (0 until 1_005).map { i -> if (i == 1) "12345" else "w$i" }
        val text1 = " " + baseWords.joinToString(" ")
        val segs1 = segmentMorph(text1, en)

        // Step 1: change leading ASCII space to NBSP -> separator at 0 gets suffixed ID ("space-0~1").
        val text2 = "\u00A0" + baseWords.joinToString(" ")
        val r2 = diffMorph(segs1, text2, en)
        val nbspId = r2.segments.first().id
        assertEquals("\u00A0", r2.segments.first().text)

        // Capture the minted numeric IDs of unchanged "12345" (offset stays identical on step 2).
        val numIdsBefore = r2.segments.filter { it.kind == "digit" && it.index in 4..10 }.map { it.id }
        assertEquals(5, numIdsBefore.size)

        // Step 2: unrelated edit at the very end, still above MAX_LCS_CELLS.
        val editedWords = baseWords.toMutableList().also { it[it.lastIndex] = "edited" }
        val text3 = "\u00A0" + editedWords.joinToString(" ")
        val r3 = diffMorph(r2.segments, text3, en)

        assertEquals(nbspId, r3.segments.first().id, "unchanged leading NBSP must keep its ID across fallback")
        val numIdsAfter = r3.segments.filter { it.kind == "digit" && it.index in 4..10 }.map { it.id }
        assertEquals(numIdsBefore, numIdsAfter, "unchanged numeric box must keep its minted IDs across fallback")
    }

    // ── Sol Med #5 & Opus Low #5: paired word reuses its own derived ID despite earlier fresh allocation ──

    @Test
    fun `paired word reuses its allowed derived ID even after an earlier fresh word advances the cursor`() {
        val slotPlugin = object : MorphCutter {
            override val name: String = "slot"
            override fun claim(word: String, context: ClaimContext): Boolean = true
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> =
                listOf(MorphSegment(id = context.id("slot"), text = word))
        }

        val old = segmentMorph("A B", en, MorphSegmenter, listOf(slotPlugin))
        val idA = old.single { it.text == "A" }.id
        val idB = old.single { it.text == "B" }.id

        val r = diffMorph(old, "C A B", en, MorphSegmenter, listOf(slotPlugin))
        assertEquals(idA, r.segments.single { it.text == "A" }.id, "A must persist")
        assertEquals(idB, r.segments.single { it.text == "B" }.id, "B must persist instead of skipping past slot~1")
        assertNotEquals(idA, r.segments.single { it.text == "C" }.id)
        assertNotEquals(idB, r.segments.single { it.text == "C" }.id)
    }

    // ── Sol Med #6, Opus Low #6, Opus Low #8: MorphSegmenter graphemes & validateWholeCut ──

    @Test
    fun `MorphSegmenter keeps halfwidth voiced mark, Prepend, and requires pictograph before ZWJ`() {
        // Halfwidth katakana + voiced sound mark U+FF9E stays one grapheme cluster.
        assertEquals(listOf("ｶﾞ"), segmentMorph("ｶﾞ", en, MorphSegmenter).map { it.text })

        // UAX #29 GB11: ZWJ joins only after Extended_Pictographic, NOT after ASCII 'a'.
        assertEquals(listOf("a\u200D", "😀"), segmentMorph("a\u200D😀", en, MorphSegmenter).map { it.text })

        // True emoji ZWJ sequence still stays one cluster.
        assertEquals(listOf("👨‍👩‍👧‍👦"), segmentMorph("👨‍👩‍👧‍👦", en, MorphSegmenter).map { it.text })

        // UAX #29 GB9b: Prepend (U+0600 Arabic number sign) stays attached to following digit.
        assertEquals(listOf("\u06001"), segmentMorph("\u06001", en, MorphSegmenter).map { it.text })
    }

    @Test
    fun `validateWholeCut rejects empty text, empty list for non-empty input, and mid-grapheme splits`() {
        val midSurrogate = object : MorphCutter {
            override val name: String = "bad-surrogate-whole"
            override fun whole(value: String, context: WholeContext): List<MorphSegment> = listOf(
                MorphSegment(id = context.id("0"), text = "\uD83D"),
                MorphSegment(id = context.id("1"), text = "\uDE00"),
            )
        }
        val s1 = segmentMorph("😀", en, MorphSegmenter, listOf(midSurrogate))
        assertEquals(listOf("😀"), s1.map { it.text }, "whole cut splitting a surrogate pair must be rejected")

        val emptySeg = object : MorphCutter {
            override val name: String = "empty-seg-whole"
            override fun whole(value: String, context: WholeContext): List<MorphSegment> = listOf(
                MorphSegment(id = context.id("0"), text = ""),
                MorphSegment(id = context.id("1"), text = value),
            )
        }
        val s2 = segmentMorph("hi", en, MorphSegmenter, listOf(emptySeg))
        assertFalse(s2.any { it.text.isEmpty() }, "whole cut with empty segment text must be rejected")

        val emptyList = object : MorphCutter {
            override val name: String = "empty-list-whole"
            override fun whole(value: String, context: WholeContext): List<MorphSegment> = emptyList()
        }
        val s3 = segmentMorph("hi", en, MorphSegmenter, listOf(emptyList))
        assertEquals("hi", s3.joinToString("") { it.text }, "empty whole cut for non-empty value must be rejected")
    }

    // ── Opus Low #2: NBSP-only fresh words consistent between segmentMorph and diffMorph ──

    @Test
    fun `NBSP-only text cuts fresh words into letters consistently with segmentMorph`() {
        val initial = segmentMorph("Hello\u00A0World", en, MorphSegmenter)
        val expectedAfter = segmentMorph("Hello\u00A0There", en, MorphSegmenter).map { it.text }
        val diffed = diffMorph(initial, "Hello\u00A0There", en, MorphSegmenter)
        assertEquals(expectedAfter, diffed.segments.map { it.text })
    }

    // ── Opus Low #3: Arabic tatweel and Mongolian separators stay intact ──

    @Test
    fun `Arabic tatweel and Mongolian shaping code points keep words whole`() {
        val lettersPlugin = object : MorphCutter {
            override val name: String = "letters"
            override val letters: Boolean = true
        }
        assertEquals(listOf("مـرحبا"), segmentMorph("مـرحبا", en, MorphSegmenter).map { it.text })
        assertEquals(listOf("مـرحبا"), segmentMorph("مـرحبا", en, MorphSegmenter, listOf(lettersPlugin)).map { it.text })
        assertEquals(listOf("ᠮ\u180Eᠠ"), segmentMorph("ᠮ\u180Eᠠ", en, MorphSegmenter).map { it.text })
        assertEquals(listOf("ᠮ\u180Aᠠ"), segmentMorph("ᠮ\u180Aᠠ", en, MorphSegmenter).map { it.text })
    }

    // ── Opus Low #7: hand-built old segments with default index=0 are normalized ──

    @Test
    fun `hand-built old segments with default index=0 get offsets stamped before diffing`() {
        val handBuilt = listOf(
            MorphSegment(id = "w0", text = "hi"),
            MorphSegment(id = "s0", text = " "),
            MorphSegment(id = "w1", text = "yo"),
        )
        val same = diffMorph(handBuilt, "hi yo", en)
        assertTrue(same.isEmpty, "identical diff on hand-built default-index segments must be empty")
        assertEquals(listOf(0, 2, 3), same.persist.map { it.old.index })

        val changed = diffMorph(handBuilt, "hi there", en)
        assertEquals(3, changed.exit.single { it.id == "w1" }.index)
    }

    // ── Sol Low #1: shared number budget genuinely enters numeric LCS and caps total cells ──

    @Test
    fun `many unequal-length 950-to-951-digit numbers enter numeric LCS and respect shared cell budget`() {
        val oldText = (0 until 10).joinToString(" ") { i -> "1" + "2".repeat(948) + "${i % 10}" }
        val newText = (0 until 10).joinToString(" ") { i -> "9" + "3".repeat(949) + "${(i + 1) % 10}" }
        val old = segmentMorph(oldText, en)
        val metrics = diffMorphWithMetrics(old, newText, en)
        assertEquals(newText, metrics.result.text)
        assertEquals(metrics.result.segments.size, metrics.result.segments.map { it.id }.toSet().size)
        assertTrue(
            metrics.lcsCellsUsed > 500_000L,
            "unequal-length 950->951 digit edit must genuinely enter numeric LCS, used only ${metrics.lcsCellsUsed}",
        )
        assertTrue(
            metrics.lcsCellsUsed <= MAX_LCS_CELLS,
            "shared cell budget must cap total cells at $MAX_LCS_CELLS, used ${metrics.lcsCellsUsed}",
        )
    }

    // ── Sol Low #2: public segmentNumber minter handles collisions without duplicates or hanging ──

    @Test
    fun `segmentNumber resolves colliding public mintId without duplicates or hanging`() {
        val first = segmentNumber("1234", mintId = { "same" })
        assertEquals(4, first.map { it.id }.toSet().size, "first cut must deduplicate colliding mintId")

        var calls = 0
        val updated = segmentNumber("5678", previous = first) {
            calls++
            assertTrue(calls <= 4, "segmentNumber must call mintId at most once per fresh digit (got $calls)")
            first[0].id
        }
        assertEquals(4, updated.map { it.id }.toSet().size, "update must deduplicate colliding mintId without hanging")
        val oldIds = first.map { it.id }.toSet()
        assertTrue(updated.none { it.id in oldIds }, "fresh digits must not collide with previous IDs")
    }

    // ── Sol Med #3: reordered exact-match pass preserves FIFO tie-break without O(m*n) scans ──

    @Test
    fun `reordered exact-match pass preserves FIFO order for duplicate tokens`() {
        val old = segmentMorph("dup A dup B", en)
        val firstDupId = old[0].id
        val secondDupId = old[4].id
        assertNotEquals(firstDupId, secondDupId)

        // Move both dups before A and B so neither is in LCS with A B -> exact-reorder pairs them FIFO.
        val r = diffMorph(old, "A B dup dup", en)
        val newDups = r.segments.filter { it.text == "dup" }
        assertEquals(listOf(firstDupId, secondDupId), newDups.map { it.id })
    }
}
