package des.c5inco.torph.compose

import des.c5inco.torph.plugins.odometer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import des.c5inco.torph.core.Segmentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.milliseconds

@RunWith(AndroidJUnit4::class)
class TextMorphTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun persistingSegmentsKeepIdsAndAnimateToNewPositions() {
        var text by mutableStateOf("Hello world")
        lateinit var state: TextMorphState
        val events = ArrayList<String>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                duration = 400.milliseconds,
                respectReducedMotion = false,
                onAnimationStart = { events += "start" },
                onAnimationComplete = { events += "complete" },
                onAnimationCancel = { events += "cancel" },
            )
        }
        rule.mainClock.advanceTimeByFrame()
        val before = state.segments
        assertEquals("Hello world", before.joinToString("") { it.text })
        // Text with a space morphs word by word, as in torph: "Hello" and the space persist.
        val idsHello = before.take(2).map { it.id }

        text = "Hello there"
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        val after = state.segments
        assertEquals(idsHello, after.take(2).map { it.id })
        assertTrue(state.liveCount > after.size) // exiting segments still drawn mid-animation
        assertEquals(listOf("start"), events)

        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        assertEquals(after.size, state.liveCount)
        assertEquals(listOf("start", "complete"), events)
    }

    @Test
    fun changingSegmentationWithoutTextChangeResegmentsInPlace() {
        var segmentation by mutableStateOf(Segmentation.GRAPHEME)
        var text by mutableStateOf("Hello world")
        lateinit var state: TextMorphState
        val events = ArrayList<String>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                segmentation = segmentation,
                duration = 400.milliseconds,
                respectReducedMotion = false,
                onAnimationStart = { events += "start" },
                onAnimationComplete = { events += "complete" },
                onAnimationCancel = { events += "cancel" },
            )
        }
        rule.mainClock.advanceTimeByFrame()
        assertEquals(11, state.segments.size)

        segmentation = Segmentation.WORD
        // Two frames: on some devices (a Pixel 10 Pro on Android 17) a write from the test thread
        // reaches layout one frame later than elsewhere.
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        assertEquals(listOf("Hello", " ", "world"), state.segments.map { it.text })
        assertEquals(3, state.liveCount) // snapped, nothing left over from the grapheme split
        assertEquals(emptyList<String>(), events) // not a text change, so no morph callbacks

        // The next text change morphs from word segments, so "Hello" persists as one segment.
        val helloId = state.segments.first().id
        text = "Hello there"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        assertEquals(helloId, state.segments.first().id)
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        assertEquals(listOf("start", "complete"), events)
    }

    @Test
    fun supersededMorphFiresCancelAndOnlyTheLatestCompletes() {
        var text by mutableStateOf("one")
        val events = ArrayList<String>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            TextMorph(
                text = text,
                duration = 400.milliseconds,
                respectReducedMotion = false,
                onAnimationStart = { events += "start" },
                onAnimationComplete = { events += "complete" },
                onAnimationCancel = { events += "cancel" },
            )
        }
        rule.mainClock.advanceTimeByFrame()
        text = "two"
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        text = "three" // lands mid-morph
        // Let it apply before jumping the clock (it can take two frames, as above), or the first
        // morph completes inside the jump on devices where it lands a frame late.
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        assertEquals(listOf("start", "cancel", "start", "complete"), events)
    }

    @Test
    fun digitRetargetedMidRollKeepsAVisibleDigitInItsStrip() {
        // A stopwatch ticking faster than the roll settles: every change lands mid-roll.
        var hundredths by mutableStateOf(0)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                plugins = listOf(odometer()),
                text = "00.%02d".format(hundredths % 100),
                state = state,
                style = TextStyle(fontSize = 24.sp),
                ease = MorphEase.Spring(stiffness = 220f, damping = 22f),
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()
        repeat(30) {
            hundredths += 8
            repeat(5) { // 80 ms at 16 ms frames
                rule.mainClock.advanceTimeByFrame()
                for (ls in state.live) {
                    val strip = ls.strip ?: continue
                    val p = ls.stripProgress.value
                    // The draw pass shows strip digits within one cell of the progress; outside
                    // [0, size - 1] by more than that, the digit renders blank.
                    assertTrue("progress $p outside strip of ${strip.size}", p > -1f && p < strip.size)
                }
            }
        }
    }

    @Test
    fun disabledSnapsAndStillFiresCallbacks() {
        var text by mutableStateOf("1")
        lateinit var state: TextMorphState
        val events = ArrayList<String>()
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                disabled = true,
                onAnimationStart = { events += "start" },
                onAnimationComplete = { events += "complete" },
            )
        }
        rule.waitForIdle()
        text = "2"
        rule.waitForIdle()
        assertEquals(1, state.liveCount)
        assertEquals(listOf("start", "complete"), events)
    }
}
