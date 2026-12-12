package des.c5inco.torph.compose

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.geometry.Rect
import des.c5inco.torph.core.MorphDiffResult
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.plugins.inflate
import des.c5inco.torph.plugins.squash
import des.c5inco.torph.plugins.typewriter
import des.c5inco.torph.plugins.wave
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Each catalogue plugin's tracks sampled over time against values worked out by hand from upstream's
 * source, so a swapped ease, offset, delay or duration fails. One em is 20 px here.
 */
class CatalogueTimingTest {
    private val cell = Rect(0f, 0f, 12f, 30f)
    private val curve = MorphEase.Curve()

    // Upstream's curves, written out again rather than taken from the plugins.
    private val easeIn = CubicBezierEasing(0.42f, 0f, 1f, 1f)
    private val easeOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
    private val fall = CubicBezierEasing(0.4f, 0f, 1f, 1f)
    private val inflating = CubicBezierEasing(0.3f, 0.7f, 0.4f, 1f)

    @Test
    fun typewriterTypesAfterTheBackspacesOneKeystrokeEach() {
        // Second arriving letter, two leaving: it waits (2 + 1) keystrokes of 45 ms.
        val enter = resolve(typewriter(), MorphPhase.ENTER, index = 1, arriving = 3, leaving = 2)
        assertEquals(0f, sample(enter, Prop.ALPHA, start = 0f, ms = 134), "not typed before its keystroke")
        assertEquals(1f, sample(enter, Prop.ALPHA, start = 0f, ms = 136))
        assertEquals(1f, sample(enter, Prop.CARET, start = 0f, ms = 155), "the caret shows while it types")
        assertEquals(0f, sample(enter, Prop.CARET, start = 0f, ms = 181), "and moves on after one keystroke")

        // First of three leaving letters goes last: after two keystrokes.
        val exit = resolve(typewriter(), MorphPhase.EXIT, index = 0, arriving = 0, leaving = 3)
        assertEquals(1f, sample(exit, Prop.ALPHA, start = 1f, ms = 134))
        assertEquals(0f, sample(exit, Prop.ALPHA, start = 1f, ms = 136))

        // A leaving letter never typed (index -1) goes at once, without a keystroke.
        assertTrue(resolve(typewriter(), MorphPhase.EXIT, index = -1, arriving = 0, leaving = 3).discarded)
    }

    @Test
    fun waveFallsAndFadesOnItsSpringsSettleTime() {
        // Hooks see wave's spring as upstream's ~1 s: 995 ms (see PluginContractTest).
        val spring = MorphEase.Spring(stiffness = 320f, damping = 14f)
        val settle = 995.milliseconds
        val exit = resolve(wave(), MorphPhase.EXIT, duration = settle, ease = spring)
        val y = exit.props[Prop.OFFSET_Y]
        assertEquals(398.milliseconds, y.duration, "the fall takes 0.4 of the duration")
        assertEquals(12f * fall.transform(0.5f), sample(exit, Prop.OFFSET_Y, start = 0f, ms = 199, duration = settle, ease = spring), 0.05f)
        assertEquals(1f - easeOut.transform(0.5f), sample(exit, Prop.ALPHA, start = 1f, ms = 124, duration = settle, ease = spring), 0.02f)
        assertEquals(10f, exit.props[Prop.ROTATION].value)

        // Third of five arriving: min(0.12, 0.3 / 4) of the duration per step.
        val enter = resolve(wave(), MorphPhase.ENTER, index = 2, arriving = 5, duration = settle, ease = spring)
        assertEquals(149.25, enter.offsetYDelay.toDouble(kotlin.time.DurationUnit.MILLISECONDS), 0.01)
        assertEquals(-12f, enter.offsetY, "drops from 0.6 em above")
        assertEquals(-6f, enter.props[Prop.ROTATION].value)
    }

    @Test
    fun squashDropsInOverOneAndAHalfDurations() {
        val enter = resolve(squash(), MorphPhase.ENTER, duration = 700.milliseconds)
        // Falls from 1.2 em above to the line by 0.4 of the way, eased out over 1050 ms.
        val p = easeOut.transform(100f / 1050f)
        assertTrue(p < 0.4f)
        assertEquals(-24f * (1 - p / 0.4f), sample(enter, Prop.OFFSET_Y, start = -24f, ms = 100, duration = 700.milliseconds), 0.05f)
        assertEquals(0.75f, enter.props[Prop.SCALE_X].values[0], "starts tall and thin: 1 - stretch / 2")
        assertEquals(1.5f, enter.props[Prop.SCALE_Y].values[0])
    }

    @Test
    fun inflateSwellsInAndPopsOut() {
        val enter = resolve(inflate(), MorphPhase.ENTER)
        val p = inflating.transform(0.25f)
        val expected = if (p < 0.6f) 1.2f * p / 0.6f else 1.2f - 0.2f * (p - 0.6f) / 0.4f
        assertEquals(expected, sample(enter, Prop.SCALE, start = 0f, ms = 100), 0.01f)

        val exit = resolve(inflate(), MorphPhase.EXIT)
        val q = easeIn.transform(0.5f)
        assertTrue(q < 0.4f)
        assertEquals(1f + 0.2f * q / 0.4f, sample(exit, Prop.SCALE, start = 1f, ms = 100), 0.01f, "swells over half the duration")
    }

    /** [p]'s value [ms] after the morph starts, run on a channel from [start] as the engine runs it. */
    private fun sample(
        plan: MotionTrackPlan,
        p: Int,
        start: Float,
        ms: Int,
        duration: Duration = 400.milliseconds,
        ease: MorphEase = curve,
    ): Float {
        val t = plan.props[p]
        assertTrue(t.has, "no ${Prop.name(p)} track")
        val trackDuration = if (t.duration == UNSET_DURATION) duration else t.duration
        val spec = (t.ease ?: ease).toFloatSpec(trackDuration, 0.001f)
        val ch = Channel(start)
        val delay = t.delay.inWholeNanoseconds
        if (t.keyframed) {
            val offsets = ArrayList<Float>()
            val values = ArrayList<Float>()
            if (t.offsets[0] > 0f) { offsets += 0f; values += start }
            for (i in 0 until t.frameCount) { offsets += t.offsets[i]; values += t.values[i] }
            if (t.offsets[t.frameCount - 1] < 1f) { offsets += 1f; values += Prop.rest(p) }
            ch.animateKeyframes(offsets.toFloatArray(), values.toFloatArray(), spec, 0L, delay)
        } else {
            val phaseExit = plan.props[p].value != Prop.rest(p) && start == Prop.rest(p)
            if (phaseExit) ch.animateTo(t.value, spec, 0L, delay) else { ch.snapTo(t.value); ch.animateTo(Prop.rest(p), spec, 0L, delay) }
        }
        ch.tick(0L)
        ch.tick(ms * 1_000_000L)
        return ch.value
    }

    private fun resolve(
        plugin: MorphPlugin,
        phase: MorphPhase,
        index: Int = 0,
        arriving: Int = 1,
        leaving: Int = 1,
        duration: Duration = 400.milliseconds,
        ease: MorphEase = curve,
    ): MotionTrackPlan {
        val segment = MorphSegment("1", "a", 0)
        val diff = MorphDiffResult(
            persist = emptyList(),
            enter = if (phase == MorphPhase.ENTER) listOf(segment) else emptyList(),
            exit = if (phase == MorphPhase.EXIT) listOf(segment) else emptyList(),
            segments = if (phase == MorphPhase.EXIT) emptyList() else listOf(segment),
            splits = emptyMap(),
            replaces = emptyMap(),
            replacedBy = emptyMap(),
        )
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(plugin), MorphPrepareContext("", "a", diff, duration, ease), snapshotLookup = { null }, em = 20f)
        try {
            val plan = pipeline.resolve(phase, segment, cell.topLeft, cell, cell.topLeft, index, arriving, leaving)
            return MotionTrackPlan().apply { copyFrom(plan) }
        } finally {
            pipeline.endMorph()
        }
    }
}
