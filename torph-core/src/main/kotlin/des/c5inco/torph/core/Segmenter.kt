package des.c5inco.torph.core

import java.util.Locale

/**
 * Locale-aware text boundary provider. The Compose module supplies an ICU-backed
 * implementation; tests can use [MorphSegmenter].
 */
public interface Segmenter {
    /** Grapheme cluster ranges covering [text] in order, each `start until end`. */
    public fun graphemes(text: String, locale: Locale): List<IntRange>

    /** Word ranges covering [text] in order. Whitespace and punctuation are returned as their own ranges. */
    public fun words(text: String, locale: Locale): List<IntRange>
}
