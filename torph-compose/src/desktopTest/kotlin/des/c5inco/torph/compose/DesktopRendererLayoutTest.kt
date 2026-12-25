package des.c5inco.torph.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import des.c5inco.torph.core.Segmentation
import des.c5inco.torph.plugins.blur
import des.c5inco.torph.plugins.rows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DesktopRendererLayoutTest {
    @get:Rule val rule = createComposeRule()

    private lateinit var state: TextMorphState
    private var text by mutableStateOf("")
    private var color by mutableStateOf(Color.Red)

    private fun render(
        initial: String,
        modifier: Modifier = Modifier,
        plugins: List<MorphPlugin> = defaultPlugins,
        segmentation: Segmentation = Segmentation.AUTO,
    ) {
        text = initial
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text, modifier.testTag("label").background(Color.White),
                style = TextStyle(color = color, fontSize = 24.sp),
                state = state,
                respectReducedMotion = false,
                plugins = plugins,
                segmentation = segmentation,
            )
        }
        rule.waitForIdle()
    }

    private fun capture() = rule.onNodeWithTag("label").captureToImage().toPixelMap()

    private fun assertInkOnEveryLine() {
        val pixels = capture()
        val layout = state.layoutResult!!
        assertTrue(layout.lineCount > 1)
        for (line in 0 until layout.lineCount) {
            val band = layout.getLineTop(line).toInt().coerceAtLeast(0) until
                layout.getLineBottom(line).toInt().coerceAtMost(pixels.height)
            assertTrue("missing ink on line $line", band.any { y ->
                (0 until pixels.width).any { x -> pixels[x, y].green < 0.8f }
            })
        }
    }

    @Test
    fun wrappedRowDrawsEveryLineAndMotionResumesForShortRows() {
        render("abcdefghijklmnopqrstuvwxyz", Modifier.width(72.dp), listOf(rows()))
        assertInkOnEveryLine()
        rule.runOnIdle { text = "One" }
        rule.mainClock.advanceTimeBy(1000)
        rule.runOnIdle { text = "Two" }
        rule.mainClock.advanceTimeBy(96)
        rule.runOnIdle { assertTrue(state.isAnimating) }
    }

    @Test
    fun longWordWrapsWhenReplacingShortText() {
        render("One", Modifier.width(72.dp), segmentation = Segmentation.WORD)
        rule.runOnIdle { text = "abcdefghijklmnopqrstuvwxyz" }
        rule.mainClock.advanceTimeBy(3000)
        assertInkOnEveryLine()
    }

    private fun assertBlueFirstLine() {
        val pixels = capture()
        val layout = state.layoutResult!!
        val right = layout.getBoundingBox(4).right.toInt()
        var blue = 0
        for (y in 0 until layout.getLineBottom(0).toInt()) for (x in 0 until right) {
            val pixel = pixels[x, y]
            if (pixel.blue > pixel.red + 0.05f) blue++
            assertTrue("stale red ink at $x, $y", pixel.red <= pixel.blue)
        }
        assertTrue("missing blue ink", blue > 10)
    }

    @Test
    fun retainedWordUsesNewStyleAfterSettling() {
        render("Order\nPending")
        rule.runOnIdle {
            text = "Order\nReady"
            color = Color.Blue
        }
        rule.mainClock.advanceTimeBy(96)
        rule.runOnIdle { assertTrue(state.isAnimating) }
        rule.mainClock.advanceTimeBy(2904)
        assertBlueFirstLine()
    }

    @Test
    fun interruptedBlurRecordsNewParagraphInkWhileStillBlurred() {
        render("", Modifier.width(180.dp), plugins = listOf(blur()))
        rule.runOnIdle { text = "Order" }
        rule.mainClock.advanceTimeBy(96)
        rule.onNodeWithTag("label").captureToImage()
        rule.runOnIdle {
            assertTrue(state.ensurePreparedLive().first().motion!!.blurred!!.recordedLayerSize.width > 0f)
            text = "Order Ready"
            color = Color.Blue
        }
        rule.mainClock.advanceTimeBy(32)
        rule.runOnIdle { assertTrue(state.ensurePreparedLive().first().motion!!.blur.value > 0.25f) }
        assertBlueFirstLine()
    }
}
