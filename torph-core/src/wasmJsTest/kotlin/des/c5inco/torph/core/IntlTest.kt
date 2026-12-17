package des.c5inco.torph.core

import kotlin.test.Test
import kotlin.test.assertEquals

class IntlTest {
    @Test
    fun precisionAboveIntlLimitDoesNotAbortComposition() {
        assertEquals("1." + "0".repeat(100), formatNumber(1, 101, MorphLocale("en-US")))
    }

    @Test
    fun longIsNotRoundedThroughDouble() {
        assertEquals("9,007,199,254,740,993", formatNumber(9007199254740993L, locale = MorphLocale("en-US")))
    }
}
