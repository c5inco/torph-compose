package des.c5inco.torph.core

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class ShapingBoundaryTest {
    @Test fun lettersKeepSafeWordBreaksAfterSpacingMarks() {
        assertEquals(listOf("का", "नाम"), suppliedWords("कानाम", listOf(0..1, 2..4)))
    }

    @Test fun lettersKeepUnreportedGraphemesAroundShapingWords() {
        assertEquals(listOf("!", "नाम", "?"), suppliedWords("!नाम?", listOf(1..3)))
    }

    @Test fun repairStartInsidePrependClusterWithoutJoiningSafeWords() {
        assertEquals(listOf("\u0600ب", "का", "नाम"), suppliedWords("\u0600بकानाम", listOf(1..1, 2..3, 4..6)))
    }

    private fun suppliedWords(value: String, ranges: List<IntRange>): List<String> {
        val segmenter = object : Segmenter by MorphSegmenter {
            override fun words(text: String, locale: Locale) = ranges
        }
        val letters = object : MorphCutter {
            override val name = "letters"
            override val letters = true
        }
        return segmentMorph(value, Locale.ROOT, segmenter, listOf(letters)).map { it.text }
    }
}
