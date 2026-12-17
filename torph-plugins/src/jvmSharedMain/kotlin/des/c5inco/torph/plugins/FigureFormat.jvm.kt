package des.c5inco.torph.plugins

import java.math.RoundingMode
import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.util.Locale

internal actual fun rootLocale(): Locale = Locale.ROOT

internal actual fun zeroDigit(locale: Locale): Char =
    DecimalFormatSymbols.getInstance(locale).zeroDigit

internal actual fun figureFormatter(
    locale: Locale,
    grouping: Boolean,
    precision: Int,
): (Double) -> String {
    val format =
        NumberFormat.getNumberInstance(locale).apply {
            isGroupingUsed = grouping
            maximumFractionDigits = precision
            minimumFractionDigits = maximumFractionDigits
            roundingMode = RoundingMode.HALF_UP
        }
    return format::format
}
