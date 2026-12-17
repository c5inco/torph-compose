package des.c5inco.torph.compose

import androidx.compose.ui.text.*
import des.c5inco.torph.core.MorphLocale as Locale
import des.c5inco.torph.core.Segmenter

private fun segmenter(tag: String, g: String): JsAny = js("new Intl.Segmenter(tag,{granularity:g})")

private fun cuts(segmenter: JsAny, s: String): String =
    js("Array.from(segmenter.segment(s), x=>x.index).join(',')")

public actual class IcuSegmenter actual constructor() : Segmenter {
    private val iterators = mutableMapOf<String, Pair<Locale, JsAny>>()

    private fun ranges(s: String, l: Locale, g: String): List<IntRange> {
        if (s.isEmpty()) return emptyList()
        val iterator =
            iterators[g]?.takeIf { it.first == l }?.second
                ?: segmenter(l.tag, g).also { iterators[g] = l to it }
        return (cuts(iterator, s).split(',').map { it.toInt() } + s.length).zipWithNext { a, b ->
            a until b
        }
    }

    actual override fun graphemes(text: String, locale: Locale): List<IntRange> =
        ranges(text, locale, "grapheme")

    actual override fun words(text: String, locale: Locale): List<IntRange> =
        ranges(text, locale, "word")

    internal actual val pluginCuts: Segmenter = asciiCuts(this)
}

private val clusters = IcuSegmenter()

private fun noInk(cp: Int): Boolean =
    js("""/[\p{Mn}\p{Me}\p{Cf}\p{Cc}\p{Cs}\p{Cn}]/u.test(String.fromCodePoint(cp))""")

internal actual fun fillCharacterBoundingBoxes(
    full: TextLayoutResult,
    range: TextRange,
    array: FloatArray,
    arrayStart: Int,
) {
    if (range.collapsed) return
    val text = full.layoutInput.text.text
    // Wrapped ASCII lines request short slices. Check both neighbours to exclude
    // clusters that cross either boundary (prepend characters or combining marks).
    val neighbours = maxOf(range.min - 1, 0) until minOf(range.max + 1, text.length)
    if (neighbours.all { text[it] in ' '..'~' || text[it] == '\n' }) {
        var end = range.min + 1
        fillClusterBoxes(full, text, range.min, range.max, range.min, end, array, arrayStart,
            next = { ++end }, mayHaveNoInk = { _, _ -> false })
        return
    }
    val spans = clusters.graphemes(text, Locale.ROOT)
    var index = spans.indexOfFirst { range.min in it }
    fillClusterBoxes(
        full,
        text,
        range.min,
        range.max,
        spans[index].first,
        spans[index].last + 1,
        array,
        arrayStart,
        next = { spans[++index].last + 1 },
        mayHaveNoInk = { s, i -> noInk(s.scalarAt(i)) },
    )
}

internal actual fun logMorphDebug(tag: String, message: String) = println(message)

internal actual fun logMorphError(tag: String, message: String, error: Throwable) {
    println(message)
    error.printStackTrace()
}

internal actual fun beginMorphTrace(name: String) {}

internal actual fun endMorphTrace() {}

internal actual fun String.scalarAt(i: Int): Int {
    val c = this[i]
    if (!c.isHighSurrogate() || i + 1 == length || !this[i + 1].isLowSurrogate()) return c.code
    return 65536 + ((c.code - 0xd800) shl 10) + (this[i + 1].code - 0xdc00)
}

internal actual fun scalarSize(cp: Int) = if (cp >= 65536) 2 else 1

internal actual fun singleScalar(s: String) =
    s.isNotEmpty() && scalarSize(s.scalarAt(0)) == s.length

internal actual fun decimalDigit(cp: Int): Boolean =
    js("""/\p{Nd}/u.test(String.fromCodePoint(cp))""")

internal actual fun mark(cp: Int): Boolean = js("""/\p{M}/u.test(String.fromCodePoint(cp))""")
