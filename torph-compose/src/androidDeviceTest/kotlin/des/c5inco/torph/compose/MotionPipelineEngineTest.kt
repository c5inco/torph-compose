package des.c5inco.torph.compose

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import des.c5inco.torph.core.Segmentation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
            assertFalse("exiting segments must disappear immediately", state.live.any { it.exiting })
            assertEquals(state.segments.size, state.live.size)

            val staying = state.live.single { it.segment.text == "two" }
            assertTrue("persisting segment must slide", staying.x.active)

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
        repeat(4) { rule.mainClock.advanceTimeByFrame() }

        rule.runOnIdle {
            val entering = state.live.single { it.segment.text == "there" }
            assertEquals("alpha stays at 0 during delay", 0f, entering.alpha.value)
            assertTrue("scale advances without delay", entering.scale.value > 0.5f && entering.scale.value < 1f)
        }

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

    @Test
    fun persistHookSkipsStationarySegmentsAndRetargetsActiveTracksWithoutSnapping() {
        val persistedTexts = ArrayList<String>()
        val plugin = morphPlugin("persist-tracker") {
            text {
                enter { from(alpha = 0f) }
                persist {
                    persistedTexts += segment.text
                    from(offsetX = 0f, alpha = 0.2f)
                }
                exit { to(alpha = 0f) }
            }
        }
        var text by mutableStateOf("Hello one")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            state.pluginsOverride = listOf(plugin)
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

        // "Hello" does not move or change text -> persist hook must NOT run for "Hello".
        text = "Hello two"
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertFalse("stationary segment must not trigger persist hook", "Hello" in persistedTexts)
        }

        // Now move "two" (which is still mid-fade!) to the right by inserting a prefix.
        var midFadeAlpha = 0f
        var midX = 0f
        rule.runOnIdle {
            val two = state.live.single { it.segment.text == "two" }
            assertTrue("two should still be mid-fade", two.alpha.active && two.alpha.value > 0f && two.alpha.value < 1f)
            midFadeAlpha = two.alpha.value
            midX = two.x.value
        }

        persistedTexts.clear()
        text = "wider prefix Hello two"
        rule.runOnIdle {
            state.text = "wider prefix Hello two"
            state.measure(Constraints(maxWidth = 1000), LayoutDirection.Ltr)
            assertTrue("moved segment must invoke persist hook", "two" in persistedTexts)
            val two = state.live.single { it.segment.text == "two" }
            assertEquals("active x must not teleport to target", midX, two.x.value, 0.01f)
            assertEquals("active alpha must not snap back to from(0.2f)", midFadeAlpha, two.alpha.value, 0.01f)
            assertTrue(two.x.active)
            assertTrue(two.alpha.active)
        }
    }

    @Test
    fun digitOverrideOnlyDiscardsExitWhenWinningEnterInstallsStrip() {
        // Case 1: Higher-priority plugin overrides digit.enter with fade (no strip) ahead of NumbersPlugin.
        // The exiting digit must NOT be discarded by NumbersPlugin.
        val overrideDigitEnter = morphPlugin("override-digit-enter") {
            animate(MorphKinds.DIGIT) {
                enter { from(alpha = 0f) }
            }
        }
        var text by mutableStateOf("1")
        var plugins by mutableStateOf<List<MorphPlugin>>(listOf(overrideDigitEnter, NumbersPlugin, FadePlugin))
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            state.pluginsOverride = plugins
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                ease = MorphEase.Curve(MorphEasings.Linear),
                duration = 400.milliseconds,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        text = "4"
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val entering = state.live.single { !it.exiting && it.segment.text == "4" }
            assertNull("overridden enter must not install a strip", entering.strip)
            assertTrue("exiting digit must remain because no strip claimed it", state.live.any { it.exiting && it.segment.text == "1" })
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()

        // Case 2: Higher-priority plugin overrides ONLY digit.exit while NumbersPlugin still wins digit.enter
        // with a strip. The exiting digit MUST be discarded so it is not drawn twice.
        val overrideDigitExit = morphPlugin("override-digit-exit") {
            animate(MorphKinds.DIGIT) {
                exit { to(alpha = 0f) }
            }
        }
        plugins = listOf(overrideDigitExit, NumbersPlugin, FadePlugin)
        text = "8"
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val entering = state.live.single { !it.exiting && it.segment.text == "8" }
            assertNotNull("NumbersPlugin still wins enter and installs strip", entering.strip)
            assertFalse("claimed exiting digit must be discarded despite exit override", state.live.any { it.exiting && it.segment.text == "4" })
        }
    }

    @Test
    fun snapshotReadsFrozenPreMorphStateAfterPersistMutations() {
        var helloId = -1L
        var observedSnapshotX = Float.NaN
        var observedSnapshotAlpha = Float.NaN
        val observer = morphPlugin("snapshot-observer") {
            text {
                persist {
                    // Mutate alpha away from 1f in persist to verify snapshot() still sees frozen pre-morph state.
                    from(offsetX = 50f, alpha = 0.25f)
                }
                enter {
                    val snap = snapshot(helloId)
                    if (snap != null) {
                        observedSnapshotX = snap.x
                        observedSnapshotAlpha = snap.alpha
                    }
                    from(alpha = 0f)
                }
            }
        }
        var text by mutableStateOf("Hello world")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            state.pluginsOverride = listOf(observer)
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

        var preMorphX = 0f
        rule.runOnIdle {
            val hello = state.live.single { it.segment.text == "Hello" }
            helloId = hello.id
            preMorphX = hello.x.value
        }

        // Prefix moves "Hello" (so persist mutates its x + alpha), while "earth" enters and reads snapshot(helloId).
        text = "prefix Hello earth"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertEquals("snapshot x must equal frozen pre-morph x", preMorphX, observedSnapshotX, 0f)
            assertEquals("snapshot alpha must equal frozen pre-morph alpha", 1f, observedSnapshotAlpha, 0f)
        }
    }

    @Test
    fun staggerIndicesFollowReadingOrderAndExcludePairedStripDigits() {
        data class Entry(val text: String, val index: Int, val arriving: Int, val leaving: Int)
        val entered = ArrayList<Entry>()
        val exited = ArrayList<Entry>()
        val recorder = morphPlugin("order-recorder") {
            text {
                enter {
                    entered += Entry(segment.text, index, arriving, leaving)
                    from(alpha = 0f)
                }
                exit {
                    exited += Entry(segment.text, index, arriving, leaving)
                    to(alpha = 0f)
                }
            }
        }
        var text by mutableStateOf("Hello 1 world")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            state.pluginsOverride = listOf(NumbersPlugin, recorder)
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

        text = "Goodbye 4 earth"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            // Diff puts paired digit "4"/"1" first; reading order must put Goodbye(0) before earth(1),
            // and exclude the paired strip digit from arriving/leaving counts (both = 2).
            assertEquals(
                listOf(Entry("Goodbye", 0, 2, 2), Entry("earth", 1, 2, 2)),
                entered,
            )
            assertEquals(
                listOf(Entry("Hello", 0, 2, 2), Entry("world", 1, 2, 2)),
                exited,
            )
        }
    }

    @Test
    fun prepareExceptionStillCleansUpPipelineState() {
        val throwingPlugin = morphPlugin("boom") {
            prepare { throw IllegalStateException("prepare failed") }
        }
        var text by mutableStateOf("one")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                duration = 400.milliseconds,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        rule.runOnIdle {
            state.pluginsOverride = listOf(throwingPlugin)
            var threw = false
            try {
                state.text = "two"
                state.measure(Constraints(maxWidth = 1000), LayoutDirection.Ltr)
            } catch (_: IllegalStateException) {
                threw = true
            }
            assertTrue("prepare exception should propagate", threw)
            assertFalse("snapshot lookup must be cleared even if prepare throws", state.hasActiveMotionSnapshot)

            // Switching back to normal plugins must work cleanly with no stale snapshot/state retained.
            state.pluginsOverride = null
            text = "three"
            state.text = "three"
            state.measure(Constraints(maxWidth = 1000), LayoutDirection.Ltr)
            assertTrue(state.isAnimating)
        }
    }
}
