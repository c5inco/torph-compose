package des.c5inco.torph.core

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.util.Locale

/** The characters a locale uses to write numbers. */
public data class NumberSymbols(
    val decimalSeparator: Char,
    val groupingSeparator: Char,
    val minusSign: Char,
) {
    public companion object {
        private val cache = HashMap<Locale, NumberSymbols>()

        public fun forLocale(locale: Locale): NumberSymbols = synchronized(cache) {
            cache.getOrPut(locale) {
                val s = DecimalFormatSymbols.getInstance(locale)
                NumberSymbols(
                    decimalSeparator = s.decimalSeparator,
                    groupingSeparator = s.groupingSeparator,
                    minusSign = s.minusSign,
                )
            }
        }
    }
}

/**
 * Formats [value] the way `Intl.NumberFormat` would for [locale]: grouping on, half-up rounding,
 * and exactly [decimals] fraction digits, or when [decimals] is null (torph's default) as many as
 * needed up to 3. NaN and infinities use the locale's own symbols, as Intl does: `NaN`, `∞` and `-∞` in English.
 */
public fun formatNumber(value: Number, decimals: Int? = null, locale: Locale = Locale.getDefault()): String {
    val format = NumberFormat.getNumberInstance(locale)
    format.isGroupingUsed = true
    format.minimumFractionDigits = decimals ?: 0
    format.maximumFractionDigits = decimals ?: 3
    format.roundingMode = RoundingMode.HALF_UP
    // Round the shortest decimal form, as Intl does: 1.005 is 1.00499999... in binary, but Intl
    // (and so torph) formats it as 1.01 with two decimals.
    val v: Number = when (value) {
        is Float -> if (value.isFinite()) BigDecimal(value.toString()) else value
        is Double -> if (value.isFinite()) BigDecimal.valueOf(value) else value
        else -> value
    }
    return format.format(v)
}
