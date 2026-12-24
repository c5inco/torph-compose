package des.c5inco.torph.compose

import androidx.compose.animation.core.FloatTweenSpec
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.filters.SdkSuppress
import des.c5inco.torph.plugins.odometer
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

@SdkSuppress(minSdkVersion = 31)
class BlurInkTest {
    @get:Rule val rule = createComposeRule()

    @Before fun prepare() = prepareTypographyDevice(rule)

    @Test fun painted() = checkInk(false)
    @Test fun wheel() = checkInk(true)

    private fun checkInk(wheel: Boolean) {
        lateinit var state: TextMorphState
        val radius = mutableFloatStateOf(0f)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            Canvas(Modifier.size(140.dp).background(Color.White).testTag("ink")) {
                val r = radius.floatValue
                if (state.layoutResult != null) {
                    state.ensurePreparedLive().single().motion!!.blur.snapTo(r)
                    translate(80f, 80f) { state.drawLiveSegments(this) }
                }
            }
        }
        rule.runOnIdle {
            val plugin = morphPlugin("blur ink", extends = odometer()) {
                decorate { persist { from { blur = 12f } } }
                text { enter { from { effect = 1f; blur = 12f }; draw { it.content(Color.Red) } } }
            }
            state.options = MorphOptions(plugins = listOf(plugin))
            state.style = TextStyle(fontSize = 30.sp, color = Color.Black)
            for (s in if (wheel) listOf("1", "5") else listOf("", "M")) {
                state.text = s
                state.measure(Constraints(), LayoutDirection.Ltr)
            }
            val ls = state.ensurePreparedLive().single()
            if (wheel) {
                assertNotNull(ls.strip)
                ls.stripProgress.snapTo(1.4f)
                ls.stripProgress.animateTo(4f, FloatTweenSpec(10_000), Channel.UNSET)
            } else assertNotNull(ls.motion!!.painted)
            assertNotNull(ls.motion!!.blurred)
            fun software(r: Float): IntArray {
                ls.motion!!.blur.snapTo(r)
                val image = ImageBitmap(320, 320)
                CanvasDrawScope().draw(state.layoutResult!!.layoutInput.density, LayoutDirection.Ltr, Canvas(image), Size(320f, 320f)) {
                    translate(80f, 80f) { state.drawLiveSegments(this) }
                }
                return IntArray(320 * 320).also { image.readPixels(it) }
            }
            val sharp = software(0f)
            assertTrue(sharp.any { it != 0 })
            assertArrayEquals(sharp, software(12f))
        }
        fun contrast(r: Float): Int {
            radius.floatValue = r
            rule.mainClock.advanceTimeByFrame()
            val image = rule.onNodeWithTag("ink").captureToImage()
            if (wheel) rule.runOnIdle {
                val ls = state.ensurePreparedLive().single()
                assertTrue(ls.strip is WheelStrip && ls.stripProgress.active)
                assertTrue(ls.stripProgress.value in 1.4f..1.5f)
            }
            val pixels = IntArray(image.width * image.height)
            image.readPixels(pixels)
            return pixels.maxOf { 255 - (it and 255) }
        }
        val blurred = contrast(12f)
        val sharp = contrast(0f)
        assertTrue("blurred=$blurred sharp=$sharp", blurred in 1 until sharp - 30)
    }
}
