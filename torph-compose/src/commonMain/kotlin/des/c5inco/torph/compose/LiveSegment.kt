package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import des.c5inco.torph.core.Segment

/**
 * One drawn segment. All animation state is plain fields ([Channel]s) advanced by the state's frame
 * loop; nothing here is snapshot state, so per-frame reads and writes allocate nothing.
 */
internal class LiveSegment(
    var segment: Segment,
    var layout: TextLayoutResult,
    var cell: Rect,
    initial: Offset,
    initialAlpha: Float = 1f,
    initialScale: Float = 1f,
) {
    /** Stable across a persist: the diff hands the new segment the old id. */
    val id: Long get() = segment.id
    val x = Channel(initial.x)
    val y = Channel(initial.y)
    val alpha = Channel(initialAlpha)
    val scale = Channel(initialScale)
    /** Old-side paragraph region; avoids shaping old segments again on the first update. */
    var paragraphSlice: ParagraphSlice? = null
    var exiting = false
    var entering = false
    /** Clip rect for a digit sliding in or out of its cell, null otherwise. */
    var clip: Rect? = null
    /** Layer bounds and fade mask for [clip] or [strip], kept while they hold still. */
    var softClip: SoftClip? = null
    /** Odometer strip (old digit ... new digit) while a digit rolls; drawn instead of [layout]. */
    var strip: List<TextLayoutResult>? = null
    /** Index into [strip] (fractional) of the digit currently at the target position. */
    val stripProgress = Channel(0f)
    var stripRoll: Int = 0
    val width: Float get() = paragraphSlice?.bounds?.width ?: layout.size.width.toFloat()
    val height: Float get() = paragraphSlice?.bounds?.height ?: layout.size.height.toFloat()

    // Frozen pre-morph snapshot fields stored inline so snapshot capture allocates no maps or boxed ids.
    var hasFrozenSnapshot: Boolean = false
        private set
    private var frozenSegment: Segment? = null
    private var frozenX: Float = 0f
    private var frozenY: Float = 0f
    private var frozenAlpha: Float = 1f
    private var frozenScale: Float = 1f
    private var frozenStripGlyph: String? = null
    private var frozenStripFraction: Float = 0f
    private var frozenStripVelocity: Float = 0f
    private var frozenStripDirection: Int = 0

    fun captureFrozenSnapshot(now: Long) {
        hasFrozenSnapshot = true
        frozenSegment = segment
        frozenX = x.value
        frozenY = y.value
        frozenAlpha = alpha.value
        frozenScale = scale.value
        val activeStrip = strip
        if (activeStrip != null && activeStrip.isNotEmpty()) {
            val pos = stripProgress.value.coerceIn(0f, (activeStrip.size - 1).toFloat())
            val cur = pos.toInt()
            frozenStripGlyph = activeStrip[cur].layoutInput.text.text
            frozenStripFraction = pos - cur
            frozenStripVelocity = stripProgress.velocityAt(now)
            frozenStripDirection = stripRoll
        } else {
            frozenStripGlyph = null
            frozenStripFraction = 0f
            frozenStripVelocity = 0f
            frozenStripDirection = 0
        }
    }

    fun clearFrozenSnapshot() {
        hasFrozenSnapshot = false
        frozenSegment = null
        frozenStripGlyph = null
    }

    fun toSegmentSnapshot(): SegmentSnapshot? {
        val seg = frozenSegment ?: return null
        val glyph = frozenStripGlyph
        return SegmentSnapshot(
            segment = seg,
            x = frozenX,
            y = frozenY,
            alpha = frozenAlpha,
            scale = frozenScale,
            activeStrip = if (glyph != null) {
                StripSnapshot(glyph, frozenStripFraction, frozenStripVelocity, frozenStripDirection)
            } else null,
        )
    }

    fun tick(now: Long): Boolean {
        var active = x.tick(now)
        active = y.tick(now) || active
        active = alpha.tick(now) || active
        active = scale.tick(now) || active
        if (stripProgress.tick(now)) {
            active = true
        } else if (strip != null) {
            strip = null
            entering = false
            clip = null
        }
        return active
    }
}

internal class ParagraphSlice(val bounds: Rect, val baseline: Float, var clipRect: Rect? = null, val clipIntervals: FloatArray? = null)
