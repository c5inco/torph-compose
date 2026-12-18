package des.c5inco.torph.demo.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.unit.em
import des.c5inco.torph.compose.MorphAutoSize
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.MorphEasings
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.plugins.*
import kotlin.time.Duration.Companion.milliseconds

internal class Dial(
    val label: String,
    val range: IntRange,
    val unit: String,
    val state: MutableIntState,
) {
    val value get() = state.intValue
    val fraction get() = value / 100f
}

@Composable
internal fun rememberDial(label: String, initial: Int, range: IntRange, unit: String = ""): Dial {
    val state = rememberSaveable { mutableIntStateOf(initial) }
    return remember { Dial(label, range, unit, state) }
}

internal class Effect(
    val expression: String,
    val plugins: List<MorphPlugin>,
    vararg val dials: Dial,
)

private const val ScrambleRate = 40
private const val LookalikeRate = 80
private const val Keystroke = 45
private const val CountTime = 1000

internal fun MorphPlugin.halfSpeedPreset(): MorphPlugin = when (name) {
    "scramble" -> scramble(rate = (ScrambleRate * 2).milliseconds)
    "lookalike" -> lookalike(rate = (LookalikeRate * 2).milliseconds)
    "typewriter" -> typewriter((Keystroke * 2).milliseconds)
    "countup" -> countup((CountTime * 2).milliseconds)
    else -> this
}

// Keep the constructor and its Kotlin spelling side by side. Absolute plugin clocks need
// slowing independently of TextMorph's duration; fractional delays already track it.
@Composable
internal fun effectSettings(plugin: MorphPlugin, speedFactor: Int): Effect = when (plugin.name) {
    "scale" -> {
        val from = rememberDial("Starting scale", 60, 0..100, "%")
        Effect("scale(${from.fraction}f)", listOf(scale(from.fraction)), from)
    }
    "wave" -> {
        val height = rememberDial("Height", 60, 0..200, "% em")
        val stagger = rememberDial("Stagger", 12, 0..30, "%")
        Effect(
            "wave(height = ${height.fraction}.em, stagger = ${stagger.fraction}f)",
            listOf(wave(height.fraction.em, stagger.fraction)), height, stagger,
        )
    }
    "inflate" -> {
        val overshoot = rememberDial("Overshoot", 20, 0..100, "%")
        val stagger = rememberDial("Stagger", 10, 0..30, "%")
        Effect(
            "inflate(overshoot = ${overshoot.fraction}f, stagger = ${stagger.fraction}f)",
            listOf(inflate(overshoot.fraction, stagger.fraction)), overshoot, stagger,
        )
    }
    "scramble" -> {
        val rate = rememberDial("Rate", ScrambleRate, 10..200, " ms")
        val stagger = rememberDial("Stagger", 8, 0..50, "%")
        val ms = rate.value * speedFactor
        Effect(
            "scramble(rate = $ms.milliseconds, stagger = ${stagger.fraction}f)",
            listOf(scramble(rate = ms.milliseconds, stagger = stagger.fraction)), rate, stagger,
        )
    }
    "lookalike" -> {
        val rate = rememberDial("Rate", LookalikeRate, 10..200, " ms")
        val ms = rate.value * speedFactor
        Effect("lookalike(rate = $ms.milliseconds)", listOf(lookalike(rate = ms.milliseconds)), rate)
    }
    "typewriter" -> {
        val stroke = rememberDial("Keystroke", Keystroke, 10..200, " ms")
        val ms = stroke.value * speedFactor
        Effect("typewriter(keystroke = $ms.milliseconds)", listOf(typewriter(ms.milliseconds)), stroke)
    }
    "countup" -> {
        val time = rememberDial("Count time", CountTime, 100..3000, " ms")
        val steps = rememberDial("Steps", 24, 2..60)
        val ms = time.value * speedFactor
        Effect("countup(time = $ms.milliseconds, steps = ${steps.value})",
            listOf(countup(ms.milliseconds, steps.value)), time, steps)
    }
    "squash" -> {
        val stretch = rememberDial("Stretch", 50, 0..100, "%")
        val hop = rememberDial("Hop", 60, 0..200, "% em")
        Effect("squash(stretch = ${stretch.fraction}f, hop = ${hop.fraction}.em)",
            listOf(squash(stretch.fraction, hop.fraction.em)), stretch, hop)
    }
    "mask" -> {
        val stagger = rememberDial("Stagger", 4, 0..25, "%")
        Effect("mask(stagger = ${stagger.fraction}f)", listOf(mask(stagger = stagger.fraction)), stagger)
    }
    "flap" -> {
        val flips = rememberDial("Flips", 6, 1..20)
        Effect("flap(flips = ${flips.value})", listOf(flap(flips = flips.value)), flips)
    }
    "glitch" -> {
        val cuts = rememberDial("Cuts", 7, 1..20)
        Effect("glitch(cuts = ${cuts.value})", listOf(glitch(cuts = cuts.value)), cuts)
    }
    "reveal" -> {
        val stagger = rememberDial("Stagger", 8, 0..30, "%")
        Effect("reveal(stagger = ${stagger.fraction}f)", listOf(reveal(stagger.fraction)), stagger)
    }
    "ripple" -> {
        val spread = rememberDial("Spread", 6, 0..30, "%")
        Effect("ripple(spread = ${spread.fraction}f)", listOf(ripple(spread.fraction)), spread)
    }
    "shatter" -> {
        val spread = rememberDial("Spread", 50, 0..100, "%")
        Effect("shatter(spread = ${spread.fraction}f)", listOf(shatter(spread.fraction)), spread)
    }
    "dissolve" -> {
        val grain = rememberDial("Grain", 30, 5..100, "%")
        Effect("dissolve(grain = ${grain.fraction}f)", listOf(dissolve(grain.fraction)), grain)
    }
    "rows" -> Effect("rows { it.substringBefore(' ') }", listOf(plugin))
    else -> Effect("${plugin.name}()", listOf(plugin))
}

internal enum class Curve(val easing: MorphEase.Curve) {
    Default(MorphEase.Curve()),
    EaseOutQuint(MorphEase.Curve(MorphEasings.EaseOutQuint)),
    EaseInOutCubic(MorphEase.Curve(MorphEasings.EaseInOutCubic)),
    EaseOutBack(MorphEase.Curve(MorphEasings.EaseOutBack)),
    Material(MorphEase.Curve(MorphEasings.Material)),
    Linear(MorphEase.Curve(MorphEasings.Linear)),
}

// Scale frequency without changing the damping ratio.
internal fun MorphEase.Spring.slowed(factor: Int) =
    copy(stiffness = stiffness / (factor * factor), damping = damping / factor)

internal data class Timing(val durationMs: Int, val curve: Curve, val spring: MorphEase.Spring?) {
    val ease get() = spring ?: curve.easing
}

internal fun Float.spLiteral(): String = toString().removeSuffix(".0")

internal fun snippet(
    start: String,
    end: String,
    effect: Effect,
    timing: Timing,
    localeArgument: String?,
    sizing: MorphAutoSize?,
    maxHeightDp: Int? = null,
    fontLabel: String? = null,
): String = buildString {
    appendLine("val start = ${start.kotlinLiteral()}")
    appendLine("val end = ${end.kotlinLiteral()}")
    appendLine("var text by remember { mutableStateOf(start) }")
    appendLine("LaunchedEffect(Unit) {")
    appendLine("    withFrameNanos { }")
    appendLine("    text = end")
    appendLine("}")
    appendLine("TextMorph(")
    appendLine("    text = text,")
    if (sizing != null) {
        val heightMod = if (maxHeightDp != null) ".heightIn(max = $maxHeightDp.dp)" else ""
        appendLine("    modifier = Modifier.widthIn(max = $AutoSizeWidthDp.dp)$heightMod,")
        val maxLines = when {
            '\n' !in start && '\n' !in end -> 1
            sizing is MorphAutoSize.Styles -> maxOf(start.count { it == '\n' }, end.count { it == '\n' }) + 1
            else -> null
        }
        if (maxLines != null) appendLine("    maxLines = $maxLines,")
        when (sizing) {
            is MorphAutoSize.StepBased -> {
                appendLine("    autoSize = MorphAutoSize.StepBased(")
                appendLine("        minFontSize = ${sizing.minFontSize.value.toInt()}.sp,")
                appendLine("        maxFontSize = ${sizing.maxFontSize.value.toInt()}.sp,")
                appendLine("        stepSize = ${sizing.stepSize.value.spLiteral()}.sp,")
                appendLine("    ),")
            }
            is MorphAutoSize.Presets -> {
                val list = sizing.sizes.joinToString(", ") { "${it.value.spLiteral()}.sp" }
                appendLine("    autoSize = MorphAutoSize.Presets(listOf($list)),")
            }
            is MorphAutoSize.Styles -> {
                if (fontLabel != null) {
                    appendLine("    // Preview uses $fontLabel; pass your app's style/FontFamily to match rung breakpoints.")
                }
                appendLine("    autoSize = MorphAutoSize.Styles(")
                appendLine("        listOf(")
                for (s in sizing.styles) {
                    val parts = buildList {
                        if (s.fontSize.isSp) add("fontSize = ${s.fontSize.value.spLiteral()}.sp")
                        if (s.lineHeight.isSp) add("lineHeight = ${s.lineHeight.value.spLiteral()}.sp")
                        s.fontWeight?.let { w -> add("fontWeight = ${w.kotlinExpression()}") }
                        if (s.letterSpacing.isSp && s.letterSpacing.value != 0f) {
                            val lit = s.letterSpacing.value.spLiteral()
                            add("letterSpacing = ${if (s.letterSpacing.value < 0f) "($lit)" else lit}.sp")
                        }
                    }
                    appendLine("            TextStyle(${parts.joinToString(", ")}),")
                }
                appendLine("        ),")
                appendLine("    ),")
            }
        }
    }
    if (localeArgument != null) appendLine("    $localeArgument")
    val spring = timing.spring
    if (spring == null) {
        appendLine("    duration = ${timing.durationMs}.milliseconds,")
        appendLine("    ease = MorphEase.Curve(MorphEasings.${timing.curve}),")
    } else {
        appendLine("    ease = MorphEase.Spring(")
        appendLine("        stiffness = ${spring.stiffness}f,")
        appendLine("        damping = ${spring.damping}f,")
        appendLine("        mass = ${spring.mass}f,")
        appendLine("    ),")
    }
    if (effect.plugins.isEmpty()) appendLine("    plugins = emptyList(),")
    else {
        appendLine("    plugins = listOf(")
        appendLine(effect.expression.prependIndent("        "))
        appendLine("    ),")
    }
    append(")")
}

private fun androidx.compose.ui.text.font.FontWeight.kotlinExpression(): String = when (this) {
    androidx.compose.ui.text.font.FontWeight.Bold -> "FontWeight.Bold"
    androidx.compose.ui.text.font.FontWeight.SemiBold -> "FontWeight.SemiBold"
    androidx.compose.ui.text.font.FontWeight.Medium -> "FontWeight.Medium"
    androidx.compose.ui.text.font.FontWeight.Normal -> "FontWeight.Normal"
    else -> if (weight in 100..900 && weight % 100 == 0) "FontWeight.W$weight" else "FontWeight($weight)"
}

private fun String.kotlinLiteral(): String = buildString {
    append('"')
    for (char in this@kotlinLiteral) when (char) {
        '"', '\\', '$' -> append('\\').append(char)
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> if (char.isISOControl() || char.isSurrogate() || char in '\u2028'..'\u202e' || char in '\u2066'..'\u2069') {
            append("\\u").append(char.code.toString(16).padStart(4, '0'))
        } else append(char)
    }
    append('"')
}
