package des.c5inco.torph.compose

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.plugins.OdometerTrend
import des.c5inco.torph.plugins.caseless
import des.c5inco.torph.plugins.classic
import des.c5inco.torph.plugins.fade
import des.c5inco.torph.plugins.groups
import des.c5inco.torph.plugins.numbers
import des.c5inco.torph.plugins.odometer
import des.c5inco.torph.plugins.typewriter
import des.c5inco.torph.plugins.words
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

class Phase4bEngineTest {
    @get:Rule
    val rule = createComposeRule()

    private val linear = MorphEase.Curve(MorphEasings.Linear)

    @Test
    fun squashMovesEachIntactRunAboutOnePivot() {
        var text by mutableStateOf("Red Green Blue")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(text, state = state, style = TextStyle(fontSize = 24.sp),
                duration = 700.milliseconds, respectReducedMotion = false,
                plugins = listOf(des.c5inco.torph.plugins.squash()))
        }
        rule.mainClock.advanceTimeByFrame()
        text = "Blue Red Green"
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle {
            for (range in listOf(0..3, 5..13)) {
                val letters = state.live.filter { !it.exiting && it.segment.index in range && it.segment.text != " " }
                assertEquals(if (range.first == 0) 4 else 8, letters.size)
                val first = letters.first()
                val pivot = first.x.value + first.width * first.motion!!.originX
                for (ls in letters) {
                    assertEquals(first.motion!!.rotation.value, ls.motion!!.rotation.value, 0.001f)
                    assertEquals(pivot, ls.x.value + ls.width * ls.motion!!.originX, 1f)
                }
            }
        }
    }

    @Test
    fun groupsScalesSixOrMoreReplacedBoxesAboutCombinedCentreAndSkipsFive() {
        var text by mutableStateOf("abcdef")
        lateinit var state: TextMorphState
        val decorationSawInRun = ArrayList<Boolean>()
        val observer = morphPlugin("in-run-observer") {
            decorate { enter { decorationSawInRun += inRun } }
        }
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                duration = 400.milliseconds,
                ease = linear,
                respectReducedMotion = false,
                plugins = listOf(groups(), fade(), observer),
            )
        }
        rule.mainClock.advanceTimeByFrame()

        // 6 letters replaced with 6 letters: both enter and exit runs are claimed by groups().
        text = "ghijkl"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val entering = state.live.filter { !it.exiting }
            val exiting = state.live.filter { it.exiting }
            assertEquals(6, entering.size)
            assertEquals(6, exiting.size)
            assertTrue("decorations see inRun = true on claimed run members", decorationSawInRun.isNotEmpty() && decorationSawInRun.all { it })
            // Outer boxes pivot towards the combined centre (leftmost has originX > 0.5, rightmost < 0.5).
            val leftEnter = entering.minBy { it.x.value }
            val rightEnter = entering.maxBy { it.x.value }
            assertTrue("leftmost member pivots right toward run centre", (leftEnter.motion?.originX ?: 0.5f) > 1f)
            assertTrue("rightmost member pivots left toward run centre", (rightEnter.motion?.originX ?: 0.5f) < 0f)
            assertEquals(0.8f, leftEnter.scale.value, 0.05f)
            assertTrue("exiting run members set removeOnFade", exiting.all { it.motion?.removeOnFade == true })
        }

        // Wait past 0.45 * 400ms = 180ms: exiting run members vanish once faded out.
        rule.mainClock.advanceTimeBy(200)
        rule.runOnIdle {
            assertTrue("exiting run removed once faded out", state.live.none { it.exiting })
        }
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()

        // 5 boxes replaced: below GROUP_MIN (6), so fade() handles them without run scaling.
        decorationSawInRun.clear()
        text = "12345"
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        decorationSawInRun.clear()
        text = "vwxyz"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val entering = state.live.filter { !it.exiting }
            assertEquals(5, entering.size)
            assertEquals(List(5) { false }, decorationSawInRun)
            assertEquals(1f, entering.first().scale.value, 0.01f)
        }
    }

    @Test
    fun groupsInterruptedMidMotionSettlesCleanlyAndResetsOriginOnLaterNonRunExit() {
        var text by mutableStateOf("abcdef")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                duration = 400.milliseconds,
                ease = linear,
                respectReducedMotion = false,
                plugins = listOf(classic()),
            )
        }
        rule.mainClock.advanceTimeByFrame()

        // Start a 6-box groups() replacement.
        text = "ghijkl"
        rule.mainClock.advanceTimeBy(80)
        rule.runOnIdle {
            assertTrue(state.live.any { !it.exiting && abs((it.motion?.originX ?: 0.5f) - 0.5f) > 0.2f })
        }

        val pivot = rule.runOnIdle { state.live.single { it.segment.text == "l" }.motion!!.originX }
        text = "ghijk"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val last = state.live.single { it.exiting && it.segment.text == "l" }
            assertTrue(last.scale.value < 1f)
            assertEquals(pivot, last.motion!!.originX, 0f)
        }
        rule.mainClock.advanceTimeBy(500)
        text = "mn"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val settled = state.live.single { it.exiting && it.segment.text == "g" }
            assertEquals(0.5f, settled.motion!!.originX, 0f)
        }
        rule.mainClock.advanceTimeBy(80)
        text = "op"
        rule.mainClock.advanceTimeBy(600)
        rule.runOnIdle {
            assertFalse(state.isAnimating)
            assertEquals("op", state.live.filter { !it.exiting }.sortedBy { it.segment.index }.joinToString("") { it.segment.text })
            assertTrue("no lingering exits after interruption", state.live.none { it.exiting })
        }
    }

    @Test
    fun wrappedWheelClaimsFiguresAheadOfCompetingNumbersCutter() {
        val wrappedWheel = morphPlugin("wrapped-wheel", extends = odometer()) {
            prepare { "custom-state" }
        }

        var text by mutableStateOf("$1,450")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                duration = 400.milliseconds,
                ease = linear,
                respectReducedMotion = false,
                plugins = listOf(wrappedWheel, numbers()),
            )
        }
        rule.mainClock.advanceTimeByFrame()

        // Shrinking figure ($1,450 -> $998): digits roll down, lost "1" place leaves DOWNWARD (+moverY).
        text = "$998"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val digit8 = state.live.single { !it.exiting && it.segment.text == "8" }
            assertEquals(MorphKinds.WHEEL_DOWN, digit8.morphSegment?.kind)
            assertEquals(listOf("0", "9", "8"), digit8.strip?.map { it.layoutInput.text.text })
            val lostOne = state.live.single { it.exiting && it.segment.text == "1" }
            assertTrue("lost place of shrinking figure leaves downward", (lostOne.motion?.slot?.moverY?.target ?: 0f) > 0f)
            val dollar = state.live.single { !it.exiting && it.segment.text == "$" }
            assertNull("odometer affixes are plain text (kind = null)", dollar.morphSegment?.kind)
        }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()

        // A disappearing figure sends all places in the same direction.
        text = ""
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val exitingDigits = state.live.filter { it.exiting && it.segment.text in setOf("9", "8") }
            assertEquals(3, exitingDigits.size)
            val targets = exitingDigits.map { it.motion!!.slot!!.moverY.target }
            assertTrue("all disappearing places leave in one direction: $targets", targets.all { it > 0f } || targets.all { it < 0f })
        }
    }

    @Test
    fun figureOwnerChangeMidMotionBetweenOdometerAndNumbersSettlesCleanly() {
        var text by mutableStateOf("100")
        var plugins by mutableStateOf<List<MorphPlugin>>(listOf(odometer(OdometerTrend.Up)))
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                duration = 400.milliseconds,
                ease = linear,
                respectReducedMotion = false,
                plugins = plugins,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        // Start rolling 100 -> 209 under odometer().
        text = "209"
        rule.mainClock.advanceTimeBy(120)
        rule.runOnIdle {
            assertTrue("odometer strip is mid-roll", state.live.any { !it.exiting && it.strip != null })
        }

        // Switch owner mid-roll from odometer() to numbers() + fade() while changing to "305".
        plugins = listOf(numbers(), fade())
        text = "305"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val entering3 = state.live.single { !it.exiting && it.segment.text == "3" }
            assertEquals(MorphKinds.DIGIT, entering3.morphSegment?.kind)
            assertNull("numbers() does not install an odometer strip", entering3.strip)
            assertNotNull("numbers() uses figure slot", entering3.motion?.slot)
            val leaving = state.live.filter { it.exiting }
            assertEquals(setOf("2", "9"), leaving.map { it.segment.text }.toSet())
            assertTrue(leaving.all { it.strip != null && !it.stripProgress.active && it.alpha.target == 0f })
        }

        // Switch back mid-motion to odometer() while changing to "408".
        rule.mainClock.advanceTimeBy(100)
        plugins = listOf(odometer(OdometerTrend.Up))
        text = "408"
        rule.mainClock.advanceTimeBy(600)
        rule.runOnIdle {
            assertFalse(state.isAnimating)
            assertEquals("408", state.live.filter { !it.exiting }.sortedBy { it.segment.index }.joinToString("") { it.segment.text })
            assertTrue("no active strips after settling", state.live.all { it.strip == null })
            assertTrue("no lingering exits", state.live.none { it.exiting })
        }
    }

    @Test
    fun wordsSwapsChangedWordsWholeAndCaselessPopsCaseChangesInPlace() {
        var text by mutableStateOf("Ship it Monday")
        var plugins by mutableStateOf<List<MorphPlugin>>(listOf(words(), classic()))
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                duration = 400.milliseconds,
                ease = linear,
                respectReducedMotion = false,
                plugins = plugins,
            )
        }
        rule.mainClock.advanceTimeByFrame()

        text = "Ship it Tuesday"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertTrue(state.live.any { it.exiting && it.segment.text == "Monday" })
            assertTrue(state.live.any { !it.exiting && it.segment.text == "Tuesday" })
            assertTrue(state.live.any { !it.exiting && it.segment.text == "Ship" })
        }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()

        // Switch to caseless(): "hello world" -> "Hello World" keeps every letter, updates layout text, pops scale/alpha.
        plugins = listOf(caseless())
        text = "hello world"
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()

        text = "Hello World"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertTrue("caseless exits nothing on case-only change", state.live.none { it.exiting })
            val capitalH = state.live.single { it.segment.text == "H" }
            val capitalW = state.live.single { it.segment.text == "W" }
            assertEquals("H", capitalH.layout.layoutInput.text.text.let { s ->
                if (capitalH.paragraphSlice != null) s.substring(capitalH.segment.index, capitalH.segment.end) else s
            })
            assertEquals("W", capitalW.layout.layoutInput.text.text.let { s ->
                if (capitalW.paragraphSlice != null) s.substring(capitalW.segment.index, capitalW.segment.end) else s
            })
            assertTrue("changed case pops from scale 0.7", capitalH.scale.value < 0.85f)
            assertTrue("changed case pops from alpha 0.4", capitalH.alpha.value < 0.6f)
        }
    }

    @Test
    fun transformingWholeCutLaysOutResultTextAndSkipsRediffWhenUnchanged() {
        var wholeCalls = 0
        val upperWhole = morphPlugin("upper-whole") {
            whole { value, ctx ->
                wholeCalls++
                val upper = value.uppercase()
                listOf(MorphSegment(id = ctx.id(upper), text = upper))
            }
            text {
                enter { from(alpha = 0f) }
                exit { to(alpha = 0f) }
            }
        }
        var text by mutableStateOf("hello")
        var fontSize by mutableStateOf(24.sp)
        var enabled by mutableStateOf(true)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = fontSize),
                duration = 400.milliseconds,
                ease = linear,
                respectReducedMotion = false,
                plugins = if (enabled) listOf(upperWhole) else null,
            )
        }
        rule.mainClock.advanceTimeByFrame()
        val callsAfterInitial = wholeCalls
        rule.runOnIdle {
            assertEquals("HELLO", state.layoutResult?.layoutInput?.text?.text)
        }

        // Changing only style (not text or segmentation) must NOT re-run diffMorph / whole().
        fontSize = 28.sp
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertEquals("whole() not re-invoked when raw input text is unchanged", callsAfterInitial, wholeCalls)
            assertEquals("HELLO", state.layoutResult?.layoutInput?.text?.text)
        }

        // Changing text lays out the transformed MorphDiffResult.text.
        text = "world"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertEquals("WORLD", state.layoutResult?.layoutInput?.text?.text)
        }
        enabled = false
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { assertEquals("world", state.layoutResult?.layoutInput?.text?.text) }
    }

    @Test
    fun maxSegmentsCapFallsBackToWholeWordsAndKeycapEmojiStaysIntact() {
        val longText = (1..80).joinToString(" ") { "word$it" }
        var text by mutableStateOf("1️⃣")
        var plugins by mutableStateOf<List<MorphPlugin>>(listOf(odometer()))
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 18.sp),
                duration = 300.milliseconds,
                ease = linear,
                respectReducedMotion = false,
                plugins = plugins,
            )
            state.options = state.options.copy(maxSegments = 200)
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertEquals("1️⃣ must stay a single segment under odometer()", 1, state.live.size)
            assertEquals("1️⃣", state.live.single().segment.text)
            assertNull("keycap emoji is not tagged as wheel", state.live.single().morphSegment?.kind)
        }

        // Switch to letters-enabled typewriter() on >200 chars: maxSegments=200 must keep words whole.
        plugins = listOf(typewriter())
        text = longText
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val active = state.live.filter { !it.exiting }
            assertTrue("segment count (${active.size}) capped below per-letter count (${longText.length})", active.size <= 200)
            assertTrue("words stay whole under cap", active.any { it.segment.text == "word1" })
        }

        plugins = listOf(numbers())
        text = "9".repeat(301)
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle { assertEquals(text, state.live.single { !it.exiting }.segment.text) }
    }

    @Test
    fun splitWordPreservesChildPositionsAndCompletesCleanly() {
        var text by mutableStateOf("hello world")
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                style = TextStyle(fontSize = 24.sp),
                duration = 400.milliseconds,
                ease = linear,
                respectReducedMotion = false,
                plugins = listOf(classic()),
            )
        }
        rule.mainClock.advanceTimeByFrame()

        // "world" starts whole; changing it to "worlds" splits "world" into letters and appends "s".
        val old = rule.runOnIdle { state.layoutResult!! }
        text = "hello worlds"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val activeTexts = state.live.filter { !it.exiting }.sortedBy { it.segment.index }.map { it.segment.text }
            assertEquals(listOf("hello", " ", "w", "o", "r", "l", "d", "s"), activeTexts)
            for (i in 6..10) {
                val child = state.live.single { !it.exiting && it.segment.index == i }
                assertEquals(old.getBoundingBox(i).left, child.x.value, 0.01f)
                assertEquals(old.firstBaseline, child.y.value + child.paragraphSlice!!.baseline, 0.01f)
            }
        }
        rule.mainClock.advanceTimeBy(500)
        rule.runOnIdle {
            assertFalse(state.isAnimating)
            assertNotEquals(0, state.liveCount)
        }
    }
}
