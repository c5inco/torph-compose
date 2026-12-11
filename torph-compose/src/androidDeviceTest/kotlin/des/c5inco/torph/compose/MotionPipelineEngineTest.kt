package des.c5inco.torph.compose

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import des.c5inco.torph.core.Segmentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.milliseconds

@RunWith(AndroidJUnit4::class)
class MotionPipelineEngineTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun bareEngineSlidesPersistingAppearsEnteringAndDropsExiting() {
        var text by mutableStateOf("one two")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            state.pluginsOverride = emptyList()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                segmentation = Segmentation.WORD,
                duration = 400.milliseconds,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        text = "longer two three"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }

        rule.runOnIdle {
            // Bare engine drops exiting segments immediately.
            assertFalse("exiting segments must disappear immediately", state.live.any { it.exiting })
            assertEquals(state.segments.size, state.live.size)

            // Staying text still slides horizontally to its new position.
            val staying = state.live.single { it.segment.text == "two" }
            assertTrue("persisting segment must slide", staying.x.active)

            // Arriving text appears immediately at rest without fade or scale.
            val arriving = state.live.single { it.segment.text == "three" }
            assertEquals(1f, arriving.alpha.value)
            assertEquals(1f, arriving.scale.value)
            assertFalse(arriving.alpha.active)
            assertFalse(arriving.scale.active)
        }

        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        assertFalse(state.isAnimating)
    }

    @Test
    fun customDelayedPluginAndDecorationDriveChannels() {
        val delayedFade = morphPlugin("delayed-fade") {
            text {
                enter {
                    from(alpha = 0f)
                    delay = 100.milliseconds
                }
                exit {
                    to(alpha = 0f)
                }
            }
        }
        var text by mutableStateOf("Hello world")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            state.pluginsOverride = listOf(delayedFade, ScalePlugin(from = 0.5f))
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                segmentation = Segmentation.WORD,
                ease = MorphEase.Curve(MorphEasings.Linear),
                duration = 400.milliseconds,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        text = "Hello there"
        // Let the morph start, then advance ~48 ms (inside alpha's 100 ms delay, while scale has no delay).
        repeat(4) { rule.mainClock.advanceTimeByFrame() }

        rule.runOnIdle {
            val entering = state.live.single { it.segment.text == "there" }
            assertEquals("alpha stays at 0 during delay", 0f, entering.alpha.value)
            assertTrue("scale advances without delay", entering.scale.value > 0.5f && entering.scale.value < 1f)
        }

        // Advance another 160 ms: past alpha's 100 ms delay, still mid-duration.
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle {
            val entering = state.live.single { it.segment.text == "there" }
            assertTrue("alpha rises after delay: ${entering.alpha.value}", entering.alpha.value > 0f && entering.alpha.value < 1f)
        }

        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        rule.runOnIdle {
            assertFalse(state.isAnimating)
            val entering = state.live.single { it.segment.text == "there" }
            assertEquals(1f, entering.alpha.value)
            assertEquals(1f, entering.scale.value)
        }
    }
}
