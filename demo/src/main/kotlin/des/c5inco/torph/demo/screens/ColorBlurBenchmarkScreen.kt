package des.c5inco.torph.demo.screens

import androidx.compose.animation.animateColor
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import des.c5inco.torph.compose.MorphOptions
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.compose.rememberTextMorphState
import des.c5inco.torph.compose.textMorph
import des.c5inco.torph.demo.cycling
import des.c5inco.torph.plugins.blur
import des.c5inco.torph.plugins.fade
import des.c5inco.torph.plugins.groups
import des.c5inco.torph.plugins.numbers
import kotlin.time.Duration.Companion.milliseconds

private val colorBlurPhrases = listOf(
    "Release builds compile hot morph loops ahead of time while color producers recolor text directly during draw",
    "Hardware render nodes cache static blur filters unless a dynamic color producer updates tint on every frame",
    "Paragraph baselines overflow handling and semantics stay synchronized across each live text transition",
)

/**
 * Intent-driven benchmark screen comparing animated [ColorProducer] on default plain morphing,
 * static-color [blur], and animated [ColorProducer] combined with [blur], plus a parity workload
 * for Baseline Profile generation.
 */
@Composable
fun ColorBlurBenchmarkScreen(mode: String) {
    val text by cycling(colorBlurPhrases, 1_100L)
    val plugins = remember(mode) {
        if (mode == "blur" || mode == "blurStatic" || mode == "parity") listOf(blur())
        else listOf(numbers(), groups(), fade())
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(20.dp)
            .semantics { contentDescription = "color-blur-ready:$mode" },
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(text = "ColorBlur:$mode", style = MaterialTheme.typography.titleMedium)
        when (mode) {
            // Do not mount rememberInfiniteTransition for the static control so idle gaps do not tick frames.
            "blurStatic" -> TextMorph(
                text = text,
                style = MaterialTheme.typography.titleLarge,
                color = Color(0xFF38BDF8),
                duration = 700.milliseconds,
                plugins = plugins,
            )
            else -> {
                val transition = rememberInfiniteTransition(label = "color-blur-tint")
                val animatedTint = transition.animateColor(
                    initialValue = Color(0xFF38BDF8),
                    targetValue = Color(0xFFFB7185),
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 1_200, easing = LinearEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "tint",
                )
                // Read animatedTint.value only inside ColorProducer so color updates stay draw-only.
                val liveColor = remember(animatedTint) { ColorProducer { animatedTint.value } }
                if (mode == "parity") {
                    ParityProfileContent(text = text, liveColor = liveColor, plugins = plugins)
                } else {
                    TextMorph(
                        text = text,
                        style = MaterialTheme.typography.titleLarge,
                        color = liveColor,
                        duration = 700.milliseconds,
                        plugins = plugins,
                    )
                }
            }
        }
    }
}

@Composable
private fun ParityProfileContent(
    text: String,
    liveColor: ColorProducer,
    plugins: List<des.c5inco.torph.compose.MorphPlugin>,
) {
    var layoutCount by remember { mutableIntStateOf(0) }
    val shortOrLong by cycling(
        listOf("Shipping estimate arrives Thursday afternoon via express courier", "Arrives Thu", "Delivered"),
        900L,
    )
    val lineCountText by cycling(
        listOf("Ready", "Ready to deploy\n3 checks passed\n0 warnings"),
        900L,
    )
    val gradient = remember {
        Brush.horizontalGradient(listOf(Color(0xFF38BDF8), Color(0xFFA78BFA), Color(0xFFFB7185)))
    }
    Row(Modifier.fillMaxWidth()) {
        Text("Total ", modifier = Modifier.alignByBaseline(), style = MaterialTheme.typography.bodyMedium)
        TextMorph(
            text = shortOrLong,
            modifier = Modifier.alignByBaseline(),
            color = liveColor,
            style = MaterialTheme.typography.titleLarge,
            duration = 600.milliseconds,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { layoutCount++ },
        )
    }
    TextMorph(
        text = text,
        color = liveColor,
        style = MaterialTheme.typography.bodyLarge,
        duration = 650.milliseconds,
        plugins = plugins,
    )
    TextMorph(
        text = text,
        style = MaterialTheme.typography.bodyMedium.copy(brush = gradient),
        duration = 650.milliseconds,
    )
    Box(Modifier.width(120.dp)) {
        TextMorph(
            text = shortOrLong,
            style = MaterialTheme.typography.bodyMedium,
            softWrap = false,
            overflow = TextOverflow.Visible,
            duration = 500.milliseconds,
        )
    }
    TextMorph(
        text = lineCountText,
        style = MaterialTheme.typography.bodyMedium,
        minLines = 3,
        duration = 500.milliseconds,
        onTextLayout = { layoutCount++ },
    )
    Box(
        Modifier.textMorph(
            text = shortOrLong,
            state = rememberTextMorphState(),
            style = MaterialTheme.typography.bodyMedium,
            options = MorphOptions(duration = 500.milliseconds),
            color = liveColor,
            onTextLayout = { layoutCount++ },
        ),
    )
    Text("layouts=$layoutCount", style = MaterialTheme.typography.labelSmall)
}
