package des.c5inco.torph.compose

private const val COMBINING_ENCLOSING_KEYCAP = 0x20E3
private const val VARIATION_SELECTOR_START = 0xFE00
private const val VARIATION_SELECTOR_END = 0xFE0F
private const val VARIATION_SELECTOR_SUPPLEMENT_START = 0xE0100
private const val VARIATION_SELECTOR_SUPPLEMENT_END = 0xE01EF

internal fun isVariationSelector(codePoint: Int): Boolean =
    codePoint in VARIATION_SELECTOR_START..VARIATION_SELECTOR_END ||
        codePoint in VARIATION_SELECTOR_SUPPLEMENT_START..VARIATION_SELECTOR_SUPPLEMENT_END

internal fun isCombiningMark(codePoint: Int): Boolean = when (Character.getType(codePoint)) {
    Character.NON_SPACING_MARK.toInt(),
    Character.ENCLOSING_MARK.toInt(),
    Character.COMBINING_SPACING_MARK.toInt(),
    -> true
    else -> false
}

internal fun containsCombiningOrKeycapMark(word: String): Boolean {
    var i = 0
    while (i < word.length) {
        val cp = word.codePointAt(i)
        if (cp == COMBINING_ENCLOSING_KEYCAP || isVariationSelector(cp) || isCombiningMark(cp)) return true
        i += Character.charCount(cp)
    }
    return false
}
