package des.c5inco.torph.demo.screens

import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp

// Fit both endpoints at the same size so a change in word length never resizes the font.
@Composable
internal fun BoxWithConstraintsScope.previewStyle(values: List<String>, font: PreviewFont): TextStyle {
    val measurer = rememberTextMeasurer()
    return remember(measurer, font, constraints, values) {
        val mono = font != PreviewFont.Geist
        val base = TextStyle(fontFamily = font.family, fontWeight = if (mono) FontWeight.Medium else FontWeight.Bold,
            fontSize = 48.sp, letterSpacing = if (mono) 0.sp else (-1).sp)
        val sizes = values.map { measurer.measure(it, base, softWrap = false).size }
        val factor = minOf(constraints.maxWidth * .88f / sizes.maxOf { it.width.coerceAtLeast(1) },
            constraints.maxHeight * .87f / sizes.maxOf { it.height.coerceAtLeast(1) }, 1.5f)
        base.copy(fontSize = (48 * factor).coerceAtLeast(6f).sp, letterSpacing = if (mono) 0.sp else (-factor).sp)
    }
}
