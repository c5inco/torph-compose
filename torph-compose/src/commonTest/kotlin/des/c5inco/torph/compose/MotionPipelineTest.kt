package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import des.c5inco.torph.core.MorphDiffResult
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.PersistedSegment
import des.c5inco.torph.plugins.OdometerTrend
import des.c5inco.torph.plugins.standard
import des.c5inco.torph.plugins.groups
import des.c5inco.torph.plugins.numbers
import des.c5inco.torph.plugins.odometer
import des.c5inco.torph.plugins.fade
import des.c5inco.torph.plugins.scale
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
    @Test fun sdkGateDropsOnlyBlur() {
        val track = TrackDeclaration(MotionContext(), MotionTrackPlan().props)
        val values = MotionProperties(track).apply { blur = 8f; rotationY = 42f; alpha = 0f }
        fun properties(sdk: Int) = buildMap {
            values.collect(sdk) { p, v -> if (!v.isNaN()) put(p, v) }
        }
        val fallback = mapOf(Prop.ROTATION_Y to 42f, Prop.ALPHA to 0f)
        assertEquals(fallback, properties(30))
        assertEquals(fallback + (Prop.BLUR to 8f), properties(31))
    }

    @Test fun caughtInvalidFrameCannotReuseAnEarlierAlphaDeclaration() {
        val plugin = des.c5inco.torph.compose.morphPlugin("caught") {
            text { enter {
                from(alpha = 0f)
                assertFailsWith<IllegalArgumentException> { keyframes { at(1f) { alpha = 0.4f } } }
                from { rotationX = 78f }
            } }
        }
        val plan = resolveSingle(MotionPipeline(), listOf(plugin), MorphPhase.ENTER, MorphSegment("a", "a"))
        assertFalse(plan.hasAlpha)
        assertEquals(78f, plan.props[Prop.ROTATION_X].value)
    }

    @Test fun namedOverloadsSetEveryProperty() {
        val blurs = effectApiLevel >= 31
        val plugin = des.c5inco.torph.compose.morphPlugin("named") {
            text {
                enter { from(alpha = 0f, rotationX = 30f, rotationY = -20f, skewX = 12f, blur = 4f, effect = 0.5f) }
                exit { to(rotationY = 45f, blur = 6f, effect = 1f) }
                persist {
                    keyframes { at(0f, skewX = 10f, blur = 2f, effect = 1f, rotationX = 5f); at(0.5f, skewX = 3f) }
                }
            }
        }
        val segment = MorphSegment("a", "a")
        val enter = resolveSingle(MotionPipeline(), listOf(plugin), MorphPhase.ENTER, segment)
        assertEquals(0f, enter.props[Prop.ALPHA].value)
        assertEquals(30f, enter.props[Prop.ROTATION_X].value)
        assertEquals(-20f, enter.props[Prop.ROTATION_Y].value)
        assertEquals(12f, enter.props[Prop.SKEW_X].value)
        assertEquals(0.5f, enter.props[Prop.EFFECT].value)
        assertEquals(blurs, enter.props[Prop.BLUR].has)
        if (blurs) assertEquals(4f, enter.props[Prop.BLUR].value)

        val exit = resolveSingle(MotionPipeline(), listOf(plugin), MorphPhase.EXIT, segment)
        assertEquals(45f, exit.props[Prop.ROTATION_Y].value)
        assertEquals(1f, exit.props[Prop.EFFECT].value)
        assertEquals(blurs, exit.props[Prop.BLUR].has)
        if (blurs) assertEquals(6f, exit.props[Prop.BLUR].value)

        val persist = resolveSingle(MotionPipeline(), listOf(plugin), MorphPhase.PERSIST, segment)
        assertTrue(persist.props[Prop.SKEW_X].keyframed)
        assertTrue(persist.props[Prop.ROTATION_X].keyframed)
        assertTrue(persist.props[Prop.EFFECT].keyframed)
        assertEquals(blurs, persist.props[Prop.BLUR].keyframed)
    }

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
        val seg = MorphSegment("1", "hi", 0)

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
        val digit = MorphSegment("1", "5", 0, MorphKinds.DIGIT)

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
        val seg = MorphSegment("1", "a", 0)
        for (phase in MorphPhase.entries) {
            val plan = resolveSingle(pipeline, emptyList(), phase, seg)
            assertFalse(plan.handled)
            assertFalse(plan.decorated)
            assertFalse(plan.discarded)
        }
    }

    @Test fun decorationCanSupplyOnlyPerspectiveOrOnlyAPainter() {
        val base = morphPlugin("base") {
            text { enter { from { rotationY = 45f; effect = 1f } } }
        }
        val painter: MorphPainter = { _ -> }
        val lensOnly = morphPlugin("lens") {
            decorate(MorphKinds.TEXT) { enter { perspective(300f, 12f) } }
        }
        val painterOnly = morphPlugin("ink") {
            decorate(MorphKinds.TEXT) { enter { draw(painter = painter) } }
        }
        val plan = resolveSingle(MotionPipeline(), listOf(base, lensOnly, painterOnly), MorphPhase.ENTER, MorphSegment("a", "a"))
        val lens = assertNotNull(plan.lens)
        assertEquals(300f, lens.distance)
        assertEquals(12f, lens.originZ)
        assertTrue(plan.painting?.painter === painter)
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
        val seg = MorphSegment("1", "word", 0)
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
        val seg = MorphSegment("1", "word", 0)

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
        val seg = MorphSegment("1", "bye", 0)
        val plan = resolveSingle(pipeline, listOf(discarder, fade(), decorator), MorphPhase.EXIT, seg)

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
        val seg = MorphSegment("1", "x", 0)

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
        val base = morphPlugin("base") { text { enter { from(alpha = 0f) } } }
        val extended = morphPlugin("fade-with-drop-exit", extends = base) {
            text {
                exit { to(alpha = 0f, offsetY = 12f) }
            }
        }
        val pipeline = MotionPipeline()
        val seg = MorphSegment("1", "hi", 0)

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
    fun builtInStandardPluginsHandleTextSymbolsAndDigits() {
        val plugins = listOf(standard())
        val pipeline = MotionPipeline()

        // Plain text: fade without scale.
        val textSeg = MorphSegment("1", "hello", 0)
        val textEnter = resolveSingle(pipeline, plugins, MorphPhase.ENTER, textSeg)
        assertEquals(0f, textEnter.alpha)
        assertFalse(textEnter.hasScale)
        assertFalse(textEnter.clip)
        assertNull(textEnter.strip)

        // Number symbol: slotted slide from below with fade.
        val symSeg = MorphSegment("2", "$", 0, MorphKinds.SYMBOL)
        val symEnter = resolveSingle(pipeline, plugins, MorphPhase.ENTER, symSeg)
        assertTrue(symEnter.slot)
        assertEquals(0f, symEnter.alpha)
        assertEquals(sampleCell.height, symEnter.props[Prop.MOVER_Y].value)

        // Digit: slotted slide from above with fade.
        val digitSeg = MorphSegment("3", "7", 0, MorphKinds.DIGIT)
        val digitEnter = resolveSingle(pipeline, plugins, MorphPhase.ENTER, digitSeg)
        assertTrue(digitEnter.slot)
        assertEquals(0f, digitEnter.alpha)
        assertEquals(-sampleCell.height, digitEnter.props[Prop.MOVER_Y].value)
    }

    @Test
    fun odometerRollsPersistingDigitThroughIntermediateGlyphs() {
        val oldDigit = MorphSegment("d0", "1", 0, MorphKinds.WHEEL_UP)
        val newDigit = MorphSegment("d0", "4", 0, MorphKinds.WHEEL_UP)
        val diff = MorphDiffResult(
            persist = listOf(PersistedSegment(oldDigit, newDigit)),
            enter = emptyList(),
            exit = emptyList(),
            segments = listOf(newDigit),
            splits = emptyMap(),
            replaces = emptyMap(),
            replacedBy = emptyMap(),
        )
        val pipeline = MotionPipeline()
        pipeline.beginMorph(
            listOf(odometer()),
            MorphPrepareContext("1", "4", diff, defaultDuration, linearEase),
        )

        val persistPlan = pipeline.resolve(
            MorphPhase.PERSIST, newDigit, Offset(10f, 20f), sampleCell, Offset(10f, 20f), 0, 0, 0,
            was = oldDigit.text,
        )
        assertTrue(persistPlan.handled)
        assertTrue(persistPlan.slot)
        val strip = assertNotNull(persistPlan.strip)
        assertEquals(listOf("1", "2", "3", "4"), strip.glyphs)
        assertEquals(1, strip.direction)
        assertEquals(0f, strip.fromProgress)
        pipeline.endMorph()
    }

    @Test
    fun odometerContinuesVisiblePairAndVelocityOnReversal() {
        val oldDigit = MorphSegment("d0", "8", 0, MorphKinds.WHEEL_UP)
        val newDigit = MorphSegment("d0", "2", 0, MorphKinds.WHEEL_UP)
        val diff = MorphDiffResult(listOf(PersistedSegment(oldDigit, newDigit)), emptyList(), emptyList(), listOf(newDigit), emptyMap(), emptyMap(), emptyMap())
        val pipeline = MotionPipeline()

        // Same-direction interruption while displaying between '9' and '0'.
        pipeline.beginMorph(
            listOf(odometer(OdometerTrend.Up)),
            MorphPrepareContext("8", "2", diff, defaultDuration, linearEase),
        )
        val sameDir = pipeline.resolve(
            MorphPhase.PERSIST, newDigit, Offset(1000f, 20f), sampleCell, Offset(1000f, 20f), 0, 0, 0,
            was = oldDigit.text,
            activeStrip = StripSnapshot(currentGlyph = "9", fraction = 0.35f, velocity = 4.2f, direction = 1),
        )
        val strip = assertNotNull(sameDir.strip)
        assertEquals(listOf("9", "0", "1", "2"), strip.glyphs)
        assertEquals(0.35f, strip.fromProgress)
        assertEquals(4.2f, strip.initialVelocity)
        pipeline.endMorph()

        // Reverse the same visible pair across the zero boundary.
        val downOld = oldDigit.copy(kind = MorphKinds.WHEEL_DOWN)
        val downNew = newDigit.copy(kind = MorphKinds.WHEEL_DOWN)
        val downDiff = MorphDiffResult(listOf(PersistedSegment(downOld, downNew)), emptyList(), emptyList(), listOf(downNew), emptyMap(), emptyMap(), emptyMap())
        pipeline.beginMorph(
            listOf(odometer(OdometerTrend.Down)),
            MorphPrepareContext("8", "2", downDiff, defaultDuration, linearEase),
        )
        val reversed = pipeline.resolve(
            MorphPhase.PERSIST, downNew, Offset(1000f, 20f), sampleCell, Offset(1000f, 20f), 0, 0, 0,
            was = downOld.text,
            activeStrip = StripSnapshot(currentGlyph = "9", fraction = 0.35f, velocity = 4.2f, direction = 1),
        )
        val revStrip = assertNotNull(reversed.strip)
        assertEquals(listOf("0", "9", "8", "7", "6", "5", "4", "3", "2"), revStrip.glyphs)
        assertEquals(-1, revStrip.direction)
        assertEquals(0.65f, revStrip.fromProgress)
        assertEquals(-4.2f, revStrip.initialVelocity)
        pipeline.endMorph()
    }

    @Test
    fun odometerEntersNewPlaceFromZeroAndExitsLostPlaceInFigureDirection() {
        val enterTens = MorphSegment("d1", "3", 0, MorphKinds.WHEEL_UP)
        val exitTens = MorphSegment("d2", "1", 0, MorphKinds.WHEEL_DOWN)
        val pipeline = MotionPipeline()

        val enterPlan = resolveSingle(pipeline, listOf(odometer(OdometerTrend.Up)), MorphPhase.ENTER, enterTens)
        assertTrue(enterPlan.slot)
        assertEquals(listOf("0", "1", "2", "3"), assertNotNull(enterPlan.strip).glyphs)
        assertEquals(0f, enterPlan.alpha)

        val exitPlan = resolveSingle(pipeline, listOf(odometer(OdometerTrend.Down)), MorphPhase.EXIT, exitTens)
        assertTrue(exitPlan.slot)
        assertEquals(sampleCell.height, exitPlan.props[Prop.MOVER_Y].value) // -(-1) * height
        assertEquals(0f, exitPlan.alpha)
    }

    @Test
    fun digitSequencePreservesScriptAcrossWrap() {
        assertEquals(listOf("٨", "٩", "٠", "١"), digitSequence("٨", "١", roll = 1))
        assertEquals(listOf("1", "0", "9"), digitSequence("1", "9", roll = -1))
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
        val digit = MorphSegment("1", "5", 0, MorphKinds.DIGIT)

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
        val seg = MorphSegment("1", "word", 0)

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
    fun stripIsEnterAndPersistOnlyIgnoresEmptyGlyphsAndIgnoresDecorations() {
        val persistStrip = morphPlugin("persist-strip") {
            text {
                persist {
                    strip(listOf("a", "b"), direction = 1)
                }
                exit {
                    strip(listOf("a", "b"), direction = 1)
                }
            }
        }
        val emptyStrip = morphPlugin("empty-strip") {
            text {
                enter {
                    strip(emptyList(), direction = 1)
                }
            }
        }
        val decorationStrip = morphPlugin("dec-strip") {
            decorate(MorphKinds.TEXT) {
                enter {
                    strip(listOf("a", "b"), direction = 1)
                }
            }
        }
        val pipeline = MotionPipeline()
        val seg = MorphSegment("1", "a", 0)

        val persistPlan = resolveSingle(pipeline, listOf(persistStrip), MorphPhase.PERSIST, seg)
        assertEquals(listOf("a", "b"), assertNotNull(persistPlan.strip).glyphs, "strip() is allowed on persist for rolling wheels")

        val exitPlan = resolveSingle(pipeline, listOf(persistStrip), MorphPhase.EXIT, seg)
        assertNull(exitPlan.strip, "strip() must be ignored on exit")

        val emptyPlan = resolveSingle(pipeline, listOf(emptyStrip), MorphPhase.ENTER, seg)
        assertNull(emptyPlan.strip, "empty strip glyphs must be ignored")

        val decPlan = resolveSingle(pipeline, listOf(fade(), decorationStrip), MorphPhase.ENTER, seg)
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
        val seg = MorphSegment("1", "hi", 0)
        val diff = MorphDiffResult(emptyList(), listOf(seg), emptyList(), listOf(seg), emptyMap(), emptyMap(), emptyMap())
        val prep = MorphPrepareContext("", "hi", diff, defaultDuration, linearEase)

        val first = CountingPlugin("same")
        pipeline.beginMorph(listOf(first), prep)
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
        pipeline.beginMorph(listOf(second), prep)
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
        val plan = resolveSingle(MotionPipeline(), listOf(plugin), MorphPhase.ENTER, MorphSegment("1", "b", 0))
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
        val seg = MorphSegment("1", "hi", 0)
        assertEquals(0.1f, resolveSingle(pipeline, listOf(old), MorphPhase.ENTER, seg).alpha)

        val flakyList = listOf(flaky)
        assertFailsWith<IllegalStateException> { resolveSingle(pipeline, flakyList, MorphPhase.ENTER, seg) }
        pipeline.endMorph()
        // Same list again: its tables must be built now, not the previous list's reused.
        assertEquals(0.7f, resolveSingle(pipeline, flakyList, MorphPhase.ENTER, seg).alpha)
    }

    @Test
    fun builtPluginInheritsCuttersAndRunsFromBase() {
        val child = morphPlugin("child", extends = standard()) {}
        assertTrue(child.claim("$42", des.c5inco.torph.core.ClaimContext(java.util.Locale.US)))
        assertNotNull(child.runs?.enter)
        assertNotNull(child.runs?.exit)
    }

    @Test
    fun builtInPluginsSupportStructuralEquality() {
        assertEquals(scale(from = 0.5f), scale(from = 0.5f))
        assertNotEquals(scale(from = 0.5f), scale(from = 0.95f))
        assertEquals(standard(), standard())
        assertEquals(numbers(), numbers())
        assertEquals(groups(), groups())
        assertEquals(fade(), fade())
        assertEquals(odometer(OdometerTrend.Up), odometer(OdometerTrend.Up))
        assertNotEquals(odometer(OdometerTrend.Up), odometer(OdometerTrend.Down))
    }

    // endregion

    @Test fun rejectedOffsetFramesAreNotTransferred() {
        val plugin = morphPlugin("invalid") {
            text { enter {
                assertFailsWith<IllegalArgumentException> {
                    keyframes { at(0f, offsetX = 20f); at(1f, offsetX = 10f) }
                }
                from(alpha = 0f)
            } }
        }
        val plan = resolveSingle(MotionPipeline(), listOf(plugin), MorphPhase.ENTER, MorphSegment("1", "a"))
        assertEquals(1 shl Prop.ALPHA, plan.mask)
        assertFalse(plan.props[Prop.OFFSET_X].keyframed)
    }

    @Test fun groupHooksAcceptDelegatedScopes() {
        val pipeline = MotionPipeline()
        val seg = MorphSegment("1", "a")
        val diff = MorphDiffResult(emptyList(), listOf(seg), emptyList(), listOf(seg), emptyMap(), emptyMap(), emptyMap())
        val hooks = groups().runs!!
        val plugin = object : MorphPlugin {
            override val name = "delegate"
            override val runs = RunHooks({ _, _ -> true },
                enter = { hooks.enter!!(object : RunTrackScope by this {}) },
                exit = { hooks.exit!!(object : RunTrackScope by this {}) })
        }
        pipeline.beginMorph(listOf(plugin), MorphPrepareContext("", "a", diff, defaultDuration, linearEase))
        for (phase in listOf(MorphPhase.ENTER, MorphPhase.EXIT)) {
            val plan = pipeline.resolveRunMember(0, phase, seg, Offset.Zero, sampleCell, Offset.Zero, 0, 1,
                sampleCell, listOf(sampleCell), listOf(seg))
            assertEquals(0.8f, plan.scale)
            assertEquals(0f, plan.alpha)
        }
        pipeline.endMorph()
    }

    @Test fun equalListsRebindCallbacksWithoutRecompilingKinds() {
        var scans = 0
        class Keyed(val key: Int) : MorphPlugin {
            override val name = "keyed"
            override fun equals(other: Any?) = other is Keyed && key == other.key
            override fun hashCode() = key
            override fun prepare(context: MorphPrepareContext) = this
            val hooks = mapOf(MorphKinds.TEXT to MotionHooks(enter = {
                assertTrue(state === this@Keyed)
                from(alpha = 0.3f)
            }))
            override val animate = object : Map<String, MotionHooks> by hooks {
                override val keys: Set<String> get() { scans++; return hooks.keys }
            }
        }
        val pipeline = MotionPipeline()
        val first = Keyed(1)
        for (plugin in listOf(first, first, Keyed(1), Keyed(2))) {
            val plan = resolveSingle(pipeline, listOf(plugin), MorphPhase.ENTER, MorphSegment("1", "x"))
            assertEquals(0.3f, plan.alpha)
            assertEquals(plugin.key, scans)
        }
    }

    @Test fun equalPluginCanDropAHook() = checkChangedDeclaration(true, false)
    @Test fun equalPluginCanAddAHook() = checkChangedDeclaration(false, true)
    @Test fun equalPluginCanChangeSlot() = checkChangedDeclaration(true, true)

    private fun checkChangedDeclaration(before: Boolean, after: Boolean) {
        val pipeline = MotionPipeline()
        val segment = MorphSegment("1", "a", kind = "badge")
        fun resolve(present: Boolean, ink: SlotInk) = resolveSingle(pipeline, listOf(morphPlugin("badge", key = 1) {
            kind("badge") {
                slot = ink
                if (present) enter { from(alpha = 0f) }
            }
        }), MorphPhase.ENTER, segment)
        val originalInk = if (before == after) SlotInk.Hard else SlotInk.Figures
        assertEquals(before, resolve(before, originalInk).handled)
        val changed = resolve(after, SlotInk.Figures)
        assertEquals(after, changed.handled)
        if (after) assertEquals(SlotInk.Figures, changed.ink)
    }

    private fun resolveSingle(
        pipeline: MotionPipeline,
        plugins: List<MorphPlugin>,
        phase: MorphPhase,
        segment: MorphSegment,
        index: Int = 0,
        arriving: Int = if (phase == MorphPhase.ENTER) 1 else 0,
        leaving: Int = if (phase == MorphPhase.EXIT) 1 else 0,
    ): MotionTrackPlan {
        val diff = MorphDiffResult(
            persist = if (phase == MorphPhase.PERSIST) listOf(PersistedSegment(segment, segment)) else emptyList(),
            enter = if (phase == MorphPhase.ENTER) listOf(segment) else emptyList(),
            exit = if (phase == MorphPhase.EXIT) listOf(segment) else emptyList(),
            segments = if (phase == MorphPhase.EXIT) emptyList() else listOf(segment),
            splits = emptyMap(),
            replaces = emptyMap(),
            replacedBy = emptyMap(),
        )
        pipeline.beginMorph(
            plugins,
            MorphPrepareContext("", segment.text, diff, defaultDuration, linearEase),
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
