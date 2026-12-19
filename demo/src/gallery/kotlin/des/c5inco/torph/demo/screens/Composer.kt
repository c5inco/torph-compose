package des.c5inco.torph.demo.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import des.c5inco.torph.compose.MorphAutoSize
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.compose.rememberReducedMotion
import des.c5inco.torph.compose.rememberTextMorphState
import des.c5inco.torph.demo.DemoType
import des.c5inco.torph.plugins.scale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private enum class AutoSizeMode(val label: String) {
    StepBased("Step"),
    Presets("Presets"),
    Styles("Styles"),
}

@Composable
internal fun Composer(
    demo: PluginDemo,
    demos: List<PluginDemo>,
    initialIndex: Int,
    slow: Boolean,
    modifier: Modifier = Modifier,
) = key(demo.name, initialIndex) {
    var start by rememberSaveable { mutableStateOf(demo.values[(initialIndex + demo.values.lastIndex) % demo.values.size]) }
    var end by rememberSaveable { mutableStateOf(demo.values[initialIndex]) }
    var font by rememberSaveable { mutableStateOf(demo.font) }
    var autoSize by rememberSaveable { mutableStateOf(demo === autoSizeDemo || demo === typeScaleDemo) }
    var autoSizeMode by rememberSaveable {
        mutableStateOf(if (demo === typeScaleDemo) AutoSizeMode.Styles else AutoSizeMode.StepBased)
    }
    var minFont by rememberSaveable { mutableIntStateOf(balanceSizing.minFontSize.value.toInt()) }
    var maxFont by rememberSaveable { mutableIntStateOf(balanceSizing.maxFontSize.value.toInt()) }
    var step by rememberSaveable { mutableFloatStateOf(balanceSizing.stepSize.value) }
    var presetSizes by rememberSaveable { mutableStateOf(defaultPresetSizes) }
    var styleLadder by rememberSaveable { mutableStateOf(StyleLadder.MaterialDisplay) }
    var styleHeight by rememberSaveable { mutableIntStateOf(TypeScaleHeightDp) }
    val sizing: MorphAutoSize? = remember(autoSize, autoSizeMode, minFont, maxFont, step, presetSizes, styleLadder) {
        if (!autoSize) null else when (autoSizeMode) {
            AutoSizeMode.StepBased -> MorphAutoSize.StepBased(minFont.sp, maxFont.sp, step.sp)
            AutoSizeMode.Presets -> MorphAutoSize.Presets(presetSizes.map { it.sp })
            AutoSizeMode.Styles -> styleLadder.sizing
        }
    }
    val maxHeightDp = if (autoSize && autoSizeMode == AutoSizeMode.Styles) styleHeight else null
    val catalogue = remember(demos) { (demos.flatMap { it.plugins() } + scale()).associateBy { it.name } }
    var stack by rememberSaveable { mutableStateOf(demo.plugins().map { it.name }) }
    val factor = if (slow) 2 else 1
    val layers = stack.map { name -> key(name) { effectSettings(catalogue.getValue(name), factor) } }
    val effect = Effect(layers.joinToString(",\n") { it.expression }, layers.flatMap { it.plugins })
    val multiline = '\n' in start || '\n' in end
    val defaultSpring = leadingSpring(effect.plugins, multiline)
    var useSpring by rememberSaveable { mutableStateOf(defaultSpring != null) }
    var customTiming by rememberSaveable { mutableStateOf(false) }
    var curve by rememberSaveable { mutableStateOf(Curve.Default) }
    val duration = rememberDial("Duration", demo.duration.inWholeMilliseconds.toInt(), 100..3000, " ms")
    val spring = defaultSpring ?: MorphEase.Spring()
    val stiffness = rememberDial("Stiffness", spring.stiffness.roundToInt(), 20..600)
    val damping = rememberDial("Damping", (spring.damping * 10).roundToInt(), 20..600)
    val mass = rememberDial("Mass", (spring.mass * 10).roundToInt(), 1..40)
    val timing = Timing(duration.value * factor, curve, if (useSpring) MorphEase.Spring(
        stiffness.value.toFloat(), damping.value / 10f, mass.value / 10f,
    ).slowed(factor) else null)
    val scroll = rememberScrollState()
    val foreground = MaterialTheme.colors.onBackground
    val rule = foreground.copy(alpha = 0.15f)
    CompositionLocalProvider(LocalContentColor provides foreground) {
        BoxWithConstraints(modifier.fillMaxSize().background(MaterialTheme.colors.background).imePadding()) {
            val preview: @Composable (Modifier) -> Unit = {
                MorphPreview(start, end, font, sizing, maxHeightDp, effect, timing, demo.locale ?: androidx.compose.ui.text.intl.Locale.current, it) {
                    val oldStart = start
                    start = end
                    end = oldStart
                }
            }
            val controls: @Composable (Modifier) -> Unit = { panel ->
                Column(
                    panel.testTag("composer-controls").padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Endpoint("Start", start, Modifier.weight(1f)) { start = it }
                        Endpoint("End", end, Modifier.weight(1f)) { end = it }
                    }
                    Picker("Font", font.label, PreviewFont.entries.map { it.label }) { label ->
                        font = PreviewFont.entries.first { it.label == label }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Auto-size", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        Switch(autoSize, { autoSize = it }, Modifier.semantics { contentDescription = "Auto-size" },
                            colors = SwitchDefaults.colors(checkedThumbColor = foreground))
                    }
                    if (autoSize) {
                        Row(
                            Modifier.selectableGroup().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (mode in AutoSizeMode.entries) {
                                val chosen = autoSizeMode == mode
                                Pill(
                                    label = mode.label,
                                    filled = chosen,
                                    modifier = Modifier.semantics {
                                        role = Role.RadioButton
                                        this.selected = chosen
                                    },
                                ) {
                                    autoSizeMode = mode
                                }
                            }
                        }
                        when (autoSizeMode) {
                            AutoSizeMode.StepBased -> {
                                DialSlider("Minimum font size", "$minFont sp", minFont.toFloat(), 6f..minOf(110f, maxFont - 1f)) {
                                    minFont = it.roundToInt()
                                }
                                DialSlider("Maximum font size", "$maxFont sp", maxFont.toFloat(), maxOf(16f, minFont + 1f)..112f) {
                                    maxFont = it.roundToInt()
                                }
                                DialSlider("Step size", "${step.spLiteral()} sp", step, 0.25f..8f) {
                                    step = (it * 4).roundToInt() / 4f
                                }
                            }
                            AutoSizeMode.Presets -> {
                                @OptIn(ExperimentalLayoutApi::class)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    for (size in presetSizeChoices) {
                                        val active = size in presetSizes
                                        val canToggle = !active || presetSizes.size > 1
                                        Pill(
                                            label = "$size sp",
                                            filled = active,
                                            modifier = Modifier.semantics {
                                                role = Role.Checkbox
                                                toggleableState = ToggleableState(active)
                                            },
                                            enabled = canToggle,
                                        ) {
                                            if (active) {
                                                if (presetSizes.size > 1) presetSizes = presetSizes - size
                                            } else {
                                                presetSizes = (presetSizes + size).sorted()
                                            }
                                        }
                                    }
                                }
                            }
                            AutoSizeMode.Styles -> {
                                Picker("Type scale", styleLadder.label, StyleLadder.entries.map { it.label }) { label ->
                                    styleLadder = StyleLadder.entries.first { it.label == label }
                                }
                                DialSlider("Max height", "$styleHeight dp", styleHeight.toFloat(), 56f..160f) {
                                    styleHeight = it.roundToInt()
                                }
                                val summary = styleLadder.sizing.styles.joinToString(" → ") {
                                    "${it.fontSize.value.spLiteral()}/${it.lineHeight.value.spLiteral()}"
                                }
                                Text("$summary sp", fontSize = 12.sp, color = foreground.copy(alpha = 0.65f))
                            }
                        }
                    }
                    Divider(color = rule)
                    PluginStack(catalogue, layers, multiline = multiline) { next ->
                        if (!customTiming) {
                            val prevSpring = leadingSpring(effect.plugins, multiline)
                            val nextSpring = leadingSpring(next.map(catalogue::getValue), multiline)
                            if (nextSpring != prevSpring) {
                                useSpring = nextSpring != null
                                if (nextSpring != null) {
                                    stiffness.state.intValue = nextSpring.stiffness.roundToInt().coerceIn(stiffness.range)
                                    damping.state.intValue = (nextSpring.damping * 10).roundToInt().coerceIn(damping.range)
                                    mass.state.intValue = (nextSpring.mass * 10).roundToInt().coerceIn(mass.range)
                                }
                            }
                        }
                        stack = next
                    }
                    Divider(color = rule)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Timing", Modifier.weight(1f), fontWeight = FontWeight.Medium)
                        Pill("Curve", !useSpring, Modifier.semantics { this.selected = !useSpring }) {
                            if (useSpring) {
                                customTiming = true
                                useSpring = false
                            }
                        }
                        Pill("Spring", useSpring, Modifier.semantics { this.selected = useSpring }) {
                            if (!useSpring) {
                                customTiming = true
                                useSpring = true
                            }
                        }
                    }
                    if (useSpring) {
                        DialSlider(stiffness) { customTiming = true }
                        DialSlider(damping, "${damping.value / 10f}") { customTiming = true }
                        DialSlider(mass, "${mass.value / 10f}") { customTiming = true }
                    } else {
                        Picker("Easing", curve.name, Curve.entries.map { it.name }) {
                            val chosen = Curve.valueOf(it)
                            if (chosen != curve) {
                                customTiming = true
                                curve = chosen
                            }
                        }
                        DialSlider(duration) { customTiming = true }
                    }
                    Divider(color = rule)
                    KotlinSample(snippet(start, end, effect, timing, demo.localeArgument, sizing, maxHeightDp, font.label))
                }
            }
            val wide = maxWidth >= 720.dp
            val panelWidth = (maxWidth * 0.43f).coerceIn(352.dp, 480.dp)
            var fraction by rememberSaveable { mutableFloatStateOf(.39f) }
            // Reserve an endpoint field and the handle before allocating the preview.
            val handle = 48.dp
            val limit = maxHeight - handle - 1.dp - 100.dp
            val short = !wide && limit < 100.dp
            val previewHeight = if (short || wide) 160.dp else (maxHeight * fraction).coerceIn(100.dp, limit)
            val available = constraints.maxHeight
            Box(if (short) Modifier.fillMaxSize().verticalScroll(scroll) else Modifier.fillMaxSize()) {
                preview(if (wide) Modifier.padding(end = panelWidth + 1.dp).fillMaxSize()
                    else Modifier.fillMaxWidth().height(previewHeight))
                if (wide) {
                    Spacer(Modifier.align(Alignment.CenterEnd).padding(end = panelWidth).fillMaxHeight().width(1.dp).background(rule))
                } else if (!short) {
                    Divider(Modifier.padding(top = previewHeight), color = rule)
                    Box(Modifier.padding(top = previewHeight + 1.dp).fillMaxWidth().height(handle)
                        .semantics { contentDescription = "Resize preview" }
                        .clickable { fraction = if (fraction < .5f) .65f else .24f }.draggable(
                        rememberDraggableState { dy -> fraction = (fraction + dy / available).coerceIn(.24f, .65f) },
                        Orientation.Vertical,
                    ), contentAlignment = Alignment.Center) {
                        Spacer(Modifier.size(36.dp, 4.dp).background(foreground.copy(alpha = .3f), RoundedCornerShape(2.dp)))
                    }
                }
                controls(when {
                    wide -> Modifier.align(Alignment.CenterEnd).width(panelWidth).fillMaxHeight().verticalScroll(scroll)
                    short -> Modifier.padding(top = previewHeight).fillMaxWidth()
                    else -> Modifier.padding(top = previewHeight + 1.dp + handle).fillMaxSize().verticalScroll(scroll)
                })
            }
        }
    }
}

@Composable
private fun MorphPreview(
    start: String,
    end: String,
    font: PreviewFont,
    sizing: MorphAutoSize?,
    maxHeightDp: Int?,
    effect: Effect,
    timing: Timing,
    locale: androidx.compose.ui.text.intl.Locale,
    modifier: Modifier,
    reverse: () -> Unit,
) {
    val reduced = rememberReducedMotion()
    var replay by remember { mutableIntStateOf(0) }
    var loop by rememberSaveable { mutableStateOf(false) }
    Column(modifier.clipToBounds(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            val style = previewStyle(listOf(start, end), font, sizing)
            // Give every edit a fresh first layout, including when only plugin options changed.
            key(start, end, font, sizing, maxHeightDp, effect.expression, timing, replay) {
                val state = rememberTextMorphState()
                var atEnd by remember { mutableStateOf(reduced) }
                LaunchedEffect(reduced) {
                    if (!reduced && !atEnd) delay(220)
                    atEnd = true
                }
                LaunchedEffect(loop, atEnd, reduced) {
                    if (loop && !reduced && start != end) {
                        delay(300)
                        snapshotFlow { state.isAnimating }.first { !it }
                        delay(500)
                        atEnd = !atEnd
                    }
                }
                val maxLines = when {
                    sizing == null -> Int.MAX_VALUE
                    '\n' !in start && '\n' !in end -> 1
                    sizing is MorphAutoSize.Styles -> maxOf(start.count { it == '\n' }, end.count { it == '\n' }) + 1
                    else -> Int.MAX_VALUE
                }
                TextMorph(
                    text = if (atEnd) end else start,
                    locale = locale,
                    modifier = Modifier.testTag("composer-preview").then(
                        if (sizing != null) {
                            Modifier.widthIn(max = AutoSizeWidthDp.dp).then(
                                if (maxHeightDp != null) Modifier.heightIn(max = maxHeightDp.dp) else Modifier,
                            )
                        } else Modifier,
                    ),
                    autoSize = sizing,
                    maxLines = maxLines,
                    style = style,
                    color = MaterialTheme.colors.onBackground,
                    state = state,
                    duration = timing.durationMs.milliseconds,
                    ease = timing.ease,
                    plugins = effect.plugins,
                )
            }
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!reduced) Pill("Replay", false, Modifier.heightIn(min = 48.dp), leading = Symbol.Replay) { replay++ }
            Pill("Swap ends", false, Modifier.heightIn(min = 48.dp), leading = Symbol.SwapHoriz, onClick = reverse)
            if (!reduced) Pill("Loop", loop, Modifier.heightIn(min = 48.dp)
                .semantics { toggleableState = ToggleableState(loop) },
                leading = if (loop) Symbol.Check else Symbol.Repeat) { loop = !loop }
        }
        Text(
            if (reduced) "Swap ends exchanges Start and End."
            else "Replay plays once · Swap ends exchanges Start and End · Loop repeats until turned off",
            Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
            color = MaterialTheme.colors.onBackground.copy(alpha = .65f),
            fontSize = 12.sp,
            lineHeight = 16.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun Pill(
    label: String, filled: Boolean, modifier: Modifier = Modifier,
    leading: Symbol? = null, trailing: Symbol? = null, enabled: Boolean = true, onClick: () -> Unit,
) {
    val ink = MaterialTheme.colors.onBackground
    val paper = MaterialTheme.colors.background
    Button(
        onClick, modifier, enabled = enabled, shape = RoundedCornerShape(50), elevation = null,
        colors = ButtonDefaults.buttonColors(
            backgroundColor = if (filled) ink else paper,
            contentColor = if (filled) paper else ink,
            disabledBackgroundColor = if (filled) ink.copy(alpha = 0.7f) else paper,
            disabledContentColor = if (filled) paper.copy(alpha = 0.85f) else ink.copy(alpha = 0.4f),
        ),
        border = BorderStroke(1.dp, ink.copy(alpha = 0.22f)),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (leading != null) {
            SymbolIcon(leading, 18.dp)
            Spacer(Modifier.width(6.dp))
        }
        Text(label)
        if (trailing != null) {
            Spacer(Modifier.width(6.dp))
            SymbolIcon(trailing, 18.dp)
        }
    }
}

@Composable
private fun Endpoint(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    val ink = MaterialTheme.colors.onBackground
    OutlinedTextField(
        value, onChange, modifier.testTag("composer-${label.lowercase()}"),
        label = { Text(label) }, maxLines = 3, shape = RoundedCornerShape(12.dp),
        colors = TextFieldDefaults.outlinedTextFieldColors(textColor = ink, focusedBorderColor = ink,
            focusedLabelColor = ink, cursorColor = ink),
    )
}

@Composable
private fun Picker(label: String, current: String, items: List<String>, choose: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Box {
            Pill(current, false, Modifier.semantics {
                contentDescription = label
                stateDescription = current
            }, trailing = Symbol.ExpandMore) { open = true }
            DropdownMenu(open, { open = false }, Modifier.heightIn(max = 340.dp).background(MaterialTheme.colors.background)) {
                items.forEach { item ->
                    DropdownMenuItem({ choose(item); open = false }, Modifier.semantics { selected = item == current }) {
                        Text(item, color = MaterialTheme.colors.onBackground,
                            fontWeight = if (item == current) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            }
        }
    }
}

@Composable
internal fun DialSlider(dial: Dial, display: String = "${dial.value}${dial.unit}", onUserChange: () -> Unit = {}) {
    DialSlider(dial.label, display, dial.value.toFloat(), dial.range.first.toFloat()..dial.range.last.toFloat()) {
        val next = it.roundToInt()
        if (next != dial.state.intValue) {
            dial.state.intValue = next
            onUserChange()
        }
    }
}

@Composable
private fun DialSlider(
    label: String, display: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit,
) {
    val ink = MaterialTheme.colors.onBackground
    Column {
        Row {
            Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Text(display, color = ink.copy(alpha = 0.7f))
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.semantics { contentDescription = label; stateDescription = display },
            colors = SliderDefaults.colors(thumbColor = ink, activeTrackColor = ink),
        )
    }
}

@Suppress("DEPRECATION")
@Composable
private fun KotlinSample(code: String) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Kotlin", Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Pill(if (copied) "Copied" else "Copy", true) {
            clipboard.setText(AnnotatedString(code))
            copied = true
        }
    }
    SelectionContainer {
        Text(code, Modifier.testTag("composer-code").horizontalScroll(rememberScrollState()),
            fontFamily = DemoType.geistMono, fontSize = 13.sp, lineHeight = 20.sp)
    }
}
