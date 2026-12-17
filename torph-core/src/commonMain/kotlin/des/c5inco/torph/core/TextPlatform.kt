package des.c5inco.torph.core

internal expect fun defaultLocale(): MorphLocale
internal expect fun newNumberId(): Long
internal expect fun newPluginId(name: String): Long
internal expect fun String.scalarAt(i: Int): Int
internal expect fun String.scalarBefore(i: Int): Int
internal expect fun scalarSize(cp: Int): Int
internal expect fun singleScalar(s: String): Boolean
internal expect fun StringBuilder.appendScalar(cp: Int)
internal expect fun letter(cp: Int): Boolean
internal expect fun decimalDigit(cp: Int): Boolean
internal expect fun letterOrDigit(cp: Int): Boolean
internal expect fun space(cp: Int): Boolean
internal expect fun currency(cp: Int): Boolean
internal expect fun control(cp: Int): Boolean
internal expect fun mark(cp: Int): Boolean
internal expect fun spacingOrEnclosing(cp: Int): Boolean
internal expect fun shapingLetterOrMark(cp: Int): Boolean
