package des.c5inco.torph.demo

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.ComposeViewport
import des.c5inco.torph.compose.MorphAutoSize
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.demo.screens.*
import kotlinx.browser.window
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.await
import kotlinx.coroutines.coroutineScope
import org.khronos.webgl.Int8Array
import org.khronos.webgl.get
import org.w3c.dom.Element
import kotlin.time.Duration.Companion.milliseconds

private fun assetBase(): String = js("window.__torphWasmBase || ''")

private suspend fun loadFonts() = coroutineScope {
    val base = assetBase()
    val names = listOf("geist", "geist_mono", "bitcount_single")
    names
        .associateWith { name ->
            async {
                val response = window.fetch("$base$name.ttf").await()
                check(response.ok) { "Cannot load $name" }
                val bytes = Int8Array(response.arrayBuffer().await())
                FontFamily(Font(name, ByteArray(bytes.length) { bytes[it] }))
            }
        }
        .mapValues { it.value.await() }
}

private class Sample(
    val demo: PluginDemo,
    val from: String,
    val to: String,
    val duration: Int,
    val slow: Boolean,
    val light: Boolean,
    val play: Boolean,
    val rewind: Boolean,
    val ready: () -> Unit,
)

private data class StyleKey(
    val demo: String,
    val width: Int,
    val height: Int,
    val density: Float,
    val fontScale: Float,
    val values: List<String>,
)

private val styleCache = LinkedHashMap<StyleKey, TextStyle>()

@Composable
private fun Preview(sample: Sample, redrawTick: () -> Int) = with(sample) {
    val preset = remember(demo) { demo.plugins() }
    val plugins = remember(preset, slow) { if (slow) preset.map { it.halfSpeedPreset() } else preset }
    val spring = plugins.firstNotNullOfOrNull { it.ease } as? MorphEase.Spring
    val background = if (light) Color.White else Color.Black
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(background)
            .drawWithContent {
                redrawTick()
                drawContent()
            },
        contentAlignment = Alignment.Center,
    ) {
        val density = LocalDensity.current
        val sizing: MorphAutoSize? = when (demo) {
            autoSizeDemo -> balanceSizing
            typeScaleDemo -> StyleLadder.MaterialDisplay.sizing
            else -> null
        }
        val fitValues = remember(demo, from, to) {
            if (from in demo.values && to in demo.values) demo.values else demo.values + from + to
        }
        val style = if (sizing != null) {
            previewStyle(fitValues, demo.font, sizing)
        } else {
            val styleKey = remember(demo.name, constraints.maxWidth, constraints.maxHeight, density.density, density.fontScale, fitValues) {
                StyleKey(demo.name, constraints.maxWidth, constraints.maxHeight, density.density, density.fontScale, fitValues)
            }
            styleCache[styleKey] ?: previewStyle(fitValues, demo.font, null).also {
                if (styleCache.size >= 128) styleCache.remove(styleCache.keys.first())
                styleCache[styleKey] = it
            }
        }
        val previewModifier = when (demo) {
            autoSizeDemo -> Modifier.padding(horizontal = 8.dp).widthIn(max = AutoSizeWidthDp.dp)
            typeScaleDemo -> Modifier.padding(horizontal = 8.dp).widthIn(max = AutoSizeWidthDp.dp).heightIn(max = TypeScaleHeightDp.dp)
            else -> Modifier
        }
        val maxLines = when (demo) {
            autoSizeDemo -> 1
            typeScaleDemo -> 2
            else -> Int.MAX_VALUE
        }
        var rewinding by remember(sample) { mutableStateOf(play && rewind) }
        LaunchedEffect(sample) {
            withFrameNanos { ready() }
            if (rewinding) rewinding = false
        }
        TextMorph(
            text = if (rewinding) from else to,
            modifier = previewModifier,
            style = style,
            color = if (light) Color.Black else Color.White,
            locale = demo.locale ?: Locale.current,
            ease = if (slow) spring?.slowed(2) else null,
            duration = duration.milliseconds * if (slow) 2 else 1,
            disabled = !play || rewinding,
            plugins = plugins,
            maxLines = maxLines,
            autoSize = sizing,
        )
    }
}

private typealias Render = (String, String, String, Int, Boolean, Boolean, Boolean, Boolean, () -> Unit) -> Unit

// ComposeViewport has no close handle. The host reuses a bounded pool and keeps
// the composition alive across slot transfers so TextMorphState caches stay warm.
@OptIn(ExperimentalComposeUiApi::class)
private fun mount(host: Element, demos: Map<String, PluginDemo>): Render {
    var sample by mutableStateOf<Sample?>(null)
    var redrawTick by mutableIntStateOf(0)
    ComposeViewport(host, configure = { isA11YEnabled = false }) {
        sample?.let { Preview(it) { redrawTick } }
    }
    return { name, from, to, duration, slow, light, play, rewind, ready ->
        redrawTick++
        sample = demos[name]?.let { Sample(it, from, to, duration, slow, light, play, rewind, ready) }
    }
}

private fun register(name: String, values: JsArray<JsString>, duration: Int, blurb: String, code: String): Unit =
    js("window.torph.register(name, values, duration, blurb, code)")

private fun connect(factory: (Element) -> Render): Unit = js("window.torph.connect(factory)")
private fun unavailable(): Unit = js("window.torph.unavailable()")

private fun PluginDemo.webId(): String = when (this) {
    autoSizeDemo -> "auto-size"
    typeScaleDemo -> "type-scale"
    else -> name
}

private fun PluginDemo.webCode(): String = when (this) {
    autoSizeDemo -> snippet(
        start = values[0],
        end = values[1],
        effect = Effect("fade()", plugins()),
        timing = Timing(duration.inWholeMilliseconds.toInt(), Curve.Default, null),
        localeArgument = localeArgument,
        sizing = balanceSizing,
    )
    typeScaleDemo -> snippet(
        start = values[0],
        end = values[1],
        effect = Effect("fade()", plugins()),
        timing = Timing(duration.inWholeMilliseconds.toInt(), Curve.Default, null),
        localeArgument = localeArgument,
        sizing = StyleLadder.MaterialDisplay.sizing,
        maxHeightDp = TypeScaleHeightDp,
        fontLabel = font.label,
    )
    else -> code
}

suspend fun main() {
    try {
        DemoType.fonts = loadFonts()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Throwable) {
        unavailable()
        return
    }
    val demos = (pluginDemos() + blurDemos() + autoSizeDemo + typeScaleDemo).associateBy { it.webId() }
    for ((id, demo) in demos) {
        register(id, demo.values.map { it.toJsString() }.toJsArray(),
            demo.duration.inWholeMilliseconds.toInt(), demo.blurb, demo.webCode())
    }
    connect { mount(it, demos) }
}
