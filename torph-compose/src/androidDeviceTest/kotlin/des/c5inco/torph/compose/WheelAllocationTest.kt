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
    @Test fun wideWindow() = measure(null, true)

    // Compose 1.12 boxes a changed paint color (16 B) in addition to the 40 B
    // paragraph paint cost. Budget each pass, including restoring the base color.
    @Test fun neonInk() = painter(des.c5inco.torph.plugins.neon(), passes = 2)
    @Test fun glitchInk() = painter(des.c5inco.torph.plugins.glitch(), passes = 3, tinted = true)
    @Test fun shatterInk() = painter(des.c5inco.torph.plugins.shatter(), passes = 4)
    @Test fun trendInk() = painter(des.c5inco.torph.plugins.trend(), passes = 1, tinted = true, numeric = true)

    private fun painter(plugin: MorphPlugin, passes: Int, tinted: Boolean = false, numeric: Boolean = false) {
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            state.style = TextStyle(fontSize = 16.sp, color = Color.Black)
            state.options = MorphOptions(plugins = listOf(plugin))
            for (value in if (numeric) listOf("1", "2") else listOf("", "M")) {
                state.text = value
                state.measure(Constraints(), LayoutDirection.Ltr)
            }
            val ls = state.live.single { !it.exiting }
            val motion = ls.motion!!
            assertTrue(motion.painted != null)
            ls.alpha.snapTo(1f)
            state.live.filter { it.exiting }.forEach { it.alpha.snapTo(0f) }
            val canvas = Canvas(ImageBitmap(200, 240))
            CanvasDrawScope().draw(state.layoutResult!!.layoutInput.density, LayoutDirection.Ltr, canvas, Size(200f, 240f)) {
                fun frames(count: Int) {
                    repeat(count) {
                        motion.effect.snapTo((it % 64 + 1) / 64f)
                        state.drawLiveSegments(this)
                    }
                }
                frames(1024)
                Runtime.getRuntime().gc()
                val samples = LongArray(3) {
                    val before = Debug.getRuntimeStat("art.gc.bytes-allocated").toLong()
                    frames(4096)
                    (Debug.getRuntimeStat("art.gc.bytes-allocated").toLong() - before) / 4096
                }
                samples.sort()
                reportAllocation("$plugin ${samples.contentToString()}")
                // Two 16 KiB ART buffers over 4096 draws, less than one object per frame.
                val budget = passes * (if (tinted) 56 else 40) + 8
                assertTrue("$plugin allocated ${samples[1]} bytes/frame", samples[1] <= budget)
            }
        }
    }

    // Sample repeated draws on one canvas to isolate row painting from the frame scheduler.
    private fun measure(features: String?, wide: Boolean = false) {
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            state.style = TextStyle(fontSize = 16.sp, color = Color.Black, fontFeatureSettings = features)
            state.options = MorphOptions(plugins = listOf(odometer()), clip = if (wide) MorphClip(overflow = 0.8f) else MorphClip.Default)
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
                    for (step in if (wide) 0..0 else -32..288) {
                        rows.clear()
                        wheel.stripProgress.snapTo(step / 64f)
                        state.drawLiveSegments(this)
                        val digit = 1 + Math.floorDiv(step, 64)
                        assertEquals("step=$step", if (wide) listOf(digit) else listOf(digit, digit + 1), rows)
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
                        reportAllocation("$name wide=$wide features=$features ${samples.contentToString()}")
                        Log.i("WheelAllocation", "$name features=$features bytes/frame=${samples.contentToString()}")
                        if (wide) assertTrue("$name allocated ${samples[1]} bytes/frame", samples[1] <= 160)
                        else assertTrue("$name allocated ${samples[1]} bytes/frame", samples[1] <= 80)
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
