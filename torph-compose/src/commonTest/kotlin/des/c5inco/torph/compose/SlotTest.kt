package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import des.c5inco.torph.core.DiffResult
import des.c5inco.torph.core.Segment
import des.c5inco.torph.core.SegmentKind
import des.c5inco.torph.plugins.*
import org.junit.Test
import kotlin.test.*
import kotlin.time.Duration.Companion.milliseconds

class SlotTest {
    @Test fun changingTheOwnerCannotBreakASlottedOverride() {
        val badge = morphPlugin("badge") {
            classify { "badge" }
            kind("badge") { slot = SlotInk.Figures }
            animate("badge") { enter { from(moverY = 8f, rotation = 5f) } }
        }
        val plain = morphPlugin("plain") { kind("badge") {} }
        assertTrue(enter(badge).props[Prop.MOVER_Y].has)
        val plan = enter(badge, plain)
        assertFalse(plan.slot)
        assertFalse(plan.props[Prop.MOVER_Y].has)
        assertEquals(5f, plan.props[Prop.ROTATION].value)
    }

    @Test fun passingAWindowDoesNotClipTheNextHook() {
        val passing = morphPlugin("pass") { text { slot = SlotInk.Figures; enter { pass() } } }
        assertFalse(enter(passing, wave()).slot)
        assertFalse(enter(wave(), mask()).slot)
        assertTrue(enter(passing, slot()).slot)
    }

    @Test fun reusedFigureHooksUseClippedOuterOffsetsWithoutASlot() {
        val digit = Segment(2, "8", 0, SegmentKind.DIGIT, 0, 0, 1)
        for (plugin in listOf(numbers(), odometer())) {
            val hooks = plugin.kinds.getValue(MorphKinds.DIGIT)
            val reuse = morphPlugin("reuse") { kind(MorphKinds.DIGIT) { enter(hooks.enter!!); exit(hooks.exit!!) } }
            if (plugin == numbers()) {
                val plan = enter(reuse, segment = digit)
                assertTrue(plan.clip)
                assertEquals(-40f, plan.offsetY)
            }
            val diff = DiffResult(emptyList(), emptyList(), listOf(digit), emptyList(), 3)
            val pipeline = MotionPipeline()
            pipeline.beginMorph(listOf(reuse), MorphPrepareContext("8", "", diff, 500.milliseconds, MorphEase.Curve()))
            val plan = pipeline.resolve(MorphPhase.EXIT, digit, Offset.Zero, cell, Offset.Zero, 0, 0, 1)
            assertTrue(plan.clip)
            assertEquals(if (plugin == numbers()) 40f else -40f, plan.offsetY)
        }
    }

    @Test fun throwingClassifierGetterLeavesThePreviousTablesUsable() {
        val pipeline = MotionPipeline()
        val original = listOf(classic())
        val diff = DiffResult(emptyList(), listOf(letter), emptyList(), listOf(letter), 2)
        val ctx = MorphPrepareContext("", "x", diff, 500.milliseconds, MorphEase.Curve())
        pipeline.beginMorph(original, ctx)
        pipeline.endMorph()
        val broken = object : MorphPlugin by slot() { override val classify: ((Segment) -> String?)? get() = error("bad getter") }
        val failure = assertFailsWith<IllegalStateException> {
            try { pipeline.beginMorph(listOf(slot(), broken), ctx) } finally { pipeline.endMorph() }
        }
        assertEquals("bad getter", failure.message)
        pipeline.beginMorph(original, ctx)
        val plan = pipeline.resolve(MorphPhase.ENTER, letter, Offset.Zero, cell, Offset.Zero, 0, 1, 0)
        assertFalse(plan.slot)
        assertEquals(0f, plan.alpha)
    }

    @Test fun maskTimingSharesMustBeFiniteAndInRange() {
        for (value in listOf(-0.1f, 1.1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertFailsWith<IllegalArgumentException> { mask(stagger = value) }
            assertFailsWith<IllegalArgumentException> { mask(from = { MaskSide.Above }, clear = value) }
        }
        mask(stagger = 0f, clear = 1f)
    }

    @Test fun unslottedPrimaryRejectsMoversButDecorationKeepsOtherTracks() {
        assertFailsWith<IllegalArgumentException> { enter(morphPlugin("bad") { text { enter { from(moverY = 1f) } } }) }
        assertFailsWith<IllegalArgumentException> {
            enter(morphPlugin("bad") { text { enter { keyframes { at(0f, moverX = 1f) } } } })
        }
        val plan = enter(morphPlugin("style") {
            decorate("*") {
                enter { from(rotation = 5f, moverX = 8f); keyframes { at(0f, moverY = 9f) } }
            }
        }, classic())
        assertFalse(plan.slot)
        assertFalse(plan.props[Prop.MOVER_X].has)
        assertFalse(plan.props[Prop.MOVER_Y].has)
        assertEquals(5f, plan.props[Prop.ROTATION].value)
    }

    @Test fun firstClassifierWinsEvenForAnUnknownKind() {
        val first = morphPlugin("first") { classify { "unknown" } }
        val second = morphPlugin("second") { classify { "known" }; kind("known") { enter { from(alpha = 0f) } } }
        assertFalse(enter(first, second, classic()).handled)
        assertTrue(enter(second, first).handled)
    }

    @Test fun declinedTextWindowDoesNotReachDecorations() {
        val plugin = morphPlugin("decline") {
            kind(MorphKinds.TEXT) { slot = SlotInk.Hard; enter { pass() } }
            decorate { enter { from(moverY = 12f, rotation = 3f) } }
        }
        val plan = enter(plugin)
        assertFalse(plan.slot)
        assertFalse(plan.props[Prop.MOVER_Y].has)
        assertEquals(3f, plan.props[Prop.ROTATION].value)
    }

    @Test fun wheelClassifierDefersToItsBaseForOtherSymbols() {
        val wheel = morphPlugin("wheel", extends = odometer()) {
            classify { if (it.text == "%") "badge" else null }
        }
        val classify = checkNotNull(wheel.classify)
        val symbol = Segment(1, "%", 0, SegmentKind.NUMBER_SYMBOL)
        assertEquals("badge", classify(symbol))
        assertEquals("wheel-affix", classify(symbol.copy(text = "$")))
        assertEquals("wheel-affix", classify(symbol.copy(text = ",")))
    }

    @Test fun losingWheelPreparesWithoutAdvertisingPairsOrRequestingSnapshots() {
        val old = Segment(1, "1", 0, SegmentKind.DIGIT, 0, 0, 1)
        val new = old.copy(id = 2, text = "2")
        val diff = DiffResult(emptyList(), listOf(new), listOf(old), listOf(new), 3)
        val pipeline = MotionPipeline()
        var prepared = false
        val wheel = morphPlugin("wheel", extends = odometer()) { prepare { prepared = true } }
        pipeline.beginMorph(listOf(classic(), wheel), MorphPrepareContext("1", "2", diff, 500.milliseconds, MorphEase.Curve()))
        assertTrue(prepared)
        assertFalse(pipeline.needsSnapshots())
        val pairs = mutableMapOf<Long, Long>()
        pipeline.collectCandidatePairs(pairs, mutableSetOf())
        assertTrue(pairs.isEmpty())
    }

    private val cell = Rect(0f, 0f, 30f, 40f)
    private val letter = Segment(1, "x", 2)

    private fun enter(vararg plugins: MorphPlugin, segment: Segment = letter): MotionTrackPlan {
        val diff = DiffResult(emptyList(), listOf(segment), emptyList(), listOf(segment), 2)
        val pipeline = MotionPipeline()
        pipeline.beginMorph(plugins.toList(), MorphPrepareContext("9", "3\nx", diff, 500.milliseconds, MorphEase.Curve()), em = 20f)
        return pipeline.resolve(MorphPhase.ENTER, segment, Offset.Zero, cell, Offset.Zero, 2, 11, 1)
    }

    @Test fun customKindUsesItsOwnersMaskEvenWithAnEarlierOverride() {
        val base = morphPlugin("base") {
            classify { if (it.text == "x") "badge" else null }
            kind("badge") { slot = SlotInk.Glyphs("Å"); enter { from(alpha = 0f) } }
        }
        val child = morphPlugin("child", extends = base) { prepare { 1 } }
        val style = morphPlugin("style") {
            animate("badge") { enter { assertEquals("badge", kind); from(moverX = 9f, offsetX = 3f) } }
            decorate("badge") { enter { from(moverX = 2f); keyframes { at(0f, moverY = 10f) } } }
        }
        val plan = enter(style, child)
        assertTrue(plan.slot)
        assertEquals(SlotInk.Glyphs("Å"), child.kinds.getValue("badge").slot)
        assertEquals(3f, plan.offsetX)
        assertEquals(11f, plan.props[Prop.MOVER_X].value)
        assertEquals(10f, plan.props[Prop.MOVER_Y].values[0])
        assertFalse(enter(style, child, segment = letter.copy(text = "y")).slot)
    }

    @Test fun maskDelaysOnlyTheMoverAndFollowsTheFirstFigure() {
        val plan = enter(mask(from = MaskSide.Auto))
        assertEquals(150.milliseconds, plan.props[Prop.MOVER_Y].delay)
        assertEquals(-40f, plan.props[Prop.MOVER_Y].value)
        assertEquals(0.milliseconds, plan.offsetXDelay)
        val right = enter(mask(from = MaskSide.Right, cascade = MaskCascade.Line, bounce = true))
        assertEquals(34f, right.props[Prop.MOVER_X].value)
        assertEquals(185.milliseconds, right.props[Prop.MOVER_X].delay)
        assertNotNull(right.props[Prop.MOVER_X].ease)
        assertTrue(mask(letters = true).letters)
    }

    @Test fun directionOptionsAndEquality() {
        assertEquals(-40f, enter(slot(SlotDirection.Down)).props[Prop.MOVER_Y].value)
        val digit = Segment(2, "8", 0, SegmentKind.DIGIT, 0, 0, 1)
        assertEquals(listOf("0", "9", "8"), enter(odometer(OdometerTrend.Down), segment = digit).strip?.glyphs)
        assertEquals(mask(clear = 0f), mask(clear = 0f))
        assertNotEquals(mask(), mask(letters = true))
        assertNotEquals(slot(), slot(SlotDirection.Down))
        assertNotEquals(odometer(), odometer(OdometerTrend.Up))
    }
}
