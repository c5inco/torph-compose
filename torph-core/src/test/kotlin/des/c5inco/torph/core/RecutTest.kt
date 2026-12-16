package des.c5inco.torph.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecutTest {
    @Test fun explicitWholeMovesTakePrecedenceOverPositionalReuse() {
        val old = listOf(MorphSegment("a", "A"), MorphSegment("b", "B", 1))
        val reverse = object : MorphCutter {
            override val name = "reverse"
            override fun whole(value: String, context: WholeContext) = context.previous.reversed()
        }
        val diff = diffMorph(old, "AB", plugins = listOf(reverse), recut = true)
        assertEquals(listOf("b", "a"), diff.persist.map { it.new.id })
        assertTrue(diff.enter.isEmpty() && diff.exit.isEmpty())
    }

    @Test fun splitChildrenNeverAliasRealParentsDuringRecut() {
        val old = listOf(MorphSegment("a", "hello"), MorphSegment("space", " ", 5), MorphSegment("a:0", "xy", 6))
        val cutter = object : MorphCutter {
            override val name = "split"
            override fun claim(word: String, context: ClaimContext) = word == "xy"
            override fun segment(word: String, context: SegmentContext) = context.split()
        }
        val diff = diffMorph(old, "hellos xy", plugins = listOf(cutter), recut = true)
        val children = diff.splits.getValue("a")
        assertTrue(children.none { it.id == "a:0" })
        assertEquals(children.map { it.id }, diff.segments.take(5).map { it.id })
        assertEquals(listOf("x", "y"), diff.splits.getValue("a:0").map { it.text })
        assertEquals(diff.segments.size, diff.segments.distinctBy { it.id }.size)
    }

    @Test fun unchangedNumberRecutSplitsAndKeepsChildrenOnMerge() {
        val old = listOf(MorphSegment("price", "$1,450"), MorphSegment("space", " ", 6), MorphSegment("unit", "USD", 7))
        val split = diffMorph(old, "$1,450 USD", recut = true)
        assertEquals(split.segments.take(6), split.splits.getValue("price"))
        assertTrue(split.exit.isEmpty() && split.enter.isEmpty())
        val merged = diffMorph(split.segments, split.text, plugins = emptyList(), recut = true)
        assertEquals(split.segments.map { it.id }, merged.persist.map { it.new.id })
        assertTrue(merged.segments.all { it.kind == null })
    }

    @Test fun wholeCutRetainsIdentityWhenOnlyKindChanges() {
        val old = listOf(MorphSegment("before", "7", kind = "digit"))
        val cutter = object : MorphCutter {
            override val name = "replacement"
            override fun whole(value: String, context: WholeContext): List<MorphSegment> {
                assertEquals(old, context.previous)
                return listOf(MorphSegment(context.id(), value, kind = "wheel"))
            }
        }
        val diff = diffMorph(old, "7", plugins = listOf(cutter), recut = true)
        assertEquals(old.single().copy(kind = "wheel"), diff.persist.single().new)
        assertTrue(diff.enter.isEmpty() && diff.exit.isEmpty())
    }
}
