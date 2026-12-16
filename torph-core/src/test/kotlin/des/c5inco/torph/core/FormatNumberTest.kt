package des.c5inco.torph.core

import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class FormatNumberTest {
    @Test
    fun `format number`() {
        assertEquals("1,234.50", formatNumber(1234.5, 2, Locale.US))
        assertEquals("1.234,50", formatNumber(1234.5, 2, Locale.GERMANY))
        // No decimals given: up to 3 fraction digits, half-up, like Intl.NumberFormat and torph.
        assertEquals("1,234.5", formatNumber(1234.5, locale = Locale.US))
        assertEquals("2", formatNumber(2.0, locale = Locale.US))
        assertEquals("1.235", formatNumber(1.2345, locale = Locale.US))
        assertEquals("1.01", formatNumber(1.005, 2, Locale.US))
    }

    @Test
    fun `non-finite values use the locale's symbols`() {
        for (locale in listOf(Locale.US, Locale.GERMANY, Locale.forLanguageTag("sv-SE"), Locale.forLanguageTag("ru-RU"))) {
            val symbols = DecimalFormatSymbols.getInstance(locale)
            val negativeInfinity = "${symbols.minusSign}${symbols.infinity}"
            for (decimals in listOf(null, 2)) {
                val context = "$locale, decimals=$decimals"
                assertEquals(symbols.naN, formatNumber(Double.NaN, decimals, locale), context)
                assertEquals(symbols.naN, formatNumber(Float.NaN, decimals, locale), context)
                assertEquals(symbols.infinity, formatNumber(Double.POSITIVE_INFINITY, decimals, locale), context)
                assertEquals(symbols.infinity, formatNumber(Float.POSITIVE_INFINITY, decimals, locale), context)
                assertEquals(negativeInfinity, formatNumber(Double.NEGATIVE_INFINITY, decimals, locale), context)
                assertEquals(negativeInfinity, formatNumber(Float.NEGATIVE_INFINITY, decimals, locale), context)
            }
        }
    }
}
