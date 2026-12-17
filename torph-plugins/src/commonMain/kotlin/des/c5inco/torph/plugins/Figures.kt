package des.c5inco.torph.plugins

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.morphPlugin
import des.c5inco.torph.core.MorphLocale
import des.c5inco.torph.core.NumberSymbols
import des.c5inco.torph.core.TweenFrame
import des.c5inco.torph.core.formatNumber
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

internal expect fun rootLocale(): MorphLocale
internal expect fun zeroDigit(locale: MorphLocale): Char
internal expect fun figureFormatter(locale: MorphLocale, grouping: Boolean, precision: Int): (Double) -> String

private val decimalDigit = Regex("""\p{Nd}""")
private val normalizedNumber = Regex("""[0-9]++(?:,[0-9]++)*+(?:\.[0-9]+)?""")
private val amountPrefix = Regex("""(?:[+−\p{Sc}-]\s*)++$""")

private class CountFigure(
    val core: String,
    val value: Double,
    private val positivePrefix: String,
    private val negativePrefix: String,
    private val after: String,
    private val negativeSuffix: String = after,
) {
    fun render(n: Double, format: (Double) -> String): String {
        val digits = format(abs(n))
        val belowZero = n < 0 && digits.any { it.digitToIntOrNull() in 1..9 }
        return if (belowZero) negativePrefix + digits + negativeSuffix else positivePrefix + digits + after
    }
}

// Java's groupingSize only describes the rightmost group. Android can emit a different
// repeating width to its left, even for a locale that uses groups of three on Desktop.
internal fun validGrouping(integer: String, sample: String, separator: Char): Boolean {
    val pattern = sample.split(separator)
    if (pattern.size < 3) return false
    val primary = pattern.last().length
    val secondary = pattern[pattern.lastIndex - 1].length
    val groups = integer.split(',')
    return groups.last().length == primary && groups.first().length in 1..secondary &&
        (1 until groups.lastIndex).all { groups[it].length == secondary }
}

// NumberFormat.parse accepts partial input and misplaced grouping. Validate the whole amount
// in a canonical alphabet, leaving the original label, sign and currency spelling untouched.
private fun figure(text: String, locale: MorphLocale, firstOnly: Boolean = false): CountFigure? {
    val start = decimalDigit.find(text)?.range?.first ?: return null
    val symbols = NumberSymbols.forLocale(locale)
    val before = text.substring(0, start)
    val separators = ".,٫٬${symbols.decimalSeparator}${symbols.groupingSeparator}"
    if (before.isNotEmpty() && before.last() in separators && !before.last().isWhitespace()) return null
    var end = start
    val zero = text[start] - (text[start].digitToIntOrNull() ?: return null)
    if (zero != '0' && zero != zeroDigit(locale)) return null
    val core = buildString {
        while (end < text.length) {
            val c = text[end]
            when {
                c - zero in 0..9 -> append(c - zero)
                c == symbols.decimalSeparator -> append('.')
                c == symbols.groupingSeparator -> {
                    if (c.isWhitespace() && text.getOrNull(end + 1)?.isDigit() != true) break
                    append(',')
                }
                c.isDigit() || (c in separators && !c.isWhitespace()) -> return null
                else -> break
            }
            end++
        }
    }
    val after = text.substring(end)
    if (!firstOnly && decimalDigit.containsMatchIn(after)) return null
    if (after.isNotEmpty() && after.first() in "+-−") return null
    if (!normalizedNumber.matches(core)) return null
    if (',' in core) {
        val sample = formatNumber(123456789012345L, locale = locale)
        if (!validGrouping(core.substringBefore('.'), sample, symbols.groupingSeparator)) return null
    }
    val n = core.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
    val prefix = amountPrefix.find(before)?.value.orEmpty()
    val label = before.dropLast(prefix.length)
    val sign = prefix.filter { it in "+-−" }
    if (sign.length > 1) return null
    if (label.endsWith('(') && after.startsWith(')')) {
        if (sign.isNotEmpty()) return null
        return CountFigure(core, -n, label.dropLast(1) + prefix, before, after.drop(1), after)
    }
    return when (sign) {
        "" -> CountFigure(core, n, before, label + symbols.minusSign + prefix, after)
        "+" -> CountFigure(core, n, before, label + prefix.replace('+', symbols.minusSign), after)
        else -> CountFigure(core, -n, label + prefix.replace(sign, ""), before, after)
    }
}

/** Count in the configured locale, using the destination's grouping and precision. */
public fun countup(time: Duration = 1000.milliseconds, steps: Int = 24): MorphPlugin =
    morphPlugin("countup", standard(), time to steps) {
        require(time.isFinite() && !time.isNegative() && steps > 0)
        tween { from, to, context ->
            val a = figure(from, context.locale) ?: return@tween null
            val b = figure(to, context.locale) ?: return@tween null
            if (a.value == b.value || !(b.value - a.value).isFinite()) return@tween null
            val format = figureFormatter(context.locale, ',' in b.core, b.core.substringAfter('.', "").length)
            buildList<TweenFrame> {
                repeat(steps) { i ->
                    val t = 1.0 - (i + 1.0) / steps
                    val n = a.value + (b.value - a.value) * (1 - t * t * t)
                    val value = if (i == steps - 1) to else b.render(n, format)
                    if (lastOrNull()?.value != value) add(TweenFrame(value, time * (i.toDouble() / steps)))
                }
            }
        }
    }

internal fun firstFigureValue(text: String, locale: MorphLocale): Double =
    figure(text, locale, firstOnly = true)?.value ?: Double.NaN

/** Flash arriving ink green on an increase and red on a decrease. */
public fun trend(up: Color = Color(0xff4ade80), down: Color = Color(0xffff6b6b)): MorphPlugin =
    morphPlugin("trend", standard(), up to down) {
        prepare {
            val a = figure(it.fromText, it.locale)?.value
            val b = figure(it.toText, it.locale)?.value
            if (a == null || b == null || a == b) null else if (a < b) up else down
        }
        decorate {
            enter {
                val tint = state as? Color ?: return@enter
                from(duration = duration * 2.5, ease = EaseIn) { effect = 1f }
                draw { it.content(lerp(it.color, tint, it.amount)) }
            }
        }
    }
