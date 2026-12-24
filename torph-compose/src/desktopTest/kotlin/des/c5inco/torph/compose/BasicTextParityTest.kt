package des.c5inco.torph.compose

import androidx.compose.animation.core.LinearEasing
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.Segmentation
import des.c5inco.torph.core.TweenFrame
import des.c5inco.torph.plugins.blur
import des.c5inco.torph.plugins.fade
import des.c5inco.torph.plugins.odometer
import des.c5inco.torph.plugins.redline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class BasicTextParityTest {

    @get:Rule val rule = createComposeRule()

    @Test
    fun constrainedLinesAlignLikeBasicText() {
        var width by mutableStateOf(240.dp)
        val alignments = listOf(TextAlign.Center, TextAlign.Start, TextAlign.End, TextAlign.Left, TextAlign.Right)
        val reference = mutableMapOf<TextAlign, TextLayoutResult>()
        val actual = mutableMapOf<TextAlign, TextLayoutResult>()
        rule.setContent {
            Column {
                for (align in alignments) {
                    val style = TextStyle(fontSize = 22.sp, textAlign = align)
                    val text = "Torph\nשלום"
                    val box = Modifier.widthIn(min = width, max = 260.dp)
                    Row {
                        BasicText(text, box, style = style, onTextLayout = { reference[align] = it })
                        TextMorph(text, box, style = style,
                            onTextLayout = { actual[align] = it })
                    }
                }
            }
        }
        for (w in listOf(240.dp, 180.dp)) {
            width = w
            rule.runOnIdle {
                for (align in alignments) {
                    val ref = reference.getValue(align)
                    val result = actual.getValue(align)
                    for (line in 0..1) {
                        assertEquals("$align line $line", ref.getLineLeft(line), result.getLineLeft(line), 0.5f)
                        assertEquals(ref.getLineRight(line), result.getLineRight(line), 0.5f)
                    }
                }
            }
        }
    }

    @Test
    fun centeredInkFollowsAResizeWithoutInterruptingTheMorph() {
        var width by mutableStateOf(160.dp)
        var text by mutableStateOf("HH")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text, Modifier.width(width).testTag("center").background(Color.White), state = state,
                style = TextStyle(fontSize = 32.sp, textAlign = TextAlign.Center),
                duration = 800.milliseconds, respectReducedMotion = false)
        }
        fun leftEdge(): Int {
            val pixels = rule.onNodeWithTag("center").captureToImage().toPixelMap()
            return (0 until pixels.width).first { x -> (0 until pixels.height).any { y -> pixels[x, y].red < 0.5f } }
        }
        rule.mainClock.advanceTimeByFrame()
        val initial = leftEdge()
        val bearing = initial - state.layoutResult!!.getLineLeft(0)
        rule.runOnIdle { text = "HI" }
        rule.mainClock.advanceTimeBy(320)
        val before = leftEdge()
        assertTrue(before > initial)
        rule.runOnIdle { width = 240.dp }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(before + 40f, leftEdge().toFloat(), 1f)
        rule.runOnIdle {
            assertTrue(state.isAnimating)
            text = "HL"
        }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(before + 40f, leftEdge().toFloat(), 2f)
        rule.mainClock.advanceTimeBy(1000)
        rule.runOnIdle { assertEquals(240, state.layoutResult!!.size.width) }
        assertEquals(state.layoutResult!!.getLineLeft(0) + bearing, leftEdge().toFloat(), 1f)
    }

    @Test
    fun centeredOdometerInkFollowsItsSlotDuringResize() {
        var width by mutableStateOf(160.dp)
        var text by mutableStateOf("2")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text, Modifier.width(width).testTag("roll").background(Color.White), state = state,
                style = TextStyle(fontSize = 32.sp, textAlign = TextAlign.Center, color = Color.Black),
                plugins = listOf(odometer()), duration = 800.milliseconds, respectReducedMotion = false)
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { text = "9" }
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle { width = 240.dp }
        rule.mainClock.advanceTimeByFrame()
        val pixels = rule.onNodeWithTag("roll").captureToImage().toPixelMap()
        assertTrue(state.live.any { it.strip != null })
        val ink = (0 until pixels.width).filter { x -> (0 until pixels.height).any { y -> pixels[x, y].red < 0.5f } }
        assertTrue(ink.isNotEmpty() && ink.all { it in 104..136 })
    }

    @Test
    fun resizingOppositeParagraphDirectionsKeepsMotionAndUpdatesSemantics() {
        var width by mutableStateOf(160.dp)
        var text by mutableStateOf("Hello\nשלום")
        lateinit var state: TextMorphState
        lateinit var reference: TextLayoutResult
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            val box = Modifier.widthIn(min = width, max = 300.dp)
            val style = TextStyle(textAlign = TextAlign.Start)
            BasicText(text, box, style = style, onTextLayout = { reference = it })
            TextMorph(text, box.testTag("mixed"), state = state, style = style,
                duration = 800.milliseconds, respectReducedMotion = false)
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { text = "Hi\nשלום" }
        rule.mainClock.advanceTimeBy(240)
        rule.runOnIdle { width = 240.dp }
        rule.mainClock.advanceTimeByFrame()
        val layouts = mutableListOf<TextLayoutResult>()
        rule.onNodeWithTag("mixed").fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
        val resized = layouts.single()
        assertTrue(state.isAnimating)
        assertEquals(240, resized.size.width)
        for (line in 0..1) assertEquals(reference.getLineLeft(line), resized.getLineLeft(line), 0.5f)
    }

    @Test
    fun autoSizeMatchesBasicTextAndGrowsWhenTheBoxWidens() {
        val text = "1,250,000"
        var width by mutableStateOf(140.dp)
        var overflow by mutableStateOf(TextOverflow.Visible)
        lateinit var ref: TextLayoutResult
        val reports = mutableListOf<TextLayoutResult>()
        rule.setContent {
            BasicText(text, Modifier.width(width), softWrap = false, maxLines = 1, overflow = overflow,
                autoSize = TextAutoSize.StepBased(12.sp, 64.sp, 2.sp), onTextLayout = { ref = it })
            TextMorph(text, Modifier.width(width), softWrap = false, maxLines = 1, overflow = overflow,
                autoSize = MorphAutoSize.StepBased(12.sp, 64.sp, 2.sp), onTextLayout = { reports.add(it) })
        }
        rule.runOnIdle {
            assertEquals(ref.layoutInput.style.fontSize, reports.single().layoutInput.style.fontSize)
            assertFalse(reports.single().hasVisualOverflow)
            width = 260.dp
        }
        rule.runOnIdle {
            assertTrue(reports.last().layoutInput.style.fontSize > reports.first().layoutInput.style.fontSize)
            assertEquals(ref.layoutInput.style.fontSize, reports.last().layoutInput.style.fontSize)
            width = 24.dp
            overflow = TextOverflow.Ellipsis
        }
        rule.runOnIdle {
            assertEquals(12.sp, reports.last().layoutInput.style.fontSize)
            assertTrue(reports.last().hasVisualOverflow)
        }
    }

    @Test
    fun autoSizeUsesTheCutTextAndHeightLimitWithoutChangingIntrinsicProbesOrStyle() {
        lateinit var state: TextMorphState
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            val cutter = morphPlugin("two lines") {
                whole { _, context -> listOf(MorphSegment(context.id(), "First\nSecond")) }
            }
            state.style = TextStyle(fontSize = 18.sp)
            state.text = "a"
            state.options = MorphOptions(plugins = listOf(cutter), minLines = 2, maxLines = 2,
                autoSize = MorphAutoSize.StepBased(10.sp, 51.sp, 3.sp))
            state.measure(Constraints(maxHeight = 70), LayoutDirection.Ltr)
            val bounded = state.layoutResult!!
            assertEquals("First\nSecond", bounded.layoutInput.text.text)
            assertFalse(bounded.hasVisualOverflow)
            assertTrue(bounded.layoutInput.style.fontSize < 49.sp)
            assertTrue(state.measureIntrinsicHeight(500, LayoutDirection.Ltr) > 70)
            assertSame(bounded, state.layoutResult)
            state.measure(Constraints(), LayoutDirection.Ltr)
            assertEquals(49.sp, state.layoutResult!!.layoutInput.style.fontSize)
            state.options = state.options.copy(autoSize = null)
            state.measure(Constraints(), LayoutDirection.Ltr)
            assertEquals(18.sp, state.layoutResult!!.layoutInput.style.fontSize)
        }
    }

    @Test
    fun disablingAutoSizeKeepsTheOutgoingSplitAtItsOriginalSize() {
        var text by mutableStateOf("pnpm i torph")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text, state = state, style = TextStyle(fontSize = 16.sp, letterSpacing = (-1).sp),
                autoSize = if (text.startsWith("p")) MorphAutoSize.StepBased(72.sp, 72.sp) else null,
                plugins = listOf(fade()), duration = 800.milliseconds, respectReducedMotion = false)
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { text = "npm i torph" }
        rule.mainClock.advanceTimeBy(32)
        rule.runOnIdle {
            val exit = state.live.single { it.exiting && it.segment.text == "p" }
            assertEquals(72.sp, exit.layout.layoutInput.style.fontSize)
            assertEquals(16.sp, state.layoutResult!!.layoutInput.style.fontSize)
        }
    }

    @Test
    fun wideningAnUnwrappedMultilineTargetKeepsTheMorphRunning() {
        var text by mutableStateOf("AB\nCD")
        var width by mutableStateOf(200.dp)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text, Modifier.width(width), state = state, autoSize = MorphAutoSize.StepBased(12.sp, 36.sp),
                segmentation = Segmentation.GRAPHEME, duration = 800.milliseconds, respectReducedMotion = false)
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { text = "AX\nCD" }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle { width = 260.dp }
        rule.mainClock.advanceTimeBy(80)
        rule.runOnIdle {
            assertEquals(2, state.layoutResult!!.lineCount)
            assertTrue(state.isAnimating)
        }
    }

    @Test
    fun largeSpringReductionStaysVisibleAcrossParentResizeAndTimingChange() {
        var text by mutableStateOf("H")
        var width by mutableStateOf(300.dp)
        var ease by mutableStateOf<MorphEase>(MorphEase.Spring())
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            val size = if (text.length == 1) 112.sp else 12.sp
            TextMorph(text, Modifier.width(width), state = state, autoSize = MorphAutoSize.StepBased(size, size),
                segmentation = Segmentation.GRAPHEME, ease = ease, duration = 80.milliseconds, respectReducedMotion = false)
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { text = "HA" }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle { width = 310.dp }
        rule.mainClock.advanceTimeBy(208)
        rule.runOnIdle {
            assertTrue(state.isAnimating)
            assertTrue(state.live.first { it.segment.text == "H" }.fontScale > 1f)
            ease = MorphEase.Curve(LinearEasing)
            text = "HB"
        }
        rule.mainClock.advanceTimeBy(128)
        rule.runOnIdle { assertEquals(1f, state.live.first { it.segment.text == "H" }.fontScale) }
    }

    @Test
    fun persistentInkResizesEvenWithSnapBoundsAndRetargetsFromItsCurrentSize() {
        var text by mutableStateOf("H")
        lateinit var state: TextMorphState
        val reports = mutableListOf<TextLayoutResult>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.width(220.dp).height(100.dp).background(Color.White).testTag("ink")) {
                TextMorph(text, state = state, style = TextStyle(color = Color.Black), maxLines = 1,
                    autoSize = MorphAutoSize.StepBased(10.sp, 72.sp, 1.sp),
                    sizeMode = MorphSizeMode.Snap, segmentation = Segmentation.GRAPHEME,
                    duration = 800.milliseconds, ease = MorphEase.Curve(LinearEasing), respectReducedMotion = false,
                    onTextLayout = { reports.add(it) })
            }
        }
        fun inkHeight(): Int {
            val pixels = rule.onNodeWithTag("ink").captureToImage().toPixelMap()
            return (0 until pixels.height).count { y -> (0 until 20).any { x -> pixels[x, y].red < 0.5f } }
        }
        rule.mainClock.advanceTimeByFrame()
        val start = inkHeight()
        rule.runOnIdle { text = "HMMMMMMMMM" }
        rule.mainClock.advanceTimeBy(400)
        val middle = inkHeight()
        val target = state.layoutResult!!
        assertTrue("start=$start middle=$middle", middle in 1 until start)
        assertTrue(middle > target.size.height)
        assertEquals(2, reports.size)
        rule.runOnIdle { text = "H" }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(middle.toDouble(), inkHeight().toDouble(), 3.0)
        rule.mainClock.advanceTimeBy(1000)
        assertEquals(start, inkHeight())
        assertFalse(state.isAnimating)
        assertEquals(3, reports.size)
    }

    @Test
    fun baselineAlignmentLinesMatchBasicTextAtRestAndMidMorph() {
        var morphText by mutableStateOf("Ag")
        lateinit var state: TextMorphState
        var refFirst: TextLayoutResult? = null
        var refLast: TextLayoutResult? = null
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Row {
                BasicText(
                    "Ag",
                    Modifier.testTag("ref-first").alignByBaseline(),
                    style = TextStyle(fontSize = 40.sp, color = Color.Black),
                    onTextLayout = { refFirst = it },
                )
                TextMorph(
                    morphText,
                    Modifier.testTag("morph-first").alignByBaseline(),
                    style = TextStyle(fontSize = 14.sp, color = Color.Black),
                    duration = 400.milliseconds,
                    respectReducedMotion = false,
                    state = state,
                    plugins = listOf(fade()),
                )
            }
            Row {
                BasicText(
                    "Line 1\nLine 2",
                    Modifier.testTag("ref-last").alignBy(LastBaseline),
                    style = TextStyle(fontSize = 32.sp, color = Color.Black),
                    onTextLayout = { refLast = it },
                )
                TextMorph(
                    "One\nTwo",
                    Modifier.testTag("morph-last").alignBy(LastBaseline),
                    style = TextStyle(fontSize = 14.sp, color = Color.Black),
                    respectReducedMotion = false,
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()

        fun assertFirstBaselinesAligned() {
            val refBox = rule.onNodeWithTag("ref-first").fetchSemanticsNode().boundsInRoot
            val morphBox = rule.onNodeWithTag("morph-first").fetchSemanticsNode().boundsInRoot
            val refBase = refBox.top + requireNotNull(refFirst).firstBaseline
            val morphBase = morphBox.top + requireNotNull(state.layoutResult).firstBaseline
            assertTrue("smaller TextMorph should be shifted down to align baselines", morphBox.top > refBox.top + 4f)
            assertEquals("FirstBaseline should match BasicText", refBase, morphBase, 1.5f)
        }

        assertFirstBaselinesAligned()

        val refLastBox = rule.onNodeWithTag("ref-last").fetchSemanticsNode().boundsInRoot
        val morphLastNode = rule.onNodeWithTag("morph-last").fetchSemanticsNode()
        val morphLastLayouts = mutableListOf<TextLayoutResult>()
        morphLastNode.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(morphLastLayouts)
        val refLastBase = refLastBox.top + requireNotNull(refLast).lastBaseline
        val morphLastBase = morphLastNode.boundsInRoot.top + morphLastLayouts.single().lastBaseline
        assertTrue("smaller multi-line TextMorph should shift down for LastBaseline", morphLastNode.boundsInRoot.top > refLastBox.top + 4f)
        assertEquals("LastBaseline should match BasicText", refLastBase, morphLastBase, 1.5f)

        // Mid-morph, inkTop > 0 grows the drawing layer upward; alignment must stay pinned to the text baseline.
        rule.runOnIdle { morphText = "Bp" }
        repeat(4) { rule.mainClock.advanceTimeByFrame() }
        assertTrue("expected active morph with ink bleed", state.isAnimating && state.inkTop > 0)
        assertFirstBaselinesAligned()
    }

    @Test
    fun textSemanticsAndGetTextLayoutResultWorkForComposableAndModifier() {
        var tint by mutableStateOf(Color.Red)
        rule.setContent {
            val modifierState = rememberTextMorphState()
            Row {
                TextMorph(
                    "Hello",
                    Modifier.testTag("composable"),
                    color = { tint },
                )
                Box(Modifier.testTag("modifier").textMorph(modifierState, "Direct"))
                TextMorph(
                    "Hidden",
                    Modifier.testTag("override").clearAndSetSemantics { contentDescription = "Custom label" },
                )
            }
        }
        rule.waitForIdle()

        rule.onNodeWithText("Hello").assertExists()
        rule.onNodeWithTag("composable").assertTextEquals("Hello")
        val composableNode = rule.onNodeWithTag("composable").fetchSemanticsNode()
        assertFalse(SemanticsProperties.ContentDescription in composableNode.config)
        val layouts = mutableListOf<TextLayoutResult>()
        assertTrue(composableNode.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layouts))
        assertEquals("Hello", layouts.single().layoutInput.text.text)
        assertEquals(Color.Red, layouts.single().layoutInput.style.color)

        tint = Color.Blue
        rule.waitForIdle()
        val updatedLayouts = mutableListOf<TextLayoutResult>()
        assertTrue(composableNode.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(updatedLayouts))
        assertEquals(Color.Blue, updatedLayouts.single().layoutInput.style.color)

        rule.onNodeWithText("Direct").assertExists()
        rule.onNodeWithTag("modifier").assertTextEquals("Direct")
        val modifierLayouts = mutableListOf<TextLayoutResult>()
        assertTrue(
            rule.onNodeWithTag("modifier").fetchSemanticsNode()
                .config[SemanticsActions.GetTextLayoutResult].action!!.invoke(modifierLayouts),
        )
        assertEquals("Direct", modifierLayouts.single().layoutInput.text.text)

        rule.onNodeWithTag("override").assertContentDescriptionEquals("Custom label")
        assertFalse(SemanticsProperties.Text in rule.onNodeWithTag("override").fetchSemanticsNode().config)
    }

    @Test
    fun onTextLayoutFiresPerLayoutChangeNotPerAnimationFrame() {
        var text by mutableStateOf("Hello")
        var width by mutableStateOf(300.dp)
        var tint by mutableStateOf(Color.Black)
        val received = mutableListOf<TextLayoutResult>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            TextMorph(
                text = text,
                modifier = Modifier.width(width),
                style = TextStyle(fontSize = 20.sp),
                color = { tint },
                duration = 400.milliseconds,
                respectReducedMotion = false,
                onTextLayout = { received += it },
            )
        }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(1, received.size)
        assertEquals("Hello", received.last().layoutInput.text.text)

        // ColorProducer change must not trigger layout or onTextLayout.
        rule.runOnIdle { tint = Color.Red }
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        assertEquals(1, received.size)

        // Morphing text fires once for the new layout, not on every animation frame.
        rule.runOnIdle { text = "Hello world today" }
        repeat(10) { rule.mainClock.advanceTimeByFrame() }
        assertEquals(2, received.size)
        assertEquals("Hello world today", received.last().layoutInput.text.text)

        rule.mainClock.advanceTimeBy(1000)
        assertEquals(2, received.size)

        // Narrowing width forces wrapping and fires onTextLayout with multi-line result.
        rule.runOnIdle { width = 70.dp }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(3, received.size)
        assertTrue("expected wrapped layout", received.last().lineCount > 1)
    }

    @Test
    fun colorProducerRedrawsWithoutRecompositionOrRelayout() {
        var tint by mutableStateOf(Color.Red)
        var recompositions = 0
        var layouts = 0
        lateinit var state: TextMorphState
        rule.setContent {
            state = rememberTextMorphState()
            recompositions++
            Box(Modifier.testTag("stage").background(Color.White).padding(16.dp)) {
                TextMorph(
                    text = "MMMM",
                    style = TextStyle(fontSize = 36.sp),
                    color = { tint },
                    state = state,
                    onTextLayout = { layouts++ },
                )
            }
        }
        rule.waitForIdle()
        val initialLayout = requireNotNull(state.layoutResult)
        assertEquals(1, recompositions)
        assertEquals(1, layouts)

        fun countChannelDominant(redNotBlue: Boolean): Int {
            val map = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
            var count = 0
            for (y in 0 until map.height) for (x in 0 until map.width) {
                val c = map[x, y]
                if (redNotBlue && c.red > 0.7f && c.blue < 0.3f) count++
                if (!redNotBlue && c.blue > 0.7f && c.red < 0.3f) count++
            }
            return count
        }

        assertTrue("expected red glyphs initially", countChannelDominant(redNotBlue = true) > 40)
        assertEquals(0, countChannelDominant(redNotBlue = false))

        tint = Color.Blue
        rule.waitForIdle()

        assertEquals("ColorProducer update must not recompose", 1, recompositions)
        assertEquals("ColorProducer update must not relayout", 1, layouts)
        assertSame("TextLayoutResult should remain unchanged", initialLayout, state.layoutResult)
        assertTrue("expected blue glyphs after ColorProducer change", countChannelDominant(redNotBlue = false) > 40)
        assertEquals(0, countChannelDominant(redNotBlue = true))
    }

    @Test
    fun colorProducerUpdatesMidMorphOdometerBlurAndPreservesBrushFallback() {
        var text by mutableStateOf("10")
        var tint by mutableStateOf(Color.Red)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.testTag("stage").background(Color.White).padding(24.dp)) {
                TextMorph(
                    text = text,
                    style = TextStyle(
                        fontSize = 36.sp,
                        brush = Brush.horizontalGradient(listOf(Color.Green, Color.Green)),
                    ),
                    color = { tint },
                    duration = 400.milliseconds,
                    respectReducedMotion = false,
                    plugins = listOf(odometer(), blur()),
                )
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.runOnIdle { text = "89" }
        repeat(4) { rule.mainClock.advanceTimeByFrame() }

        fun countDominant(target: String): Int {
            val map = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
            var count = 0
            for (y in 0 until map.height) for (x in 0 until map.width) {
                val c = map[x, y]
                when (target) {
                    "red" -> if (c.red > 0.55f && c.green < 0.45f && c.blue < 0.45f) count++
                    "blue" -> if (c.blue > 0.55f && c.red < 0.45f && c.green < 0.45f) count++
                    "green" -> if (c.green > 0.55f && c.red < 0.45f && c.blue < 0.45f) count++
                }
            }
            return count
        }

        assertTrue("mid-morph should render red ink", countDominant("red") > 20)
        rule.runOnIdle { tint = Color.Blue }
        rule.mainClock.advanceTimeByFrame()
        assertTrue("mid-morph should switch to blue ink without settling", countDominant("blue") > 20)

        // Returning Color.Unspecified falls back to style.brush (green).
        rule.runOnIdle { tint = Color.Unspecified }
        rule.mainClock.advanceTimeBy(1000)
        assertTrue("Color.Unspecified should fall back to style.brush", countDominant("green") > 20)
    }

    @Test
    fun morphOptionsValidatesMinAndMaxLines() {
        assertThrows(IllegalArgumentException::class.java) { MorphOptions(minLines = 0) }
        assertThrows(IllegalArgumentException::class.java) { MorphOptions(maxLines = 0) }
        assertThrows(IllegalArgumentException::class.java) { MorphOptions(minLines = 3, maxLines = 2) }
    }

    @Test
    fun maxLinesEllipsisTruncatesAndRecoversNormalMorphWhenTextShortens() {
        var text by mutableStateOf("This is a very long sentence that overflows one line")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                modifier = Modifier.width(120.dp),
                style = TextStyle(fontSize = 18.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                duration = 400.milliseconds,
                respectReducedMotion = false,
                state = state,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        val truncated = requireNotNull(state.layoutResult)
        assertEquals(1, truncated.lineCount)
        assertTrue("expected overflow on single-line ellipsis layout", truncated.hasVisualOverflow)
        assertTrue("truncated layout should fall back to paragraphOnly", state.paragraphOnly)

        // Shortening to fit leaves paragraphOnly (snapping the transition), then subsequent changes morph normally.
        rule.runOnIdle { text = "Short" }
        rule.mainClock.advanceTimeByFrame()
        assertFalse("fitting text should not overflow", requireNotNull(state.layoutResult).hasVisualOverflow)
        assertFalse("fitting text should leave paragraphOnly", state.paragraphOnly)

        rule.runOnIdle { text = "Sharp" }
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        assertTrue("subsequent fitting change should animate normally", state.isAnimating)
    }

    @Test
    fun softWrapFalseRespectsClipVsVisibleOverflow() {
        var visibleText by mutableStateOf("One two three four five")
        lateinit var clippedState: TextMorphState
        lateinit var visibleState: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            clippedState = rememberTextMorphState()
            visibleState = rememberTextMorphState()
            Row {
                TextMorph(
                    text = "One two three four five",
                    modifier = Modifier.width(60.dp),
                    style = TextStyle(fontSize = 18.sp),
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    state = clippedState,
                )
                TextMorph(
                    text = visibleText,
                    modifier = Modifier.width(60.dp),
                    style = TextStyle(fontSize = 18.sp),
                    softWrap = false,
                    overflow = TextOverflow.Visible,
                    duration = 400.milliseconds,
                    respectReducedMotion = false,
                    state = visibleState,
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()

        val clippedLayout = requireNotNull(clippedState.layoutResult)
        val visibleLayout = requireNotNull(visibleState.layoutResult)
        assertEquals(1, clippedLayout.lineCount)
        assertTrue(clippedLayout.didOverflowWidth)
        assertTrue("clipped width overflow should draw whole clipped paragraph", clippedState.paragraphOnly)

        assertEquals(1, visibleLayout.lineCount)
        assertTrue(visibleLayout.didOverflowWidth)
        assertFalse("visible width overflow should keep normal segment morphing", visibleState.paragraphOnly)

        rule.runOnIdle { visibleText = "One two three four six" }
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        assertTrue("visible overflow should still animate", visibleState.isAnimating)
    }

    @Test
    fun minLinesMatchesBasicTextAndRespondsToHeightConstraintChanges() {
        var maxHeight by mutableStateOf(200.dp)
        lateinit var state: TextMorphState
        rule.setContent {
            state = rememberTextMorphState()
            Row {
                BasicText(
                    "Hi",
                    Modifier.testTag("ref-one"),
                    style = TextStyle(fontSize = 18.sp),
                    minLines = 1,
                )
                BasicText(
                    "Hi",
                    Modifier.testTag("ref-three"),
                    style = TextStyle(fontSize = 18.sp),
                    minLines = 3,
                )
                Box(Modifier.height(maxHeight)) {
                    TextMorph(
                        "Hi",
                        Modifier.testTag("morph-three"),
                        style = TextStyle(fontSize = 18.sp),
                        minLines = 3,
                        state = state,
                    )
                }
            }
        }
        rule.waitForIdle()

        val oneHeight = rule.onNodeWithTag("ref-one").fetchSemanticsNode().size.height
        val threeHeight = rule.onNodeWithTag("ref-three").fetchSemanticsNode().size.height
        val morphHeight = rule.onNodeWithTag("morph-three").fetchSemanticsNode().size.height
        assertTrue("3 lines should be taller than 1 line", threeHeight > oneHeight * 2)
        assertEquals("minLines = 3 height should match BasicText", threeHeight, morphHeight)

        // Clamping container height shrinks the layout, and expanding restores full minLines height.
        maxHeight = 20.dp
        rule.waitForIdle()
        val clampedHeight = rule.onNodeWithTag("morph-three").fetchSemanticsNode().size.height
        assertTrue("height should clamp to maxHeight", clampedHeight < threeHeight)

        maxHeight = 200.dp
        rule.waitForIdle()
        val restoredHeight = rule.onNodeWithTag("morph-three").fetchSemanticsNode().size.height
        assertEquals("expanding maxHeight should restore minLines height", threeHeight, restoredHeight)
        assertNotNull(state.layoutResult)
    }

    @Test
    fun boundedHeightWithEllipsisTruncatesMultiLineText() {
        lateinit var state: TextMorphState
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.width(200.dp).height(26.dp)) {
                TextMorph(
                    text = "First line\nSecond line\nThird line",
                    style = TextStyle(fontSize = 18.sp),
                    overflow = TextOverflow.Ellipsis,
                    state = state,
                )
            }
        }
        rule.waitForIdle()

        val layout = requireNotNull(state.layoutResult)
        assertTrue("bounded height should report overflow", layout.didOverflowHeight)
        assertEquals(1, layout.lineCount)
        assertTrue("height-truncated text should fall back to paragraphOnly", state.paragraphOnly)
    }

    @Test
    fun visibleOverflowRendersInkPastBoundsAtRestAndMidMorph() {
        var text by mutableStateOf("MMMMMMMMMMMM")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.testTag("stage").width(260.dp).background(Color.White).padding(12.dp)) {
                TextMorph(
                    text = text,
                    modifier = Modifier.testTag("visible").width(50.dp),
                    style = TextStyle(fontSize = 24.sp, color = Color.Black),
                    softWrap = false,
                    overflow = TextOverflow.Visible,
                    duration = 400.milliseconds,
                    respectReducedMotion = false,
                    state = state,
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()

        val stage = rule.onNodeWithTag("stage").fetchSemanticsNode().boundsInRoot
        val visibleBox = rule.onNodeWithTag("visible").fetchSemanticsNode().boundsInRoot
        val rightEdgeInStage = (visibleBox.right - stage.left).toInt()
        assertTrue("visible overflow at rest must expand inkRight", state.inkRight > 40)

        fun darkPixelsPastBounds(): Int {
            val map = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
            var count = 0
            for (y in 0 until map.height) for (x in (rightEdgeInStage + 10) until map.width) {
                if (map[x, y].red < 0.5f) count++
            }
            return count
        }

        assertTrue("visible overflow should render glyphs past 50dp at rest", darkPixelsPastBounds() > 30)

        rule.runOnIdle { text = "MMMMMMMMMMMN" }
        repeat(4) { rule.mainClock.advanceTimeByFrame() }
        assertTrue("visible overflow should still render glyphs past 50dp mid-morph", darkPixelsPastBounds() > 30)
    }

    @Test
    fun replacingColorProducerLambdaSkipsMeasurePasses() {
        var producer by mutableStateOf(ColorProducer { Color.Red })
        var measures = 0
        lateinit var state: TextMorphState
        val countMeasures = Modifier.layout { measurable, constraints ->
            measures++
            val p = measurable.measure(constraints)
            layout(p.width, p.height) { p.place(0, 0) }
        }
        rule.setContent {
            state = rememberTextMorphState()
            Box(
                Modifier
                    .testTag("stage")
                    .background(Color.White)
                    .padding(12.dp),
            ) {
                Box(
                    countMeasures.textMorph(
                        state = state,
                        text = "MMMM",
                        style = TextStyle(fontSize = 32.sp),
                        color = producer,
                    ),
                )
            }
        }
        rule.waitForIdle()
        val initialMeasures = measures
        assertTrue("initial mount should have measured", initialMeasures > 0)

        producer = ColorProducer { Color.Blue }
        rule.waitForIdle()

        assertEquals("replacing ColorProducer lambda must not trigger measurement", initialMeasures, measures)
        val map = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
        var blue = 0
        for (y in 0 until map.height) for (x in 0 until map.width) {
            if (map[x, y].blue > 0.7f && map[x, y].red < 0.3f) blue++
        }
        assertTrue("new ColorProducer should redraw in blue", blue > 40)
    }

    @Test
    fun shrinkingWidthRemeasuresEllipsizedSingleLineMultilineText() {
        var width by mutableStateOf(200.dp)
        val layouts = mutableListOf<TextLayoutResult>()
        rule.setContent {
            TextMorph(
                text = "Hello\nWorld",
                modifier = Modifier.width(width),
                style = TextStyle(fontSize = 20.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { layouts += it },
            )
        }
        rule.waitForIdle()
        assertEquals(1, layouts.size)
        val initialWidth = layouts.last().size.width

        width = 36.dp
        rule.waitForIdle()
        assertEquals("shrinking maxWidth on truncated single-line layout must re-measure", 2, layouts.size)
        assertTrue("re-measured layout should fit tighter width", layouts.last().size.width < initialWidth)
    }

    @Test
    fun intrinsicHeightIgnoresPriorBoundedHeightClampForMinLines() {
        lateinit var state: TextMorphState
        var threeHeight = 0
        rule.setContent {
            state = rememberTextMorphState()
            Row {
                BasicText(
                    "Hi",
                    Modifier.testTag("ref"),
                    style = TextStyle(fontSize = 18.sp),
                    minLines = 3,
                )
                Box(Modifier.height(24.dp)) {
                    TextMorph(
                        "Hi",
                        style = TextStyle(fontSize = 18.sp),
                        minLines = 3,
                        state = state,
                    )
                }
            }
        }
        rule.waitForIdle()
        threeHeight = rule.onNodeWithTag("ref").fetchSemanticsNode().size.height
        val intrinsic = state.measureIntrinsicHeight(200, LayoutDirection.Ltr)
        assertEquals("intrinsic height should reflect full minLines=3, not 24dp clamp", threeHeight, intrinsic)
    }

    @Test
    fun lingerHoldPreservesMinLinesAndSkipsWhenMergedExceedsMaxLines() {
        var text by mutableStateOf("alpha")
        var maxLinesText by mutableStateOf("alpha beta")
        lateinit var minLinesState: TextMorphState
        lateinit var maxLinesState: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            minLinesState = rememberTextMorphState()
            maxLinesState = rememberTextMorphState()
            Row {
                BasicText("alpha", Modifier.testTag("ref-three"), style = TextStyle(fontSize = 18.sp), minLines = 3)
                TextMorph(
                    text = text,
                    modifier = Modifier.testTag("linger-min"),
                    style = TextStyle(fontSize = 18.sp),
                    minLines = 3,
                    duration = 400.milliseconds,
                    respectReducedMotion = false,
                    state = minLinesState,
                    plugins = listOf(redline()),
                )
                TextMorph(
                    text = maxLinesText,
                    modifier = Modifier.testTag("linger-max").width(120.dp),
                    style = TextStyle(fontSize = 18.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    duration = 400.milliseconds,
                    respectReducedMotion = false,
                    state = maxLinesState,
                    plugins = listOf(redline()),
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()
        val threeHeight = rule.onNodeWithTag("ref-three").fetchSemanticsNode().size.height
        val oneLineHeight = rule.onNodeWithTag("linger-max").fetchSemanticsNode().size.height

        rule.runOnIdle {
            text = "omega"
            maxLinesText = "gamma delta"
        }
        repeat(4) { rule.mainClock.advanceTimeByFrame() }

        val minLinesHoldHeight = rule.onNodeWithTag("linger-min").fetchSemanticsNode().size.height
        assertEquals("linger hold must preserve minLines height", threeHeight, minLinesHoldHeight)

        val maxLinesHoldHeight = rule.onNodeWithTag("linger-max").fetchSemanticsNode().size.height
        assertEquals("linger hold must not exceed maxLines=1 height", oneLineHeight, maxLinesHoldHeight)
    }

    @Test
    fun changingLineOptionsDuringTweenReflowsWithoutRestartingSequence() {
        var tweenCalls = 0
        var cancels = 0
        val plugin = morphPlugin("step") {
            whole { value, context -> listOf(MorphSegment(context.id(), value)) }
            tween { _, to, _ ->
                tweenCalls++
                listOf(TweenFrame("middle", 0.milliseconds), TweenFrame(to, 500.milliseconds))
            }
        }
        var text by mutableStateOf("start")
        var maxLines by mutableStateOf(2)
        var minWidth by mutableStateOf(100.dp)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                modifier = Modifier.testTag("tween").widthIn(min = minWidth),
                maxLines = maxLines,
                onAnimationCancel = { cancels++ },
                state = state,
                plugins = listOf(plugin),
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        rule.runOnIdle { text = "finish" }
        rule.mainClock.advanceTimeBy(160)
        assertEquals(1, tweenCalls)
        assertEquals("middle", state.layoutResult!!.layoutInput.text.text)

        // While intermediate frame differs from accessibleText ("start"), GetTextLayoutResult retains
        // the last layout matching the announced text rather than leaking the intermediate tween frame.
        val midLayouts = mutableListOf<TextLayoutResult>()
        val midOk = rule.onNodeWithTag("tween").fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!.invoke(midLayouts)
        assertTrue("GetTextLayoutResult should return the retained layout matching accessibleText", midOk)
        assertEquals("start", midLayouts.single().layoutInput.text.text)

        // Changing maxLines mid-tween reflows without restarting the tween or firing cancel.
        rule.runOnIdle { maxLines = 1 }
        rule.mainClock.advanceTimeByFrame()
        assertEquals("line option change must not restart tween", 1, tweenCalls)
        assertEquals("line option change must not cancel tween", 0, cancels)
        assertEquals(1, state.layoutResult!!.layoutInput.maxLines)

        rule.mainClock.advanceTimeBy(500)
        rule.runOnIdle { minWidth = 200.dp }
        rule.mainClock.advanceTimeByFrame()
        val finalLayouts = mutableListOf<TextLayoutResult>()
        val finalOk = rule.onNodeWithTag("tween").fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult].action!!.invoke(finalLayouts)
        assertTrue("GetTextLayoutResult should succeed once final frame matches accessibleText", finalOk)
        assertEquals("finish", finalLayouts.single().layoutInput.text.text)
        assertEquals(200, finalLayouts.single().size.width)
    }

    @Test
    fun modifierTextMorphTrailingLambdaRemainsOnAnimationCancelAndDetachClearsColorProducer() {
        var mounted by mutableStateOf(true)
        var text by mutableStateOf("one")
        var cancels = 0
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            if (mounted) {
                Box(
                    Modifier.textMorph(
                        state = state,
                        text = text,
                        options = MorphOptions(duration = 400.milliseconds, snap = false),
                        color = { Color.Red },
                    ) {
                        cancels++
                    },
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()
        assertNotNull(state.colorProducer)

        rule.runOnIdle { text = "two" }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { mounted = false }
        rule.mainClock.advanceTimeByFrame()

        assertEquals("trailing lambda must still bind to onAnimationCancel", 1, cancels)
        assertNull("detach must clear colorProducer", state.colorProducer)
    }

    @Test
    fun visibleOverflowUnderBoundedHeightStillMorphsAndDrawsBelowBounds() {
        var text by mutableStateOf("Alpha")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.testTag("stage").width(180.dp).height(60.dp).background(Color.White).padding(8.dp)) {
                Box(Modifier.height(10.dp)) {
                    TextMorph(
                        text = text,
                        style = TextStyle(fontSize = 24.sp, color = Color.Black),
                        overflow = TextOverflow.Visible,
                        duration = 400.milliseconds,
                        respectReducedMotion = false,
                        state = state,
                    )
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()

        val initial = requireNotNull(state.layoutResult)
        assertTrue("bounded height should overflow vertically", initial.didOverflowHeight)
        assertFalse("Visible overflow without maxLines cutoff should not disable morphing", state.paragraphOnly)
        assertTrue("inkBottom should expand to preserve visible vertical overflow", state.inkBottom > 0)

        fun darkPixelsBelowBox(): Int {
            val map = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
            var count = 0
            // 8dp top padding + 10dp box height = 18dp; check pixels strictly below 20px.
            for (y in 20 until map.height) {
                for (x in 0 until map.width) {
                    val c = map[x, y]
                    if (c.red < 0.5f && c.green < 0.5f && c.blue < 0.5f) count++
                }
            }
            return count
        }
        assertTrue("rest text should draw below the 10dp container", darkPixelsBelowBox() > 15)

        rule.runOnIdle { text = "Alphas" }
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        assertTrue("Visible height overflow should still animate", state.isAnimating)
        assertTrue("mid-morph text should continue drawing below the 10dp container", darkPixelsBelowBox() > 15)
    }

    @Test
    fun resizingDuringLingerKeepsMergedPositionsUntilCollapse() {
        var minWidth by mutableStateOf(65.dp)
        var text by mutableStateOf("alpha")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text, Modifier.widthIn(min = minWidth), state = state,
                style = TextStyle(fontSize = 18.sp, textAlign = TextAlign.Right),
                duration = 400.milliseconds, respectReducedMotion = false,
                plugins = listOf(redline(removed = Color.Black, added = Color.Black)))
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { text = "omega" }
        rule.mainClock.advanceTimeBy(120)
        val entering = state.live.first { !it.exiting }
        val mergedX = entering.x.target
        rule.runOnIdle { minWidth = 80.dp }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(mergedX, entering.x.target, 0.5f)
        rule.mainClock.advanceTimeBy(1200)
        assertEquals(state.layoutResult!!.getLineLeft(0), entering.x.value, 0.5f)
    }

    @Test
    fun lingerHoldWithVisibleOverflowExpandsInkRightForMergedLine() {
        var text by mutableStateOf("alpha")
        var minWidth by mutableStateOf(55.dp)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.testTag("stage").width(260.dp).height(60.dp).background(Color.White).padding(8.dp)) {
                Box(Modifier.width(70.dp)) {
                    TextMorph(
                        text = text,
                        modifier = Modifier.widthIn(min = minWidth),
                        style = TextStyle(fontSize = 18.sp, color = Color.Black),
                        softWrap = false,
                        overflow = TextOverflow.Visible,
                        duration = 400.milliseconds,
                        respectReducedMotion = false,
                        state = state,
                        plugins = listOf(redline(removed = Color.Black, added = Color.Black)),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { text = "omega" }
        rule.mainClock.advanceTimeBy(160L)
        rule.runOnIdle { minWidth = 70.dp }
        rule.mainClock.advanceTimeByFrame()

        // During linger hold, merged "alpha omega" overflows the 70dp box to the right;
        // entering "omega" must be visible beyond x = 78px (8dp padding + 70dp box).
        val map = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
        var darkPastBox = 0
        for (y in 0 until map.height) {
            for (x in 82 until map.width) {
                val c = map[x, y]
                if (c.red < 0.5f && c.green < 0.5f && c.blue < 0.5f) darkPastBox++
            }
        }
        assertTrue("held merged line should paint past 70dp box under TextOverflow.Visible (pixels=$darkPastBox)", darkPastBox > 15)
    }

    @Test
    fun shrinkingHeightDuringActiveLingerHoldCancelsHold() {
        var text by mutableStateOf("alpha")
        var maxH by mutableStateOf(120.dp)
        var measuredHeight = 0
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.width(65.dp).heightIn(max = maxH)) {
                TextMorph(
                    text = text,
                    modifier = Modifier.onSizeChanged { measuredHeight = it.height },
                    style = TextStyle(fontSize = 18.sp),
                    duration = 400.milliseconds,
                    respectReducedMotion = false,
                    state = state,
                    plugins = listOf(redline()),
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()
        val singleLineHeight = requireNotNull(state.layoutResult).size.height

        // Start a 2-line linger hold ("alpha\nomega" in 65dp width).
        rule.runOnIdle { text = "omega" }
        rule.mainClock.advanceTimeBy(160L)
        rule.mainClock.advanceTimeByFrame()
        val heldEntering = state.live.single { !it.exiting && it.segment.text == "omega" }
        assertTrue("linger hold should initially expand height past 1 line (height=$measuredHeight, single=$singleLineHeight)", measuredHeight > singleLineHeight + 4)
        assertTrue("entering segment should initially sit on line 2 during linger hold (y=${heldEntering.y.value})", heldEntering.y.value > singleLineHeight / 2f)

        // Shrink parent maxHeight to just 1 line while hold is still active.
        rule.runOnIdle { maxH = (singleLineHeight + 2).dp }
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        val afterShrink = state.live.single { !it.exiting && it.segment.text == "omega" }
        assertTrue(
            "shrinking maxHeight during hold should cancel the 2-line hold so entering text moves to line 1 (target y=${afterShrink.y.target})",
            afterShrink.y.target < singleLineHeight / 2f,
        )
    }

    @Test
    fun lingerHoldSkipsWhenMergedSingleLineOverflowsWidthUnderNonVisibleOverflow() {
        var text by mutableStateOf("alpha")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                modifier = Modifier.width(80.dp),
                style = TextStyle(fontSize = 18.sp),
                softWrap = false,
                overflow = TextOverflow.Clip,
                duration = 400.milliseconds,
                respectReducedMotion = false,
                state = state,
                plugins = listOf(redline()),
            )
        }
        rule.mainClock.advanceTimeByFrame()
        assertFalse("alpha should fit in 80dp", requireNotNull(state.layoutResult).didOverflowWidth)

        rule.runOnIdle { text = "omega" }
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        // Merged "alpha omega" overflows 80dp horizontally; skipping the linger hold keeps entering "omega"
        // at its destination inside 80dp rather than pushing it past maxWidth.
        val entering = state.live.single { !it.exiting && it.segment.text == "omega" }
        assertTrue("entering segment should stay within 80dp bounds (x=${entering.x.value})", entering.x.value < 10f)
    }

    @Test
    fun wrappedGradientBrushSpansFullParagraphAtRest() {
        rule.setContent {
            Box(Modifier.testTag("stage").background(Color.White).padding(8.dp)) {
                TextMorph(
                    text = "MMMM MMMM\nMMMM MMMM",
                    modifier = Modifier.width(180.dp),
                    style = TextStyle(
                        fontSize = 24.sp,
                        brush = Brush.horizontalGradient(listOf(Color.Red, Color.Blue)),
                    ),
                )
            }
        }
        rule.waitForIdle()
        val map = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
        // Left quarter of the paragraph should be red-dominant, right quarter blue-dominant.
        var leftRed = 0
        var leftBlue = 0
        var rightRed = 0
        var rightBlue = 0
        for (y in 0 until map.height) {
            for (x in 0 until map.width / 4) {
                val c = map[x, y]
                if (c.red > 0.6f && c.blue < 0.4f) leftRed++
                if (c.blue > 0.6f && c.red < 0.4f) leftBlue++
            }
            for (x in (map.width * 3 / 4) until map.width) {
                val c = map[x, y]
                if (c.red > 0.6f && c.blue < 0.4f) rightRed++
                if (c.blue > 0.6f && c.red < 0.4f) rightBlue++
            }
        }
        assertTrue("left side of wrapped gradient should be red (leftRed=$leftRed, leftBlue=$leftBlue)", leftRed > 20 && leftBlue == 0)
        assertTrue("right side of wrapped gradient should be blue (rightBlue=$rightBlue, rightRed=$rightRed)", rightBlue > 20 && rightRed == 0)
    }

    @Test
    fun wrappedGradientBrushSpansFullParagraphMidMorph() {
        var text by mutableStateOf("MMMM MMMM\nMMMM MMMM")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.testTag("stage").background(Color.White).padding(8.dp)) {
                TextMorph(
                    text = text,
                    modifier = Modifier.width(180.dp),
                    style = TextStyle(
                        fontSize = 24.sp,
                        brush = Brush.horizontalGradient(listOf(Color.Red, Color.Blue)),
                    ),
                    duration = 400.milliseconds,
                    respectReducedMotion = false,
                    state = state,
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()

        rule.runOnIdle { text = "MMMM MMMM\nNNNN MMMM" }
        rule.mainClock.advanceTimeBy(160L)
        rule.mainClock.advanceTimeByFrame()
        assertTrue("should be mid-morph", state.isAnimating)

        val map = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
        // Without the SrcIn paragraph-brush pass, each word restarts its own Red->Blue gradient,
        // putting blue-dominant pixels in the left quarter and red-dominant pixels in the right quarter.
        var leftRed = 0
        var leftBlue = 0
        var rightRed = 0
        var rightBlue = 0
        for (y in 0 until map.height) {
            for (x in 0 until map.width / 4) {
                val c = map[x, y]
                if (c.red - c.blue > 0.25f) leftRed++
                if (c.blue - c.red > 0.25f) leftBlue++
            }
            for (x in (map.width * 3 / 4) until map.width) {
                val c = map[x, y]
                if (c.red - c.blue > 0.25f) rightRed++
                if (c.blue - c.red > 0.25f) rightBlue++
            }
        }
        assertTrue("left side mid-morph should stay red with no blue restart (leftRed=$leftRed, leftBlue=$leftBlue)", leftRed > 20 && leftBlue == 0)
        assertTrue("right side mid-morph should stay blue with no red restart (rightBlue=$rightBlue, rightRed=$rightRed)", rightBlue > 20 && rightRed == 0)
    }

    @Test
    fun solidColorBrushWithUnclampedAlphaAndBrushWithBackgroundRenderSafely() {
        var text by mutableStateOf("Alpha")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Box(Modifier.testTag("stage").background(Color.White).padding(8.dp)) {
                Row {
                    TextMorph(
                        text = text,
                        style = TextStyle(
                            fontSize = 20.sp,
                            brush = androidx.compose.ui.graphics.SolidColor(Color.Red),
                            alpha = 1.5f,
                        ),
                        duration = 300.milliseconds,
                        respectReducedMotion = false,
                    )
                    TextMorph(
                        text = text,
                        style = TextStyle(
                            fontSize = 20.sp,
                            brush = Brush.horizontalGradient(listOf(Color.Red, Color.Blue)),
                            background = Color.Yellow,
                        ),
                        duration = 300.milliseconds,
                        respectReducedMotion = false,
                    )
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { text = "Omega" }
        rule.mainClock.advanceTimeBy(120L)
        rule.mainClock.advanceTimeByFrame()

        val map = rule.onNodeWithTag("stage").captureToImage().toPixelMap()
        // Yellow background must remain visible rather than being replaced by SrcIn gradient.
        var yellowPixels = 0
        for (y in 0 until map.height) {
            for (x in 0 until map.width) {
                val c = map[x, y]
                if (c.red > 0.8f && c.green > 0.8f && c.blue < 0.3f) yellowPixels++
            }
        }
        assertTrue("TextStyle.background should remain intact mid-morph (yellow=$yellowPixels)", yellowPixels > 20)
    }

    @Test
    fun autoSizePresetsNormalizesSortsAndSelectsLargestFittingStep() {
        val raw = mutableListOf(36.sp, 14.sp, 24.sp, 14.sp)
        val presets = MorphAutoSize.Presets(raw)
        raw.add(99.sp)
        assertEquals(listOf(14.sp, 24.sp, 36.sp), presets.sizes)
        assertEquals(MorphAutoSize.Presets(listOf(14.sp, 24.sp, 36.sp)), presets)
        assertEquals(MorphAutoSize.Presets(listOf(14.sp, 24.sp, 36.sp)).hashCode(), presets.hashCode())
        @Suppress("UNCHECKED_CAST")
        assertThrows(UnsupportedOperationException::class.java) { (presets.sizes as MutableList<Any>).clear() }
        assertThrows(IllegalArgumentException::class.java) { MorphAutoSize.Presets(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { MorphAutoSize.Presets(listOf(1.em)) }
        assertThrows(IllegalArgumentException::class.java) { MorphAutoSize.Presets(listOf(0.sp)) }
        assertThrows(IllegalArgumentException::class.java) { MorphAutoSize.Presets(listOf(Float.NaN.sp)) }

        var width by mutableStateOf(240.dp)
        val reports = mutableListOf<TextLayoutResult>()
        lateinit var state: TextMorphState
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = "$1,250,000",
                modifier = Modifier.width(width),
                softWrap = false,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = presets,
                state = state,
                onTextLayout = { reports.add(it) },
            )
        }
        rule.runOnIdle {
            assertEquals(1, reports.size)
            assertEquals(36.sp, reports.last().layoutInput.style.fontSize)
            assertFalse(reports.last().hasVisualOverflow)
            assertTrue(state.measureIntrinsicWidth(min = false, direction = LayoutDirection.Ltr) > 0)
            width = 140.dp
        }
        rule.runOnIdle {
            assertEquals(2, reports.size)
            assertEquals(24.sp, reports.last().layoutInput.style.fontSize)
            assertFalse(reports.last().hasVisualOverflow)
            width = 40.dp
        }
        rule.runOnIdle {
            assertEquals(3, reports.size)
            assertEquals(14.sp, reports.last().layoutInput.style.fontSize)
            assertTrue(reports.last().hasVisualOverflow || isTruncated(reports.last()))
        }
    }

    @Test
    fun autoSizeStylesStepsTypographyWithPairedLineHeightAndMergesOverBase() {
        val displayLarge = TextStyle(fontSize = 57.sp, lineHeight = 64.sp, letterSpacing = (-0.25).sp)
        val headlineSmall = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium)
        val titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
        val raw = mutableListOf(displayLarge, headlineSmall, titleMedium)
        val ladder = MorphAutoSize.Styles(raw)
        raw.clear()
        assertEquals(3, ladder.styles.size)
        assertEquals(MorphAutoSize.Styles(listOf(displayLarge, headlineSmall, titleMedium)), ladder)
        assertEquals(MorphAutoSize.Styles(listOf(displayLarge, headlineSmall, titleMedium)).hashCode(), ladder.hashCode())
        @Suppress("UNCHECKED_CAST")
        assertThrows(UnsupportedOperationException::class.java) { (ladder.styles as MutableList<Any>).clear() }
        assertThrows(IllegalArgumentException::class.java) { MorphAutoSize.Styles(emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { MorphAutoSize.Styles(listOf(TextStyle(fontSize = 0.sp))) }
        assertThrows(IllegalArgumentException::class.java) { MorphAutoSize.Styles(listOf(TextStyle(fontSize = 1.5.em))) }
        assertThrows(IllegalArgumentException::class.java) { MorphAutoSize.Styles(listOf(TextStyle(fontSize = Float.NaN.sp))) }

        var stepBasedLayout: TextLayoutResult? = null
        val stylesReports = mutableListOf<TextLayoutResult>()
        var fallbackLayout: TextLayoutResult? = null
        var inheritedFontLayout: TextLayoutResult? = null
        val text = "Monthly revenue\n$1,248,920"
        rule.setContent {
            Row {
                // StepBased keeps displayLarge's fixed 64.sp lineHeight, so 2 lines overflow a 70.dp box even at minFontSize.
                TextMorph(
                    text = text,
                    modifier = Modifier.width(220.dp).height(70.dp),
                    style = displayLarge.copy(color = Color.Blue, textAlign = TextAlign.Center),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = MorphAutoSize.StepBased(14.sp, 57.sp, 1.sp),
                    onTextLayout = { stepBasedLayout = it },
                )
                // Styles swaps in paired lineHeight and fontWeight while preserving base color and textAlign.
                TextMorph(
                    text = text,
                    modifier = Modifier.width(220.dp).height(70.dp),
                    style = TextStyle(color = Color.Blue, textAlign = TextAlign.Center),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = ladder,
                    onTextLayout = { stylesReports.add(it) },
                )
                // When every rung overflows, Styles falls back to the last rung.
                TextMorph(
                    text = text,
                    modifier = Modifier.width(40.dp).height(20.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = ladder,
                    onTextLayout = { fallbackLayout = it },
                )
                // A step with unspecified fontSize inherits the caller's base fontSize while stepping letterSpacing.
                TextMorph(
                    text = "ABCDEF",
                    modifier = Modifier.width(70.dp),
                    style = TextStyle(fontSize = 16.sp),
                    maxLines = 1,
                    autoSize = MorphAutoSize.Styles(
                        listOf(
                            TextStyle(letterSpacing = 12.sp),
                            TextStyle(letterSpacing = 0.sp, fontWeight = FontWeight.Bold),
                        ),
                    ),
                    onTextLayout = { inheritedFontLayout = it },
                )
            }
        }
        rule.runOnIdle {
            val stepResult = checkNotNull(stepBasedLayout)
            assertEquals(14.sp, stepResult.layoutInput.style.fontSize)
            assertEquals(64.sp, stepResult.layoutInput.style.lineHeight)
            assertTrue(stepResult.hasVisualOverflow || isTruncated(stepResult))

            val styleResult = stylesReports.single()
            assertEquals(24.sp, styleResult.layoutInput.style.fontSize)
            assertEquals(32.sp, styleResult.layoutInput.style.lineHeight)
            assertEquals(FontWeight.Medium, styleResult.layoutInput.style.fontWeight)
            assertEquals(Color.Blue, styleResult.layoutInput.style.color)
            assertEquals(TextAlign.Center, styleResult.layoutInput.style.textAlign)
            assertFalse(styleResult.hasVisualOverflow)
            assertFalse(isTruncated(styleResult))

            val fallback = checkNotNull(fallbackLayout)
            assertEquals(16.sp, fallback.layoutInput.style.fontSize)
            assertTrue(fallback.hasVisualOverflow || isTruncated(fallback))

            val inherited = checkNotNull(inheritedFontLayout)
            assertEquals(16.sp, inherited.layoutInput.style.fontSize)
            assertEquals(0.sp, inherited.layoutInput.style.letterSpacing)
            assertEquals(FontWeight.Bold, inherited.layoutInput.style.fontWeight)
        }
    }

    @Test
    fun autoSizeStylesScalesSmoothlyRespectsExplicitColorAndPreservesOutgoingPaint() {
        val redBgStyle = TextStyle(
            fontSize = 40.sp,
            lineHeight = 46.sp,
            color = Color.Red,
            background = Color.Yellow,
        )
        val gradientStyle = TextStyle(
            fontSize = 16.sp,
            lineHeight = 20.sp,
            brush = Brush.horizontalGradient(listOf(Color.Red, Color.Blue)),
        )
        var text by mutableStateOf("125X")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Row {
                Box(Modifier.testTag("mixed-stage").background(Color.White).padding(8.dp)) {
                    TextMorph(
                        text = text,
                        modifier = Modifier.width(150.dp),
                        maxLines = 1,
                        autoSize = MorphAutoSize.Styles(listOf(redBgStyle, gradientStyle)),
                        duration = 800.milliseconds,
                        respectReducedMotion = false,
                        state = state,
                        plugins = listOf(fade()),
                    )
                }
                Box(Modifier.testTag("color-override").background(Color.White).padding(8.dp)) {
                    TextMorph(
                        text = "Hi",
                        color = Color.Green,
                        autoSize = MorphAutoSize.Styles(listOf(gradientStyle)),
                        onTextLayout = {
                            assertEquals(Color.Green, it.layoutInput.style.color)
                            assertNull(it.layoutInput.style.brush)
                        },
                    )
                }
                Box(Modifier.testTag("producer-override").background(Color.White).padding(8.dp)) {
                    TextMorph(
                        text = "Hi",
                        color = ColorProducer { Color.Green },
                        autoSize = MorphAutoSize.Styles(listOf(gradientStyle)),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertEquals(40.sp, state.layoutResult!!.layoutInput.style.fontSize)
            text = "125,000,000"
        }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(80L)
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertEquals(16.sp, state.layoutResult!!.layoutInput.style.fontSize)
            assertFalse(state.layoutResult!!.hasVisualOverflow)
            assertTrue(state.isAnimating)
            val persistingOne = state.live.first { !it.exiting && it.segment.text == "1" }
            assertNotNull("persisting segment should animate fontPixels", persistingOne.fontPixels)
            assertTrue(
                "persisting segment should be at an intermediate fontScale (was ${persistingOne.fontScale})",
                persistingOne.fontScale > 1.05f && persistingOne.fontScale < 2.45f,
            )
        }
        // Outgoing "X" carried yellow background; the target gradient SrcIn pass must not replace it.
        val mixedMap = rule.onNodeWithTag("mixed-stage").captureToImage().toPixelMap()
        var yellowPixels = 0
        for (y in 0 until mixedMap.height) {
            for (x in 0 until mixedMap.width) {
                val c = mixedMap[x, y]
                if (c.red > 0.8f && c.green > 0.8f && c.red - c.blue > 0.3f) yellowPixels++
            }
        }
        assertTrue("outgoing segment background should remain intact mid-morph (yellow=$yellowPixels)", yellowPixels > 10)

        // Both explicit Color and ColorProducer overloads must override a Styles step's brush.
        for (tag in listOf("color-override", "producer-override")) {
            val map = rule.onNodeWithTag(tag).captureToImage().toPixelMap()
            var green = 0
            var redOrBlue = 0
            for (y in 0 until map.height) {
                for (x in 0 until map.width) {
                    val c = map[x, y]
                    if (c.green > 0.4f && c.green - c.red > 0.2f && c.green - c.blue > 0.2f) green++
                    if (c.red - c.green > 0.25f || c.blue - c.green > 0.25f) redOrBlue++
                }
            }
            assertTrue("$tag should paint explicit green instead of step brush (green=$green, redOrBlue=$redOrBlue)", green > 10 && redOrBlue == 0)
        }
    }

    @Test
    fun autoSizeBidiRedlineKeepsLingerHoldWhenStyleUnchanged() {
        var text by mutableStateOf("שלום\nalpha beta")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                modifier = Modifier.width(260.dp),
                autoSize = MorphAutoSize.Presets(listOf(14.sp, 20.sp)),
                duration = 300.milliseconds,
                respectReducedMotion = false,
                state = state,
                plugins = listOf(redline()),
            )
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { text = "שלום\nalpha gamma" }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(80L)
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertTrue("redline linger hold should remain active for unchanged bidi auto-size style", state.isAnimating)
            val exitingBeta = state.live.first { it.exiting && it.segment.text == "beta" }
            val enteringGamma = state.live.first { !it.exiting && it.segment.text == "gamma" }
            assertTrue(
                "entering 'gamma' should be shifted right of lingering 'beta' (gammaX=${enteringGamma.x.value}, betaRight=${exitingBeta.x.value + exitingBeta.width})",
                enteringGamma.x.value > exitingBeta.x.value + exitingBeta.width - 1f,
            )
        }
    }

    @Test
    fun autoSizeStylesTranslucentBrushFallbackPreservesStyleAlpha() {
        val solidRung = TextStyle(fontSize = 36.sp, color = Color.Red)
        val translucentBrushRung = TextStyle(
            fontSize = 16.sp,
            brush = Brush.horizontalGradient(listOf(Color.Blue, Color.Blue)),
            alpha = 0.25f,
        )
        var text by mutableStateOf("12X")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.testTag("alpha-stage").background(Color.White).padding(8.dp)) {
                TextMorph(
                    text = text,
                    modifier = Modifier.width(150.dp),
                    maxLines = 1,
                    autoSize = MorphAutoSize.Styles(listOf(solidRung, translucentBrushRung)),
                    duration = 800.milliseconds,
                    respectReducedMotion = false,
                    state = state,
                    plugins = listOf(odometer()),
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { text = "19,000,000" }
        rule.mainClock.advanceTimeByFrame()
        // At 100ms of 800ms: handoff (64ms) has ended, exiting "X" (solid red) is still alive,
        // and odometer digit "2" -> "9" is mid-roll — forcing the mixed-style fallback draw path.
        rule.mainClock.advanceTimeBy(100L)
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertFalse(state.layoutResult!!.hasVisualOverflow)
            assertTrue(state.isAnimating)
            assertNull(state.handoffSource)
            assertTrue(
                "mixed-style fallback requires a differently painted live exit alongside rolling rows",
                state.live.any { it.exiting && it.alpha.value > 0.1f && it.layout.layoutInput.style.brush == null },
            )
            assertTrue(
                "odometer digit should have an active rolling strip during capture",
                state.live.any { !it.exiting && it.strip != null },
            )
        }

        val map = rule.onNodeWithTag("alpha-stage").captureToImage().toPixelMap()
        // At 0.25f brush alpha on white, pure blue blends to ~(0.75, 0.75, 1.0); never saturated dark blue (red < 0.55).
        var translucentBlue = 0
        var opaqueBlue = 0
        for (y in 0 until map.height) {
            for (x in 0 until map.width) {
                val c = map[x, y]
                if (c.blue - c.red > 0.1f) {
                    if (c.red >= 0.55f) translucentBlue++ else opaqueBlue++
                }
            }
        }
        assertTrue(
            "translucent brush rung (including rolling odometer rows) should stay translucent in mixed-style fallback (translucent=$translucentBlue, opaque=$opaqueBlue)",
            translucentBlue > 10 && opaqueBlue == 0,
        )
    }

    @Test
    fun autoSizeStylesRestoresRungPaintWhenFixedBlackOverrideRemoved() {
        val redBrushRung = TextStyle(
            fontSize = 28.sp,
            brush = Brush.horizontalGradient(listOf(Color.Red, Color.Red)),
        )
        var overrideColor by mutableStateOf(Color.Black)
        val reports = mutableListOf<TextLayoutResult>()
        rule.setContent {
            Box(Modifier.testTag("toggle-override").background(Color.White).padding(8.dp)) {
                TextMorph(
                    text = "Hello",
                    color = overrideColor,
                    autoSize = MorphAutoSize.Styles(listOf(redBrushRung)),
                    onTextLayout = { reports.add(it) },
                )
            }
        }

        fun countRedPixels(): Int {
            val map = rule.onNodeWithTag("toggle-override").captureToImage().toPixelMap()
            var red = 0
            for (y in 0 until map.height) {
                for (x in 0 until map.width) {
                    val c = map[x, y]
                    if (c.red > 0.5f && c.red - c.green > 0.3f && c.red - c.blue > 0.3f) red++
                }
            }
            return red
        }

        rule.runOnIdle {
            assertEquals(1, reports.size)
            assertEquals(Color.Black, reports.last().layoutInput.style.color)
            assertNull(reports.last().layoutInput.style.brush)
        }
        assertEquals("explicit Color.Black should override rung brush", 0, countRedPixels())

        rule.runOnIdle { overrideColor = Color.Unspecified }
        rule.runOnIdle {
            assertEquals(2, reports.size)
            assertNotNull("removing Color.Black override should restore rung brush", reports.last().layoutInput.style.brush)
        }
        assertTrue("removing Color.Black override should paint rung red", countRedPixels() > 10)

        rule.runOnIdle { overrideColor = Color.Black }
        rule.runOnIdle {
            assertEquals(3, reports.size)
            assertEquals(Color.Black, reports.last().layoutInput.style.color)
            assertNull(reports.last().layoutInput.style.brush)
        }
        assertEquals("re-applying Color.Black should override rung brush again", 0, countRedPixels())
    }

    @Test
    fun explicitColorChangeKeepsOutgoingTextColorDuringMorph() {
        var text by mutableStateOf("AOLD")
        var color by mutableStateOf(Color.Red)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.testTag("color-morph").background(Color.White).padding(8.dp)) {
                TextMorph(
                    text = text,
                    style = TextStyle(fontSize = 32.sp),
                    color = color,
                    duration = 800.milliseconds,
                    respectReducedMotion = false,
                    state = state,
                    plugins = listOf(fade()),
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            text = "ANEW"
            color = Color.Blue
        }
        rule.mainClock.advanceTimeByFrame()
        // At 80ms of 800ms: past the 64ms handoff; persisting "A" is blue and exiting "OLD" is still 60% opaque red.
        rule.mainClock.advanceTimeBy(80L)
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertTrue(state.isAnimating)
            assertNull(state.handoffSource)
        }

        val map = rule.onNodeWithTag("color-morph").captureToImage().toPixelMap()
        var redPixels = 0
        var bluePixels = 0
        for (y in 0 until map.height) {
            for (x in 0 until map.width) {
                val c = map[x, y]
                if (c.red - c.blue > 0.2f && c.red - c.green > 0.2f) redPixels++
                if (c.blue - c.red > 0.2f && c.blue - c.green > 0.2f) bluePixels++
            }
        }
        assertTrue("exiting text should retain its measured red color while persisting text turns blue (red=$redPixels, blue=$bluePixels)", redPixels > 10 && bluePixels > 10)
    }

    /**
     * Morphs a label from rest, where a handoff can start, and returns its state one frame in.
     * [then] changes the text again later.
     */
    private fun changeFromRest(
        from: String,
        to: String,
        plugins: List<MorphPlugin>,
        ease: MorphEase? = null,
        then: ((state: TextMorphState, retarget: (String) -> Unit) -> Unit)? = null,
    ): TextMorphState {
        var text by mutableStateOf(from)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                style = TextStyle(fontSize = 32.sp),
                duration = 400.milliseconds,
                ease = ease,
                locale = androidx.compose.ui.text.intl.Locale("en-US"),
                respectReducedMotion = false,
                state = state,
                plugins = plugins,
            )
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertFalse(state.isAnimating)
            assertTrue("a label at rest draws its whole paragraph", state.useParagraphFragments)
        }
        rule.runOnIdle { text = to }
        rule.mainClock.advanceTimeByFrame()
        then?.invoke(state) { next -> rule.runOnIdle { text = next }; rule.mainClock.advanceTimeByFrame() }
        return state
    }

    @Test
    fun unhandledPlainExitsFadeWithTheHandoff() {
        val state = changeFromRest("ab cd", "ab", plugins = emptyList())
        rule.runOnIdle { assertNotNull(state.handoffSource) }
    }

    @Test
    fun discardedFiguresLeaveNoHandoffCopy() {
        val discarding = morphPlugin("discarding", extends = des.c5inco.torph.plugins.numbers()) {
            for (kind in listOf(MorphKinds.DIGIT, MorphKinds.SYMBOL)) kind(kind) { exit { discard() } }
        }
        // The "1" and the comma leave. A copy of the old paragraph would show them after discard() removed them.
        val state = changeFromRest("1,234", "234", listOf(discarding))
        rule.runOnIdle {
            assertTrue(state.isAnimating)
            assertNull(state.handoffSource)
        }
    }

    @Test
    fun discardedTextLeavesNoHandoffCopy() {
        val discarding = morphPlugin("discarding") { text { exit { discard() } } }
        val state = changeFromRest("ab cd", "ab", listOf(discarding))
        rule.runOnIdle {
            assertTrue(state.isAnimating)
            assertNull(state.handoffSource)
        }
    }

    @Test
    fun discardingASettledArrivalLeavesNoHandoffCopy() {
        val discarding = morphPlugin("discarding") { text { exit { discard() } } }
        // "c" arrives and settles, so the copy of the label at rest draws it.
        val state = changeFromRest("ab", "abc", listOf(discarding)) { _, retarget ->
            rule.mainClock.advanceTimeBy(1000L)
            retarget("ab")
        }
        rule.runOnIdle {
            assertTrue(state.isAnimating)
            assertNull(state.handoffSource)
        }
    }

    @Test
    fun discardingAKeptArrivalOnALaterRetargetKeepsTheHandoff() {
        val plugin = morphPlugin("discard cd") {
            text { exit { if (segment.text == "c" || segment.text == "d") discard() else to(alpha = 0f) } }
        }
        // "z" fades, so the handoff runs. "c" arrives after the copy was made, stays through "abcd",
        // and is discarded inside the 64 ms, which must not end a handoff that never drew it.
        val state = changeFromRest("abz", "abc", listOf(plugin)) { state, retarget ->
            rule.runOnIdle { assertNotNull(state.handoffSource) }
            retarget("abcd")
            retarget("abd")
        }
        rule.runOnIdle { assertNotNull(state.handoffSource) }
    }

    @Test
    fun figuresLeavingWithoutAnExitHookLeaveNoHandoffCopy() {
        // Every exit passes, so the figures leave at once through numbers()' slot with no hook.
        val passing = morphPlugin("passing", extends = des.c5inco.torph.plugins.numbers()) {
            for (kind in listOf(MorphKinds.DIGIT, MorphKinds.SYMBOL)) kind(kind) { exit { pass() } }
        }
        val state = changeFromRest("1,234", "234", listOf(passing))
        rule.runOnIdle {
            assertTrue(state.isAnimating)
            assertNull(state.handoffSource)
        }
    }

    @Test
    fun discardingAnUntypedArrivalKeepsTheHandoff() {
        // "d" is still waiting to be typed when the retarget discards it, so the old copy never drew it.
        val state = changeFromRest("abc", "abd", listOf(des.c5inco.torph.plugins.typewriter())) { state, retarget ->
            rule.runOnIdle { assertNotNull(state.handoffSource) }
            rule.mainClock.advanceTimeBy(16L)
            retarget("abx")
        }
        rule.runOnIdle { assertNotNull(state.handoffSource) }
    }

    @Test
    fun springHandoffNeverOutlastsTheSpring() {
        // Critically damped, settling within 0.001 in about 25 ms: well inside the 64 ms limit.
        val quick = MorphEase.Spring(stiffness = 136_900f, damping = 740f)
        val state = changeFromRest("AAA", "BBB", plugins = emptyList(), ease = quick)
        rule.runOnIdle { assertNotNull(state.handoffSource) }
        rule.mainClock.advanceTimeBy(32L)
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { assertNull(state.handoffSource) }
    }

    @Test
    fun handoffFadesSourceBackgroundSmoothly() {
        val bgStyle = TextStyle(fontSize = 32.sp, color = Color.Black, background = Color.Yellow)
        val plainStyle = TextStyle(fontSize = 16.sp, color = Color.Black)
        var text by mutableStateOf("AAA")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.testTag("handoff-bg").background(Color.White).padding(8.dp)) {
                TextMorph(
                    text = text,
                    modifier = Modifier.width(150.dp),
                    maxLines = 1,
                    autoSize = MorphAutoSize.Styles(listOf(bgStyle, plainStyle)),
                    duration = 400.milliseconds,
                    respectReducedMotion = false,
                    state = state,
                    plugins = emptyList(),
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()
        val beforeMap = rule.onNodeWithTag("handoff-bg").captureToImage().toPixelMap()
        fun countSaturatedYellow(map: androidx.compose.ui.graphics.PixelMap): Int {
            var count = 0
            for (y in 0 until map.height) {
                for (x in 0 until map.width) {
                    val c = map[x, y]
                    if (c.red > 0.85f && c.green > 0.85f && c.blue < 0.2f) count++
                }
            }
            return count
        }
        assertTrue("baseline should have solid yellow background", countSaturatedYellow(beforeMap) > 50)

        rule.runOnIdle { text = "BBBBBBBBBBBB" }
        rule.mainClock.advanceTimeByFrame()
        // Sample inside the 64 ms handoff (at ~48 ms, handoffProgress ~0.75 so sourceFade ~0.25).
        // With plugins = emptyList(), only handoffSource carries the yellow background.
        rule.mainClock.advanceTimeBy(48L)
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertNotNull("should still be inside handoff at 48ms", state.handoffSource)
        }
        val duringHandoff = rule.onNodeWithTag("handoff-bg").captureToImage().toPixelMap()
        assertEquals(
            "source background should fade during handoff instead of staying full solid yellow",
            0,
            countSaturatedYellow(duringHandoff),
        )
    }

    @Test
    fun replacingDynamicColorProducerUnderStylesSkipsRelayout() {
        val redStyle = TextStyle(fontSize = 24.sp, color = Color.Red)
        var targetColor by mutableStateOf(Color.Green)
        var layoutCount = 0
        rule.setContent {
            // Capture targetColor directly so each recomposition creates a new ColorProducer instance.
            val captured = targetColor
            Box(Modifier.testTag("dynamic-producer-styles").background(Color.White).padding(8.dp)) {
                TextMorph(
                    text = "Hello",
                    color = ColorProducer { captured },
                    autoSize = MorphAutoSize.Styles(listOf(redStyle)),
                    onTextLayout = { layoutCount++ },
                )
            }
        }
        rule.runOnIdle {
            assertEquals(1, layoutCount)
            targetColor = Color.Blue
        }
        rule.runOnIdle {
            assertEquals("replacing a dynamic ColorProducer under Styles must not re-measure", 1, layoutCount)
        }
        val map = rule.onNodeWithTag("dynamic-producer-styles").captureToImage().toPixelMap()
        var blue = 0
        var green = 0
        for (y in 0 until map.height) {
            for (x in 0 until map.width) {
                val c = map[x, y]
                if (c.blue - c.red > 0.25f && c.blue - c.green > 0.25f) blue++
                if (c.green - c.red > 0.25f && c.green - c.blue > 0.25f) green++
            }
        }
        assertTrue("replaced dynamic ColorProducer should redraw blue (blue=$blue, green=$green)", blue > 10 && green == 0)
    }

    @Test
    fun exitingSegmentBackgroundFadesAfterHandoff() {
        val bgStyle = TextStyle(fontSize = 32.sp, color = Color.Black, background = Color.Yellow)
        val plainStyle = TextStyle(fontSize = 16.sp, color = Color.Black)
        var text by mutableStateOf("AAA")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.testTag("seg-bg-fade").background(Color.White).padding(8.dp)) {
                TextMorph(
                    text = text,
                    modifier = Modifier.width(150.dp),
                    maxLines = 1,
                    autoSize = MorphAutoSize.Styles(listOf(bgStyle, plainStyle)),
                    duration = 800.milliseconds,
                    respectReducedMotion = false,
                    state = state,
                    plugins = listOf(fade()),
                )
            }
        }
        rule.mainClock.advanceTimeByFrame()
        fun countSaturatedYellow(map: androidx.compose.ui.graphics.PixelMap): Int {
            var count = 0
            for (y in 0 until map.height) {
                for (x in 0 until map.width) {
                    val c = map[x, y]
                    if (c.red > 0.85f && c.green > 0.85f && c.blue < 0.2f) count++
                }
            }
            return count
        }
        val before = rule.onNodeWithTag("seg-bg-fade").captureToImage().toPixelMap()
        assertTrue("baseline should have solid yellow background", countSaturatedYellow(before) > 50)

        rule.runOnIdle { text = "BBBBBBBBBBBB" }
        rule.mainClock.advanceTimeByFrame()
        // At 120ms of 800ms: handoff (64ms) is finished; fadeOut (0..200ms) is at alpha ~0.40.
        rule.mainClock.advanceTimeBy(120L)
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertTrue(state.isAnimating)
            assertNull("handoff should be complete at 120ms", state.handoffSource)
            assertTrue("exiting AAA should still be live", state.live.any { it.exiting && it.alpha.value > 0.1f })
        }
        val afterHandoff = rule.onNodeWithTag("seg-bg-fade").captureToImage().toPixelMap()
        assertEquals(
            "exiting segment background should fade with segment alpha after handoff",
            0,
            countSaturatedYellow(afterHandoff),
        )
    }

    @Test
    fun redlineKeepsLingerHoldOnPaintOnlyColorChange() {
        var text by mutableStateOf("alpha beta")
        var color by mutableStateOf(Color.Black)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                style = TextStyle(fontSize = 20.sp),
                color = color,
                duration = 300.milliseconds,
                respectReducedMotion = false,
                state = state,
                plugins = listOf(redline()),
            )
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            text = "alpha gamma"
            color = Color.Blue
        }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(80L)
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertTrue("redline linger hold should stay active when only color changes", state.isAnimating)
            val exitingBeta = state.live.first { it.exiting && it.segment.text == "beta" }
            val enteringGamma = state.live.first { !it.exiting && it.segment.text == "gamma" }
            assertTrue(
                "entering 'gamma' should stay shifted right of lingering 'beta' (gammaX=${enteringGamma.x.value}, betaRight=${exitingBeta.x.value + exitingBeta.width})",
                enteringGamma.x.value > exitingBeta.x.value + exitingBeta.width - 1f,
            )
        }
    }

    @Test
    fun redlineKeepsLingerHoldWhenRemovingBrushOnModifierTextMorph() {
        var text by mutableStateOf("alpha beta")
        var style by mutableStateOf(
            TextStyle(fontSize = 20.sp, brush = Brush.horizontalGradient(listOf(Color.Red, Color.Blue))),
        )
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(
                Modifier.textMorph(
                    state = state,
                    text = text,
                    style = style,
                    options = MorphOptions(duration = 300.milliseconds, plugins = listOf(redline())),
                ),
            )
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            text = "alpha gamma"
            // Color.Unspecified + brush = null on Modifier.textMorph must still match brush style geometry.
            style = TextStyle(fontSize = 20.sp)
        }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(80L)
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertTrue("redline linger hold should stay active when brush is removed", state.isAnimating)
            val exitingBeta = state.live.first { it.exiting && it.segment.text == "beta" }
            val enteringGamma = state.live.first { !it.exiting && it.segment.text == "gamma" }
            assertTrue(
                "entering 'gamma' should stay shifted right of lingering 'beta' after brush removal (gammaX=${enteringGamma.x.value}, betaRight=${exitingBeta.x.value + exitingBeta.width})",
                enteringGamma.x.value > exitingBeta.x.value + exitingBeta.width - 1f,
            )
        }
    }

    @Test
    fun redlineKeepsLingerHoldDespiteOlderDifferentlySizedExit() {
        val largeRung = TextStyle(fontSize = 48.sp)
        val smallRung = TextStyle(fontSize = 14.sp)
        var text by mutableStateOf("old")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                modifier = Modifier.width(240.dp),
                maxLines = 1,
                autoSize = MorphAutoSize.Styles(listOf(largeRung, smallRung)),
                duration = 400.milliseconds,
                respectReducedMotion = false,
                state = state,
                plugins = listOf(redline()),
            )
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertEquals(48.sp, state.layoutResult!!.layoutInput.style.fontSize)
            // First edit drops from 48.sp to 14.sp, leaving "old" exiting at 48.sp.
            text = "alpha beta longword"
        }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(40L)
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertEquals(14.sp, state.layoutResult!!.layoutInput.style.fontSize)
            assertFalse(state.layoutResult!!.hasVisualOverflow)
            assertTrue("older 48.sp exit should still be live", state.live.any { it.exiting && it.layout.layoutInput.style.fontSize == 48.sp })
            // Second edit stays at 14.sp and replaces "beta" with "gamma"; older 48.sp exit must not veto linger.
            text = "alpha gamma longword"
        }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(80L)
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertFalse(state.layoutResult!!.hasVisualOverflow)
            val exitingBeta = state.live.first { it.exiting && it.segment.text == "beta" }
            val enteringGamma = state.live.first { !it.exiting && it.segment.text == "gamma" }
            assertTrue(
                "entering 'gamma' should stay shifted right of lingering 'beta' even while older 48.sp exit fades out (gammaX=${enteringGamma.x.value}, betaRight=${exitingBeta.x.value + exitingBeta.width})",
                enteringGamma.x.value > exitingBeta.x.value + exitingBeta.width - 1f,
            )
        }
    }
}
