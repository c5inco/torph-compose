package des.c5inco.torph.demo.screens

import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import des.c5inco.torph.compose.MorphAutoSize
import des.c5inco.torph.plugins.fade
import kotlin.time.Duration.Companion.milliseconds

// Sizing is a layout option, so keep it out of the plugin reference and stack picker.
internal val autoSizeDemo = PluginDemo(
    name = "Auto-size",
    blurb = "Matching digits shrink and grow to fit the available width.",
    values = listOf("$1,250", "$1,250,000"),
    duration = 900.milliseconds,
    plugins = { listOf(fade()) },
)
internal val typeScaleDemo = PluginDemo(
    name = "Type scale",
    blurb = "Steps across paired font sizes, line heights, and weights to fit a bounded card.",
    values = listOf("Revenue\n$1,250", "Monthly revenue\n$1,248,920"),
    duration = 900.milliseconds,
    plugins = { listOf(fade()) },
)
internal val balanceSizing = MorphAutoSize.StepBased(10.sp, 72.sp, 1.sp)
internal val defaultPresetSizes = listOf(14, 20, 28, 40, 56)
internal val presetSizeChoices = listOf(12, 14, 20, 28, 40, 56, 72)
internal enum class StyleLadder(val label: String, val sizing: MorphAutoSize.Styles) {
    MaterialDisplay(
        label = "Material 3 Display",
        sizing = MorphAutoSize.Styles(
            listOf(
                TextStyle(fontSize = 45.sp, lineHeight = 52.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.25).sp),
                TextStyle(fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold),
                TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold),
                TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.15.sp),
                TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.25.sp),
            ),
        ),
    ),
    MaterialCard(
        label = "Material 3 Card",
        sizing = MorphAutoSize.Styles(
            listOf(
                TextStyle(fontSize = 28.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold),
                TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
                TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.15.sp),
                TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.25.sp),
            ),
        ),
    ),
    Editorial(
        label = "Editorial",
        sizing = MorphAutoSize.Styles(
            listOf(
                TextStyle(fontSize = 36.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
                TextStyle(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.25).sp),
                TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
                TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
            ),
        ),
    ),
}
internal const val AutoSizeWidthDp = 240
internal const val TypeScaleHeightDp = 88

// Ordinary plugin previews share a size. Auto-size measures each endpoint inside TextMorph.
@Composable
internal fun BoxWithConstraintsScope.previewStyle(
    values: List<String>,
    font: PreviewFont,
    sizing: MorphAutoSize? = null,
): TextStyle {
    val mono = font != PreviewFont.Geist
    val weight = if (mono) FontWeight.Medium else FontWeight.Bold
    if (sizing != null) return TextStyle(fontFamily = font.family, fontWeight = weight)
    val measurer = rememberTextMeasurer()
    return remember(measurer, font, constraints, values) {
        val base = TextStyle(fontFamily = font.family, fontWeight = weight,
            fontSize = 48.sp, letterSpacing = if (mono) 0.sp else (-1).sp)
        val sizes = values.map { measurer.measure(it, base, softWrap = false).size }
        val factor = minOf(constraints.maxWidth * .88f / sizes.maxOf { it.width.coerceAtLeast(1) },
            constraints.maxHeight * .87f / sizes.maxOf { it.height.coerceAtLeast(1) }, 1.5f)
        base.copy(fontSize = (48 * factor).coerceAtLeast(6f).sp, letterSpacing = if (mono) 0.sp else (-factor).sp)
    }
}
