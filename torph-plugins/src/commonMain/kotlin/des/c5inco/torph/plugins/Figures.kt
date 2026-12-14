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

private val parts = Regex("""^([^0-9]*)([0-9](?:[0-9.,]*[0-9])?)([^0-9]*)$""")
private class CountFigure(val before: String, val core: String, val after: String, val value: Double)

private fun figure(text: String): CountFigure? {
    val (before, core, after) = parts.matchEntire(text)?.destructured ?: return null
    val n = core.replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
    return CountFigure(before, core, after, if (before.any { it in "-−(" }) -n else n)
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
            val prefix = b.before.replaceFirst(Regex("[-−]"), "")
            buildList<TweenFrame> {
                repeat(steps) { i ->
                    val t = 1.0 - (i + 1.0) / steps
                    val n = a.value + (b.value - a.value) * (1 - t * t * t)
                    val value = if (i == steps - 1) to else
                        (if (n < 0) "-" else "") + prefix + format.format(abs(n)) + b.after
                    if (lastOrNull()?.value != value) add(TweenFrame(value, (time * (i.toDouble() / steps)).inWholeMilliseconds))
                }
            }
        }
    }

/** Flash arriving ink green on an increase and red on a decrease. */
public fun trend(up: Color = Color(0xff4ade80), down: Color = Color(0xffff6b6b)): MorphPlugin =
    morphPlugin("trend", standard(), up to down) {
        prepare {
            fun read(s: String) = s.filter { c -> c in "0123456789.-" }.toDoubleOrNull()
            val a = read(it.fromText); val b = read(it.toText)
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
