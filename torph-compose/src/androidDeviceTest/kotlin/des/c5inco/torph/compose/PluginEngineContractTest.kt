package des.c5inco.torph.compose

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import des.c5inco.torph.core.Segmentation
import des.c5inco.torph.plugins.standard
import des.c5inco.torph.plugins.odometer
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

private const val FRAME_MS = 16L

@RunWith(AndroidJUnit4::class)
class PluginEngineContractTest {
    @get:Rule
    val rule = createComposeRule()

    private val style = TextStyle(fontSize = 24.sp)

    @Test
    fun aHopCarriesOnThroughAnInterruptionThatLeavesItsPlace() {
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
            assertTrue("a letter is mid-hop", a.ensurePreparedLive().any { !it.exiting && !it.entering && it.x.isKeyframed })
        }
        interrupted = "Blue Red!"
        repeat(10) {
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle {
                assertTrue(a.useParagraphFragments)
                for (ls in a.ensurePreparedLive()) {
                    if (ls.exiting || ls.segment.text == "!") continue
                    val twin = b.ensurePreparedLive().single { !it.exiting && it.segment.index == ls.segment.index }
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
    fun lineBreaksFadeWithoutScaling() {
        var text by mutableStateOf("one")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text = text, state = state, style = style, respectReducedMotion = false)
        }
        rule.mainClock.advanceTimeByFrame()
        text = "one\ntwo"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val lineBreak = state.ensurePreparedLive().single { it.segment.isNewline }
            assertTrue(lineBreak.alpha.active)
            assertFalse(lineBreak.scale.active)
        }
        text = "one"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val leaving = state.ensurePreparedLive().single { it.exiting && it.segment.isNewline }
            assertEquals(0f, leaving.alpha.target)
            assertEquals(1f, leaving.scale.target)
        }
    }

    @Test
    fun aDigitHookThatDoesNotPairRunsOnceWithItsFinalIndexAndCounts() {
        data class Seen(val text: String, val index: Int, val arriving: Int)
        val seen = ArrayList<Seen>()
        val palette = floatArrayOf(0f, 0.3f, 0.6f)
        val fader = morphPlugin("digit-fader", extends = standard()) {
            kind(MorphKinds.DIGIT) { enter { seen += Seen(segment.text, index, arriving); from(alpha = palette[index]) } }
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
            assertEquals("one run, with the final index and counts", listOf(Seen("2", 0, 2)), seen)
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
        val unseen = HashSet<String>()
        val typed = HashSet<String>()
        rule.runOnIdle {
            for (ls in state.ensurePreparedLive()) if (ls.entering) (if (ls.alpha.value <= 0.001f) unseen else typed) += ls.id
            assertTrue("some letters typed and some not yet: typed $typed, unseen $unseen", unseen.isNotEmpty() && typed.isNotEmpty())
        }
        text = "Hi"
        repeat(40) {
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle {
                for (ls in state.ensurePreparedLive()) {
                    assertFalse("'${ls.segment.text}' was never typed, so it is gone", ls.id in unseen)
                }
            }
        }
        rule.mainClock.advanceTimeBy(2000)
        rule.runOnIdle { assertEquals(state.segments.size, state.liveCount) }
    }

    @Test
    fun aPassOnOneWheelDigitLetsOdometerRollItWhileTheOtherDigitStaysCustom() {
        data class Seen(val text: String, val index: Int, val arriving: Int, val leaving: Int)
        val primary = ArrayList<Seen>()
        val decorated = ArrayList<Seen>()
        val picky = morphPlugin("picky") {
            animate(MorphKinds.WHEEL_UP) {
                persist {
                    if (segment.text == "3") pass() else { primary += Seen(segment.text, index, arriving, leaving); from(alpha = 0.5f) }
                }
            }
            decorate(MorphKinds.WHEEL_UP) { persist { decorated += Seen(segment.text, index, arriving, leaving) } }
        }
        var text by mutableStateOf("12")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text = text, state = state, style = style, respectReducedMotion = false, plugins = listOf(picky, odometer()))
        }
        rule.mainClock.advanceTimeByFrame()
        text = "34"
        repeat(2) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            assertTrue("3 rolls in a strip", state.ensurePreparedLive().single { !it.exiting && it.segment.text == "3" }.strip != null)
            assertEquals(null, state.ensurePreparedLive().single { !it.exiting && it.segment.text == "4" }.strip)
            assertEquals(listOf(Seen("4", 1, 0, 0)), primary)
            assertEquals(listOf(Seen("4", 1, 0, 0)), decorated.filter { it.text == "4" })
        }
    }

    @Test
    fun aPlanThatSetsNoOriginTurnsAboutTheCentre() {
        val turner = morphPlugin("turner", extends = standard()) {
            text {
                enter { origin = TransformOrigin(0f, 0f); from(alpha = 0f, rotation = 10f) }
                persist { from(rotation = 5f) }
            }
        }
        var text by mutableStateOf("x")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text, state = state, style = style, segmentation = Segmentation.WORD,
                sizeMode = MorphSizeMode.Snap, respectReducedMotion = false, plugins = listOf(turner),
            )
        }
        rule.mainClock.advanceTimeByFrame()
        text = "x a"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { assertEquals(0f, state.ensurePreparedLive().single { it.segment.text == "a" }.motion!!.originX) }
        rule.mainClock.advanceTimeBy(2000)
        text = "wide x a"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val m = state.ensurePreparedLive().single { it.segment.text == "a" }.motion!!
            assertTrue("the persist plan turns it", m.rotation.active)
            assertEquals(0.5f, m.originX)
            assertEquals(0.5f, m.originY)
        }
    }

    @Test
    fun aLeavingSegmentNotYetShownTakesNoStaggerSlotInAnyPlugin() {
        data class Seen(val text: String, val index: Int, val leaving: Int)
        val seen = ArrayList<Seen>()
        val staggered = morphPlugin("staggered") {
            letters = true
            text {
                enter { delay = stagger(0.3f, cap = 1f); from(alpha = 0f) }
                exit { seen += Seen(segment.text, index, leaving); delay = stagger(0.1f); to(alpha = 0f) }
            }
        }
        var text by mutableStateOf("a")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text = text, state = state, style = style, respectReducedMotion = false, plugins = listOf(staggered))
        }
        rule.mainClock.advanceTimeByFrame()
        text = "abcd"
        repeat(4) { rule.mainClock.advanceTimeByFrame() }
        rule.runOnIdle {
            val alpha = state.ensurePreparedLive().associate { it.segment.text to it.alpha.value }
            assertTrue("b shows, c and d not yet: $alpha", alpha.getValue("b") > 0.001f && alpha.getValue("c") == 0f && alpha.getValue("d") == 0f)
        }
        text = "a"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertEquals(listOf(Seen("b", 0, 1), Seen("c", -1, 1), Seen("d", -1, 1)), seen.sortedBy { it.text })
        }
    }

    @Test
    fun squashMovesLettersOnUpstreamsFramesThroughTheEngine() {
        var text by mutableStateOf("ab")
        lateinit var state: TextMorphState
        var em = 0f
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            em = with(androidx.compose.ui.platform.LocalDensity.current) { style.fontSize.toPx() }
            TextMorph(
                text = text, state = state, style = style, duration = 700.milliseconds,
                sizeMode = MorphSizeMode.Snap, respectReducedMotion = false, plugins = listOf(squash()),
            )
        }
        rule.mainClock.advanceTimeBy(1000)
        val oldX = HashMap<String, Float>()
        rule.runOnIdle { for (ls in state.ensurePreparedLive()) oldX[ls.segment.text] = ls.x.value }
        text = "xab"
        rule.mainClock.advanceTimeByFrame()
        val zero = rule.mainClock.currentTime + FRAME_MS
        val h = 0.6f * em
        val easeInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
        val easeOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
        val hop = floatArrayOf(0f, 0.12f, 0.3f, 0.48f, 0.64f, 0.76f, 0.87f, 1f)
        val drop = floatArrayOf(0f, 0.4f, 0.58f, 0.74f, 0.86f, 1f)
        var checked = 0
        repeat(70) { frame ->
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle {
                val elapsed = (rule.mainClock.currentTime - zero).toFloat()
                val a = state.ensurePreparedLive().single { it.segment.text == "a" }
                val x = state.ensurePreparedLive().single { it.segment.text == "x" }
                for ((ls, index) in listOf(a to 0, state.ensurePreparedLive().single { it.segment.text == "b" } to 1)) {
                    val local = elapsed - 21f * index
                    val dx = oldX.getValue(ls.segment.text) - ls.x.target
                    val p = if (local <= 0f) 0f else easeInOut.transform((local / 980f).coerceAtMost(1f))
                    val name = "'${ls.segment.text}' at ${elapsed}ms (frame $frame)"
                    assertEquals("$name x", ls.x.target + frames(hop, floatArrayOf(dx, dx, .75f * dx, .5f * dx, .15f * dx, 0f, 0f, 0f), p), ls.x.value, 0.05f)
                    assertEquals("$name y", ls.y.target + frames(hop, floatArrayOf(0f, 0f, -.7f * h, -h, -.5f * h, 0f, 0f, 0f), p), ls.y.value, 0.05f)
                    assertEquals("$name scaleX", frames(hop, floatArrayOf(1f, 1.5f, .75f, 1f, .75f, 1.5f, .9f, 1f), p), ls.motion?.scaleX?.value ?: 1f, 0.002f)
                }
                val q = easeOut.transform((elapsed / 1050f).coerceAtMost(1f))
                val dxEnter = oldX.getValue("a") - a.x.target
                val name = "'x' at ${elapsed}ms (frame $frame)"
                assertEquals("$name x", x.x.target + frames(floatArrayOf(0f, 0.4f, 1f), floatArrayOf(dxEnter, 0f, 0f), q), x.x.value, 0.05f)
                assertEquals("$name y", x.y.target + frames(drop, floatArrayOf(-1.2f * em, 0f, -.4f * h, 0f, -.1f * h, 0f), q), x.y.value, 0.05f)
                assertEquals("$name scaleX", frames(drop, floatArrayOf(.75f, 1.5f, .92f, 1.12f, 1f, 1f), q), x.motion?.scaleX?.value ?: 1f, 0.002f)
                assertEquals("$name alpha", frames(floatArrayOf(0f, 0.15f, 1f), floatArrayOf(0f, 1f, 1f), q), x.alpha.value, 0.002f)
                checked++
            }
        }
        assertEquals(70, checked)
    }

    @Test
    fun typewriterTypesAndBackspacesOnUpstreamsKeystrokesThroughTheEngine() {
        var text by mutableStateOf("Hi")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text = text, state = state, style = style, respectReducedMotion = false, plugins = listOf(typewriter()))
        }
        rule.mainClock.advanceTimeBy(1000)
        text = "Hi there"
        rule.mainClock.advanceTimeByFrame()
        sampleKeystrokes(state, zero = rule.mainClock.currentTime + FRAME_MS, frames = 25) { ls, local ->
            val alpha = if (local < 0f) 0f else frames(floatArrayOf(0f, 0.001f, 1f), floatArrayOf(0f, 1f, 1f), local / 45f)
            val caret = if (local < 0f) 0f else frames(floatArrayOf(0f, 0.001f, 0.999f, 1f), floatArrayOf(0f, 1f, 1f, 0f), local / 45f)
            alpha to caret
        }
        rule.mainClock.advanceTimeBy(1000)
        text = "Hi"
        rule.mainClock.advanceTimeByFrame()
        sampleKeystrokes(state, zero = rule.mainClock.currentTime + FRAME_MS, frames = 25, leaving = true) { _, local ->
            if (local < 0f) 1f to 0f
            else frames(floatArrayOf(0f, 0.999f, 1f), floatArrayOf(1f, 1f, 0f), local / 45f) to
                frames(floatArrayOf(0f, 0.999f, 1f), floatArrayOf(1f, 1f, 0f), local / 45f)
        }
    }

    private fun sampleKeystrokes(
        state: TextMorphState,
        zero: Long,
        frames: Int,
        leaving: Boolean = false,
        expected: (LiveSegment, Float) -> Pair<Float, Float>,
    ) {
        var checked = 0
        repeat(frames) { frame ->
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle {
                val letters = state.ensurePreparedLive().filter { it.segment.index >= 2 && it.exiting == leaving }.sortedBy { it.segment.index }
                if (letters.isEmpty()) return@runOnIdle
                val elapsed = (rule.mainClock.currentTime - zero).toFloat()
                for (ls in letters) {
                    val k = ls.segment.index - 2
                    val local = elapsed - 45f * (if (leaving) 5 - k else k)
                    val (alpha, caret) = expected(ls, local)
                    val name = "'${ls.segment.text}' ($k) at ${elapsed}ms (frame $frame)"
                    assertEquals("$name alpha", alpha, ls.alpha.value, 0.002f)
                    assertEquals("$name caret", caret, ls.motion?.caret?.value ?: 0f, 0.002f)
                }
                checked++
            }
        }
        assertTrue("sampled $checked frames", checked >= 10)
    }

    private fun frames(offsets: FloatArray, values: FloatArray, p: Float): Float {
        if (p <= offsets[0]) return values[0]
        for (i in 1 until offsets.size) {
            if (p <= offsets[i]) return values[i - 1] + (values[i] - values[i - 1]) * (p - offsets[i - 1]) / (offsets[i] - offsets[i - 1])
        }
        return values.last()
    }

    @Test
    fun deltaIsTheStayingNeighboursMoveThroughTheEngine() {
        val deltas = HashMap<String, Offset>()
        val probe = morphPlugin("probe", extends = standard()) {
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
            rule.runOnIdle { x = state.ensurePreparedLive().single { it.segment.text == "b" }.x.value }
            return x
        }
        val before = restingB()
        text = "a b c"
        rule.mainClock.advanceTimeByFrame()
        val after = restingB()
        assertTrue("b moved right", after - before > 1f)
        assertEquals(before - after, deltas.getValue("a").x, 0.5f)
        assertEquals(0f, deltas.getValue("a").y, 0f)

        text = "b c"
        rule.mainClock.advanceTimeByFrame()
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
        rule.runOnIdle { assertEquals(995.milliseconds, seen) }
        ease = MorphEase.Curve()
        text = "Hey"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { assertEquals(400.milliseconds, seen) }
    }

    @Test
    fun lettersOnIcuKeepGraphemesAndShapingWordsWhole() {
        val letterPlugin = morphPlugin("letters") { letters = true }
        val icu = IcuSegmenter()
        fun pieces(s: String) = des.c5inco.torph.core.segmentMorph(s, Locale.ROOT, icu, listOf(letterPlugin)).map { it.text }
        assertEquals(listOf("e\u0301", "t", "e"), pieces("e\u0301te"))
        val flags = "🇫🇷🇩🇪"
        assertEquals(icu.graphemes(flags, Locale.ROOT).map { flags.substring(it) }, pieces(flags))
        assertEquals(listOf("👩‍💻", " ", "a"), pieces("👩‍💻 a"))
        assertEquals(listOf("aمرحبا", " ", "b"), pieces("aمرحبا b"))
        assertEquals(listOf("H", "i", " ", "नमस्ते"), pieces("Hi नमस्ते"))
        assertEquals(listOf("ภาษา", "ไทย"), pieces("ภาษาไทย"))
    }

    @Test fun lettersNeverCutAfterJoinersOrBeforeExtenders() {
        val letters = morphPlugin("letters") { letters = true }
        val icu = IcuSegmenter()
        for (cluster in listOf("👩🏽‍💻", "a\u200Db", "✈️", "木\uDB40\uDD00", "x\u0301", "a\u20DD", "👍🏿")) {
            val text = "X${cluster}Y"
            val expected = listOf("X", cluster, "Y")
            assertEquals(expected, icu.graphemes(text, Locale.ROOT).map { text.substring(it) })
            assertEquals(expected, des.c5inco.torph.core.segmentMorph(text, Locale.ROOT, icu, listOf(letters)).map { it.text })
        }
    }

    @Test fun icuRepairPreservesLineBreaksControlsAndTrailingJoinerBoundaries() {
        val icu = IcuSegmenter()
        val letters = morphPlugin("letters") { letters = true }
        fun graphemes(s: String) = icu.graphemes(s, Locale.ROOT).map { s.substring(it) }
        fun words(s: String) = icu.words(s, Locale.ROOT).map { s.substring(it) }

        assertEquals(listOf("a", "\n", "\u0301", "b"), graphemes("a\n\u0301b"))
        assertEquals(listOf("a", "\r\n", "\u0301", "b"), graphemes("a\r\n\u0301b"))
        assertEquals(listOf("a", "\u2028", "\uFE0F", "b"), graphemes("a\u2028\uFE0Fb"))
        assertEquals(listOf("a", "\u0007", "\u0301", "b"), graphemes("a\u0007\u0301b"))
        assertTrue(
            "LF followed by combining mark must remain an exact newline segment",
            des.c5inco.torph.core.segmentMorph("a\n\u0301b", Locale.ROOT, icu, listOf(letters))
                .any { it.text == "\n" && it.id.startsWith("newline-") },
        )

        assertEquals(listOf("ب\u200D", " ", "و"), graphemes("ب\u200D و"))
        assertEquals(listOf("ب\u200D", " ", "و"), words("ب\u200D و"))
        assertEquals(listOf("f", "o", "o\u200D", "\n", "b", "a", "r"), graphemes("foo\u200D\nbar"))
        assertEquals(listOf("foo\u200D", "\n", "bar"), words("foo\u200D\nbar"))
        assertEquals(listOf("a\u200D", "\u00A0", "b"), graphemes("a\u200D\u00A0b"))
        assertEquals(listOf("a\u200D", "!", "b"), graphemes("a\u200D!b"))
        assertEquals(listOf("a\u200D", "1"), graphemes("a\u200D1"))
        assertTrue(
            "ZWJ before LF must preserve the newline segment in words()",
            des.c5inco.torph.core.segmentMorph("foo\u200D\nbar", Locale.ROOT, icu, emptyList())
                .any { it.text == "\n" && it.id.startsWith("newline-") },
        )
    }
}
