package des.c5inco.torph.compose

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.filters.SdkSuppress
import des.c5inco.torph.plugins.classic
import des.c5inco.torph.plugins.fade
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Ink a plugin draws outside a segment's box, or outside the node while its width animates. */
class InkBleedTest {
    @get:Rule val rule = createComposeRule()

    private var text by mutableStateOf("")
    private var nodeWidth = 0
    private lateinit var state: TextMorphState

    private fun show(first: String, plugin: MorphPlugin) {
        text = first
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                Box(Modifier.size(400.dp, 72.dp).background(Color.Black).testTag("stage").padding(start = 24.dp),
                    contentAlignment = Alignment.CenterStart) {
                    TextMorph(text, Modifier.testTag("text").onSizeChanged { nodeWidth = it.width },
                        style = TextStyle(fontSize = 22.sp), color = Color.White, state = state, plugins = listOf(plugin))
                }
            }
        }
        rule.mainClock.advanceTimeBy(1000)
    }

    private fun changeAndWait(next: String, ms: Int) {
        rule.runOnIdle { text = next }
        rule.mainClock.advanceTimeByFrame()
        repeat(ms / 16) { rule.mainClock.advanceTimeByFrame() }
    }

    /** Rightmost column of the stage with bright ink, in stage pixels. */
    private fun inkRight(bitmap: Bitmap): Int {
        var right = -1
        for (x in 0 until bitmap.width) for (y in 0 until bitmap.height) {
            if ((bitmap.getPixel(x, y) shr 8 and 255) > 40) right = maxOf(right, x)
        }
        return right
    }

    private fun assertExitInkPastNode(plugin: MorphPlugin, from: String, to: String) {
        show(from, plugin)
        changeAndWait(to, 128)
        val stage = rule.onNodeWithTag("stage").captureToImage().asAndroidBitmap()
        val nodeRight = 48 + nodeWidth
        val ink = inkRight(stage)
        // The leaving word is still on screen, well to the right of the shrinking node.
        assertTrue("leaving ink ends at $ink, node at $nodeRight", ink > nodeRight + 40)
    }

    @Test fun leavingNeonOutlivesShrinkingWidth() =
        assertExitInkPastNode(des.c5inco.torph.plugins.neon(), "OPEN LATE", "OPEN")

    @SdkSuppress(minSdkVersion = 31)
    @Test fun leavingBlurOutlivesShrinkingWidth() =
        assertExitInkPastNode(des.c5inco.torph.plugins.blur(), "Processing Transaction", "Transaction Safe")

    @Test fun leavingRtlWordsOutliveShrinkingWidth() {
        text = "שלום עולם גדול מאוד"
        var nodeX = 0f
        var stageX = 0f
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            CompositionLocalProvider(LocalDensity provides Density(2f), LocalLayoutDirection provides LayoutDirection.Rtl) {
                Box(Modifier.size(400.dp, 72.dp).background(Color.Black).testTag("stage")
                    .onGloballyPositioned { stageX = it.positionInRoot().x }.padding(start = 24.dp),
                    contentAlignment = Alignment.CenterStart) {
                    TextMorph(text, Modifier.onGloballyPositioned { nodeX = it.positionInRoot().x - stageX },
                        style = TextStyle(fontSize = 22.sp), color = Color.White, state = state,
                        plugins = listOf(des.c5inco.torph.plugins.neon()))
                }
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        changeAndWait("שלום", 128)
        val stage = rule.onNodeWithTag("stage").captureToImage().asAndroidBitmap()
        var left = stage.width
        for (x in 0 until stage.width) for (y in 0 until stage.height) {
            if ((stage.getPixel(x, y) shr 8 and 255) > 40) { left = minOf(left, x); break }
        }
        // The leaving words sit left of the node, which now hugs "שלום" at the start (right) edge.
        assertTrue("leaving ink starts at $left, node at ${nodeX.toInt()}", left < nodeX - 160)
    }

    @Test fun leavingLinesOutliveShrinkingHeight() {
        text = "One\nTwo\nThree\nFour"
        var nodeHeight = 0
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                Box(Modifier.size(400.dp, 240.dp).background(Color.Black).testTag("stage").padding(top = 8.dp),
                    contentAlignment = Alignment.TopStart) {
                    TextMorph(text, Modifier.onSizeChanged { nodeHeight = it.height },
                        style = TextStyle(fontSize = 22.sp), color = Color.White, state = state,
                        plugins = listOf(des.c5inco.torph.plugins.neon()))
                }
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        changeAndWait("One", 128)
        val stage = rule.onNodeWithTag("stage").captureToImage().asAndroidBitmap()
        var bottom = -1
        for (y in 0 until stage.height) for (x in 0 until stage.width) {
            if ((stage.getPixel(x, y) shr 8 and 255) > 40) { bottom = y; break }
        }
        assertTrue("leaving ink ends at $bottom, node at ${16 + nodeHeight}", bottom > 16 + nodeHeight + 60)
    }

    @Test fun growingLayerKeepsTheNodesBoundsAndParentClip() {
        text = "OPEN LATE"
        var taps = 0
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                Box(Modifier.size(400.dp, 72.dp).background(Color.Black).testTag("stage").padding(start = 24.dp),
                    contentAlignment = Alignment.CenterStart) {
                    // The parent clips at 100dp, inside "OPEN LATE" but past "OPEN": the leaving
                    // LATE must not draw past it.
                    Box(Modifier.size(100.dp, 72.dp).clipToBounds(), contentAlignment = Alignment.CenterStart) {
                        TextMorph(text, Modifier.wrapContentWidth(Alignment.Start, unbounded = true).testTag("text").onSizeChanged { nodeWidth = it.width }
                            .background(Color.Blue).clickable { taps++ },
                            style = TextStyle(fontSize = 22.sp), color = Color.White, state = state,
                            plugins = listOf(des.c5inco.torph.plugins.neon()))
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        changeAndWait("OPEN", 128)
        assertTrue("the morph has settled too early", state.isAnimating)
        assertTrue("node at $nodeWidth no longer inside the clip", nodeWidth + 12 < 200)

        // Semantics bounds are the node's own size, not the grown layer's.
        val node = rule.onNodeWithTag("text").fetchSemanticsNode()
        assertEquals(nodeWidth, node.size.width)
        assertEquals(48f, node.positionInRoot.x - rule.onNodeWithTag("stage").fetchSemanticsNode().positionInRoot.x, 0.5f)

        val stage = rule.onNodeWithTag("stage").captureToImage().asAndroidBitmap()
        val nodeRight = 48 + nodeWidth
        fun blue(x: Int) = (0 until stage.height).any { y -> (stage.getPixel(x, y) and 255) > 200 && (stage.getPixel(x, y) shr 16 and 255) < 60 }
        // The app's background covers the node, and stops at its edge.
        assertTrue("no background inside the node", blue(nodeRight - 4))
        assertTrue("background past the node's edge", (nodeRight + 2 until stage.width).none(::blue))
        // No ink past the clipping parent.
        assertTrue("ink past the clipping parent ends at ${inkRight(stage)}", inkRight(stage) < 48 + 200 + 2)

        // A tap in the grown margin is not a tap on the text; one inside it is. The node keeps
        // shrinking as each click advances the clock, so each reads its edge afresh.
        rule.onNodeWithTag("stage").performTouchInput { click(Offset((48 + nodeWidth + 6).toFloat(), centerY)) }
        rule.mainClock.advanceTimeByFrame()
        assertTrue("the morph has settled too early", state.isAnimating)
        assertEquals(0, taps)
        rule.onNodeWithTag("stage").performTouchInput { click(Offset((48 + nodeWidth - 6).toFloat(), centerY)) }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(1, taps)
    }

    @Test fun shadowInsideParagraphFollowsItsGlyphs() {
        // As neon() is set up: letters entering one by one, each a slice of the paragraph.
        val plugin = morphPlugin("red shadow", extends = fade()) {
            letters = true
            runs { claim { _, _ -> true }; enter(null); exit(null) }
            text { enter {
                // Only C casts a shadow: every slice draws the whole paragraph, so a shadow on all
                // letters would reach past C's slice through its neighbours' slices anyway.
                val casts = segment.text == "C"
                from { effect = 1f }
                draw { if (casts) it.content(Color.White, Shadow(Color.Red, Offset(16f, 0f))) else it.content() }
            } }
        }
        show("OPEN", plugin)
        changeAndWait("CLOSED", 160)
        val cell = rule.runOnIdle { state.live.first { it.segment.text == "C" && !it.exiting }.cell }
        val image = rule.onNodeWithTag("text").captureToImage().asAndroidBitmap()
        fun red(x: Int) = (0 until image.height).any { y ->
            val c = image.getPixel(x, y)
            (c shr 16 and 255) > 80 && (c shr 8 and 255) < 60
        }
        val reach = (cell.right + 16 + 4).toInt()
        // C's shadow, and only C's: a slice drawing the paragraph's shadow also shadows the
        // neighbours it shares the paragraph with, as boxes cut at the slice edges.
        assertTrue("no shadow beside C", (cell.right.toInt() until reach).any(::red))
        val stray = (reach until image.width).filter(::red)
        assertTrue("shadow beyond C's glyph at $stray", stray.isEmpty())
    }

    @Test fun intrinsicMeasurementWorksAtRestAndMidMorph() {
        text = "Initial label"
        var boxWidth = 0
        var rowHeight = 0
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Box(Modifier.width(IntrinsicSize.Max).onSizeChanged { boxWidth = it.width }) {
                Row(Modifier.height(IntrinsicSize.Min).onSizeChanged { rowHeight = it.height }) {
                    TextMorph(text, state = state, style = TextStyle(fontSize = 20.sp), plugins = listOf(fade()))
                }
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        assertTrue("expected positive intrinsic width: $boxWidth", boxWidth > 0)
        assertTrue("expected positive intrinsic height: $rowHeight", rowHeight > 0)

        changeAndWait("Shorter", 96)
        assertTrue("expected active morph during intrinsic query", state.isAnimating)
        assertTrue("expected positive mid-morph intrinsic width: $boxWidth", boxWidth > 0)
        assertTrue("expected positive mid-morph intrinsic height: $rowHeight", rowHeight > 0)
    }

    @Test fun inkBleedStaysWithinPackedConstraintsBoundary() {
        text = "Alpha"
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Layout(
                    content = {
                        TextMorph(text, state = state, style = TextStyle(fontSize = 16.sp), plugins = listOf(fade()))
                    },
                ) { measurables, _ ->
                    measurables[0].measure(Constraints.fixed(32_760, 32_760))
                    layout(64, 64) {}
                }
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        changeAndWait("Beta", 64)
        assertTrue("expected active morph at packing boundary", state.isAnimating)
        val layerW = 32_760 + state.inkLeft + state.inkRight
        val layerH = 32_760 + state.inkTop + state.inkBottom
        val packed = Constraints.fixed(layerW, layerH)
        assertEquals(layerW, packed.maxWidth)
        assertEquals(layerH, packed.maxHeight)

        // Independently maximized shapes across an interruption must also pack safely.
        rule.runOnIdle {
            state.updateInkBleed(IntSize(200, 100_000), 16f, LayoutDirection.Ltr)
            state.updateInkBleed(IntSize(100_000, 200), 16f, LayoutDirection.Ltr)
            val w = 100_000 + state.inkLeft + state.inkRight
            val h = 200 + state.inkTop + state.inkBottom
            val c = Constraints.fixed(w, h)
            assertEquals(w, c.maxWidth)
            assertEquals(h, c.maxHeight)
        }
    }

    @Test fun leavingClassicInkSurvivesOnPhysicalRightInLeftAlignedRtlHost() {
        text = "Processing Transaction"
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            CompositionLocalProvider(LocalDensity provides Density(2f), LocalLayoutDirection provides LayoutDirection.Rtl) {
                Box(
                    Modifier.size(400.dp, 72.dp).background(Color.Black).testTag("stage").padding(start = 24.dp),
                    contentAlignment = AbsoluteAlignment.CenterLeft,
                ) {
                    TextMorph(
                        text,
                        Modifier.onSizeChanged { nodeWidth = it.width },
                        style = TextStyle(fontSize = 22.sp),
                        color = Color.White,
                        state = state,
                        sizeMode = MorphSizeMode.Snap,
                        plugins = listOf(classic()),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        changeAndWait("OK", 96)
        assertTrue("classic morph should still be animating", state.isAnimating)
        val stage = rule.onNodeWithTag("stage").captureToImage().asAndroidBitmap()
        // Padding start in RTL is on the right edge, so the node's left edge is at x = 0.
        // Leaving "Processing Transaction" extends far past nodeWidth + 3em (~132 px) on the right.
        val ink = inkRight(stage)
        assertTrue("leaving ink ends at $ink, expected well past nodeWidth ($nodeWidth) + 3em", ink > nodeWidth + 180)
    }

    @Test fun leavingLtrPrefixSurvivesPastStartBleed() {
        text = "Processing Long Prefix OK"
        var nodeX = 0f
        var stageX = 0f
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            CompositionLocalProvider(LocalDensity provides Density(2f)) {
                Box(
                    Modifier.size(420.dp, 72.dp).background(Color.Black).testTag("stage")
                        .onGloballyPositioned { stageX = it.positionInRoot().x },
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    TextMorph(
                        text,
                        Modifier.onGloballyPositioned { nodeX = it.positionInRoot().x - stageX },
                        style = TextStyle(fontSize = 22.sp),
                        color = Color.White,
                        state = state,
                        sizeMode = MorphSizeMode.Snap,
                        plugins = listOf(fade()),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        changeAndWait("OK", 96)
        assertTrue("fade morph should still be animating", state.isAnimating)
        val stage = rule.onNodeWithTag("stage").captureToImage().asAndroidBitmap()
        var left = stage.width
        for (x in 0 until stage.width) for (y in 0 until stage.height) {
            if ((stage.getPixel(x, y) shr 8 and 255) > 40) { left = minOf(left, x); break }
        }
        // "Processing Long Prefix" slides left past -3em (~132 px) from the snapped "OK" node.
        assertTrue("leaving prefix starts at $left, expected well left of nodeX (${nodeX.toInt()}) - 3em", left < nodeX - 180)
    }
}
