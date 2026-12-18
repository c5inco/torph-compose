package des.c5inco.torph.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.*
import des.c5inco.torph.core.MorphLocale

internal expect class BidiRangeBounds() {
    fun bounds(full: TextLayoutResult, start: Int, end: Int): androidx.compose.ui.geometry.Rect
}

internal expect fun needsBidi(content: String): Boolean

@Composable internal expect fun rememberSharedTextMeasurer(): TextMeasurer

internal expect fun MorphEase.Spring.timing(): SpringTiming

internal expect fun <K, V> maskCache(): LinkedHashMap<K, V>

internal expect fun clockNs(): Long

internal expect fun millis(ns: Long): String

internal expect fun radians(d: Double): Double

internal expect fun systemLocale(): MorphLocale

internal expect fun rootLocale(): MorphLocale

internal expect fun parseLocale(tag: String): MorphLocale

internal expect fun String.scalarAt(i: Int): Int

internal expect fun scalarSize(cp: Int): Int

internal expect fun singleScalar(s: String): Boolean

internal expect fun digitAtStart(s: String): Int

internal expect fun decimalDigit(cp: Int): Boolean

internal expect fun mark(cp: Int): Boolean

internal expect fun glyph(cp: Int): String

internal expect fun <T> unmodifiableList(list: List<T>): List<T>
