package des.c5inco.torph.plugins

import androidx.compose.ui.unit.em
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.MorphKinds
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class CataloguePluginsTest {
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
    fun pluginsMoveLettersOnTopOfClassic() {
        for (plugin in listOf(typewriter(), wave(), squash(), inflate())) {
            assertTrue(plugin.letters, plugin.name)
            assertTrue(MorphKinds.DIGIT in plugin.kinds, "${plugin.name} keeps classic's digits")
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
