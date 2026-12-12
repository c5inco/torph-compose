package des.c5inco.torph.compose

import android.os.Debug
import android.util.Log
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import des.c5inco.torph.plugins.odometer
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class WheelAllocationTest {
    @get:Rule val rule = createComposeRule()

    @Test fun defaultWindow() = measure(MorphClip.Default)
    @Test fun wideWindow() = measure(MorphClip(overflow = 0.8f))

    // Sample repeated draws on one canvas to isolate row painting from the frame scheduler.
    private fun measure(clip: MorphClip) {
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            state.style = TextStyle(fontSize = 16.sp)
            state.options = MorphOptions(plugins = listOf(odometer()), clip = clip)
            for (digit in listOf("1", "5")) {
                state.text = digit
                state.measure(Constraints(), LayoutDirection.Ltr)
            }
            val wheel = state.live.single()
            check(wheel.strip is WheelStrip)
            val canvas = Canvas(ImageBitmap(200, 240))
            CanvasDrawScope().draw(state.layoutResult!!.layoutInput.density, LayoutDirection.Ltr, canvas, Size(200f, 240f)) {
                translate(60f, 80f) {
                    fun frames(count: Int) {
                        repeat(count) {
                            wheel.stripProgress.snapTo(1f + (it % 128 + 0.5f) / 64f)
                            state.drawLiveSegments(this)
                        }
                    }
                    frames(1024)
                    Runtime.getRuntime().gc()
                    val samples = LongArray(5) {
                        val before = Debug.getRuntimeStat("art.gc.bytes-allocated").toLong()
                        frames(2048)
                        (Debug.getRuntimeStat("art.gc.bytes-allocated").toLong() - before) / 2048
                    }
                    samples.sort()
                    Log.i("WheelAllocation", "overflow=${clip.overflow} bytes/frame=${samples.contentToString()}")
                    assertTrue("allocated ${samples[2]} bytes per wheel frame", samples[2] < 256)
                }
            }
        }
    }
}
