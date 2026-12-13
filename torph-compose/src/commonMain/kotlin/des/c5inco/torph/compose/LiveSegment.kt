package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.Segment
import kotlin.math.abs
import kotlin.math.floor

/** A spring can carry a wheel beyond either end of its scheduled rows. */
internal class WheelStrip(
    private val firstDigit: Int,
    override val size: Int,
    private val digits: List<TextLayoutResult>,
    private val direction: Int,
    private val startProgress: Float = 0f,
    private val startAlpha: Float = 0f,
    private val initial: List<TextLayoutResult> = emptyList(),
) : AbstractList<TextLayoutResult>() {
    val rowHeight = digits.maxOf { it.size.height }
    val above = digits.maxOf { it.firstBaseline }
    val below = digits.maxOf { it.size.height - it.firstBaseline }
    private val style = digits.first().layoutInput.style
    private val stroke = (style.drawStyle as? androidx.compose.ui.graphics.drawscope.Stroke)?.let {
        it.width * maxOf(1f, it.miter) / 2f
    } ?: 0f
    private val shadow = style.shadow
    private val blur = (shadow?.blurRadius ?: 0f) * 3f + 2f
    val shadowAbove = stroke + maxOf(0f, blur - (shadow?.offset?.y ?: 0f))
    val shadowBelow = stroke + maxOf(0f, blur + (shadow?.offset?.y ?: 0f))
    val shadowSide = stroke + blur + abs(shadow?.offset?.x ?: 0f)
    // Keep the rolling grid anchored to its original baseline if fallback fonts change.
    var pitch = 0f
    var baseline = 0f
    // A locale change may put the new destination directly on a visible old row.
    private val changingFace = initial.getOrNull(lastIndex)?.let {
        it.layoutInput.text != digits[Math.floorMod(firstDigit + lastIndex * direction, 10)].layoutInput.text
    } == true

    fun previousFaceAlpha(progress: Float): Float = if (!changingFace || startProgress == lastIndex.toFloat()) 0f
        else ((lastIndex - progress) / (lastIndex - startProgress)).coerceIn(0f, 1f)

    // A stationary box has only one glyph. Bring the other rows in over half a cell and
    // fade them back out at the destination, carrying their opacity across a reversal.
    fun neighbourAlpha(progress: Float): Float {
        val travel = abs(progress - startProgress)
        val remaining = abs(lastIndex - progress)
        val span = abs(lastIndex - startProgress).coerceAtMost(0.5f)
        return if (span == 0f) 0f else minOf(1f, startAlpha + travel * 2f, remaining / span)
    }

    override fun get(index: Int): TextLayoutResult {
        if (index !in indices) throw IndexOutOfBoundsException(index.toString())
        return row(index)
    }
    fun row(index: Int) = initial.getOrNull(index) ?: digits[Math.floorMod(firstDigit + index * direction, 10)]
    fun refresh(layout: (TextLayoutResult) -> TextLayoutResult) =
        WheelStrip(firstDigit, size, digits.map(layout), direction, startProgress, startAlpha, initial.map(layout))
}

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
    /** The new-diff segment on the plugin path; null on the default (`plugins == null`) path. */
    var morphSegment: MorphSegment? = null
    /** Effective kind at the last dispatch, which can differ from the cutter's tag. */
    var motionKind: String? = null
    val x = Channel(initial.x)
    val y = Channel(initial.y)
    val alpha = Channel(initialAlpha)
    val scale = Channel(initialScale)
    /** Old-side paragraph region; avoids shaping old segments again on the first update. */
    var paragraphSlice: ParagraphSlice? = null
    var exiting = false
    var split: SplitInk? = null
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
    /** Rotation, per-axis scale, origin and caret, created only once a plugin declares one of them. */
    var motion: SegmentMotion? = null
    val width: Float get() = paragraphSlice?.bounds?.width ?: layout.size.width.toFloat()
    val height: Float get() = paragraphSlice?.bounds?.height ?: layout.size.height.toFloat()

    // Frozen pre-morph snapshot fields stored inline so snapshot capture allocates no maps or boxed ids.
    var hasFrozenSnapshot: Boolean = false
        private set
    private var frozenSegment: MorphSegment? = null
    private var frozenX: Float = 0f
    private var frozenY: Float = 0f
    private var frozenAlpha: Float = 1f
    private var frozenScale: Float = 1f
    private var frozenStrip: StripSnapshot? = null

    /** Snapshot of the currently active glyph strip on this segment, or null if none is running. */
    fun activeStripSnapshot(now: Long): StripSnapshot? {
        val activeStrip = strip
        if (activeStrip == null || activeStrip.isEmpty()) return null
        val pos = if (activeStrip is WheelStrip) stripProgress.value else stripProgress.value.coerceIn(0f, activeStrip.lastIndex.toFloat())
        val cur = floor(pos).toInt()
        return StripSnapshot(
            currentGlyph = (if (activeStrip is WheelStrip) activeStrip.row(cur) else activeStrip[cur]).layoutInput.text.text,
            fraction = pos - cur,
            velocity = stripProgress.velocityAt(now),
            direction = stripRoll,
            remainingRows = activeStrip.lastIndex - cur,
        )
    }

    fun captureFrozenSnapshot(now: Long) {
        hasFrozenSnapshot = true
        frozenSegment = morphSegment
        frozenX = x.value
        frozenY = y.value
        frozenAlpha = alpha.value
        frozenScale = scale.value
        frozenStrip = activeStripSnapshot(now)
    }

    fun clearFrozenSnapshot() {
        hasFrozenSnapshot = false
        frozenSegment = null
        frozenStrip = null
    }

    fun toSegmentSnapshot(): SegmentSnapshot? {
        val seg = frozenSegment ?: return null
        return SegmentSnapshot(
            segment = seg,
            x = frozenX,
            y = frozenY,
            alpha = frozenAlpha,
            scale = frozenScale,
            activeStrip = frozenStrip,
        )
    }

    fun tick(now: Long): Boolean {
        var active = x.tick(now)
        active = y.tick(now) || active
        active = alpha.tick(now) || active
        active = scale.tick(now) || active
        if (stripProgress.tick(now)) {
            active = true
        } else if (strip != null && !exiting) {
            strip = null
            entering = false
            clip = null
        }
        val m = motion
        if (m != null) {
            if (exiting && m.removeOnFade && !alpha.active && alpha.value == 0f) return false
            active = m.tick(now) || active
            val slot = m.slot
            if (slot != null) {
                val moving = slot.moverX.tick(now) or slot.moverY.tick(now)
                active = active || moving
                if (!moving && strip == null && !exiting && !(entering && active)) m.slot = null
            }
        }
        return active
    }
}

/** The channel animating [Prop] [p], creating [LiveSegment.motion] for a property only it holds. */
internal fun LiveSegment.channel(p: Int): Channel = when (p) {
    Prop.OFFSET_X -> x
    Prop.OFFSET_Y -> y
    Prop.ALPHA -> alpha
    Prop.SCALE -> scale
    else -> {
        val m = motion ?: SegmentMotion().also { motion = it }
        when (p) {
            Prop.SCALE_X -> m.scaleX
            Prop.SCALE_Y -> m.scaleY
            Prop.ROTATION -> m.rotation
            Prop.ROTATION_X -> m.rotationX
            Prop.ROTATION_Y -> m.rotationY
            Prop.SKEW_X -> m.skewX
            Prop.BLUR -> m.blur
            Prop.EFFECT -> m.effect
            Prop.CARET -> m.caret
            Prop.MOVER_X -> m.ensureSlot().moverX
            else -> m.ensureSlot().moverY
        }
    }
}

/** The channel for [p] when it exists, without creating [LiveSegment.motion]. */
internal fun LiveSegment.channelOrNull(p: Int): Channel? = when (p) {
    Prop.MOVER_X -> motion?.slot?.moverX
    Prop.MOVER_Y -> motion?.slot?.moverY
    else -> if (p <= Prop.SCALE || motion != null) channel(p) else null
}

internal class SplitInk(val parent: LiveSegment) {
    val progress = Channel(0f)
    val children = ArrayList<LiveSegment>()
    val nested = ArrayList<SplitInk>()
    val bounds = android.graphics.RectF()
    var useCanvasClip = false
        private set
    private lateinit var anchor: LiveSegment
    private var offset = Offset.Zero

    // Choose after exit hooks and pairing, before any of the new tracks advance.
    fun reanchor(): Boolean {
        val child = children.firstOrNull { !it.exiting } ?: nested.firstOrNull()?.parent ?: return false
        anchor = child
        offset = Offset(child.x.value - parent.x.value, child.y.value - parent.y.value)
        return true
    }

    fun follow() {
        parent.x.snapTo(anchor.x.value - offset.x)
        parent.y.snapTo(anchor.y.value - offset.y)
    }

    fun measureInk() {
        bounds.setEmpty()
        useCanvasClip = false
        include(parent)
        for (i in children.indices) include(children[i])
        for (i in nested.indices) {
            if (nested[i].useCanvasClip) useCanvasClip = true
            bounds.union(nested[i].bounds)
        }
    }

    private fun include(ls: LiveSegment) {
        // A custom painter can translate or draw arbitrarily far outside the text box.
        if (ls.motion?.painted != null) useCanvasClip = true
        val shadow = ls.layout.layoutInput.style.shadow
        val pad = ls.height + 3f * (ls.motion?.blur?.value ?: 0f) +
            (shadow?.let { it.blurRadius * 3f + it.offset.getDistance() } ?: 0f)
        val x = ls.x.value
        val y = ls.y.value
        bounds.union(x - pad, y - pad, x + ls.width + pad, y + ls.height + pad)
    }
}

internal class SlotMotion {
    var ink: SlotInk = SlotInk.Hard
    var softClip: SoftClip? = null
    val moverX = Channel(0f)
    val moverY = Channel(0f)
    var mask = SlotMask.Hard
    var horizontal = false
    var slotLeft = 0f
    var slotTop = 0f
    var baseline = 0f

    fun place(ls: LiveSegment, target: Offset) {
        slotLeft = ls.cell.left - target.x
        slotTop = ls.cell.top - target.y
        baseline = (ls.paragraphSlice?.baseline ?: ls.layout.firstBaseline) - slotTop
    }
}

/** A segment's properties beyond position, alpha and uniform scale. */
internal class SegmentMotion {
    var slot: SlotMotion? = null
    fun ensureSlot(): SlotMotion = slot ?: SlotMotion().also { slot = it }
    var removeOnFade = false
    val scaleX = Channel(1f)
    val scaleY = Channel(1f)
    /** Degrees, clockwise. */
    val rotation = Channel(0f)
    val rotationX = Channel(0f)
    val rotationY = Channel(0f)
    val skewX = Channel(0f)
    val blur = Channel(0f)
    val effect = Channel(0f)
    var projection: Projection? = null
    val projected get() = rotationX.value != 0f || rotationY.value != 0f || skewX.value != 0f
    var blurred: BlurredInk? = null
    var painted: PaintedInk? = null
    /** How visible the caret against the segment's right edge is, from 0 to 1. */
    val caret = Channel(0f)
    /** Pivot for scales and rotation, as fractions of the segment's box. */
    var originX = 0.5f
    var originY = 0.5f
    var caretWidth = 0f

    fun tick(now: Long): Boolean {
        var active = scaleX.tick(now)
        active = scaleY.tick(now) || active
        active = rotation.tick(now) || active
        active = rotationX.tick(now) || active
        active = rotationY.tick(now) || active
        active = skewX.tick(now) || active
        if (!projected && !rotationX.active && !rotationY.active && !skewX.active) projection = null
        if (blur.tick(now)) active = true else if (blur.value == 0f) blurred = null
        if (effect.tick(now)) active = true else if (effect.value == 0f) painted = null
        active = caret.tick(now) || active
        return active
    }

    /** Copies extended motion channels and slot state from [other] for a split child segment. */
    fun copyFrom(other: SegmentMotion, child: LiveSegment) {
        removeOnFade = other.removeOnFade
        scaleX.copyFrom(other.scaleX)
        scaleY.copyFrom(other.scaleY)
        rotation.copyFrom(other.rotation)
        rotationX.copyFrom(other.rotationX)
        rotationY.copyFrom(other.rotationY)
        skewX.copyFrom(other.skewX)
        projection = other.projection
        blur.copyFrom(other.blur)
        effect.copyFrom(other.effect)
        painted = other.painted?.forChild(child)
        if (android.os.Build.VERSION.SDK_INT >= 31 && other.blurred != null) blurred = BlurredInk(child)
        caret.copyFrom(other.caret)
        originX = other.originX
        originY = other.originY
        caretWidth = other.caretWidth
        val otherSlot = other.slot
        if (otherSlot != null) {
            val s = ensureSlot()
            s.ink = otherSlot.ink
            s.moverX.copyFrom(otherSlot.moverX)
            s.moverY.copyFrom(otherSlot.moverY)
            s.mask = otherSlot.mask
            s.horizontal = otherSlot.horizontal
            s.place(child, Offset(child.x.target, child.y.target))
        }
    }
}

internal class ParagraphSlice(val bounds: Rect, val baseline: Float, var clipRect: Rect? = null, val clipIntervals: FloatArray? = null)
