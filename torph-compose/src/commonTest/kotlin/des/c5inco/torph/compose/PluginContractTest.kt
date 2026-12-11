package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import des.c5inco.torph.core.DiffResult
import des.c5inco.torph.core.Segment
import des.c5inco.torph.core.SegmentKind
import des.c5inco.torph.core.SimpleSegmenter
import des.c5inco.torph.plugins.classic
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

    private fun text(id: Long, s: String, index: Int = 0) = Segment(id, s, index, SegmentKind.TEXT)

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
        assertFailsWith<IllegalArgumentException> { resolve(listOf(classic(), decorated), MorphPhase.ENTER, text(1, "a")) }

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
        fun pop(size: Float) = morphPlugin("pop", extends = classic(), key = size) { text { enter { from(scale = size) } } }
        assertEquals(pop(0.5f), pop(0.5f))
        assertEquals(pop(0.5f).hashCode(), pop(0.5f).hashCode())
        assertNotEquals(pop(0.5f), pop(0.2f))
        assertNotEquals(pop(0.5f), morphPlugin("other", key = 0.5f) {})
        assertNotEquals(morphPlugin("pop") {}, morphPlugin("pop") {}, "without a key, a plugin is equal only to itself")
    }

    @Test
    fun ownStateOnAPluginExtendingClassicKeepsClassicsDigitRoll() {
        var seen: Any? = "unset"
        val stateful = morphPlugin("stateful", extends = classic()) {
            prepare { "mine" }
            text { enter { seen = state; from(alpha = 0f) } }
        }
        val old = Segment(1, "3", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 1)
        val new = Segment(2, "4", 0, SegmentKind.DIGIT, place = 0, group = 0, roll = 1)
        val word = text(3, "a", 2)
        val diff = DiffResult(emptyList(), listOf(new, word), listOf(old), listOf(new, word), nextId = 4)
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(stateful), MorphPrepareContext("3", "4 a", diff, duration, linear), snapshotLookup = { null }, em = 20f)
        try {
            val pairs = HashMap<Long, Long>()
            pipeline.collectCandidatePairs(pairs, HashSet())
            assertEquals(mapOf(2L to 1L), pairs, "classic still pairs the digits")
            val roll = pipeline.resolvePrimary(MorphPhase.ENTER, new, cell.topLeft, cell, cell.topLeft, arriving = 1, leaving = 0)
            assertEquals(listOf("3", "4"), roll.strip?.glyphs, "classic's digit hook reads classic's state")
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

    private fun letters(s: String): List<String> =
        LetterSegmenter(SimpleSegmenter).graphemes(s, Locale.ROOT).map { s.substring(it.first, it.last + 1) }.also { pieces ->
            assertTrue(pieces.joinToString("") == s, "the pieces cover the text: $pieces")
        }

    private fun resolve(plugins: List<MorphPlugin>, phase: MorphPhase, segment: Segment): MotionTrackPlan {
        val pipeline = MotionPipeline()
        val diff = DiffResult(
            persist = if (phase == MorphPhase.PERSIST) listOf(segment to segment) else emptyList(),
            enter = if (phase == MorphPhase.ENTER) listOf(segment) else emptyList(),
            exit = if (phase == MorphPhase.EXIT) listOf(segment) else emptyList(),
            segments = if (phase == MorphPhase.EXIT) emptyList() else listOf(segment),
            nextId = segment.id + 1,
        )
        pipeline.beginMorph(plugins, MorphPrepareContext("", segment.text, diff, duration, linear), snapshotLookup = { null }, em = 20f)
        try {
            val plan = pipeline.resolve(phase, segment, cell.topLeft, cell, cell.topLeft, 0, 1, 1)
            return MotionTrackPlan().apply { copyFrom(plan) }
        } finally {
            pipeline.endMorph()
        }
    }
}
