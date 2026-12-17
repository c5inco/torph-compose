package des.c5inco.torph.core

internal actual fun testLocale(tag: String): MorphLocale = java.util.Locale.forLanguageTag(tag)
