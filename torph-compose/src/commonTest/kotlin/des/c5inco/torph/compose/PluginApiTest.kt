package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import des.c5inco.torph.core.MorphDiffResult
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.MorphSegmenter
import des.c5inco.torph.core.PersistedSegment
import des.c5inco.torph.core.segmentMorph
import des.c5inco.torph.plugins.classic
import des.c5inco.torph.plugins.groups
import des.c5inco.torph.plugins.standard
import des.c5inco.torph.plugins.fade
import des.c5inco.torph.plugins.numbers
import des.c5inco.torph.plugins.odometer
import des.c5inco.torph.plugins.scale
import org.junit.Test
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** The public plugin contract, through the same pipeline the engine runs. */
class PluginApiTest {
    private val duration = 400.milliseconds
    private val linear = MorphEase.Curve(MorphEasings.Linear)
    private val cell = Rect(10f, 20f, 30f, 60f) // height 40

    private fun text(id: Long, s: String, index: Int = 0) = MorphSegment(id.toString(), s, index)

    @Test fun wildcardOnlyDecoratesUnknownKinds() {
        val plugin = morphPlugin("wildcard") {
            animate("*") { exit { to(scale = 2f) } }
            kind("*") { slot = SlotInk.Figures; enter { from(alpha = 0f) } }
            decorate { enter { from(scale = 0.5f) } }
        }
        val badge = text(1, "b").copy(kind = "badge")
        assertFalse(resolve(listOf(plugin), MorphPhase.EXIT, badge).handled)
        val enter = resolve(listOf(plugin), MorphPhase.ENTER, badge)
        assertFalse(enter.handled)
        assertFalse(enter.slot)
        assertTrue(enter.decorated)
    }

    @Test fun sameClassifierKindStillRetiresItsOwnMotion() {
        val old = morphPlugin("old") { kind("accent") { exit { to(alpha = 0f) } } }
        val current = morphPlugin("new", extends = fade()) { classify { "accent" } }
        val box = text(1, "x").copy(kind = "accent")
        val exit = resolve(listOf(current), MorphPhase.EXIT, box, previous = listOf(old))
        assertTrue(exit.handled)
        assertEquals(0f, exit.alpha)
    }

    @Test
    fun unhandledClassifierDoesNotInheritTextHooks() {
        val plugin = morphPlugin("silent", extends = fade()) {
            classify { "silent" }
            text { persist { from(alpha = 0.2f) } }
        }
        assertFalse(resolve(listOf(plugin), MorphPhase.EXIT, text(1, "x")).handled)
        assertFalse(resolve(listOf(plugin), MorphPhase.PERSIST, text(1, "x")).handled)
    }

    @Test
    fun newClassifierDoesNotRetireAnUnrelatedOldHook() {
        val old = morphPlugin("old") { kind("accent") { exit { to(alpha = 0f) } } }
        val current = morphPlugin("new", extends = fade()) { classify { "accent" } }
        assertFalse(resolve(listOf(current), MorphPhase.EXIT, text(1, "x"), previous = listOf(old)).handled)
    }

    @Test
    fun previouslySilentKindStillDisappearsOnListChange() {
        val old = morphPlugin("silent") { kind("silent") {} }
        val segment = text(1, "x").copy(kind = "silent")
        assertFalse(resolve(listOf(fade()), MorphPhase.EXIT, segment, previous = listOf(old)).handled)
    }

    @Test
    fun decorationAndOtherPhaseDoNotOwnWheelExit() {
        val wheel = MorphSegment("wheel", "7", kind = MorphKinds.WHEEL_UP)
        val plugin = morphPlugin("partial", extends = fade()) {
            animate(MorphKinds.WHEEL_UP) { persist { slide() } }
            decorate(MorphKinds.WHEEL_UP) { enter { } }
        }
        assertEquals(0f, resolve(listOf(plugin), MorphPhase.EXIT, wheel, previous = listOf(odometer())).alpha)
    }

    @Test
    fun anOrphanedWheelFadesEvenWhenTheNewListOnlyMovesDigits() {
        val wheel = MorphSegment("wheel", "7", kind = MorphKinds.WHEEL_UP)
        val plan = resolve(listOf(numbers()), MorphPhase.EXIT, wheel, previous = listOf(odometer()))
        assertTrue(plan.handled)
        assertEquals(0f, plan.alpha)
        assertFalse(resolve(listOf(numbers()), MorphPhase.EXIT, text(1, "x")).handled)
    }

    @Test
    fun firstPluginInListOrderWinsAndPassDefersToTheNext() {
        val picky = morphPlugin("picky") { text { enter { if (segment.text == "x") pass() else from(alpha = 0.1f) } } }
        val other = morphPlugin("other") { text { enter { from(alpha = 0.2f) } } }

        assertEquals(0.1f, resolve(listOf(picky, other), MorphPhase.ENTER, text(1, "y")).alpha)
        assertEquals(0.2f, resolve(listOf(picky, other), MorphPhase.ENTER, text(1, "x")).alpha)
        assertEquals(0.2f, resolve(listOf(other, picky), MorphPhase.ENTER, text(1, "y")).alpha)
    }

    @Test
    fun theLastPluginListingAKindOwnsIt() {
        val first = morphPlugin("first") { kind(MorphKinds.DIGIT) { enter { from(alpha = 0.1f) } } }
        val second = morphPlugin("second") { kind(MorphKinds.DIGIT) { enter { from(alpha = 0.2f) } } }
        val digit = MorphSegment("1", "4", 0, MorphKinds.DIGIT)

        assertEquals(0.2f, resolve(listOf(first, second), MorphPhase.ENTER, digit).alpha)
        assertEquals(0.1f, resolve(listOf(second, first), MorphPhase.ENTER, digit).alpha)
    }

    @Test
    fun fadeListedBeforeNumbersLeavesDigitsAndSymbolsToNumbers() {
        val rolling = MorphSegment("1", "4", 0, MorphKinds.DIGIT)
        val plan = resolve(listOf(fade(), numbers()), MorphPhase.ENTER, rolling)
        assertEquals(-40f, plan.props[Prop.MOVER_Y].value)
        assertTrue(plan.slot)
        assertEquals(100.milliseconds, plan.alphaDuration)

        // Symbols arrive from below with the same first-quarter fade as digits.
        val symbol = MorphSegment("2", ",", 1, MorphKinds.SYMBOL)
        val symbolPlan = resolve(listOf(fade(), numbers()), MorphPhase.ENTER, symbol)
        assertEquals(0f, symbolPlan.alpha)
        assertEquals(40f, symbolPlan.props[Prop.MOVER_Y].value)
        assertEquals(Duration.ZERO, symbolPlan.alphaDelay)
        assertEquals(100.milliseconds, symbolPlan.alphaDuration)
        assertEquals(MorphEase.Curve(MorphEasings.Linear), symbolPlan.alphaEase)

        // fade() alone does not touch digits; standard() owns text too.
        assertFalse(resolve(listOf(fade()), MorphPhase.ENTER, rolling).handled)
        val textPlan = resolve(listOf(standard()), MorphPhase.ENTER, text(3, "hi"))
        assertEquals(0f, textPlan.alpha)
        assertEquals(100.milliseconds, textPlan.alphaDelay)
    }

    @Test
    fun extendingStandardReplacesOnlyTheHooksItSets() {
        val pop = morphPlugin("pop", extends = standard()) { text { enter { from(scale = 0f) } } }
        val enter = resolve(listOf(pop), MorphPhase.ENTER, text(1, "a"))
        assertTrue(enter.hasScale)
        assertFalse(enter.hasAlpha, "the enter hook set here replaces standard's")
        val exit = resolve(listOf(pop), MorphPhase.EXIT, text(1, "a"))
        assertEquals(0f, exit.alpha, "standard's exit is kept")
        val rolling = MorphSegment("2", "4", 0, MorphKinds.DIGIT)
        assertEquals(-40f, resolve(listOf(pop), MorphPhase.ENTER, rolling).props[Prop.MOVER_Y].value, "standard's digits are kept")
    }

    @Test
    fun decorationsComposePerPropertyAndTheFirstKeyframedTrackWins() {
        val base = morphPlugin("base") {
            text { enter { from(offsetX = 5f, rotation = 4f, scaleX = 0.5f, alpha = 0.5f) } }
        }
        val decoration = morphPlugin("decoration") {
            decorate { enter { from(offsetX = 3f, rotation = -1f, scaleX = 0.5f, scaleY = 2f, alpha = 0.5f) } }
        }
        val plan = resolve(listOf(base, decoration), MorphPhase.ENTER, text(1, "a"))
        assertTrue(plan.decorated)
        assertEquals(8f, plan.offsetX)
        assertEquals(3f, plan.props[Prop.ROTATION].value)
        assertEquals(0.25f, plan.props[Prop.SCALE_X].value)
        assertEquals(2f, plan.props[Prop.SCALE_Y].value)
        assertEquals(0.25f, plan.alpha)

        val keyframed = morphPlugin("keyframed") {
            text { enter { keyframes { at(0f, rotation = 10f); at(1f, rotation = 0f) } } }
        }
        val spinner = morphPlugin("spinner") { decorate(MorphKinds.TEXT) { enter { from(rotation = 5f) } } }
        val rotation = resolve(listOf(keyframed, spinner), MorphPhase.ENTER, text(1, "a")).props[Prop.ROTATION]
        assertTrue(rotation.keyframed)
        assertEquals(10f, rotation.values[0], "a single value does not add onto keyframes")

        val passing = morphPlugin("passing") { decorate { enter { pass(); from(alpha = 0f) } } }
        assertFalse(resolve(listOf(base, passing), MorphPhase.ENTER, text(1, "a")).decorated)
    }

    @Test
    fun staggerFollowsUpstreamAndATrackDelayOverridesTheHooks() {
        val plugin = morphPlugin("staggered") {
            text {
                enter {
                    delay = stagger(0.1f)
                    from(offsetY = 4f)
                    from(alpha = 0f, delay = 10.milliseconds)
                }
            }
        }
        // min(0.1, (1/3) / (5 - 1)) = 1/12 of 400 ms per step: the cap binds.
        val third = resolve(listOf(plugin), MorphPhase.ENTER, text(1, "a"), index = 3, arriving = 5)
        assertEquals(100L, third.offsetYDelay.inWholeMilliseconds)
        assertEquals(10.milliseconds, third.alphaDelay)
        // Two arriving: the step binds.
        assertEquals(40L, resolve(listOf(plugin), MorphPhase.ENTER, text(1, "a"), index = 1, arriving = 2).offsetYDelay.inWholeMilliseconds)
        assertEquals(Duration.ZERO, resolve(listOf(plugin), MorphPhase.ENTER, text(1, "a"), index = 0, arriving = 5).offsetYDelay)
        assertEquals(Duration.ZERO, resolve(listOf(plugin), MorphPhase.ENTER, text(1, "a"), index = 3, arriving = 1).offsetYDelay)
    }

    @Test
    fun keyframesRecordFramesPerPropertyWithTheirTiming() {
        val plugin = morphPlugin("frames") {
            text {
                enter {
                    keyframes(delay = 20.milliseconds, duration = 300.milliseconds, ease = linear) {
                        at(0f, alpha = 0f)
                        at(0.5f, alpha = 1f, scaleX = 2f)
                        at(1f, scaleX = 1f)
                    }
                }
            }
        }
        val plan = resolve(listOf(plugin), MorphPhase.ENTER, text(1, "a"))
        val alpha = plan.props[Prop.ALPHA]
        assertEquals(2, alpha.frameCount)
        assertEquals(listOf(0f, 0.5f), alpha.offsets.take(2))
        assertEquals(listOf(0f, 1f), alpha.values.take(2))
        val scaleX = plan.props[Prop.SCALE_X]
        assertEquals(listOf(0.5f, 1f), scaleX.offsets.take(2))
        assertEquals(listOf(2f, 1f), scaleX.values.take(2))
        assertEquals(20.milliseconds, scaleX.delay)
        assertEquals(300.milliseconds, scaleX.duration)
        assertEquals(linear, scaleX.ease)
        assertFalse(plan.props[Prop.ROTATION].has)

        val backwards = morphPlugin("backwards") { text { enter { keyframes { at(0.5f, alpha = 1f); at(0.2f, alpha = 0f) } } } }
        assertFailsWith<IllegalArgumentException> { resolve(listOf(backwards), MorphPhase.ENTER, text(1, "a")) }
    }

    @Test
    fun aScopeIsValidOnlyWhileItsHookRuns() {
        var kept: MotionTrackScope? = null
        val leaky = morphPlugin("leaky") { text { enter { kept = this } } }
        resolve(listOf(leaky), MorphPhase.ENTER, text(1, "a"))
        assertFailsWith<IllegalStateException> { assertNotNull(kept).from(alpha = 0f) }
    }

    @Test
    fun deltaFollowsTheNearestStayingNeighbourAsUpstream() {
        var seen = Offset.Unspecified
        val probe = morphPlugin("probe") {
            text {
                enter { seen = delta }
                persist { seen = delta }
                exit { seen = delta }
            }
        }
        val anchors = AnchorDeltas().apply {
            add(oldTextIndex = 0, newTextIndex = 4, deltaX = 30f, deltaY = 0f)
            add(oldTextIndex = 10, newTextIndex = 12, deltaX = -15f, deltaY = 2f)
        }
        fun seenFor(phase: MorphPhase, textIndex: Int, current: Offset = cell.topLeft): Offset {
            resolve(listOf(probe), phase, text(1, "a", textIndex), anchors = anchors, current = current)
            return seen
        }
        // Enter: the neighbour before it in the new text, else after it, as old place minus new.
        assertEquals(Offset(30f, 0f), seenFor(MorphPhase.ENTER, 6))
        assertEquals(Offset(-15f, 2f), seenFor(MorphPhase.ENTER, 13))
        assertEquals(Offset(30f, 0f), seenFor(MorphPhase.ENTER, 2))
        // Exit: the neighbour after it in the old text, else before it, as new place minus old.
        assertEquals(Offset(15f, -2f), seenFor(MorphPhase.EXIT, 5))
        assertEquals(Offset(15f, -2f), seenFor(MorphPhase.EXIT, 11))
        // Persist: where it is minus where it rests.
        assertEquals(Offset(7f, -3f), seenFor(MorphPhase.PERSIST, 6, current = cell.topLeft + Offset(7f, -3f)))
    }

    @Test
    fun builtInFactoriesCompareEqualWhenTheirOptionsDo() {
        assertEquals(listOf(standard(), fade(), numbers(), scale()), listOf(standard(), fade(), numbers(), scale()))
        assertEquals(scale(0.5f), scale(0.5f))
        assertNotEquals(scale(0.5f), scale())
        val custom = morphPlugin("custom") {}
        assertEquals(custom, custom)
        assertNotEquals(custom, morphPlugin("custom") {})
    }

    @Test
    fun defaultRunsTheThreeUpstreamPluginsAndClassicAloneSelectsTheOriginalRenderer() {
        val options = MorphOptions()
        assertEquals(listOf(numbers(), groups(), fade()), options.motionPlugins)
        assertEquals(null, options.copy(plugins = listOf(classic())).motionPlugins)
        assertEquals(emptyList(), options.copy(plugins = emptyList()).motionPlugins)
        assertFailsWith<IllegalArgumentException> { options.copy(plugins = listOf(classic(), fade())) }
    }

    @Test
    fun optionsDeriveNumbersAndLettersFromThePlugins() {
        assertTrue(MorphOptions().segmentsNumbers)
        assertFalse(MorphOptions(numbers = false).segmentsNumbers)
        assertFalse(MorphOptions(plugins = listOf(fade())).segmentsNumbers, "with plugins, only a digit owner matches by place")
        assertTrue(MorphOptions(numbers = false, plugins = listOf(fade(), numbers())).segmentsNumbers)
        assertFalse(MorphOptions(plugins = listOf(standard())).letters)
        assertTrue(MorphOptions(plugins = listOf(standard(), morphPlugin("l") { letters = true })).letters)
    }

    @Test
    fun lettersKeepWordsInShapingScriptsWhole() {
        val text = "Hi مرحبا"
        val letterPlugin = morphPlugin("letters") { letters = true }
        val pieces = segmentMorph(text, Locale.ROOT, MorphSegmenter, listOf(letterPlugin)).map { it.text }
        assertEquals(listOf("H", "i", " ", "مرحبا"), pieces)
    }

    @Test
    fun channelKeyframesHoldDuringTheDelayThenInterpolate() {
        val ch = Channel(7f)
        val spec = linear.toFloatSpec(200.milliseconds, 0.001f)
        ch.animateKeyframes(floatArrayOf(0f, 0.5f, 1f), floatArrayOf(0f, 10f, 4f), spec, now = 0L, delayNanos = ms(50))
        assertTrue(ch.tick(ms(40)))
        assertEquals(7f, ch.value, "holds where it was during the delay")
        assertTrue(ch.tick(ms(100)))
        assertEquals(5f, ch.value, 0.01f) // progress 0.25
        assertEquals(100f, ch.velocityAt(ms(100)), 1f) // 10 per 100 ms on the first half, per second
        assertTrue(ch.tick(ms(200)))
        assertEquals(7f, ch.value, 0.01f) // progress 0.75
        assertTrue(ch.isKeyframed)
        assertFalse(ch.tick(ms(260)))
        assertEquals(4f, ch.value)
        assertFalse(ch.isKeyframed)
        // An overshooting ease extrapolates the outer interval.
        assertEquals(1.6f, keyframeValue(floatArrayOf(0f, 0.5f, 1f), floatArrayOf(0f, 10f, 4f), 1.2f), 0.001f)
    }

    private fun ms(v: Int): Long = v * 1_000_000L

    private fun resolve(
        plugins: List<MorphPlugin>,
        phase: MorphPhase,
        segment: MorphSegment,
        index: Int = 0,
        arriving: Int = 1,
        leaving: Int = 1,
        anchors: AnchorDeltas? = null,
        current: Offset = cell.topLeft,
        previous: List<MorphPlugin> = plugins,
    ): MotionTrackPlan {
        val pipeline = MotionPipeline()
        val diff = MorphDiffResult(
            persist = if (phase == MorphPhase.PERSIST) listOf(PersistedSegment(segment, segment)) else emptyList(),
            enter = if (phase == MorphPhase.ENTER) listOf(segment) else emptyList(),
            exit = if (phase == MorphPhase.EXIT) listOf(segment) else emptyList(),
            segments = if (phase == MorphPhase.EXIT) emptyList() else listOf(segment),
            splits = emptyMap(),
            replaces = emptyMap(),
            replacedBy = emptyMap(),
        )
        pipeline.install(previous)
        val previousKind = pipeline.initialMotionKind(segment.kind)
        pipeline.beginMorph(
            plugins,
            MorphPrepareContext("", segment.text, diff, duration, linear),
            snapshotLookup = { null },
            em = 20f,
            anchors = anchors,
            listChanged = previous != plugins,
        )
        try {
            val plan = pipeline.resolve(phase, segment, cell.topLeft, cell, current, index, arriving, leaving,
                previousKind = previousKind)
            return MotionTrackPlan().apply { copyFrom(plan) }
        } finally {
            pipeline.endMorph()
        }
    }
}
