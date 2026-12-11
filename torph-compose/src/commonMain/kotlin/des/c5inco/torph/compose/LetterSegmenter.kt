package des.c5inco.torph.compose

import des.c5inco.torph.core.Segmenter
import des.c5inco.torph.core.needsWordSegmentation
import java.util.Locale

/**
 * Cuts text per grapheme for a plugin's `letters`, keeping a word in a script that shapes letters
 * together (Arabic, Indic scripts, Thai and others) whole, as `Segmentation.AUTO` does for one word.
 */
internal class LetterSegmenter(private val inner: Segmenter) : Segmenter {
    override fun graphemes(text: String, locale: Locale): List<IntRange> {
        val out = ArrayList<IntRange>(text.length)
        for (w in inner.words(text, locale)) {
            val word = text.substring(w.first, w.last + 1)
            if (needsWordSegmentation(word)) {
                out.add(w)
            } else {
                for (g in inner.graphemes(word, locale)) out.add((g.first + w.first)..(g.last + w.first))
            }
        }
        return out
    }

    override fun words(text: String, locale: Locale): List<IntRange> = inner.words(text, locale)
}
