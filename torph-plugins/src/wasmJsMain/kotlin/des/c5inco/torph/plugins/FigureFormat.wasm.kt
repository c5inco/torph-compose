package des.c5inco.torph.plugins

import des.c5inco.torph.core.MorphLocale
import des.c5inco.torph.core.formatNumber

internal actual fun rootLocale(): MorphLocale = MorphLocale.ROOT

internal actual fun zeroDigit(locale: MorphLocale): Char = formatNumber(0, locale = locale).first()

private fun formatter(tag: String, grouping: Boolean, precision: Int): JsAny =
    js(
        """
    new Intl.NumberFormat([tag,'en-US'], {useGrouping: grouping, minimumFractionDigits: precision, maximumFractionDigits: precision})
"""
    )

private fun format(formatter: JsAny, value: Double): String = js("formatter.format(value)")

internal actual fun figureFormatter(
    locale: MorphLocale,
    grouping: Boolean,
    precision: Int,
): (Double) -> String {
    val formatter = formatter(locale.tag, grouping, precision.coerceAtMost(100))
    return { format(formatter, it) }
}
