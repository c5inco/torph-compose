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
import androidx.compose.ui.graphics.Color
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

}
