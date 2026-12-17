package des.c5inco.torph.compose

import androidx.compose.ui.text.TextLayoutResult

// Skia's fillBoundingBoxes is a no-op (CMP-720). Only cluster starts get a box.
internal inline fun fillClusterBoxes(
    full: TextLayoutResult,
    text: String,
    start: Int,
    end: Int,
    first: Int,
    following: Int,
    array: FloatArray,
    arrayStart: Int,
    next: () -> Int,
    mayHaveNoInk: (String, Int) -> Boolean,
) {
    // Last cluster boundary at or before `start`, then walk boundaries alongside the offsets.
    var clusterStart = first
    var clusterEnd = following
    var out = arrayStart
    for (offset in start until end) {
        while (offset >= clusterEnd) {
            clusterStart = clusterEnd
            clusterEnd = next()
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

private fun setBox(array: FloatArray, out: Int, left: Float, top: Float, right: Float, bottom: Float) {
    array[out] = left
    array[out + 1] = top
    array[out + 2] = right
    array[out + 3] = bottom
}

private fun setEmpty(array: FloatArray, out: Int) = setBox(array, out, 0f, 0f, 0f, 0f)
