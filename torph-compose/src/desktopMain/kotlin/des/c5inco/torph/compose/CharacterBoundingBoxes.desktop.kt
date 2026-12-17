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
        val first = if (clusters.isBoundary(start)) start else clusters.preceding(start)
        fillClusterBoxes(full, text, start, end, first, clusters.following(first), array, arrayStart,
            next = { clusters.next() }, mayHaveNoInk = ::mayHaveNoInk)
    } finally {
        // Don't keep the last paragraph's text reachable from this (often the UI) thread.
        clusters.setText("")
    }
}

private val graphemeIterator: ThreadLocal<BreakIterator> =
    ThreadLocal.withInitial { BreakIterator.getCharacterInstance(ULocale.ROOT) }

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
