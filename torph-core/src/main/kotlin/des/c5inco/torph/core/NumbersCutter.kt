package des.c5inco.torph.core

import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

private const val CORE_SEPARATORS = ".,'\u00A0\u202F\u2009\u2007"
private const val PREFIX_CHARS = "+-\u2212(#"
private const val SUFFIX_CHARS = "%.,!?:;)\"'\u201D\u2019"
private const val MAGNITUDE_JUMP = 3
private const val MINTED_NUMBER_PREFIX = "\u0000n"

private val nextNumberId = AtomicLong(0L)

private fun mintNumberId(): String = "$MINTED_NUMBER_PREFIX${nextNumberId.getAndIncrement()}"

private fun isAsciiDigit(ch: Char): Boolean = ch in '0'..'9'

private fun isAsciiDigit(str: String): Boolean = str.length == 1 && isAsciiDigit(str[0])

private fun isAffix(cp: Int, set: String): Boolean =
    (cp <= 0xFFFF && cp.toChar() in set) || Character.getType(cp) == Character.CURRENCY_SYMBOL.toInt()

/** True when [value] contains at least one ASCII digit (`0`–`9`). */
public fun hasDigit(value: String): Boolean {
    for (i in value.indices) {
        if (isAsciiDigit(value[i])) return true
    }
    return false
}

/** What remains of [word] once its ASCII digits and numeric separators are stripped (for example `"$"`, `"%"`, `"()"`). */
public fun numericSkeleton(word: String): String {
    val out = StringBuilder(word.length)
    for (i in word.indices) {
        val ch = word[i]
        if (!isAsciiDigit(ch) && ch !in CORE_SEPARATORS) out.append(ch)
    }
    return out.toString()
}

/**
 * True when [word] is a numeric quantity: optional prefix/suffix affixes (signs, currency symbols,
 * punctuation) wrapping a core that starts and ends with an ASCII digit and contains only ASCII
 * digits and numeric separators.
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
    if (!isAsciiDigit(word[start]) || !isAsciiDigit(word[end - 1])) return false

    for (i in start until end) {
        val ch = word[i]
        if (!isAsciiDigit(ch) && ch !in CORE_SEPARATORS) return false
    }
    return true
}

/** The locale's decimal separator — the pivot place matching aligns around. */
public fun decimalSeparator(locale: Locale): String =
    NumberSymbols.forLocale(locale).decimalSeparator.toString()

/**
 * Segments a numeric string [value] into one [MorphSegment] per character, tagging digits with
 * [NumbersCutter.DIGIT] and other characters with [NumbersCutter.SYMBOL].
 *
 * When [previous] is given, characters are matched by caret position if [cursorIndex] is provided,
 * otherwise by place value around [decimalChar].
 */
public fun segmentNumber(
    value: String,
    previous: List<MorphSegment>? = null,
    cursorIndex: Int? = null,
    decimalChar: String = ".",
    mintId: () -> String = ::mintNumberId,
): List<MorphSegment> = segmentNumberInternal(value, previous, cursorIndex, decimalChar, mintId, budget = null)

internal fun segmentNumberInternal(
    value: String,
    previous: List<MorphSegment>? = null,
    cursorIndex: Int? = null,
    decimalChar: String = ".",
    mintId: () -> String = ::mintNumberId,
    budget: CellBudget? = null,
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

    if (previous.isNullOrEmpty()) {
        return List(chars.size) { k ->
            val ch = chars[k]
            MorphSegment(id = mintId(), text = ch, index = offsets[k], kind = classifyNumberKind(ch))
        }
    }

    val oldChars = previous.map { it.text }
    val matches = if (cursorIndex != null) {
        cursorMatch(oldChars, chars, offsets, cursorIndex, decimalChar)
    } else {
        placeMatch(oldChars, chars, decimalChar, budget)
    }

    val usedIds = HashSet<String>(chars.size * 2)
    for (oldIdx in matches) {
        if (oldIdx >= 0) usedIds.add(previous[oldIdx].id)
    }

    val result = ArrayList<MorphSegment>(chars.size)
    for (k in chars.indices) {
        val ch = chars[k]
        val kind = classifyNumberKind(ch)
        val oldIdx = matches[k]
        if (oldIdx >= 0) {
            result.add(MorphSegment(id = previous[oldIdx].id, text = ch, index = offsets[k], kind = kind))
        } else {
            var id = mintId()
            while (id in usedIds) id = mintId()
            usedIds.add(id)
            result.add(MorphSegment(id = id, text = ch, index = offsets[k], kind = kind))
        }
    }
    return result
}

private fun classifyNumberKind(char: String): String =
    if (isAsciiDigit(char)) NumbersCutter.DIGIT else NumbersCutter.SYMBOL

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
        !isAsciiDigit(oldChars[start])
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
        !isAsciiDigit(oldChars[oldEnd - 1])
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
        if (isAsciiDigit(ch)) return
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
    for (i in from until to) if (isAsciiDigit(chars[i])) count++
    val out = IntArray(count)
    var p = 0
    for (i in from until to) if (isAsciiDigit(chars[i])) out[p++] = i
    return out
}

private fun integerDigits(chars: List<String>, start: Int, pivot: Int): Int {
    var count = 0
    for (i in start until pivot) if (isAsciiDigit(chars[i])) count++
    return count
}

private fun findPivot(chars: List<String>, start: Int, end: Int, decimalChar: String): Int {
    for (i in end - 1 downTo start) {
        if (chars[i] == decimalChar) return i
    }
    return end
}

private fun asNumberSegments(segments: List<MorphSegment>): List<MorphSegment> =
    segments.map { seg ->
        if (seg.kind == NumbersCutter.DIGIT || seg.kind == NumbersCutter.SYMBOL) {
            seg
        } else {
            seg.copy(kind = classifyNumberKind(seg.text))
        }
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
    public const val DIGIT: String = "digit"

    /** Segment kind for symbols (currency, separators, signs, percent) inside a claimed number. */
    public const val SYMBOL: String = "symbol"

    override val name: String = "numbers"

    override fun touches(value: String): Boolean = hasDigit(value)

    override fun claim(word: String, context: ClaimContext): Boolean = isNumericWord(word)

    override fun segment(word: String, context: SegmentContext): List<MorphSegment> {
        val prev = context.previous
        return if (prev != null) {
            segmentNumberInternal(
                value = word,
                previous = asNumberSegments(context.split()),
                cursorIndex = context.cursor,
                decimalChar = decimalSeparator(context.locale),
                mintId = { context.id() },
                budget = context.cellBudget,
            )
        } else {
            segmentNumberInternal(
                value = word,
                previous = null,
                cursorIndex = null,
                decimalChar = ".",
                mintId = { context.id() },
                budget = context.cellBudget,
            )
        }
    }

    override fun token(word: String): String = "#"

    override fun affinity(from: String, to: String): Double? =
        if ((hasDigit(from) || hasDigit(to)) && numericSkeleton(from) == numericSkeleton(to)) {
            1.0
        } else {
            null
        }
}
