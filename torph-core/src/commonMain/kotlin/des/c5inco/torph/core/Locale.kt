package des.c5inco.torph.core

/** The characters a locale uses to write numbers. */
public data class NumberSymbols(
    val decimalSeparator: Char,
    val groupingSeparator: Char,
    val minusSign: Char,
) {
    public companion object {
        public fun forLocale(locale: MorphLocale): NumberSymbols = symbols(locale)
    }
}

internal expect fun symbols(locale: MorphLocale): NumberSymbols

/** Formats with grouping and half-up rounding, using exactly [decimals] digits or up to three when omitted. */
public expect fun formatNumber(value: Number, decimals: Int? = null, locale: MorphLocale = defaultLocale()): String
