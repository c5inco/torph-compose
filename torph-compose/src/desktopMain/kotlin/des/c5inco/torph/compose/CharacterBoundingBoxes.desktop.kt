package des.c5inco.torph.compose

import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import com.ibm.icu.text.BreakIterator
import com.ibm.icu.util.ULocale

/**
 * Skiko's `SkiaParagraph.fillBoundingBoxes` is currently unimplemented (`CMP-720` — a no-op that
 * prints to stdout and leaves [array] untouched). Populate character boxes via
 * [TextLayoutResult.getBoundingBox] instead, one box per grapheme cluster.
 *
 * Only the first code unit of each cluster gets a box; later code units get an empty one.
 * Single-code-unit clusters use `getBoundingBox`, which scans forward until it finds a non-empty
 * rect, so a box it borrows from the next line is discarded. Multi-code-unit clusters, and clusters
 * that may have no ink of their own (a lone ZWSP/ZWJ or other format character, or a stray mark),
 * are measured through the selection rect of the whole cluster, which never borrows a neighbour's.
 */
internal actual fun fillCharacterBoundingBoxes(
    full: TextLayoutResult,
    range: TextRange,
    array: FloatArray,
    arrayStart: Int,
) {
    val text = full.layoutInput.text.text
    val start = range.min
    val end = range.max
    if (start >= end) return
    val clusters = graphemeIterator.get()
    clusters.setText(text)
    try {
        fillClusterBoxes(full, text, start, end, clusters, array, arrayStart)
    } finally {
        // Don't keep the last paragraph's text reachable from this (often the UI) thread.
        clusters.setText("")
    }
}

private fun fillClusterBoxes(
    full: TextLayoutResult,
    text: String,
    start: Int,
    end: Int,
    clusters: BreakIterator,
    array: FloatArray,
    arrayStart: Int,
) {
    // Last cluster boundary at or before `start`, then walk boundaries alongside the offsets.
    var clusterStart = if (clusters.isBoundary(start)) start else clusters.preceding(start)
    var clusterEnd = clusters.following(clusterStart)
    var out = arrayStart
    for (offset in start until end) {
        while (offset >= clusterEnd) {
            clusterStart = clusterEnd
            clusterEnd = clusters.next()
        }
        val ch = text[offset]
        if (offset != clusterStart || ch == '\n' || ch == '\r' || ch == '\u2028' || ch == '\u2029') {
            setEmpty(array, out)
        } else if (clusterEnd - clusterStart > 1 || mayHaveNoInk(text, offset)) {
            // Multi-code-unit clusters (emoji sequences, conjuncts, base + marks) are measured whole:
            // Skia may split them into several shaping clusters, and the forward scan would stop
            // at the first one while the rest of this cluster is left empty.
            val box = full.getPathForRange(clusterStart, clusterEnd).getBounds()
            if (box.width <= 0f && box.height <= 0f) {
                setEmpty(array, out)
            } else {
                setBox(array, out, box.left, box.top, box.right, box.bottom)
            }
        } else {
            val line = full.getLineForOffset(offset)
            val box = full.getBoundingBox(offset)
            val lineTop = full.getLineTop(line)
            val lineBottom = full.getLineBottom(line)
            // A box whose vertical span belongs to another line was borrowed by the forward scan.
            if (box.bottom <= lineTop || box.top >= lineBottom) {
                setEmpty(array, out)
            } else {
                setBox(array, out, box.left, box.top, box.right, box.bottom)
            }
        }
        out += 4
    }
}

private val graphemeIterator: ThreadLocal<BreakIterator> =
    ThreadLocal.withInitial { BreakIterator.getCharacterInstance(ULocale.ROOT) }

private fun setBox(array: FloatArray, out: Int, left: Float, top: Float, right: Float, bottom: Float) {
    array[out] = left
    array[out + 1] = top
    array[out + 2] = right
    array[out + 3] = bottom
}

private fun setEmpty(array: FloatArray, out: Int) = setBox(array, out, 0f, 0f, 0f, 0f)

/** Cluster starts that can render with no ink of their own, where the forward scan would borrow. */
private fun mayHaveNoInk(text: String, offset: Int): Boolean =
    when (Character.getType(Character.codePointAt(text, offset)).toByte()) {
        Character.NON_SPACING_MARK,
        Character.ENCLOSING_MARK,
        Character.FORMAT,
        Character.CONTROL,
        Character.SURROGATE, // unpaired
        Character.UNASSIGNED,
        -> true
        else -> false
    }

internal actual val supportsSplitCaretHorizontalPosition: Boolean = false
