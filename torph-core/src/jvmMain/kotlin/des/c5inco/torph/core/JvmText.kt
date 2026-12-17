// Keep scalar operations as direct JDK calls in the segmentation loops.
@file:Suppress("NOTHING_TO_INLINE")

package des.c5inco.torph.core

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

private val pluginCounters = ConcurrentHashMap<String, AtomicLong>()

private val shapingComplexScripts: Set<Character.UnicodeScript> = buildSet {
    for (name in shapingScripts()) {
        try {
            add(Character.UnicodeScript.valueOf(name))
        } catch (_: IllegalArgumentException) {
            // Script not present in older JVM/Android Unicode versions.
        }
    }
}
private val numberIds = AtomicLong(0L)

internal actual fun newNumberId() = numberIds.getAndIncrement()

internal actual fun newPluginId(name: String) =
    pluginCounters.computeIfAbsent(name) { AtomicLong(0L) }.getAndIncrement()

internal actual inline fun defaultLocale(): MorphLocale = java.util.Locale.getDefault()

internal actual inline fun String.scalarAt(i: Int) = codePointAt(i)

internal actual inline fun String.scalarBefore(i: Int) = codePointBefore(i)

internal actual inline fun scalarSize(cp: Int) = Character.charCount(cp)

internal actual inline fun singleScalar(s: String) = s.codePointCount(0, s.length) == 1

internal actual inline fun StringBuilder.appendScalar(cp: Int) {
    appendCodePoint(cp)
}

internal actual inline fun letter(cp: Int) = Character.isLetter(cp)

internal actual inline fun decimalDigit(cp: Int) = Character.isDigit(cp)

internal actual inline fun letterOrDigit(cp: Int) = Character.isLetterOrDigit(cp)

internal actual inline fun space(cp: Int) = Character.isWhitespace(cp)

internal actual inline fun currency(cp: Int) =
    Character.getType(cp) == Character.CURRENCY_SYMBOL.toInt()

internal actual inline fun control(cp: Int) =
    when (Character.getType(cp)) {
        Character.CONTROL.toInt(),
        Character.LINE_SEPARATOR.toInt(),
        Character.PARAGRAPH_SEPARATOR.toInt() -> true
        else -> false
    }

internal actual inline fun mark(cp: Int) =
    when (Character.getType(cp)) {
        Character.NON_SPACING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt() -> true
        else -> false
    }

internal actual inline fun spacingOrEnclosing(cp: Int) =
    when (Character.getType(cp)) {
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt() -> true
        else -> false
    }

internal actual fun shapingLetterOrMark(cp: Int) =
    (letter(cp) || mark(cp)) &&
        try {
            Character.UnicodeScript.of(cp) in shapingComplexScripts
        } catch (_: IllegalArgumentException) {
            false
        }
