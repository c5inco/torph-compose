package des.c5inco.torph.core

import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

// Affinity has no locale. Recognize grouping and decimal marks here; the locale selects the pivot.
private const val CORE_SEPARATORS = ".,'\u2019\u00A0\u202F\u2009\u2007\u060C\u066B\u066C"
private const val PREFIX_CHARS = "+-\u2212(#\u061C\u200E\u200F"
private const val SUFFIX_CHARS = "%\u066A.,!?:;)\"'\u201D\u2019\u061C\u200E\u200F"
private const val MAGNITUDE_JUMP = 3
private const val MINTED_NUMBER_PREFIX = "\u0000n"

private val nextNumberId = AtomicLong(0L)

private fun mintNumberId(): String = "$MINTED_NUMBER_PREFIX${nextNumberId.getAndIncrement()}"

private fun isDigit(str: String): Boolean =
    str.codePointCount(0, str.length) == 1 && Character.isDigit(str.codePointAt(0))

private fun isSeparator(cp: Int): Boolean = cp <= 0xFFFF && cp.toChar() in CORE_SEPARATORS

private fun isAffix(cp: Int, set: String): Boolean =
    (cp <= 0xFFFF && cp.toChar() in set) || Character.getType(cp) == Character.CURRENCY_SYMBOL.toInt()

private fun hasDigit(value: String): Boolean = value.indices.any { Character.isDigit(value.codePointAt(it)) }

/** What remains of [word] once its decimal digits and numeric separators are stripped. */
private fun numericSkeleton(word: String): String {
    val out = StringBuilder(word.length)
    var i = 0
    while (i < word.length) {
        val cp = word.codePointAt(i)
        if (!Character.isDigit(cp) && !isSeparator(cp)) out.appendCodePoint(cp)
        i += Character.charCount(cp)
    }
    return out.toString()
}

/**
 * True when [word] is a numeric quantity: optional prefix/suffix affixes (signs, currency symbols,
 * punctuation) wrapping a core that starts and ends with a Unicode decimal digit and contains
 * only decimal digits and numeric separators.
 *
 * Intentionally strict so identifiers like `"v1.2.3"` and dates like `"2024-01-01"` stay plain text.
 */
public fun isNumericWord(word: String): Boolean {
    var start = 0
    var end = word.length

    while (start < end) {
        val cp = word.codePointAt(start)
        if (!isAffix(cp, PREFIX_CHARS)) break
        start += Character.charCount(cp)
    }
    while (end > start) {
        val cp = word.codePointBefore(end)
        if (!isAffix(cp, SUFFIX_CHARS)) break
        end -= Character.charCount(cp)
    }

    if (start >= end) return false
    if (!Character.isDigit(word.codePointAt(start)) || !Character.isDigit(word.codePointBefore(end))) return false

    while (start < end) {
        val cp = word.codePointAt(start)
        if (!Character.isDigit(cp) && !isSeparator(cp)) return false
        start += Character.charCount(cp)
    }
    return true
}

/** The locale's decimal separator — the pivot place matching aligns around. */
internal fun decimalSeparator(locale: Locale): String =
    NumberSymbols.forLocale(locale).decimalSeparator.toString()

/**
 * Segments a numeric string [value] into one [MorphSegment] per character, tagging digits with
 * [NumbersCutter.DIGIT] and other characters with [NumbersCutter.SYMBOL].
 *
 * When [previous] is given, characters are matched by caret position if [cursorIndex] is provided,
 * otherwise by place value around [decimalChar].
 */
internal fun segmentNumber(
    value: String,
    previous: List<MorphSegment>? = null,
    cursorIndex: Int? = null,
    decimalChar: String = ".",
    budget: CellBudget? = null,
    mintId: () -> String = ::mintNumberId,
): List<MorphSegment> {
    if (value.isEmpty()) return emptyList()

    val chars = ArrayList<String>(value.length)
    val offsets = IntArray(value.length)
    var count = 0
    var i = 0
    while (i < value.length) {
        val cp = value.codePointAt(i)
        val len = Character.charCount(cp)
        offsets[count] = i
        chars.add(value.substring(i, i + len))
        count++
        i += len
    }

    val alloc = IdAllocator()
    if (previous != null) {
        for (seg in previous) alloc.reserve(seg.id)
    }

    fun takeFreshId(): String {
        val raw = mintId().ifEmpty { mintNumberId() }
        return alloc.take(raw)
    }

    if (previous.isNullOrEmpty()) {
        return List(chars.size) { k ->
            val ch = chars[k]
            MorphSegment(id = takeFreshId(), text = ch, index = offsets[k], kind = classifyNumberKind(ch))
        }
    }

    val oldChars = previous.map { it.text }
    val matches = if (cursorIndex != null) {
        cursorMatch(oldChars, chars, offsets, cursorIndex, decimalChar)
    } else {
        placeMatch(oldChars, chars, decimalChar, budget)
    }

    val result = ArrayList<MorphSegment>(chars.size)
    for (k in chars.indices) {
        val ch = chars[k]
        val kind = classifyNumberKind(ch)
        val oldIdx = matches[k]
        val id = if (oldIdx >= 0) previous[oldIdx].id else takeFreshId()
        result.add(MorphSegment(id = id, text = ch, index = offsets[k], kind = kind))
    }
    return result
}

private fun classifyNumberKind(char: String): String =
    if (isDigit(char)) NumbersCutter.DIGIT else NumbersCutter.SYMBOL

private fun isGrouping(char: String, decimalChar: String): Boolean =
    char != decimalChar && char.length == 1 && char[0] in CORE_SEPARATORS

private fun cursorMatch(
    oldChars: List<String>,
    newChars: List<String>,
    newOffsets: IntArray,
    cursor: Int,
    decimalChar: String,
): IntArray {
    val matches = IntArray(newChars.size) { -1 }
    val oldKept = keptIndices(oldChars, decimalChar)
    val newKept = keptIndices(newChars, decimalChar)

    var keptCursor = 0
    while (keptCursor < newKept.size && newOffsets[newKept[keptCursor]] < cursor) {
        keptCursor++
    }

    val lenDiff = newKept.size - oldKept.size
    if (lenDiff > 0) {
        val editStart = keptCursor - lenDiff
        val prefixEnd = minOf(editStart, oldKept.size)
        for (i in 0 until prefixEnd) {
            matches[newKept[i]] = oldKept[i]
        }
        for (i in keptCursor until newKept.size) {
            val oldIdx = i - lenDiff
            if (oldIdx in oldKept.indices) {
                matches[newKept[i]] = oldKept[oldIdx]
            }
        }
    } else if (lenDiff < 0) {
        val prefixEnd = minOf(keptCursor, newKept.size)
        for (i in 0 until prefixEnd) {
            matches[newKept[i]] = oldKept[i]
        }
        for (i in keptCursor until newKept.size) {
            val oldIdx = i - lenDiff
            if (oldIdx in oldKept.indices) {
                matches[newKept[i]] = oldKept[oldIdx]
            }
        }
    } else {
        for (i in newKept.indices) {
            if (newChars[newKept[i]] == oldChars[oldKept[i]]) {
                matches[newKept[i]] = oldKept[i]
            }
        }
    }

    // Paired from the units end so the thousands separator stays the thousands separator.
    val oldSeps = groupingIndices(oldChars, decimalChar)
    val newSeps = groupingIndices(newChars, decimalChar)
    val sepPairs = minOf(oldSeps.size, newSeps.size)
    for (k in 1..sepPairs) {
        val oldIdx = oldSeps[oldSeps.size - k]
        val newIdx = newSeps[newSeps.size - k]
        if (oldChars[oldIdx] == newChars[newIdx]) {
            matches[newIdx] = oldIdx
        }
    }

    return matches
}

private fun keptIndices(chars: List<String>, decimalChar: String): IntArray {
    var count = 0
    for (i in chars.indices) if (!isGrouping(chars[i], decimalChar)) count++
    val out = IntArray(count)
    var p = 0
    for (i in chars.indices) if (!isGrouping(chars[i], decimalChar)) out[p++] = i
    return out
}

private fun groupingIndices(chars: List<String>, decimalChar: String): IntArray {
    var count = 0
    for (i in chars.indices) if (isGrouping(chars[i], decimalChar)) count++
    val out = IntArray(count)
    var p = 0
    for (i in chars.indices) if (isGrouping(chars[i], decimalChar)) out[p++] = i
    return out
}

private fun placeMatch(
    oldChars: List<String>,
    newChars: List<String>,
    decimalChar: String,
    budget: CellBudget?,
): IntArray {
    val matches = IntArray(newChars.size) { -1 }

    var start = 0
    while (
        start < oldChars.size &&
        start < newChars.size &&
        oldChars[start] == newChars[start] &&
        !isDigit(oldChars[start])
    ) {
        matches[start] = start
        start++
    }

    var oldEnd = oldChars.size
    var newEnd = newChars.size
    while (
        oldEnd > start &&
        newEnd > start &&
        oldChars[oldEnd - 1] == newChars[newEnd - 1] &&
        !isDigit(oldChars[oldEnd - 1])
    ) {
        matches[newEnd - 1] = oldEnd - 1
        oldEnd--
        newEnd--
    }

    val oldPivot = findPivot(oldChars, start, oldEnd, decimalChar)
    val newPivot = findPivot(newChars, start, newEnd, decimalChar)

    val oldDigits = integerDigits(oldChars, start, oldPivot)
    val newDigits = integerDigits(newChars, start, newPivot)

    if (oldDigits > 0 && newDigits > 0 && abs(oldDigits - newDigits) >= MAGNITUDE_JUMP) {
        return matches
    }

    fun matchSeparator(oldIndex: Int, newIndex: Int) {
        val ch = oldChars[oldIndex]
        if (isDigit(ch)) return
        if (ch == newChars[newIndex]) matches[newIndex] = oldIndex
    }

    fun matchDigits(
        oldFrom: Int,
        oldTo: Int,
        newFrom: Int,
        newTo: Int,
        towardsPivot: Boolean,
    ): Boolean {
        val oldIndices = digitIndices(oldChars, oldFrom, oldTo)
        val newIndices = digitIndices(newChars, newFrom, newTo)

        if (oldIndices.size == newIndices.size || !towardsPivot) {
            val pairs = minOf(oldIndices.size, newIndices.size)
            for (k in 0 until pairs) {
                val oi = oldIndices[k]
                val ni = newIndices[k]
                if (oldChars[oi] == newChars[ni]) matches[ni] = oi
            }
            return false
        }

        // Guard against huge or many numeric strings: past the shared cell budget, fall back to
        // linear units-aligned matching without allocating a DP table.
        val limit = if (budget != null) minOf(MAX_LCS_CELLS, budget.remaining.coerceAtLeast(0L)) else MAX_LCS_CELLS
        val cells = (oldIndices.size.toLong() + 1L) * (newIndices.size.toLong() + 1L)
        if (cells > limit) {
            val pairs = minOf(oldIndices.size, newIndices.size)
            for (k in 1..pairs) {
                val oi = oldIndices[oldIndices.size - k]
                val ni = newIndices[newIndices.size - k]
                if (oldChars[oi] == newChars[ni]) matches[ni] = oi
            }
            return false
        }

        // Reversed so the subsequence walk resolves ties from the units end.
        val oldRun = List(oldIndices.size) { k -> oldChars[oldIndices[oldIndices.size - 1 - k]] }
        val newRun = List(newIndices.size) { k -> newChars[newIndices[newIndices.size - 1 - k]] }
        val (ai, bi) = lcsIndices(oldRun, newRun, budget = budget)

        for (k in ai.indices) {
            val oi = oldIndices[oldIndices.size - 1 - ai[k]]
            val ni = newIndices[newIndices.size - 1 - bi[k]]
            matches[ni] = oi
        }
        return ai.isNotEmpty()
    }

    val reshaped = matchDigits(start, oldPivot, start, newPivot, towardsPivot = true)
    if (!reshaped) {
        var k = 1
        while (oldPivot - k >= start && newPivot - k >= start) {
            matchSeparator(oldPivot - k, newPivot - k)
            k++
        }
    }

    if (oldPivot < oldEnd && newPivot < newEnd) {
        matches[newPivot] = oldPivot
        var k = 1
        while (oldPivot + k < oldEnd && newPivot + k < newEnd) {
            matchSeparator(oldPivot + k, newPivot + k)
            k++
        }
        matchDigits(oldPivot + 1, oldEnd, newPivot + 1, newEnd, towardsPivot = false)
    }

    return matches
}

private fun digitIndices(chars: List<String>, from: Int, to: Int): IntArray {
    var count = 0
    for (i in from until to) if (isDigit(chars[i])) count++
    val out = IntArray(count)
    var p = 0
    for (i in from until to) if (isDigit(chars[i])) out[p++] = i
    return out
}

private fun integerDigits(chars: List<String>, start: Int, pivot: Int): Int {
    var count = 0
    for (i in start until pivot) if (isDigit(chars[i])) count++
    return count
}

private fun findPivot(chars: List<String>, start: Int, end: Int, decimalChar: String): Int {
    for (i in end - 1 downTo start) {
        if (chars[i] == decimalChar) return i
    }
    return end
}

/**
 * Cutting and matching half of upstream torph's built-in `numbers()` plugin.
 *
 * Claims numeric quantities, pairs them positionally across a sentence via token `"#"`, gives
 * matching numeric skeletons affinity `1.0`, and aligns digits and separators by place value
 * (or caret position when [SegmentContext.cursor] is provided).
 */
public object NumbersCutter : MorphCutter {
    /** Segment kind for digits inside a claimed number. */
    internal const val DIGIT: String = "digit"

    /** Segment kind for symbols (currency, separators, signs, percent) inside a claimed number. */
    internal const val SYMBOL: String = "symbol"

    override val name: String = "numbers"
    override val groupedDigits: Boolean = true

    override fun touches(value: String): Boolean = hasDigit(value)

    override fun claim(word: String, context: ClaimContext): Boolean = isNumericWord(word)

    override fun segment(word: String, context: SegmentContext): List<MorphSegment> =
        segmentNumber(
            value = word,
            previous = context.previous?.let { context.split() },
            cursorIndex = context.cursor,
            decimalChar = decimalSeparator(context.locale),
            budget = context.cellBudget,
            mintId = { context.id() },
        )

    override fun token(word: String): String = "#"

    override fun affinity(from: String, to: String): Double? =
        if ((hasDigit(from) || hasDigit(to)) && numericSkeleton(from) == numericSkeleton(to)) {
            1.0
        } else {
            null
        }
}
