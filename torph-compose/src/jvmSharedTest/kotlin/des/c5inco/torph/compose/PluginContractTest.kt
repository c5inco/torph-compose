package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import des.c5inco.torph.core.MorphDiffResult
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.MorphSegmenter
import des.c5inco.torph.core.PersistedSegment
import des.c5inco.torph.core.segmentMorph
import des.c5inco.torph.plugins.standard
import des.c5inco.torph.plugins.odometer
import org.junit.Test
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** The plugin contract's edges: scope lifetime, keyframe endpoints, keys, own state, springs and anchors. */
class PluginContractTest {
    private val duration = 400.milliseconds
    private val linear = MorphEase.Curve(MorphEasings.Linear)
    private val cell = Rect(10f, 20f, 30f, 60f)

    private fun text(id: Long, s: String, index: Int = 0) = MorphSegment(id.toString(), s, index)

    @Test
    fun aSpringLastsAsLongAsUpstreamsComputeDurationSays() {
        // Expected values come from upstream's computeDuration (lib/utils/spring.ts) at precision 0.001.
        assertEquals(995.milliseconds, MorphEase.Spring(stiffness = 320f, damping = 14f).settleDuration)
        assertEquals(1271.milliseconds, MorphEase.Spring().settleDuration)
        assertEquals(507.milliseconds, MorphEase.Spring(stiffness = 300f, damping = 30f).settleDuration)
        assertEquals(1521.milliseconds, MorphEase.Spring(stiffness = 100f, damping = 30f, mass = 2f).settleDuration, "overdamped")
    }

    @Test
    fun everyCallOnAScopeKeptPastItsHookThrows() {
        var kept: MotionTrackScope? = null
        var keptFrames: MorphKeyframes? = null
        val leaky = morphPlugin("leaky") {
            text {
                enter {
                    kept = this
                    keyframes { keptFrames = this; at(0f, alpha = 0f) }
                }
            }
        }
        resolve(listOf(leaky), MorphPhase.ENTER, text(1, "a"))
        val scope = assertNotNull(kept)
        val calls: List<Pair<String, () -> Unit>> = listOf(
            "delay" to { scope.delay = 10.milliseconds },
            "trackEase" to { scope.trackEase = linear },
            "trackDuration" to { scope.trackDuration = 10.milliseconds },
            "clip" to { scope.clip = true },
            "origin" to { scope.origin = TransformOrigin(0f, 0f) },
            "stagger" to { scope.stagger(0.1f) },
            "from" to { scope.from(alpha = 0f) },
            "to" to { scope.to(alpha = 0f) },
            "keyframes" to { scope.keyframes { } },
            "slide" to { scope.slide() },
            "discard" to { scope.discard() },
            "pass" to { scope.pass() },
            "at" to { assertNotNull(keptFrames).at(1f, alpha = 1f) },
        )
        for ((name, call) in calls) assertFailsWith<IllegalStateException>(name) { call() }
    }

    @Test
    fun aKeyframedPropertyMustEndAtRestOnEnterAndPersist() {
        val away = morphPlugin("away") {
            text {
                enter { keyframes { at(0f, offsetX = 4f); at(1f, offsetX = 20f) } }
                persist { keyframes { at(0f, rotation = 4f); at(1f, rotation = 1f) } }
                exit { keyframes { at(0f, alpha = 1f); at(1f, offsetX = 20f, alpha = 0f) } }
            }
        }
        assertFailsWith<IllegalArgumentException> { resolve(listOf(away), MorphPhase.ENTER, text(1, "a")) }
        assertFailsWith<IllegalArgumentException> { resolve(listOf(away), MorphPhase.PERSIST, text(1, "a")) }
        val exit = resolve(listOf(away), MorphPhase.EXIT, text(1, "a"))
        assertEquals(20f, exit.props[Prop.OFFSET_X].values[0], "an exit ends wherever it likes")

        val decorated = morphPlugin("decorated") { decorate { enter { keyframes { at(1f, scale = 2f) } } } }
        assertFailsWith<IllegalArgumentException> { resolve(listOf(standard(), decorated), MorphPhase.ENTER, text(1, "a")) }

        // Ending at rest, or leaving the last frame out, is fine.
        val fine = morphPlugin("fine") {
            text {
                enter {
                    keyframes { at(0f, scale = 0f); at(0.5f, scale = 2f) }
                    keyframes { at(0f, offsetY = 9f); at(1f, offsetY = 0f, alpha = 1f) }
                }
            }
        }
        val plan = resolve(listOf(fine), MorphPhase.ENTER, text(1, "a"))
        assertEquals(2, plan.props[Prop.SCALE].frameCount)
        assertEquals(2, plan.props[Prop.OFFSET_Y].frameCount)
    }

    @Test
    fun aKeyMakesBuiltPluginsEqualByNameAndKey() {
        fun pop(size: Float) = morphPlugin("pop", extends = standard(), key = size) { text { enter { from(scale = size) } } }
        assertEquals(pop(0.5f), pop(0.5f))
        assertEquals(pop(0.5f).hashCode(), pop(0.5f).hashCode())
        assertNotEquals(pop(0.5f), pop(0.2f))
        assertNotEquals(pop(0.5f), morphPlugin("other", key = 0.5f) {})
        assertNotEquals(morphPlugin("pop") {}, morphPlugin("pop") {}, "without a key, a plugin is equal only to itself")
    }

    @Test
    fun wheelOverridesThatCallOdometersHooksKeepTheDigitRoll() {
        val base = odometer().kinds.getValue(MorphKinds.WHEEL_UP)
        val pop = morphPlugin("pop-wheel", extends = odometer()) {
            kind(MorphKinds.WHEEL_UP) {
                enter { base.enter?.invoke(this); from(scale = 0.5f) }
                persist { base.persist?.invoke(this); from(scale = 1.2f) }
            }
        }
        val old = MorphSegment("d0", "3", 0, MorphKinds.WHEEL_UP)
        val new = MorphSegment("d0", "4", 0, MorphKinds.WHEEL_UP)
        val place = MorphSegment("d1", "2", 1, MorphKinds.WHEEL_UP)
        val diff = MorphDiffResult(listOf(PersistedSegment(old, new)), listOf(place), emptyList(), listOf(new, place), emptyMap(), emptyMap(), emptyMap())
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(pop), MorphPrepareContext("3", "42", diff, duration, linear), em = 20f)
        try {
            val roll = pipeline.resolve(MorphPhase.PERSIST, new, cell.topLeft, cell, cell.topLeft, 0, 1, 0, was = old.text)
            assertEquals(listOf("3", "4"), roll.strip?.glyphs, "a persisting digit still rolls")
            assertEquals(1.2f, roll.props[Prop.SCALE].value, "the override's own track applies")
            val arrival = pipeline.resolve(MorphPhase.ENTER, place, cell.topLeft, cell, cell.topLeft, 0, 1, 0)
            assertEquals(listOf("0", "1", "2"), arrival.strip?.glyphs, "a new place still turns from zero")
            assertEquals(0.5f, arrival.props[Prop.SCALE].value)
        } finally {
            pipeline.endMorph()
        }
    }

    @Test
    fun ownStateOnAPluginExtendingOdometerKeepsItsDigitRoll() {
        var seen: Any? = "unset"
        val stateful = morphPlugin("stateful", extends = odometer()) {
            prepare { "mine" }
            text { enter { seen = state; from(alpha = 0f) } }
        }
        val old = MorphSegment("d0", "3", 0, MorphKinds.WHEEL_UP)
        val new = MorphSegment("d0", "4", 0, MorphKinds.WHEEL_UP)
        val word = text(3, "a", 2)
        val diff = MorphDiffResult(listOf(PersistedSegment(old, new)), listOf(word), emptyList(), listOf(new, word), emptyMap(), emptyMap(), emptyMap())
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(stateful), MorphPrepareContext("3", "4 a", diff, duration, linear), em = 20f)
        try {
            val roll = pipeline.resolve(MorphPhase.PERSIST, new, cell.topLeft, cell, cell.topLeft, 0, 1, 0, was = old.text)
            assertEquals(listOf("3", "4"), roll.strip?.glyphs, "odometer's digit hook rolls persisting digits")
            pipeline.resolve(MorphPhase.ENTER, word, cell.topLeft, cell, cell.topLeft, 0, 1, 0)
            assertEquals("mine", seen, "the plugin's own hooks read its own state")
        } finally {
            pipeline.endMorph()
        }
    }

    @Test
    fun anchorsAddedOutOfOrderResolveToTheNearestNeighbour() {
        val anchors = AnchorDeltas()
        repeat(2) {
            // Persisting segments arrive in diff order, which need not be reading order on either side.
            anchors.clear()
            anchors.add(oldTextIndex = 10, newTextIndex = 0, deltaX = -30f, deltaY = 2f)
            anchors.add(oldTextIndex = 0, newTextIndex = 12, deltaX = 15f, deltaY = 3f)
            anchors.add(oldTextIndex = 5, newTextIndex = 6, deltaX = 4f, deltaY = 1f)
            assertEquals(Offset(4f, 1f), anchors.forEnter(7))
            assertEquals(Offset(15f, 3f), anchors.forEnter(13))
            assertEquals(Offset(-30f, 2f), anchors.forEnter(3))
            assertEquals(Offset(-4f, -1f), anchors.forExit(3))
            assertEquals(Offset(30f, -2f), anchors.forExit(7))
            assertEquals(Offset(30f, -2f), anchors.forExit(11), "nothing after it: the one before")
        }
        anchors.clear()
        assertEquals(Offset.Zero, anchors.forEnter(3))
        anchors.add(oldTextIndex = 2, newTextIndex = 2, deltaX = 1f, deltaY = 1f)
        assertEquals(Offset(1f, 1f), anchors.forEnter(0), "re-indexes after a clear")
    }

    @Test
    fun lettersReadTheWholeWordAndNeverSplitAGrapheme() {
        assertEquals(listOf("aمرحبا", " ", "b"), letters("aمرحبا b"), "a word with a joining letter anywhere stays whole")
        assertEquals(listOf("\uD83D\uDC69\u200D\uD83D\uDCBB", "x"), letters("\uD83D\uDC69\u200D\uD83D\uDCBBx"), "a ZWJ emoji stays one")
        assertEquals(listOf("e\u0301", "t", "é"), letters("e\u0301té"))
    }

    @Test
    fun aCriticallyDampedSpringSettlesLikeItsNeighbours() {
        // Upstream divides by zero at a damping ratio of exactly 1 and reports ~0 ms. The critical
        // solution, run through upstream's loop, gives these (and 924 ms at ratios 1 ± 5e-6 too).
        assertEquals(924.milliseconds, MorphEase.Spring(stiffness = 100f, damping = 20f).settleDuration)
        assertEquals(463.milliseconds, MorphEase.Spring(stiffness = 400f, damping = 40f).settleDuration)
    }

    @Test
    fun aSpringHoldsOnlyItsThreeParameters() {
        // Anything more makes a public class unstable for Compose and costs every new instance.
        val fields = MorphEase.Spring::class.java.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) }
        assertEquals(listOf("damping", "mass", "stiffness"), fields.map { it.name }.sorted())
    }

    @Test
    fun aKeyframesReceiverIsValidOnlyInsideItsOwnBlock() {
        val saving = morphPlugin("saving") {
            text {
                enter {
                    var saved: MorphKeyframes? = null
                    keyframes { saved = this; at(0f, scale = 0f) }
                    assertNotNull(saved).at(1f, scale = 2f)
                }
            }
        }
        assertFailsWith<IllegalStateException> { resolve(listOf(saving), MorphPhase.ENTER, text(1, "a")) }
        val nesting = morphPlugin("nesting") {
            text { enter { keyframes { at(0f, alpha = 0f); this@enter.keyframes { at(0f, scale = 0f) } } } }
        }
        assertFailsWith<IllegalStateException> { resolve(listOf(nesting), MorphPhase.ENTER, text(1, "a")) }
    }

    @Test
    fun aFinalKeyframeWithinRoundingOfRestEndsExactlyAtRest() {
        val close = morphPlugin("close") {
            text { enter { keyframes { at(0f, scale = 0f, rotation = 9f); at(1f, scale = 1f + 1e-7f, rotation = 3e-5f) } } }
        }
        val plan = resolve(listOf(close), MorphPhase.ENTER, text(1, "a"))
        assertEquals(1f, plan.props[Prop.SCALE].values[1])
        assertEquals(0f, plan.props[Prop.ROTATION].values[1])
        val far = morphPlugin("far") { text { enter { keyframes { at(0f, scale = 0f); at(1f, scale = 1.001f) } } } }
        assertFailsWith<IllegalArgumentException> { resolve(listOf(far), MorphPhase.ENTER, text(1, "a")) }
    }

    @Test
    fun aKeyedPluginIsEqualOnlyOnTheSameBase() {
        val a = morphPlugin("a") {}
        val b = morphPlugin("b") {}
        assertNotEquals(morphPlugin("x", extends = a, key = 1) {}, morphPlugin("x", extends = b, key = 1) {})
        assertNotEquals(morphPlugin("x", extends = standard(), key = 1) {}, morphPlugin("x", key = 1) {})
        assertEquals(morphPlugin("x", extends = standard(), key = 1) {}, morphPlugin("x", extends = standard(), key = 1) {})
        assertEquals(
            morphPlugin("x", extends = standard(), key = 1) {}.hashCode(),
            morphPlugin("x", extends = standard(), key = 1) {}.hashCode(),
        )
    }

    @Test
    fun chainedExtendsGivesEveryHookItsOwnLevelsState() {
        val seen = HashMap<String, Any?>()
        val middle = morphPlugin("middle", extends = odometer()) {
            prepare { "middle" }
            text { enter { seen["middle enter"] = state; from(alpha = 0f) } }
        }
        // State only in the middle: the child's own hooks read the middle's, as upstream's spread does.
        val child = morphPlugin("child", extends = middle) {
            text { exit { seen["child exit"] = state; to(alpha = 0f) } }
        }
        assertEquals(listOf("3", "4"), runChain(child))
        assertEquals("middle", seen["middle enter"])
        assertEquals("middle", seen["child exit"])

        // State at both levels: each level's hooks read their own.
        seen.clear()
        val own = morphPlugin("own", extends = middle) {
            prepare { "own" }
            text { exit { seen["own exit"] = state; to(alpha = 0f) } }
        }
        assertEquals(listOf("3", "4"), runChain(own))
        assertEquals("middle", seen["middle enter"])
        assertEquals("own", seen["own exit"])

        // A grandchild on top of both, without state of its own.
        seen.clear()
        val grandchild = morphPlugin("grandchild", extends = own) {
            text { persist { seen["grandchild persist"] = state } }
        }
        assertEquals(listOf("3", "4"), runChain(grandchild))
        assertEquals("middle", seen["middle enter"])
        assertEquals("own", seen["own exit"])
        assertEquals("own", seen["grandchild persist"])
    }

    /** Morphs "3 a" to "4 b" through [plugin]'s hooks; returns the glyphs odometer's digit roll declared. */
    private fun runChain(plugin: MorphPlugin): List<String>? {
        val old = MorphSegment("d0", "3", 0, MorphKinds.WHEEL_UP)
        val new = MorphSegment("d0", "4", 0, MorphKinds.WHEEL_UP)
        val gone = text(3, "a", 2)
        val word = text(4, "b", 2)
        val diff = MorphDiffResult(listOf(PersistedSegment(old, new)), listOf(word), listOf(gone), listOf(new, word), emptyMap(), emptyMap(), emptyMap())
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(plugin), MorphPrepareContext("3 a", "4 b", diff, duration, linear), em = 20f)
        try {
            pipeline.resolve(MorphPhase.ENTER, word, cell.topLeft, cell, cell.topLeft, 0, 1, 1)
            pipeline.resolve(MorphPhase.EXIT, gone, cell.topLeft, cell, cell.topLeft, 0, 1, 1)
            pipeline.resolve(MorphPhase.PERSIST, word, cell.topLeft, cell, cell.topLeft + Offset(5f, 0f), 0, 1, 1)
            return pipeline.resolve(MorphPhase.PERSIST, new, cell.topLeft, cell, cell.topLeft, 0, 1, 1, was = old.text).strip?.glyphs
        } finally {
            pipeline.endMorph()
        }
    }

    @Test
    fun springsJustEitherSideOfCriticalSettleAsUpstreamsOwnFormulasSay() {
        // Ratios 1 ± 1e-5 take upstream's under- and overdamped formulas, which give these in its own loop.
        val near = MorphEase.Spring(stiffness = 100f, damping = 20.0002f).settleDuration.inWholeMilliseconds
        val below = MorphEase.Spring(stiffness = 100f, damping = 19.9998f).settleDuration.inWholeMilliseconds
        assertEquals(924L, near)
        assertEquals(924L, below)
        assertEquals(near, MorphEase.Spring(stiffness = 100f, damping = 20f).settleDuration.inWholeMilliseconds)
    }

    @Test
    fun aTrackDurationSqueezesASpringIntoThatTime() {
        // As upstream turns a spring into a curve with a duration: wave's spring over 250 ms.
        val spring = MorphEase.Spring(stiffness = 320f, damping = 14f)
        val opts = MorphOptions(ease = spring, plugins = listOf(standard()))
        val default = spring.toFloatSpec(duration, 0.001f)
        val spec = resolveChannelSpec(null, 250.milliseconds, default, opts, 995.milliseconds, 0.001f)
        assertEquals(250_000_000L, spec.getDurationNanos(0f, 1f, 0f))
        // Upstream's springPosition at a quarter and half of its 995 ms settle time.
        assertEquals(1.16227f, spec.getValueFromNanos(62_500_000L, 0f, 1f, 0f), 0.0005f)
        assertEquals(0.99779f, spec.getValueFromNanos(125_000_000L, 0f, 1f, 0f), 0.0005f)
        assertEquals(1f, spec.getValueFromNanos(250_000_000L, 0f, 1f, 0f))
        // An explicit spring with a duration is squeezed too; a track with no duration keeps the live spring.
        assertEquals(100_000_000L, resolveChannelSpec(spring, 100.milliseconds, default, opts, 995.milliseconds, 0.001f).getDurationNanos(0f, 1f, 0f))
        assertTrue(resolveChannelSpec(null, UNSET_DURATION, default, opts, 995.milliseconds, 0.001f) === default)
    }

    @Test
    fun keptHooksReadTheBasesStateEvenWhenItsMapsAreRebuiltOnEveryRead() {
        val seen = ArrayList<Any?>()
        val fresh = object : MorphPlugin {
            override val name = "fresh"
            override fun prepare(context: MorphPrepareContext): Any = "base"
            // New lambdas on every read, as `get() = mapOf(...)` gives.
            override val animate: Map<String, MotionHooks>
                get() = mapOf(MorphKinds.TEXT to MotionHooks(enter = { seen += state; from(alpha = 0f) }))
        }
        val child = morphPlugin("child", extends = fresh) {
            prepare { "child" }
            text { exit { to(alpha = 0f) } }
        }
        resolve(listOf(child), MorphPhase.ENTER, text(1, "a"))
        assertEquals(listOf<Any?>("base"), seen)

        // The same function registered explicitly is the child's own hook, and reads the child's state.
        seen.clear()
        val shared: MotionHook = { seen += state; from(alpha = 0f) }
        val base = morphPlugin("base") { prepare { "base" }; text { enter(shared) } }
        val own = morphPlugin("own", extends = base) { prepare { "own" }; text { enter(shared) } }
        resolve(listOf(own), MorphPhase.ENTER, text(1, "a"))
        assertEquals(listOf<Any?>("own"), seen)
    }

    @Test
    fun odometerPersistsAndContinuesAnActiveRollWithoutBridgePairing() {
        val old = MorphSegment("d0", "8", 0, MorphKinds.WHEEL_UP)
        val new = MorphSegment("d0", "2", 0, MorphKinds.WHEEL_UP)
        val diff = MorphDiffResult(listOf(PersistedSegment(old, new)), emptyList(), emptyList(), listOf(new), emptyMap(), emptyMap(), emptyMap())
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(odometer()), MorphPrepareContext("8", "2", diff, duration, linear), em = 20f)
        try {
            val active = StripSnapshot(currentGlyph = "9", fraction = 0.4f, velocity = 3.5f, direction = 1)
            val plan = pipeline.resolve(
                MorphPhase.PERSIST, new, cell.topLeft, cell, cell.topLeft, 0, 0, 0,
                was = old.text, activeStrip = active,
            )
            val strip = assertNotNull(plan.strip)
            assertEquals(listOf("9", "0", "1", "2"), strip.glyphs)
            assertEquals(0.4f, strip.fromProgress)
            assertEquals(3.5f, strip.initialVelocity)
        } finally {
            pipeline.endMorph()
        }
    }

    @Test
    fun catalogueFactoriesWithDefaultOptionsReturnOneInstance() {
        assertTrue(des.c5inco.torph.plugins.wave() === des.c5inco.torph.plugins.wave())
        assertTrue(des.c5inco.torph.plugins.squash() === des.c5inco.torph.plugins.squash())
        assertTrue(des.c5inco.torph.plugins.typewriter() === des.c5inco.torph.plugins.typewriter())
        assertTrue(des.c5inco.torph.plugins.inflate() === des.c5inco.torph.plugins.inflate())
        assertEquals(des.c5inco.torph.plugins.wave(stagger = 0.2f), des.c5inco.torph.plugins.wave(stagger = 0.2f))
    }

    private fun letters(s: String): List<String> =
        segmentMorph(s, Locale.ROOT, MorphSegmenter, listOf(morphPlugin("letters") { letters = true })).map { it.text }.also { pieces ->
            assertTrue(pieces.joinToString("") == s, "the pieces cover the text: $pieces")
        }

    private fun resolve(plugins: List<MorphPlugin>, phase: MorphPhase, segment: MorphSegment): MotionTrackPlan {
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
        pipeline.beginMorph(plugins, MorphPrepareContext("", segment.text, diff, duration, linear), em = 20f)
        try {
            val plan = pipeline.resolve(phase, segment, cell.topLeft, cell, cell.topLeft, 0, 1, 1)
            return MotionTrackPlan().apply { copyFrom(plan) }
        } finally {
            pipeline.endMorph()
        }
    }
}
