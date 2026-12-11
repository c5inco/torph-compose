package des.c5inco.torph.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import des.c5inco.torph.core.SegmentKind
import des.c5inco.torph.core.Segmentation
import des.c5inco.torph.plugins.classic
import des.c5inco.torph.plugins.squash
import des.c5inco.torph.plugins.typewriter
import des.c5inco.torph.plugins.wave
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** The plugin contract through the real engine: interruption, line breaks, digits, delta and springs. */
@RunWith(AndroidJUnit4::class)
class PluginEngineContractTest {
    @get:Rule
    val rule = createComposeRule()

    private val style = TextStyle(fontSize = 24.sp)

    @Test
    fun aHopCarriesOnThroughAnInterruptionThatLeavesItsPlace() {
        // Two morphs side by side on one clock: the same hop, one of them interrupted by an update that
        // moves none of its letters. Single-line and short, so both draw paragraph fragments.
        var interrupted by mutableStateOf("Red Blue")
        var reference by mutableStateOf("Red Blue")
        lateinit var a: TextMorphState
        lateinit var b: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            Column {
                a = rememberTextMorphState()
                b = rememberTextMorphState()
                for ((text, state) in listOf(interrupted to a, reference to b)) {
                    TextMorph(
                        text = text, state = state, style = style, duration = 700.milliseconds,
                        sizeMode = MorphSizeMode.Snap, respectReducedMotion = false, plugins = listOf(squash()),
                    )
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        interrupted = "Blue Red"
        reference = "Blue Red"
        repeat(15) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertTrue("paragraph fragments", a.useParagraphFragments && b.useParagraphFragments)
            assertTrue("a letter is mid-hop", a.live.any { !it.exiting && !it.entering && it.x.isKeyframed })
        }
        interrupted = "Blue Red!"
        repeat(10) {
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle {
                assertTrue(a.useParagraphFragments)
                for (ls in a.live) {
                    if (ls.exiting || ls.segment.text == "!") continue
                    val twin = b.live.single { !it.exiting && it.segment.index == ls.segment.index }
                    val name = "'${ls.segment.text}' at ${ls.segment.index}, frame $it"
                    assertEquals("$name x", twin.x.value, ls.x.value, 0.5f)
                    assertEquals("$name y", twin.y.value, ls.y.value, 0.5f)
                    assertEquals("$name scaleX", twin.motion?.scaleX?.value ?: 1f, ls.motion?.scaleX?.value ?: 1f, 0.001f)
                    assertEquals("$name scaleY", twin.motion?.scaleY?.value ?: 1f, ls.motion?.scaleY?.value ?: 1f, 0.001f)
                    assertEquals("$name rotation", twin.motion?.rotation?.value ?: 0f, ls.motion?.rotation?.value ?: 0f, 0.01f)
                }
            }
        }
    }

    @Test
    fun theDefaultLookScalesLineBreaksFromHalfSizeAsItAlwaysHas() {
        var text by mutableStateOf("one")
        var scale by mutableStateOf(true)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text = text, state = state, style = style, scale = scale, respectReducedMotion = false)
        }
        rule.mainClock.advanceTimeByFrame()
        text = "one\ntwo"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val lineBreak = state.live.single { it.segment.kind == SegmentKind.NEWLINE }
            assertTrue("grows from half size: ${lineBreak.scale.value}", lineBreak.scale.active && lineBreak.scale.value < 1f)
        }
        text = "one"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val leaving = state.live.single { it.exiting && it.segment.kind == SegmentKind.NEWLINE }
            assertEquals("shrinks to half size", 0.5f, leaving.scale.target)
        }
        rule.mainClock.advanceTimeBy(2000)
        scale = false
        text = "one\nthree"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val lineBreak = state.live.single { it.segment.kind == SegmentKind.NEWLINE }
            assertFalse("without scale it only fades", lineBreak.scale.active)
            assertEquals(1f, lineBreak.scale.value)
        }
    }

    @Test
    fun aDigitHookThatDoesNotPairSeesItsFinalIndexAndCounts() {
        data class Seen(val text: String, val index: Int, val arriving: Int)
        val seen = ArrayList<Seen>()
        val fader = morphPlugin("digit-fader", extends = classic()) {
            kind(MorphKinds.DIGIT) { enter { seen += Seen(segment.text, index, arriving); from(alpha = 0f) } }
        }
        var text by mutableStateOf("1 a")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            TextMorph(text = text, style = style, segmentation = Segmentation.WORD, respectReducedMotion = false, plugins = listOf(fader))
        }
        rule.mainClock.advanceTimeByFrame()
        text = "2 b"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertEquals("its last run is the one that moves it: $seen", Seen("2", 0, 2), seen.last { it.text == "2" })
        }
    }

    @Test
    fun typewriterNeverTypesInALetterItIsDeleting() {
        var text by mutableStateOf("Hi")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text = text, state = state, style = style, respectReducedMotion = false, plugins = listOf(typewriter()))
        }
        rule.mainClock.advanceTimeByFrame()
        text = "Hi there"
        repeat(5) { rule.mainClock.advanceTimeByFrame() }
        val unseen = HashSet<Long>()
        val typed = HashSet<Long>()
        rule.runOnIdle {
            for (ls in state.live) if (ls.entering) (if (ls.alpha.value <= 0.001f) unseen else typed) += ls.id
            assertTrue("some letters typed and some not yet: typed $typed, unseen $unseen", unseen.isNotEmpty() && typed.isNotEmpty())
        }
        text = "Hi"
        repeat(40) {
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle {
                for (ls in state.live) {
                    assertFalse("'${ls.segment.text}' was never typed, so it is gone", ls.id in unseen)
                }
            }
        }
        rule.mainClock.advanceTimeBy(2000)
        rule.runOnIdle { assertEquals(state.segments.size, state.liveCount) }
    }

    @Test
    fun deltaIsTheStayingNeighboursMoveThroughTheEngine() {
        val deltas = HashMap<String, Offset>()
        val probe = morphPlugin("probe", extends = classic()) {
            text {
                enter { deltas[segment.text] = delta; from(alpha = 0f) }
                exit { deltas[segment.text] = delta; to(alpha = 0f) }
            }
        }
        var text by mutableStateOf("b c")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text, state = state, style = style, segmentation = Segmentation.WORD,
                sizeMode = MorphSizeMode.Snap, respectReducedMotion = false, plugins = listOf(probe),
            )
        }
        rule.mainClock.advanceTimeByFrame()
        fun restingB(): Float {
            rule.mainClock.advanceTimeBy(2000)
            var x = 0f
            rule.runOnIdle { x = state.live.single { it.segment.text == "b" }.x.value }
            return x
        }
        val before = restingB()
        text = "a b c"
        rule.mainClock.advanceTimeByFrame()
        val after = restingB()
        assertTrue("b moved right", after - before > 1f)
        // Entering "a" has no staying neighbour before it, so it takes b's: old place minus new.
        assertEquals(before - after, deltas.getValue("a").x, 0.5f)
        assertEquals(0f, deltas.getValue("a").y, 0f)

        text = "b c"
        rule.mainClock.advanceTimeByFrame()
        // Leaving "a" moves with b, the staying neighbour after it: new place minus old.
        assertEquals(before - after, deltas.getValue("a").x, 0.5f)
    }

    @Test
    fun hooksSeeASpringsSettleTimeAsTheirDuration() {
        var seen: Duration? = null
        val recorder = morphPlugin("recorder") { decorate { enter { seen = duration } } }
        var text by mutableStateOf("Hi")
        var ease by mutableStateOf<MorphEase?>(null)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            TextMorph(text = text, style = style, ease = ease, respectReducedMotion = false, plugins = listOf(wave(), recorder))
        }
        rule.mainClock.advanceTimeByFrame()
        text = "Ho"
        rule.mainClock.advanceTimeByFrame()
        // wave's spring (320, 14), as upstream's computeDuration finds it.
        rule.runOnIdle { assertEquals(995.milliseconds, seen) }
        ease = MorphEase.Curve()
        text = "Hey"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { assertEquals(400.milliseconds, seen) }
    }

    @Test
    fun lettersOnIcuKeepGraphemesAndShapingWordsWhole() {
        val letters = LetterSegmenter(IcuSegmenter())
        fun pieces(s: String) = letters.graphemes(s, Locale.ROOT).map { s.substring(it.first, it.last + 1) }
        assertEquals(listOf("e\u0301", "t", "e"), pieces("e\u0301te"))
        assertEquals(listOf("\uD83C\uDDEB\uD83C\uDDF7", "\uD83C\uDDE9\uD83C\uDDEA"), pieces("\uD83C\uDDEB\uD83C\uDDF7\uD83C\uDDE9\uD83C\uDDEA"))
        assertEquals(listOf("\uD83D\uDC69\u200D\uD83D\uDCBB", " ", "a"), pieces("\uD83D\uDC69\u200D\uD83D\uDCBB a"))
        assertEquals(listOf("aمرحبا", " ", "b"), pieces("aمرحبا b"))
        assertEquals(listOf("H", "i", " ", "नमस्ते"), pieces("Hi नमस्ते"))
    }
}
