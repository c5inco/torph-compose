package des.c5inco.torph.plugins

import des.c5inco.torph.core.MorphSegmenter
import des.c5inco.torph.core.diffMorph
import des.c5inco.torph.core.segmentMorph
import org.junit.Test
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WordsAndCaselessTest {
    @Test
    fun wordsKeepsEveryWordWholeAcrossChangesAndComposesWithSlot() {
        assertSame(words(), words())
        assertEquals("words", words().name)
        assertTrue(words().kinds.isEmpty())
        assertTrue(words().animate.isEmpty())

        val s1 = segmentMorph("Ship it Monday", Locale.US, MorphSegmenter, listOf(words()))
        val diff = diffMorph(s1, "Ship it Tuesday", Locale.US, MorphSegmenter, listOf(words()))
        assertEquals(listOf("Ship", " ", "it", " ", "Tuesday"), diff.segments.map { it.text })
        assertEquals(listOf("Monday"), diff.exit.map { it.text })
        assertEquals(listOf("Tuesday"), diff.enter.map { it.text })
        assertTrue(diff.splits.isEmpty())

        // Composed after slot(): slot() leaves plain words to words(), which keeps them whole.
        val slotS1 = segmentMorph("Status: Online", Locale.US, MorphSegmenter, listOf(slot(), words()))
        val slotDiff = diffMorph(slotS1, "Status: Away", Locale.US, MorphSegmenter, listOf(slot(), words()))
        assertEquals(listOf("Online"), slotDiff.exit.map { it.text })
        assertEquals(listOf("Away"), slotDiff.enter.map { it.text })
    }

    @Test
    fun caselessFoldsCaseSoEveryLetterKeepsItsBox() {
        assertSame(caseless(), caseless())
        assertEquals("caseless", caseless().name)
        assertEquals("a", caseless().fold?.invoke("A"))
        assertEquals(1.0, caseless().affinity("hello", "HELLO"))
        assertEquals(standard().affinity("I", "ı"), caseless().affinity("I", "ı"))

        val s1 = segmentMorph("hello world", Locale.US, MorphSegmenter, listOf(caseless()))
        val diff = diffMorph(s1, "Hello World", Locale.US, MorphSegmenter, listOf(caseless()))
        assertTrue(diff.enter.isEmpty(), "case-only change enters no segments")
        assertTrue(diff.exit.isEmpty(), "case-only change exits no segments")
        assertEquals(listOf("h" to "H", "w" to "W"), diff.persist.mapNotNull { p -> p.was?.let { it to p.new.text } })
        assertEquals("Hello World", diff.text)
    }

    @Test
    fun textReplacingCataloguePluginsHandRunsBackSoGroupsCannotSwallowThem() {
        val longRun = List(8) { i -> des.c5inco.torph.core.MorphSegment("id$i", "a", i) }
        for (plugin in listOf(typewriter(), wave(), squash(), inflate(), mask(), slot())) {
            val runs = assertNotNull(plugin.runs, "${plugin.name} must claim runs to opt out of standard()'s groups()")
            assertTrue(runs.claim(longRun, des.c5inco.torph.compose.MorphPhase.ENTER), "${plugin.name} claims enter runs")
            assertTrue(runs.claim(longRun, des.c5inco.torph.compose.MorphPhase.EXIT), "${plugin.name} claims exit runs")
            assertNull(runs.enter, "${plugin.name} hands enter runs back to its own text hook")
            assertNull(runs.exit, "${plugin.name} hands exit runs back to its own text hook")
        }
        // caseless() keeps standard()'s groups().
        assertNotNull(caseless().runs?.enter)
        assertNotNull(caseless().runs?.exit)
    }
}
