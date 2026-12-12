package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import des.c5inco.torph.core.Segmentation
import des.c5inco.torph.plugins.MaskSide
import des.c5inco.torph.plugins.classic
import des.c5inco.torph.plugins.mask
import des.c5inco.torph.plugins.numbers
import des.c5inco.torph.plugins.odometer
import des.c5inco.torph.plugins.slot
import des.c5inco.torph.plugins.typewriter
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class SlotEngineTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var state: TextMorphState

    private fun start(from: String, to: String, vararg plugins: MorphPlugin,
        style: TextStyle = TextStyle(fontSize = 32.sp), clip: MorphClip = MorphClip.lineBox(),
        segmentation: Segmentation = Segmentation.AUTO) {
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            state.style = style
            state.options = MorphOptions(plugins = plugins.toList(), duration = 640.milliseconds,
                segmentation = segmentation,
                ease = MorphEase.Curve(MorphEasings.Linear), clip = clip)
            change(from)
            change(to)
        }
        rule.mainClock.advanceTimeByFrame()
    }

    private fun change(value: String) {
        state.text = value
        state.measure(Constraints(), LayoutDirection.Ltr)
    }

    private fun digit(value: String) = state.live.single { it.segment.text == value }
    private fun glyphs(value: String) = digit(value).strip?.map { it.layoutInput.text.text }

    @Test fun losingWheelKeepsPreparedTextAndDecorations() {
        class Style(val alpha: Float, val rotation: Float)
        val wheel = morphPlugin("wheel", extends = odometer()) {
            prepare { Style(0.25f, 12f) }
            text { enter { from(alpha = (state as Style).alpha) } }
            decorate(MorphKinds.DIGIT) { enter { from(rotation = (state as Style).rotation) } }
        }
        start("a 1", "b 3%", numbers(), wheel)
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle {
            assertEquals(0.625f, digit("b").alpha.value, 0.001f)
            assertEquals(6f, digit("3").motion!!.rotation.value, 0.001f)
            assertEquals(-0.5f, movement("3"), 0.001f)
            assertEquals(0.5f, movement("%"), 0.001f)
            assertNull(glyphs("3"))
        }
    }

    @Test fun slottedWheelAlsoRespectsTheFixedExitCell() {
        start("1", "5", odometer())
        rule.mainClock.advanceTimeBy(240)
        rule.runOnIdle {
            val exit = morphPlugin("exit") {
                kind(MorphKinds.DIGIT) { exit { clip = true; to(offsetY = -cell.height) } }
            }
            state.options = state.options.copy(plugins = listOf(exit))
            change("")
        }
        repeat(2) {
            rule.mainClock.advanceTimeBy(160)
            rule.runOnIdle {
                assertNotNull(digit("5").motion?.slot)
                assertNotNull(glyphs("5"))
                val image = pixels()
                assertTrue(image.any { it != 0 })
                assertTrue((0 until 768 * 80).all { image[it] == 0 })
            }
        }
    }

    @Test fun outerOffsetAloneKeepsItsDeclaredWindow() {
        val plugin = morphPlugin("offset") {
            classify { "badge" }
            kind("badge") { slot = SlotInk.Hard; enter { from(offsetY = lineClear) } }
        }
        start("a", "b", plugin)
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle { assertSame(SlotMask.Hard, digit("b").motion?.slot?.mask) }
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle { assertNull(digit("b").motion?.slot) }
    }

    @Test fun alphaOnlyExitInstallsWindowOnAnUnslottedWheel() {
        val plugin = morphPlugin("reuse", extends = odometer()) {
            kind(MorphKinds.DIGIT) { slot = null }
        }
        start("1", "5", plugin)
        rule.mainClock.advanceTimeBy(240)
        rule.runOnIdle {
            assertNull(digit("5").motion?.slot)
            val exit = morphPlugin("exit") {
                kind(MorphKinds.DIGIT) { slot = SlotInk.Figures; exit { to(alpha = 0f) } }
            }
            state.options = state.options.copy(plugins = listOf(exit))
            change("")
        }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle {
            assertEquals(1.5f, digit("5").stripProgress.value, 0.001f)
            assertEquals(SlotInk.Figures, digit("5").motion?.slot?.ink)
        }
    }

    @Test fun rejectedWheelFadesInWithoutDuplicatingItsPredecessor() {
        val wheel = object : MorphPlugin by odometer() {
            override fun pairedEntries(state: Any?) = emptyMap<Long, Long>()
        }
        start("1", "5", wheel)
        rule.runOnIdle {
            assertTrue(digit("1").exiting)
            assertEquals(0f, digit("5").alpha.value, 0.001f)
        }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle { assertEquals(0.5f, digit("5").alpha.value, 0.001f) }
    }

    @Test fun slotDiscardsAnArrivalStillHiddenBehindMasksDelay() {
        start("a", "b", mask())
        rule.mainClock.advanceTimeBy(80)
        rule.runOnIdle {
            assertTrue(digit("b").motion!!.slot!!.moverY.isDelayed)
            state.options = state.options.copy(plugins = listOf(slot()))
            change("c")
            assertFalse(state.live.any { it.segment.text == "b" })
        }
    }

    @Test fun extendedWheelFirstOwnsTheFigure() = wheelFigure(morphPlugin("wheel", extends = odometer()) {}, numbers())
    @Test fun wheelAffixDoesNotEnterThroughMasksTextSlot() = wheelFigure(odometer(), mask())

    private fun wheelFigure(first: MorphPlugin, second: MorphPlugin) {
        start("1", "3%", first, second)
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle {
            assertEquals(listOf("1", "2", "3"), glyphs("3"))
            assertNull(digit("%").motion?.slot)
            assertEquals(0.5f, digit("%").alpha.value, 0.001f)
        }
    }

    @Test fun numbersBeforeExtendedWheelSlidesTheWholeFigure() {
        start("1", "3%", numbers(), morphPlugin("wheel", extends = odometer()) {})
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle {
            assertNull(glyphs("3"))
            assertEquals(-0.5f, movement("3"), 0.001f)
            assertEquals(0.5f, movement("%"), 0.001f)
        }
    }

    @Test fun laterSlotDoesNotClipTypewritersCaret() {
        start("a", "b", typewriter(160.milliseconds), slot())
        rule.runOnIdle {
            val a = digit("a")
            val x = 128 + (a.x.value + a.width).toInt() + 2
            val y = 80 + (a.y.value + a.height / 2).toInt()
            assertTrue(pixels()[768 * y + x] != 0)
        }
    }

    @Test fun maskKeepsFiguresAndWordsInSeparateWindows() {
        start("z", "Åÿ 2", mask(), clip = MorphClip.Default, style = TextStyle(fontSize = 32.sp, lineHeight = 20.sp))
        rule.runOnIdle {
            val word = digit("Åÿ").motion!!.slot!!
            val figure = digit("2").motion!!.slot!!
            assertNotSame(word.mask, figure.mask)
            assertTrue(word.moverY.value > -figure.moverY.value)
            state.options = state.options.copy(plugins = listOf(numbers()))
            change("3")
            assertSame(figure.mask, digit("3").motion!!.slot!!.mask)
        }
    }

    @Test fun oldWordKeepsItsOwnInkOnFontShrink() {
        start("z", "Åÿ", mask(), clip = MorphClip.Default, style = TextStyle(fontSize = 32.sp, lineHeight = 20.sp),
            segmentation = Segmentation.WORD)
        rule.mainClock.advanceTimeBy(960)
        rule.runOnIdle {
            state.style = TextStyle(fontSize = 12.sp)
            change("b")
            val old = digit("Åÿ")
            val masked = pixels()
            old.motion = null
            val bare = pixels()
            assertTrue(bare.any { it != 0 })
            assertTrue(bare.indices.all { kotlin.math.abs((bare[it] ushr 24) - (masked[it] ushr 24)) <= 1 })
        }
    }

    @Test fun defaultExitStaysInsideItsCellAcrossMoverCompletion() {
        start("1", "2", numbers())
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle { state.options = state.options.copy(plugins = null); change("") }
        for (elapsed in listOf(16L, 288L, 16L, 16L)) {
            rule.mainClock.advanceTimeBy(elapsed)
            rule.runOnIdle {
                val image = pixels()
                assertTrue(image.any { it != 0 })
                assertTrue((0 until 768 * 80).all { image[it] == 0 })
                assertNotNull(digit("2").motion?.slot)
            }
        }
    }

    @Test fun rotationDoesNotCreateMoverChannels() {
        start("a", "b", morphPlugin("rotate") { text { enter { from(rotation = 90f) } } })
        rule.runOnIdle {
            val word = digit("b")
            assertNotNull(word.motion)
            assertNull(word.channelOrNull(Prop.MOVER_X))
            assertNull(word.channelOrNull(Prop.MOVER_Y))
        }
    }

    @Test fun textOnlyClassicSkipsInkAndFigureMorphsReuseIt() {
        start("a", "b", classic(), clip = MorphClip.Default)
        rule.runOnIdle {
            assertTrue(state.slotMasks.isEmpty())
            change("1")
            val first = digit("1").motion!!.slot!!.mask
            change("2")
            assertSame(first, digit("2").motion!!.slot!!.mask)
        }
    }

    @Test fun customExitCanRemoveAtFadeEndWithoutASlot() {
        start("a", "b", morphPlugin("short") {
            text { exit {
                to(offsetX = 100f)
                to(alpha = 0f, duration = 160.milliseconds)
                removeOnFade = true
            } }
        })
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle { assertFalse(state.live.any { it.exiting }) }
    }

    @Test fun wheelFirstRollsAndFadesAffixes() {
        start("1", "3%", odometer(), classic())
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle {
            assertEquals(listOf("1", "2", "3"), glyphs("3"))
            assertEquals(0.5f, digit("%").alpha.value, 0.001f)
            assertNull(digit("%").motion?.slot)
        }
    }

    @Test fun classicFirstSlidesTheWholeFigureAndRetargetsMidSlide() {
        start("1", "3%", classic(), odometer())
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle {
            assertNull(glyphs("3"))
            assertEquals(-0.75f, movement("3"), 0.001f)
            assertEquals(0.75f, movement("%"), 0.001f)
            change("4%")
        }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle {
            assertEquals(-0.3125f, movement("3"), 0.001f)
            assertEquals(0.5f, movement("%"), 0.001f)
        }
    }

    @Test fun pairedReplacementKeepsTheFadingPlacesAlpha() {
        start("1", "35", odometer())
        rule.mainClock.advanceTimeBy(80)
        rule.runOnIdle {
            change("45")
            assertEquals(0.25f, digit("4").alpha.value, 0.001f)
        }
    }

    @Test fun disappearingWheelExitsFromTheVisibleFraction() {
        start("1", "5", odometer())
        rule.mainClock.advanceTimeBy(240)
        rule.runOnIdle { change("") }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle {
            assertEquals(listOf("1", "2", "3", "4", "5"), glyphs("5"))
            assertEquals(1.5f, digit("5").stripProgress.value, 0.001f)
            assertEquals(0.5f, digit("5").alpha.value, 0.001f)
            assertEquals(-0.5f, movement("5"), 0.001f)
        }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle { assertTrue(state.live.isEmpty()) }
    }

    @Test fun reusedWheelExitsWithOnlyTheVisibleStripInsideTheCell() {
        val wheel = odometer()
        val hooks = wheel.kinds.getValue(MorphKinds.DIGIT)
        val reuse = morphPlugin("reuse") {
            prepare { wheel.prepare(it) }
            kind(MorphKinds.DIGIT) { enter(hooks.enter!!); exit(hooks.exit!!) }
        }
        start("1", "5", reuse)
        rule.mainClock.advanceTimeBy(240)
        rule.runOnIdle { change("") }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle {
            val leaving = digit("5")
            assertNotNull(leaving.strip)
            assertEquals(1.5f, leaving.stripProgress.value, 0.001f)
            val image = pixels()
            assertTrue(image.any { it != 0 })
            assertTrue((0 until 768 * 80).all { image[it] == 0 })
        }
    }

    @Test fun competingEntriesCannotBothDrawOneExit() = competingEntries(true)
    @Test fun unadvertisedEntryCannotDrawAnotherEntriesExit() = competingEntries(false)

    private fun competingEntries(advertiseBoth: Boolean) {
        val counts = mutableListOf<Pair<Int, Int>>()
        val competing = object : MorphPlugin by classic() {
            private var exit = 0L
            override fun prepare(context: MorphPrepareContext): Any {
                exit = context.diff.exit.single().id
                return context.diff.enter.take(if (advertiseBoth) 2 else 1).map { it.id }
            }
            override fun pairedEntries(state: Any?) = (state as List<*>).associate { it as Long to exit }
            override val animate = mapOf(MorphKinds.DIGIT to MotionHooks(enter = StripHook {
                strip(listOf("1", segment.text), 1, fromX = -80f, claimedExitId = exit)
            }))
            override val decorate = mapOf("*" to MotionHooks(enter = { counts += arriving to leaving }))
        }
        start("1", "34", competing)
        rule.runOnIdle {
            assertEquals(listOf("1", "3"), glyphs("3"))
            assertNull(glyphs("4"))
            assertEquals(digit("4").cell.left, digit("4").x.value, 1f)
            assertEquals(listOf(1 to 0, 1 to 0), counts)
        }
    }

    @Test fun alternatePairWinsAfterPassWithoutReclassifying() = alternatePair(passFirst = true)
    @Test fun alternatePairWinsDuringProbe() = alternatePair(passFirst = false)

    private fun alternatePair(passFirst: Boolean) {
        val calls = mutableListOf<String>()
        val counts = mutableListOf<Pair<Int, Int>>()
        val other = object : MorphPlugin {
            override val name = "other"
            override val classify: (des.c5inco.torph.core.Segment) -> String? = { calls += it.text; null }
            override fun prepare(context: MorphPrepareContext) = context.diff.enter.first().id to context.diff.exit.last().id
            override fun pairedEntries(state: Any?) = (state as Pair<*, *>).let { mapOf(it.first as Long to it.second as Long) }
            override val animate = if (passFirst) mapOf(MorphKinds.DIGIT to MotionHooks(enter = { pass() })) else emptyMap()
            override val decorate = mapOf("*" to MotionHooks(enter = { counts += arriving to leaving }))
        }
        start("12", "34", other, odometer())
        rule.runOnIdle {
            assertEquals(listOf("1", "2", "3"), glyphs("3"))
            assertEquals(listOf("2", "3", "4"), glyphs("4"))
            assertEquals(listOf(0 to 0, 0 to 0), counts)
            assertEquals(1, calls.count { it == "3" })
        }
    }

    private fun pixels(): IntArray {
        val bitmap = ImageBitmap(768, 384)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(768f, 384f)) {
            translate(128f, 80f) { state.drawLiveSegments(this) }
        }
        return IntArray(768 * 384).also { bitmap.readPixels(it) }
    }

    @Test fun leftExitStaysOutsideWindow() = sideways(MaskSide.Left, -1)
    @Test fun rightExitStaysOutsideWindow() = sideways(MaskSide.Right, 1)

    private fun sideways(side: MaskSide, sign: Int) {
        val long = morphPlugin("long") { decorate("*") { exit { to(scale = 0.75f, duration = 640.milliseconds) } } }
        start("window", "", mask(side), long, segmentation = Segmentation.WORD)
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle {
            val word = digit("window")
            val em = with(word.layout.layoutInput.density) { 32.sp.toPx() }
            assertEquals(-sign * (word.cell.width + 0.2f * em), word.motion!!.slot!!.moverX.value, 0.01f)
            assertTrue(pixels().all { it == 0 })
        }
    }

    @Test fun carriedSlotRebasesFromFragmentToSecondLine() {
        start("1", "2", numbers(), style = TextStyle(fontSize = 32.sp, lineHeight = 20.sp))
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle {
            val two = digit("2")
            assertNotNull(two.paragraphSlice)
            state.options = state.options.copy(plugins = null)
            change("x\n2")
            assertSame(two, digit("2"))
            assertNull(two.paragraphSlice)
            val full = state.layoutResult!!
            val baseline = full.getLineBaseline(1) - full.getLineTop(1)
            assertEquals(two.layout.firstBaseline - baseline, two.motion!!.slot!!.slotTop, 0.001f)
            val width = full.getLineRight(1) - full.getLineLeft(1)
            assertEquals((two.layout.size.width - width) / 2, two.motion!!.slot!!.slotLeft, 0.001f)
        }
    }

    @Test fun carriedSlotUsesTheRebasedParagraphFont() {
        start("1", "2", numbers(), clip = MorphClip.Default)
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle {
            val two = digit("2")
            val before = two.motion!!.slot!!.mask.band(two.cell.height)
            state.options = state.options.copy(plugins = null)
            state.style = TextStyle(fontSize = 64.sp)
            change("x2")
            assertSame(two, digit("2"))
            assertEquals(64.sp, two.layout.layoutInput.style.fontSize)
            assertEquals(before * 2, two.motion!!.slot!!.mask.band(two.cell.height), 0.001f)
        }
    }

    @Test fun persistingSlotRefreshesItsInkForTheNewFontSize() {
        start("x\n1", "x\n2", numbers(), clip = MorphClip.Default)
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle {
            val two = digit("2")
            val before = two.motion!!.slot!!.mask.band(two.cell.height)
            state.style = TextStyle(fontSize = 64.sp)
            change("x\n2%")
            assertSame(two, digit("2"))
            assertEquals(digit("x").layout.layoutInput.style.fontSize, two.layout.layoutInput.style.fontSize)
            assertEquals(before, two.motion!!.slot!!.mask.band(two.cell.height), 0.001f)
        }
    }

    @Test fun tightSecondLineKeepsItsInk() = checkInk("x\nÅÿ", "x\nB", false)
    @Test fun bidiFragmentKeepsItsInk() = checkInk("א Åÿ", "א B", true)

    private fun checkInk(from: String, to: String, fragments: Boolean) {
        start(from, to, mask(), style = TextStyle(fontSize = 32.sp, lineHeight = 20.sp), clip = MorphClip.Default)
        rule.runOnIdle {
            val word = digit("Åÿ")
            assertEquals(fragments, word.paragraphSlice != null)
            val masked = pixels()
            word.motion = null
            val bare = pixels()
            assertTrue(bare.any { it != 0 })
            // Compositing through saveLayer can round alpha by one level.
            val difference = bare.indices.maxOf { kotlin.math.abs((bare[it] ushr 24) - (masked[it] ushr 24)) }
            assertTrue("maximum alpha difference $difference", difference <= 1)
        }
    }

    @Test fun defaultExitDoesNotRebuildTwoMasksEveryFrame() {
        start("1", "2", numbers(), clip = MorphClip.Default)
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle { state.options = state.options.copy(plugins = null); change("") }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle {
            val two = digit("2")
            assertNotNull(two.clip)
            assertNotNull(two.motion?.slot)
            val scope = CanvasDrawScope()
            val canvas = Canvas(ImageBitmap(256, 256))
            val density = Density(1f)
            fun draw() = scope.draw(density, LayoutDirection.Ltr, canvas, Size(256f, 256f)) { state.drawLiveSegments(this) }
            repeat(10) { draw() }
            val cached = checkNotNull(two.softClip)
            val inner = checkNotNull(two.motion!!.slot!!.softClip)
            repeat(10) { draw() }
            assertSame(cached, two.softClip)
            assertSame(inner, two.motion!!.slot!!.softClip)
        }
    }
    private fun movement(value: String): Float = digit(value).let { it.motion!!.slot!!.moverY.value / it.cell.height }

    @Test fun numbersFadeOverAQuarterAndLeaveAfterFortyFivePercent() {
        start("1", "2%", numbers())
        rule.mainClock.advanceTimeBy(80)
        rule.runOnIdle {
            assertEquals(-0.875f, movement("2"), 0.001f)
            assertEquals(0.875f, movement("%"), 0.001f)
            assertEquals(0.5f, digit("2").alpha.value, 0.001f)
            assertEquals(1f - 80f / 288, digit("1").alpha.value, 0.001f)
            change("3%")
            assertEquals(-0.875f, movement("2"), 0.001f)
        }
        rule.mainClock.advanceTimeBy(80)
        rule.runOnIdle {
            assertEquals(-0.640625f, movement("2"), 0.001f)
            assertEquals(0.75f, movement("%"), 0.001f)
            assertEquals(1f, digit("%").alpha.value, 0.001f)
        }
        rule.mainClock.advanceTimeBy(208)
        rule.runOnIdle { assertFalse(state.live.any { it.exiting }) }
    }

    @Test fun maskHoldsForAQuarterThenReversesFromItsCurrentPosition() {
        start("a", "b", mask())
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle {
            assertEquals(0.75f, movement("b"), 0.001f)
            assertEquals(0f, digit("b").y.value, 0.001f)
            change("c")
            assertEquals(0.75f, movement("b"), 0.001f)
        }
        rule.mainClock.advanceTimeBy(128)
        // Half of 640 * .25 * 1.6, cubic-bezier(.4, 0, .7, .6).
        rule.runOnIdle {
            assertEquals(0.75f - 1.75f * 0.305046f, movement("b"), 0.005f)
            assertEquals(1f, movement("c"), 0.001f)
        }
    }

    @Test fun slotRollsThroughOneFixedWindowEvenWhenInterrupted() {
        start("a", "b", slot())
        // A crossfade of the previous paragraph would leave a stationary copy over the rolling word.
        rule.runOnIdle { assertNull(state.handoffSource) }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle {
            assertEquals(-0.25f, movement("a"), 0.001f)
            assertEquals(0.75f, movement("b"), 0.001f)
            change("c")
        }
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle {
            assertEquals(-0.125f, movement("b"), 0.001f)
            assertEquals(0.5f, movement("c"), 0.001f)
        }
    }

    @Test fun odometerContinuesTheVisibleFractionAndTurnsNewPlacesFromZero() {
        start("1", "35", odometer())
        rule.mainClock.advanceTimeBy(240)
        rule.runOnIdle {
            assertEquals(1.125f, digit("3").stripProgress.value, 0.001f)
            assertEquals(0.75f, digit("3").alpha.value, 0.001f)
            assertEquals(1.5f, digit("5").stripProgress.value, 0.001f)
            change("39")
            assertEquals("2", digit("9").strip!!.first().layoutInput.text.text)
            assertEquals(0.5f, digit("9").stripProgress.value, 0.001f)
        }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle { assertEquals(2.125f, digit("9").stripProgress.value, 0.001f) }
    }

    @Test fun winningStripClaimsItsOwnPairDespiteALaterAdvertisement() {
        val other = object : MorphPlugin {
            override val name = "other"
            override fun prepare(context: MorphPrepareContext) = context.diff.enter.first().id to context.diff.exit.last().id
            override fun pairedEntries(state: Any?): Map<Long, Long> {
                val pair = state as Pair<*, *>
                return mapOf(pair.first as Long to pair.second as Long)
            }
        }
        start("12", "34", odometer(), other)
        rule.runOnIdle { assertEquals(2, state.liveCount) }
    }

    @Test fun classicUsesTheSameSlotAsNumbers() {
        start("8", "1", classic())
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle { assertEquals(-0.75f, movement("1"), 0.001f) }
    }

    @Test fun replacingAWordDuringItsClearDelayNeverRevealsIt() {
        start("a", "b", mask())
        rule.mainClock.advanceTimeBy(80)
        rule.runOnIdle {
            assertTrue(digit("b").motion!!.slot!!.moverY.isDelayed)
            change("c")
        }
        rule.mainClock.advanceTimeBy(128)
        rule.runOnIdle { assertFalse(state.live.any { it.segment.text == "b" }) }
    }

    @Test fun aFinishedWheelReleasesItsMaskOnTheLastFrame() {
        start("1", "5", odometer())
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle { assertNotNull(digit("5").motion?.slot) }
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle {
            assertNull(digit("5").strip)
            assertNull(digit("5").motion?.slot)
        }
    }

    @Test fun aCustomKindClipsTheMoverAtTheMovingBoxEdge() {
        val badge = morphPlugin("badge") {
            classify { "badge" }
            kind("badge") {
                slot = SlotInk.Hard
                enter { from(offsetY = cell.height / 2, moverY = cell.height) }
            }
        }
        start("a", "B", badge)
        rule.mainClock.advanceTimeBy(320)
        rule.runOnIdle {
            val h = digit("B").cell.height.toInt()
            val bitmap = ImageBitmap(3 * h, 3 * h)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(3f * h, 3f * h)) {
                translate(h.toFloat(), h.toFloat()) { state.drawLiveSegments(this) }
            }
            val pixels = bitmap.toPixelMap()
            val last = (0 until pixels.height).last { y -> (0 until pixels.width).any { x -> pixels[x, y].alpha > 0.1f } }
            // Outer top = 1.25h, mover top = 1.75h. B extends beyond the fixed bottom at 2.25h.
            assertEquals(2.25f * h, last.toFloat(), 2f)
        }
    }
}
