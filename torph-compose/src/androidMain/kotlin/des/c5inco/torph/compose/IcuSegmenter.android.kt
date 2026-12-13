package des.c5inco.torph.compose

import android.icu.text.BreakIterator
import android.icu.util.ULocale
import des.c5inco.torph.core.Segmenter
import java.util.Locale

/** [Segmenter] backed by Android's framework ICU [BreakIterator]s. One iterator pair is cached per locale. */
public actual class IcuSegmenter actual constructor() : Segmenter {
    private class Iterators(val grapheme: BreakIterator, val word: BreakIterator)

    private val cache = HashMap<Locale, Iterators>()

    private fun iterators(locale: Locale): Iterators = cache.getOrPut(locale) {
        val ul = ULocale.forLocale(locale)
        Iterators(BreakIterator.getCharacterInstance(ul), BreakIterator.getWordInstance(ul))
    }

    public actual override fun graphemes(text: String, locale: Locale): List<IntRange> = ranges(iterators(locale).grapheme, text)

    public actual override fun words(text: String, locale: Locale): List<IntRange> = ranges(iterators(locale).word, text)

    internal actual val pluginCuts: Segmenter = asciiCuts(this)

    private fun ranges(it: BreakIterator, text: String): List<IntRange> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<IntRange>(text.length)
        it.setText(text)
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) {
            if (end == text.length || !continuesCluster(text, end)) {
                out.add(start until end)
                start = end
            }
            end = it.next()
        }
        return out
    }

    // Older ICU versions can break an emoji sequence even before the word is cut into letters.
    private fun continuesCluster(text: String, index: Int): Boolean {
        if (text[index - 1] == '\u200D') return true
        val cp = text.codePointAt(index)
        if (cp < 0x300) return false
        return cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF || cp in 0x1F3FB..0x1F3FF ||
            when (Character.getType(cp)) {
                Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(),
                Character.ENCLOSING_MARK.toInt() -> true
                else -> false
            }
    }
}
