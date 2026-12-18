package des.c5inco.torph.demo.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import des.c5inco.torph.compose.MorphAutoSize
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.compose.rememberReducedMotion
import des.c5inco.torph.demo.DemoType
import des.c5inco.torph.plugins.fade
import kotlin.time.Duration.Companion.milliseconds

internal enum class GalleryTheme {
    Dark, Light, System;

    fun isDark(systemDark: Boolean) = this == Dark || (this == System && systemDark)
}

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
private val featured = listOf("wave", "odometer", autoSizeDemo.name, "flap", "inflate", "slot", typeScaleDemo.name, "scramble")

@Composable
internal fun Gallery(
    demos: List<PluginDemo>,
    theme: GalleryTheme,
    onTheme: (GalleryTheme) -> Unit,
    selected: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier,
    onExamples: (() -> Unit)? = null,
) {
    val dark = theme.isDark(isSystemInDarkTheme())
    val paper = if (dark) Color.Black else Color.White
    val ink = if (dark) Color.White else Color.Black
    val rule = if (dark) Color(0xff333333) else Color(0xffdddddd)
    val colors = (if (dark) darkColors() else lightColors()).copy(
        background = paper, surface = paper, onSurface = ink, onBackground = ink,
        primary = ink, secondary = ink, onPrimary = paper, onSecondary = paper,
    )
    val catalogue = remember(demos) {
        (demos + autoSizeDemo + typeScaleDemo).sortedBy { featured.indexOf(it.name).takeIf { i -> i >= 0 } ?: featured.size }
    }
    val grid = rememberLazyGridState()
    // Positional indices are valid only for this order of demos.
    val names = remember(catalogue) { catalogue.map { it.name } }
    var indices by key(names) { rememberSaveable { mutableStateOf(IntArray(catalogue.size) { 1 }) } }
    var slow by rememberSaveable { mutableStateOf(false) }
    val reduced = rememberReducedMotion()
    val chosen = catalogue.indexOfFirst { it.name == selected }
    val open = if (chosen >= 0) selected else null
    MaterialTheme(colors, typography = remember { Typography(defaultFontFamily = DemoType.geist) }) {
        Surface(modifier.fillMaxSize()) {
            Column {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (chosen >= 0) {
                        IconButton({ onSelect(null) }, Modifier.semantics { contentDescription = "Back to Gallery" }) {
                            SymbolIcon(Symbol.ArrowBack)
                        }
                    } else {
                        TorphLogo()
                    }
                    AnimatedContent(
                        targetState = chosen >= 0,
                        modifier = Modifier.weight(1f),
                        transitionSpec = {
                            if (reduced) EnterTransition.None togetherWith ExitTransition.None
                            else {
                                val motion = tween<IntOffset>(220, easing = FastOutSlowInEasing)
                                val direction = if (targetState) 1 else -1
                                (slideInHorizontally(motion) { it * direction / 4 } +
                                    fadeIn(tween(160, delayMillis = 90))) togetherWith
                                    (slideOutHorizontally(motion) { -it * direction / 4 } + fadeOut(tween(90)))
                            }
                        },
                        label = "gallery-title",
                    ) { inComposer ->
                        Text(if (inComposer) "Composer" else "Torph", fontSize = 22.sp,
                            fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp, maxLines = 1)
                    }
                    if (!reduced) IconButton({ slow = !slow }, Modifier.semantics { contentDescription = "Toggle half speed" }) {
                        Text(if (slow) "0.5×" else "1×", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                    var showThemes by remember { mutableStateOf(false) }
                    Box {
                        IconButton({ showThemes = true }, Modifier.semantics { contentDescription = "Theme: $theme" }) {
                            SymbolIcon(Symbol.Contrast)
                        }
                        DropdownMenu(showThemes, { showThemes = false }) {
                            GalleryTheme.entries.forEach { mode ->
                                DropdownMenuItem({ onTheme(mode); showThemes = false }, Modifier.semantics { this.selected = mode == theme }) {
                                    Text(mode.name, Modifier.weight(1f))
                                    if (mode == theme) SymbolIcon(Symbol.Check, 20.dp)
                                }
                            }
                        }
                    }
                    if (onExamples != null && chosen < 0) {
                        IconButton(onExamples, Modifier.semantics { contentDescription = "Examples" }) { SymbolIcon(Symbol.Menu) }
                    }
                }
                Divider(color = rule)
                AnimatedContent(
                    targetState = open,
                    modifier = Modifier.weight(1f).fillMaxWidth().clipToBounds(),
                    transitionSpec = {
                        navigationTransform(forward = targetState != null, reduced = reduced)
                    },
                    label = "gallery-body",
                ) { name ->
                    val index = catalogue.indexOfFirst { it.name == name }
                    if (index >= 0) {
                        Composer(catalogue[index], catalogue, indices[index], slow, Modifier.fillMaxSize())
                    } else {
                        var replayAll by remember { mutableIntStateOf(0) }
                        Column(Modifier.fillMaxSize()) {
                            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                                val scale = LocalDensity.current.fontScale
                                val columns = when {
                                    maxWidth >= 700.dp && maxWidth >= 510.dp * scale -> 3
                                    maxWidth >= 320.dp * scale -> 2
                                    else -> 1
                                }
                                val rows = if (columns == 2) 3 else 2
                                val height = ((maxHeight - (rows - 1).dp) / rows).coerceIn(184.dp, 420.dp)
                                LazyVerticalGrid(GridCells.Fixed(columns), state = grid,
                                    modifier = Modifier.fillMaxSize().background(rule),
                                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                                    verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    itemsIndexed(catalogue, key = { _, demo -> demo.name }) { i, demo ->
                                        Tile(demo, indices[i], slow, replayAll, reduced,
                                            onOpen = { onSelect(demo.name) },
                                            onNext = { indices = indices.copyOf().apply { this[i] = (this[i] + 1) % demo.values.size } },
                                            modifier = Modifier.height(height).background(paper).clipToBounds())
                                    }
                                }
                            }
                            if (!reduced) Divider(color = rule)
                            if (!reduced) Button({ replayAll++ }, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp)
                                .heightIn(min = 48.dp), shape = CircleShape, elevation = null,
                                contentPadding = PaddingValues(horizontal = 22.dp)) {
                                SymbolIcon(Symbol.Replay, 22.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Replay all", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

internal const val NavigationDurationMs = 300

/** Pushes the next screen in over the current one, or reverses on back; snaps when motion is reduced. */
internal fun navigationTransform(forward: Boolean, reduced: Boolean): ContentTransform {
    if (reduced) return EnterTransition.None togetherWith ExitTransition.None
    val motion = tween<IntOffset>(NavigationDurationMs, easing = FastOutSlowInEasing)
    return if (forward) {
        ContentTransform(
            targetContentEnter = slideInHorizontally(motion) { it },
            initialContentExit = slideOutHorizontally(motion) { -it / 4 },
            targetContentZIndex = 1f,
        )
    } else {
        ContentTransform(
            targetContentEnter = slideInHorizontally(motion) { -it / 4 },
            initialContentExit = slideOutHorizontally(motion) { it },
            targetContentZIndex = -1f,
        )
    }
}

@Composable
private fun Tile(
    demo: PluginDemo, index: Int, slow: Boolean, replayAll: Int, reduced: Boolean,
    onOpen: () -> Unit, onNext: () -> Unit, modifier: Modifier,
) {
    var replay by remember { mutableIntStateOf(0) }
    // A tile entering the viewport already shows its destination. Only explicit replays rewind.
    val initialAll = remember { replayAll }
    val preset = remember(demo) { demo.plugins() }
    val plugins = remember(preset, slow) { if (slow) preset.map { it.halfSpeedPreset() } else preset }
    val spring = plugins.firstNotNullOfOrNull { it.ease } as? MorphEase.Spring
    val muted = LocalContentColor.current.copy(alpha = 0.65f)
    Column(modifier.padding(horizontal = 5.dp, vertical = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val title = if (demo === autoSizeDemo || demo === typeScaleDemo) demo.name else "${demo.name}()"
            Text(title, Modifier.weight(1f).clickable(role = Role.Button, onClickLabel = "Open Composer", onClick = onOpen)
                .padding(horizontal = 8.dp, vertical = 15.dp), fontFamily = DemoType.geistMono, fontSize = 13.sp)
            if (!reduced) IconButton({ replay++ }, Modifier.semantics { contentDescription = "Replay ${demo.name}" }) {
                SymbolIcon(Symbol.Replay, 20.dp, muted)
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clickable(role = Role.Button,
            onClickLabel = "Edit ${demo.name} in Composer", onClick = onOpen), contentAlignment = Alignment.Center) {
            val sizing: MorphAutoSize? = when (demo) {
                autoSizeDemo -> balanceSizing
                typeScaleDemo -> StyleLadder.MaterialDisplay.sizing
                else -> null
            }
            val style = previewStyle(demo.values, demo.font, sizing)
            key(replay, replayAll) {
                var rewind by remember { mutableStateOf(!reduced && (replay > 0 || initialAll != replayAll)) }
                LaunchedEffect(index) { if (rewind) withFrameNanos { rewind = false } }
                val value = if (rewind) (index + demo.values.lastIndex) % demo.values.size else index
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
                TextMorph(demo.values[value], style = style, color = MaterialTheme.colors.onSurface,
                    modifier = previewModifier,
                    autoSize = sizing, maxLines = maxLines,
                    locale = demo.locale ?: androidx.compose.ui.text.intl.Locale.current,
                    ease = if (slow) spring?.slowed(2) else null,
                    duration = if (slow) demo.duration * 2 else demo.duration, plugins = plugins)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${demo.duration.inWholeMilliseconds} ms", Modifier.weight(1f).padding(start = 8.dp),
                fontSize = 12.sp, color = muted)
            Row(Modifier.clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Next ${demo.name}", onClick = onNext)
                .heightIn(min = 48.dp).padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Next", fontSize = 14.sp)
                Spacer(Modifier.width(5.dp))
                SymbolIcon(Symbol.ArrowForward, 18.dp)
            }
        }
    }
}

// Ordinary plugin previews share a size. Auto-size measures each endpoint inside TextMorph.
@Composable
internal fun BoxWithConstraintsScope.previewStyle(values: List<String>, font: PreviewFont, sizing: MorphAutoSize?): TextStyle {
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

@Composable
private fun TorphLogo() {
    val color = LocalContentColor.current
    Canvas(Modifier.padding(horizontal = 6.dp).size(26.dp)) {
        val u = size.width / 24
        val stroke = 1.8f * u
        fun line(x: Int, y: Int, a: Int, b: Int) = drawLine(color, Offset(x * u, y * u), Offset(a * u, b * u), stroke, StrokeCap.Round)
        line(2, 4, 22, 4); line(2, 8, 22, 8)
        for (x in 8..16 step 4) line(x, 8, x, 21)
    }
}
