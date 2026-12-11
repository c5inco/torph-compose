package des.c5inco.torph.core

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

private const val PLUGIN_ID_PREFIX = "\u0000p"
private const val MIN_SIMILARITY = 0.4
private const val MAX_MORPH_PAIRINGS = 2_500L
internal const val MAX_LCS_CELLS: Long = 1_000_000L
private const val INLINE_KEY_MAX_LEN = 32

private val pluginCounters = ConcurrentHashMap<String, AtomicLong>()

private val shapingComplexScripts: Set<Character.UnicodeScript> = setOf(
    Character.UnicodeScript.ARABIC, Character.UnicodeScript.SYRIAC, Character.UnicodeScript.NKO,
    Character.UnicodeScript.DEVANAGARI, Character.UnicodeScript.BENGALI, Character.UnicodeScript.GURMUKHI,
    Character.UnicodeScript.GUJARATI, Character.UnicodeScript.ORIYA, Character.UnicodeScript.TAMIL,
    Character.UnicodeScript.TELUGU, Character.UnicodeScript.KANNADA, Character.UnicodeScript.MALAYALAM,
    Character.UnicodeScript.SINHALA, Character.UnicodeScript.THAI, Character.UnicodeScript.LAO,
    Character.UnicodeScript.KHMER, Character.UnicodeScript.MYANMAR, Character.UnicodeScript.TIBETAN,
    Character.UnicodeScript.MONGOLIAN, Character.UnicodeScript.HEBREW,
)

/**
 * Default dependency-free [Segmenter] for [segmentMorph] and [diffMorph].
 *
 * Unlike the legacy [SimpleSegmenter] (which is kept untouched for [segmentText]), this segmenter
 * pairs regional-indicator flags, keeps ZWJ/keycap/modifier emoji intact in both grapheme and word
 * modes, and keeps spacing/enclosing combining marks and joiners attached to their words.
 * On Android, prefer an ICU-backed [Segmenter] in production.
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
            i += Character.charCount(cp)
            if (cls != 2) {
                while (i < text.length) {
                    val next = text.codePointAt(i)
                    if (classify(next) != cls) break
                    i += Character.charCount(next)
                }
                if (cls == 0) i = advanceGrapheme(text, i, cp)
            } else {
                i = advanceGrapheme(text, i, cp)
            }
            out.add(start until i)
        }
        return out
    }

    private fun advanceGrapheme(text: String, pos: Int, firstCp: Int): Int {
        var i = pos
        if (firstCp in 0x1F1E6..0x1F1FF && i < text.length) {
            val next = text.codePointAt(i)
            if (next in 0x1F1E6..0x1F1FF) i += Character.charCount(next)
        }
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val type = Character.getType(cp)
            val extend = type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                cp in 0xFE00..0xFE0F || cp in 0x1F3FB..0x1F3FF || cp == 0x200D
            if (!extend) break
            i += Character.charCount(cp)
            if (cp == 0x200D && i < text.length) {
                i += Character.charCount(text.codePointAt(i))
            }
        }
        return i
    }

    private fun classify(cp: Int): Int {
        val type = Character.getType(cp)
        return when {
            Character.isLetterOrDigit(cp) ||
                type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt() ||
                cp == 0x200C || cp == 0x200D ||
                cp == '\''.code || cp == 0x2019 -> 0
            Character.isWhitespace(cp) -> 1
            else -> 2
        }
    }
}

private fun isMarkType(type: Int): Boolean =
    type == Character.NON_SPACING_MARK.toInt() ||
        type == Character.COMBINING_SPACING_MARK.toInt() ||
        type == Character.ENCLOSING_MARK.toInt()

private fun isWordExtender(cp: Int): Boolean =
    isMarkType(Character.getType(cp)) || cp == 0x200C || cp == 0x200D

private fun isSpacingOrEnclosingBreakChar(cp: Int): Boolean {
    val type = Character.getType(cp)
    return type == Character.COMBINING_SPACING_MARK.toInt() ||
        type == Character.ENCLOSING_MARK.toInt() ||
        cp == 0x200C || cp == 0x200D
}

/** True when any letter or combining mark in [text] belongs to a script needing contextual shaping. */
private fun containsComplexScript(text: String): Boolean {
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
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

private fun isAllExtenders(text: String): Boolean {
    if (text.isEmpty()) return false
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        if (!isWordExtender(cp)) return false
        i += Character.charCount(cp)
    }
    return true
}

internal class CellBudget(var remaining: Long = MAX_LCS_CELLS)

internal class IdAllocator {
    private val used = HashSet<String>()
    private val nextSuffix = HashMap<String, Int>()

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
            val candidate = "$base~$i"
            if (isFree(candidate, held)) {
                used.add(candidate)
                nextSuffix[base] = i + 1
                return candidate
            }
            i++
        }
    }

    /** Allocates into [staged] without mutating [used] until the caller commits. */
    fun takeStaged(
        base: String,
        staged: MutableSet<String>,
        held: Set<String>?,
        allowedOldIds: Set<String>?,
    ): String {
        fun free(id: String): Boolean =
            id !in used && id !in staged && (held == null || id !in held || (allowedOldIds != null && id in allowedOldIds))

        if (free(base)) {
            staged.add(base)
            return base
        }
        var i = nextSuffix[base] ?: 1
        while (true) {
            val candidate = "$base~$i"
            if (free(candidate)) {
                staged.add(candidate)
                return candidate
            }
            i++
        }
    }

    private fun isFree(id: String, held: Set<String>?): Boolean =
        id !in used && (held == null || id !in held)
}

internal fun pluginIds(
    plugin: MorphCutter,
    alloc: IdAllocator,
    staged: MutableSet<String>? = null,
    held: Set<String>? = null,
    allowedOldIds: Set<String>? = null,
): (String?) -> String {
    val prefix = "$PLUGIN_ID_PREFIX${plugin.name}\u0000"
    return { base ->
        val raw = if (base == null) {
            val counter = pluginCounters.computeIfAbsent(plugin.name) { AtomicLong(0L) }
            "$prefix${counter.getAndIncrement()}"
        } else {
            "$prefix${base.replace("\u0000", "")}"
        }
        if (staged != null) {
            alloc.takeStaged(raw, staged, held, allowedOldIds)
        } else {
            alloc.take(raw, held)
        }
    }
}

private fun isSeparatorChar(ch: Char): Boolean = ch == ' ' || ch == '\u00A0' || ch == '\n'

private fun isSeparatorSegment(seg: MorphSegment): Boolean =
    seg.text.length == 1 && isSeparatorChar(seg.text[0])

private fun isSpaceRun(text: String): Boolean {
    if (text.isEmpty()) return false
    for (i in text.indices) {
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

private fun validateWholeCut(cut: List<MorphSegment>): Boolean {
    val seen = HashSet<String>(cut.size * 2)
    for (seg in cut) {
        if (seg.id.isEmpty() || !seen.add(seg.id)) return false
    }
    return true
}

private fun validateSegmentCut(
    word: String,
    cut: List<MorphSegment>,
    alloc: IdAllocator,
    held: Set<String>?,
    allowedOldIds: Set<String>?,
): Boolean {
    val seen = HashSet<String>(cut.size * 2)
    var totalLen = 0
    for (seg in cut) {
        if (seg.id.isEmpty() || !seen.add(seg.id)) return false
        if (alloc.has(seg.id)) return false
        if (held != null && seg.id in held && (allowedOldIds == null || seg.id !in allowedOldIds)) {
            return false
        }
        totalLen += seg.text.length
    }
    if (totalLen != word.length) return false
    var pos = 0
    for (seg in cut) {
        if (!word.regionMatches(pos, seg.text, 0, seg.text.length)) return false
        pos += seg.text.length
    }
    return true
}

private fun tryWhole(
    value: String,
    locale: Locale,
    previous: List<MorphSegment>,
    plugins: List<MorphCutter>,
): List<MorphSegment>? {
    if (plugins.isEmpty()) return null
    for (plugin in plugins) {
        val alloc = IdAllocator()
        for (seg in previous) alloc.reserve(seg.id)
        val cut = plugin.whole(value, WholeContext(locale, previous, pluginIds(plugin, alloc)))
        if (cut != null && validateWholeCut(cut)) return stampOffsets(cut, 0)
    }
    return null
}

private fun allocSegmentId(part: String, index: Int, alloc: IdAllocator, held: Set<String>?): String =
    if (alloc.has(part) || (held != null && part in held)) {
        alloc.take("$part-$index", held)
    } else {
        alloc.take(part, held)
    }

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
    if (gRanges.isEmpty()) return emptyList()
    val out = ArrayList<IntRange>(gRanges.size)
    var k = 0
    while (k < gRanges.size) {
        val gr = gRanges[k]
        val gText = text.substring(gr.first, gr.last + 1)
        if (gText == " " || gText == "\u00A0" || !containsComplexScript(gText)) {
            out.add(gr)
            k++
            continue
        }
        // Merge maximal contiguous complex-script run (including trailing combining marks/joiners).
        var endK = k + 1
        while (endK < gRanges.size) {
            val nextRange = gRanges[endK]
            val nextText = text.substring(nextRange.first, nextRange.last + 1)
            if (nextText == " " || nextText == "\u00A0") break
            if (!containsComplexScript(nextText) && !isAllExtenders(nextText)) break
            endK++
        }
        val runStart = gRanges[k].first
        val runEnd = gRanges[endK - 1].last + 1
        val runText = text.substring(runStart, runEnd)

        // Allow segmenter word breaks inside a complex run (e.g., Thai under ICU) only when every
        // break lands on a grapheme boundary and never isolates a combining mark or joiner.
        val subWords = segmenter.words(runText, locale)
        if (subWords.size > 1 && isValidComplexSubWordSplit(runText, subWords, gRanges, k, endK, runStart)) {
            for (sw in subWords) out.add((runStart + sw.first)..(runStart + sw.last))
        } else {
            out.add(runStart until runEnd)
        }
        k = endK
    }
    return out
}

private fun isValidComplexSubWordSplit(
    runText: String,
    subWords: List<IntRange>,
    gRanges: List<IntRange>,
    fromK: Int,
    toK: Int,
    runStart: Int,
): Boolean {
    val boundaries = HashSet<Int>((toK - fromK + 1) * 2)
    for (i in fromK until toK) boundaries.add(gRanges[i].first - runStart)
    boundaries.add(runText.length)

    for (sw in subWords) {
        if (sw.first !in boundaries || (sw.last + 1) !in boundaries) return false
        if (isWordExtender(runText.codePointAt(sw.first))) return false
        if (isSpacingOrEnclosingBreakChar(runText.codePointBefore(sw.last + 1))) return false
    }
    return true
}

/**
 * Splits [line] by word boundaries while guaranteeing that no grapheme cluster is torn apart and
 * that combining spacing/enclosing marks or joiners never split a shaping-sensitive word.
 */
private fun wordAwareRuns(
    line: String,
    locale: Locale,
    segmenter: Segmenter,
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
        val start = wRanges[wi].first
        var end = wRanges[wi].last + 1
        wi++
        while (gi < gRanges.size && gRanges[gi].last + 1 <= start) gi++
        // Extend end until it lands on or past the end of the grapheme containing (end - 1).
        while (true) {
            while (gi < gRanges.size && gRanges[gi].last + 1 < end) gi++
            if (gi < gRanges.size && gRanges[gi].first < end && gRanges[gi].last + 1 > end) {
                val targetEnd = gRanges[gi].last + 1
                while (wi < wRanges.size && end < targetEnd) {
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

    // 2. Re-join complex-script pieces that a simple word segmenter split on Mc/Me/ZWJ/ZWNJ.
    if (graphemeSafe.size <= 1) return graphemeSafe
    val out = ArrayList<IntRange>(graphemeSafe.size)
    var curStart = graphemeSafe[0].first
    var curEnd = graphemeSafe[0].last + 1
    for (i in 1 until graphemeSafe.size) {
        val next = graphemeSafe[i]
        val prevText = line.substring(curStart, curEnd)
        val nextText = line.substring(next.first, next.last + 1)
        val shouldJoin = !isSpaceRun(prevText) && !isSpaceRun(nextText) && (
            isWordExtender(line.codePointAt(next.first)) ||
                (
                    isSpacingOrEnclosingBreakChar(line.codePointBefore(curEnd)) &&
                        containsComplexScript(prevText) && containsComplexScript(nextText)
                )
        )
        if (shouldJoin) {
            curEnd = next.last + 1
        } else {
            out.add(curStart until curEnd)
            curStart = next.first
            curEnd = next.last + 1
        }
    }
    out.add(curStart until curEnd)
    return out
}

private fun segmentLine(
    line: String,
    locale: Locale,
    segmenter: Segmenter,
    byWord: Boolean,
    offset: Int,
    alloc: IdAllocator,
    held: Set<String>? = null,
): List<MorphSegment> {
    val out = ArrayList<MorphSegment>()
    val runs = if (byWord) {
        wordAwareRuns(line, locale, segmenter)
    } else {
        graphemeAwareRuns(line, locale, segmenter)
    }
    for (r in runs) {
        val part = line.substring(r.first, r.last + 1)
        val partOffset = offset + r.first
        if (isSpaceRun(part)) {
            for (k in part.indices) {
                val idx = partOffset + k
                out.add(
                    MorphSegment(
                        id = alloc.take("space-$idx", held),
                        text = part.substring(k, k + 1),
                        index = idx,
                    ),
                )
            }
        } else {
            out.add(
                MorphSegment(
                    id = allocSegmentId(part, partOffset, alloc, held),
                    text = part,
                    index = partOffset,
                ),
            )
        }
    }
    return out
}

private fun expandClaims(
    segments: List<MorphSegment>,
    plugins: List<MorphCutter>,
    locale: Locale,
    alloc: IdAllocator,
    held: Set<String>? = null,
): List<MorphSegment> {
    if (plugins.isEmpty()) return segments
    val claimCtx = ClaimContext(locale)
    val out = ArrayList<MorphSegment>(segments.size)
    val run = ArrayList<MorphSegment>()

    fun flush() {
        if (run.isEmpty()) return
        val word = if (run.size == 1) run[0].text else buildString { for (s in run) append(s.text) }
        val startOffset = run[0].index
        val plugin = plugins.firstOrNull { it.claim(word, claimCtx) }
        val claimed = if (plugin != null) {
            val staged = HashSet<String>()
            val candidate = plugin.segment(
                word = word,
                context = SegmentContext(
                    locale = locale,
                    previous = null,
                    cursor = null,
                    splitter = { emptyList() },
                    idAllocator = pluginIds(plugin, alloc, staged, held, allowedOldIds = null),
                ),
            )
            if (candidate != null && validateSegmentCut(word, candidate, alloc, held, allowedOldIds = null)) {
                for (s in candidate) alloc.reserve(s.id)
                candidate
            } else {
                null
            }
        } else {
            null
        }
        if (claimed != null) {
            out.addAll(stampOffsets(claimed, startOffset))
        } else {
            out.addAll(run)
        }
        run.clear()
    }

    for (seg in segments) {
        if (isSeparatorSegment(seg)) {
            flush()
            out.add(seg)
        } else {
            run.add(seg)
        }
    }
    flush()
    return out
}

private fun segmentMorphWithoutWhole(
    text: String,
    locale: Locale,
    segmenter: Segmenter,
    plugins: List<MorphCutter>,
    held: Set<String>? = null,
): List<MorphSegment> {
    if (text.isEmpty()) return emptyList()
    val hasNewlines = text.indexOf('\n') >= 0
    val letters = plugins.any { it.letters }
    val byWord = !letters && (text.indexOf(' ') >= 0 || hasNewlines)
    val alloc = IdAllocator()

    if (hasNewlines) {
        val allSegments = ArrayList<MorphSegment>()
        var lineStart = 0
        var pos = 0
        while (pos <= text.length) {
            if (pos == text.length || text[pos] == '\n') {
                if (pos > lineStart) {
                    val line = text.substring(lineStart, pos)
                    allSegments.addAll(segmentLine(line, locale, segmenter, !letters, lineStart, alloc, held))
                }
                if (pos < text.length) {
                    allSegments.add(MorphSegment(id = alloc.take("newline-$pos", held), text = "\n", index = pos))
                }
                lineStart = pos + 1
            }
            pos++
        }
        return expandClaims(allSegments, plugins, locale, alloc, held)
    }

    val segments = segmentLine(text, locale, segmenter, byWord, 0, alloc, held)
    return expandClaims(segments, plugins, locale, alloc, held)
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
    val wholeResult = tryWhole(text, locale, emptyList(), plugins)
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
): List<MorphSegment> {
    val out = ArrayList<MorphSegment>(oldGroup.word.length)
    for (seg in oldGroup.segments) {
        if (seg.text.length <= 1) {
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
        } else if (stagedIds != null) {
            alloc.takeStaged("\u0000s", stagedIds, held, allowedOldIds = null)
        } else {
            alloc.take("\u0000s", held)
        }
        val charSegs = List(ranges.size) { i ->
            val r = ranges[i]
            val id = if (stagedIds != null) {
                alloc.takeStaged("$baseKey:$i", stagedIds, held, allowedOldIds = null)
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

private fun charSimilarity(
    a: String,
    b: String,
    fold: ((String) -> String)?,
    segmenter: Segmenter,
    locale: Locale,
    budget: CellBudget,
): Double {
    if (a.isEmpty() || b.isEmpty()) return 0.0
    val ag = graphemeStrings(a, segmenter, locale)
    val bg = graphemeStrings(b, segmenter, locale)
    val ak = if (fold != null) ag.map(fold) else ag
    val bk = if (fold != null) bg.map(fold) else bg
    val (matched, _) = lcsIndices(ak, bk, budget = budget)
    return matched.size.toDouble() / maxOf(ag.size, bg.size)
}

private fun pairAffinity(
    plugins: List<MorphCutter>,
    from: String,
    to: String,
    fold: ((String) -> String)?,
    segmenter: Segmenter,
    locale: Locale,
    budget: CellBudget,
): Double {
    for (plugin in plugins) {
        val score = plugin.affinity(from, to)
        if (score != null) return score
    }
    return charSimilarity(from, to, fold, segmenter, locale, budget)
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

private fun splitNewText(text: String): Triple<List<String>, List<String>, String> {
    val words = ArrayList<String>()
    val sepsBefore = ArrayList<String>()
    val pending = StringBuilder()
    var wordStart = -1

    for (i in text.indices) {
        val ch = text[i]
        if (isSeparatorChar(ch)) {
            if (wordStart >= 0) {
                sepsBefore.add(pending.toString())
                pending.setLength(0)
                words.add(text.substring(wordStart, i))
                wordStart = -1
            }
            pending.append(ch)
        } else if (wordStart < 0) {
            wordStart = i
        }
    }
    if (wordStart >= 0) {
        sepsBefore.add(pending.toString())
        pending.setLength(0)
        words.add(text.substring(wordStart))
    }
    return Triple(words, sepsBefore, pending.toString())
}

private fun matchesDefaultGraphemeIds(segments: List<MorphSegment>): Boolean {
    val seen = HashSet<String>(segments.size * 2)
    for (seg in segments) {
        val expected = if (seg.text in seen) "${seg.text}-${seg.index}" else seg.text
        if (seg.id != expected) return false
        seen.add(seg.id)
    }
    return true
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

/**
 * Matches [old] against [newText] using upstream torph 0.2's word-first diff and [plugins].
 *
 * 1. If a plugin provides a valid non-null [MorphCutter.whole] cut, that result is diffed against [old].
 * 2. An edit between single-word plain strings whose old segments follow default grapheme IDs takes
 *    the fast re-segmentation path; identical text always reuses existing segments.
 * 3. Words are aligned by LCS on structured plugin-namespaced tokens, then reordered exact matches,
 *    then intra-gap similarity pairing (using [MorphCutter.affinity] or grapheme LCS similarity),
 *    respecting [MorphCutter.maxShift].
 * 4. Words in shaping-sensitive scripts are never split for character morphing or under
 *    [MorphCutter.letters].
 * 5. All LCS work stays within a shared cell budget (`MAX_LCS_CELLS`) and degrades gracefully
 *    rather than throwing or stalling.
 */
public fun diffMorph(
    old: List<MorphSegment>,
    newText: String,
    locale: Locale = Locale.getDefault(),
    segmenter: Segmenter = MorphSegmenter,
    plugins: List<MorphCutter> = listOf(NumbersCutter),
    cursorIndex: Int? = null,
): MorphDiffResult {
    val wholeResult = tryWhole(newText, locale, old, plugins)
    if (wholeResult != null) {
        return buildDiffResult(old, wholeResult, emptyMap())
    }

    if (old.isEmpty()) {
        val segments = segmentMorphWithoutWhole(newText, locale, segmenter, plugins)
        return buildDiffResult(emptyList(), segments, emptyMap())
    }

    if (newText.isEmpty()) {
        return buildDiffResult(old, emptyList(), emptyMap())
    }

    val claimCtx = ClaimContext(locale)
    val claimCache = HashMap<String, MorphCutter?>()
    fun claimOf(word: String): MorphCutter? {
        if (plugins.isEmpty()) return null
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

    val newHasSpaces = newText.indexOf(' ') >= 0 || newText.indexOf('\u00A0') >= 0
    val newHasNewlines = newText.indexOf('\n') >= 0
    val oldWords = groupIntoWords(old)
    val oldHasSeparators = old.any { isSeparatorSegment(it) }

    // Only consult plugin touches/claim for the single-word fast path once cheap checks pass.
    val eligibleForFastPath = !oldHasSeparators && !newHasSpaces && !newHasNewlines &&
        oldWords.size == 1 && oldWords[0].word != newText &&
        (oldWords[0].segments.size > 1 || oldWords[0].word.length <= 1 || containsComplexScript(oldWords[0].word)) &&
        matchesDefaultGraphemeIds(old)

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
            val segments = segmentMorphWithoutWhole(newText, locale, segmenter, plugins)
            return buildDiffResult(old, segments, emptyMap())
        }
    }

    val held = old.mapTo(HashSet(old.size * 2)) { it.id }
    val (newWordStrings, newSeparators, trailingSeparators) = splitNewText(newText)
    val oldWordStrings = oldWords.map { it.word }

    if (oldWordStrings.size.toLong() * newWordStrings.size.toLong() > MAX_LCS_CELLS) {
        // Pass held so regenerated text-derived IDs do not falsely persist words past maxShift.
        val segments = segmentMorphWithoutWhole(newText, locale, segmenter, plugins, held = held)
        return buildDiffResult(old, segments, emptyMap())
    }

    val cellBudget = CellBudget(MAX_LCS_CELLS)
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

    // Exact-match reordered words that LCS could not capture (order-preserving).
    val exactUsed = BooleanArray(oldWordStrings.size)
    var exactCount = 0
    for (ni in newUnmatched) {
        val nt = newTokens[ni]
        for (oi in oldUnmatched) {
            if (exactUsed[oi]) continue
            if (nt == oldTokens[oi]) {
                newToOldWord[ni] = oi
                exactUsed[oi] = true
                exactCount++
                break
            }
        }
    }
    if (exactCount > 0) {
        oldUnmatched = oldUnmatched.filter { !exactUsed[it] }.toIntArray()
        newUnmatched = newUnmatched.filter { newToOldWord[it] < 0 }.toIntArray()
    }

    val morphPairs = IntArray(newWordStrings.size) { -1 }
    val usedOld = BooleanArray(oldWordStrings.size)

    // Gaps are from LCS alone: reordered exact matches do not anchor gaps.
    val oldGaps = gapIndices(oldWordStrings.size, oldMatched)
    val newGaps = gapIndices(newWordStrings.size, newMatched)

    if (oldUnmatched.size.toLong() * newUnmatched.size.toLong() <= MAX_MORPH_PAIRINGS) {
        for (ni in newUnmatched) {
            val newWord = newWordStrings[ni]
            val newClaimed = claimOf(newWord) != null
            val newComplex = !newClaimed && containsComplexScript(newWord)
            var bestOi = -1
            var bestSim = MIN_SIMILARITY

            for (oi in oldUnmatched) {
                if (usedOld[oi]) continue
                if (oldGaps[oi] != newGaps[ni]) continue
                val oldWord = oldWordStrings[oi]
                // Never character-morph words whose scripts need contextual shaping.
                if (newComplex || (!newClaimed && containsComplexScript(oldWord))) continue
                val sim = pairAffinity(plugins, oldWord, newWord, fold, segmenter, locale, cellBudget)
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
            at += newSeparators[ni].length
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
    val claimedWordCount = newWordStrings.count { claimOf(it) != null }
    val effectiveCursor = if (claimedWordCount == 1) cursorIndex else null

    val alloc = IdAllocator()
    val splits = LinkedHashMap<String, List<MorphSegment>>()
    val cuts = HashMap<Int, List<MorphSegment>>()
    fun cut(oi: Int): List<MorphSegment> = cuts.getOrPut(oi) {
        splitIntoGraphemes(oldWords[oi], splits, segmenter, locale, alloc, held)
    }
    for (plan in plans) {
        if (plan is WordPlan.Morph) cut(plan.oi)
    }

    // Only reuse an old separator ID at the same offset when old actually had that separator.
    val oldSepById = HashMap<String, String>()
    for (seg in old) {
        if (isSeparatorSegment(seg)) oldSepById[seg.id] = seg.text
    }

    val freshLetters = letters || (!newHasSpaces && !newHasNewlines)
    val segments = ArrayList<MorphSegment>(newText.length.coerceAtLeast(16))
    var charOffset = 0

    fun pushSeparators(seps: String) {
        for (i in seps.indices) {
            val sep = seps[i]
            val base = if (sep == '\n') "newline-$charOffset" else "space-$charOffset"
            val text = sep.toString()
            val id = if (oldSepById[base] == text && !alloc.has(base)) {
                alloc.reserve(base)
                base
            } else {
                alloc.take(base, held)
            }
            segments.add(MorphSegment(id = id, text = text, index = charOffset))
            charOffset++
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
        val oldKeys = if (fold != null) oldTexts.map(fold) else oldTexts
        val newKeys = if (fold != null) newTexts.map(fold) else newTexts
        val (oldCharLcs, newCharLcs) = lcsIndices(oldKeys, newKeys, budget = cellBudget)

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

        when (plan) {
            is WordPlan.Reuse -> emitReuse(plan.oi)
            is WordPlan.Plugin -> {
                val oldGroup = oldWords[plan.oi]
                val stagedSplits = LinkedHashMap<String, List<MorphSegment>>()
                val stagedIds = HashSet<String>()
                var stagedCut: List<MorphSegment>? = null
                val allowedOldIds = HashSet<String>(oldGroup.segments.size * 2)
                for (s in oldGroup.segments) allowedOldIds.add(s.id)

                val localCursor = effectiveCursor?.let { it - charOffset }
                    ?.takeIf { it in 0..newWord.length }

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
                            ).also { cutList ->
                                stagedCut = cutList
                                for (s in cutList) allowedOldIds.add(s.id)
                            }
                        },
                        idAllocator = pluginIds(plan.plugin, alloc, stagedIds, held, allowedOldIds),
                    ),
                )

                if (cutResult != null && validateSegmentCut(newWord, cutResult, alloc, held, allowedOldIds)) {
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
                    // Declined or invalid plugin cut: discard staged splits and run default plan.
                    when {
                        oldGroup.word == newWord -> emitReuse(plan.oi)
                        !containsComplexScript(oldGroup.word) && !containsComplexScript(newWord) ->
                            emitMorph(plan.oi, newWord)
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
            is WordPlan.Morph -> emitMorph(plan.oi, newWord)
            is WordPlan.Fresh -> {
                val plugin = claimOf(newWord)
                val accepted = if (plugin != null) {
                    val stagedIds = HashSet<String>()
                    val cutResult = plugin.segment(
                        word = newWord,
                        context = SegmentContext(
                            locale = locale,
                            previous = null,
                            cursor = null,
                            splitter = { emptyList() },
                            idAllocator = pluginIds(plugin, alloc, stagedIds, held, allowedOldIds = null),
                        ),
                    )
                    if (cutResult != null && validateSegmentCut(newWord, cutResult, alloc, held, allowedOldIds = null)) {
                        for (s in cutResult) alloc.reserve(s.id)
                        cutResult
                    } else {
                        null
                    }
                } else {
                    null
                }
                if (accepted != null) {
                    segments.addAll(stampOffsets(accepted, charOffset))
                } else {
                    emitFreshTextWord(newWord, charOffset, freshLetters, locale, segmenter, alloc, held, segments)
                }
            }
        }

        charOffset += newWord.length
    }

    pushSeparators(trailingSeparators)

    return buildDiffResult(old, segments, splits)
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

    val (replaces, replacedBy) = computeReplacements(effectiveOld, exit, segments, enter)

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
    exit: List<MorphSegment>,
    after: List<MorphSegment>,
    enter: List<MorphSegment>,
): Pair<Map<String, MorphSegment>, Map<String, MorphSegment>> {
    if (exit.isEmpty() || enter.isEmpty()) {
        return emptyMap<String, MorphSegment>() to emptyMap()
    }
    val leavingIds = exit.mapTo(HashSet(exit.size * 2)) { it.id }
    val arrivingIds = enter.mapTo(HashSet(enter.size * 2)) { it.id }

    fun gaps(order: List<MorphSegment>, movingIds: Set<String>): HashMap<String, ArrayList<MorphSegment>> {
        val byGap = HashMap<String, ArrayList<MorphSegment>>()
        var gap = ""
        for (seg in order) {
            if (seg.id !in movingIds) {
                gap = seg.id
            } else {
                byGap.getOrPut(gap) { ArrayList() }.add(seg)
            }
        }
        return byGap
    }

    val wasByGap = gaps(before, leavingIds)
    val arrByGap = gaps(after, arrivingIds)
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
    if (budget != null) budget.remaining -= cells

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
