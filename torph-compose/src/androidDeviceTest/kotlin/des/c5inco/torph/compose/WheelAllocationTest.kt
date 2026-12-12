package des.c5inco.torph.compose

import android.os.Debug
import android.util.Log
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import des.c5inco.torph.plugins.odometer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WheelAllocationTest {
    @get:Rule val rule = createComposeRule()

    @Test fun defaultWindow() = measure(null)
    @Test fun tabularWindow() = measure("'tnum'")

    // Sample repeated draws on one canvas to isolate row painting from the frame scheduler.
    private fun measure(features: String?) {
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            state.style = TextStyle(fontSize = 16.sp, color = Color.Black, fontFeatureSettings = features)
            state.options = MorphOptions(plugins = listOf(odometer()))
            for (digit in listOf("1", "5")) {
                state.text = digit
                state.measure(Constraints(), LayoutDirection.Ltr)
            }
            val wheel = state.live.single()
            val strip = wheel.strip as WheelStrip
            val canvas = Canvas(ImageBitmap(200, 240))
            CanvasDrawScope().draw(state.layoutResult!!.layoutInput.density, LayoutDirection.Ltr, canvas, Size(200f, 240f)) {
                translate(60f, 80f) {
                    // Observe the two layouts selected for painting, including invisible rows.
                    // Native Canvas can skip fully clipped glyphs or split one paragraph into runs.
                    val rows = mutableListOf<Int>()
                    wheel.strip = WheelStrip(1, strip.size, object : AbstractList<TextLayoutResult>() {
                        override val size = 10
                        override fun get(index: Int): TextLayoutResult {
                            rows.add(index)
                            return strip.row(index - 1)
                        }
                    }, 1)
                    for (step in -32..288) {
                        rows.clear()
                        wheel.stripProgress.snapTo(step / 64f)
                        state.drawLiveSegments(this)
                        val digit = 1 + Math.floorDiv(step, 64)
                        assertEquals("step=$step", listOf(digit, digit + 1), rows)
                    }
                    wheel.strip = strip
                    fun frames(count: Int, start: Int, steps: Int) {
                        repeat(count) {
                            wheel.stripProgress.snapTo((start + it % steps) / 64f)
                            state.drawLiveSegments(this)
                        }
                    }
                    frames(1024, 0, 256)
                    Runtime.getRuntime().gc()
                    fun window(name: String, start: Int, steps: Int) {
                        val samples = LongArray(3) {
                            val before = Debug.getRuntimeStat("art.gc.bytes-allocated").toLong()
                            frames(4096, start, steps)
                            (Debug.getRuntimeStat("art.gc.bytes-allocated").toLong() - before) / 4096
                        }
                        samples.sort()
                        Log.i("WheelAllocation", "$name features=$features bytes/frame=${samples.contentToString()}")
                        assertTrue("$name allocated ${samples[1]} bytes/frame", samples[1] <= 80)
                    }
                    window("negative", -32, 32)
                    window("first", 0, 32)
                    window("middle", 32, 192)
                    window("integer", 128, 1)
                    window("last", 224, 32)
                    window("overshoot", 256, 32)
                }
            }
        }
    }
}
