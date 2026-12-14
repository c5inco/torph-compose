package des.c5inco.torph.compose

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import des.c5inco.torph.plugins.countup
import des.c5inco.torph.plugins.fade
import des.c5inco.torph.plugins.numbers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * An exit fade in numbers() and fade() composes over a still-running arrival fade, as upstream's
 * single-keyframe exit does in the browser: opacity = arrival(t) × exit(t). An exit from rest is a
 * plain linear fade.
 */
class ExitOverArrivalTest {
    @get:Rule val rule = createComposeRule()

    private var text by mutableStateOf("")
    private lateinit var state: TextMorphState

    private fun show(first: String, plugins: List<MorphPlugin>) {
        text = first
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text, style = TextStyle(fontSize = 22.sp), color = Color.White, state = state, plugins = plugins)
        }
        rule.mainClock.advanceTimeBy(1000)
    }

    private fun alphaOf(id: String): Float? = rule.runOnIdle { state.live.firstOrNull { it.morphSegment?.id == id }?.alpha?.value }

    /** Alpha of the segment [id] each frame from the frame it starts leaving, until it is gone. */
    private fun exitCurve(id: String, frames: Int): List<Float> {
        val out = ArrayList<Float>()
        repeat(frames) {
            rule.mainClock.advanceTimeByFrame()
            out += alphaOf(id) ?: return out
        }
        return out
    }

    @Test fun countupDigitLeavingMidArrivalBrightensBeforeFading() {
        show("\$12,950", listOf(countup()))
        rule.runOnIdle { text = "\$480" }
        // First step: the digits that arrive at it, still fading in, leave at the next step.
        var arrived = emptyList<String>()
        repeat(4) {
            if (arrived.isEmpty()) {
                rule.mainClock.advanceTimeByFrame()
                arrived = rule.runOnIdle { state.live.filter { it.entering }.map { it.morphSegment!!.id } }
            }
        }
        assertTrue("no digit arrived", arrived.isNotEmpty())
        val id = arrived.first()
        var leaving = false
        var atExit = 0f
        for (frame in 0 until 10) {
            rule.mainClock.advanceTimeByFrame()
            leaving = rule.runOnIdle { state.live.first { it.morphSegment?.id == id }.exiting }
            if (leaving) { atExit = alphaOf(id)!!; break }
        }
        assertTrue("digit never left", leaving)
        assertTrue("digit left at alpha $atExit, not mid-arrival", atExit in 0.1f..0.6f)
        val curve = exitCurve(id, 20)
        val peak = curve.max()
        // The site's digit goes 0.32 at the step, then up to 0.67 before falling.
        assertTrue("leaving digit peaked at $peak from $atExit: $curve", peak > 0.6f && peak < 0.75f)
        assertTrue("never falls: $curve", curve.last() < peak - 0.2f)
    }

    @Test fun fadeExitMidArrivalComposesOverArrival() {
        show("ab", listOf(fade()))
        rule.runOnIdle { text = "ab cd" }
        rule.mainClock.advanceTimeByFrame()
        val id = rule.runOnIdle { state.live.first { it.entering && it.segment.text == "cd" }.morphSegment!!.id }
        repeat(14) { rule.mainClock.advanceTimeByFrame() }
        val atExit = alphaOf(id)!!
        assertTrue("arrival at $atExit, not mid-way", atExit in 0.05f..0.8f)
        rule.runOnIdle { text = "ab" }
        val curve = exitCurve(id, 20)
        // The exit begins at curve[0], where the linear arrival has climbed one more step.
        val arrivalStep = curve[0] - atExit
        assertTrue("arrival step $arrivalStep", arrivalStep > 0.02f)
        for (k in 1..3) {
            val expected = (curve[0] + arrivalStep * k).coerceAtMost(1f) * (1f - 16f * k / 100f)
            assertEquals("frame $k of $curve", expected, curve[k], 0.01f)
        }
    }

    private fun assertLinearExitFromRest(plugins: List<MorphPlugin>, from: String, to: String, leaving: String, ms: Double) {
        show(from, plugins)
        val id = rule.runOnIdle { state.live.first { it.segment.text == leaving }.morphSegment!!.id }
        rule.runOnIdle { text = to }
        rule.mainClock.advanceTimeByFrame()
        val curve = exitCurve(id, 4)
        val step = curve[0] - curve[1]
        // A plain linear fade from 1 over the duration the hook declares, as before.
        assertEquals("step, curve $curve", 16 / ms, step.toDouble(), 0.01)
        assertEquals("second step, curve $curve", step, curve[1] - curve[2], 0.005f)
        assertTrue(rule.runOnIdle { !state.live.first { it.morphSegment?.id == id }.alpha.isKeyframed })
    }

    @Test fun fadeExitFromRestIsALinearFade() = assertLinearExitFromRest(listOf(fade()), "ab cd", "ab", "cd", 100.0)

    @Test fun digitExitFromRestIsALinearFade() = assertLinearExitFromRest(listOf(numbers()), "\$12", "\$1", "2", 180.0)
}
