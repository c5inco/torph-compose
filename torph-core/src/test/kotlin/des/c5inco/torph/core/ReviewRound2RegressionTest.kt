package des.c5inco.torph.core

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * Targeted regression tests for every finding from review round 2.
 * Verified failing on commit 111a2ea before applying round-2 fixes.
 */
class ReviewRound2RegressionTest {
    private val en: Locale = Locale.ENGLISH

    // ── Sol Med #5 & Opus Med #1: identical text above large-input threshold & safe fallback ──

    @Test
    fun `identical text above MAX_LCS_CELLS threshold returns empty diff`() {
        val text = List(1_001) { "x" }.joinToString(" ")
        val old = segmentMorph(text, en)
        val r = diffMorph(old, text, en)
        assertTrue(r.isEmpty, "identical large text must be empty diff: enter=${r.enter.size}, exit=${r.exit.size}")
        assertEquals(old.map { it.id }, r.segments.map { it.id })
    }

    @Test
    fun `large-input fallback keeps unchanged word IDs when text matches and shift is within maxShift`() {
        val words = (0 until 1_001).map { "w$it" }
        val oldText = words.joinToString(" ")
        val newText = (words.dropLast(1) + "changed").joinToString(" ")
        val old = segmentMorph(oldText, en)
        val r = diffMorph(old, newText, en)
        assertEquals(newText, r.segments.joinToString("") { it.text })
        // All 1,000 unchanged words should keep their IDs instead of exiting and re-entering.
        val oldFirst1000 = old.filter { it.text.startsWith("w") }.take(1_000).map { it.id }
        val newFirst1000 = r.segments.filter { it.text.startsWith("w") }.take(1_000).map { it.id }
        assertEquals(oldFirst1000, newFirst1000)
        assertEquals("changed", r.enter.single { it.text == "changed" }.text)
    }

    // ── Sol High #3 & Opus Med #2: separators, mixed whitespace, CRLF, combining mark after space, ZWJ before space ──

    @Test
    fun `mixed whitespace with tab keeps word alignment consistent on identical and edited diffs`() {
        val old = segmentMorph("a \tb", en)
        val same = diffMorph(old, "a \tb", en)
        assertTrue(same.isEmpty, "identical diff with tab must be empty: enter=${same.enter}, exit=${same.exit}")

        val edited = diffMorph(old, "a \tc", en)
        assertEquals(old.first { it.text == "a" }.id, edited.segments.first { it.text == "a" }.id)
        assertEquals("a \tc", edited.segments.joinToString("") { it.text })
        assertTrue(edited.splits.isEmpty(), "tab run must not split 'a' or ' \\t': ${edited.splits}")
    }

    @Test
    fun `CRLF stays a single intact segment and trailing space before CRLF does not break alignment`() {
        val crlf = segmentMorph("a\r\nb", en)
        assertTrue(crlf.any { it.text == "\r\n" }, "CRLF must not be bisected into CR and LF: ${crlf.map { it.text }}")
        assertFalse(crlf.any { it.text == "\r" || it.text == "\n" })

        val old = segmentMorph("a \r\nb", en)
        val same = diffMorph(old, "a \r\nb", en)
        assertTrue(same.isEmpty, "identical diff with ' \\r\\n' must be empty")

        val edited = diffMorph(old, "a \r\nc", en)
        assertEquals(old.first { it.text == "a" }.id, edited.segments.first { it.text == "a" }.id)
        assertTrue(edited.segments.any { it.text == "\r\n" })
    }

    @Test
    fun `combining mark after space is not split apart by diff separator scan`() {
        val old = segmentMorph("a", en)
        val r = diffMorph(old, "a \u0301", en)
        assertTrue(
            r.segments.any { it.text == " \u0301" || it.text.contains(" \u0301") },
            "space + combining mark must not be split: ${r.segments.map { it.text }}",
        )
        assertFalse(r.segments.any { it.text == "\u0301" }, "combining mark must not be isolated")
    }

    @Test
    fun `ZWJ before space respects active segmenter grapheme boundaries`() {
        // Under SimpleSegmenter, "👨\u200D " is a single grapheme; diffMorph must not cut it apart.
        val oldSimple = segmentMorph("x", en, SimpleSegmenter)
        val rSimple = diffMorph(oldSimple, "👨\u200D x", en, SimpleSegmenter)
        assertFalse(
            rSimple.segments.any { it.text == " " },
            "SimpleSegmenter keeps ZWJ+space as one grapheme so diff must not cut it: ${rSimple.segments.map { it.text }}",
        )

        // Under MorphSegmenter (UAX #29), ZWJ does NOT join to space, so space is its own separator.
        val morphSegs = segmentMorph("👨\u200D x", en, MorphSegmenter)
        assertEquals(listOf("👨\u200D", " ", "x"), morphSegs.map { it.text })
    }

    // ── Opus Med #3: old separator matched by offset and text, not ID shape ──

    @Test
    fun `old separator with suffixed ID persists by offset and text on later edits`() {
        // Fresh whole word "space-9" takes literal ID "space-9", forcing the space at offset 9 to
        // receive a suffixed ID ("space-9~1").
        val frame1 = diffMorph(segmentMorph("a x y", en), "space-9 x y", en).segments
        val oldSepAt9 = frame1.single { it.index == 9 && it.text == " " }
        assertNotEquals("space-9", oldSepAt9.id, "literal 'space-9' word should force suffixed separator ID")

        val edited = diffMorph(frame1, "space-9 x z", en)
        val newSepAt9 = edited.segments.single { it.index == 9 && it.text == " " }
        assertEquals(oldSepAt9.id, newSepAt9.id, "separator at offset 9 must keep its suffixed ID")

        // Also works for a separator whose ID came from a custom whole() plugin.
        val customOld = listOf(
            MorphSegment("w1", "hi", 0),
            MorphSegment("custom-sep", " ", 2),
            MorphSegment("w2", "there", 3),
        )
        val edited2 = diffMorph(customOld, "hi world", en)
        assertEquals("custom-sep", edited2.segments.single { it.index == 2 && it.text == " " }.id)
    }

    // ── Sol High #3 & Opus Low #6, #10: MorphSegmenter UAX #29 clusters & shaping scripts ──

    @Test
    fun `MorphSegmenter keeps Hangul jamo, subdivision flag tags, and ZWNJ clusters intact`() {
        assertEquals(listOf("\u1100\u1161"), segmentMorph("\u1100\u1161", en, MorphSegmenter).map { it.text })
        assertEquals(listOf("\u1100\u1161\u11A8"), segmentMorph("\u1100\u1161\u11A8", en, MorphSegmenter).map { it.text })
        // England flag: U+1F3F4 + tag sequence U+E0067..U+E007F
        val england = "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F"
        assertEquals(listOf(england), segmentMorph(england, en, MorphSegmenter).map { it.text })
        assertEquals(listOf("a\u200C", "b"), segmentMorph("a\u200Cb", en, MorphSegmenter).map { it.text })
    }

    @Test
    fun `additional complex shaping scripts such as Javanese stay whole`() {
        // Javanese "ꦧꦱ" (basa)
        val javanese = "\uA9A7\uA9B1"
        assertEquals(listOf(javanese), segmentMorph(javanese, en, MorphSegmenter).map { it.text })
    }

    // ── Sol Med #7: disjoint minted id() vs derived id(base) namespaces ──

    @Test
    fun `fresh plugin id() never collides with or persists an earlier derived id(0)`() {
        var step = 0
        val plugin = object : MorphCutter {
            override val name: String = "fresh-vs-derived-r2"
            override fun claim(word: String, context: ClaimContext): Boolean = true
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> {
                val id = if (step == 0) context.id("0") else context.id()
                return listOf(MorphSegment(id = id, text = word))
            }

            override fun token(word: String): String = "T"
        }
        val old = segmentMorph("foo", en, MorphSegmenter, listOf(plugin))
        step = 1
        val r = diffMorph(old, "bar", en, MorphSegmenter, listOf(plugin))
        assertNotEquals(old.single().id, r.segments.single().id, "minted id() must not reuse derived id(\"0\")")
        assertTrue(r.persist.isEmpty())
    }

    // ── Opus Low #7: after split(), unsplit old ID is revoked & complex-script segment is not split ──

    @Test
    fun `after split() a plugin cannot return the unsplit old ID, and complex-script words stay unsplit`() {
        val badReturnUnsplit = object : MorphCutter {
            override val name: String = "return-unsplit"
            override fun claim(word: String, context: ClaimContext): Boolean = word == "cat" || word == "cut"
            override fun segment(word: String, context: SegmentContext): List<MorphSegment>? {
                val prev = context.previous ?: return null
                context.split()
                // Illegally returns the unsplit old word ID after calling split()!
                return listOf(MorphSegment(id = prev.single().id, text = word))
            }

            override fun token(word: String): String = "T"
        }
        val old = segmentMorph("the cat", en, MorphSegmenter)
        val r = diffMorph(old, "the cut", en, MorphSegmenter, listOf(badReturnUnsplit))
        // Must have rejected the bad plugin cut and fallen back cleanly (no unsplit ID in segments).
        assertFalse(r.segments.any { it.id == "cat" }, "unsplit ID must be rejected after split()")

        var splitCount = -1
        val complexSplitter = object : MorphCutter {
            override val name: String = "complex-split"
            override fun claim(word: String, context: ClaimContext): Boolean = true
            override fun segment(word: String, context: SegmentContext): List<MorphSegment>? {
                if (context.previous != null) {
                    splitCount = context.split().size
                }
                return null
            }

            override fun token(word: String): String = "T"
        }
        val oldArabic = segmentMorph("مرحبا بالعالم", en, MorphSegmenter)
        diffMorph(oldArabic, "مرحبان بالعالم", en, MorphSegmenter, listOf(complexSplitter))
        assertEquals(1, splitCount, "split() must leave complex-script Arabic word intact as 1 segment")
    }

    // ── Opus Low #8: validateSegmentCut rejects mid-grapheme cuts and empty segments ──

    @Test
    fun `plugin segment cut splitting a grapheme cluster or containing an empty segment is rejected`() {
        val midGrapheme = object : MorphCutter {
            override val name: String = "mid-grapheme"
            override fun claim(word: String, context: ClaimContext): Boolean = word == "e\u0301"
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> = listOf(
                MorphSegment(id = context.id("0"), text = "e"),
                MorphSegment(id = context.id("1"), text = "\u0301"),
            )
        }
        val s1 = segmentMorph("e\u0301", en, MorphSegmenter, listOf(midGrapheme))
        assertEquals(listOf("e\u0301"), s1.map { it.text }, "mid-grapheme plugin cut must be rejected")

        val emptySeg = object : MorphCutter {
            override val name: String = "empty-seg"
            override fun claim(word: String, context: ClaimContext): Boolean = word == "cat"
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> = listOf(
                MorphSegment(id = context.id("0"), text = ""),
                MorphSegment(id = context.id("1"), text = "cat"),
            )
        }
        val s2 = segmentMorph("cat", en, MorphSegmenter, listOf(emptySeg))
        assertFalse(s2.any { it.text.isEmpty() }, "empty segment in plugin cut must be rejected")
    }

    // ── Sol Med #8: declined plugin cut restores exact default diff (does not split dissimilar pair) ──

    @Test
    fun `declined plugin cut does not char-morph dissimilar words that default diff would replace whole`() {
        val tokenDecliner = object : MorphCutter {
            override val name: String = "token-decliner"
            override fun claim(word: String, context: ClaimContext): Boolean = word == "cat" || word == "dog"
            override fun token(word: String): String = "PET"
            override fun segment(word: String, context: SegmentContext): List<MorphSegment>? = null
        }
        val old = segmentMorph("the cat", en, MorphSegmenter, listOf(tokenDecliner))
        val r = diffMorph(old, "the dog", en, MorphSegmenter, listOf(tokenDecliner))
        assertTrue(r.splits.isEmpty(), "dissimilar pair must not be split on declined cut: ${r.splits}")
        assertEquals(listOf("the", " ", "dog"), r.segments.map { it.text })
    }

    // ── Sol Low #9: caret passed for fresh sole claim (including empty-old) ──

    @Test
    fun `cursorIndex is passed to a fresh sole claimed word in both diff and empty-old paths`() {
        val seen = ArrayList<Int?>()
        val spy = object : MorphCutter {
            override val name: String = "cursor-spy"
            override fun claim(word: String, context: ClaimContext): Boolean = isNumericWord(word)
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> {
                seen.add(context.cursor)
                return NumbersCutter.segment(word, context)
            }
        }
        val old = segmentMorph("Total", en, MorphSegmenter, listOf(spy))
        seen.clear()
        diffMorph(old, "Total 123", en, MorphSegmenter, listOf(spy), cursorIndex = 8)
        assertEquals(listOf<Int?>(2), seen, "fresh sole claim must receive local cursor 8 - 6 = 2")

        seen.clear()
        diffMorph(emptyList(), "Total 123", en, MorphSegmenter, listOf(spy), cursorIndex = 8)
        assertEquals(listOf<Int?>(2), seen, "empty-old sole claim must receive local cursor 8 - 6 = 2")
    }

    // ── Deterministic cell-budget & probe-count bounds ──

    @Test
    fun `many 950-to-951-digit numbers share the update cell budget with NumbersCutter`() {
        val oldText = (0 until 20).joinToString(" ") { i -> "1" + "2".repeat(948) + "${i % 10}" }
        val newText = (0 until 20).joinToString(" ") { i -> "9" + "3".repeat(949) + "${(i + 1) % 10}" }
        val old = segmentMorph(oldText, en)
        val metrics = diffMorphWithMetrics(old, newText, en)
        assertEquals(newText, metrics.result.text)
        assertEquals(metrics.result.segments.size, metrics.result.segments.map { it.id }.toSet().size)
        assertTrue(
            metrics.lcsCellsUsed > 500_000L,
            "unequal-length numbers must genuinely enter numeric LCS, used only ${metrics.lcsCellsUsed}",
        )
        assertTrue(
            metrics.lcsCellsUsed <= MAX_LCS_CELLS,
            "NumbersCutter + word LCS must share MAX_LCS_CELLS=$MAX_LCS_CELLS, used ${metrics.lcsCellsUsed}",
        )
    }

    @Test
    fun `one 100000-char old word against 2500 short new words skips LCS via length ratio`() {
        val oldText = "a".repeat(100_000) + " anchor"
        val newText = (0 until 2_500).joinToString(" ") { "b$it" } + " anchor"
        val old = segmentMorph(oldText, en)
        val metrics = diffMorphWithMetrics(old, newText, en)
        assertEquals(newText, metrics.result.text)
        assertTrue(
            metrics.lcsCellsUsed <= MAX_LCS_CELLS,
            "length-ratio bound must keep cell usage well under cap, used ${metrics.lcsCellsUsed}",
        )
    }

    @Test
    fun `takeStaged stays O(n) in probes for repeated words and repeated tokens`() {
        val wordsPlugin = object : MorphCutter {
            override val name: String = "words"
            override fun claim(word: String, context: ClaimContext): Boolean = true
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> =
                listOf(MorphSegment(id = context.id(word), text = word))
        }
        val repeated = List(2_000) { "dup" }.joinToString(" ")
        val m1 = diffMorphWithMetrics(emptyList(), repeated, en, MorphSegmenter, listOf(wordsPlugin))
        assertEquals(repeated, m1.result.text)
        assertTrue(
            m1.idSuffixProbes <= 4_000L,
            "staged words plugin must stay O(n) in probes, made ${m1.idSuffixProbes}",
        )

        val tokensPlugin = object : MorphCutter {
            override val name: String = "tokens"
            override fun claim(word: String, context: ClaimContext): Boolean = word.contains('_')
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> {
                val out = ArrayList<MorphSegment>()
                var i = 0
                while (i < word.length) {
                    val j = word.indexOf('_', i)
                    if (j < 0) {
                        out.add(MorphSegment(id = context.id(word.substring(i)), text = word.substring(i)))
                        break
                    }
                    if (j > i) {
                        out.add(MorphSegment(id = context.id(word.substring(i, j)), text = word.substring(i, j)))
                    }
                    out.add(MorphSegment(id = context.id("_"), text = "_"))
                    i = j + 1
                }
                return out
            }
        }
        val manyUnderscores = (0 until 2_000).joinToString("_") { "x" }
        val m2 = diffMorphWithMetrics(emptyList(), manyUnderscores, en, MorphSegmenter, listOf(tokensPlugin))
        assertEquals(manyUnderscores, m2.result.text)
        assertTrue(
            m2.idSuffixProbes <= 4_000L,
            "staged tokens plugin with 2000 repeated '_' must stay O(n) in probes, made ${m2.idSuffixProbes}",
        )
    }

    // ── MorphDiffResult.text contract ──

    @Test
    fun `MorphDiffResult text matches joined segments even after transforming whole cut`() {
        val transformer = object : MorphCutter {
            override val name: String = "upper-whole"
            override fun whole(value: String, context: WholeContext): List<MorphSegment> =
                value.uppercase(en).mapIndexed { i, ch -> MorphSegment(id = context.id("$i"), text = ch.toString()) }
        }
        val r = diffMorph(emptyList(), "abc", en, MorphSegmenter, listOf(transformer))
        assertEquals("ABC", r.text)
        for (seg in r.segments) {
            assertEquals(seg.text, r.text.substring(seg.index, seg.end))
        }
    }

    // ── Expanded randomized chains: both segmenters, tabs/NBSP/CRLF, custom segment plugin, >MAX_LCS_CELLS, no-ops, surviving anchors ──

    @Test
    fun `randomized multi-step chain preserves invariants across both segmenters, mixed separators, custom plugin, no-ops, and large step`() {
        val customTagPlugin = object : MorphCutter {
            override val name: String = "tag"
            override fun claim(word: String, context: ClaimContext): Boolean = word.startsWith("#") && word.length > 1
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> = listOf(
                MorphSegment(id = context.id("#"), text = "#", kind = "tag-prefix"),
                MorphSegment(id = context.id(word.substring(1)), text = word.substring(1), kind = "tag-body"),
            )
        }
        val plugins = listOf(NumbersCutter, customTagPlugin)
        val tokens = listOf(
            "alpha", "beta", "123", "$45.67", "#news", "#v2", "e\u0301", "a\tb",
            "🇺🇸", "👨‍👩‍👧‍👦", "مرحبا", "भारत", "hello", "hella",
        )
        val seps = listOf(" ", "\u00A0", "\n", "\r\n", "  ")

        for (segmenter in listOf<Segmenter>(MorphSegmenter, SimpleSegmenter)) {
            val rng = kotlin.random.Random(20261211)
            var segs = segmentMorph("ANCHOR alpha 123", en, segmenter, plugins)

            for (step in 0 until 40) {
                val nextText = when (step) {
                    // Explicit no-op steps
                    5, 25 -> segs.joinToString("") { it.text }
                    // Explicit > MAX_LCS_CELLS step (1,010 words -> 1,010 words)
                    15 -> (0 until 1_010).joinToString(" ") { i -> "w$i" }
                    16 -> (0 until 1_010).joinToString(" ") { i -> if (i == 500) "edited" else "w$i" }
                    else -> {
                        val count = rng.nextInt(1, 7)
                        buildString {
                            append("ANCHOR")
                            for (k in 0 until count) {
                                append(seps[rng.nextInt(seps.size)])
                                append(tokens[rng.nextInt(tokens.size)])
                            }
                        }
                    }
                }

                val r = diffMorph(segs, nextText, en, segmenter, plugins)
                assertEquals(nextText, r.text, "step $step ($segmenter): text mismatch")

                // Unique non-empty IDs and contiguous offsets covering [0, nextText.length].
                val ids = HashSet<String>()
                var expectedOffset = 0
                for (s in r.segments) {
                    assertTrue(s.id.isNotEmpty(), "step $step: empty id")
                    assertTrue(s.text.isNotEmpty(), "step $step: empty text")
                    assertTrue(ids.add(s.id), "step $step: duplicate id ${s.id}")
                    assertEquals(expectedOffset, s.index, "step $step: non-contiguous offset")
                    assertEquals(s.text, r.text.substring(s.index, s.end))
                    expectedOffset = s.end
                }
                assertEquals(nextText.length, expectedOffset)

                // Exact no-op steps must report isEmpty.
                if (step == 5 || step == 25) {
                    assertTrue(r.isEmpty, "step $step ($segmenter): identical text must be empty")
                }

                // Surviving anchor checks when ANCHOR stayed at offset 0 on normal steps.
                if (step !in setOf(15, 16, 17)) {
                    val anchorPersist = r.persist.firstOrNull { it.new.text == "ANCHOR" && it.old.text == "ANCHOR" }
                    assertTrue(anchorPersist != null, "step $step ($segmenter): surviving ANCHOR should persist")
                }

                // On step 16 (> MAX_LCS_CELLS single-word edit), unchanged words must still persist.
                if (step == 16) {
                    assertTrue(
                        r.persist.count { it.new.text == "w0" } == 1,
                        "step 16 ($segmenter): unchanged w0 must persist across >MAX_LCS_CELLS fallback",
                    )
                }

                segs = r.segments
            }
        }
    }
}
