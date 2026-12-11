package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import des.c5inco.torph.core.DiffResult
import des.c5inco.torph.core.Segment
import des.c5inco.torph.core.SegmentKind
import des.c5inco.torph.plugins.classic
import des.c5inco.torph.plugins.odometer
import des.c5inco.torph.plugins.fade
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class MotionPipelineTest {
    private val defaultDuration = 400.milliseconds
    private val linearEase = MorphEase.Curve(MorphEasings.Linear)
    private val sampleCell = Rect(10f, 20f, 30f, 60f) // height = 40f

    // region Channel delay

    @Test
    fun channelDelayHoldsValueThenAnimatesCurve() {
        val ch = Channel(0f)
        val spec = linearEase.toFloatSpec(200.milliseconds, 0.001f)
        ch.animateTo(1f, spec, now = 0L, delayNanos = 100.milliseconds.inWholeNanoseconds)

        assertTrue(ch.active)
        assertTrue(ch.isDelayed)
        assertTrue(ch.tick(0L))
        assertEquals(0f, ch.value)
        assertEquals(0f, ch.velocityAt(50.milliseconds.inWholeNanoseconds))

        assertTrue(ch.tick(99.milliseconds.inWholeNanoseconds))
        assertEquals(0f, ch.value)

        // Halfway through the 200 ms curve (at 100 + 100 = 200 ms); the delay has elapsed.
        assertTrue(ch.tick(200.milliseconds.inWholeNanoseconds))
        assertEquals(0.5f, ch.value, 0.01f)
        assertFalse(ch.isDelayed)

        assertFalse(ch.tick(300.milliseconds.inWholeNanoseconds))
        assertEquals(1f, ch.value)
    }

    @Test
    fun channelDelayWorksWithSpringsAndZeroDurationSnap() {
        val springCh = Channel(0f)
        val springSpec = MorphEase.Spring(stiffness = 200f, damping = 28f).toFloatSpec(defaultDuration, 0.001f)
        springCh.animateTo(1f, springSpec, now = 0L, delayNanos = 50.milliseconds.inWholeNanoseconds)

        assertTrue(springCh.tick(49.milliseconds.inWholeNanoseconds))
        assertEquals(0f, springCh.value)
        assertTrue(springCh.tick(100.milliseconds.inWholeNanoseconds))
        assertTrue(springCh.value > 0f)

        val snapCh = Channel(0f)
        val zeroSpec = linearEase.toFloatSpec(Duration.ZERO, 0.001f)
        snapCh.animateTo(1f, zeroSpec, now = 0L, delayNanos = 80.milliseconds.inWholeNanoseconds)
        assertTrue(snapCh.tick(50.milliseconds.inWholeNanoseconds))
        assertEquals(0f, snapCh.value)
        assertFalse(snapCh.tick(80.milliseconds.inWholeNanoseconds))
        assertEquals(1f, snapCh.value)
    }

    @Test
    fun channelDelayedRetargetDropsOldVelocityAndClampsAbsurdDelays() {
        val springSpec = MorphEase.Spring(stiffness = 200f, damping = 20f).toFloatSpec(defaultDuration, 0.001f)
        val ch = Channel(0f)
        ch.animateTo(100f, springSpec, now = 0L)
        ch.tick(50.milliseconds.inWholeNanoseconds)
        assertTrue(ch.velocityAt(50.milliseconds.inWholeNanoseconds) > 100f)

        // Retargeting a moving channel with a delay holds its value and starts from rest (v0 = 0),
        // matching an identical spring started from rest at the held value.
        val held = ch.value
        val retargetAt = 50.milliseconds.inWholeNanoseconds
        val delayNs = 100.milliseconds.inWholeNanoseconds
        ch.animateTo(200f, springSpec, now = retargetAt, delayNanos = delayNs)
        assertTrue(ch.tick(retargetAt + 80.milliseconds.inWholeNanoseconds))
        assertEquals(held, ch.value)
        assertEquals(0f, ch.velocityAt(retargetAt + 80.milliseconds.inWholeNanoseconds))

        // 30 ms after the delay ends: must match starting from rest (no lurch from old velocity).
        val afterDelay = retargetAt + delayNs + 30.milliseconds.inWholeNanoseconds
        ch.tick(afterDelay)
        val fromRest = Channel(held)
        fromRest.animateTo(200f, springSpec, now = 0L)
        fromRest.tick(30.milliseconds.inWholeNanoseconds)
        assertEquals(fromRest.value, ch.value, 0.001f)

        // Retargeting mid-delay also starts cleanly from rest.
        val midDelay = Channel(0f)
        midDelay.animateTo(100f, springSpec, now = 0L, delayNanos = 200.milliseconds.inWholeNanoseconds)
        midDelay.tick(50.milliseconds.inWholeNanoseconds)
        midDelay.animateTo(50f, springSpec, now = 50.milliseconds.inWholeNanoseconds)
        assertEquals(0f, midDelay.velocityAt(50.milliseconds.inWholeNanoseconds), 0.0001f)

        // Absurd / infinite delays are clamped so the frame loop always ends.
        val clamped = Channel(0f)
        val curveSpec = linearEase.toFloatSpec(200.milliseconds, 0.001f)
        clamped.animateTo(1f, curveSpec, now = 0L, delayNanos = Duration.INFINITE.inWholeNanoseconds)
        assertTrue(clamped.tick(Channel.MAX_DELAY_NANOS - 1_000_000L))
        assertEquals(0f, clamped.value)
        assertFalse(clamped.tick(Channel.MAX_DELAY_NANOS + 1.seconds.inWholeNanoseconds))
        assertEquals(1f, clamped.value)
    }

    // endregion

    // region Hook lookup, pass(), clip-only handling, and decorations

    @Test
    fun emptyHookHandlesSegmentWhilePassDefersAndClipOnlyHandles() {
        val emptyHandler = morphPlugin("empty-handler") {
            text { enter { /* handled, no extra motion */ } }
        }
        val passer = morphPlugin("passer") {
            text { enter { pass() } }
        }
        val clipOnly = morphPlugin("clip-only") {
            text { enter { clip = true } }
        }
        val fallback = morphPlugin("fallback") {
            text { enter { from(alpha = 0.25f) } }
        }
        val pipeline = MotionPipeline()
        val seg = Segment(1L, "hi", 0, SegmentKind.TEXT)

        // Empty hook without pass() wins and blocks fallback.
        val emptyPlan = resolveSingle(pipeline, listOf(emptyHandler, fallback), MorphPhase.ENTER, seg)
        assertTrue(emptyPlan.handled)
        assertFalse(emptyPlan.hasAlpha)

        // Explicit pass() defers to the next plugin.
        val passedPlan = resolveSingle(pipeline, listOf(passer, fallback), MorphPhase.ENTER, seg)
        assertTrue(passedPlan.handled)
        assertTrue(passedPlan.hasAlpha)
        assertEquals(0.25f, passedPlan.alpha)

        // Setting only clip counts as handling and blocks fallback.
        val clipPlan = resolveSingle(pipeline, listOf(clipOnly, fallback), MorphPhase.ENTER, seg)
        assertTrue(clipPlan.handled)
        assertTrue(clipPlan.clip)
        assertFalse(clipPlan.hasAlpha)
    }

    @Test
    fun animateOverridesKindsOnSamePluginHookByHook() {
        val plugin = morphPlugin("dual") {
            kind(MorphKinds.DIGIT) {
                enter { from(offsetY = 40f) }
                exit { to(offsetY = -40f) }
            }
            animate(MorphKinds.DIGIT) {
                enter { from(alpha = 0f) }
            }
        }
        val pipeline = MotionPipeline()
        val digit = Segment(1L, "5", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 1)

        val enterPlan = resolveSingle(pipeline, listOf(plugin), MorphPhase.ENTER, digit)
        assertTrue(enterPlan.hasAlpha)
        assertFalse(enterPlan.hasOffsetY)

        // Exit was not overridden in animate, so kinds["digit"].exit still runs.
        val exitPlan = resolveSingle(pipeline, listOf(plugin), MorphPhase.EXIT, digit)
        assertTrue(exitPlan.hasOffsetY)
        assertEquals(-40f, exitPlan.offsetY)
    }

    @Test
    fun bareEngineReceivesUnhandledPlanWhenNoPluginMatches() {
        val pipeline = MotionPipeline()
        val seg = Segment(1L, "a", 0, SegmentKind.TEXT)
        for (phase in MorphPhase.entries) {
            val plan = resolveSingle(pipeline, emptyList(), phase, seg)
            assertFalse(plan.handled)
            assertFalse(plan.decorated)
            assertFalse(plan.discarded)
        }
    }

    @Test
    fun decorationsComposeMultiplyAlphaScaleAndAddOffsetsAndRunBothKindAndWildcard() {
        val base = morphPlugin("base") {
            text { enter { from(alpha = 0.5f, offsetY = 10f) } }
        }
        val dec = morphPlugin("dec") {
            decorate(MorphKinds.TEXT) {
                enter { from(scale = 0.5f, offsetY = 5f) }
            }
            decorate(MorphKinds.ANY) {
                enter { from(alpha = 0.5f, scale = 0.8f, offsetY = 3f) }
            }
        }
        val pipeline = MotionPipeline()
        val seg = Segment(1L, "word", 0, SegmentKind.TEXT)
        val plan = resolveSingle(pipeline, listOf(base, dec), MorphPhase.ENTER, seg)

        assertTrue(plan.handled)
        assertTrue(plan.decorated)
        assertEquals(0.25f, plan.alpha, 0.0001f)
        assertEquals(0.4f, plan.scale, 0.0001f)
        assertEquals(18f, plan.offsetY, 0.0001f)
    }

    @Test
    fun decorationInheritsWinningHookTimingOnSamePropertyAndIgnoresDiscard() {
        val baseEase = MorphEase.Curve(MorphEasings.EaseOutQuint)
        val decEase = MorphEase.Curve(MorphEasings.EaseOutBack)
        val base = morphPlugin("base") {
            text {
                enter {
                    from(offsetY = 20f)
                    delay = Duration.ZERO
                    trackEase = baseEase
                    trackDuration = 200.milliseconds
                }
                exit {
                    to(alpha = 0f)
                }
            }
        }
        val dec = morphPlugin("dec") {
            decorate(MorphKinds.TEXT) {
                enter {
                    from(offsetY = 10f, scale = 0.5f)
                    delay = 120.milliseconds
                    trackEase = decEase
                    trackDuration = 500.milliseconds
                }
                exit {
                    discard()
                    to(scale = 0.5f)
                }
            }
        }
        val pipeline = MotionPipeline()
        val seg = Segment(1L, "word", 0, SegmentKind.TEXT)

        val enterPlan = resolveSingle(pipeline, listOf(base, dec), MorphPhase.ENTER, seg)
        // offsetY was animated by both: values add (30f), winning hook's timing survives.
        assertEquals(30f, enterPlan.offsetY)
        assertEquals(Duration.ZERO, enterPlan.offsetYDelay)
        assertEquals(baseEase, enterPlan.offsetYEase)
        assertEquals(200.milliseconds, enterPlan.offsetYDuration)
        // scale was only animated by the decoration: decoration's timing applies.
        assertEquals(0.5f, enterPlan.scale)
        assertEquals(120.milliseconds, enterPlan.scaleDelay)
        assertEquals(decEase, enterPlan.scaleEase)
        assertEquals(500.milliseconds, enterPlan.scaleDuration)

        // discard() in a decoration is ignored; exit still runs both fade and scale.
        val exitPlan = resolveSingle(pipeline, listOf(base, dec), MorphPhase.EXIT, seg)
        assertFalse(exitPlan.discarded)
        assertTrue(exitPlan.hasAlpha)
        assertTrue(exitPlan.hasScale)
    }

    @Test
    fun discardSkipsDecorationsAndBlocksLowerPriorityPlugins() {
        val discarder = morphPlugin("discarder") {
            text { exit { discard() } }
        }
        val decorator = morphPlugin("decorator") {
            decorate(MorphKinds.ANY) { exit { to(scale = 0.5f) } }
        }
        val pipeline = MotionPipeline()
        val seg = Segment(1L, "bye", 0, SegmentKind.TEXT)
        val plan = resolveSingle(pipeline, listOf(discarder, FadePlugin, decorator), MorphPhase.EXIT, seg)

        assertTrue(plan.handled)
        assertTrue(plan.discarded)
        assertFalse(plan.decorated)
        assertFalse(plan.hasAlpha)
        assertFalse(plan.hasScale)
    }

    @Test
    fun hookLevelTimingDoesNotShadowMorphDurationAndEaseAndIgnoresWrongPhaseCalls() {
        val dropEase = MorphEase.Curve(MorphEasings.EaseOutBack)
        val fadeEase = MorphEase.Curve(MorphEasings.EaseOutQuint)
        var observedMorphDuration = Duration.ZERO
        var observedMorphEase: MorphEase? = null
        val plugin = morphPlugin("timed") {
            text {
                enter {
                    // Wrong-phase calls are ignored on enter.
                    to(alpha = 0f)
                    slide(delay = 50.milliseconds)
                    discard()
                    from(alpha = 0.2f)
                }
                exit {
                    observedMorphDuration = duration
                    observedMorphEase = ease
                    // Wrong-phase calls are ignored on exit.
                    from(offsetX = 99f)
                    strip(listOf("a", "b"), direction = 1)
                    slide(delay = 50.milliseconds)

                    to(offsetY = 20f, duration = duration * 0.4, ease = dropEase)
                    to(alpha = 0f)
                    delay = stagger(0.1f, cap = 0.3f)
                    trackEase = fadeEase
                    trackDuration = duration * 0.25
                }
            }
        }
        val pipeline = MotionPipeline()
        val seg = Segment(1L, "x", 0, SegmentKind.TEXT)

        val enterPlan = resolveSingle(pipeline, listOf(plugin), MorphPhase.ENTER, seg)
        assertFalse(enterPlan.discarded)
        assertFalse(enterPlan.hasSlide)
        assertEquals(0.2f, enterPlan.alpha)

        val exitPlan = resolveSingle(pipeline, listOf(plugin), MorphPhase.EXIT, seg, index = 2, leaving = 4)
        assertEquals(defaultDuration, observedMorphDuration)
        assertEquals(linearEase, observedMorphEase)
        assertFalse(exitPlan.hasOffsetX)
        assertNull(exitPlan.strip)
        assertFalse(exitPlan.hasSlide)

        // index=2, leaving=4 -> min(0.1, 0.3/3) = 0.1 -> 2 * 0.1 * 400ms = 80ms
        assertEquals(80L, exitPlan.alphaDelay.inWholeMilliseconds)
        assertEquals(fadeEase, exitPlan.alphaEase)
        assertEquals(100.milliseconds, exitPlan.alphaDuration)

        // offsetY overrode ease & duration, and inherited hook-level delay.
        assertEquals(80L, exitPlan.offsetYDelay.inWholeMilliseconds)
        assertEquals(dropEase, exitPlan.offsetYEase)
        assertEquals(160.milliseconds, exitPlan.offsetYDuration)
    }

    @Test
    fun morphPluginExtendsMergesHooksHookByHook() {
        val extended = morphPlugin("fade-with-drop-exit", extends = FadePlugin) {
            text {
                exit { to(alpha = 0f, offsetY = 12f) }
            }
        }
        val pipeline = MotionPipeline()
        val seg = Segment(1L, "hi", 0, SegmentKind.TEXT)

        val enterPlan = resolveSingle(pipeline, listOf(extended), MorphPhase.ENTER, seg)
        assertTrue(enterPlan.hasAlpha)
        assertEquals(0f, enterPlan.alpha)
        assertFalse(enterPlan.hasOffsetY)

        val exitPlan = resolveSingle(pipeline, listOf(extended), MorphPhase.EXIT, seg)
        assertTrue(exitPlan.hasAlpha)
        assertEquals(0f, exitPlan.alpha)
        assertTrue(exitPlan.hasOffsetY)
        assertEquals(12f, exitPlan.offsetY)
    }

    // endregion

    // region Built-in plugins parity

    @Test
    fun builtInDefaultPluginsMatchLegacyBehaviorForTextSymbolsAndDigits() {
        val plugins = defaultPlugins(numbers = true, scale = true)
        val pipeline = MotionPipeline()

        // Plain text: fade + 0.5x scale.
        val textSeg = Segment(1L, "hello", 0, SegmentKind.TEXT)
        val textEnter = resolveSingle(pipeline, plugins, MorphPhase.ENTER, textSeg)
        assertEquals(0f, textEnter.alpha)
        assertEquals(0.5f, textEnter.scale)
        assertFalse(textEnter.clip)
        assertNull(textEnter.strip)

        // Number symbol: fade + 0.5x scale.
        val symSeg = Segment(2L, "$", 0, SegmentKind.NUMBER_SYMBOL, place = 0, group = 0)
        val symExit = resolveSingle(pipeline, plugins, MorphPhase.EXIT, symSeg)
        assertEquals(0f, symExit.alpha)
        assertEquals(0.5f, symExit.scale)
        assertFalse(symExit.clip)

        // Non-rolling digit (roll == 0, unpaired number): NumbersPlugin passes to Fade + Legacy Scale.
        val staticDigit = Segment(3L, "7", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 0)
        val staticEnter = resolveSingle(pipeline, plugins, MorphPhase.ENTER, staticDigit)
        assertTrue(staticEnter.hasAlpha)
        assertEquals(0f, staticEnter.alpha)
        assertTrue(staticEnter.hasScale)
        assertEquals(0.5f, staticEnter.scale)
        assertFalse(staticEnter.clip)
        assertNull(staticEnter.strip)

        // Turning numbers=false scales even a previously rolled digit (roll != 0) on exit.
        val noNumbersPlugins = defaultPlugins(numbers = false, scale = true)
        val rolledDigit = Segment(4L, "4", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 1)
        val rolledExit = resolveSingle(pipeline, noNumbersPlugins, MorphPhase.EXIT, rolledDigit)
        assertTrue(rolledExit.hasAlpha)
        assertEquals(0f, rolledExit.alpha)
        assertTrue(rolledExit.hasScale)
        assertEquals(0.5f, rolledExit.scale)
    }

    @Test
    fun numbersPluginPairsDigitsIntoOdometerStripAndRecordsClaimedExitId() {
        val oldDigit = Segment(10L, "1", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 1)
        val newDigit = Segment(11L, "4", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 1)
        val diff = DiffResult(
            persist = emptyList(),
            enter = listOf(newDigit),
            exit = listOf(oldDigit),
            segments = listOf(newDigit),
            nextId = 12L,
        )
        val pipeline = MotionPipeline()
        val plugins = defaultPlugins(numbers = true, scale = true)
        pipeline.beginMorph(
            plugins,
            MorphPrepareContext("1", "4", diff, defaultDuration, linearEase),
            snapshotLookup = { id ->
                if (id == oldDigit.id) SegmentSnapshot(oldDigit, 10f, 20f, 1f, 1f, null) else null
            },
        )

        val enterPlan = pipeline.resolve(MorphPhase.ENTER, newDigit, Offset(10f, 20f), sampleCell, Offset(10f, 20f), 0, 1, 1)
        assertTrue(enterPlan.handled)
        assertFalse(enterPlan.hasAlpha)
        assertFalse(enterPlan.hasScale)
        val strip = assertNotNull(enterPlan.strip)
        assertEquals(listOf("1", "2", "3", "4"), strip.glyphs)
        assertEquals(1, strip.direction)
        assertEquals(0f, strip.fromProgress)
        assertEquals(oldDigit.id, strip.claimedExitId)
        assertTrue(strip.fromX.isNaN())
        assertTrue(strip.fromY.isNaN())
        pipeline.endMorph()
    }

    @Test
    fun numbersPluginContinuesMidRollStripWithExactOriginAndResetsOnReversal() {
        val oldDigit = Segment(10L, "8", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 1)
        val newDigit = Segment(11L, "2", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 1)
        val diff = DiffResult(emptyList(), listOf(newDigit), listOf(oldDigit), listOf(newDigit), 12L)
        val pipeline = MotionPipeline()
        val plugins = defaultPlugins(numbers = true, scale = true)

        // Same-direction interruption while displaying between '9' and '0' at fractional origin 0.1f.
        pipeline.beginMorph(
            plugins,
            MorphPrepareContext("8", "2", diff, defaultDuration, linearEase),
            snapshotLookup = {
                SegmentSnapshot(
                    segment = oldDigit,
                    x = 0.1f,
                    y = 15.3f,
                    alpha = 1f,
                    scale = 1f,
                    activeStrip = StripSnapshot(currentGlyph = "9", fraction = 0.35f, velocity = 4.2f, direction = 1),
                )
            },
        )
        val sameDir = pipeline.resolve(MorphPhase.ENTER, newDigit, Offset(1000f, 20f), sampleCell, Offset(1000f, 20f), 0, 1, 1)
        val strip = assertNotNull(sameDir.strip)
        assertEquals(listOf("9", "0", "1", "2"), strip.glyphs)
        assertEquals(0.35f, strip.fromProgress)
        assertEquals(4.2f, strip.initialVelocity)
        assertEquals(0.1f, strip.fromX)
        assertEquals(15.3f, strip.fromY)
        assertEquals(oldDigit.id, strip.claimedExitId)
        pipeline.endMorph()

        // Opposite-direction interruption: starts fresh strip from oldDigit.text ("8") downward to "2".
        val downOld = oldDigit.copy(roll = -1)
        val downNew = newDigit.copy(roll = -1)
        val downDiff = DiffResult(emptyList(), listOf(downNew), listOf(downOld), listOf(downNew), 12L)
        pipeline.beginMorph(
            plugins,
            MorphPrepareContext("8", "2", downDiff, defaultDuration, linearEase),
            snapshotLookup = {
                SegmentSnapshot(
                    segment = downOld,
                    x = 0.1f,
                    y = 15.3f,
                    alpha = 1f,
                    scale = 1f,
                    activeStrip = StripSnapshot(currentGlyph = "9", fraction = 0.35f, velocity = 4.2f, direction = 1),
                )
            },
        )
        val reversed = pipeline.resolve(MorphPhase.ENTER, downNew, Offset(1000f, 20f), sampleCell, Offset(1000f, 20f), 0, 1, 1)
        val revStrip = assertNotNull(reversed.strip)
        assertEquals(listOf("8", "7", "6", "5", "4", "3", "2"), revStrip.glyphs)
        assertEquals(-1, revStrip.direction)
        assertEquals(0f, revStrip.fromProgress)
        assertTrue(revStrip.fromX.isNaN())
        pipeline.endMorph()
    }

    @Test
    fun numbersPluginSlidesAndClipsUnpairedRollingDigitsWithoutScale() {
        val enterTens = Segment(20L, "1", 0, SegmentKind.DIGIT, place = 1, group = 0, roll = 1)
        val exitTens = Segment(21L, "1", 0, SegmentKind.DIGIT, place = 1, group = 0, roll = -1)
        val pipeline = MotionPipeline()
        val plugins = defaultPlugins(numbers = true, scale = true)

        val enterPlan = resolveSingle(pipeline, plugins, MorphPhase.ENTER, enterTens)
        assertTrue(enterPlan.clip)
        assertTrue(enterPlan.hasOffsetY)
        assertEquals(sampleCell.height, enterPlan.offsetY)
        assertFalse(enterPlan.hasAlpha)
        assertFalse(enterPlan.hasScale)
        assertNull(enterPlan.strip)

        val exitPlan = resolveSingle(pipeline, plugins, MorphPhase.EXIT, exitTens)
        assertTrue(exitPlan.clip)
        assertTrue(exitPlan.hasOffsetY)
        assertEquals(sampleCell.height, exitPlan.offsetY) // -(-1) * height
        assertFalse(exitPlan.hasAlpha)
        assertFalse(exitPlan.hasScale)
    }

    @Test
    fun digitSequencePreservesScriptAcrossWrap() {
        assertEquals(listOf("٨", "٩", "٠", "١"), NumbersPlugin.digitSequence("٨", "١", roll = 1))
        assertEquals(listOf("1", "0", "9"), NumbersPlugin.digitSequence("1", "9", roll = -1))
    }

    @Test
    fun passInAnimateDefersToNextPluginNotKindsOnSamePlugin() {
        val samePluginFallback = morphPlugin("dual-pass") {
            kind(MorphKinds.DIGIT) {
                enter { from(offsetY = 99f) }
            }
            animate(MorphKinds.DIGIT) {
                enter { pass() }
            }
        }
        val nextPlugin = morphPlugin("next") {
            animate(MorphKinds.DIGIT) {
                enter { from(alpha = 0.3f) }
            }
        }
        val pipeline = MotionPipeline()
        val digit = Segment(1L, "5", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 1)

        val plan = resolveSingle(pipeline, listOf(samePluginFallback, nextPlugin), MorphPhase.ENTER, digit)
        assertTrue(plan.handled)
        assertFalse(plan.hasOffsetY, "pass() in animate must not fall back to kinds on same plugin")
        assertTrue(plan.hasAlpha, "pass() in animate must defer to the next plugin")
        assertEquals(0.3f, plan.alpha)
    }

    @Test
    fun decorationPositionalFromInheritsWinningSlideTiming() {
        val slideEase = MorphEase.Curve(MorphEasings.EaseOutQuint)
        val decEase = MorphEase.Curve(MorphEasings.EaseOutBack)
        val axisEase = MorphEase.Curve(MorphEasings.Linear)

        val primarySlideOnly = morphPlugin("primary-slide") {
            text {
                persist {
                    slide(delay = 100.milliseconds, ease = slideEase, duration = 200.milliseconds)
                }
            }
        }
        val primarySlideAndAxis = morphPlugin("primary-slide-and-axis") {
            text {
                persist {
                    slide(delay = 100.milliseconds, ease = slideEase, duration = 200.milliseconds)
                    from(offsetX = 4f, delay = 20.milliseconds, ease = axisEase, duration = 120.milliseconds)
                }
            }
        }
        val dec = morphPlugin("dec-offset") {
            decorate(MorphKinds.TEXT) {
                persist {
                    from(offsetX = 12f, offsetY = 8f)
                    delay = 50.milliseconds
                    trackEase = decEase
                    trackDuration = 500.milliseconds
                }
            }
        }
        val pipeline = MotionPipeline()
        val seg = Segment(1L, "word", 0, SegmentKind.TEXT)

        val planFromSlide = resolveSingle(pipeline, listOf(primarySlideOnly, dec), MorphPhase.PERSIST, seg)
        assertEquals(12f, planFromSlide.offsetX)
        assertEquals(100.milliseconds, planFromSlide.offsetXDelay)
        assertEquals(slideEase, planFromSlide.offsetXEase)
        assertEquals(200.milliseconds, planFromSlide.offsetXDuration)
        assertEquals(8f, planFromSlide.offsetY)
        assertEquals(100.milliseconds, planFromSlide.offsetYDelay)
        assertEquals(slideEase, planFromSlide.offsetYEase)
        assertEquals(200.milliseconds, planFromSlide.offsetYDuration)

        // Primary hook's own per-axis timing takes precedence over its slide timing.
        val planWithAxis = resolveSingle(pipeline, listOf(primarySlideAndAxis, dec), MorphPhase.PERSIST, seg)
        assertEquals(16f, planWithAxis.offsetX)
        assertEquals(20.milliseconds, planWithAxis.offsetXDelay)
        assertEquals(axisEase, planWithAxis.offsetXEase)
        assertEquals(120.milliseconds, planWithAxis.offsetXDuration)
        assertEquals(8f, planWithAxis.offsetY)
        assertEquals(100.milliseconds, planWithAxis.offsetYDelay)
        assertEquals(slideEase, planWithAxis.offsetYEase)
        assertEquals(200.milliseconds, planWithAxis.offsetYDuration)
    }

    @Test
    fun stripIsEnterOnlyIgnoresEmptyGlyphsAndIgnoresDecorations() {
        val persistStrip = morphPlugin("persist-strip") {
            text {
                persist {
                    strip(listOf("a", "b"), direction = 1)
                }
            }
        }
        val emptyStrip = morphPlugin("empty-strip") {
            text {
                enter {
                    strip(emptyList(), direction = 1, claimedExitId = 99L)
                }
            }
        }
        val decorationStrip = morphPlugin("dec-strip") {
            decorate(MorphKinds.TEXT) {
                enter {
                    strip(listOf("a", "b"), direction = 1, claimedExitId = 99L)
                }
            }
        }
        val pipeline = MotionPipeline()
        val seg = Segment(1L, "a", 0, SegmentKind.TEXT)

        val persistPlan = resolveSingle(pipeline, listOf(persistStrip), MorphPhase.PERSIST, seg)
        assertNull(persistPlan.strip, "strip() must be enter-only")

        val emptyPlan = resolveSingle(pipeline, listOf(emptyStrip), MorphPhase.ENTER, seg)
        assertNull(emptyPlan.strip, "empty strip glyphs must be ignored")

        val decPlan = resolveSingle(pipeline, listOf(FadePlugin, decorationStrip), MorphPhase.ENTER, seg)
        assertNull(decPlan.strip, "decoration strip() must be ignored")
        assertFalse(decPlan.decorated, "decoration with only strip() has no effect")
    }

    @Test
    fun equalPluginListWithFreshInstanceRunsPrepareAndDispatchOnSameInstanceAndCachesTables() {
        class CountingPlugin(val tag: String) : MorphPlugin {
            override val name: String = tag
            var prepareCalls = 0
            var enterCalls = 0
            var animateGetterCalls = 0
            var kindsGetterCalls = 0
            var decorateGetterCalls = 0

            override fun prepare(context: MorphPrepareContext): Any {
                prepareCalls++
                return this
            }

            override val kinds: Map<String, MotionHooks>
                get() {
                    kindsGetterCalls++
                    return emptyMap()
                }

            override val animate: Map<String, MotionHooks>
                get() {
                    animateGetterCalls++
                    return mapOf(
                        MorphKinds.TEXT to MotionHooks(
                            enter = {
                                enterCalls++
                                assertTrue(state === this@CountingPlugin, "prepare and enter must run on the same instance")
                                from(alpha = 0f)
                            },
                        ),
                    )
                }

            override val decorate: Map<String, MotionHooks>
                get() {
                    decorateGetterCalls++
                    return emptyMap()
                }

            override fun equals(other: Any?): Boolean = other is CountingPlugin && other.tag == tag
            override fun hashCode(): Int = tag.hashCode()
        }

        val pipeline = MotionPipeline()
        val seg = Segment(1L, "hi", 0, SegmentKind.TEXT)
        val diff = DiffResult(emptyList(), listOf(seg), emptyList(), listOf(seg), 2L)
        val prep = MorphPrepareContext("", "hi", diff, defaultDuration, linearEase)

        val first = CountingPlugin("same")
        pipeline.beginMorph(listOf(first), prep, snapshotLookup = { null })
        repeat(5) {
            pipeline.resolve(MorphPhase.ENTER, seg, sampleCell.topLeft, sampleCell, sampleCell.topLeft, it, 5, 0)
        }
        pipeline.endMorph()
        assertEquals(1, first.prepareCalls)
        assertEquals(5, first.enterCalls)
        assertEquals(1, first.animateGetterCalls, "hook tables must be resolved once per plugin list, not per segment")
        assertEquals(1, first.kindsGetterCalls)
        assertEquals(1, first.decorateGetterCalls)

        // New list with a fresh instance that is structurally equal to `first`:
        // prepare AND dispatch must both run on `second`.
        val second = CountingPlugin("same")
        pipeline.beginMorph(listOf(second), prep, snapshotLookup = { null })
        pipeline.resolve(MorphPhase.ENTER, seg, sampleCell.topLeft, sampleCell, sampleCell.topLeft, 0, 1, 0)
        pipeline.endMorph()
        assertEquals(1, second.prepareCalls)
        assertEquals(1, second.enterCalls)
        assertEquals(5, first.enterCalls, "stale equal plugin instance must not be dispatched")
    }

    @Test
    fun stripCopiesGlyphsSoAReusedScratchListCannotChangeIt() {
        val scratch = ArrayList<String>()
        val plugin = morphPlugin("scratch-strip") {
            text {
                enter {
                    scratch.clear()
                    scratch += listOf("a", "b")
                    strip(scratch, direction = 1)
                }
            }
        }
        val plan = resolveSingle(MotionPipeline(), listOf(plugin), MorphPhase.ENTER, Segment(1L, "b", 0, SegmentKind.TEXT))
        scratch.clear()
        assertEquals(listOf("a", "b"), assertNotNull(plan.strip).glyphs)
    }

    @Test
    fun throwingHookTableGetterIsRebuiltOnRetryWithTheSameList() {
        val old = morphPlugin("old") { text { enter { from(alpha = 0.1f) } } }
        var throwOnce = true
        val flaky = object : MorphPlugin {
            override val name: String = "flaky"
            override val animate: Map<String, MotionHooks>
                get() {
                    if (throwOnce) {
                        throwOnce = false
                        throw IllegalStateException("getter failed")
                    }
                    return mapOf(MorphKinds.TEXT to MotionHooks(enter = { from(alpha = 0.7f) }))
                }
        }
        val pipeline = MotionPipeline()
        val seg = Segment(1L, "hi", 0, SegmentKind.TEXT)
        assertEquals(0.1f, resolveSingle(pipeline, listOf(old), MorphPhase.ENTER, seg).alpha)

        val flakyList = listOf(flaky)
        assertFailsWith<IllegalStateException> { resolveSingle(pipeline, flakyList, MorphPhase.ENTER, seg) }
        pipeline.endMorph()
        // Same list again: its tables must be built now, not the previous list's reused.
        assertEquals(0.7f, resolveSingle(pipeline, flakyList, MorphPhase.ENTER, seg).alpha)
    }

    @Test
    fun builtPluginNeedsNoSnapshotsWhenItsBaseNeedsNone() {
        assertFalse(morphPlugin("plain-fade", extends = FadePlugin) {}.needsSnapshots(null))
        assertFalse(morphPlugin("custom-fade", extends = FadePlugin) { text { enter { from(alpha = 0f) } } }.needsSnapshots(null))
        assertFalse(morphPlugin("no-base") {}.needsSnapshots(null))
    }

    @Test
    fun builtPluginOnOdometerNeedsSnapshotsWhenDigitsPair() {
        val oldDigit = Segment(10L, "1", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 1)
        val newDigit = Segment(11L, "4", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 1)
        val diff = DiffResult(persist = emptyList(), enter = listOf(newDigit), exit = listOf(oldDigit), segments = listOf(newDigit), nextId = 12L)
        val context = MorphPrepareContext("1", "4", diff, defaultDuration, linearEase)
        val pop = morphPlugin("pop", extends = odometer()) { text { enter { from(scale = 0f) } } }
        assertTrue(pop.needsSnapshots(pop.prepare(context)))
        val counted = morphPlugin("counted", extends = odometer()) { prepare { it.diff.enter.size } }
        assertTrue(counted.needsSnapshots(counted.prepare(context)))
    }

    @Test
    fun builtPluginWithItsOwnPrepareAlwaysNeedsSnapshots() {
        // Its state may be a built-in plugin's, read by that plugin's hooks, whatever its base says.
        val diff = DiffResult(persist = emptyList(), enter = emptyList(), exit = emptyList(), segments = emptyList(), nextId = 0L)
        val context = MorphPrepareContext("", "", diff, defaultDuration, linearEase)
        val standalone = morphPlugin("own") { prepare { classic().prepare(it) } }
        assertTrue(standalone.needsSnapshots(standalone.prepare(context)))
        val onFade = morphPlugin("on-fade", extends = fade()) { prepare { classic().prepare(it) } }
        assertTrue(onFade.needsSnapshots(onFade.prepare(context)))
    }

    @Test
    fun builtInPluginsSupportStructuralEquality() {
        assertEquals(ScalePlugin(from = 0.5f), ScalePlugin(from = 0.5f))
        assertNotEquals(ScalePlugin(from = 0.5f), ScalePlugin(from = 0.95f))
        assertEquals(
            defaultPlugins(numbers = true, scale = true),
            listOf(NumbersPlugin, FadePlugin, ScalePlugin.LegacyWithNumbers),
        )
        assertEquals(
            defaultPlugins(numbers = false, scale = true),
            listOf(FadePlugin, ScalePlugin.LegacyWithoutNumbers),
        )
    }

    // endregion

    private fun resolveSingle(
        pipeline: MotionPipeline,
        plugins: List<MorphPlugin>,
        phase: MorphPhase,
        segment: Segment,
        index: Int = 0,
        arriving: Int = if (phase == MorphPhase.ENTER) 1 else 0,
        leaving: Int = if (phase == MorphPhase.EXIT) 1 else 0,
    ): MotionTrackPlan {
        val diff = DiffResult(
            persist = if (phase == MorphPhase.PERSIST) listOf(segment to segment) else emptyList(),
            enter = if (phase == MorphPhase.ENTER) listOf(segment) else emptyList(),
            exit = if (phase == MorphPhase.EXIT) listOf(segment) else emptyList(),
            segments = if (phase == MorphPhase.EXIT) emptyList() else listOf(segment),
            nextId = segment.id + 1,
        )
        pipeline.beginMorph(
            plugins,
            MorphPrepareContext("", segment.text, diff, defaultDuration, linearEase),
            snapshotLookup = { null },
        )
        val plan = pipeline.resolve(
            phase = phase,
            segment = segment,
            target = sampleCell.topLeft,
            cell = sampleCell,
            currentPosition = sampleCell.topLeft,
            index = index,
            arriving = arriving,
            leaving = leaving,
        )
        // endMorph() clears the pipeline's reused plan, so keep a copy.
        val copy = MotionTrackPlan().apply { copyFrom(plan) }
        pipeline.endMorph()
        return copy
    }
}
