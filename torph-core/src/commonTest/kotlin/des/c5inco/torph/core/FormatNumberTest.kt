package des.c5inco.torph.core

import kotlin.test.Test
import kotlin.test.assertEquals

class FormatNumberTest {
    @Test
    fun precisionBoundaries() {
        val locale = testLocale("en-US")
        assertEquals("2", formatNumber(1.5, -1, locale))
        assertEquals("2." + "0".repeat(100), formatNumber(2, 100, locale))
    }

    @Test
    fun `format number`() {
        assertEquals("1,234.50", formatNumber(1234.5, 2, testLocale("en-US")))
        assertEquals("1.234,50", formatNumber(1234.5, 2, testLocale("de-DE")))
        // No decimals given: up to 3 fraction digits, half-up, like Intl.NumberFormat and torph.
        assertEquals("1,234.5", formatNumber(1234.5, locale = testLocale("en-US")))
        assertEquals("2", formatNumber(2.0, locale = testLocale("en-US")))
        assertEquals("1.235", formatNumber(1.2345, locale = testLocale("en-US")))
        assertEquals("1.01", formatNumber(1.005, 2, testLocale("en-US")))
    }

    @Test
    fun `non-finite values format without crashing`() {
        val us = testLocale("en-US")
        for (decimals in listOf(null, 2)) {
            assertEquals("NaN", formatNumber(Double.NaN, decimals, us))
            assertEquals("NaN", formatNumber(Float.NaN, decimals, us))
            assertEquals("∞", formatNumber(Double.POSITIVE_INFINITY, decimals, us))
            assertEquals("∞", formatNumber(Float.POSITIVE_INFINITY, decimals, us))
            assertEquals("-∞", formatNumber(Double.NEGATIVE_INFINITY, decimals, us))
            assertEquals("-∞", formatNumber(Float.NEGATIVE_INFINITY, decimals, us))
        }
    }
}
