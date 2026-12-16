package des.c5inco.torph.compose

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.TweenFrame
import des.c5inco.torph.plugins.countup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class SequenceContractTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun countupKeepsItsClockAndGenerationAcrossResizes() {
        val events = mutableListOf<String>()
        var text by mutableStateOf("0")
        var width by mutableStateOf(200.dp)
        var color by mutableStateOf(Color.Red)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text, Modifier.width(width), style = TextStyle(color = color), state = state, plugins = listOf(countup()),
                respectReducedMotion = false,
                onAnimationStart = { events += "start" },
                onAnimationCancel = { events += "cancel" },
                onAnimationComplete = { events += "complete" },
            )
        }
        rule.mainClock.advanceTimeByFrame()
        text = "1000"
        rule.mainClock.advanceTimeBy(160)
        width = 180.dp
        rule.mainClock.advanceTimeBy(64)
        assertEquals(listOf("start"), events)
        color = Color.Blue
        rule.mainClock.advanceTimeByFrame()
        assertEquals(Color.Blue, state.layoutResult!!.layoutInput.style.color)
        assertEquals(listOf("start"), events)
        width = 10.dp
        rule.mainClock.advanceTimeBy(64)
        assertTrue(state.layoutResult!!.lineCount > 1)
        width = 180.dp
        rule.mainClock.advanceTimeBy(736)
        assertEquals("1000", state.layoutResult!!.layoutInput.text.text)
        assertEquals(1, state.layoutResult!!.lineCount)
        // The final value is in place, but its motion is still settling.
        assertTrue(state.isAnimating)
        width = 10.dp
        rule.mainClock.advanceTimeBy(2000)
        assertTrue(state.layoutResult!!.lineCount > 1)
        assertEquals(listOf("start", "complete"), events)

        events.clear()
        width = 180.dp
        text = "0"
        rule.mainClock.advanceTimeBy(160)
        width = 200.dp
        text = "42"
        rule.mainClock.advanceTimeBy(3000)
        assertEquals(listOf("start", "cancel", "start", "complete"), events)
        assertEquals("42", state.layoutResult!!.layoutInput.text.text)
    }

    @Test
    fun failedFrameNeverPublishesRawGoal() {
        val plugin = morphPlugin("redact") {
            whole { value, context ->
                if (value == "middle" || value == "broken") error("failed cut")
                listOf(MorphSegment(context.id(), if (value == "first") "A" else "B"))
            }
            tween { _, to, _ -> listOf(TweenFrame("middle", 0.milliseconds), TweenFrame(to, 500.milliseconds)) }
        }
        var text by mutableStateOf("first")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text, Modifier.testTag("label"), state = state, plugins = listOf(plugin), respectReducedMotion = false)
        }
        rule.mainClock.advanceTimeByFrame()
        for (target in listOf("private", "broken")) {
            text = target
            rule.mainClock.advanceTimeBy(800)
            rule.onNodeWithTag("label").assertContentDescriptionEquals("B")
            assertEquals("B", state.layoutResult!!.layoutInput.text.text)
            assertEquals(false, state.isAnimating)
        }
    }

    @Test
    fun semanticsReuseOnlyCommittedWholeResults() {
        val calls = mutableListOf<String>()
        val plugin = morphPlugin("redact") {
            whole { value, context ->
                calls += value
                listOf(MorphSegment(context.id(), "Masked ${calls.size}"))
            }
            tween { _, to, _ -> listOf(TweenFrame("middle", 0.milliseconds), TweenFrame(to, 500.milliseconds)) }
        }
        var text by mutableStateOf("secret")
        var width by mutableStateOf(200.dp)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text, Modifier.testTag("label").width(width), state = state,
                plugins = listOf(plugin), respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()
        val label = rule.onNodeWithTag("label")
        label.assertContentDescriptionEquals("Masked 1")
        text = "private"
        rule.mainClock.advanceTimeBy(160)
        width = 30.dp
        rule.mainClock.advanceTimeByFrame()
        assertTrue(state.layoutResult!!.lineCount > 1)
        assertEquals("Masked 2", state.layoutResult!!.layoutInput.text.text)
        label.assertContentDescriptionEquals("Masked 1")
        rule.mainClock.advanceTimeBy(500)
        label.assertContentDescriptionEquals("Masked 3")
        assertTrue(state.layoutResult!!.lineCount > 1)
        assertEquals("Masked 3", state.layoutResult!!.layoutInput.text.text)
        assertEquals(listOf("secret", "middle", "private"), calls)
    }
}
