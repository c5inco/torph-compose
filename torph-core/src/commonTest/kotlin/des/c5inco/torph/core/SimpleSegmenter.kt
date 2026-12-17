package des.c5inco.torph.core

/**
 * Dependency-free [Segmenter]: graphemes are code points plus trailing combining marks / variation
 * selectors / ZWJ sequences; words are runs of letters+digits, runs of whitespace, or single other chars.
 * Adequate for tests and for Latin text; use the ICU segmenter in production.
 */
internal object SimpleSegmenter : Segmenter {
    override fun graphemes(text: String, locale: MorphLocale): List<IntRange> {
        val out = ArrayList<IntRange>(text.length)
        var i = 0
        while (i < text.length) {
            val start = i
            var cp = text.scalarAt(i)
            i += scalarSize(cp)
            // Absorb extenders: combining marks, variation selectors, ZWJ + next, emoji modifiers.
            while (i < text.length) {
                cp = text.scalarAt(i)
                val extend = mark(cp) ||
                    cp in 0xFE00..0xFE0F || cp in 0x1F3FB..0x1F3FF || cp == 0x200D
                if (!extend) break
                i += scalarSize(cp)
                if (cp == 0x200D && i < text.length) {
                    i += scalarSize(text.scalarAt(i))
                }
            }
            out.add(start until i)
        }
        return out
    }

    override fun words(text: String, locale: MorphLocale): List<IntRange> {
        val out = ArrayList<IntRange>()
        var i = 0
        while (i < text.length) {
            val start = i
            val cp = text.scalarAt(i)
            val cls = classify(cp)
            i += scalarSize(cp)
            if (cls != 2) {
                while (i < text.length) {
                    val next = text.scalarAt(i)
                    if (classify(next) != cls) break
                    i += scalarSize(next)
                }
            }
            out.add(start until i)
        }
        return out
    }

    private fun classify(cp: Int): Int = when {
        letterOrDigit(cp) || (mark(cp) && !spacingOrEnclosing(cp)) ||
            cp == '\''.code || cp == 0x2019 -> 0
        space(cp) -> 1
        else -> 2
    }
}
