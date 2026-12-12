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
    @Test fun tabularWindow() = measure(MorphClip.Default, "'tnum'")
    @Test fun wideWindow() = measure(MorphClip(overflow = 0.8f))

    // Sample repeated draws on one canvas to isolate row painting from the frame scheduler.
    private fun measure(clip: MorphClip, features: String? = null) {
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            state.style = TextStyle(fontSize = 16.sp, color = Color.Black, fontFeatureSettings = features)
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
                            wheel.stripProgress.snapTo((it % 256) / 64f)
                            state.drawLiveSegments(this)
                        }
                    }
                    frames(1024)
                    Runtime.getRuntime().gc()
                    val samples = LongArray(5) {
                        val before = Debug.getRuntimeStat("art.gc.bytes-allocated").toLong()
                        frames(4096)
                        (Debug.getRuntimeStat("art.gc.bytes-allocated").toLong() - before) / 4096
                    }
                    samples.sort()
                    Log.i("WheelAllocation", "overflow=${clip.overflow} features=$features bytes/frame=${samples.contentToString()}")
                    // Average the middle samples so one noisy allocation block doesn't fail a roll.
                    val bytes = (samples[1] + samples[2] + samples[3]) / 3
                    val limit = if (clip == MorphClip.Default) 80 + 4 else 256
                    assertTrue("allocated $bytes bytes per wheel frame", bytes <= limit)
                }
            }
        }
    }
}
