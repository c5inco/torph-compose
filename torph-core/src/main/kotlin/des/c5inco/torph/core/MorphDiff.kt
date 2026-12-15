package des.c5inco.torph.core

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

private const val PLUGIN_MINT_PREFIX = "\u0000pm"
private const val PLUGIN_DERIVED_PREFIX = "\u0000pd"
private const val MIN_SIMILARITY = 0.4
private const val MAX_MORPH_PAIRINGS = 2_500L
internal const val MAX_LCS_CELLS: Long = 1_000_000L
private const val INLINE_KEY_MAX_LEN = 32

private val pluginCounters = ConcurrentHashMap<String, AtomicLong>()

private val shapingComplexScripts: Set<Character.UnicodeScript> = buildSet {
    val names = arrayOf(
        // Right-to-left & cursive joining scripts
        "ARABIC", "SYRIAC", "NKO", "MANDAIC", "ADLAM", "HANIFI_ROHINGYA",
        "THAANA", "SAMARITAN", "HEBREW", "MONGOLIAN", "PHAGS_PA",
        // Indic / Brahmic & Southeast Asian scripts requiring contextual shaping or reordering
        "DEVANAGARI", "BENGALI", "GURMUKHI", "GUJARATI", "ORIYA",
        "TAMIL", "TELUGU", "KANNADA", "MALAYALAM", "SINHALA",
        "THAI", "LAO", "KHMER", "MYANMAR", "TIBETAN",
        "JAVANESE", "BALINESE", "SUNDANESE", "TAI_THAM", "CHAM",
        "BUGINESE", "LEPCHA", "LIMBU", "MEETEI_MAYEK", "SAURASHTRA",
        "SYLOTI_NAGRI", "KAITHI", "CHAKMA", "SHARADA", "TAKRI",
        "GRANTHA", "KHOJKI", "MODI", "SIDDHAM", "TIRHUTA",
        "AHOM", "NEWA", "DOGRA", "MASARAM_GONDI", "GUNJALA_GONDI",
        "NANDINAGARI", "KAWI", "REJANG", "BATAK", "TAGALOG",
        "HANUNOO", "BUHID", "TAGBANWA", "MAKASAR",
    )
    for (name in names) {
        try {
            add(Character.UnicodeScript.valueOf(name))
        } catch (_: IllegalArgumentException) {
            // Script not present in older JVM/Android Unicode versions.
        }
    }
}

/**
 * Default dependency-free [Segmenter] for [segmentMorph] and [diffMorph].
 *
 * Unlike the legacy [SimpleSegmenter] (which is kept untouched for [segmentText]), this segmenter
 * implements UAX #29 core grapheme rules (CRLF, control breaks, Hangul jamo composition, regional
 * indicator pairs, tag-sequence subdivision flags, combining/spacing/enclosing marks, ZWNJ, and
 * `ZWJ × Extended_Pictographic` without swallowing following spaces) and keeps shaping marks and
 * joiners attached to their words. On Android, prefer an ICU-backed [Segmenter] in production.
 */
public object MorphSegmenter : Segmenter {
    override fun graphemes(text: String, locale: Locale): List<IntRange> {
        val out = ArrayList<IntRange>(text.length)
        var i = 0
        while (i < text.length) {
            val start = i
            val cp = text.codePointAt(i)
            i = advanceGrapheme(text, i + Character.charCount(cp), cp)
            out.add(start until i)
        }
        return out
    }

    override fun words(text: String, locale: Locale): List<IntRange> {
        val out = ArrayList<IntRange>()
        var i = 0
        while (i < text.length) {
            val start = i
            val cp = text.codePointAt(i)
            val cls = classify(cp)
            val gEnd = advanceGrapheme(text, i + Character.charCount(cp), cp)
            i = gEnd
            if (cls == 0) {
                while (i < text.length) {
                    val next = text.codePointAt(i)
                    if (classify(next) != 0) break
                    i = advanceGrapheme(text, i + Character.charCount(next), next)
                }
            } else if (cls == 1 && cp != '\r'.code && cp != '\n'.code) {
                while (i < text.length) {
                    val next = text.codePointAt(i)
                    if (classify(next) != 1 || next == '\r'.code || next == '\n'.code) break
                    val nextGEnd = advanceGrapheme(text, i + Character.charCount(next), next)
                    if (nextGEnd != i + Character.charCount(next)) break
                    i = nextGEnd
                }
            }
            out.add(start until i)
        }
        return out
    }

    private fun advanceGrapheme(text: String, pos: Int, firstCp: Int): Int {
        var i = pos
        // GB3 / GB4: CR×LF stays together; CR, LF, and Control break immediately.
        if (firstCp == '\r'.code) {
            if (i < text.length && text[i] == '\n') i++
            return i
        }
        if (firstCp == '\n'.code || isControl(firstCp)) return i

        // GB9b: Prepend characters stay attached to the following non-control base.
        var baseCp = firstCp
        while (isPrepend(baseCp) && i < text.length) {
            val next = text.codePointAt(i)
            if (next == '\r'.code || next == '\n'.code || isControl(next)) return i
            i += Character.charCount(next)
            baseCp = next
        }

        // GB6 / GB7 / GB8: Hangul jamo syllable composition (L, V, T, LV, LVT).
        var hangul = hangulClass(baseCp)
        if (hangul != HANGUL_NONE) {
            while (i < text.length) {
                val next = text.codePointAt(i)
                val nextH = hangulClass(next)
                val join = when (hangul) {
                    HANGUL_L -> nextH == HANGUL_L || nextH == HANGUL_V || nextH == HANGUL_LV || nextH == HANGUL_LVT
                    HANGUL_LV, HANGUL_V -> nextH == HANGUL_V || nextH == HANGUL_T
                    HANGUL_LVT, HANGUL_T -> nextH == HANGUL_T
                    else -> false
                }
                if (!join) break
                i += Character.charCount(next)
                hangul = nextH
            }
        }

        // GB12 / GB13: pair consecutive Regional Indicators.
        if (baseCp in 0x1F1E6..0x1F1FF && i < text.length) {
            val next = text.codePointAt(i)
            if (next in 0x1F1E6..0x1F1FF) i += Character.charCount(next)
        }

        // GB9 / GB9a / GB11: Extend, SpacingMark, tag sequences, ZWNJ, and Extended_Pictographic Extend* ZWJ × Extended_Pictographic.
        var pictographChain = isExtendedPictographic(baseCp)
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (!isGraphemeExtend(cp)) break
            i += Character.charCount(cp)
            if (cp == 0x200D) {
                if (pictographChain && i < text.length) {
                    val after = text.codePointAt(i)
                    if (isExtendedPictographic(after)) {
                        i += Character.charCount(after)
                        continue
                    }
                }
                pictographChain = false
            }
        }
        return i
    }

    private fun isPrepend(cp: Int): Boolean =
        cp in 0x0600..0x0605 || cp == 0x06DD || cp == 0x070F ||
            cp in 0x0890..0x0891 || cp == 0x08E2 ||
            cp == 0x110BD || cp == 0x110CD ||
            cp in 0x111C2..0x111C3 || cp == 0x1193F || cp == 0x11941 ||
            cp == 0x11A3A || cp in 0x11A84..0x11A89 || cp == 0x11D46 || cp == 0x11F02

    private fun isControl(cp: Int): Boolean {
        if (cp == 0x200C || cp == 0x200D || isPrepend(cp)) return false
        val type = Character.getType(cp)
        return type == Character.CONTROL.toInt() ||
            type == Character.LINE_SEPARATOR.toInt() ||
            type == Character.PARAGRAPH_SEPARATOR.toInt()
    }

    private fun isGraphemeExtend(cp: Int): Boolean {
        val type = Character.getType(cp)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            cp in 0xFE00..0xFE0F ||
            cp in 0xE0100..0xE01EF ||
            cp in 0x1F3FB..0x1F3FF ||
            cp in 0xE0020..0xE007F ||
            cp == 0xFF9E || cp == 0xFF9F ||
            cp == 0x200C ||
            cp == 0x200D
    }

    private fun isExtendedPictographic(cp: Int): Boolean {
        if (cp < 0x80) return false
        return cp in 0x1F000..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0x2300..0x23FF ||
            cp in 0x2B00..0x2BFF ||
            cp == 0x00A9 || cp == 0x00AE ||
            cp == 0x203C || cp == 0x2049 ||
            cp == 0x2122 || cp == 0x2139 ||
            cp in 0x2194..0x21AA ||
            cp == 0x2934 || cp == 0x2935 ||
            cp == 0x3030 || cp == 0x303D ||
            cp == 0x3297 || cp == 0x3299
    }

    private fun hangulClass(cp: Int): Int = when {
        cp in 0x1100..0x115F || cp in 0xA960..0xA97C -> HANGUL_L
        cp in 0x1160..0x11A7 || cp in 0xD7B0..0xD7C6 -> HANGUL_V
        cp in 0x11A8..0x11FF || cp in 0xD7CB..0xD7FB -> HANGUL_T
        cp in 0xAC00..0xD7A3 -> if ((cp - 0xAC00) % 28 == 0) HANGUL_LV else HANGUL_LVT
        else -> HANGUL_NONE
    }

    private fun classify(cp: Int): Int {
        val type = Character.getType(cp)
        return when {
            Character.isLetterOrDigit(cp) ||
                type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt() ||
                cp == 0x200C || cp == 0x200D ||
                cp == 0x0640 || cp == 0x180A || cp == 0x180E ||
                cp == '\''.code || cp == 0x2019 -> 0
            Character.isWhitespace(cp) || cp == 0x00A0 -> 1
            else -> 2
        }
    }

    private const val HANGUL_NONE = 0
    private const val HANGUL_L = 1
    private const val HANGUL_V = 2
    private const val HANGUL_T = 3
    private const val HANGUL_LV = 4
    private const val HANGUL_LVT = 5
}

private fun isMarkType(type: Int): Boolean =
    type == Character.NON_SPACING_MARK.toInt() ||
        type == Character.COMBINING_SPACING_MARK.toInt() ||
        type == Character.ENCLOSING_MARK.toInt()

private fun isWordExtender(cp: Int): Boolean =
    isMarkType(Character.getType(cp)) ||
        cp == 0x200C || cp == 0x200D ||
        cp == 0x0640 || cp == 0x180A || cp == 0x180E

private fun isSpacingOrEnclosingBreakChar(cp: Int): Boolean {
    val type = Character.getType(cp)
    return type == Character.COMBINING_SPACING_MARK.toInt() ||
        type == Character.ENCLOSING_MARK.toInt() ||
        cp == 0x200C || cp == 0x200D
}

/** True when any letter, combining mark, or cursive extender in [text]`[start, end)` belongs to a script needing contextual shaping. */
private fun containsComplexScript(text: String, start: Int = 0, end: Int = text.length): Boolean {
    var i = start
    while (i < end) {
        if (text[i] < '\u0080') {
            i++
            continue
        }
        val cp = text.codePointAt(i)
        if (cp == 0x0640 || cp == 0x180A || cp == 0x180E) return true
        val type = Character.getType(cp)
        if (Character.isLetter(cp) || isMarkType(type)) {
            val complex = try {
                Character.UnicodeScript.of(cp) in shapingComplexScripts
            } catch (_: IllegalArgumentException) {
                false
            }
            if (complex) return true
        }
        i += Character.charCount(cp)
    }
    return false
}

internal class CellBudget(var remaining: Long = MAX_LCS_CELLS) {
    var cellsUsed: Long = 0L
        private set

    fun consume(cells: Long) {
        remaining -= cells
        cellsUsed += cells
    }
}

internal class IdAllocator {
    private val used = HashSet<String>()
    private val nextSuffix = HashMap<String, Int>()
    var suffixProbes: Long = 0L
        private set

    fun reserve(id: String) {
        used.add(id)
    }

    fun has(id: String): Boolean = id in used

    fun take(base: String, held: Set<String>? = null): String {
        if (isFree(base, held)) {
            used.add(base)
            return base
        }
        var i = nextSuffix[base] ?: 1
        while (true) {
            suffixProbes++
            val candidate = "$base~$i"
            if (isFree(candidate, held)) {
                used.add(candidate)
                nextSuffix[base] = i + 1
                return candidate
            }
            i++
        }
    }

    /**
     * Allocates into [staged] without mutating [used] until commit. Prefers any unused id in
     * [allowedOldIds] matching [base] or `$base~N` before consulting the fresh suffix cursor, and
     * caches skips over permanently blocked (`used` / `held`) ids so declined cuts stay O(n).
     */
    fun takeStaged(
        base: String,
        staged: MutableSet<String>,
        stagedNextSuffix: MutableMap<String, Int>,
        held: Set<String>?,
        allowedOldIds: Set<String>?,
    ): String {
        if (!allowedOldIds.isNullOrEmpty()) {
            if (base in allowedOldIds && base !in used && base !in staged) {
                staged.add(base)
                return base
            }
            val prefix = "$base~"
            var bestSuffix = Int.MAX_VALUE
            var bestId: String? = null
            for (oldId in allowedOldIds) {
                if (oldId in used || oldId in staged || !oldId.startsWith(prefix)) continue
                val suffixStr = oldId.substring(prefix.length)
                val suffix = suffixStr.toIntOrNull() ?: continue
                if (suffix >= 1 && suffix < bestSuffix && suffixStr == suffix.toString()) {
                    bestSuffix = suffix
                    bestId = oldId
                }
            }
            if (bestId != null) {
                staged.add(bestId)
                return bestId
            }
        }

        if (base !in used && base !in staged && (held == null || base !in held)) {
            staged.add(base)
            return base
        }
        var i = maxOf(stagedNextSuffix[base] ?: 1, nextSuffix[base] ?: 1)
        while (true) {
            suffixProbes++
            val candidate = "$base~$i"
            if (candidate in used || (held != null && candidate in held)) {
                nextSuffix[base] = i + 1
            } else if (candidate !in staged) {
                staged.add(candidate)
                stagedNextSuffix[base] = i + 1
                return candidate
            }
            i++
        }
    }

    fun commitStagedSuffixes(stagedNextSuffix: Map<String, Int>) {
        for ((base, next) in stagedNextSuffix) {
            val prev = nextSuffix[base] ?: 1
            if (next > prev) nextSuffix[base] = next
        }
    }

    private fun isFree(id: String, held: Set<String>?): Boolean =
        id !in used && (held == null || id !in held)
}

internal fun pluginIds(
    plugin: MorphCutter,
    alloc: IdAllocator,
    staged: MutableSet<String>? = null,
    stagedNextSuffix: MutableMap<String, Int>? = null,
    held: Set<String>? = null,
    allowedOldIds: Set<String>? = null,
): (String?) -> String {
    val mintPrefix = "$PLUGIN_MINT_PREFIX${plugin.name}\u0000"
    val derivedPrefix = "$PLUGIN_DERIVED_PREFIX${plugin.name}\u0000"
    return { base ->
        if (base == null) {
            val counter = pluginCounters.computeIfAbsent(plugin.name) { AtomicLong(0L) }
            val raw = "$mintPrefix${counter.getAndIncrement()}"
            if (staged != null && stagedNextSuffix != null) {
                alloc.takeStaged(raw, staged, stagedNextSuffix, held, allowedOldIds = null)
            } else {
                alloc.take(raw, held)
            }
        } else {
            val raw = "$derivedPrefix${base.replace("\u0000", "")}"
            if (staged != null && stagedNextSuffix != null) {
                alloc.takeStaged(raw, staged, stagedNextSuffix, held, allowedOldIds)
            } else {
                alloc.take(raw, held)
            }
        }
    }
}

private fun isSeparatorText(text: String): Boolean =
    text == " " || text == "\u00A0" || text == "\n" || text == "\r\n"

private fun isLineBreakText(text: String): Boolean =
    text == "\n" || text == "\r\n"

private fun isSeparatorSegment(seg: MorphSegment): Boolean = isSeparatorText(seg.text) &&
    !(seg.text == "\u00A0" && seg.kind != null)

private fun isSpaceRun(text: String, start: Int = 0, end: Int = text.length): Boolean {
    if (start >= end) return false
    for (i in start until end) {
        val ch = text[i]
        if (ch != ' ' && ch != '\u00A0') return false
    }
    return true
}

private data class WordGroup(
    val word: String,
    val segments: List<MorphSegment>,
)

private data class WordToken(
    val pluginName: String?,
    val value: String,
)

private data class GraphemeSplitText(
    val words: List<String>,
    val sepsBefore: List<List<String>>,
    val trailingSeps: List<String>,
    val hasSpaceOrLineBreak: Boolean,
    val hasAnySeparator: Boolean,
)

/**
 * Splits [text] into words and separators strictly at grapheme boundaries of [segmenter], so
 * combining marks after spaces (`"a \u0301"`), CRLF (`"\r\n"`), and joiner sequences are never cut.
 */
private fun splitByGraphemeSeparators(
    text: String,
    locale: Locale,
    segmenter: Segmenter,
    plugins: List<MorphCutter>,
): GraphemeSplitText {
    val gRanges = segmenter.graphemes(text, locale)
    val words = ArrayList<String>()
    val sepsBefore = ArrayList<List<String>>()
    var pending = ArrayList<String>()
    var wordStart = -1
    var hasSpaceOrLineBreak = false
    var hasAnySeparator = false

    var k = 0
    while (k < gRanges.size) {
        val gr = gRanges[k]
        val gStart = gr.first
        val gEnd = gr.last + 1
        var advance = 1
        val sep: String? = when (gEnd - gStart) {
            1 -> when (text[gStart]) {
                ' ' -> {
                    hasSpaceOrLineBreak = true
                    " "
                }
                '\u00A0' -> if (gStart > 0 && gEnd < text.length && Character.isDigit(text.codePointBefore(gStart)) &&
                    Character.isDigit(text.codePointAt(gEnd)) && plugins.any { it.groupedDigits }) null else "\u00A0"
                '\n' -> {
                    hasSpaceOrLineBreak = true
                    "\n"
                }
                '\r' -> {
                    // Fold standalone CR + standalone LF (e.g. from SimpleSegmenter) into CRLF.
                    val next = if (k + 1 < gRanges.size) gRanges[k + 1] else null
                    if (next != null && next.first == gEnd && next.last == gEnd && text[gEnd] == '\n') {
                        hasSpaceOrLineBreak = true
                        advance = 2
                        "\r\n"
                    } else {
                        null
                    }
                }
                else -> null
            }
            2 -> if (text[gStart] == '\r' && text[gStart + 1] == '\n') {
                hasSpaceOrLineBreak = true
                "\r\n"
            } else {
                null
            }
            else -> null
        }

        if (sep != null) {
            hasAnySeparator = true
            if (wordStart >= 0) {
                sepsBefore.add(pending)
                pending = ArrayList()
                words.add(text.substring(wordStart, gStart))
                wordStart = -1
            }
            pending.add(sep)
        } else if (wordStart < 0) {
            wordStart = gStart
        }
        k += advance
    }
    if (wordStart >= 0) {
        sepsBefore.add(pending)
        pending = ArrayList()
        words.add(text.substring(wordStart))
    }
    return GraphemeSplitText(
        words = words,
        sepsBefore = sepsBefore,
        trailingSeps = pending,
        hasSpaceOrLineBreak = hasSpaceOrLineBreak,
        hasAnySeparator = hasAnySeparator,
    )
}

/** Whitespace-delimited words — the unit the diff aligns on. */
private fun groupIntoWords(segments: List<MorphSegment>): List<WordGroup> {
    val groups = ArrayList<WordGroup>()
    var current = ArrayList<MorphSegment>()

    fun flush() {
        if (current.isEmpty()) return
        val word = if (current.size == 1) {
            current[0].text
        } else {
            buildString { for (s in current) append(s.text) }
        }
        groups.add(WordGroup(word, current))
        current = ArrayList()
    }

    for (seg in segments) {
        if (isSeparatorSegment(seg)) flush() else current.add(seg)
    }
    flush()
    return groups
}

private fun joinedTextEquals(segments: List<MorphSegment>, target: String): Boolean {
    var pos = 0
    for (seg in segments) {
        val len = seg.text.length
        if (pos + len > target.length) return false
        if (!target.regionMatches(pos, seg.text, 0, len)) return false
        pos += len
    }
    return pos == target.length
}

private fun stampOffsets(segments: List<MorphSegment>, startOffset: Int): List<MorphSegment> {
    if (segments.isEmpty()) return emptyList()
    var offset = startOffset
    return List(segments.size) { i ->
        val seg = segments[i]
        val stamped = if (seg.index == offset) seg else seg.copy(index = offset)
        offset += seg.text.length
        stamped
    }
}

private fun validateWholeCut(
    value: String,
    cut: List<MorphSegment>,
    locale: Locale,
    segmenter: Segmenter,
): Boolean {
    if (cut.isEmpty()) return value.isEmpty()
    val seen = HashSet<String>(cut.size * 2)
    val joined = StringBuilder()
    for (seg in cut) {
        if (seg.id.isEmpty() || !seen.add(seg.id)) return false
        if (seg.text.isEmpty()) return false
        joined.append(seg.text)
    }
    if (cut.size <= 1) return true
    val text = joined.toString()
    val boundaryMask = graphemeBoundaryMask(text, graphemeAwareRuns(text, locale, segmenter))
    var pos = 0
    for (i in 0 until cut.size - 1) {
        pos += cut[i].text.length
        if (!boundaryMask[pos]) return false
    }
    return true
}

private fun graphemeBoundaryMask(word: String, ranges: List<IntRange>): BooleanArray {
    val mask = BooleanArray(word.length + 1)
    mask[0] = true
    for (r in ranges) {
        if (r.first in mask.indices) mask[r.first] = true
        val end = r.last + 1
        if (end in mask.indices) mask[end] = true
    }
    mask[word.length] = true
    return mask
}

private fun validateSegmentCut(
    word: String,
    cut: List<MorphSegment>,
    alloc: IdAllocator,
    held: Set<String>?,
    allowedOldIds: Set<String>?,
    locale: Locale,
    segmenter: Segmenter,
): Boolean {
    val seen = HashSet<String>(cut.size * 2)
    var pos = 0
    var boundaryMask: BooleanArray? = null
    for (seg in cut) {
        if (seg.id.isEmpty() || !seen.add(seg.id)) return false
        if (seg.text.isEmpty()) return false
        if (alloc.has(seg.id)) return false
        if (held != null && seg.id in held && (allowedOldIds == null || seg.id !in allowedOldIds)) {
            return false
        }
        val nextPos = pos + seg.text.length
        if (nextPos > word.length) return false
        if (!word.regionMatches(pos, seg.text, 0, seg.text.length)) return false
        if (nextPos < word.length) {
            if (boundaryMask == null) {
                boundaryMask = graphemeBoundaryMask(word, graphemeAwareRuns(word, locale, segmenter))
            }
            if (!boundaryMask[nextPos]) return false
        }
        pos = nextPos
    }
    return pos == word.length
}

private fun tryWhole(
    value: String,
    locale: Locale,
    segmenter: Segmenter,
    previous: List<MorphSegment>,
    plugins: List<MorphCutter>,
): List<MorphSegment>? {
    if (plugins.isEmpty()) return null
    for (plugin in plugins) {
        // Most cutters decline whole() without minting an id. Reserve the old ids only on demand.
        val alloc = IdAllocator()
        val ids = pluginIds(plugin, alloc)
        var reserved = false
        val cut = plugin.whole(value, WholeContext(locale, previous) { base ->
            if (!reserved) {
                for (seg in previous) alloc.reserve(seg.id)
                reserved = true
            }
            ids(base)
        })
        if (cut != null && validateWholeCut(value, cut, locale, segmenter)) return stampOffsets(cut, 0)
    }
    return null
}

private fun allocSegmentId(part: String, index: Int, alloc: IdAllocator, held: Set<String>?): String =
    if (alloc.has(part) || (held != null && part in held)) {
        alloc.take("$part-$index", held)
    } else {
        alloc.take(part, held)
    }

/** Safe cut ranges for catalogue plugins using the default segmenter. */
public fun pluginCutRanges(text: String, locale: Locale): List<IntRange> =
    graphemeAwareRuns(text, locale, MorphSegmenter)

/**
 * Splits [text] directly by grapheme boundaries while keeping contiguous complex-script words
 * intact (and respecting valid ICU sub-word breaks such as Thai word boundaries).
 */
private fun graphemeAwareRuns(
    text: String,
    locale: Locale,
    segmenter: Segmenter,
): List<IntRange> {
    val gRanges = segmenter.graphemes(text, locale)
    if (gRanges.isEmpty() || !containsComplexScript(text)) return gRanges
    val supplied = segmenter.words(text, locale)
    val boundary = graphemeBoundaryMask(text, gRanges)
    val words = if (supplied.all { boundary[it.first] && boundary[it.last + 1] && !isWordExtender(text.codePointAt(it.first)) }) {
        supplied
    } else wordAwareRuns(text, locale, segmenter, repairOnly = true)
    // ICU joins numbers to adjacent letters. Only letter runs need contextual shaping;
    // keep mixed alphabets, marks and joiners together, but allow figure and punctuation cuts.
    val out = ArrayList<IntRange>(gRanges.size)
    var k = 0
    for (word in words) {
        while (k < gRanges.size && gRanges[k].last < word.first) out.add(gRanges[k++])
        val protect = containsComplexScript(text, word.first, word.last + 1)
        var start = -1
        while (k < gRanges.size && gRanges[k].first <= word.last) {
            val range = gRanges[k++]
            val cp = text.codePointAt(range.first)
            if (protect && (Character.isLetter(cp) || isWordExtender(cp))) {
                if (start < 0) start = range.first
            } else {
                if (start >= 0) out.add(start until range.first)
                start = -1
                out.add(range)
            }
        }
        if (start >= 0) out.add(start..word.last)
    }
    while (k < gRanges.size) out.add(gRanges[k++])
    return out
}

/**
 * Splits [line] by word boundaries while guaranteeing that no grapheme cluster is torn apart and
 * that combining spacing/enclosing marks or joiners never split a shaping-sensitive word.
 */
private fun wordAwareRuns(
    line: String,
    locale: Locale,
    segmenter: Segmenter,
    repairOnly: Boolean = false,
): List<IntRange> {
    val wRanges = segmenter.words(line, locale)
    if (wRanges.isEmpty()) return emptyList()
    val gRanges = segmenter.graphemes(line, locale)
    if (gRanges.isEmpty()) return wRanges

    // 1. Merge any consecutive word ranges that fall inside a single grapheme cluster.
    val graphemeSafe = ArrayList<IntRange>(wRanges.size)
    var gi = 0
    var wi = 0
    while (wi < wRanges.size) {
        var start = wRanges[wi].first
        var end = wRanges[wi].last + 1
        wi++
        while (gi < gRanges.size && gRanges[gi].last + 1 <= start) gi++
        if (gi < gRanges.size) start = minOf(start, gRanges[gi].first)
        // Extend end until it lands on or past the end of the grapheme containing (end - 1).
        while (true) {
            while (gi < gRanges.size && gRanges[gi].last + 1 < end) gi++
            if (gi < gRanges.size && gRanges[gi].first < end && gRanges[gi].last + 1 > end) {
                val targetEnd = gRanges[gi].last + 1
                while (wi < wRanges.size && wRanges[wi].first < targetEnd) {
                    end = wRanges[wi].last + 1
                    wi++
                }
                if (end < targetEnd) end = targetEnd
            } else {
                break
            }
        }
        graphemeSafe.add(start until end)
    }

    // 2. Re-join complex-script pieces that a simple word segmenter split on Mc/Me/ZWJ/ZWNJ,
    // tracking current-run flags incrementally to stay O(n).
    if (graphemeSafe.size <= 1) return graphemeSafe
    val safeEnds = if (repairOnly) wRanges.mapNotNullTo(HashSet()) {
        if (isWordExtender(line.codePointAt(it.first))) null else it.last + 1
    } else emptySet()
    val out = ArrayList<IntRange>(graphemeSafe.size)
    var curStart = graphemeSafe[0].first
    var curEnd = graphemeSafe[0].last + 1
    var curIsSpace = isSpaceRun(line, curStart, curEnd)
    var curHasComplex = !curIsSpace && containsComplexScript(line, curStart, curEnd)
    for (i in 1 until graphemeSafe.size) {
        val next = graphemeSafe[i]
        val nextStart = next.first
        val nextEnd = next.last + 1
        val nextIsSpace = isSpaceRun(line, nextStart, nextEnd)
        val nextHasComplex = !nextIsSpace && containsComplexScript(line, nextStart, nextEnd)
        val shouldJoin = !curIsSpace && !nextIsSpace && (
            isWordExtender(line.codePointAt(nextStart)) ||
                (
                    curEnd !in safeEnds &&
                    isSpacingOrEnclosingBreakChar(line.codePointBefore(curEnd)) &&
                        curHasComplex && nextHasComplex
                )
        )
        if (shouldJoin) {
            curEnd = nextEnd
            curHasComplex = curHasComplex || nextHasComplex
        } else {
            out.add(curStart until curEnd)
            curStart = nextStart
            curEnd = nextEnd
            curIsSpace = nextIsSpace
            curHasComplex = nextHasComplex
        }
    }
    out.add(curStart until curEnd)
    return out
}

private fun segmentWordChunk(
    word: String,
    locale: Locale,
    segmenter: Segmenter,
    byWord: Boolean,
    offset: Int,
    alloc: IdAllocator,
    held: Set<String>?,
    out: MutableList<MorphSegment>,
) {
    val runs = if (byWord) {
        wordAwareRuns(word, locale, segmenter)
    } else {
        graphemeAwareRuns(word, locale, segmenter)
    }
    for (r in runs) {
        val part = word.substring(r.first, r.last + 1)
        val partOffset = offset + r.first
        out.add(
            MorphSegment(
                id = allocSegmentId(part, partOffset, alloc, held),
                text = part,
                index = partOffset,
            ),
        )
    }
}

private fun segmentMorphWithoutWhole(
    text: String,
    locale: Locale,
    segmenter: Segmenter,
    plugins: List<MorphCutter>,
    held: Set<String>? = null,
    cursorIndex: Int? = null,
    cellBudget: CellBudget? = null,
    alloc: IdAllocator = IdAllocator(),
    previousWords: Map<Int, WordGroup>? = null,
): List<MorphSegment> {
    if (text.isEmpty()) return emptyList()
    val split = splitByGraphemeSeparators(text, locale, segmenter, plugins)
    val letters = plugins.any { it.letters }
    val byWord = !letters && split.hasSpaceOrLineBreak
    val claimCtx = ClaimContext(locale)
    val claimCache = if (plugins.isNotEmpty()) HashMap<String, MorphCutter?>() else null

    fun claimOf(word: String): MorphCutter? {
        val cache = claimCache ?: return null
        if (cache.containsKey(word)) return cache[word]
        val found = plugins.firstOrNull { it.claim(word, claimCtx) }
        cache[word] = found
        return found
    }

    val effectiveCursor = if (cursorIndex != null && plugins.isNotEmpty()) {
        val claimedCount = split.words.count { claimOf(it) != null }
        if (claimedCount == 1) cursorIndex else null
    } else {
        null
    }

    val out = ArrayList<MorphSegment>(text.length.coerceAtLeast(16))
    var offset = 0

    fun emitSeparators(seps: List<String>) {
        for (sep in seps) {
            val base = if (isLineBreakText(sep)) "newline-$offset" else "space-$offset"
            out.add(MorphSegment(id = alloc.take(base, held), text = sep, index = offset))
            offset += sep.length
        }
    }

    for (wi in split.words.indices) {
        emitSeparators(split.sepsBefore[wi])
        val word = split.words[wi]
        val plugin = claimOf(word)
        val claimed = if (plugin != null) {
            val stagedIds = HashSet<String>()
            val stagedNextSuffix = HashMap<String, Int>()
            val localCursor = effectiveCursor?.let { it - offset }?.takeIf { it in 0..word.length }
            val previous = previousWords?.get(offset)?.takeIf { it.word == word }
            val allowed = previous?.segments?.mapTo(HashSet()) { it.id }
            var parts: List<MorphSegment>? = null
            val candidate = plugin.segment(
                word = word,
                context = SegmentContext(
                    locale = locale,
                    previous = previous?.segments,
                    cursor = localCursor,
                    splitter = {
                        if (previous == null) emptyList() else parts ?: splitIntoGraphemes(
                            previous, mutableMapOf(), segmenter, locale, alloc, checkNotNull(held), stagedIds, stagedNextSuffix,
                        ).also { parts = it }
                    },
                    idAllocator = pluginIds(plugin, alloc, stagedIds, stagedNextSuffix, held, allowed),
                    cellBudget = cellBudget,
                ),
            )
            if (candidate != null && validateSegmentCut(word, candidate, alloc, held, allowed, locale, segmenter)) {
                alloc.commitStagedSuffixes(stagedNextSuffix)
                for (s in candidate) alloc.reserve(s.id)
                candidate
            } else {
                null
            }
        } else {
            null
        }
        if (claimed != null) {
            out.addAll(stampOffsets(claimed, offset))
        } else {
            segmentWordChunk(word, locale, segmenter, byWord, offset, alloc, held, out)
        }
        offset += word.length
    }
    emitSeparators(split.trailingSeps)
    return out
}

/**
 * Segments [text] into [MorphSegment]s using [segmenter] and [plugins].
 *
 * If a plugin provides a valid non-null [MorphCutter.whole] cut, that result is used. Otherwise
 * text with spaces or line breaks is segmented by word (unless a plugin sets [MorphCutter.letters]),
 * single words by grapheme cluster, words in shaping-sensitive scripts always stay whole, and any
 * word claimed by a plugin is re-cut through its [MorphCutter.segment].
 */
public fun segmentMorph(
    text: String,
    locale: Locale = Locale.getDefault(),
    segmenter: Segmenter = MorphSegmenter,
    plugins: List<MorphCutter> = listOf(NumbersCutter),
): List<MorphSegment> {
    val wholeResult = tryWhole(text, locale, segmenter, emptyList(), plugins)
    if (wholeResult != null) return wholeResult
    return segmentMorphWithoutWhole(text, locale, segmenter, plugins)
}

private sealed interface WordPlan {
    data class Fresh(val was: Int = -1) : WordPlan
    data class Reuse(val oi: Int) : WordPlan
    data class Morph(val oi: Int) : WordPlan
    data class Plugin(val oi: Int, val plugin: MorphCutter) : WordPlan
}

private fun graphemeStrings(text: String, segmenter: Segmenter, locale: Locale): List<String> {
    val ranges = segmenter.graphemes(text, locale)
    return List(ranges.size) { i ->
        val r = ranges[i]
        text.substring(r.first, r.last + 1)
    }
}

private fun splitIntoGraphemes(
    oldGroup: WordGroup,
    splits: MutableMap<String, List<MorphSegment>>,
    segmenter: Segmenter,
    locale: Locale,
    alloc: IdAllocator,
    held: Set<String>,
    stagedIds: MutableSet<String>? = null,
    stagedNextSuffix: MutableMap<String, Int>? = null,
): List<MorphSegment> {
    val out = ArrayList<MorphSegment>(oldGroup.word.length)
    for (seg in oldGroup.segments) {
        if (seg.text.length <= 1 || containsComplexScript(seg.text)) {
            out.add(seg)
            continue
        }
        val ranges = segmenter.graphemes(seg.text, locale)
        if (ranges.size <= 1) {
            out.add(seg)
            continue
        }
        val baseKey = if (seg.id.length <= INLINE_KEY_MAX_LEN) {
            seg.id
        } else if (stagedIds != null && stagedNextSuffix != null) {
            alloc.takeStaged("\u0000s", stagedIds, stagedNextSuffix, held, allowedOldIds = null)
        } else {
            alloc.take("\u0000s", held)
        }
        val charSegs = List(ranges.size) { i ->
            val r = ranges[i]
            val id = if (stagedIds != null && stagedNextSuffix != null) {
                alloc.takeStaged("$baseKey:$i", stagedIds, stagedNextSuffix, held, allowedOldIds = null)
            } else {
                alloc.take("$baseKey:$i", held)
            }
            MorphSegment(
                id = id,
                text = seg.text.substring(r.first, r.last + 1),
                index = seg.index + r.first,
            )
        }
        splits[seg.id] = charSegs
        out.addAll(charSegs)
    }
    return out
}

private fun charSimilarityKeys(
    ak: List<String>,
    bk: List<String>,
    budget: CellBudget,
): Double {
    val minLen = minOf(ak.size, bk.size)
    val maxLen = maxOf(ak.size, bk.size)
    if (minLen == 0 || minLen.toDouble() / maxLen <= MIN_SIMILARITY) return 0.0
    // Affinity only needs the length. Keep the same prefix and cell charge as lcsIndices;
    // leave its budget-exhaustion and long-key paths to the general matcher.
    if (maxLen <= 32) {
        var prefix = 0
        while (prefix < minLen && ak[prefix] == bk[prefix]) prefix++
        if (prefix == minLen) return prefix.toDouble() / maxLen
        val cols = bk.size - prefix + 1
        val cells = (ak.size - prefix + 1L) * cols
        if (cells <= budget.remaining) {
            budget.consume(cells)
            val row = IntArray(cols)
            for (i in prefix until ak.size) {
                var diagonal = 0
                val a = ak[i]
                for (j in 1 until cols) {
                    val above = row[j]
                    row[j] = if (a == bk[prefix + j - 1]) diagonal + 1 else maxOf(above, row[j - 1])
                    diagonal = above
                }
            }
            return (prefix + row.last()).toDouble() / maxLen
        }
    }
    val (matched, _) = lcsIndices(ak, bk, budget = budget)
    return matched.size.toDouble() / maxLen
}

private fun gapIndices(count: Int, matched: BooleanArray): IntArray {
    val gaps = IntArray(count)
    var anchors = 0
    for (i in 0 until count) {
        gaps[i] = anchors
        if (matched[i]) anchors++
    }
    return gaps
}

private fun emitFreshTextWord(
    newWord: String,
    charOffset: Int,
    letters: Boolean,
    locale: Locale,
    segmenter: Segmenter,
    alloc: IdAllocator,
    held: Set<String>,
    out: MutableList<MorphSegment>,
) {
    if (!letters) {
        out.add(MorphSegment(id = alloc.take(newWord, held), text = newWord, index = charOffset))
        return
    }
    val runs = graphemeAwareRuns(newWord, locale, segmenter)
    val keyBase = if (newWord.length <= INLINE_KEY_MAX_LEN) newWord else alloc.take("\u0000w", held)
    for (ci in runs.indices) {
        val r = runs[ci]
        out.add(
            MorphSegment(
                id = alloc.take("$keyBase~$ci", held),
                text = newWord.substring(r.first, r.last + 1),
                index = charOffset + r.first,
            ),
        )
    }
}

internal data class DiffMetrics(
    val result: MorphDiffResult,
    val lcsCellsUsed: Long,
    val idSuffixProbes: Long,
)

/**
 * Matches [old] against [newText] using upstream torph 0.2's word-first diff and [plugins].
 *
 * The caller should skip calling [diffMorph] when the raw input string is unchanged (which also
 * avoids re-running transforming [MorphCutter.whole] cutters), and the engine should lay out
 * [MorphDiffResult.text].
 *
 * 1. If a plugin provides a valid non-null [MorphCutter.whole] cut, that result is diffed against [old].
 *    Identity across `whole` updates comes from reusing ids in `previous`; `id(base)` only mints
 *    fresh unique ids.
 * 2. When [newText] equals the joined text of [old], [old] is reused unchanged.
 * 3. An edit between single-word plain strings whose old segments follow default grapheme IDs takes
 *    the fast re-segmentation path.
 * 4. Words are aligned by LCS on structured plugin-namespaced tokens, then reordered exact matches,
 *    then intra-gap similarity pairing (using [MorphCutter.affinity] or grapheme LCS similarity),
 *    respecting [MorphCutter.maxShift].
 * 5. Words in shaping-sensitive scripts are never split for character morphing or under
 *    [MorphCutter.letters].
 * 6. All LCS work (including [NumbersCutter]) stays within a single shared cell budget
 *    (`MAX_LCS_CELLS`) and degrades gracefully rather than throwing or stalling.
 *
 * Set [recut] when replacing the cutters. Re-segment the old text before matching, retaining
 * the identity of boxes at the same offset even when their kind changes.
 */
public fun diffMorph(
    old: List<MorphSegment>,
    newText: String,
    locale: Locale = Locale.getDefault(),
    segmenter: Segmenter = MorphSegmenter,
    plugins: List<MorphCutter> = listOf(NumbersCutter),
    cursorIndex: Int? = null,
    recut: Boolean = false,
): MorphDiffResult = diffMorphWithMetrics(old, newText, locale, segmenter, plugins, cursorIndex, recut = recut).result

internal fun diffMorphWithMetrics(
    rawOld: List<MorphSegment>,
    newText: String,
    locale: Locale = Locale.getDefault(),
    segmenter: Segmenter = MorphSegmenter,
    plugins: List<MorphCutter> = listOf(NumbersCutter),
    cursorIndex: Int? = null,
    declinedWords: Set<String>? = null,
    sharedBudget: CellBudget? = null,
    priorProbes: Long = 0L,
    recut: Boolean = false,
    realIds: Set<String> = emptySet(),
): DiffMetrics {
    val old = if (declinedWords == null) stampOffsets(rawOld, 0) else rawOld
    val cellBudget = sharedBudget ?: CellBudget(MAX_LCS_CELLS)
    val alloc = IdAllocator()

    fun finish(result: MorphDiffResult): DiffMetrics =
        DiffMetrics(result, cellBudget.cellsUsed, priorProbes + alloc.suffixProbes)

    val wholeResult = if (sharedBudget == null) tryWhole(newText, locale, segmenter, old, plugins) else null

    if (recut && old.isNotEmpty()) {
        val byOffset = old.indices.associateBy { old[it].index }
        val reserved = old.mapTo(HashSet()) { it.id }
        val cuts = wholeResult ?: segmentMorphWithoutWhole(
            old.joinToString("") { it.text }, locale, segmenter, plugins, reserved,
            cursorIndex, cellBudget, previousWords = groupIntoWords(old).associateBy { it.segments.first().index },
        )
        // Explicit whole-hook moves win even when an earlier fresh part occupies their old range.
        val explicit = wholeResult?.mapNotNullTo(HashSet()) { it.id.takeIf(reserved::contains) }.orEmpty()
        val merges = HashMap<String, List<MorphSegment>>()
        val recutOld = cuts.map { part ->
            if (part.id in explicit) return@map part
            val start = byOffset[part.index]
            if (start != null && old[start].text == part.text && old[start].id !in explicit) {
                return@map part.copy(id = old[start].id)
            }
            val id = alloc.take(part.id, reserved)
            if (start != null && old[start].end < part.end) {
                val end = byOffset[part.end] ?: old.size
                val children = old.subList(start, end)
                if (children.last().end == part.end && children.none { it.id in explicit } && joinedTextEquals(children, part.text)) {
                    merges[id] = children
                }
            }
            part.copy(id = id)
        }
        // A finer cut inherits the original box's channels. Cuts have already been validated
        // at grapheme boundaries. Only complete, unchanged tiles can stand in for the parent.
        val splits = LinkedHashMap<String, List<MorphSegment>>()
        val cutStarts = recutOld.indices.associateBy { recutOld[it].index }
        for (parent in old) {
            val start = cutStarts[parent.index] ?: continue
            if (parent.id in explicit || recutOld[start].end >= parent.end) continue
            val end = cutStarts[parent.end] ?: recutOld.size
            val tiles = recutOld.subList(start, end)
            if (tiles.last().end == parent.end && tiles.none { it.id in explicit } && joinedTextEquals(tiles, parent.text)) {
                splits[parent.id] = tiles
            }
        }
        val matched = if (wholeResult != null || joinedTextEquals(recutOld, newText)) recutOld else {
            val inner = diffMorphWithMetrics(
                recutOld, newText, locale, segmenter, plugins, cursorIndex, sharedBudget = cellBudget, realIds = reserved,
            ).result
            for ((id, parts) in splits) splits[id] = parts.flatMap { inner.splits[it.id] ?: listOf(it) }
            for ((id, parts) in inner.splits) if (id in reserved) splits[id] = parts
            inner.segments
        }
        // Coarser virtual boxes are useful for matching, but intact ink stays on its live children.
        val segments = if (merges.isEmpty()) matched else matched.flatMap { part ->
            val children = merges[part.id]
            if (children == null || !joinedTextEquals(children, part.text)) listOf(part)
            else children.map { it.copy(index = part.index + it.index - children.first().index, kind = part.kind) }
        }
        return finish(buildDiffResult(old, segments, splits))
    }

    if (wholeResult != null) return finish(buildDiffResult(old, wholeResult, emptyMap()))

    if (old.isEmpty()) {
        val segments = segmentMorphWithoutWhole(
            text = newText,
            locale = locale,
            segmenter = segmenter,
            plugins = plugins,
            cursorIndex = cursorIndex,
            cellBudget = cellBudget,
            alloc = alloc,
        )
        return finish(buildDiffResult(emptyList(), segments, emptyMap()))
    }

    if (newText.isEmpty()) {
        return finish(buildDiffResult(old, emptyList(), emptyMap()))
    }

    if (joinedTextEquals(old, newText)) {
        return finish(buildDiffResult(old, old, emptyMap()))
    }

    val claimCtx = ClaimContext(locale)
    val claimCache = HashMap<String, MorphCutter?>()
    fun claimOf(word: String): MorphCutter? {
        if (plugins.isEmpty() || (declinedWords != null && word in declinedWords)) return null
        if (claimCache.containsKey(word)) return claimCache[word]
        val found = plugins.firstOrNull { it.claim(word, claimCtx) }
        claimCache[word] = found
        return found
    }

    val letters = plugins.any { it.letters }
    val fold = plugins.firstNotNullOfOrNull { it.fold }
    val maxShift = plugins.mapNotNull { it.maxShift }.minOrNull() ?: Int.MAX_VALUE

    fun token(word: String): WordToken {
        val plugin = claimOf(word)
        return if (plugin != null) {
            WordToken(plugin.name, plugin.token(word) ?: word)
        } else {
            WordToken(null, word)
        }
    }

    val oldWords = groupIntoWords(old)
    val newSplit = splitByGraphemeSeparators(newText, locale, segmenter, plugins)

    // Upstream: one old word replaced by one new word that no plugin touches is cut afresh, not
    // matched. Only consult plugin touches/claim once the cheap checks pass.
    val eligibleForFastPath = realIds.isEmpty() && declinedWords == null &&
        !newSplit.hasAnySeparator && newSplit.words.size == 1 &&
        oldWords.size == 1 && old.none(::isSeparatorSegment) && oldWords[0].word != newText

    if (eligibleForFastPath) {
        val oldWord = oldWords[0].word
        val involved = fold != null || plugins.any { plugin ->
            val touchesNew = plugin.touches(newText)
            if (touchesNew != null) {
                touchesNew || plugin.touches(oldWord) == true
            } else {
                plugin.claim(newText, claimCtx) || plugin.claim(oldWord, claimCtx)
            }
        }
        if (!involved) {
            // A default grapheme ID spells its own text, so a fresh cut that derives it again is the
            // same letter and persists, as upstream's does. Every other old ID (minted, split, a
            // separator's, or a multi-grapheme whole word's) is held: a fresh segment never takes an
            // ID it did not derive.
            val heldIds = old.mapNotNullTo(HashSet()) { seg ->
                val isSingleRun = seg.text.length == 1 || graphemeAwareRuns(seg.text, locale, segmenter).size <= 1
                seg.id.takeUnless { isSingleRun && (it == seg.text || it == "${seg.text}-${seg.index}") }
            }
            val segments = segmentMorphWithoutWhole(
                text = newText,
                locale = locale,
                segmenter = segmenter,
                plugins = plugins,
                held = heldIds,
                cursorIndex = cursorIndex,
                cellBudget = cellBudget,
                alloc = alloc,
            )
            return finish(buildDiffResult(old, segments, emptyMap()))
        }
    }

    val held = old.mapTo(HashSet(old.size * 2)) { it.id }
    if (realIds.isNotEmpty()) held.addAll(realIds)
    val newWordStrings = newSplit.words
    val newSeparators = newSplit.sepsBefore
    val trailingSeparators = newSplit.trailingSeps
    val oldWordStrings = oldWords.map { it.word }

    if (oldWordStrings.size.toLong() * newWordStrings.size.toLong() > MAX_LCS_CELLS) {
        // Past the word-LCS budget: carry exact unchanged separators and word groups (preserving
        // renamed separator IDs and minted numeric/plugin boxes) and reconcile regenerated words.
        val oldSepByOff = HashMap<Int, MorphSegment>()
        val oldWordByOff = HashMap<Int, WordGroup>(oldWords.size * 2)
        val oldById = HashMap<String, MorphSegment>(old.size * 2)
        for (seg in old) {
            oldById[seg.id] = seg
            if (isSeparatorSegment(seg)) oldSepByOff[seg.index] = seg
        }
        for (wg in oldWords) {
            if (wg.segments.isNotEmpty()) oldWordByOff[wg.segments[0].index] = wg
        }

        val regenerated = segmentMorphWithoutWhole(
            text = newText,
            locale = locale,
            segmenter = segmenter,
            plugins = plugins,
            cursorIndex = cursorIndex,
            cellBudget = cellBudget,
        )
        // Map regenerated segments by start offset so exact-offset word/separator matches reserve
        // their IDs before any shifted or conflicting IDs are reconciled.
        val exactWordSegs = HashMap<Int, List<MorphSegment>>()
        val exactSepIds = HashMap<Int, String>()
        var scanOff = 0
        for (wi in newWordStrings.indices) {
            for (sep in newSeparators[wi]) {
                val prevSep = oldSepByOff[scanOff]
                if (prevSep != null && prevSep.text == sep && !alloc.has(prevSep.id)) {
                    alloc.reserve(prevSep.id)
                    exactSepIds[scanOff] = prevSep.id
                }
                scanOff += sep.length
            }
            val word = newWordStrings[wi]
            val prevGroup = oldWordByOff[scanOff]
            if (prevGroup != null && prevGroup.word == word && prevGroup.segments.all { !alloc.has(it.id) }) {
                for (s in prevGroup.segments) alloc.reserve(s.id)
                exactWordSegs[scanOff] = prevGroup.segments
            }
            scanOff += word.length
        }
        for (sep in trailingSeparators) {
            val prevSep = oldSepByOff[scanOff]
            if (prevSep != null && prevSep.text == sep && !alloc.has(prevSep.id)) {
                alloc.reserve(prevSep.id)
                exactSepIds[scanOff] = prevSep.id
            }
            scanOff += sep.length
        }

        // Reserve non-colliding IDs from regenerated segments that won't be replaced by exact matches.
        val adjusted = ArrayList<MorphSegment>(regenerated.size)
        var ri = 0
        while (ri < regenerated.size) {
            val seg = regenerated[ri]
            val exactWord = exactWordSegs[seg.index]
            if (exactWord != null) {
                val wordEnd = seg.index + exactWord.sumOf { it.text.length }
                adjusted.addAll(exactWord)
                while (ri < regenerated.size && regenerated[ri].index < wordEnd) ri++
                continue
            }
            val exactSepId = exactSepIds[seg.index]
            if (exactSepId != null && isSeparatorSegment(seg)) {
                adjusted.add(seg.copy(id = exactSepId))
                ri++
                continue
            }
            val prev = oldById[seg.id]
            val id = if (
                !alloc.has(seg.id) &&
                (if (prev == null) seg.id !in realIds else prev.text == seg.text && abs(seg.index - prev.index) <= maxShift)
            ) {
                alloc.reserve(seg.id)
                seg.id
            } else {
                alloc.take(seg.id, held)
            }
            adjusted.add(if (seg.id == id) seg else seg.copy(id = id))
            ri++
        }
        return finish(buildDiffResult(old, adjusted, emptyMap()))
    }

    val oldTokens = oldWordStrings.map(::token)
    val newTokens = newWordStrings.map(::token)
    val (oldLcsIdx, newLcsIdx) = lcsIndices(oldTokens, newTokens, budget = cellBudget)

    val oldMatched = BooleanArray(oldWordStrings.size)
    val newMatched = BooleanArray(newWordStrings.size)
    val newToOldWord = IntArray(newWordStrings.size) { -1 }
    for (k in newLcsIdx.indices) {
        oldMatched[oldLcsIdx[k]] = true
        newMatched[newLcsIdx[k]] = true
        newToOldWord[newLcsIdx[k]] = oldLcsIdx[k]
    }

    var oldUnmatched = IntArray(oldWordStrings.size - oldLcsIdx.size)
    var p = 0
    for (i in oldWordStrings.indices) if (!oldMatched[i]) oldUnmatched[p++] = i

    var newUnmatched = IntArray(newWordStrings.size - newLcsIdx.size)
    p = 0
    for (i in newWordStrings.indices) if (!newMatched[i]) newUnmatched[p++] = i

    // Exact-match reordered words that LCS could not capture (FIFO order-preserving, O(m + n)).
    val oldUnmatchedByToken = HashMap<WordToken, ArrayDeque<Int>>(oldUnmatched.size * 2)
    for (oi in oldUnmatched) {
        oldUnmatchedByToken.getOrPut(oldTokens[oi]) { ArrayDeque() }.addLast(oi)
    }
    val exactUsed = BooleanArray(oldWordStrings.size)
    var exactCount = 0
    for (ni in newUnmatched) {
        val queue = oldUnmatchedByToken[newTokens[ni]] ?: continue
        if (queue.isNotEmpty()) {
            val oi = queue.removeFirst()
            newToOldWord[ni] = oi
            exactUsed[oi] = true
            exactCount++
        }
    }
    if (exactCount > 0) {
        oldUnmatched = oldUnmatched.filter { !exactUsed[it] }.toIntArray()
        newUnmatched = newUnmatched.filter { newToOldWord[it] < 0 }.toIntArray()
    }

    // Per-word caches shared across affinity checks and declined-cut fallback.
    val oldComplex = BooleanArray(oldWordStrings.size) { containsComplexScript(oldWordStrings[it]) }
    val newComplex = BooleanArray(newWordStrings.size) { containsComplexScript(newWordStrings[it]) }
    val oldKeyCache = arrayOfNulls<List<String>>(oldWordStrings.size)
    val newKeyCache = arrayOfNulls<List<String>>(newWordStrings.size)

    fun oldKeys(oi: Int): List<String> = oldKeyCache[oi] ?: run {
        val g = graphemeStrings(oldWordStrings[oi], segmenter, locale)
        val keys = if (fold != null) g.map(fold) else g
        oldKeyCache[oi] = keys
        keys
    }

    fun newKeys(ni: Int): List<String> = newKeyCache[ni] ?: run {
        val g = graphemeStrings(newWordStrings[ni], segmenter, locale)
        val keys = if (fold != null) g.map(fold) else g
        newKeyCache[ni] = keys
        keys
    }

    fun defaultSimilarity(oi: Int, ni: Int): Double =
        charSimilarityKeys(oldKeys(oi), newKeys(ni), cellBudget)

    val morphPairs = IntArray(newWordStrings.size) { -1 }
    val usedOld = BooleanArray(oldWordStrings.size)

    // Gaps are from LCS alone: reordered exact matches do not anchor gaps.
    val oldGaps = gapIndices(oldWordStrings.size, oldMatched)
    val newGaps = gapIndices(newWordStrings.size, newMatched)

    if (oldUnmatched.size.toLong() * newUnmatched.size.toLong() <= MAX_MORPH_PAIRINGS) {
        var gapStart = 0
        for (ni in newUnmatched) {
            val newWord = newWordStrings[ni]
            val newClaimed = claimOf(newWord) != null
            val blockNew = !newClaimed && newComplex[ni]
            var bestOi = -1
            var bestSim = MIN_SIMILARITY

            // Both unmatched lists are in reading order. Only compare words in this LCS gap.
            while (gapStart < oldUnmatched.size && oldGaps[oldUnmatched[gapStart]] < newGaps[ni]) gapStart++
            for (k in gapStart until oldUnmatched.size) {
                val oi = oldUnmatched[k]
                if (oldGaps[oi] != newGaps[ni]) break
                if (usedOld[oi]) continue
                val oldWord = oldWordStrings[oi]
                // Never character-morph words whose scripts need contextual shaping.
                if (blockNew || (!newClaimed && oldComplex[oi])) continue
                var pluginScore: Double? = null
                for (plugin in plugins) {
                    val s = plugin.affinity(oldWord, newWord)
                    if (s != null) {
                        pluginScore = s
                        break
                    }
                }
                val sim = pluginScore ?: defaultSimilarity(oi, ni)
                if (sim > bestSim) {
                    bestSim = sim
                    bestOi = oi
                }
            }

            if (bestOi >= 0) {
                morphPairs[ni] = bestOi
                usedOld[bestOi] = true
            }
        }
    }

    val oldStarts = IntArray(oldWords.size)
    run {
        var wi = 0
        var at = 0
        var inWord = false
        for (seg in old) {
            val separator = isSeparatorSegment(seg)
            if (!separator && !inWord) oldStarts[wi++] = at
            inWord = !separator
            at += seg.text.length
        }
    }
    val newStarts = IntArray(newWordStrings.size)
    run {
        var at = 0
        for (ni in newWordStrings.indices) {
            for (sep in newSeparators[ni]) at += sep.length
            newStarts[ni] = at
            at += newWordStrings[ni].length
        }
    }

    val plans = Array<WordPlan>(newWordStrings.size) { ni ->
        val lcsOi = newToOldWord[ni]
        val oi = if (lcsOi >= 0) lcsOi else morphPairs[ni]
        if (oi < 0) {
            WordPlan.Fresh()
        } else if (abs(newStarts[ni] - oldStarts[oi]) > maxShift) {
            WordPlan.Fresh(was = oi)
        } else {
            val plugin = claimOf(newWordStrings[ni])
            when {
                plugin != null -> WordPlan.Plugin(oi, plugin)
                lcsOi >= 0 -> WordPlan.Reuse(oi)
                else -> WordPlan.Morph(oi)
            }
        }
    }

    // Cursor position applies only when the new text has a single claimed word overall.
    val effectiveCursor = cursorIndex?.takeIf { newWordStrings.count { claimOf(it) != null } == 1 }

    val splits = LinkedHashMap<String, List<MorphSegment>>()
    val cuts = HashMap<Int, List<MorphSegment>>()
    fun cut(oi: Int): List<MorphSegment> = cuts.getOrPut(oi) {
        splitIntoGraphemes(oldWords[oi], splits, segmenter, locale, alloc, held)
    }
    for (plan in plans) {
        if (plan is WordPlan.Morph) cut(plan.oi)
    }

    // Match old separators by offset + text rather than ID shape, so renamed separators
    // (such as "space-9~1" when a word "space-9" collided) still persist cleanly.
    val oldSepByOffset = HashMap<Int, MorphSegment>()
    run {
        var oldAt = 0
        for (seg in old) {
            if (isSeparatorSegment(seg)) oldSepByOffset[oldAt] = seg
            oldAt += seg.text.length
        }
    }

    val freshLetters = letters || !newSplit.hasSpaceOrLineBreak
    val segments = ArrayList<MorphSegment>(newText.length.coerceAtLeast(16))
    var charOffset = 0
    var newlyDeclined: HashSet<String>? = null

    fun pushSeparators(seps: List<String>) {
        for (sep in seps) {
            val prevSep = oldSepByOffset[charOffset]
            if (prevSep != null && prevSep.text == sep && !alloc.has(prevSep.id)) {
                alloc.reserve(prevSep.id)
                segments.add(if (prevSep.kind == null) prevSep else prevSep.copy(kind = null))
            } else {
                val base = if (isLineBreakText(sep)) "newline-$charOffset" else "space-$charOffset"
                segments.add(MorphSegment(id = alloc.take(base, held), text = sep, index = charOffset))
            }
            charOffset += sep.length
        }
    }

    fun emitReuse(oi: Int) {
        var offset = charOffset
        for (seg in oldWords[oi].segments) {
            alloc.reserve(seg.id)
            segments.add(if (seg.index == offset) seg else seg.copy(index = offset))
            offset += seg.text.length
        }
    }

    fun emitMorph(oi: Int, newWord: String) {
        val oldCharSegs = cut(oi)
        val newGraphemeRanges = segmenter.graphemes(newWord, locale)
        val oldTexts = oldCharSegs.map { it.text }
        val newTexts = List(newGraphemeRanges.size) { ci ->
            val gr = newGraphemeRanges[ci]
            newWord.substring(gr.first, gr.last + 1)
        }
        val oldCharKeys = if (fold != null) oldTexts.map(fold) else oldTexts
        val newCharKeys = if (fold != null) newTexts.map(fold) else newTexts
        val (oldCharLcs, newCharLcs) = lcsIndices(oldCharKeys, newCharKeys, budget = cellBudget)

        val newCharToOldSeg = arrayOfNulls<MorphSegment>(newTexts.size)
        for (k in newCharLcs.indices) {
            val matchedOldIdx = oldCharLcs[k]
            if (matchedOldIdx in oldCharSegs.indices) {
                newCharToOldSeg[newCharLcs[k]] = oldCharSegs[matchedOldIdx]
            }
        }

        val keyBase = if (newWord.length <= INLINE_KEY_MAX_LEN) newWord else alloc.take("\u0000w", held)
        for (ci in newTexts.indices) {
            val gr = newGraphemeRanges[ci]
            val idx = charOffset + gr.first
            val oldSeg = newCharToOldSeg[ci]
            if (oldSeg != null) {
                alloc.reserve(oldSeg.id)
                segments.add(MorphSegment(id = oldSeg.id, text = newTexts[ci], index = idx))
            } else {
                segments.add(
                    MorphSegment(
                        id = alloc.take("$keyBase~$ci", held),
                        text = newTexts[ci],
                        index = idx,
                    ),
                )
            }
        }
    }

    for (ni in newWordStrings.indices) {
        pushSeparators(newSeparators[ni])

        val plan = plans[ni]
        val newWord = newWordStrings[ni]
        val localCursor = effectiveCursor?.let { it - charOffset }
            ?.takeIf { it in 0..newWord.length }

        when (plan) {
            is WordPlan.Reuse -> emitReuse(plan.oi)
            is WordPlan.Plugin -> {
                val oldGroup = oldWords[plan.oi]
                val stagedSplits = LinkedHashMap<String, List<MorphSegment>>()
                val stagedIds = HashSet<String>()
                val stagedNextSuffix = HashMap<String, Int>()
                var stagedCut: List<MorphSegment>? = null
                val allowedOldIds = HashSet<String>(oldGroup.segments.size * 2)
                for (s in oldGroup.segments) allowedOldIds.add(s.id)

                val cutResult = plan.plugin.segment(
                    word = newWord,
                    context = SegmentContext(
                        locale = locale,
                        previous = oldGroup.segments,
                        cursor = localCursor,
                        splitter = {
                            stagedCut ?: splitIntoGraphemes(
                                oldGroup,
                                stagedSplits,
                                segmenter,
                                locale,
                                alloc,
                                held,
                                stagedIds,
                                stagedNextSuffix,
                            ).also { cutList ->
                                stagedCut = cutList
                                for (splitId in stagedSplits.keys) allowedOldIds.remove(splitId)
                                for (s in cutList) allowedOldIds.add(s.id)
                            }
                        },
                        idAllocator = pluginIds(plan.plugin, alloc, stagedIds, stagedNextSuffix, held, allowedOldIds),
                        cellBudget = cellBudget,
                    ),
                )

                if (cutResult != null && validateSegmentCut(newWord, cutResult, alloc, held, allowedOldIds, locale, segmenter)) {
                    alloc.commitStagedSuffixes(stagedNextSuffix)
                    if (stagedSplits.isNotEmpty()) {
                        splits.putAll(stagedSplits)
                        for (parts in stagedSplits.values) {
                            for (part in parts) alloc.reserve(part.id)
                        }
                    }
                    stagedCut?.let { cuts[plan.oi] = it }
                    for (s in cutResult) alloc.reserve(s.id)
                    segments.addAll(stampOffsets(cutResult, charOffset))
                } else {
                    if (declinedWords == null) {
                        (newlyDeclined ?: HashSet<String>().also { newlyDeclined = it }).add(newWord)
                    } else {
                        // Safety fallback on retry pass: respect same-gap + default eligibility.
                        when {
                            oldGroup.word == newWord -> emitReuse(plan.oi)
                            oldGaps[plan.oi] == newGaps[ni] && !oldComplex[plan.oi] && !newComplex[ni] &&
                                defaultSimilarity(plan.oi, ni) > MIN_SIMILARITY -> emitMorph(plan.oi, newWord)
                            else -> emitFreshTextWord(
                                newWord,
                                charOffset,
                                freshLetters,
                                locale,
                                segmenter,
                                alloc,
                                held,
                                segments,
                            )
                        }
                    }
                }
            }
            is WordPlan.Morph -> emitMorph(plan.oi, newWord)
            is WordPlan.Fresh -> {
                val plugin = claimOf(newWord)
                val accepted = if (plugin != null) {
                    val stagedIds = HashSet<String>()
                    val stagedNextSuffix = HashMap<String, Int>()
                    val cutResult = plugin.segment(
                        word = newWord,
                        context = SegmentContext(
                            locale = locale,
                            previous = null,
                            cursor = localCursor,
                            splitter = { emptyList() },
                            idAllocator = pluginIds(plugin, alloc, stagedIds, stagedNextSuffix, held, allowedOldIds = null),
                            cellBudget = cellBudget,
                        ),
                    )
                    if (cutResult != null && validateSegmentCut(newWord, cutResult, alloc, held, allowedOldIds = null, locale, segmenter)) {
                        alloc.commitStagedSuffixes(stagedNextSuffix)
                        for (s in cutResult) alloc.reserve(s.id)
                        cutResult
                    } else {
                        if (declinedWords == null) {
                            (newlyDeclined ?: HashSet<String>().also { newlyDeclined = it }).add(newWord)
                        }
                        null
                    }
                } else {
                    null
                }
                if (accepted != null) {
                    segments.addAll(stampOffsets(accepted, charOffset))
                } else if (newlyDeclined == null) {
                    emitFreshTextWord(newWord, charOffset, freshLetters, locale, segmenter, alloc, held, segments)
                }
            }
        }

        charOffset += newWord.length
    }

    if (newlyDeclined != null) {
        return diffMorphWithMetrics(
            rawOld = old,
            newText = newText,
            locale = locale,
            segmenter = segmenter,
            plugins = plugins,
            cursorIndex = cursorIndex,
            declinedWords = newlyDeclined,
            sharedBudget = cellBudget,
            priorProbes = priorProbes + alloc.suffixProbes,
            realIds = realIds,
        )
    }

    pushSeparators(trailingSeparators)

    return finish(buildDiffResult(old, segments, splits))
}

private fun buildDiffResult(
    old: List<MorphSegment>,
    segments: List<MorphSegment>,
    splits: Map<String, List<MorphSegment>>,
): MorphDiffResult {
    val effectiveOld = if (splits.isEmpty()) {
        old
    } else {
        val expanded = ArrayList<MorphSegment>(old.size + splits.size * 4)
        for (seg in old) {
            val split = splits[seg.id]
            if (split != null) expanded.addAll(split) else expanded.add(seg)
        }
        expanded
    }

    val oldById = HashMap<String, MorphSegment>(effectiveOld.size * 2)
    for (seg in effectiveOld) oldById[seg.id] = seg

    val persist = ArrayList<PersistedSegment>(minOf(effectiveOld.size, segments.size))
    val enter = ArrayList<MorphSegment>()
    val keptIds = HashSet<String>(minOf(effectiveOld.size, segments.size) * 2)

    for (seg in segments) {
        val prev = oldById[seg.id]
        if (prev != null) {
            persist.add(PersistedSegment(prev, seg))
            keptIds.add(seg.id)
        } else {
            enter.add(seg)
        }
    }

    val exit = ArrayList<MorphSegment>()
    for (seg in effectiveOld) {
        if (seg.id !in keptIds) exit.add(seg)
    }

    val (replaces, replacedBy) = if (exit.isEmpty() || enter.isEmpty()) {
        emptyMap<String, MorphSegment>() to emptyMap()
    } else computeReplacements(effectiveOld, segments, keptIds)

    return MorphDiffResult(
        persist = persist,
        enter = enter,
        exit = exit,
        segments = segments,
        splits = splits,
        replaces = replaces,
        replacedBy = replacedBy,
    )
}

private fun computeReplacements(
    before: List<MorphSegment>,
    after: List<MorphSegment>,
    keptIds: Set<String>,
): Pair<Map<String, MorphSegment>, Map<String, MorphSegment>> {
    fun gaps(order: List<MorphSegment>): HashMap<String, ArrayList<MorphSegment>> {
        val byGap = HashMap<String, ArrayList<MorphSegment>>()
        var gap = ""
        for (seg in order) {
            if (seg.id in keptIds) {
                gap = seg.id
            } else {
                byGap.getOrPut(gap) { ArrayList() }.add(seg)
            }
        }
        return byGap
    }

    val wasByGap = gaps(before)
    val arrByGap = gaps(after)
    val replaces = HashMap<String, MorphSegment>()
    val replacedBy = HashMap<String, MorphSegment>()

    for ((gap, arriving) in arrByGap) {
        val leaving = wasByGap[gap] ?: continue
        val pairs = minOf(arriving.size, leaving.size)
        for (i in 0 until pairs) {
            val arr = arriving[i]
            val old = leaving[i]
            replaces[arr.id] = old
            replacedBy[old.id] = arr
        }
    }
    return replaces to replacedBy
}

/**
 * Longest common subsequence as paired index arrays. Walked forwards so ties go to the earliest
 * match — matching upstream torph's `lcsIndices`.
 *
 * Matrix cell count is checked in `Long` against [maxCells] and [budget] before allocation.
 * When over budget, common suffix elements are also trimmed and any remaining middle past the
 * budget degrades cleanly to prefix + suffix matches without allocating a DP table.
 */
internal fun <T> lcsIndices(
    a: List<T>,
    b: List<T>,
    budget: CellBudget? = null,
    maxCells: Long = MAX_LCS_CELLS,
): Pair<IntArray, IntArray> {
    val m = a.size
    val n = b.size
    if (m == 0 || n == 0) return IntArray(0) to IntArray(0)

    var prefix = 0
    while (prefix < m && prefix < n && a[prefix] == b[prefix]) {
        prefix++
    }
    if (prefix == m || prefix == n) {
        val idx = IntArray(prefix) { it }
        return idx to idx.copyOf()
    }

    var rm = m - prefix
    var rn = n - prefix
    val limit = if (budget != null) minOf(maxCells, budget.remaining.coerceAtLeast(0L)) else maxCells
    var suffix = 0

    // Only trim common suffix when the full remaining table would exceed budget, so normal runs
    // preserve exact forward tie-breaking.
    if ((rm.toLong() + 1L) * (rn.toLong() + 1L) > limit) {
        while (suffix < rm && suffix < rn && a[m - 1 - suffix] == b[n - 1 - suffix]) {
            suffix++
        }
        rm -= suffix
        rn -= suffix
        val cellsAfterSuffix = (rm.toLong() + 1L) * (rn.toLong() + 1L)
        if (rm == 0 || rn == 0 || cellsAfterSuffix > limit || cellsAfterSuffix > Int.MAX_VALUE.toLong()) {
            val total = prefix + suffix
            val ai = IntArray(total)
            val bi = IntArray(total)
            for (k in 0 until prefix) {
                ai[k] = k
                bi[k] = k
            }
            for (k in 0 until suffix) {
                ai[prefix + k] = m - suffix + k
                bi[prefix + k] = n - suffix + k
            }
            return ai to bi
        }
    }

    val cells = (rm.toLong() + 1L) * (rn.toLong() + 1L)
    if (cells > limit || cells > Int.MAX_VALUE.toLong()) {
        val idx = IntArray(prefix) { it }
        return idx to idx.copyOf()
    }
    budget?.consume(cells)

    val codes = HashMap<T, Int>(rm + rn)
    val aCodes = IntArray(rm) { codes.getOrPut(a[prefix + it]) { codes.size } }
    val bCodes = IntArray(rn) { codes.getOrPut(b[prefix + it]) { codes.size } }

    val cols = rn + 1
    val dp = IntArray(cells.toInt())

    for (i in rm - 1 downTo 0) {
        val row = i * cols
        val next = row + cols
        val ac = aCodes[i]
        for (j in rn - 1 downTo 0) {
            dp[row + j] = if (ac == bCodes[j]) {
                dp[next + j + 1] + 1
            } else {
                maxOf(dp[next + j], dp[row + j + 1])
            }
        }
    }

    val midLen = dp[0]
    val totalLen = prefix + midLen + suffix
    val ai = IntArray(totalLen)
    val bi = IntArray(totalLen)
    for (k in 0 until prefix) {
        ai[k] = k
        bi[k] = k
    }
    var outIdx = prefix
    var i = 0
    var j = 0
    while (i < rm && j < rn) {
        if (aCodes[i] == bCodes[j]) {
            ai[outIdx] = prefix + i
            bi[outIdx] = prefix + j
            outIdx++
            i++
            j++
        } else if (dp[(i + 1) * cols + j] >= dp[i * cols + j + 1]) {
            i++
        } else {
            j++
        }
    }
    for (k in 0 until suffix) {
        ai[outIdx + k] = m - suffix + k
        bi[outIdx + k] = n - suffix + k
    }
    return ai to bi
}
