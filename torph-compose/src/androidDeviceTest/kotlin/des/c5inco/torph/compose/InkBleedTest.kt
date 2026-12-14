package des.c5inco.torph.compose

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.filters.SdkSuppress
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
}
