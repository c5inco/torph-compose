package des.c5inco.torph.compose

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import des.c5inco.torph.core.TweenFrame
import des.c5inco.torph.plugins.fade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PluginSequenceTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var state: TextMorphState
    private val events = mutableListOf<String>()

    private fun start(plugin: MorphPlugin) {
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            state.options = MorphOptions(plugins = listOf(plugin))
            state.onAnimationStart = { events.add("start") }
            state.onAnimationComplete = { events.add("complete") }
            state.onAnimationCancel = { events.add("cancel") }
        }
    }

    private fun change(value: String) = rule.runOnIdle {
        state.text = value
        state.measure(Constraints(), LayoutDirection.Ltr)
    }

    @Test fun tweenHasOneLifecycleEvenWhenInterrupted() {
        start(morphPlugin("steps", extends = fade()) {
            tween { _, to, _ -> listOf(TweenFrame("half", 0), TweenFrame(to, 800)) }
        })
        change("start"); change("first")
        rule.mainClock.advanceTimeBy(600)
        rule.runOnIdle {
            assertEquals("half", state.layoutResult!!.layoutInput.text.text)
            assertEquals("first", state.text)
            assertTrue(state.isAnimating)
        }
        change("next")
        rule.mainClock.advanceTimeBy(1600)
        rule.runOnIdle {
            assertEquals("next", state.layoutResult!!.layoutInput.text.text)
            assertEquals(listOf("start", "cancel", "start", "complete"), events)
        }
    }

    @Test fun holdMeasuresTheRemovedWordThenClosesItsGap() {
        start(morphPlugin("hold", extends = fade()) {
            linger = 2f
            text { exit { to(alpha = 0f, delay = duration * 2) } }
        })
        change("one two three"); change("one three")
        rule.mainClock.advanceTimeBy(600)
        val x = rule.runOnIdle { state.live.single { it.segment.text == "three" }.x.value }
        rule.mainClock.advanceTimeBy(800)
        rule.runOnIdle {
            assertTrue(state.live.single { it.segment.text == "three" }.x.value < x)
            assertEquals(listOf("start", "complete"), events)
        }
    }
}
