package des.c5inco.torph.demo

import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.demo.screens.insertPlugin
import des.c5inco.torph.demo.screens.leadingSpring
import des.c5inco.torph.demo.screens.stackGuidance
import des.c5inco.torph.plugins.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginStackTest {
    private val catalogue: Map<String, MorphPlugin> = listOf(
        numbers(), odometer(), standard(), groups(), fade(), words(), caseless(),
        mask(), slot(), typewriter(), wave(), squash(), inflate(), countup(), trend(),
        reveal(), flap(), lookalike(), scramble(), dissolve(), shatter(), glitch(),
        neon(), tokens(), rows { it.substringBefore(' ') }, redline(), roll(),
        ripple(), stamp(), blur(), smoke(), scale(),
    ).associateBy { it.name }

    private fun plugins(vararg names: String): List<MorphPlugin> = names.map(catalogue::getValue)

    private fun place(vararg existing: String, add: String, multiline: Boolean = false) =
        insertPlugin(plugins(*existing), catalogue.getValue(add), multiline)

    @Test fun nonPrefixOdometerAndGroupsBarriersHoldAcrossMultiStepAdditions() {
        // odometer -> +groups -> +words keeps words below odometer even with groups at index 0.
        val step1 = place("odometer", add = "groups")
        assertEquals(listOf("groups", "odometer"), step1.names)
        assertEquals(emptyList<String>(), stackGuidance(plugins(*step1.names.toTypedArray()), false))

        val step2 = place("groups", "odometer", add = "words")
        assertEquals(listOf("groups", "odometer", "words"), step2.names)
        assertEquals("Placed words below odometer so odometer keeps rolling numbers first.", step2.note)
        assertEquals(emptyList<String>(), stackGuidance(plugins(*step2.names.toTypedArray()), false))

        // numbers at index 0 does not block groups from protecting a later blur addition.
        val blur = place("numbers", "groups", "wave", add = "blur")
        assertEquals(listOf("numbers", "groups", "blur", "wave"), blur.names)
        assertEquals("Placed blur below numbers and groups so they keep priority.", blur.note)
        assertTrue(stackGuidance(plugins(*blur.names.toTypedArray()), false).none { "groups" in it })

        // numbers -> +wave -> +flap keeps numbers first so flap does not shadow digits.
        val numbersWave = place("numbers", add = "wave")
        assertEquals(listOf("numbers", "wave"), numbersWave.names)
        assertEquals(emptyList<String>(), stackGuidance(plugins(*numbersWave.names.toTypedArray()), false))

        val numbersFlapWave = place("numbers", "wave", add = "flap")
        assertEquals(listOf("numbers", "flap", "wave"), numbersFlapWave.names)
        assertEquals("Placed flap below numbers so numbers keeps matching digits first.", numbersFlapWave.note)
        assertTrue(stackGuidance(plugins(*numbersFlapWave.names.toTypedArray()), false).none { "numbers" in it })
    }

    @Test fun odometerAndNumbersAndTokensProtectAgainstClaimers() {
        val numOnOdo = place("odometer", add = "numbers")
        assertEquals(listOf("odometer", "numbers"), numOnOdo.names)
        assertEquals("Placed numbers below odometer so odometer keeps rolling numbers first.", numOnOdo.note)
        assertEquals(emptyList<String>(), stackGuidance(plugins(*numOnOdo.names.toTypedArray()), false))

        for (claimer in listOf("words", "flap", "reveal", "lookalike", "redline")) {
            val onNumbers = place("numbers", add = claimer)
            assertEquals(listOf("numbers", claimer), onNumbers.names)
            assertEquals("Placed $claimer below numbers so numbers keeps matching digits first.", onNumbers.note)
            assertEquals(emptyList<String>(), stackGuidance(plugins(*onNumbers.names.toTypedArray()), false))

            val onTokens = place("tokens", "standard", add = claimer)
            assertEquals(listOf("tokens", claimer, "standard"), onTokens.names)
            assertEquals("Placed $claimer below tokens so tokens keeps splitting text first.", onTokens.note)
            assertEquals(emptyList<String>(), stackGuidance(plugins(*onTokens.names.toTypedArray()), false))
        }
    }

    @Test fun manualMotionAboveOdometerDoesNotTrapNewMotionPlugin() {
        val result = place("wave", "odometer", add = "blur")
        assertEquals(listOf("blur", "wave", "odometer"), result.names)
        assertNull(result.note)
    }

    @Test fun multiBarrierNoteFormatsAllKeptBarriers() {
        val two = place("odometer", "groups", add = "blur")
        assertEquals(listOf("odometer", "groups", "blur"), two.names)
        assertEquals("Placed blur below odometer and groups so they keep priority.", two.note)

        val three = place("odometer", "groups", "words", add = "blur")
        assertEquals(listOf("odometer", "groups", "words", "blur"), three.names)
        assertEquals("Placed blur below odometer, groups, and words so they keep priority.", three.note)
    }

    @Test fun scaleAndCountupNotesHandleMultilineRedlineRollAndInflate() {
        val redlineScale = place("redline", add = "scale", multiline = true)
        assertEquals(listOf("redline", "scale"), redlineScale.names)
        assertNotNull(redlineScale.note)
        assertEquals(emptyList<String>(), stackGuidance(plugins(*redlineScale.names.toTypedArray()), true))

        val redlineCountup = place("redline", add = "countup", multiline = true)
        assertNotNull(redlineCountup.note)

        val rollScale = place("roll", add = "scale")
        assertNull(rollScale.note)

        val rollTrend = place("roll", add = "trend")
        assertNotNull(rollTrend.note)
        assertEquals(emptyList<String>(), stackGuidance(plugins(*rollTrend.names.toTypedArray()), false))

        val inflateScale = place("inflate", add = "scale")
        assertEquals(listOf("inflate", "scale"), inflateScale.names)
        assertTrue(inflateScale.note.orEmpty().contains("inflate's scale keyframes"))

        val smokeScale = place("smoke", add = "scale")
        assertEquals(listOf("smoke", "scale"), smokeScale.names)
        assertTrue(smokeScale.note.orEmpty().contains("smoke's scale keyframes"))

        val stampScale = place("stamp", add = "scale")
        assertEquals(listOf("stamp", "scale"), stampScale.names)
        assertTrue(stampScale.note.orEmpty().contains("stamp's enter scale keyframes"))

        // When blur wins over inflate, scale is not blocked by inflate's keyframes.
        val shadowedInflateScale = place("blur", "inflate", add = "scale")
        assertEquals("Placed scale at the bottom. Decorations run alongside the motion above them.", shadowedInflateScale.note)
    }

    @Test fun multilineRedlineDoesNotPromiseDigitOrTokenPrecedence() {
        for (existing in listOf("odometer", "numbers", "tokens")) {
            val result = place(existing, add = "redline", multiline = true)
            assertEquals(listOf("redline", existing), result.names)
            assertNull(result.note)
        }

        val overGroups = place("groups", add = "redline", multiline = true)
        assertEquals(listOf("groups", "redline"), overGroups.names)
        assertEquals("Placed redline below groups so groups keeps grouping replaced runs.", overGroups.note)
        assertEquals(emptyList<String>(), stackGuidance(plugins(*overGroups.names.toTypedArray()), true))
    }

    @Test fun fadeLandsAboveOdometerAndNumbersWithoutConflict() {
        val onOdometer = place("odometer", add = "fade")
        assertEquals(listOf("fade", "odometer"), onOdometer.names)
        assertNull(onOdometer.note)
        assertEquals(emptyList<String>(), stackGuidance(plugins(*onOdometer.names.toTypedArray()), false))

        val onNumbers = place("numbers", add = "fade")
        assertEquals(listOf("fade", "numbers"), onNumbers.names)
        assertNull(onNumbers.note)
        assertEquals(emptyList<String>(), stackGuidance(plugins(*onNumbers.names.toTypedArray()), false))
    }

    @Test fun leadingSpringIgnoresPersistOnlyAndNonTextPlugins() {
        val waveSpring = wave().ease as MorphEase.Spring
        val blurSpring = blur().ease as MorphEase.Spring

        assertEquals(waveSpring, leadingSpring(plugins("wave"), multiline = false))
        assertEquals(waveSpring, leadingSpring(plugins("odometer", "wave"), multiline = false))
        assertEquals(waveSpring, leadingSpring(plugins("numbers", "wave"), multiline = false))
        assertEquals(waveSpring, leadingSpring(plugins("caseless", "wave"), multiline = false))
        assertEquals(waveSpring, leadingSpring(plugins("reveal", "wave"), multiline = false))
        assertEquals(blurSpring, leadingSpring(plugins("odometer", "blur", "wave"), multiline = false))
        assertEquals(waveSpring, leadingSpring(plugins("wave", "redline", "roll"), multiline = true))
        assertNull(leadingSpring(plugins("wave", "redline", "roll"), multiline = false))
        assertNull(leadingSpring(plugins("wave", "roll", "redline"), multiline = true))
        assertNull(leadingSpring(plugins("inflate", "wave"), multiline = false))
        assertNull(leadingSpring(plugins("roll", "wave"), multiline = false))
        assertNull(leadingSpring(plugins("wave", "roll"), multiline = false))
        assertNull(leadingSpring(plugins("wave", "rows"), multiline = false))
        assertNull(leadingSpring(plugins("odometer", "trend"), multiline = false))
    }
}
