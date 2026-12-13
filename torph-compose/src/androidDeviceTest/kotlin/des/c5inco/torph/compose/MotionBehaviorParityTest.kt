package des.c5inco.torph.compose

import des.c5inco.torph.plugins.classic
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import des.c5inco.torph.core.SegmentKind
import des.c5inco.torph.core.Segmentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

/**
 * Engine-level parity tests using only API present at 7d89b9f so the exact same file can run
 * against both 7d89b9f and the refactored motion pipeline.
 */
@RunWith(AndroidJUnit4::class)
class MotionBehaviorParityTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun turningOffNumbersWhileChangingTextScalesExitingRolledDigit() {
        var text by mutableStateOf("1")
        var numbers by mutableStateOf(true)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                plugins = listOf(classic()),
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                numbers = numbers,
                scale = true,
                ease = MorphEase.Curve(MorphEasings.Linear),
                duration = 400.milliseconds,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        // Roll 1 -> 4 so segment "4" carries roll = +1.
        text = "4"
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        rule.runOnIdle {
            val digit = state.segments.single { it.text == "4" }
            assertEquals(SegmentKind.DIGIT, digit.kind)
            assertEquals(1, digit.roll)
        }

        // Turn numbers off in the same update as changing text to "X".
        numbers = false
        text = "X"
        repeat(6) { rule.mainClock.advanceTimeByFrame() }

        rule.runOnIdle {
            val exitingDigit = state.live.single { it.exiting && it.segment.text == "4" }
            assertTrue("exiting digit must fade: alpha=${exitingDigit.alpha.value}", exitingDigit.alpha.value < 1f)
            assertTrue("exiting digit must scale when numbers=false: scale=${exitingDigit.scale.value}", exitingDigit.scale.value < 1f)
            assertEquals(0.5f, exitingDigit.scale.target)
        }
    }

    @Test
    fun newlineOnlyAddAndRemoveKeepLegacyDurationLiveCountAndCallbacks() {
        var text by mutableStateOf("a\nb")
        lateinit var state: TextMorphState
        val events = ArrayList<String>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                plugins = listOf(classic()),
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                sizeMode = MorphSizeMode.Snap,
                ease = MorphEase.Curve(MorphEasings.Linear),
                duration = 400.milliseconds,
                respectReducedMotion = false,
                onAnimationStart = { events += "start" },
                onAnimationComplete = { events += "complete" },
                onAnimationCancel = { events += "cancel" },
            )
        }
        rule.mainClock.advanceTimeByFrame()

        // Adding a trailing newline with Snap sizeMode should animate for the full duration.
        text = "a\nb\n"
        repeat(5) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertTrue("newline-only add must still be animating mid-duration", state.isAnimating)
            assertEquals(listOf("start"), events)
        }

        // Interrupting midway by removing the newline must fire cancel (not complete) and keep the
        // exiting newline in liveCount until settled.
        text = "a\nb"
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertTrue("newline-only remove must still be animating", state.isAnimating)
            assertTrue("exiting newline must remain in liveCount while animating", state.liveCount > state.segments.size)
            assertTrue(state.live.any { it.exiting && it.segment.kind == SegmentKind.NEWLINE })
            assertEquals(listOf("start", "cancel", "start"), events)
        }

        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        rule.runOnIdle {
            assertFalse(state.isAnimating)
            assertEquals(state.segments.size, state.liveCount)
            assertEquals(listOf("start", "cancel", "start", "complete"), events)
        }
    }

    @Test
    fun zeroDurationHandledExitRemainsUntilNextTick() {
        var text by mutableStateOf("Hello")
        lateinit var state: TextMorphState
        val fixedMaxWidthPx = 500
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val density = LocalDensity.current
            state = rememberTextMorphState()
            TextMorph(
                plugins = listOf(classic()),
                text = text,
                state = state,
                modifier = Modifier.widthIn(max = with(density) { fixedMaxWidthPx.toDp() }),
                style = TextStyle(fontSize = 24.sp),
                segmentation = Segmentation.WORD,
                duration = 0.milliseconds,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()

        // Drive measure directly with the exact same maxWidth constraint before the next frame tick
        // so the subsequent frame does not re-apply or snapToLayout; only tick() can remove the exit.
        var layoutBeforeTick: androidx.compose.ui.text.TextLayoutResult? = null
        rule.runOnIdle {
            text = "World"
            state.text = "World"
            state.measure(Constraints(maxWidth = fixedMaxWidthPx), LayoutDirection.Ltr)
            layoutBeforeTick = state.layoutResult
            assertTrue("handled exit should remain in live until tick", state.live.any { it.exiting && it.segment.text == "Hello" })
            assertTrue("liveCount should include exiting segment before tick", state.liveCount > state.segments.size)
        }

        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.waitForIdle()
        rule.runOnIdle {
            assertSame("layout must not have been re-applied or snapped", layoutBeforeTick, state.layoutResult)
            assertFalse("exiting segment should be removed on tick", state.live.any { it.exiting })
            assertEquals(state.segments.size, state.liveCount)
        }
    }

    @Test
    fun midRollRetargetPreservesFirstGlyphFractionPositionAndVelocity() {
        var text by mutableStateOf("1")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                plugins = listOf(classic()),
                text = text,
                state = state,
                style = TextStyle(fontSize = 32.sp),
                // A spring, because a tween ignores the velocity it starts with.
                ease = MorphEase.Spring(stiffness = 220f, damping = 22f),
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        // Start a forward roll 1 -> 8 (7 steps) and shift x with a prefix.
        text = "a 8"
        repeat(6) { rule.mainClock.advanceTimeByFrame() } // mid-roll

        var expectedGlyph = ""
        var expectedFraction = 0f
        var expectedX = 0f
        var expectedY = 0f
        rule.runOnIdle {
            val now = rule.mainClock.currentTime * 1_000_000L // the last frame's time
            val rolling = state.live.single { it.strip != null }
            val expectedVelocity = rolling.stripProgress.velocityAt(now)
            assertTrue("strip must be moving: $expectedVelocity", expectedVelocity > 1f)
            val strip = rolling.strip!!
            val p = rolling.stripProgress.value.coerceIn(0f, (strip.size - 1).toFloat())
            val k = p.toInt()
            assertTrue("should be mid-roll: p=$p", p > 0.2f && p < strip.lastIndex - 0.2f)
            expectedGlyph = strip[k].layoutInput.text.text
            expectedFraction = p - k
            // Snap to a fractional origin far from the wide target so `target + (prev - target)` loses precision.
            rolling.x.snapTo(0.1f)
            expectedX = rolling.x.value
            expectedY = rolling.y.value

            // Retarget in the same upward direction with a wide prefix so target.x >> previous.x
            // (a large move where `target + (previous - target)` can lose float precision).
            val nextText = "WWWWWWWWWWWWWWWWWWWWWWWWWWWWWW 19"
            text = nextText
            state.text = nextText
            state.measure(Constraints(maxWidth = 4000), LayoutDirection.Ltr)

            val retargeted = state.live.single { it.segment.text == "9" && it.strip != null }
            val nextStrip = retargeted.strip!!
            assertEquals(expectedGlyph, nextStrip.first().layoutInput.text.text)
            assertEquals("9", nextStrip.last().layoutInput.text.text)
            assertEquals(expectedFraction, retargeted.stripProgress.value, 0.0001f)
            assertEquals(
                "the new strip must start with the old strip's velocity",
                expectedVelocity, retargeted.stripProgress.velocityAt(now), expectedVelocity * 0.01f,
            )
            assertEquals(expectedX, retargeted.x.value, 0f)
            assertEquals(expectedY, retargeted.y.value, 0f)
            assertTrue("x should animate to the new wider target", retargeted.x.active)
        }
    }

    @Test
    fun midRollSpringRetargetCarriesVelocity() {
        val spring = MorphEase.Spring(stiffness = 220f, damping = 22f)
        var text by mutableStateOf("1")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                plugins = listOf(classic()),
                text = text,
                state = state,
                style = TextStyle(fontSize = 32.sp),
                ease = spring,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        text = "8"
        repeat(6) { rule.mainClock.advanceTimeByFrame() }

        var startFraction = 0f
        var nextLastIndex = 0
        rule.runOnIdle {
            val rolling = state.live.single { it.strip != null }
            assertTrue("rolling strip must be active", rolling.stripProgress.active)
        }
        text = "19"
        // Let the new target apply on the next frame, then inspect its starting strip and advance one more frame.
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val retargeted = state.live.single { it.segment.text == "9" && it.strip != null }
            startFraction = retargeted.stripProgress.value
            nextLastIndex = retargeted.strip!!.lastIndex
        }

        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val retargeted = state.live.single { it.segment.text == "9" && it.strip != null }
            val spec = spring.toFloatSpec(400.milliseconds, 0.001f)
            val fromRest = Channel(startFraction)
            fromRest.animateTo(nextLastIndex.toFloat(), spec, now = 0L)
            fromRest.tick(16_000_000L)
            assertTrue(
                "carried velocity should advance further than starting from rest: ${retargeted.stripProgress.value} vs ${fromRest.value}",
                retargeted.stripProgress.value > fromRest.value,
            )
        }
    }

    @Test
    fun springDigitRollSettlesFullyAndCarriesVelocityOnRetarget() {
        var text by mutableStateOf("1")
        lateinit var state: TextMorphState
        val events = ArrayList<String>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                plugins = listOf(classic()),
                text = text,
                state = state,
                style = TextStyle(fontSize = 32.sp),
                ease = MorphEase.Spring(stiffness = 220f, damping = 22f),
                respectReducedMotion = false,
                onAnimationStart = { events += "start" },
                onAnimationComplete = { events += "complete" },
                onAnimationCancel = { events += "cancel" },
            )
        }
        rule.mainClock.advanceTimeByFrame()

        text = "8"
        repeat(6) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle { assertTrue("must retarget mid-roll", state.live.single { it.strip != null }.stripProgress.active) }
        text = "19"
        var lastStripProgress = 0f
        var lastStripMax = 0f
        // Step frame-by-frame until the strip settles to verify it reaches the target (threshold 0.001, not 0.5).
        repeat(180) {
            rule.mainClock.advanceTimeByFrame()
            val rolling = state.live.firstOrNull { it.strip != null }
            if (rolling != null) {
                lastStripProgress = rolling.stripProgress.value
                lastStripMax = rolling.strip!!.lastIndex.toFloat()
            }
        }
        rule.waitForIdle()
        rule.runOnIdle {
            assertTrue("strip must have animated", lastStripMax > 0f)
            assertTrue(
                "spring strip must settle close to target (threshold 0.001), got $lastStripProgress / $lastStripMax",
                abs(lastStripMax - lastStripProgress) < 0.05f,
            )
            assertFalse(state.isAnimating)
            assertNull(state.live.firstOrNull { it.strip != null })
            assertEquals("19", state.live.joinToString("") { it.segment.text })
            assertEquals(listOf("start", "cancel", "start", "complete"), events)
        }
    }

    @Test
    fun leavingDigitKeepsRunningHorizontalSlide() {
        var text by mutableStateOf("15")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                plugins = listOf(classic()),
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                ease = MorphEase.Curve(MorphEasings.Linear),
                duration = 400.milliseconds,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        // Start sliding "15" to the right.
        text = "prefix 15"
        repeat(6) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val tens = state.live.single { it.segment.text == "1" }
            assertTrue("tens digit should be sliding horizontally", tens.x.active)
        }

        // Now drop the tens digit ("prefix 15" -> "prefix 5"): leaving "1" rolls vertically AND keeps its x slide.
        text = "prefix 5"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val exitingTens = state.live.single { it.exiting && it.segment.text == "1" }
            assertTrue("leaving digit must keep its running x slide", exitingTens.x.active)
            assertTrue("leaving digit must also roll on y", exitingTens.y.active)
            assertNotNull("leaving rolling digit must be clipped", exitingTens.clip)
        }
    }

    @Test
    fun callbackOrderForNormalInterruptedAndDisabledMorphs() {
        var text by mutableStateOf("alpha")
        var disabled by mutableStateOf(false)
        val events = ArrayList<String>()
        rule.mainClock.autoAdvance = false
        rule.setContent {
            TextMorph(
                plugins = listOf(classic()),
                text = text,
                style = TextStyle(fontSize = 24.sp),
                duration = 400.milliseconds,
                disabled = disabled,
                respectReducedMotion = false,
                onAnimationStart = { events += "start" },
                onAnimationComplete = { events += "complete" },
                onAnimationCancel = { events += "cancel" },
            )
        }
        rule.mainClock.advanceTimeByFrame()

        text = "beta"
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        assertEquals(listOf("start", "complete"), events)

        text = "gamma"
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        text = "delta"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        assertEquals(listOf("start", "complete", "start", "cancel", "start", "complete"), events)

        disabled = true
        text = "epsilon"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.waitForIdle()
        assertEquals(
            listOf("start", "complete", "start", "cancel", "start", "complete", "start", "complete"),
            events,
        )
    }

    @Test
    fun numbersOnScaleOffFadesTextWithoutScaleAndRollsDigits() {
        var text by mutableStateOf("old 1")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                plugins = listOf(classic()),
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                segmentation = Segmentation.WORD,
                duration = 400.milliseconds,
                scale = false,
                numbers = true,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        text = "new 4"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val entering = state.live.single { !it.exiting && it.segment.text == "new" }
            assertTrue("text fades in", entering.alpha.active && entering.alpha.value < 1f)
            assertEquals(1f, entering.scale.value)
            assertFalse(entering.scale.active)
            val leaving = state.live.single { it.exiting && it.segment.text == "old" }
            assertEquals(0f, leaving.alpha.target)
            assertEquals(1f, leaving.scale.value)
            assertFalse(leaving.scale.active)
            val digit = state.live.single { !it.exiting && it.segment.text == "4" }
            assertNotNull("digits still roll", digit.strip)
            assertEquals(1f, digit.alpha.value)
            assertEquals(1f, digit.scale.value)
            assertFalse("the claimed digit leaves at once", state.live.any { it.exiting && it.segment.text == "1" })
        }
    }

    @Test
    fun numbersOffScaleOffFadesTextAndDigitsWithoutScaleOrRoll() {
        var text by mutableStateOf("old 1")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                plugins = listOf(classic()),
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                segmentation = Segmentation.WORD,
                duration = 400.milliseconds,
                scale = false,
                numbers = false,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        text = "new 4"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            for (word in listOf("new", "4")) {
                val entering = state.live.single { !it.exiting && it.segment.text == word }
                assertTrue("$word fades in", entering.alpha.active && entering.alpha.value < 1f)
                assertEquals(1f, entering.scale.value)
                assertFalse(entering.scale.active)
                assertNull(entering.strip)
                assertNull(entering.clip)
                assertFalse(entering.y.active)
            }
            for (word in listOf("old", "1")) {
                val leaving = state.live.single { it.exiting && it.segment.text == word }
                assertEquals(0f, leaving.alpha.target)
                assertEquals(1f, leaving.scale.value)
                assertFalse(leaving.scale.active)
                assertFalse(leaving.y.active)
            }
        }
    }

    @Test
    fun interruptedSameDestinationSlideRestartsWithoutFragments() {
        var text by mutableStateOf("keep\nA")
        var duration by mutableStateOf(400.milliseconds)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                plugins = listOf(classic()),
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                segmentation = Segmentation.WORD,
                ease = MorphEase.Curve(MorphEasings.Linear),
                duration = duration,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        // Multi-line text takes the non-fragment path.
        text = "prefix keep\nA"
        repeat(10) { rule.mainClock.advanceTimeByFrame() } // ~160 ms into the 400 ms slide
        rule.runOnIdle {
            assertFalse("multi-line must take non-fragment path", state.useParagraphFragments)
            val keep = state.live.single { !it.exiting && it.segment.text == "keep" }
            assertTrue("keep must be mid-slide", keep.x.active)
        }

        // Interrupt with an unchanged destination for "keep": its 400 ms slide must restart.
        text = "prefix keep\nB"
        // Advance 280 ms (past the original 400 ms end, still inside the restarted 400 ms slide).
        rule.mainClock.advanceTimeBy(280)
        rule.runOnIdle {
            val keep = state.live.single { !it.exiting && it.segment.text == "keep" }
            assertTrue("restarted slide must still be active past original duration", keep.x.active)
        }

        // Now interrupt with duration = 0 ms and the same destination: "keep" must snap immediately.
        duration = 0.milliseconds
        text = "prefix keep\nC"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val keep = state.live.single { !it.exiting && it.segment.text == "keep" }
            assertFalse("zero-duration retarget must snap same-destination slide", keep.x.active)
            assertEquals(keep.x.target, keep.x.value, 0.001f)
        }
    }

    @Test
    fun interruptedSameDestinationSlideRestartsWithParagraphFragments() {
        var text by mutableStateOf("keep A")
        var duration by mutableStateOf(400.milliseconds)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                plugins = listOf(classic()),
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                segmentation = Segmentation.WORD,
                ease = MorphEase.Curve(MorphEasings.Linear),
                duration = duration,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        // Short single-line text takes the paragraph-fragment path.
        text = "prefix keep A"
        repeat(10) { rule.mainClock.advanceTimeByFrame() } // ~160 ms into the 400 ms slide
        rule.runOnIdle {
            assertTrue("short single-line must use paragraph fragments", state.useParagraphFragments)
            val keep = state.live.single { !it.exiting && it.segment.text == "keep" }
            assertTrue("keep must be mid-slide", keep.x.active)
        }

        // Interrupt with an unchanged destination for "keep": its 400 ms slide must restart.
        text = "prefix keep B"
        rule.mainClock.advanceTimeBy(280)
        rule.runOnIdle {
            val keep = state.live.single { !it.exiting && it.segment.text == "keep" }
            assertTrue("restarted fragment slide must still be active past original duration", keep.x.active)
        }

        // Interrupt with duration = 0 ms and the same destination: "keep" must snap immediately.
        duration = 0.milliseconds
        text = "prefix keep C"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val keep = state.live.single { !it.exiting && it.segment.text == "keep" }
            assertFalse("zero-duration retarget must snap same-destination fragment slide", keep.x.active)
            assertEquals(keep.x.target, keep.x.value, 0.001f)
        }
    }

    @Test
    fun enteringPaintOrderKeepsDigitsBeforePlainText() {
        var text by mutableStateOf("1")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                plugins = listOf(classic()),
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                ease = MorphEase.Curve(MorphEasings.Linear),
                duration = 600.milliseconds,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        text = "8"
        repeat(8) { rule.mainClock.advanceTimeByFrame() }

        // Mid-roll interruption adding a plain-text prefix ahead of the number:
        // diff.enter appends digits before plain text so the prefix paints over the sliding strip.
        text = "wide prefix 19"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val stripIdx = state.live.indexOfFirst { it.strip != null && it.segment.text == "9" }
            val wideIdx = state.live.indexOfFirst { !it.exiting && it.segment.text == "wide" }
            val prefixIdx = state.live.indexOfFirst { !it.exiting && it.segment.text == "prefix" }
            assertTrue("strip must be present: $stripIdx", stripIdx >= 0)
            assertTrue("wide must be present: $wideIdx", wideIdx >= 0)
            assertTrue("prefix must be present: $prefixIdx", prefixIdx >= 0)
            assertTrue("digit strip must be appended before plain text (strip=$stripIdx, wide=$wideIdx)", stripIdx < wideIdx)
            assertTrue("digit strip must be appended before plain text (strip=$stripIdx, prefix=$prefixIdx)", stripIdx < prefixIdx)
        }
    }
}
