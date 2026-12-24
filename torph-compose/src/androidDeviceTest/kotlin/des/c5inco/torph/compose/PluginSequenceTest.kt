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
import kotlin.time.Duration.Companion.milliseconds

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
            tween { _, to, _ -> listOf(TweenFrame("half", 0.milliseconds), TweenFrame(to, 800.milliseconds)) }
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

    @Test fun tweenInterruptedAtCurrentFrameKeepsMoving() {
        start(morphPlugin("steps", extends = fade()) {
            tween { _, to, _ -> listOf(TweenFrame("b", 0.milliseconds), TweenFrame(to, 800.milliseconds)) }
        })
        change("a"); change("c")
        rule.mainClock.advanceTimeBy(96)
        change("b")
        rule.runOnIdle { assertTrue(state.ensurePreparedLive().any { it.alpha.active }) }
        rule.mainClock.advanceTimeBy(1200)
        rule.runOnIdle {
            assertEquals("b", state.layoutResult!!.layoutInput.text.text)
            assertEquals(listOf("start", "cancel", "start", "complete"), events)
        }
    }

    @Test fun acceptingHeldTweenFrameStillClosesTheGap() {
        start(morphPlugin("held", extends = des.c5inco.torph.plugins.redline()) {
            tween { _, to, _ -> listOf(TweenFrame("B", 0.milliseconds), TweenFrame(to, 800.milliseconds)) }
        })
        change("WWWWWW"); change("C")
        rule.mainClock.advanceTimeBy(96)
        rule.runOnIdle { assertTrue(state.ensurePreparedLive().single { !it.exiting }.x.target > 0f) }
        change("B")
        rule.mainClock.advanceTimeBy(2000)
        rule.runOnIdle {
            assertEquals(0f, state.ensurePreparedLive().single().x.value, 0.1f)
            assertEquals(state.layoutResult!!.size.width, state.measure(Constraints(), LayoutDirection.Ltr).width)
            assertEquals(listOf("start", "cancel", "start", "complete"), events)
        }
    }

    @Test fun invalidScheduleFallsBackToMorph() {
        start(morphPlugin("invalid", extends = fade()) {
            tween { _, to, _ -> listOf(TweenFrame("later", 300.milliseconds), TweenFrame(to, 20.milliseconds)) }
        })
        change("a"); change("b")
        rule.runOnIdle { assertEquals("b", state.layoutResult!!.layoutInput.text.text) }
    }

    @Test fun failedScheduledCutSnapsOnce() = failedFrame(true)
    @Test fun failedScheduledMotionSnapsOnce() = failedFrame(false)

    private fun failedFrame(cutter: Boolean) {
        var calls = 0
        start(morphPlugin("broken", extends = fade()) {
            tween { _, to, _ -> if (to == "b") listOf(TweenFrame("x", 0.milliseconds), TweenFrame(to, 800.milliseconds)) else null }
            whole { value, ctx ->
                if (cutter && value == "x") { calls++; error("broken cut") }
                listOf(des.c5inco.torph.core.MorphSegment(ctx.id(), value))
            }
            text { enter { if (segment.text == "x") { calls++; error("broken motion") } } }
        })
        change("a"); change("b")
        rule.mainClock.advanceTimeBy(64)
        change("b")
        rule.runOnIdle {
            assertEquals(1, calls)
            assertEquals("b", state.layoutResult!!.layoutInput.text.text)
            assertEquals(false, state.isAnimating)
            assertEquals(listOf("start", "cancel"), events)
        }
        change("c")
        rule.mainClock.advanceTimeBy(1000)
        rule.runOnIdle { assertEquals("c", state.layoutResult!!.layoutInput.text.text) }
    }

    @Test fun ordinaryExitKeepsItsSpeed() = checkExit(0f, false)
    @Test fun closedHoldKeepsItsSpeed() = checkExit(0.1f, false)
    @Test fun interruptedHoldCapsRemainingTime() = checkExit(2f, true)

    private fun checkExit(hold: Float, capped: Boolean) {
        start(morphPlugin("long", extends = fade()) {
            lingerFraction = hold
            text { exit { to(alpha = 0f, duration = duration * 2, ease = MorphEase.Curve(MorphEasings.Linear)) } }
        })
        change("a"); change("b")
        rule.mainClock.advanceTimeBy(96)
        val old = rule.runOnIdle { state.ensurePreparedLive().single { it.exiting } }
        val alpha = old.alpha.value
        change("next")
        rule.mainClock.advanceTimeBy(64)
        rule.runOnIdle { assertEquals(if (capped) alpha * 56 / 120 else alpha - 0.08f, old.alpha.value, 0.01f) }
        rule.mainClock.advanceTimeBy(64)
        rule.runOnIdle { assertEquals(!capped, old in state.ensurePreparedLive()) }
    }

    @Test fun redlineBreaksBetweenReplacedWords() {
        start(des.c5inco.torph.plugins.redline())
        change("abc\ndef")
        rule.runOnIdle {
            val width = state.textMeasurer.measure("abcabd", state.style).size.width
            state.text = "abd\ndef"
            state.measure(Constraints(maxWidth = width), LayoutDirection.Ltr)
            val old = state.ensurePreparedLive().single { it.segment.text == "abc" }
            val new = state.ensurePreparedLive().single { it.segment.text == "abd" }
            val kept = state.ensurePreparedLive().single { it.segment.text == "def" }
            assertTrue(new.y.target > old.y.target)
            assertTrue(kept.y.target > new.y.target)
            assertEquals(0f, new.x.target, 1f)
        }
    }

    @Test fun holdMeasuresTheRemovedWordThenClosesItsGap() {
        start(morphPlugin("hold", extends = fade()) {
            lingerFraction = 2f
            text { exit { to(alpha = 0f, delay = duration * 2) } }
        })
        change("one two three"); change("one three")
        rule.mainClock.advanceTimeBy(600)
        val x = rule.runOnIdle { state.ensurePreparedLive().single { it.segment.text == "three" }.x.value }
        rule.mainClock.advanceTimeBy(800)
        rule.runOnIdle {
            assertTrue(state.ensurePreparedLive().single { it.segment.text == "three" }.x.value < x)
            assertEquals(listOf("start", "complete"), events)
        }
    }
}
