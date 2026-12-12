package des.c5inco.torph.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RecutTest {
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
