package des.c5inco.torph.plugins

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.morphPlugin
import des.c5inco.torph.core.TweenFrame
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private val parts = Regex("""^([^\p{Nd}]*)([0-9](?:[0-9.,]*[0-9])?)([^\p{Nd}]*)""")
private val englishNumber = Regex("""(?:[0-9]{1,3}(?:,[0-9]{3})++|[0-9]+)(?:\.[0-9]+)?""")
private val amountPrefix = Regex("""(?:[+−\p{Sc}-]\s*)++$""")

private class CountFigure(
    val core: String,
    val value: Double,
    private val positivePrefix: String,
    private val negativePrefix: String,
    private val after: String,
    private val negativeSuffix: String = after,
) {
    fun render(n: Double, format: NumberFormat): String {
        val digits = format.format(abs(n))
        val belowZero = n < 0 && digits.any { it in '1'..'9' }
        return if (belowZero) negativePrefix + digits + negativeSuffix else positivePrefix + digits + after
    }
}

private fun figure(text: String, firstOnly: Boolean = false): CountFigure? {
    val match = if (firstOnly) parts.find(text) else parts.matchEntire(text)
    val (before, core, after) = match?.destructured ?: return null
    if (!englishNumber.matches(core)) return null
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
        "" -> CountFigure(core, n, before, "$label-$prefix", after)
        "+" -> CountFigure(core, n, before, label + prefix.replace('+', '-'), after)
        else -> CountFigure(core, -n, label + prefix.replace(sign, ""), before, after)
    }
}

/** Count through English-style figures, using the destination's grouping and precision. */
public fun countup(time: Duration = 1000.milliseconds, steps: Int = 24): MorphPlugin =
    morphPlugin("countup", standard(), time to steps) {
        require(time.isFinite() && !time.isNegative() && steps > 0)
        tween { from, to, _ ->
            val a = figure(from) ?: return@tween null
            val b = figure(to) ?: return@tween null
            if (a.value == b.value) return@tween null
            val format = NumberFormat.getNumberInstance(Locale.US).apply {
                isGroupingUsed = ',' in b.core
                maximumFractionDigits = b.core.substringAfter('.', "").length
                minimumFractionDigits = maximumFractionDigits
                roundingMode = java.math.RoundingMode.HALF_UP
            }
            buildList<TweenFrame> {
                repeat(steps) { i ->
                    val t = 1.0 - (i + 1.0) / steps
                    val n = a.value + (b.value - a.value) * (1 - t * t * t)
                    val value = if (i == steps - 1) to else b.render(n, format)
                    if (lastOrNull()?.value != value) add(TweenFrame(value, (time * (i.toDouble() / steps)).inWholeMilliseconds))
                }
            }
        }
    }

// Prepare hooks have no locale. Normalize unambiguous symbols only, without guessing what a comma means.
private fun String.normalizeFigureSymbols(): String {
    if (all { it.code < 128 }) return this
    return buildString(length) {
        var i = 0
        while (i < this@normalizeFigureSymbols.length) {
            val cp = this@normalizeFigureSymbols.codePointAt(i)
            when (cp) {
                '−'.code -> append('-')
                '٫'.code -> append('.')
                '٬'.code -> append(',')
                else -> if (Character.isDigit(cp)) append(Character.digit(cp, 10)) else appendCodePoint(cp)
            }
            i += Character.charCount(cp)
        }
    }
}

internal fun firstFigureValue(text: String): Double =
    figure(text.normalizeFigureSymbols(), firstOnly = true)?.value ?: Double.NaN

/** Flash arriving ink green on an increase and red on a decrease. */
public fun trend(up: Color = Color(0xff4ade80), down: Color = Color(0xffff6b6b)): MorphPlugin =
    morphPlugin("trend", standard(), up to down) {
        prepare {
            val a = figure(it.fromText.normalizeFigureSymbols())?.value
            val b = figure(it.toText.normalizeFigureSymbols())?.value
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
