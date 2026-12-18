// Preserve direct JDK calls in the layout and drawing loops.
@file:Suppress("NOTHING_TO_INLINE")

package des.c5inco.torph.compose

import java.util.Locale

internal actual inline fun needsBidi(content: String) =
    java.text.Bidi.requiresBidi(content.toCharArray(), 0, content.length)

internal actual fun <K, V> maskCache() = LinkedHashMap<K, V>(8, 0.75f, true)

internal actual inline fun clockNs() = System.nanoTime()

internal actual fun millis(ns: Long) = "%.2fms".format(ns / 1_000_000.0)

internal actual inline fun radians(d: Double) = Math.toRadians(d)

internal actual fun systemLocale(): Locale = Locale.getDefault()

internal actual fun rootLocale(): Locale = Locale.ROOT

internal actual fun parseLocale(tag: String): Locale = Locale.forLanguageTag(tag)

internal actual inline fun String.scalarAt(i: Int) = codePointAt(i)

internal actual inline fun scalarSize(cp: Int) = Character.charCount(cp)

internal actual inline fun singleScalar(s: String) = s.codePointCount(0, s.length) == 1

internal actual inline fun digitAtStart(s: String) = Character.digit(s.codePointAt(0), 10)

internal actual inline fun decimalDigit(cp: Int) = Character.isDigit(cp)

internal actual inline fun mark(cp: Int) =
    when (Character.getType(cp)) {
        Character.NON_SPACING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt() -> true
        else -> false
    }

internal actual inline fun glyph(cp: Int) = String(Character.toChars(cp))

internal actual fun <T> unmodifiableList(list: List<T>): List<T> = java.util.Collections.unmodifiableList(list)
