package des.c5inco.torph.compose

import des.c5inco.torph.core.Segmenter
import java.util.Locale

/** [Segmenter] backed by ICU's grapheme and word `BreakIterator`s. One iterator pair is cached per locale. */
public expect class IcuSegmenter() : Segmenter {
    override fun graphemes(text: String, locale: Locale): List<IntRange>

    override fun words(text: String, locale: Locale): List<IntRange>

    internal val pluginCuts: Segmenter
}

internal fun asciiCuts(icu: Segmenter): Segmenter = object : Segmenter by icu {
    private val shortRanges = arrayOfNulls<List<IntRange>>(33)

    override fun graphemes(text: String, locale: Locale): List<IntRange> {
        if (text.any { it.code >= 128 || it == '\r' }) return icu.graphemes(text, locale)
        val n = text.length
        return shortRanges.getOrNull(n) ?: List(n) { it..it }.also {
            if (n < shortRanges.size) shortRanges[n] = it
        }
    }
}
