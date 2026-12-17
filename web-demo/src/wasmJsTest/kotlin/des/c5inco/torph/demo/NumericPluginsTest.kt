package des.c5inco.torph.demo

import des.c5inco.torph.core.ClaimContext
import des.c5inco.torph.core.MorphLocale
import des.c5inco.torph.core.TweenContext
import des.c5inco.torph.plugins.countup
import des.c5inco.torph.plugins.odometer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class NumericPluginsTest {
    private val locale = MorphLocale("en-US")

    @Test
    fun odometerClaimsFiguresButNotKeycaps() {
        val context = ClaimContext(locale)
        val plugin = odometer()
        assertTrue(plugin.claim("$1,299", context))
        assertTrue(plugin.claim("١٢٣", context))
        assertFalse(plugin.claim("1️⃣", context))
    }

    @Test
    fun countRecognizesGroupedAmounts() {
        val frames = countup(steps = 2).tween("$0", "$2,000.00", TweenContext(400.milliseconds, locale))
        assertEquals(listOf("$1,750.00", "$2,000.00"), frames?.map { it.value })
    }
}
