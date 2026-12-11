package des.c5inco.torph.compose

import des.c5inco.torph.core.Segmenter
import java.util.Locale

/**
 * Cuts text per grapheme for a plugin's `letters`, keeping a word with a letter in a script that
 * shapes letters together (Arabic, Indic scripts, Thai and others) whole, as `Segmentation.AUTO` does.
 * Graphemes are cut first and only whole graphemes merge, so a word boundary inside a grapheme, such
 * as a ZWJ emoji's, never splits it. Above `maxSegments` the engine still falls back to words.
 */
internal class LetterSegmenter(private val inner: Segmenter) : Segmenter {
    override fun graphemes(text: String, locale: Locale): List<IntRange> {
        val graphemes = inner.graphemes(text, locale)
        val words = inner.words(text, locale)
        val out = ArrayList<IntRange>(graphemes.size)
        var w = 0
        var checkedWord = -1
        var shapes = false
        var i = 0
        while (i < graphemes.size) {
            val g = graphemes[i]
            while (w < words.size && words[w].last < g.first) w++
            if (w < words.size && words[w].first <= g.first) {
                if (checkedWord != w) {
                    checkedWord = w
                    shapes = shapesLetters(text, words[w])
                }
                if (shapes) {
                    // Every grapheme that starts in the word joins it.
                    val word = words[w]
                    var end = g.last
                    var j = i + 1
                    while (j < graphemes.size && graphemes[j].first <= word.last) end = graphemes[j++].last
                    out.add(g.first..end)
                    i = j
                    continue
                }
            }
            out.add(g)
            i++
        }
        return out
    }

    override fun words(text: String, locale: Locale): List<IntRange> = inner.words(text, locale)
}

/** Scripts whose letters shape together, as torph-core's `Segmentation.AUTO` lists them. */
private val shapingScripts: Set<Character.UnicodeScript> = setOf(
    Character.UnicodeScript.ARABIC, Character.UnicodeScript.SYRIAC, Character.UnicodeScript.NKO,
    Character.UnicodeScript.DEVANAGARI, Character.UnicodeScript.BENGALI, Character.UnicodeScript.GURMUKHI,
    Character.UnicodeScript.GUJARATI, Character.UnicodeScript.ORIYA, Character.UnicodeScript.TAMIL,
    Character.UnicodeScript.TELUGU, Character.UnicodeScript.KANNADA, Character.UnicodeScript.MALAYALAM,
    Character.UnicodeScript.SINHALA, Character.UnicodeScript.THAI, Character.UnicodeScript.LAO,
    Character.UnicodeScript.KHMER, Character.UnicodeScript.MYANMAR, Character.UnicodeScript.TIBETAN,
    Character.UnicodeScript.MONGOLIAN, Character.UnicodeScript.HEBREW,
)

/** True when any letter of [text] in [range] is in a shaping script, not only its first. */
private fun shapesLetters(text: String, range: IntRange): Boolean {
    var i = range.first
    while (i <= range.last) {
        val cp = text.codePointAt(i)
        if (Character.isLetter(cp)) {
            val script = try { Character.UnicodeScript.of(cp) } catch (_: IllegalArgumentException) { null }
            if (script in shapingScripts) return true
        }
        i += Character.charCount(cp)
    }
    return false
}
