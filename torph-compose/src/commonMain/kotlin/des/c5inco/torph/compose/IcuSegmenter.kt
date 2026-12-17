package des.c5inco.torph.compose

import des.c5inco.torph.core.Segmenter
import des.c5inco.torph.core.MorphLocale as Locale

/** Uses ICU's grapheme and word iterators on Android and Desktop, and Intl.Segmenter on the web. */
public expect class IcuSegmenter() : Segmenter {
    override fun graphemes(text: String, locale: Locale): List<IntRange>

    override fun words(text: String, locale: Locale): List<IntRange>

    /** Cuts for plugin morphs: ASCII graphemes without asking ICU. */
    internal val pluginCuts: Segmenter
}

// Affinity, splitting and emission repeatedly ask for the same short word boundaries.
// ASCII has just one multi-code-unit grapheme (CRLF). Keep ICU for everything else.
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
