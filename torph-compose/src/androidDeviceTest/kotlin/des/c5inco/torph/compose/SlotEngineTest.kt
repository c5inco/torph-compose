package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import des.c5inco.torph.plugins.classic
import des.c5inco.torph.plugins.mask
import des.c5inco.torph.plugins.numbers
import des.c5inco.torph.plugins.odometer
import des.c5inco.torph.plugins.slot
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class SlotEngineTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var state: TextMorphState

    private fun start(from: String, to: String, vararg plugins: MorphPlugin) {
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            state.style = TextStyle(fontSize = 32.sp)
            state.options = MorphOptions(plugins = plugins.toList(), duration = 640.milliseconds,
                ease = MorphEase.Curve(MorphEasings.Linear), clip = MorphClip.lineBox())
            change(from)
            change(to)
        }
        rule.mainClock.advanceTimeByFrame()
    }

    private fun change(value: String) {
        state.text = value
        state.measure(Constraints(), LayoutDirection.Ltr)
    }

    private fun digit(value: String) = state.live.single { it.segment.text == value }
    private fun movement(value: String): Float = digit(value).let { it.motion!!.moverY.value / it.cell.height }

    @Test fun numbersFadeOverAQuarterAndLeaveAfterFortyFivePercent() {
        start("1", "2%", numbers())
        rule.mainClock.advanceTimeBy(80)
        rule.runOnIdle {
            assertEquals(-0.875f, movement("2"), 0.001f)
            assertEquals(0.875f, movement("%"), 0.001f)
            assertEquals(0.5f, digit("2").alpha.value, 0.001f)
            assertEquals(1f - 80f / 288, digit("1").alpha.value, 0.001f)
            change("3%")
            assertEquals(-0.875f, movement("2"), 0.001f)
        }
        rule.mainClock.advanceTimeBy(80)
        rule.runOnIdle {
            assertEquals(-0.640625f, movement("2"), 0.001f)
            assertEquals(0.75f, movement("%"), 0.001f)
            assertEquals(1f, digit("%").alpha.value, 0.001f)
        }
        rule.mainClock.advanceTimeBy(208)
        rule.runOnIdle { assertFalse(state.live.any { it.exiting }) }
    }

    @Test fun maskHoldsForAQuarterThenReversesFromItsCurrentPosition() {
        start("a", "b", mask())
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle {
            assertEquals(0.75f, movement("b"), 0.001f)
            assertEquals(0f, digit("b").y.value, 0.001f)
            change("c")
            assertEquals(0.75f, movement("b"), 0.001f)
        }
        rule.mainClock.advanceTimeBy(128)
        // Half of 640 * .25 * 1.6, cubic-bezier(.4, 0, .7, .6).
        rule.runOnIdle {
            assertEquals(0.75f - 1.75f * 0.305046f, movement("b"), 0.005f)
            assertEquals(1f, movement("c"), 0.001f)
        }
    }

    @Test fun slotRollsThroughOneFixedWindowEvenWhenInterrupted() {
        start("a", "b", slot())
        // A crossfade of the previous paragraph would leave a stationary copy over the rolling word.
        rule.runOnIdle { assertNull(state.handoffSource) }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle {
            assertEquals(-0.25f, movement("a"), 0.001f)
            assertEquals(0.75f, movement("b"), 0.001f)
            change("c")
        }
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle {
            assertEquals(-0.125f, movement("b"), 0.001f)
            assertEquals(0.5f, movement("c"), 0.001f)
        }
    }

    @Test fun odometerContinuesTheVisibleFractionAndTurnsNewPlacesFromZero() {
        start("1", "35", odometer())
        rule.mainClock.advanceTimeBy(240)
        rule.runOnIdle {
            assertEquals(1.125f, digit("3").stripProgress.value, 0.001f)
            assertEquals(0.75f, digit("3").alpha.value, 0.001f)
            assertEquals(1.5f, digit("5").stripProgress.value, 0.001f)
            change("39")
            assertEquals("2", digit("9").strip!!.first().layoutInput.text.text)
            assertEquals(0.5f, digit("9").stripProgress.value, 0.001f)
        }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle { assertEquals(2.125f, digit("9").stripProgress.value, 0.001f) }
    }

    @Test fun winningStripClaimsItsOwnPairDespiteALaterAdvertisement() {
        val other = object : MorphPlugin {
            override val name = "other"
            override fun prepare(context: MorphPrepareContext) = context.diff.enter.first().id to context.diff.exit.last().id
            override fun pairedEntries(state: Any?): Map<Long, Long> {
                val pair = state as Pair<*, *>
                return mapOf(pair.first as Long to pair.second as Long)
            }
        }
        start("12", "34", odometer(), other)
        rule.runOnIdle { assertEquals(2, state.liveCount) }
    }

    @Test fun classicUsesTheSameSlotAsNumbers() {
        start("8", "1", classic())
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle { assertEquals(-0.75f, movement("1"), 0.001f) }
    }

    @Test fun replacingAWordDuringItsClearDelayNeverRevealsIt() {
        start("a", "b", mask())
        rule.mainClock.advanceTimeBy(80)
        rule.runOnIdle {
            assertTrue(digit("b").motion!!.moverY.isDelayed)
            change("c")
        }
        rule.mainClock.advanceTimeBy(128)
        rule.runOnIdle { assertFalse(state.live.any { it.segment.text == "b" }) }
    }

    @Test fun aFinishedWheelReleasesItsMaskOnTheLastFrame() {
        start("1", "5", odometer())
        rule.mainClock.advanceTimeBy(640)
        rule.runOnIdle {
            assertNull(digit("5").strip)
            assertNull(digit("5").motion?.slot)
        }
    }

    @Test fun aCustomKindClipsTheMoverAtTheMovingBoxEdge() {
        val badge = morphPlugin("badge") {
            classify { "badge" }
            kind("badge") {
                slot = true
                ink = ""
                enter { from(offsetY = cell.height / 2, moverY = cell.height) }
            }
        }
        start("a", "B", badge)
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle {
            val h = digit("B").cell.height.toInt()
            val bitmap = ImageBitmap(3 * h, 3 * h)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(3f * h, 3f * h)) {
                translate(h.toFloat(), h.toFloat()) { state.drawLiveSegments(this) }
            }
            val pixels = bitmap.toPixelMap()
            val last = (0 until pixels.height).last { y -> (0 until pixels.width).any { x -> pixels[x, y].alpha > 0.1f } }
            // Outer top = 1.25h, mover top = 1.75h. B extends beyond the fixed bottom at 2.25h.
            assertEquals(2.25f * h, last.toFloat(), 2f)
        }
    }
}
