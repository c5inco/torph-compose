package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import des.c5inco.torph.core.DiffResult
import des.c5inco.torph.core.Segment
import des.c5inco.torph.core.SegmentKind
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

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
        assertTrue(ch.tick(0L))
        assertEquals(0f, ch.value)
        assertEquals(0f, ch.velocityAt(50.milliseconds.inWholeNanoseconds))

        assertTrue(ch.tick(99.milliseconds.inWholeNanoseconds))
        assertEquals(0f, ch.value)

        // Halfway through the 200 ms curve (at 100 + 100 = 200 ms).
        assertTrue(ch.tick(200.milliseconds.inWholeNanoseconds))
        assertEquals(0.5f, ch.value, 0.01f)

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

    // endregion

    // region Hook lookup, fall-through, and decorations

    @Test
    fun firstHandlingPluginWinsAndEmptyHookFallsThrough() {
        val skipped = morphPlugin("skipped") {
            text { enter { /* declares nothing -> falls through */ } }
        }
        val winner = morphPlugin("winner") {
            text { enter { from(alpha = 0.25f) } }
        }
        val loser = morphPlugin("loser") {
            text { enter { from(alpha = 0.75f, offsetY = 50f) } }
        }

        val pipeline = MotionPipeline()
        val seg = Segment(1L, "hi", 0, SegmentKind.TEXT)
        val plan = resolveSingle(pipeline, listOf(skipped, winner, loser), MorphPhase.ENTER, seg)

        assertTrue(plan.handled)
        assertTrue(plan.hasAlpha)
        assertEquals(0.25f, plan.alpha)
        assertFalse(plan.hasOffsetY)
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
    fun hookLevelTimingAppliesAfterTrackCallsAndPerPropertyOverridesWin() {
        val dropEase = MorphEase.Curve(MorphEasings.EaseOutBack)
        val fadeEase = MorphEase.Curve(MorphEasings.EaseOutQuint)
        val plugin = morphPlugin("timed") {
            text {
                exit {
                    to(offsetY = 20f, duration = 160.milliseconds, ease = dropEase)
                    to(alpha = 0f)
                    delay = stagger(0.1f, cap = 0.3f)
                    ease = fadeEase
                }
            }
        }
        val pipeline = MotionPipeline()
        val seg = Segment(1L, "x", 0, SegmentKind.TEXT)
        val plan = resolveSingle(pipeline, listOf(plugin), MorphPhase.EXIT, seg, index = 2, leaving = 4)

        // index=2, leaving=4 -> min(0.1, 0.3/3) = 0.1 -> 2 * 0.1 * 400ms = 80ms
        assertEquals(80L, plan.alphaDelay.inWholeMilliseconds)
        assertEquals(fadeEase, plan.alphaEase)
        assertEquals(UNSET_DURATION, plan.alphaDuration)

        // offsetY overrode ease & duration, and inherited hook-level delay.
        assertEquals(80L, plan.offsetYDelay.inWholeMilliseconds)
        assertEquals(dropEase, plan.offsetYEase)
        assertEquals(160.milliseconds, plan.offsetYDuration)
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

        // Non-rolling digit (roll == 0, unpaired number): falls through NumbersPlugin to Fade + Legacy Scale.
        val staticDigit = Segment(3L, "7", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 0)
        val staticEnter = resolveSingle(pipeline, plugins, MorphPhase.ENTER, staticDigit)
        assertTrue(staticEnter.hasAlpha)
        assertEquals(0f, staticEnter.alpha)
        assertTrue(staticEnter.hasScale)
        assertEquals(0.5f, staticEnter.scale)
        assertFalse(staticEnter.clip)
        assertNull(staticEnter.strip)
    }

    @Test
    fun numbersPluginPairsDigitsIntoOdometerStripAndDiscardsClaimedExit() {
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

        val exitPlan = pipeline.resolve(MorphPhase.EXIT, oldDigit, Offset(10f, 20f), sampleCell, Offset(10f, 20f), 0, 1, 1)
        assertTrue(exitPlan.handled)
        assertTrue(exitPlan.discarded)
        assertFalse(exitPlan.decorated)
        pipeline.endMorph()
    }

    @Test
    fun numbersPluginContinuesMidRollStripInSameDirectionAndResetsOnReversal() {
        val oldDigit = Segment(10L, "8", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 1)
        val newDigit = Segment(11L, "2", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 1)
        val diff = DiffResult(emptyList(), listOf(newDigit), listOf(oldDigit), listOf(newDigit), 12L)
        val pipeline = MotionPipeline()
        val plugins = defaultPlugins(numbers = true, scale = true)

        // Same-direction interruption while displaying between '9' and '0' (fraction 0.35, velocity 4.2).
        pipeline.beginMorph(
            plugins,
            MorphPrepareContext("8", "2", diff, defaultDuration, linearEase),
            snapshotLookup = {
                SegmentSnapshot(
                    segment = oldDigit,
                    x = 5f,
                    y = 15f,
                    alpha = 1f,
                    scale = 1f,
                    activeStrip = StripSnapshot(currentGlyph = "9", fraction = 0.35f, velocity = 4.2f, direction = 1),
                )
            },
        )
        val sameDir = pipeline.resolve(MorphPhase.ENTER, newDigit, Offset(12f, 20f), sampleCell, Offset(12f, 20f), 0, 1, 1)
        val strip = assertNotNull(sameDir.strip)
        assertEquals(listOf("9", "0", "1", "2"), strip.glyphs)
        assertEquals(0.35f, strip.fromProgress)
        assertEquals(4.2f, strip.initialVelocity)
        assertTrue(sameDir.hasOffsetX)
        assertEquals(-7f, sameDir.offsetX)
        assertTrue(sameDir.hasOffsetY)
        assertEquals(-5f, sameDir.offsetY)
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
                    x = 5f,
                    y = 15f,
                    alpha = 1f,
                    scale = 1f,
                    activeStrip = StripSnapshot(currentGlyph = "9", fraction = 0.35f, velocity = 4.2f, direction = 1),
                )
            },
        )
        val reversed = pipeline.resolve(MorphPhase.ENTER, downNew, Offset(12f, 20f), sampleCell, Offset(12f, 20f), 0, 1, 1)
        val revStrip = assertNotNull(reversed.strip)
        assertEquals(listOf("8", "7", "6", "5", "4", "3", "2"), revStrip.glyphs)
        assertEquals(-1, revStrip.direction)
        assertEquals(0f, revStrip.fromProgress)
        assertFalse(reversed.hasOffsetX)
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
        // Arabic-Indic digits: ٨ (8) -> ١ (1) forward wraps through ٩ (9), ٠ (0), ١ (1).
        assertEquals(listOf("٨", "٩", "٠", "١"), NumbersPlugin.digitSequence("٨", "١", roll = 1))
        assertEquals(listOf("1", "0", "9"), NumbersPlugin.digitSequence("1", "9", roll = -1))
    }

    @Test
    fun builtInPluginsSupportStructuralEquality() {
        assertEquals(ScalePlugin(from = 0.5f), ScalePlugin(from = 0.5f))
        assertNotEquals(ScalePlugin(from = 0.5f), ScalePlugin(from = 0.95f))
        assertEquals(defaultPlugins(numbers = true, scale = true), listOf(NumbersPlugin, FadePlugin, ScalePlugin.Legacy))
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
        return pipeline.resolve(
            phase = phase,
            segment = segment,
            target = sampleCell.topLeft,
            cell = sampleCell,
            currentPosition = sampleCell.topLeft,
            index = index,
            arriving = arriving,
            leaving = leaving,
        ).also { pipeline.endMorph() }
    }
}
