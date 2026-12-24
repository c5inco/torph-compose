package des.c5inco.torph.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.Segmentation
import des.c5inco.torph.core.TweenFrame
import des.c5inco.torph.core.diffMorph
import des.c5inco.torph.plugins.MaskSide
import des.c5inco.torph.plugins.blur
import des.c5inco.torph.plugins.dissolve
import des.c5inco.torph.plugins.fade
import des.c5inco.torph.plugins.flap
import des.c5inco.torph.plugins.mask
import des.c5inco.torph.plugins.odometer
import des.c5inco.torph.plugins.roll
import des.c5inco.torph.plugins.smoke
import des.c5inco.torph.plugins.standard
import des.c5inco.torph.plugins.trend
import kotlinx.coroutines.CoroutineScope
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.text.Bidi
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.max
import kotlin.time.Duration.Companion.milliseconds

class DesktopTextMorphTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun desktopReducedMotionReadsGtkAndNetAnimationProperties() {
        assertTrue(
            isDesktopReducedMotion(
                isHeadless = false,
                desktopProperty = { key -> if (key == "gnome.Gtk/EnableAnimations") 0 else null },
            ),
        )
        assertTrue(
            isDesktopReducedMotion(
                isHeadless = false,
                desktopProperty = { key -> if (key == "gnome.Net/EnableAnimations") false else null },
            ),
        )
        assertEquals(
            false,
            isDesktopReducedMotion(
                isHeadless = false,
                desktopProperty = { key -> if (key == "gnome.Gtk/EnableAnimations") 1 else null },
            ),
        )
        assertEquals(
            false,
            isDesktopReducedMotion(
                isHeadless = false,
                desktopProperty = { key -> if (key == "gnome.Gtk/EnableAnimations") 1 else 0 },
            ),
        )
        assertTrue(isDesktopReducedMotion(isHeadless = false, desktopProperty = { 0L }))
        assertEquals(false, isDesktopReducedMotion(isHeadless = true, desktopProperty = { 0 }))
        assertEquals(false, isDesktopReducedMotion(isHeadless = false, desktopProperty = { null }))
        assertEquals(
            false,
            isDesktopReducedMotion(isHeadless = false, desktopProperty = { throw java.awt.AWTError("no display") }),
        )
        assertEquals(
            false,
            isDesktopReducedMotion(isHeadless = false, desktopProperty = { throw IllegalStateException() }),
        )
    }

    private fun clusterExtents(text: String, boxes: FloatArray): List<Pair<IntRange, Pair<Float, Float>?>> =
        IcuSegmenter().graphemes(text, Locale.US).map { cluster ->
            var left = Float.POSITIVE_INFINITY
            var right = Float.NEGATIVE_INFINITY
            for (i in cluster) {
                val l = boxes[4 * i]
                val r = boxes[4 * i + 2]
                if (r - l > 0f || l != 0f) {
                    left = minOf(left, l)
                    right = maxOf(right, r)
                }
            }
            cluster to if (left == Float.POSITIVE_INFINITY) null else left to right
        }

    /**
     * Independent oracle: the selection rect of each whole grapheme cluster, which never scans
     * forward onto a neighbour the way `getBoundingBox` does. Returns per-cluster horizontal extents
     * (`null` for a cluster with no ink, such as a lone ZWSP or a line break).
     */
    private fun selectionClusterExtents(layout: androidx.compose.ui.text.TextLayoutResult): List<Pair<IntRange, Pair<Float, Float>?>> {
        val text = layout.layoutInput.text.text
        return IcuSegmenter().graphemes(text, Locale.US).map { cluster ->
            val r = layout.getPathForRange(cluster.first, cluster.last + 1).getBounds()
            val hasBox = r.width > 0f || r.height > 0f
            val isBreak = text[cluster.first] in "\n\r\u2028\u2029"
            cluster to if (hasBox && !isBreak) r.left to r.right else null
        }
    }

    @Test
    fun characterBoxesDoNotBorrowNeighbouringGlyphsOnDesktop() {
        lateinit var measurer: TextMeasurer
        rule.setContent { measurer = rememberTextMeasurer(cacheSize = 0) }
        val texts = listOf(
            "Cafe\u0301 x",
            "a 👩🏽‍💻 b",
            "zero\u200Bwidth a\u200Db c\u200Cd",
            "heart \u2665\uFE0F end",
            "flags 🇺🇸🇯🇵 ok",
            "wrapping words e\u0301e\u0301e\u0301 across\nlines 👍🏾 here",
            "line\u2028separator and paragraph\u2029separator",
            "नमस्ते क्षत्रिय दुनिया",
            "family 👩‍👩‍👧‍👦 and 🏳️‍🌈 flag",
        )
        rule.runOnIdle {
            for (text in texts) {
                val layout = measurer.measure(
                    AnnotatedString(text),
                    TextStyle(fontSize = 20.sp),
                    constraints = Constraints(maxWidth = 160),
                )
                val actual = FloatArray(text.length * 4)
                fillCharacterBoundingBoxes(layout, TextRange(0, text.length), actual, 0)
                val expected = selectionClusterExtents(layout)
                for ((index, pair) in clusterExtents(text, actual).withIndex()) {
                    val (cluster, extent) = pair
                    val want = expected[index].second
                    val label = "text=$text cluster=${text.substring(cluster.first, cluster.last + 1)} at ${cluster.first}"
                    if (want == null) {
                        assertEquals("$label should have no box", null, extent)
                    } else {
                        assertTrue("$label missing box", extent != null)
                        assertEquals("$label left", want.first, extent!!.first, 0.01f)
                        assertEquals("$label right", want.second, extent.second, 0.01f)
                    }
                }
                val tail = text.length / 2
                val partial = FloatArray((text.length - tail) * 4 + 8)
                fillCharacterBoundingBoxes(layout, TextRange(tail, text.length), partial, 8)
                for (i in tail until text.length) {
                    assertEquals("partial text=$text offset=$i", actual[4 * i], partial[8 + 4 * (i - tail)], 0f)
                    assertEquals("partial text=$text offset=$i", actual[4 * i + 2], partial[8 + 4 * (i - tail) + 2], 0f)
                }
            }
        }
    }

    @Test
    fun icuSegmenterHandlesGraphemeClustersAndComplexScripts() {
        val segmenter = IcuSegmenter()
        assertEquals(
            listOf(0..0, 1..1, 2..2, 3..4, 5..5, 6..12),
            segmenter.graphemes("Cafe\u0301 👩🏽‍💻", Locale.US),
        )
        assertEquals(
            listOf(0..4, 5..5, 6..12),
            segmenter.words("Cafe\u0301 👩🏽‍💻", Locale.US),
        )
        val thaiWords = segmenter.words("ภาษาไทย", Locale.forLanguageTag("th"))
        assertTrue("ICU dictionary word breaker should split Thai compound: $thaiWords", thaiWords.size >= 2)
    }

    @Test
    fun persistingSegmentsKeepIdsAndAnimateToNewPositions() {
        var text by mutableStateOf("Hello world")
        lateinit var state: TextMorphState
        val events = ArrayList<String>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                duration = 400.milliseconds,
                respectReducedMotion = false,
                onAnimationStart = { events += "start" },
                onAnimationComplete = { events += "complete" },
                onAnimationCancel = { events += "cancel" },
            )
        }
        rule.mainClock.advanceTimeByFrame()
        val before = state.segments
        assertEquals("Hello world", before.joinToString("") { it.text })
        val idsHello = before.take(2).map { it.id }

        text = "Hello there"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        val after = state.segments
        assertEquals(idsHello, after.take(2).map { it.id })
        assertTrue(state.liveCount > after.size)
        assertEquals(listOf("start"), events)

        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        assertEquals(after.size, state.liveCount)
        assertEquals(listOf("start", "complete"), events)
    }

    @Test
    fun detachedModifierCancelsWithLatestCallbackAndReattachesAtRest() {
        var visible by mutableStateOf(true)
        var text by mutableStateOf("1")
        var label by mutableStateOf("old")
        val events = ArrayList<String>()
        lateinit var state: TextMorphState
        var observed = false
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            observed = state.isAnimating
            if (visible) {
                val captured = label
                Box(Modifier.textMorph(
                    state = state,
                    text = text,
                    style = TextStyle(fontSize = 24.sp),
                    options = MorphOptions(duration = 400.milliseconds),
                    onAnimationStart = { events += "start" },
                    onAnimationComplete = { events += "complete" },
                    onAnimationCancel = { events += captured },
                ))
            }
        }
        rule.mainClock.advanceTimeByFrame()
        val original = state
        text = "23"
        rule.mainClock.advanceTimeBy(80)
        assertTrue(observed)
        label = "latest"
        rule.mainClock.advanceTimeByFrame()
        visible = false
        rule.mainClock.advanceTimeBy(80)
        assertEquals(false, observed)
        assertEquals(listOf("start", "latest"), events)

        visible = true
        rule.mainClock.advanceTimeByFrame()
        assertSame(original, state)
        assertEquals("23", state.layoutResult!!.layoutInput.text.text)
        assertEquals(listOf(0, 1), state.segments.map { it.index })
        assertTrue(state.segments.all { it.kind == MorphKinds.DIGIT })
        assertEquals(2, state.liveCount)
        assertEquals(false, state.isAnimating)
        text = "4"
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        assertEquals(listOf("start", "latest", "start", "complete"), events)
    }

    @Test
    fun replacingAttachedStateReleasesTheOldOwner() {
        lateinit var first: TextMorphState
        var swap by mutableStateOf(false)
        var text by mutableStateOf("first")
        var cancellations = 0
        rule.mainClock.autoAdvance = false
        rule.setContent {
            first = rememberTextMorphState()
            val second = rememberTextMorphState()
            TextMorph(
                text = text,
                state = if (swap) second else first,
                respectReducedMotion = false,
                onAnimationCancel = { cancellations++ },
            )
        }
        rule.mainClock.advanceTimeByFrame()
        text = "next"
        rule.mainClock.advanceTimeBy(80)
        assertTrue(first.isAnimating)
        swap = true
        rule.mainClock.advanceTimeByFrame()
        assertEquals(1, cancellations)
        assertEquals(false, first.isAnimating)
        swap = false
        rule.mainClock.advanceTimeByFrame()
        assertEquals("next", first.layoutResult!!.layoutInput.text.text)
        assertEquals(1, cancellations)
    }

    @Test
    fun twoMountedLabelsCannotShareOneState() {
        val failure = assertThrows(IllegalStateException::class.java) {
            rule.setContent {
                val shared = rememberTextMorphState()
                TextMorph("left", state = shared)
                TextMorph("right", state = shared)
            }
            rule.waitForIdle()
        }
        assertTrue(failure.message.orEmpty().contains("one node at a time"))
    }

    @Test
    fun swappingMountedStatesInOneRecompositionReleasesBothOwners() {
        lateinit var a: TextMorphState
        lateinit var b: TextMorphState
        var swapped by mutableStateOf(false)
        var left by mutableStateOf("left")
        val events = mutableListOf<String>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            a = rememberTextMorphState()
            b = rememberTextMorphState()
            Column {
                TextMorph(
                    left, state = if (swapped) b else a, respectReducedMotion = false,
                    onAnimationCancel = { events += "left" },
                )
                TextMorph("right", state = if (swapped) a else b)
            }
        }
        rule.mainClock.advanceTimeByFrame()
        left = "changed"
        rule.mainClock.advanceTimeBy(80)
        assertTrue(a.isAnimating)
        swapped = true
        rule.mainClock.advanceTimeByFrame()
        assertEquals("right", a.layoutResult!!.layoutInput.text.text)
        assertEquals("changed", b.layoutResult!!.layoutInput.text.text)
        assertEquals(listOf("left"), events)
        assertTrue(!a.isAnimating && !b.isAnimating)
        swapped = false
        rule.mainClock.advanceTimeByFrame()
        assertEquals("changed", a.layoutResult!!.layoutInput.text.text)
        assertEquals("right", b.layoutResult!!.layoutInput.text.text)
    }

    @Test
    fun snappingPendingTweenDoesNotStartTheSameEditTwice() {
        val steps = morphPlugin("steps", extends = fade()) {
            tween { _, to, _ -> listOf(TweenFrame("half", 0.milliseconds), TweenFrame(to, 800.milliseconds)) }
        }
        val events = mutableListOf<String>()
        lateinit var state: TextMorphState
        var text by mutableStateOf("initial")
        var snap by mutableStateOf(false)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text, state = state, plugins = listOf(steps), disabled = snap, respectReducedMotion = false,
                onAnimationStart = { events += "start" },
                onAnimationCancel = { events += "cancel" },
                onAnimationComplete = { events += "complete" },
            )
        }
        rule.mainClock.advanceTimeByFrame()
        fun snapDuringTween(goal: String, target: String) {
            events.clear()
            snap = false
            text = goal
            rule.mainClock.advanceTimeBy(96)
            assertEquals("half", state.layoutResult!!.layoutInput.text.text)
            assertEquals(listOf("start"), events)
            text = target
            snap = true
            rule.mainClock.advanceTimeBy(1600)
            assertEquals(target, state.layoutResult!!.layoutInput.text.text)
            assertEquals(false, state.isAnimating)
        }
        snapDuringTween("first", "first")
        assertEquals(listOf("start", "cancel"), events)
        snapDuringTween("second", "third")
        assertEquals(listOf("start", "cancel", "start", "complete"), events)
        snapDuringTween("fourth", "half")
        assertEquals(listOf("start", "cancel", "start", "complete"), events)
    }

    @Test
    fun bothEntryPointsPassTheSameResolvedEaseToPlugins() {
        val seen = ArrayList<MorphEase>()
        val probe = morphPlugin("probe") { prepare { seen.add(it.ease) } }
        val spring = MorphEase.Spring(stiffness = 320f, damping = 14f)
        val linear = MorphEase.Curve(MorphEasings.Linear)
        val defaults = listOf(probe, morphPlugin("first") { ease = spring }, morphPlugin("second") { ease = linear })
        var options by mutableStateOf(MorphOptions(plugins = defaults))
        var text by mutableStateOf("a")
        rule.setContent {
            Column {
                TextMorph(text, plugins = options.plugins, ease = options.ease, respectReducedMotion = false)
                Box(Modifier.textMorph(rememberTextMorphState(), text, options = options))
            }
        }
        fun checkEase(value: String, inputs: MorphOptions, expected: MorphEase) {
            rule.runOnIdle {
                seen.clear()
                options = inputs
                text = value
            }
            rule.runOnIdle { assertEquals(listOf(expected, expected), seen) }
        }
        checkEase("b", options, spring)
        checkEase("c", options.copy(ease = linear), linear)
        checkEase("d", MorphOptions(plugins = listOf(probe)), MorphEase.Curve())
    }

    @Test
    fun changingPluginsRecutsUnchangedFiguresAndExposesTheirKinds() {
        lateinit var state: TextMorphState
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            state.text = "Total 123"
            state.options = MorphOptions(snap = true, plugins = emptyList())
            state.measure(Constraints(), LayoutDirection.Ltr)
            assertEquals(listOf("Total", " ", "123"), state.segments.map { it.text })

            state.options = MorphOptions(snap = true)
            state.measure(Constraints(), LayoutDirection.Ltr)
            val digits = state.segments.filter { it.kind == MorphKinds.DIGIT }
            assertEquals(listOf("1", "2", "3"), digits.map { it.text })

            state.options = state.options.copy(plugins = emptyList())
            state.measure(Constraints(), LayoutDirection.Ltr)
            assertEquals(digits.map { it.id }, state.segments.takeLast(3).map { it.id })
            assertTrue(state.segments.all { it.kind == null })

            state.options = state.options.copy(plugins = listOf(standard()))
            state.measure(Constraints(), LayoutDirection.Ltr)
            assertEquals(digits, state.segments.filter { it.kind == MorphKinds.DIGIT })
        }
    }

    @Test
    fun digitRetargetedMidRollKeepsAVisibleDigitInItsStrip() {
        var hundredths by mutableStateOf(0)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = "00.%02d".format(hundredths % 100),
                plugins = listOf(odometer()),
                state = state,
                style = TextStyle(fontSize = 24.sp),
                ease = MorphEase.Spring(stiffness = 220f, damping = 22f),
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()
        repeat(20) {
            hundredths += 8
            repeat(5) {
                rule.mainClock.advanceTimeByFrame()
                assertTrue("the odometer must be rolling", state.ensurePreparedLive().any { it.strip != null })
                for (ls in state.ensurePreparedLive()) {
                    val strip = ls.strip ?: continue
                    val p = ls.stripProgress.value
                    assertTrue("progress $p outside strip of ${strip.size}", p > -1f && p < strip.size)
                }
            }
        }
    }

    @Test
    fun placedCellsMatchParagraphGeometryAcrossWrapsAndScriptsOnDesktop() {
        lateinit var state: TextMorphState
        var target by mutableStateOf("ASCII words that wrap with numbers 12345 and punctuation!\nnext line")
        var targetStyle by mutableStateOf(TextStyle(fontSize = 18.sp))
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = target,
                state = state,
                modifier = Modifier.width(120.dp),
                style = targetStyle,
                disabled = true,
            )
        }
        for (style in listOf(
            TextStyle(fontSize = 18.sp),
            TextStyle(fontSize = 18.sp, letterSpacing = (-1).sp),
            TextStyle(fontSize = 18.sp, textGeometricTransform = TextGeometricTransform(scaleX = -1f)),
        )) {
            for (text in listOf(
                "ASCII words that wrap with numbers 12345 and punctuation!\nnext line",
                "ASCII words that wrap with numbers 12345 and punctuation!\nnext line edited",
                "مرحبا بالعالم mixed English 123 שלום 👩‍👩‍👧",
                "Back to ASCII 9876 with a verylongwordthatwrapsovermorethanoneline",
                "Cafe\u0301 a 👩🏽‍💻 b zero\u200Bwidth \u2665\uFE0F e\u0301e\u0301",
            )) {
                rule.runOnIdle { target = text; targetStyle = style }
                rule.waitForIdle()
                rule.runOnIdle {
                    val layout = state.layoutResult!!
                    val clusters = selectionClusterExtents(layout)
                    for (live in state.ensurePreparedLive()) {
                        val segment = live.segment
                        if (segment.isNewline) continue
                        var left = Float.POSITIVE_INFINITY
                        var right = Float.NEGATIVE_INFINITY
                        for ((cluster, extent) in clusters) {
                            if (cluster.first < segment.index || cluster.first >= segment.end || extent == null) continue
                            left = minOf(left, extent.first)
                            right = maxOf(right, extent.second)
                        }
                        if (left == Float.POSITIVE_INFINITY) {
                            left = layout.getCursorRect(segment.index).left
                            right = left
                        }
                        if (Bidi.requiresBidi(text.toCharArray(), 0, text.length)) {
                            val selection = layout.getPathForRange(segment.index, segment.end).getBounds()
                            left = selection.left
                            right = selection.right
                            assertTrue(right >= left)
                        }
                        val line = layout.getLineForOffset(segment.index)
                        assertEquals(Rect(left, layout.getLineTop(line), right, layout.getLineBottom(line)), live.cell)
                        assertTrue("placed segment should have positive width for '${segment.text}'", live.cell.width >= 0f)
                    }
                }
            }
        }
    }

    @Test
    fun bidiRangeBoundsMatchesNativeSelectionOnDesktop() {
        lateinit var measurer: TextMeasurer
        rule.setContent { measurer = rememberTextMeasurer(cacheSize = 0) }
        val ranges = BidiRangeBounds()
        val texts = listOf(
            "שלום 123 (abc)",
            "abc \u2067שלום ١٢٣\u2069 xyz",
            "abc (שלום) xyz",
            "אב 👩🏽‍💻 e\u0301 xyz",
            "אב 123\nabc שלום\n",
        )
        rule.runOnIdle {
            var checked = 0
            for (text in texts) {
                for (direction in LayoutDirection.entries) {
                    val layout = measurer.measure(
                        AnnotatedString(text),
                        TextStyle(fontSize = 20.sp),
                        constraints = Constraints(maxWidth = 600),
                        layoutDirection = direction,
                    )
                    for (start in text.indices) {
                        for (end in start + 1..text.length) {
                            val expected = layout.getPathForRange(start, end).getBounds()
                            val actual = ranges.bounds(layout, start, end)
                            val label = "text=$text dir=$direction [$start,$end)"
                            assertEquals(label, expected.left, actual.left, 0f)
                            assertEquals(label, expected.right, actual.right, 0f)
                            assertEquals(label, expected.top, actual.top, 0f)
                            assertEquals(label, expected.bottom, actual.bottom, 0f)
                            checked++
                        }
                    }
                }
            }
            assertTrue("Expected comprehensive bidi range checks", checked > 500)
        }
    }

    @Test
    fun sharedMeasurerPoolsMatchingEnvironmentsAndMatchesIsolatedPixels() {
        val states = ArrayList<TextMorphState>()
        val otherResolver = createFontFamilyResolver()
        lateinit var shared: TextMeasurer
        lateinit var isolated: TextMeasurer
        lateinit var scope: CoroutineScope
        rule.setContent {
            val base = LocalDensity.current
            shared = rememberSharedTextMeasurer()
            isolated = rememberTextMeasurer(cacheSize = 0)
            scope = rememberCoroutineScope()
            Column {
                states.clear()
                states.add(rememberTextMorphState())
                states.add(rememberTextMorphState())
                CompositionLocalProvider(LocalDensity provides Density(base.density, base.fontScale + 0.5f)) {
                    states.add(rememberTextMorphState())
                }
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    states.add(rememberTextMorphState())
                }
                CompositionLocalProvider(LocalFontFamilyResolver provides otherResolver) {
                    states.add(rememberTextMorphState())
                }
            }
        }
        rule.runOnIdle {
            assertSame(states[0].textMeasurer, states[1].textMeasurer)
            for (state in states.drop(2)) assertNotSame(states[0].textMeasurer, state.textMeasurer)

            fun render(measurer: TextMeasurer, text: String, style: TextStyle, mode: Segmentation): IntArray {
                val state = TextMorphState(measurer, scope, IcuSegmenter())
                state.text = text
                state.style = style
                state.options = MorphOptions(segmentation = mode)
                state.measure(Constraints(maxWidth = 240), LayoutDirection.Ltr)
                val full = state.layoutResult!!
                val w = full.size.width + 40
                val h = full.size.height + 40
                val bitmap = ImageBitmap(w, h)
                CanvasDrawScope().draw(
                    full.layoutInput.density,
                    LayoutDirection.Ltr,
                    Canvas(bitmap),
                    Size(w.toFloat(), h.toFloat()),
                ) { state.draw(this) }
                val pixelMap = bitmap.toPixelMap()
                return IntArray(w * h) { idx -> pixelMap[idx % w, idx / w].hashCode() }
            }

            for (mode in listOf(Segmentation.AUTO, Segmentation.GRAPHEME)) {
                for (text in listOf("12,345", "AVATAR office ffi", "مرحبا بالعالم", "नमस्ते दुनिया", "ภาษาไทย", "e\u0301 👩‍👩‍👧‍👦", "words wrapping here\nnext line")) {
                    val style = TextStyle(fontSize = 24.sp, color = Color.Black)
                    render(shared, text, style, mode)
                    assertArrayEquals(text, render(isolated, text, style, mode), render(shared, text, style, mode))
                }
            }
        }
    }

    @Test
    fun morphClipBoundsRollingDigitInkOnDesktop() {
        fun inkOverflow(clip: MorphClip): Float {
            var text by mutableStateOf("1")
            rule.mainClock.autoAdvance = false
            rule.setContent {
                Box(Modifier.testTag("stage").background(Color.White).padding(48.dp)) {
                    TextMorph(
                        text = text,
                        modifier = Modifier.testTag("text"),
                        style = TextStyle(fontSize = 48.sp, color = Color.Black),
                        ease = MorphEase.Curve(MorphEasings.Linear),
                        duration = 600.milliseconds,
                        clip = clip,
                        plugins = listOf(odometer()),
                        respectReducedMotion = false,
                    )
                }
            }
            rule.mainClock.advanceTimeBy(1000)
            val stage = rule.onNodeWithTag("stage").fetchSemanticsNode().boundsInRoot
            val box = rule.onNodeWithTag("text").fetchSemanticsNode().boundsInRoot
            val top = box.top - stage.top
            val bottom = box.bottom - stage.top
            val lineHeight = box.height

            text = "8"
            var inkTop = Int.MAX_VALUE
            var inkBottom = -1
            repeat(40) {
                rule.mainClock.advanceTimeByFrame()
                val pixels = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
                for (y in 0 until pixels.height) {
                    for (x in 0 until pixels.width) {
                        if (pixels[x, y].red < 0.97f) {
                            inkTop = minOf(inkTop, y)
                            inkBottom = maxOf(inkBottom, y)
                            break
                        }
                    }
                }
            }
            assertTrue("rolling digits should draw ink", inkBottom >= 0)
            return max(top - inkTop, inkBottom + 1 - bottom) / lineHeight
        }

        val lineBoxOverflow = inkOverflow(MorphClip.lineBox())
        assertTrue("lineBox should keep rolling digits within the line box: $lineBoxOverflow", lineBoxOverflow <= 0.03f)
    }

    @Test
    fun wholeIntrinsicsMatchRenderedTextBeforeLayoutAndAfterUpdates() {
        lateinit var state: TextMorphState
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            val direction = LayoutDirection.Ltr
            state.style = TextStyle(fontSize = 20.sp)
            fun transform(label: String) = morphPlugin(label, key = label) {
                whole { value, ctx ->
                    val prefix = if (ctx.previous.isEmpty()) "first" else "updated"
                    listOf(MorphSegment(ctx.id(), "$prefix $label $value\nsecond line"))
                }
            }
            fun check(label: String, value: String, expected: String) {
                state.text = value
                state.options = MorphOptions(plugins = listOf(transform(label)), snap = true)
                val before = state.layoutResult
                val measured = state.textMeasurer.measure(expected, state.style, layoutDirection = direction)
                val widths = measured.multiParagraph.intrinsics
                assertEquals(kotlin.math.ceil(widths.minIntrinsicWidth).toInt(), state.measureIntrinsicWidth(true, direction))
                assertEquals(kotlin.math.ceil(widths.maxIntrinsicWidth).toInt(), state.measureIntrinsicWidth(false, direction))
                assertEquals(measured.size.height, state.measureIntrinsicHeight(Constraints.Infinity, direction))
                val wrapped = state.textMeasurer.measure(expected, state.style, constraints = Constraints(maxWidth = 90))
                assertEquals(wrapped.size.height, state.measureIntrinsicHeight(90, direction))
                assertSame(before, state.layoutResult)
                state.measure(Constraints(), direction)
                assertEquals(expected, state.layoutResult!!.layoutInput.text.text)
            }
            check("extended", "a", "first extended a\nsecond line")
            check("extended", "wide", "updated extended wide\nsecond line")
            check("replacement", "wide", "updated replacement wide\nsecond line")
        }
    }

    @Test
    fun pluginsSeeConfiguredLocaleAndStopAtFirstTween() {
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        val calls = mutableListOf<String>()
        val time = 400.5.milliseconds
        fun probe(name: String) = morphPlugin(name) {
            tween { _, to, context ->
                assertEquals(Locale.GERMANY, context.locale)
                assertEquals(time, context.duration)
                calls += "tween $name"
                if (name == "b") listOf(TweenFrame(to, 0.milliseconds)) else null
            }
            prepare {
                assertEquals(Locale.GERMANY, it.locale)
                calls += "prepare $name"
            }
        }
        rule.runOnIdle {
            state.options = MorphOptions(locale = Locale.GERMANY, duration = time, plugins = listOf(probe("a"), probe("b"), probe("c")))
            state.text = "1,50"
            state.measure(Constraints(), LayoutDirection.Ltr)
            calls.clear()
            state.text = "2,75"
            state.measure(Constraints(), LayoutDirection.Ltr)
        }
        rule.mainClock.advanceTimeBy(100)
        rule.runOnIdle {
            assertEquals(listOf("tween a", "tween b", "prepare a", "prepare b", "prepare c"), calls)
        }
    }

    @Test
    fun localizedChangesDriveMaskAndTrend() {
        val plugins = listOf(mask(MaskSide.Auto), trend(up = Color.Green, down = Color.Red))
        val ink = object : MorphInk {
            override val width = 20f
            override val height = 40f
            override val color = Color.Black
            override val amount = 1f
            var tint = Color.Unspecified
            override fun content(color: Color, shadow: androidx.compose.ui.graphics.Shadow?) { tint = color }
            override fun glyph(index: Int) = error("Unexpected glyph")
        }
        fun arrival(from: String, to: String, locale: Locale): Pair<Float, Color> {
            val pipeline = MotionPipeline()
            val diff = diffMorph(emptyList(), to, plugins = emptyList())
            pipeline.beginMorph(plugins, MorphPrepareContext(from, to, diff, 400.milliseconds, MorphEase.Curve(), locale = locale))
            val plan = pipeline.resolve(MorphPhase.ENTER, MorphSegment("new", to), Offset.Zero,
                Rect(0f, 0f, ink.width, ink.height), Offset.Zero, 0, 1, 1)
            ink.tint = Color.Unspecified
            plan.painting?.painter?.invoke(CanvasDrawScope(), ink)
            return plan.props[Prop.MOVER_Y].value to ink.tint
        }
        fun decrease(locale: Locale, from: String, to: String) {
            assertEquals("$from to $to", -ink.height to Color.Red, arrival(from, to, locale))
            assertEquals("$to to $from", ink.height to Color.Green, arrival(to, from, locale))
        }
        decrease(Locale.US, "Old−label 10", "New−label 9.5")
        decrease(Locale.US, "−$1", "−$2")
        decrease(Locale.US, "10", "9.5")
        decrease(Locale.GERMANY, "10", "9,50")
        decrease(Locale.GERMANY, "1.000,50 €", "999,99 €")
        decrease(Locale.forLanguageTag("ar-EG"), "١٠", "٩٫٥")
        decrease(Locale.forLanguageTag("ar-EG"), "−١", "−٢")
        val india = Locale.forLanguageTag("en-IN")
        decrease(india, NumberFormat.getNumberInstance(india).format(123456), "99999")
        assertEquals(ink.height to Color.Unspecified, arrival("200000", "1,23,456", Locale.US))
        assertEquals(ink.height to Color.Unspecified, arrival("10", "1,2,3", Locale.GERMANY))
    }

    @Test
    fun returningTextDoesNotShareIdsWithItsUnfinishedExit() {
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        fun show(value: String) = rule.runOnIdle {
            state.options = MorphOptions(plugins = listOf(fade()), duration = 400.milliseconds)
            state.text = value
            state.measure(Constraints(), LayoutDirection.Ltr)
        }
        show("A B C")
        val original = state.segments
        show("X")
        rule.mainClock.advanceTimeBy(112)
        val leaving = state.ensurePreparedLive().filter { it.exiting }
        show("A B C")
        assertEquals(original.size, leaving.size)
        assertTrue(leaving.all { it.exiting && it in state.ensurePreparedLive() })
        assertEquals(original, state.segments)
        assertEquals(original, state.ensurePreparedLive().filterNot { it.exiting }.map { it.segment })
        val ids = state.ensurePreparedLive().map { it.id }
        assertEquals(ids.toString(), ids.size, ids.distinct().size)
        rule.mainClock.advanceTimeBy(1000)
        assertEquals(original, state.ensurePreparedLive().map { it.segment })
    }

    @Test
    fun returningWordKeepsUnrelatedExitIdStable() {
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        fun show(value: String) {
            rule.runOnIdle {
                state.options = MorphOptions(plugins = listOf(fade()), duration = 400.milliseconds)
                state.text = value
                state.measure(Constraints(), LayoutDirection.Ltr)
            }
            rule.mainClock.advanceTimeBy(32)
        }
        show("A B")
        show("X Y")
        val originalB = state.ensurePreparedLive().single { it.segment.text == "B" && it.exiting }
        show("X B")
        val exitId = originalB.id
        assertTrue(state.segments.none { it.id == exitId })
        show("A B")
        assertTrue(originalB in state.ensurePreparedLive() && originalB.exiting)
        assertEquals(exitId, originalB.id)
        assertEquals(state.ensurePreparedLive().size, state.ensurePreparedLive().map { it.id }.distinct().size)
    }

    @Test
    fun interruptedSmokeDiscardsUnseenArrivals() {
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            state.options = MorphOptions(plugins = listOf(smoke()))
            for (value in listOf("A", "B", "C")) {
                state.text = value
                state.measure(Constraints(), LayoutDirection.Ltr)
            }
            assertTrue(state.ensurePreparedLive().none { it.segment.text == "B" })
        }
        rule.mainClock.advanceTimeBy(2000)
        assertEquals(false, state.isAnimating)
        assertEquals("C", state.ensurePreparedLive().single().segment.text)
    }

    @Test
    fun enablingSnapStopsAnActiveMorphWithoutAnotherTextChange() {
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            state.text = "a"
            state.measure(Constraints(), LayoutDirection.Ltr)
            state.text = "longer"
            state.measure(Constraints(), LayoutDirection.Ltr)
        }
        rule.mainClock.advanceTimeBy(80)
        rule.runOnIdle {
            assertTrue(state.isAnimating)
            state.options = state.options.copy(snap = true)
            val size = state.measure(Constraints(), LayoutDirection.Ltr)
            assertEquals(false, state.isAnimating)
            assertEquals(state.layoutResult!!.size, size)
            assertTrue(state.ensurePreparedLive().none { it.exiting })
        }
    }

    @Test
    fun intrinsicMeasurementWorksAtRestAndMidMorphOnDesktop() {
        var text by mutableStateOf("Initial label")
        var boxWidth = 0
        var rowHeight = 0
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.width(IntrinsicSize.Max).onSizeChanged { boxWidth = it.width }) {
                Row(Modifier.height(IntrinsicSize.Min).onSizeChanged { rowHeight = it.height }) {
                    TextMorph(
                        text = text,
                        state = state,
                        style = TextStyle(fontSize = 20.sp),
                        respectReducedMotion = false,
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        assertTrue("expected positive intrinsic width at rest: $boxWidth", boxWidth > 0)
        assertTrue("expected positive intrinsic height at rest: $rowHeight", rowHeight > 0)

        rule.runOnIdle { text = "Shorter" }
        repeat(6) { rule.mainClock.advanceTimeByFrame() }
        assertTrue("expected active morph during intrinsic measurement", state.isAnimating)
        assertTrue("expected positive intrinsic width mid-morph: $boxWidth", boxWidth > 0)
        assertTrue("expected positive intrinsic height mid-morph: $rowHeight", rowHeight > 0)
    }

    @Test
    fun inkBleedRespectsPackedConstraintsLimitOnDesktop() {
        var text by mutableStateOf("Alpha")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Layout(
                    content = {
                        TextMorph(
                            text = text,
                            state = state,
                            style = TextStyle(fontSize = 16.sp),
                            respectReducedMotion = false,
                        )
                    },
                ) { measurables, _ ->
                    measurables[0].measure(Constraints.fixed(32_760, 32_760))
                    layout(64, 64) {}
                }
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.runOnIdle { text = "Beta" }
        repeat(4) { rule.mainClock.advanceTimeByFrame() }
        assertTrue("expected active morph at packing boundary", state.isAnimating)
        val layerW = 32_760 + state.inkLeft + state.inkRight
        val layerH = 32_760 + state.inkTop + state.inkBottom
        val packed = Constraints.fixed(layerW, layerH)
        assertEquals(layerW, packed.maxWidth)
        assertEquals(layerH, packed.maxHeight)

        rule.runOnIdle {
            state.updateInkBleed(IntSize(200, 100_000), 16f)
            state.updateInkBleed(IntSize(100_000, 200), 16f)
            val w = 100_000 + state.inkLeft + state.inkRight
            val h = 200 + state.inkTop + state.inkBottom
            val c = Constraints.fixed(w, h)
            assertEquals(w, c.maxWidth)
            assertEquals(h, c.maxHeight)
        }
    }

    @Test
    fun desktopBlurAndSmokeRenderWithBoundedLayer() {
        for (plugin in listOf(blur(), smoke())) {
            var text by mutableStateOf("Alpha")
            lateinit var state: TextMorphState
            rule.mainClock.autoAdvance = false
            rule.setContent {
                state = rememberTextMorphState()
                Box(Modifier.testTag("stage").background(Color.White).padding(32.dp)) {
                    TextMorph(
                        text = text,
                        state = state,
                        style = TextStyle(fontSize = 36.sp, color = Color.Black),
                        duration = 400.milliseconds,
                        respectReducedMotion = false,
                        plugins = listOf(plugin),
                    )
                }
            }
            rule.mainClock.advanceTimeBy(1000)
            rule.runOnIdle { text = "Omega" }
            repeat(6) { rule.mainClock.advanceTimeByFrame() }
            val img = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
            var softGray = 0
            for (y in 0 until img.height) for (x in 0 until img.width) {
                val r = img[x, y].red
                if (r > 0.1f && r < 0.9f) softGray++
            }
            assertTrue("${plugin.name} should render anti-aliased/blurred pixels on Desktop", softGray > 20)
            val recorded = state.ensurePreparedLive().mapNotNull { it.motion?.blurred }.filter { it.recordedLayerSize.width > 0f }
            assertTrue("${plugin.name} should record and draw BlurredInk on Desktop", recorded.isNotEmpty())
            for (b in recorded) {
                assertTrue("recorded blur layer width should be bounded and positive: ${b.recordedLayerSize}", b.recordedLayerSize.width > 384f && b.recordedLayerSize.width < 1000f)
                assertTrue("recorded blur layer height should be bounded and positive: ${b.recordedLayerSize}", b.recordedLayerSize.height > 384f && b.recordedLayerSize.height < 1000f)
            }
        }
    }

    @Test
    fun desktopPerspectiveMatrixRenders3DRotatedInk() {
        for (plugin in listOf(roll(), flap())) {
            var text by mutableStateOf("Hello")
            lateinit var state: TextMorphState
            rule.mainClock.autoAdvance = false
            rule.setContent {
                state = rememberTextMorphState()
                Box(Modifier.testTag("stage").background(Color.White).padding(32.dp)) {
                    TextMorph(
                        text = text,
                        state = state,
                        style = TextStyle(fontSize = 36.sp, color = Color.Black),
                        duration = 400.milliseconds,
                        respectReducedMotion = false,
                        plugins = listOf(plugin),
                    )
                }
            }
            rule.mainClock.advanceTimeBy(1000)
            val rest = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
            rule.runOnIdle { text = "World" }
            repeat(6) { rule.mainClock.advanceTimeByFrame() }
            val mid = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
            var dark = 0
            var diff = 0
            for (y in 0 until minOf(rest.height, mid.height)) for (x in 0 until minOf(rest.width, mid.width)) {
                if (mid[x, y].red < 0.8f) dark++
                if (mid[x, y] != rest[x, y]) diff++
            }
            assertTrue("${plugin.name} should render 3D transformed ink on Desktop", dark > 20 && diff > 20)
            assertTrue("${plugin.name} should have an active projection", state.ensurePreparedLive().any { it.motion?.projection != null })
        }
    }

    @Test
    fun desktopDissolveExercisesHalftoneRendering() {
        var text by mutableStateOf("Solid")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.testTag("stage").background(Color.White).padding(32.dp)) {
                TextMorph(
                    text = text,
                    state = state,
                    style = TextStyle(fontSize = 36.sp, color = Color.Black),
                    duration = 400.milliseconds,
                    respectReducedMotion = false,
                    plugins = listOf(dissolve()),
                )
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        val before = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
        rule.runOnIdle { text = "Vapor" }
        repeat(8) { rule.mainClock.advanceTimeByFrame() }
        val mid = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
        var dark = 0
        var diff = 0
        for (y in 0 until minOf(before.height, mid.height)) for (x in 0 until minOf(before.width, mid.width)) {
            if (mid[x, y].red < 0.85f) dark++
            if (mid[x, y] != before[x, y]) diff++
        }
        assertTrue("dissolve() should paint halftone dots on Desktop (dark=$dark, diff=$diff)", dark > 20 && diff > 20)
        assertTrue("dissolve() should attach PaintedInk", state.ensurePreparedLive().any { it.motion?.painted != null })
    }

    @Test
    fun desktopOdometerDefaultClipUsesInkFaceAndGlyphInkBounds() {
        var text by mutableStateOf("10")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.testTag("stage").background(Color.White).padding(32.dp)) {
                TextMorph(
                    text = text,
                    state = state,
                    style = TextStyle(fontSize = 40.sp, color = Color.Black),
                    duration = 400.milliseconds,
                    clip = MorphClip.Default,
                    respectReducedMotion = false,
                    plugins = listOf(odometer()),
                )
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.runOnIdle { text = "89" }
        repeat(8) { rule.mainClock.advanceTimeByFrame() }
        val mid = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
        var dark = 0
        for (y in 0 until mid.height) for (x in 0 until mid.width) {
            if (mid[x, y].red < 0.8f) dark++
        }
        assertTrue("odometer() with MorphClip.Default should render rolling digits on Desktop", dark > 20)
        assertTrue("MorphClip.Default should populate SlotMaskCache via inkFace/glyphInkBounds", !state.slotMasks.isEmpty())
        val layout = state.layoutResult!!
        val mask = state.slotMasks.measure(layout, 40f, SlotInk.Figures, MorphClip.Default)
        assertTrue("MorphClip.Default should compute positive fade band via glyphInkBounds", mask.band(layout.size.height.toFloat()) > 0f)
    }

    @Test
    fun desktopSplitInkAdditiveLayersRenderMidFlightWordSplit() {
        var text by mutableStateOf("go world")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.testTag("stage").background(Color.White).padding(24.dp)) {
                TextMorph(
                    text = text,
                    state = state,
                    style = TextStyle(fontSize = 32.sp, color = Color.Black),
                    duration = 400.milliseconds,
                    respectReducedMotion = false,
                    plugins = listOf(fade()),
                )
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        val original = requireNotNull(state.layoutResult)
        rule.runOnIdle { text = "go worlds" }
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        assertTrue("mid-flight word split should have active SplitInk", state.splitInk.isNotEmpty())
        for (index in "go ".length until "go world".length) {
            val letter = state.ensurePreparedLive().single { it.segment.index == index }
            assertEquals("split at $index", original.getBoundingBox(index).left, letter.x.value, 0.5f)
        }
        val mid = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
        var dark = 0
        for (y in 0 until mid.height) for (x in 0 until mid.width) {
            if (mid[x, y].red < 0.8f) dark++
        }
        assertTrue("SplitInk additive/alpha layers should render visible ink on Desktop", dark > 20)
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        assertTrue("SplitInk should clear once settled", state.splitInk.isEmpty())
    }

    @Test
    fun mirroredBidiBoundsAndRenderingMatchBasicTextOnDesktop() {
        val style = TextStyle(
            fontSize = 24.sp,
            color = Color.Black,
            textGeometricTransform = TextGeometricTransform(scaleX = -1f),
        )
        val samples = listOf(
            "שלום 123 (abc)",
            "abc שלום 123",
            "مرحبا بالعالم mixed 123",
        )
        var sample by mutableStateOf(samples.first())
        var dir by mutableStateOf(LayoutDirection.Ltr)
        lateinit var state: TextMorphState
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides dir) {
                state = rememberTextMorphState()
                Column {
                    Box(Modifier.testTag("ref").background(Color.White).padding(32.dp)) {
                        BasicText(sample, style = style)
                    }
                    Box(Modifier.testTag("morph").background(Color.White).padding(32.dp)) {
                        TextMorph(sample, state = state, style = style, disabled = true)
                    }
                }
            }
        }
        val ranges = BidiRangeBounds()
        for (direction in LayoutDirection.entries) {
            for (text in samples) {
                rule.runOnIdle {
                    dir = direction
                    sample = text
                }
                rule.waitForIdle()
                rule.runOnIdle {
                    val layout = requireNotNull(state.layoutResult)
                    val live = state.ensurePreparedLive()
                    assertTrue("expected live segments for $text", live.isNotEmpty())
                    for (seg in live) {
                        val s = seg.segment
                        if (s.isNewline) continue
                        val selection = ranges.bounds(layout, s.index, s.end)
                        assertTrue("selection bounds should be non-inverted for '$text' [${s.index},${s.end}): $selection", selection.width >= 0f)
                        assertTrue("cell bounds should be non-inverted for '$text' [${s.index},${s.end}): ${seg.cell}", seg.cell.width >= 0f)
                    }
                }
                val refPixels = rule.onNodeWithTag("ref").captureToImage().toPixelMap()
                val morphPixels = rule.onNodeWithTag("morph").captureToImage().toPixelMap()
                assertEquals("width $direction $text", refPixels.width, morphPixels.width)
                assertEquals("height $direction $text", refPixels.height, morphPixels.height)
                var darkRef = 0
                var darkMorph = 0
                var diff = 0
                for (y in 0 until refPixels.height) {
                    for (x in 0 until refPixels.width) {
                        val a = refPixels[x, y]
                        val b = morphPixels[x, y]
                        if (a.red < 0.8f) darkRef++
                        if (b.red < 0.8f) darkMorph++
                        if (a != b) diff++
                    }
                }
                assertTrue("ref should draw ink for $direction $text", darkRef > 10)
                assertTrue("morph should draw ink for $direction $text", darkMorph > 10)
                assertEquals("mirrored bidi pixels should match BasicText ($direction $text)", 0, diff)
            }
        }
    }
}
