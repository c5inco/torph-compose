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
import des.c5inco.torph.plugins.standard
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
                val letters = state.ensurePreparedLive().filter { !it.exiting && it.segment.index in range && it.segment.text != " " }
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

        text = "ghijkl"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val entering = state.ensurePreparedLive().filter { !it.exiting }
            val exiting = state.ensurePreparedLive().filter { it.exiting }
            assertEquals(6, entering.size)
            assertEquals(6, exiting.size)
            assertTrue("decorations see inRun = true on claimed run members", decorationSawInRun.isNotEmpty() && decorationSawInRun.all { it })
            val leftEnter = entering.minBy { it.x.value }
            val rightEnter = entering.maxBy { it.x.value }
            assertTrue("leftmost member pivots right toward run centre", (leftEnter.motion?.originX ?: 0.5f) > 1f)
            assertTrue("rightmost member pivots left toward run centre", (rightEnter.motion?.originX ?: 0.5f) < 0f)
            assertEquals(0.8f, leftEnter.scale.value, 0.05f)
            assertTrue("exiting run members set removeOnFade", exiting.all { it.motion?.removeOnFade == true })
        }

        rule.mainClock.advanceTimeBy(200)
        rule.runOnIdle {
            assertTrue("exiting run removed once faded out", state.ensurePreparedLive().none { it.exiting })
        }
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()

        decorationSawInRun.clear()
        text = "12345"
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        decorationSawInRun.clear()
        text = "vwxyz"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val entering = state.ensurePreparedLive().filter { !it.exiting }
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
                plugins = listOf(standard()),
            )
        }
        rule.mainClock.advanceTimeByFrame()

        text = "ghijkl"
        rule.mainClock.advanceTimeBy(80)
        rule.runOnIdle {
            assertTrue(state.ensurePreparedLive().any { !it.exiting && abs((it.motion?.originX ?: 0.5f) - 0.5f) > 0.2f })
        }

        val pivot = rule.runOnIdle { state.ensurePreparedLive().single { it.segment.text == "l" }.motion!!.originX }
        text = "ghijk"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val last = state.ensurePreparedLive().single { it.exiting && it.segment.text == "l" }
            assertTrue(last.scale.value < 1f)
            assertEquals(pivot, last.motion!!.originX, 0f)
        }
        rule.mainClock.advanceTimeBy(500)
        text = "mn"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val settled = state.ensurePreparedLive().single { it.exiting && it.segment.text == "g" }
            assertEquals(0.5f, settled.motion!!.originX, 0f)
        }
        rule.mainClock.advanceTimeBy(80)
        text = "op"
        rule.mainClock.advanceTimeBy(600)
        rule.runOnIdle {
            assertFalse(state.isAnimating)
            assertEquals("op", state.ensurePreparedLive().filter { !it.exiting }.sortedBy { it.segment.index }.joinToString("") { it.segment.text })
            assertTrue("no lingering exits after interruption", state.ensurePreparedLive().none { it.exiting })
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

        text = "$998"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val digit8 = state.ensurePreparedLive().single { !it.exiting && it.segment.text == "8" }
            assertEquals(MorphKinds.WHEEL_DOWN, digit8.segment.kind)
            assertEquals(listOf("0", "9", "8"), digit8.strip?.map { it.layoutInput.text.text })
            val lostOne = state.ensurePreparedLive().single { it.exiting && it.segment.text == "1" }
            assertTrue("lost place of shrinking figure leaves downward", (lostOne.motion?.slot?.moverY?.target ?: 0f) > 0f)
            val dollar = state.ensurePreparedLive().single { !it.exiting && it.segment.text == "$" }
            assertNull("odometer affixes are plain text (kind = null)", dollar.segment.kind)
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

        text = "209"
        rule.mainClock.advanceTimeBy(120)
        rule.runOnIdle {
            assertTrue("odometer strip is mid-roll", state.ensurePreparedLive().any { !it.exiting && it.strip != null })
        }

        plugins = listOf(numbers(), fade())
        text = "305"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val entering3 = state.ensurePreparedLive().single { !it.exiting && it.segment.text == "3" }
            assertEquals(MorphKinds.DIGIT, entering3.segment.kind)
            assertNull("numbers() does not install an odometer strip", entering3.strip)
            assertNotNull("numbers() uses figure slot", entering3.motion?.slot)
            val leaving = state.ensurePreparedLive().filter { it.exiting }
            assertEquals(setOf("2", "9"), leaving.map { it.segment.text }.toSet())
            assertTrue(leaving.all { it.strip != null && !it.stripProgress.active && it.alpha.target == 0f })
        }

        rule.mainClock.advanceTimeBy(100)
        plugins = listOf(odometer(OdometerTrend.Up))
        text = "408"
        rule.mainClock.advanceTimeBy(600)
        rule.runOnIdle {
            assertFalse(state.isAnimating)
            assertEquals("408", state.ensurePreparedLive().filter { !it.exiting }.sortedBy { it.segment.index }.joinToString("") { it.segment.text })
            assertTrue("no active strips after settling", state.ensurePreparedLive().all { it.strip == null })
            assertTrue("no lingering exits", state.ensurePreparedLive().none { it.exiting })
        }
    }

    @Test
    fun wordsSwapsChangedWordsWholeAndCaselessPopsCaseChangesInPlace() {
        var text by mutableStateOf("Ship it Monday")
        var plugins by mutableStateOf<List<MorphPlugin>>(listOf(words(), standard()))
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
            assertTrue(state.ensurePreparedLive().any { it.exiting && it.segment.text == "Monday" })
            assertTrue(state.ensurePreparedLive().any { !it.exiting && it.segment.text == "Tuesday" })
            assertTrue(state.ensurePreparedLive().any { !it.exiting && it.segment.text == "Ship" })
        }
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()

        plugins = listOf(caseless())
        text = "hello world"
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()

        text = "Hello World"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertTrue("caseless exits nothing on case-only change", state.ensurePreparedLive().none { it.exiting })
            val capitalH = state.ensurePreparedLive().single { it.segment.text == "H" }
            val capitalW = state.ensurePreparedLive().single { it.segment.text == "W" }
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
                plugins = if (enabled) listOf(upperWhole) else defaultPlugins,
            )
        }
        rule.mainClock.advanceTimeByFrame()
        val callsAfterInitial = wholeCalls
        rule.runOnIdle {
            assertEquals("HELLO", state.layoutResult?.layoutInput?.text?.text)
        }

        fontSize = 28.sp
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertEquals("whole() not re-invoked when raw input text is unchanged", callsAfterInitial, wholeCalls)
            assertEquals("HELLO", state.layoutResult?.layoutInput?.text?.text)
        }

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
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertEquals("1️⃣ must stay a single segment under odometer()", 1, state.ensurePreparedLive().size)
            assertEquals("1️⃣", state.ensurePreparedLive().single().segment.text)
            assertNull("keycap emoji is not tagged as wheel", state.ensurePreparedLive().single().segment.kind)
        }

        plugins = listOf(typewriter())
        text = longText
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val active = state.ensurePreparedLive().filter { !it.exiting }
            assertEquals(159, active.size)
            assertTrue("words stay whole under cap", active.any { it.segment.text == "word1" })
        }

        plugins = listOf(numbers())
        text = "9".repeat(301)
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            assertEquals(text, state.segments.single().text)
            assertEquals(1, state.liveCount)
            assertFalse(state.isAnimating)
        }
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
                plugins = listOf(standard()),
            )
        }
        rule.mainClock.advanceTimeByFrame()

        val old = rule.runOnIdle { state.layoutResult!! }
        text = "hello worlds"
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val activeTexts = state.ensurePreparedLive().filter { !it.exiting }.sortedBy { it.segment.index }.map { it.segment.text }
            assertEquals(listOf("hello", " ", "w", "o", "r", "l", "d", "s"), activeTexts)
            for (i in 6..10) {
                val child = state.ensurePreparedLive().single { !it.exiting && it.segment.index == i }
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
