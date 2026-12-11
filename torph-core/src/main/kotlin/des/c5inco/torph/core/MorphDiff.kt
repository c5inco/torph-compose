package des.c5inco.torph.core

import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

private const val PLUGIN_ID_PREFIX = "\u0000p"
private const val MIN_SIMILARITY = 0.4
private const val MAX_MORPH_PAIRINGS = 2_500L
private const val MAX_LCS_CELLS = 1_000_000L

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

/** True when any letter in [text] belongs to a script whose glyphs depend on contextual shaping. */
private fun containsComplexScript(text: String): Boolean {
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        if (Character.isLetter(cp)) {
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

internal class IdAllocator {
    private val used = HashSet<String>()

    fun reserve(id: String) {
        used.add(id)
    }

    fun has(id: String): Boolean = id in used

    fun take(base: String, held: Set<String>? = null): String {
        if (isFree(base, held)) {
            used.add(base)
            return base
        }
        var i = 1
        while (true) {
            val candidate = "$base~$i"
            if (isFree(candidate, held)) {
                used.add(candidate)
                return candidate
            }
            i++
        }
    }

    private fun isFree(id: String, held: Set<String>?): Boolean =
        id !in used && (held == null || id !in held)
}

internal fun pluginIds(plugin: MorphCutter, alloc: IdAllocator): (String?) -> String {
    val prefix = "$PLUGIN_ID_PREFIX${plugin.name}\u0000"
    return { base ->
        if (base == null) {
            val counter = pluginCounters.computeIfAbsent(plugin.name) { AtomicLong(0L) }
            val n = counter.getAndIncrement()
            alloc.take("$prefix$n")
        } else {
            alloc.take("$prefix${base.replace("\u0000", "")}")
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
        if (cut != null) return stampOffsets(cut, 0)
    }
    return null
}

private fun allocSegmentId(part: String, index: Int, alloc: IdAllocator): String =
    if (alloc.has(part)) alloc.take("$part-$index") else alloc.take(part)

private fun segmentLine(
    line: String,
    locale: Locale,
    segmenter: Segmenter,
    byWord: Boolean,
    offset: Int,
    alloc: IdAllocator,
): List<MorphSegment> {
    val out = ArrayList<MorphSegment>()
    for (wr in segmenter.words(line, locale)) {
        val part = line.substring(wr.first, wr.last + 1)
        val partOffset = offset + wr.first
        if (isSpaceRun(part)) {
            for (k in part.indices) {
                val idx = partOffset + k
                out.add(MorphSegment(id = alloc.take("space-$idx"), text = part.substring(k, k + 1), index = idx))
            }
        } else if (byWord || containsComplexScript(part)) {
            out.add(MorphSegment(id = allocSegmentId(part, partOffset, alloc), text = part, index = partOffset))
        } else {
            for (gr in segmenter.graphemes(part, locale)) {
                val g = part.substring(gr.first, gr.last + 1)
                val idx = partOffset + gr.first
                out.add(MorphSegment(id = allocSegmentId(g, idx, alloc), text = g, index = idx))
            }
        }
    }
    return out
}

private fun expandClaims(
    segments: List<MorphSegment>,
    plugins: List<MorphCutter>,
    locale: Locale,
    alloc: IdAllocator,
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
        val claimed = plugin?.segment(
            word = word,
            context = SegmentContext(
                locale = locale,
                previous = null,
                cursor = null,
                splitter = { emptyList() },
                idAllocator = pluginIds(plugin, alloc),
            ),
        )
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
                    allSegments.addAll(segmentLine(line, locale, segmenter, !letters, lineStart, alloc))
                }
                if (pos < text.length) {
                    allSegments.add(MorphSegment(id = alloc.take("newline-$pos"), text = "\n", index = pos))
                }
                lineStart = pos + 1
            }
            pos++
        }
        return expandClaims(allSegments, plugins, locale, alloc)
    }

    val segments = segmentLine(text, locale, segmenter, byWord, 0, alloc)
    return expandClaims(segments, plugins, locale, alloc)
}

/**
 * Segments [text] into [MorphSegment]s using [segmenter] and [plugins].
 *
 * If a plugin provides a non-null [MorphCutter.whole] cut, that result is used. Otherwise text with
 * spaces or line breaks is segmented by word (unless a plugin sets [MorphCutter.letters]), single
 * words by grapheme cluster, words in shaping-sensitive scripts always stay whole, and any word
 * claimed by a plugin is re-cut through its [MorphCutter.segment].
 */
public fun segmentMorph(
    text: String,
    locale: Locale = Locale.getDefault(),
    segmenter: Segmenter = SimpleSegmenter,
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
    take: (String) -> String,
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
        val charSegs = List(ranges.size) { i ->
            val r = ranges[i]
            MorphSegment(
                id = take("${seg.id}:$i"),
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
): Double {
    if (a.isEmpty() || b.isEmpty()) return 0.0
    val ag = graphemeStrings(a, segmenter, locale)
    val bg = graphemeStrings(b, segmenter, locale)
    if (ag.size.toLong() * bg.size.toLong() > MAX_LCS_CELLS) return 0.0
    val ak = if (fold != null) ag.map(fold) else ag
    val bk = if (fold != null) bg.map(fold) else bg
    val (matched, _) = lcsIndices(ak, bk)
    return matched.size.toDouble() / maxOf(ag.size, bg.size)
}

private fun pairAffinity(
    plugins: List<MorphCutter>,
    from: String,
    to: String,
    fold: ((String) -> String)?,
    segmenter: Segmenter,
    locale: Locale,
): Double {
    for (plugin in plugins) {
        val score = plugin.affinity(from, to)
        if (score != null) return score
    }
    return charSimilarity(from, to, fold, segmenter, locale)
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

private fun emitFreshTextWord(
    newWord: String,
    charOffset: Int,
    letters: Boolean,
    locale: Locale,
    segmenter: Segmenter,
    alloc: IdAllocator,
    out: MutableList<MorphSegment>,
) {
    if (!letters) {
        out.add(MorphSegment(id = alloc.take(newWord), text = newWord, index = charOffset))
        return
    }
    if (containsComplexScript(newWord)) {
        var pieceIdx = 0
        for (wr in segmenter.words(newWord, locale)) {
            val part = newWord.substring(wr.first, wr.last + 1)
            val partOffset = charOffset + wr.first
            if (containsComplexScript(part)) {
                out.add(MorphSegment(id = alloc.take("$newWord~${pieceIdx++}"), text = part, index = partOffset))
            } else {
                for (gr in segmenter.graphemes(part, locale)) {
                    out.add(
                        MorphSegment(
                            id = alloc.take("$newWord~${pieceIdx++}"),
                            text = part.substring(gr.first, gr.last + 1),
                            index = partOffset + gr.first,
                        ),
                    )
                }
            }
        }
        return
    }
    val ranges = segmenter.graphemes(newWord, locale)
    for (ci in ranges.indices) {
        val gr = ranges[ci]
        out.add(
            MorphSegment(
                id = alloc.take("$newWord~$ci"),
                text = newWord.substring(gr.first, gr.last + 1),
                index = charOffset + gr.first,
            ),
        )
    }
}

/**
 * Matches [old] against [newText] using upstream torph 0.2's word-first diff and [plugins].
 *
 * 1. If a plugin provides a non-null [MorphCutter.whole] cut, that result is diffed against [old].
 * 2. Single-word plain text without plugin involvement takes the fast re-segmentation path.
 * 3. Words are aligned by LCS on plugin-qualified tokens, then reordered exact matches, then
 *    intra-gap similarity pairing (using [MorphCutter.affinity] or grapheme LCS similarity),
 *    respecting [MorphCutter.maxShift].
 * 4. Words in shaping-sensitive scripts are never split for character morphing or under
 *    [MorphCutter.letters].
 * 5. Large inputs past the LCS or pairing budgets degrade to fresh segmentation rather than stalling.
 */
public fun diffMorph(
    old: List<MorphSegment>,
    newText: String,
    locale: Locale = Locale.getDefault(),
    segmenter: Segmenter = SimpleSegmenter,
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

    fun token(word: String): String {
        val plugin = claimOf(word)
        return if (plugin != null) {
            "$PLUGIN_ID_PREFIX${plugin.name}\u0000${plugin.token(word) ?: word}"
        } else {
            word
        }
    }

    val newHasSpaces = newText.indexOf(' ') >= 0 || newText.indexOf('\u00A0') >= 0
    val newHasNewlines = newText.indexOf('\n') >= 0
    val oldWords = groupIntoWords(old)
    val oldHasSeparators = old.any { isSeparatorSegment(it) }

    val involved = fold != null || plugins.any { plugin ->
        val touchesNew = plugin.touches(newText)
        if (touchesNew != null) {
            touchesNew || oldWords.any { plugin.touches(it.word) == true }
        } else {
            plugin.claim(newText, claimCtx) || oldWords.any { plugin.claim(it.word, claimCtx) }
        }
    }

    val oldReadyForFastPath = oldWords.isEmpty() || (
        oldWords.size == 1 && !oldHasSeparators &&
            (oldWords[0].segments.size > 1 || oldWords[0].word.length <= 1 || containsComplexScript(oldWords[0].word))
    )
    if (oldReadyForFastPath && !newHasSpaces && !newHasNewlines && !involved) {
        val segments = segmentMorphWithoutWhole(newText, locale, segmenter, plugins)
        return buildDiffResult(old, segments, emptyMap())
    }

    val (newWordStrings, newSeparators, trailingSeparators) = splitNewText(newText)
    val oldWordStrings = oldWords.map { it.word }

    if (oldWordStrings.size.toLong() * newWordStrings.size.toLong() > MAX_LCS_CELLS) {
        val segments = segmentMorphWithoutWhole(newText, locale, segmenter, plugins)
        return buildDiffResult(old, segments, emptyMap())
    }

    val oldTokens = oldWordStrings.map(::token)
    val newTokens = newWordStrings.map(::token)
    val (oldLcsIdx, newLcsIdx) = lcsIndices(oldTokens, newTokens)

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
                val sim = pairAffinity(plugins, oldWord, newWord, fold, segmenter, locale)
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

    // Cursor position is only meaningful when a single claimed word is present.
    val effectiveCursor = if (plans.count { it is WordPlan.Plugin } == 1) cursorIndex else null

    val alloc = IdAllocator()
    // Reserve kept IDs up front so an earlier fresh segment cannot steal a later inherited ID.
    for (plan in plans) {
        when (plan) {
            is WordPlan.Fresh -> {
                if (plan.was >= 0) {
                    for (seg in oldWords[plan.was].segments) alloc.reserve(seg.id)
                }
            }
            is WordPlan.Reuse -> {
                for (seg in oldWords[plan.oi].segments) alloc.reserve(seg.id)
            }
            is WordPlan.Morph, is WordPlan.Plugin -> {
                val oi = if (plan is WordPlan.Morph) plan.oi else (plan as WordPlan.Plugin).oi
                val oldGroup = oldWords[oi]
                // Single-segment words either split into char IDs or derive their own ID via ctx.id(word).
                if (oldGroup.segments.size == 1) continue
                for (seg in oldGroup.segments) alloc.reserve(seg.id)
            }
        }
    }

    val splits = LinkedHashMap<String, List<MorphSegment>>()
    val held = old.mapTo(HashSet(old.size * 2)) { it.id }
    val cuts = HashMap<Int, List<MorphSegment>>()
    fun cut(oi: Int): List<MorphSegment> = cuts.getOrPut(oi) {
        splitIntoGraphemes(oldWords[oi], splits, segmenter, locale) { base -> alloc.take(base, held) }
    }
    for (plan in plans) {
        if (plan is WordPlan.Morph) cut(plan.oi)
    }

    val segments = ArrayList<MorphSegment>(newText.length.coerceAtLeast(16))
    var charOffset = 0

    fun pushSeparators(seps: String) {
        for (i in seps.indices) {
            val sep = seps[i]
            if (sep == '\n') {
                segments.add(MorphSegment(id = alloc.take("newline-$charOffset"), text = "\n", index = charOffset))
            } else {
                segments.add(MorphSegment(id = alloc.take("space-$charOffset"), text = sep.toString(), index = charOffset))
            }
            charOffset++
        }
    }

    for (ni in newWordStrings.indices) {
        pushSeparators(newSeparators[ni])

        val plan = plans[ni]
        val newWord = newWordStrings[ni]

        when (plan) {
            is WordPlan.Reuse -> {
                var offset = charOffset
                for (seg in oldWords[plan.oi].segments) {
                    segments.add(if (seg.index == offset) seg else seg.copy(index = offset))
                    offset += seg.text.length
                }
            }
            is WordPlan.Plugin -> {
                val oldGroup = oldWords[plan.oi]
                val cutResult = plan.plugin.segment(
                    word = newWord,
                    context = SegmentContext(
                        locale = locale,
                        previous = oldGroup.segments,
                        cursor = effectiveCursor?.let { it - charOffset },
                        splitter = { cut(plan.oi) },
                        idAllocator = pluginIds(plan.plugin, alloc),
                    ),
                )
                if (cutResult != null) {
                    segments.addAll(stampOffsets(cutResult, charOffset))
                } else {
                    emitFreshTextWord(newWord, charOffset, letters, locale, segmenter, alloc, segments)
                }
            }
            is WordPlan.Morph -> {
                val oldCharSegs = cut(plan.oi)
                val newGraphemeRanges = segmenter.graphemes(newWord, locale)
                val oldTexts = oldCharSegs.map { it.text }
                val newTexts = List(newGraphemeRanges.size) { ci ->
                    val gr = newGraphemeRanges[ci]
                    newWord.substring(gr.first, gr.last + 1)
                }
                val oldKeys = if (fold != null) oldTexts.map(fold) else oldTexts
                val newKeys = if (fold != null) newTexts.map(fold) else newTexts
                val (oldCharLcs, newCharLcs) = lcsIndices(oldKeys, newKeys)

                val newCharToOldSeg = arrayOfNulls<MorphSegment>(newTexts.size)
                for (k in newCharLcs.indices) {
                    val oi = oldCharLcs[k]
                    if (oi in oldCharSegs.indices) {
                        newCharToOldSeg[newCharLcs[k]] = oldCharSegs[oi]
                    }
                }

                for (ci in newTexts.indices) {
                    val gr = newGraphemeRanges[ci]
                    val idx = charOffset + gr.first
                    val oldSeg = newCharToOldSeg[ci]
                    if (oldSeg != null) {
                        segments.add(MorphSegment(id = oldSeg.id, text = newTexts[ci], index = idx))
                    } else {
                        segments.add(MorphSegment(id = alloc.take("$newWord~$ci"), text = newTexts[ci], index = idx))
                    }
                }
            }
            is WordPlan.Fresh -> {
                val plugin = claimOf(newWord)
                val cutResult = plugin?.segment(
                    word = newWord,
                    context = SegmentContext(
                        locale = locale,
                        previous = null,
                        cursor = null,
                        splitter = { emptyList() },
                        idAllocator = pluginIds(plugin, alloc),
                    ),
                )
                if (cutResult != null) {
                    segments.addAll(stampOffsets(cutResult, charOffset))
                } else {
                    emitFreshTextWord(newWord, charOffset, letters, locale, segmenter, alloc, segments)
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
 */
internal fun lcsIndices(a: List<String>, b: List<String>): Pair<IntArray, IntArray> {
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

    val codes = HashMap<String, Int>((m - prefix) + (n - prefix))
    val aCodes = IntArray(m - prefix) { codes.getOrPut(a[prefix + it]) { codes.size } }
    val bCodes = IntArray(n - prefix) { codes.getOrPut(b[prefix + it]) { codes.size } }

    val rm = aCodes.size
    val rn = bCodes.size
    val cols = rn + 1
    val dp = IntArray((rm + 1) * cols)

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

    val totalLen = prefix + dp[0]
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
    return ai to bi
}
