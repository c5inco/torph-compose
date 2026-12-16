package des.c5inco.torph.compose

import des.c5inco.torph.core.MorphDiffResult

/**
 * Ranges in persist order that moved intact. Like upstream's stableRuns, a space inside
 * a run may have a new id. Keep the individual boxes so an interruption can still cut
 * the word, but give them one motion index and one pivot.
 */
internal fun movedWordRuns(before: String, diff: MorphDiffResult): List<IntRange> {
    val after = diff.text
    val pairs = diff.persist
    val runs = ArrayList<IntRange>()
    fun String.boundary(at: Int) = at !in indices || this[at].isWhitespace()
    var i = 0
    while (i < pairs.size) {
        val (old, new) = pairs[i]
        if (old.index == new.index || old.text != new.text || new.kind != null || new.text.isBlank() ||
            !before.boundary(old.index - 1) || !after.boundary(new.index - 1)) {
            i++
            continue
        }
        var j = i
        var end = i
        while (j + 1 < pairs.size) {
            val prev = pairs[j]
            val next = pairs[j + 1]
            if (next.was != null || next.new.kind != null || next.new.isNewline) break
            val gap = next.new.index - prev.new.end
            if (gap != next.old.index - prev.old.end || gap !in 0..1) break
            if (gap == 1 && (after[prev.new.end] != ' ' || before[prev.old.end] != ' ')) break
            j++
            if (!next.new.text.isBlank() && before.boundary(next.old.end) && after.boundary(next.new.end)) end = j
        }
        if (end > i) runs.add(i..end)
        i = j + 1
    }
    return runs
}
