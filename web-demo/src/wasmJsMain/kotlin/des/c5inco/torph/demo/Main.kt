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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.ComposeViewport
import des.c5inco.torph.compose.MorphAutoSize
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.MorphKinds
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.demo.screens.*
import des.c5inco.torph.plugins.*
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

private class ComposerSample(
    val from: String,
    val to: String,
    val pluginIds: List<String>,
    val durationMs: Int,
    val easeSpec: String,
    val sizingSpec: String,
    val font: PreviewFont,
    val localeTag: String,
    val slow: Boolean,
    val light: Boolean,
    val play: Boolean,
    val rewind: Boolean,
    val ready: () -> Unit,
    val onComplete: () -> Unit,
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

private fun pluginById(id: String): MorphPlugin? = when (id) {
    "fade" -> fade()
    "scale" -> scale()
    "numbers" -> numbers()
    "groups" -> groups()
    "words" -> words()
    "standard" -> standard()
    "odometer" -> odometer()
    "countup" -> countup()
    "trend" -> trend()
    "slot" -> slot()
    "flap" -> flap()
    "typewriter" -> typewriter()
    "scramble" -> scramble()
    "lookalike" -> lookalike(rate = 80.milliseconds)
    "wave" -> wave()
    "inflate" -> inflate()
    "squash" -> squash()
    "stamp" -> stamp()
    "ripple" -> ripple()
    "mask" -> mask()
    "reveal" -> reveal()
    "roll" -> roll()
    "rows" -> rows { it.substringBefore(' ') }
    "redline" -> redline()
    "blur" -> blur()
    "dissolve" -> dissolve()
    "glitch" -> glitch()
    "neon" -> neon()
    "shatter" -> shatter()
    "smoke" -> smoke()
    "tokens" -> tokens()
    "caseless" -> caseless()
    else -> null
}

private fun pluginExpression(id: String): String = when (id) {
    "rows" -> "rows { it.substringBefore(' ') }"
    "lookalike" -> "lookalike(rate = 80.milliseconds)"
    else -> "$id()"
}

private fun parsePluginIds(csv: String): List<String> =
    csv.split(',').map { it.trim() }.filter { it.isNotEmpty() && pluginById(it) != null }.distinct()

private fun parseFont(key: String): PreviewFont = when (key) {
    "mono", "geist_mono" -> PreviewFont.GeistMono
    "digits", "bitcount" -> PreviewFont.BitcountSingle
    else -> PreviewFont.Geist
}

private fun parseTiming(durationMs: Int, easeSpec: String): Timing {
    val clampedDuration = durationMs.coerceIn(100, 4000)
    if (easeSpec.startsWith("Spring:")) {
        val parts = easeSpec.removePrefix("Spring:").split(':')
        val stiffness = parts.getOrNull(0)?.toFloatOrNull()?.coerceIn(40f, 1200f) ?: 300f
        val damping = parts.getOrNull(1)?.toFloatOrNull()?.coerceIn(4f, 100f) ?: 20f
        return Timing(clampedDuration, Curve.Default, MorphEase.Spring(stiffness = stiffness, damping = damping))
    }
    val curve = Curve.entries.firstOrNull { it.name.equals(easeSpec, ignoreCase = true) } ?: Curve.Default
    return Timing(clampedDuration, curve, null)
}

private fun parseSizing(spec: String): Pair<MorphAutoSize?, Int?> = when (spec) {
    "step" -> balanceSizing to null
    "presets" -> MorphAutoSize.Presets(defaultPresetSizes.map { it.sp }) to null
    "material-display" -> StyleLadder.MaterialDisplay.sizing to TypeScaleHeightDp
    "material-card" -> StyleLadder.MaterialCard.sizing to TypeScaleHeightDp
    "editorial" -> StyleLadder.Editorial.sizing to TypeScaleHeightDp
    else -> null to null
}

private fun composerGuidance(plugins: List<MorphPlugin>, multiline: Boolean): List<String> = buildList {
    val whole = plugins.firstOrNull { it.name == "rows" || it.name == "roll" || (multiline && it.name == "redline") }
    if (whole != null && whole.name != "redline") {
        if (plugins.any { it != whole && it.name != "trend" }) {
            add("${whole.name} handles the whole value. Remove it to use individual word or digit effects.")
        }
        return@buildList
    }
    val claimsAll = setOf("words", "flap", "reveal", "lookalike", "redline")
    if (whole?.name == "redline") {
        plugins.firstOrNull { it.name == "rows" || it.name == "roll" }?.let {
            add("Move ${it.name} above redline to handle multiline text first.")
        }
        plugins.firstOrNull { it != whole && (it.name in claimsAll || it.name == "tokens" || it.name == "numbers") }?.let {
            add("Remove redline to let ${it.name} match words in multiline text.")
        }
    }
    val groupsIdx = plugins.indexOfFirst { it.name == "groups" }
    if (groupsIdx > 0) {
        plugins.take(groupsIdx).firstOrNull { plugin -> plugin.runs?.let { it.enter == null && it.exit == null } == true }?.let {
            add("${it.name} animates segments individually. Move groups above ${it.name} to group replacements.")
        }
    }
    val cutter = whole ?: plugins.firstOrNull { it.name in claimsAll || it.groupedDigits }
    if (cutter != null && cutter.name != "odometer" && plugins.any { it.name == "odometer" }) {
        if (whole != null) add("Remove redline to roll digits in multiline text.")
        else add("${cutter.name} can claim numbers first. Move odometer above it to roll digits.")
    }
    val first = plugins.indexOfFirst { it.name in claimsAll }
    if (whole == null && first >= 0) {
        val blocked = plugins.drop(first + 1).firstOrNull {
            it.name in claimsAll || it.name == "tokens" || it.name == "numbers"
        }
        if (blocked != null) add("${plugins[first].name} claims every word. Move ${blocked.name} above it to match first.")
    }
    val owner = plugins.lastOrNull { MorphKinds.TEXT in it.kinds }
    val priority = mutableMapOf<String, String>()
    for (plugin in plugins) {
        val motion = plugin.animate[MorphKinds.TEXT]
        val fallback = if (plugin == owner) plugin.kinds[MorphKinds.TEXT] else null
        val phases = buildList {
            if (motion?.enter != null) add("entering")
            if (motion?.persist != null) add("moving")
            if (motion?.exit != null) add("leaving")
        }
        val overlaps = phases.filter { it in priority }.groupBy { priority.getValue(it) }
        for ((earlier, shared) in overlaps) {
            add("$earlier takes priority over ${plugin.name} for ${shared.joinToString(" and ")} text. Move ${plugin.name} above $earlier to switch.")
        }
        for (phase in phases) priority.getOrPut(phase) { plugin.name }
        if (fallback?.enter != null) priority.getOrPut("entering") { plugin.name }
        if (fallback?.persist != null) priority.getOrPut("moving") { plugin.name }
        if (fallback?.exit != null) priority.getOrPut("leaving") { plugin.name }
    }
}

private fun parseLocale(tag: String): Locale? =
    tag.trim().takeIf { it.isNotEmpty() }?.let { runCatching { Locale(it) }.getOrNull() }

private fun composerSnippet(
    from: String,
    to: String,
    pluginIdsCsv: String,
    durationMs: Int,
    easeSpec: String,
    sizingSpec: String,
    fontKey: String,
    localeTag: String,
): String {
    val ids = parsePluginIds(pluginIdsCsv)
    val plugins = ids.mapNotNull { pluginById(it) }
    val expr = ids.joinToString(",\n") { pluginExpression(it) }
    val timing = parseTiming(durationMs, easeSpec)
    val (sizing, maxHeightDp) = parseSizing(sizingSpec)
    val font = parseFont(fontKey)
    val localeArg = parseLocale(localeTag)?.let { "locale = androidx.compose.ui.text.intl.Locale(\"${it.toLanguageTag()}\")," }
    val generated = snippet(
        start = from,
        end = to,
        effect = Effect(expr, plugins),
        timing = timing,
        localeArgument = localeArg,
        sizing = sizing,
        maxHeightDp = maxHeightDp,
        fontLabel = if (sizing is MorphAutoSize.Styles) font.label else null,
    )
    // Match ComposerPreview: when Curve.Default is selected and a plugin supplies its own ease
    // (such as wave() or blur() springs), omit the explicit Curve.Default override so the plugin ease wins.
    return if (timing.spring == null && timing.curve == Curve.Default && plugins.any { it.ease != null }) {
        generated.replace("    ease = MorphEase.Curve(MorphEasings.Default),\n", "")
    } else {
        generated
    }
}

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

@Composable
private fun ComposerPreview(sample: ComposerSample, redrawTick: () -> Int) = with(sample) {
    val basePlugins = remember(pluginIds) { pluginIds.mapNotNull { pluginById(it) } }
    val plugins = remember(basePlugins, slow) { if (slow) basePlugins.map { it.halfSpeedPreset() } else basePlugins }
    val pluginSpring = remember(plugins) { plugins.firstNotNullOfOrNull { it.ease } as? MorphEase.Spring }
    val timing = remember(durationMs, easeSpec) { parseTiming(durationMs, easeSpec) }
    val effectiveEase = remember(timing, pluginSpring, slow) {
        val spring = timing.spring
        when {
            spring != null && slow -> spring.slowed(2)
            spring != null -> spring
            // Let plugin-owned eases (e.g. wave(), blur() springs) stay active under Curve.Default.
            timing.curve == Curve.Default -> if (slow) pluginSpring?.slowed(2) else null
            else -> timing.ease
        }
    }
    val (sizing, maxHeightDp) = remember(sizingSpec) { parseSizing(sizingSpec) }
    val parsedLocale = remember(localeTag) { parseLocale(localeTag) }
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
        val fitValues = remember(from, to) { listOf(from.ifEmpty { " " }, to.ifEmpty { " " }) }
        val style = previewStyle(fitValues, font, sizing)
        val previewModifier = when {
            sizing != null && maxHeightDp != null ->
                Modifier.padding(horizontal = 8.dp).widthIn(max = AutoSizeWidthDp.dp).heightIn(max = maxHeightDp.dp)
            sizing != null ->
                Modifier.padding(horizontal = 8.dp).widthIn(max = AutoSizeWidthDp.dp)
            else -> Modifier.padding(horizontal = 16.dp)
        }
        val maxLines = when {
            sizing == null -> Int.MAX_VALUE
            '\n' !in from && '\n' !in to -> 1
            sizing is MorphAutoSize.Styles -> maxOf(from.count { it == '\n' }, to.count { it == '\n' }) + 1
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
            locale = parsedLocale ?: Locale.current,
            ease = effectiveEase,
            duration = timing.durationMs.milliseconds * if (slow) 2 else 1,
            disabled = !play || rewinding,
            plugins = plugins,
            maxLines = maxLines,
            autoSize = sizing,
            onAnimationComplete = if (play && !rewinding) onComplete else null,
        )
    }
}

private typealias Render = (String, String, String, Int, Boolean, Boolean, Boolean, Boolean, () -> Unit) -> Unit
private typealias ComposerRender = (String, String, String, Int, String, String, String, String, Boolean, Boolean, Boolean, Boolean, () -> Unit, () -> Unit) -> Unit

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

@OptIn(ExperimentalComposeUiApi::class)
private fun mountComposer(host: Element): ComposerRender {
    var sample by mutableStateOf<ComposerSample?>(null)
    var redrawTick by mutableIntStateOf(0)
    ComposeViewport(host, configure = { isA11YEnabled = false }) {
        sample?.let { ComposerPreview(it) { redrawTick } }
    }
    return { from, to, pluginIdsCsv, durationMs, easeSpec, sizingSpec, fontKey, localeTag, slow, light, play, rewind, ready, onComplete ->
        redrawTick++
        // Use durationMs <= 0 as the explicit suspend sentinel so empty user text ("", "") still renders.
        sample = if (durationMs <= 0) {
            null
        } else {
            ComposerSample(
                from = from,
                to = to,
                pluginIds = parsePluginIds(pluginIdsCsv),
                durationMs = durationMs,
                easeSpec = easeSpec,
                sizingSpec = sizingSpec,
                font = parseFont(fontKey),
                localeTag = localeTag,
                slow = slow,
                light = light,
                play = play,
                rewind = rewind,
                ready = ready,
                onComplete = onComplete,
            )
        }
    }
}

private fun register(name: String, values: JsArray<JsString>, duration: Int, blurb: String, code: String): Unit =
    js("window.torph && window.torph.register && window.torph.register(name, values, duration, blurb, code)")

private fun connect(factory: (Element) -> Render): Unit =
    js("window.torph && window.torph.connect && window.torph.connect(factory)")

private fun connectComposer(
    factory: (Element) -> ComposerRender,
    snippetFn: (String, String, String, Int, String, String, String, String) -> String,
    guidanceFn: (String, Boolean) -> String,
): Unit = js(
    "window.torph && window.torph.connectComposer && window.torph.connectComposer(factory, snippetFn, guidanceFn)",
)

private fun unavailable(): Unit =
    js("window.torph && window.torph.unavailable && window.torph.unavailable()")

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
    connectComposer(
        factory = { mountComposer(it) },
        snippetFn = { from, to, pluginIdsCsv, durationMs, easeSpec, sizingSpec, fontKey, localeTag ->
            composerSnippet(from, to, pluginIdsCsv, durationMs, easeSpec, sizingSpec, fontKey, localeTag)
        },
        guidanceFn = { pluginIdsCsv, multiline ->
            val plugins = parsePluginIds(pluginIdsCsv).mapNotNull { pluginById(it) }
            composerGuidance(plugins, multiline).joinToString("\n")
        },
    )
}
