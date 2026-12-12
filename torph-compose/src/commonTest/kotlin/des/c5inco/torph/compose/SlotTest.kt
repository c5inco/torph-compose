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
    @Test fun unslottedPrimaryRejectsMoversButDecorationKeepsOtherTracks() {
        assertFailsWith<IllegalArgumentException> { enter(morphPlugin("bad") { text { enter { from(moverY = 1f) } } }) }
        assertFailsWith<IllegalArgumentException> {
            enter(morphPlugin("bad") { text { enter { keyframes { at(0f, moverX = 1f) } } } })
        }
        val plan = enter(morphPlugin("style") {
            decorate("*") {
                slot = true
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

    @Test fun losingWheelDoesNotPreparePairsOrRequestSnapshots() {
        val old = Segment(1, "1", 0, SegmentKind.DIGIT, 0, 0, 1)
        val new = old.copy(id = 2, text = "2")
        val diff = DiffResult(emptyList(), listOf(new), listOf(old), listOf(new), 3)
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(classic(), odometer()), MorphPrepareContext("1", "2", diff, 500.milliseconds, MorphEase.Curve()))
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
            kind("badge") { slot = true; ink = SlotInk.Glyphs("Å"); enter { from(alpha = 0f) } }
        }
        val child = morphPlugin("child", extends = base) { prepare { 1 } }
        val style = morphPlugin("style") {
            animate("badge") { enter { assertEquals("badge", kind); from(moverX = 9f, offsetX = 3f) } }
            decorate("badge") { enter { from(moverX = 2f); keyframes { at(0f, moverY = 10f) } } }
        }
        val plan = enter(style, child)
        assertTrue(plan.slot)
        assertEquals(SlotInk.Glyphs("Å"), child.kinds.getValue("badge").ink)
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
