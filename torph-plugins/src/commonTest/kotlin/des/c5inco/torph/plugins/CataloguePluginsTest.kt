package des.c5inco.torph.plugins

import androidx.compose.ui.unit.em
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.MorphKinds
import des.c5inco.torph.core.MorphSegmenter
import des.c5inco.torph.core.TweenContext
import des.c5inco.torph.core.TweenFrame
import des.c5inco.torph.core.diffMorph
import des.c5inco.torph.core.segmentMorph
import java.util.Locale
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class CataloguePluginsTest {
    @Test fun contextualWordsSurviveClaimedCutsAndRecuts() {
        for (word in listOf("مرحبا", "किताब", "ภาษาไทย")) {
            for (plugin in listOf(reveal(), flap(), lookalike(), tokens(), scramble(), wave(),
                des.c5inco.torph.compose.morphPlugin("unsafe") {
                    letters = true
                    claim { _, _ -> true }
                    segment { s, ctx -> s.map { des.c5inco.torph.core.MorphSegment(ctx.id(), it.toString()) } }
                })) {
                val plugins = listOf(plugin)
                val old = segmentMorph("a/$word", Locale.US, MorphSegmenter, plugins)
                assertTrue(old.any { word in it.text }, "${plugin.name}: $old")
                if (plugin == tokens()) assertEquals(listOf("a", "/", word), old.map { it.text })
                val next = diffMorph(old, "b/$word", Locale.US, MorphSegmenter, plugins)
                assertTrue(next.segments.any { word in it.text }, "${plugin.name}: $next")
            }
        }
    }

    @Test
    fun countUsesTargetPrecisionAndGroupingButKeepsFinalSpelling() {
        val count = countup(steps = 2)
        val ctx = TweenContext(400)
        assertEquals(listOf(TweenFrame("$1,750.00", 0), TweenFrame("$2,000.00", 500)),
            count.tween("$0", "$2,000.00", ctx))
        assertNull(count.tween("1 of 3", "2 of 3", ctx))
    }

    @Test
    fun countUsesOnlyTheSignOfEachIntermediateValue() {
        val count = countup(steps = 2)
        fun check(from: String, to: String, intermediate: String) {
            assertEquals(listOf(TweenFrame(intermediate, 0), TweenFrame(to, 500)),
                count.tween(from, to, TweenContext(400)))
        }
        check("80", "($8)", "$3")
        check("8", "($8)", "($6)")
        check("-80", "+8", "-3")
        check("-8", "+8", "+6")
        check("8", "$−8", "$−6")
        check("56", "(8)", "0")
        check("80", "(0)", "10")
    }

    @Test
    fun countKeepsLabelParentheses() {
        val count = countup(steps = 2)
        assertEquals("(USD) 11 (est)", count.tween("20", "(USD) 10 (est)", TweenContext(400))!!.first().value)
        assertEquals("Rate (per unit): 10 (net)", count.tween("20", "Rate (per unit): 8 (net)", TweenContext(400))!!.first().value)
    }

    @Test
    fun countSignsOnlyTheAmount() {
        assertEquals("Total: -$3", countup(steps = 2).tween("-80", "Total: $8", TweenContext(400))!!.first().value)
    }

    @Test
    fun countDeclinesDoubleSigns() {
        assertNull(countup(steps = 2).tween("80", "(-8)", TweenContext(400)))
    }

    @Test
    fun countDeclinesNonEnglishFiguresInsteadOfChangingTheirMagnitude() {
        for (value in listOf("1,50", "1.234,50", "١٢٣", "١2")) {
            assertNull(countup().tween("0", value, TweenContext(400)), value)
        }
    }

    @Test
    fun rowsFollowNamesAcrossScoreChangesAndReorders() {
        val plugins = listOf(rows { it.substringBefore(' ') })
        val old = segmentMorph("Ada 10\nGrace 9", Locale.US, MorphSegmenter, plugins)
        val next = diffMorph(old, "Grace 11\nAda 10", Locale.US, MorphSegmenter, plugins)
        assertEquals(old.last().id, next.segments.first().id)
        assertEquals(old.first().id, next.segments.last().id)
    }

    @Test
    fun tokensKeepPathComponentsAndSplitCamelCase() {
        val plugins = listOf(tokens())
        val old = segmentMorph("src/FileName.kt", Locale.US, MorphSegmenter, plugins)
        val next = diffMorph(old, "src/FileSize.kt", Locale.US, MorphSegmenter, plugins)
        assertEquals(listOf("Name"), next.exit.map { it.text })
        assertEquals(listOf("Size"), next.enter.map { it.text })
    }

    @Test
    fun pluginsCompareEqualExactlyWhenTheirOptionsDo() {
        assertEquals(listOf(typewriter(), wave(), squash(), inflate()), listOf(typewriter(), wave(), squash(), inflate()))
        assertEquals(typewriter(45.milliseconds), typewriter())
        assertNotEquals(typewriter(60.milliseconds), typewriter())
        assertNotEquals(wave(height = 1.em), wave())
        assertNotEquals(wave(stagger = 0.2f), wave())
        assertNotEquals(squash(stretch = 0.3f), squash())
        assertNotEquals(squash(hop = 1.em), squash())
        assertNotEquals(inflate(overshoot = 0.4f), inflate())
        assertNotEquals(inflate(stagger = 0.2f), inflate())
        assertEquals(wave().hashCode(), wave().hashCode())
    }

    @Test
    fun pluginsMoveLettersOnTopOfStandard() {
        for (plugin in listOf(typewriter(), wave(), squash(), inflate())) {
            assertTrue(plugin.letters, plugin.name)
            assertTrue(MorphKinds.DIGIT in plugin.kinds, "${plugin.name} keeps standard's digits")
            assertTrue(MorphKinds.TEXT in plugin.animate, "${plugin.name} moves text")
        }
        assertEquals(listOf("typewriter", "wave", "squash", "inflate"), listOf(typewriter(), wave(), squash(), inflate()).map { it.name })
    }

    @Test
    fun onlyWaveBringsItsOwnEase() {
        assertEquals(MorphEase.Spring(stiffness = 320f, damping = 14f), wave().ease)
        assertNull(typewriter().ease)
        assertNull(squash().ease)
        assertNull(inflate().ease)
    }
}
