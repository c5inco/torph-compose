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
                    from(offsetX = -40f, alpha = 0.2f)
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

        // Move "two" once while its x is at rest: from(offsetX) applies, so x starts sliding.
        text = "a Hello two"
        repeat(3) { rule.mainClock.advanceTimeByFrame() }

        // Now move "two" again while its x slides and its alpha is still mid-fade.
        var midFadeAlpha = 0f
        var midX = 0f
        rule.runOnIdle {
            val two = state.live.single { it.segment.text == "two" }
            assertTrue("two should still be mid-fade", two.alpha.active && two.alpha.value > 0f && two.alpha.value < 1f)
            assertTrue("two's x should be sliding", two.x.active)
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
            val hooks: MotionHooksBuilder.() -> Unit = {
                enter {
                    entered += Entry(segment.text, index, arriving, leaving)
                    from(alpha = 0f)
                }
                exit {
                    exited += Entry(segment.text, index, arriving, leaving)
                    to(alpha = 0f)
                }
            }
            text(hooks)
            animate(MorphKinds.SYMBOL, hooks)
        }
        var text by mutableStateOf("Hello $1 world")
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

        text = "Goodbye €4 earth"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            // Diff emits the numeric group ("€", "4" / "$", "1") before text runs ("Goodbye"/"Hello",
            // "earth"/"world"). Reading order must place "€"/"$" at index 1 between the words,
            // while excluding paired strip digit "4"/"1" from arriving/leaving counts (both = 3).
            val enteredByIndex = entered.sortedBy { it.index }
            val exitedByIndex = exited.sortedBy { it.index }
            assertEquals(
                listOf(
                    Entry("Goodbye", 0, 3, 3),
                    Entry("€", 1, 3, 3),
                    Entry("earth", 2, 3, 3),
                ),
                enteredByIndex,
            )
            assertEquals(
                listOf(
                    Entry("Hello", 0, 3, 3),
                    Entry("$", 1, 3, 3),
                    Entry("world", 2, 3, 3),
                ),
                exitedByIndex,
            )
        }
    }

    @Test
    fun passingPluginAheadOfNumbersKeepsEnterAndExitCountsEqualAndClaimsExit() {
        data class Counts(val arriving: Int, val leaving: Int)
        val enterCounts = ArrayList<Counts>()
        val exitCounts = ArrayList<Counts>()
        val passingDigit = morphPlugin("passing-digit") {
            animate(MorphKinds.DIGIT) {
                enter { pass() }
            }
        }
        val recorder = morphPlugin("count-recorder") {
            text {
                enter {
                    enterCounts += Counts(arriving, leaving)
                    from(alpha = 0f)
                }
                exit {
                    exitCounts += Counts(arriving, leaving)
                    to(alpha = 0f)
                }
            }
        }
        var text by mutableStateOf("Hello 1 world")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            state.pluginsOverride = listOf(passingDigit, NumbersPlugin, recorder)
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
            assertTrue("NumbersPlugin must install strip after pass()", state.live.any { it.strip != null && it.segment.text == "4" })
            assertFalse("claimed exit must be discarded", state.live.any { it.exiting && it.segment.text == "1" })
            assertEquals(listOf(Counts(2, 2), Counts(2, 2)), enterCounts)
            assertEquals(listOf(Counts(2, 2), Counts(2, 2)), exitCounts)
        }
    }

    @Test
    fun emptyStripDoesNotClaimExit() {
        var exitIdToClaim = -1L
        val emptyStripper = morphPlugin("empty-stripper") {
            text {
                enter {
                    strip(emptyList(), direction = 1, claimedExitId = exitIdToClaim)
                    from(alpha = 0f)
                }
                exit { to(alpha = 0f) }
            }
        }
        var text by mutableStateOf("Hello")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            state.pluginsOverride = listOf(emptyStripper)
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
        rule.runOnIdle {
            exitIdToClaim = state.live.single { it.segment.text == "Hello" }.id
        }

        text = "World"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val entering = state.live.single { !it.exiting && it.segment.text == "World" }
            assertNull("empty strip must not be installed", entering.strip)
            assertTrue("exiting segment must not be claimed by an empty strip", state.live.any { it.exiting && it.segment.text == "Hello" })
        }
    }

    @Test
    fun unadvertisedStripAnimatesWithoutClaimingExit() {
        var helloId = -1L
        val leavingSeen = ArrayList<Int>()
        val stripper = morphPlugin("unadvertised-strip") {
            text {
                enter {
                    strip(listOf("x", "y"), direction = 1, claimedExitId = helloId)
                    from(alpha = 0f)
                }
                exit {
                    leavingSeen += leaving
                    to(alpha = 0f)
                }
            }
        }
        var text by mutableStateOf("Hello")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            state.pluginsOverride = listOf(stripper)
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
        rule.runOnIdle { helloId = state.live.single { it.segment.text == "Hello" }.id }

        text = "World"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertNotNull("an unadvertised strip still animates", state.live.single { it.segment.text == "World" }.strip)
            assertTrue("an unadvertised strip must not claim the exit", state.live.any { it.exiting && it.segment.text == "Hello" })
            assertEquals(listOf(1), leavingSeen)
        }
    }

    @Test
    fun advertisedClaimOfNonLiveExitDoesNotExcludeEntrant() {
        val bogusExitId = 999_999L
        data class Seen(val index: Int, val arriving: Int)
        val seen = ArrayList<Seen>()
        val pairsWithNothing = object : MorphPlugin {
            override val name: String = "pairs-with-nothing"
            override fun prepare(context: MorphPrepareContext): Any = context.diff.enter.associate { it.id to bogusExitId }
            @Suppress("UNCHECKED_CAST")
            override fun pairedEntries(state: Any?): Map<Long, Long> = state as Map<Long, Long>
            override val animate: Map<String, MotionHooks> = mapOf(
                MorphKinds.TEXT to MotionHooks(
                    enter = {
                        strip(listOf("x", "y"), direction = 1, claimedExitId = bogusExitId)
                        from(alpha = 0f)
                    },
                    exit = { to(alpha = 0f) },
                ),
            )
        }
        val recorder = morphPlugin("index-recorder") {
            decorate(MorphKinds.TEXT) { enter { seen += Seen(index, arriving) } }
        }
        var text by mutableStateOf("Hello")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            state.pluginsOverride = listOf(pairsWithNothing, recorder)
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

        text = "World"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertEquals("a claim with no live exit leaves the entrant counted", listOf(Seen(0, 1)), seen)
            assertTrue(state.live.any { it.exiting && it.segment.text == "Hello" })
        }
    }

    @Test
    fun unrelatedMorphKeepsStayingSegmentsDelayedPositionTrack() {
        val riser = morphPlugin("delayed-rise") {
            text {
                enter {
                    from(offsetY = 20f, alpha = 0f)
                    delay = 200.milliseconds
                }
                exit { to(alpha = 0f) }
            }
        }
        var text by mutableStateOf("Hello")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            state.pluginsOverride = listOf(riser)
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

        text = "Hello world"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        // "world" is still waiting out its delay when an unrelated word arrives after it.
        text = "Hello world again"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val world = state.live.single { !it.exiting && it.segment.text == "world" }
            assertTrue("alpha keeps its pending delay", world.alpha.isDelayed)
            assertTrue("y keeps its pending delay like alpha", world.y.isDelayed)
            assertEquals("y still holds its 20 px start offset", 20f, world.y.value - world.y.target, 0.5f)
        }
    }

    @Test
    fun unhandledExitWithDecorationIsRemovedImmediately() {
        var text by mutableStateOf("Hello world")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            state.pluginsOverride = listOf(ScalePlugin(from = 0.5f))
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

        text = "Hello there"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertFalse("unhandled exit must be removed immediately even when decorated", state.live.any { it.exiting })
            assertEquals(state.segments.size, state.live.size)
        }
    }

    @Test
    fun persistHookSkippedForSameDestinationFragmentSlideAndActiveAxisKeepsVelocity() {
        val persistedTexts = ArrayList<String>()
        val plugin = morphPlugin("persist-offset") {
            text {
                enter { from(alpha = 0f) }
                persist {
                    persistedTexts += segment.text
                    from(offsetX = -50f)
                }
                exit { to(alpha = 0f) }
            }
        }
        var text by mutableStateOf("keep A")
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
                ease = MorphEase.Spring(stiffness = 200f, damping = 20f),
                duration = 400.milliseconds,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        // First move: "keep" was idle -> persist applies from(offsetX = -50f) and starts spring right.
        var initialKeepX = 0f
        rule.runOnIdle {
            initialKeepX = state.live.single { it.segment.text == "keep" }.x.value
        }
        text = "prefix keep A"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertTrue("short single-line must use paragraph fragments", state.useParagraphFragments)
            assertTrue("idle moved segment must invoke persist", "keep" in persistedTexts)
            val keep = state.live.single { !it.exiting && it.segment.text == "keep" }
            assertTrue("idle axis from(offsetX = -50f) must start left of initialX", keep.x.value < initialKeepX)
            assertTrue("keep must be actively sliding", keep.x.active)
        }

        // Advance a few frames so "keep" is mid-slide with positive velocity, then interrupt WITHOUT moving "keep".
        repeat(4) { rule.mainClock.advanceTimeByFrame() }
        persistedTexts.clear()
        text = "prefix keep B"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertFalse(
                "persist hook must be skipped in fragment mode when resting target did not move",
                "keep" in persistedTexts,
            )
        }

        // Now move "keep" further right while it is STILL actively sliding right, retargeting
        // synchronously: the active axis must not snap by -50f and must start with its velocity.
        rule.runOnIdle {
            val now = rule.mainClock.currentTime * 1_000_000L // the last frame's time
            val keep = state.live.single { !it.exiting && it.segment.text == "keep" }
            assertTrue("keep must still be active before second move", keep.x.active)
            val xBefore = keep.x.value
            val velocityBefore = keep.x.velocityAt(now)
            assertTrue("keep must be moving right: $velocityBefore", velocityBefore > 50f)

            persistedTexts.clear()
            text = "much wider prefix keep B"
            state.text = "much wider prefix keep B"
            state.measure(Constraints(maxWidth = 1000), LayoutDirection.Ltr)
            assertTrue("moved segment must invoke persist", "keep" in persistedTexts)
            assertEquals("active axis must not snap by -50f", xBefore, keep.x.value, 1f)
            assertTrue(keep.x.active)
            assertEquals("retarget must start with the carried velocity", velocityBefore, keep.x.velocityAt(now), velocityBefore * 0.01f)
        }
    }

    @Test
    fun prepareExceptionStillCleansUpPipelineState() {
        val throwingPlugin = morphPlugin("boom") {
            prepare { throw IllegalStateException("prepare failed") }
        }
        val events = ArrayList<String>()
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
                onAnimationStart = { events += "start" },
                onAnimationComplete = { events += "complete" },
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
            assertEquals(
                "live texts must match committed segments after prepare exception",
                state.segments.map { it.text },
                state.live.map { it.segment.text },
            )
            assertTrue("no start/complete callbacks should fire on failed morph", events.isEmpty())

            // Switching back to normal plugins must work cleanly with no stale snapshot/state retained.
            state.pluginsOverride = null
            text = "three"
            state.text = "three"
            state.measure(Constraints(maxWidth = 1000), LayoutDirection.Ltr)
            assertTrue(state.isAnimating)
        }
    }

    @Test
    fun pluginThrowingWhileEarlierMorphRunsCancelsItOnceWithoutStartingTheFailedOne() {
        val throwing = morphPlugin("boom") { text { enter { throw IllegalStateException("enter failed") } } }
        val events = ArrayList<String>()
        var text by mutableStateOf("one")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                segmentation = Segmentation.WORD,
                duration = 400.milliseconds,
                respectReducedMotion = false,
                onAnimationStart = { events += "start" },
                onAnimationComplete = { events += "complete" },
                onAnimationCancel = { events += "cancel" },
            )
        }
        rule.mainClock.advanceTimeByFrame()

        text = "one two"
        repeat(3) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertTrue("the earlier morph must still be running", state.isAnimating)
            assertEquals(listOf("start"), events)
            state.pluginsOverride = listOf(throwing)
            var threw = false
            try {
                text = "one two three"
                state.text = "one two three"
                state.measure(Constraints(maxWidth = 1000), LayoutDirection.Ltr)
            } catch (_: IllegalStateException) {
                threw = true
            }
            assertTrue(threw)
            state.pluginsOverride = null
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals(listOf("start", "cancel"), events)
            assertEquals(state.segments.map { it.text }, state.live.map { it.segment.text })
        }
    }

    @Test
    fun hookExceptionAfterPersistMutationSnapsLiveToCommittedSegmentsWithoutCallbacks() {
        val throwingAfterPersist = morphPlugin("boom-enter") {
            text {
                persist { from(offsetX = 40f, alpha = 0.2f) }
                enter { throw IllegalStateException("enter failed") }
            }
        }
        val events = ArrayList<String>()
        var text by mutableStateOf("keep old")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                segmentation = Segmentation.WORD,
                duration = 400.milliseconds,
                respectReducedMotion = false,
                onAnimationStart = { events += "start" },
                onAnimationComplete = { events += "complete" },
            )
        }
        rule.mainClock.advanceTimeByFrame()

        rule.runOnIdle {
            state.pluginsOverride = listOf(throwingAfterPersist)
            var threw = false
            try {
                // "keep" persists and moves (mutated in persist), then "fresh" enters and throws.
                state.text = "prefix keep fresh"
                state.measure(Constraints(maxWidth = 1000), LayoutDirection.Ltr)
            } catch (_: IllegalStateException) {
                threw = true
            }
            assertTrue("enter hook exception should propagate", threw)
            assertFalse("snapshot lookup must be cleared", state.hasActiveMotionSnapshot)
            assertEquals(
                "live texts must equal committed segments after hook exception",
                state.segments.map { it.text },
                state.live.map { it.segment.text },
            )
            assertFalse("no exiting segments may remain after snap recovery", state.live.any { it.exiting })
            assertTrue("failed morph must not fire start/complete callbacks", events.isEmpty())

            // Subsequent normal morph recovers cleanly.
            state.pluginsOverride = null
            text = "done"
            state.text = "done"
            state.measure(Constraints(maxWidth = 1000), LayoutDirection.Ltr)
            assertTrue(state.isAnimating)
        }
    }
}
