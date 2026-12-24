package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import des.c5inco.torph.core.MorphSegment
import kotlin.math.abs
import kotlin.math.floor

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
    var pitch = 0f
    var baseline = 0f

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

internal class LiveSegment(
    var segment: MorphSegment,
    var layout: TextLayoutResult,
    var cell: Rect,
    initial: Offset,
    initialAlpha: Float = 1f,
    initialScale: Float = 1f,
) {
    val id: String get() = segment.id
    var paragraph = layout
    var motionKind: String? = null
    val x = Channel(initial.x)
    val y = Channel(initial.y)
    val alpha = Channel(initialAlpha)
    val scale = Channel(initialScale)
    var fontPixels: Channel? = null
    val fontScale: Float get() {
        val px = fontPixels ?: return 1f
        return px.value.coerceAtLeast(minOf(1f, px.target)) / px.target
    }
    var paragraphSlice: ParagraphSlice? = null
    var exiting = false
    var split: SplitInk? = null
    var entering = false
    var clip: Rect? = null
    var softClip: SoftClip? = null
    var strip: List<TextLayoutResult>? = null
    val stripProgress = Channel(0f)
    var stripRoll: Int = 0
    var motion: SegmentMotion? = null
    fun ensureMotion(): SegmentMotion = motion ?: SegmentMotion().also { motion = it }
    val width: Float get() = paragraphSlice?.bounds?.width ?: layout.size.width.toFloat()
    val height: Float get() = paragraphSlice?.bounds?.height ?: layout.size.height.toFloat()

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

    fun tick(now: Long): Boolean {
        var active = x.tick(now)
        active = y.tick(now) || active
        active = alpha.tick(now) || active
        active = scale.tick(now) || active
        val pixels = fontPixels
        if (!exiting && pixels != null) {
            if (pixels.tick(now)) active = true else fontPixels = null
        }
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

internal fun LiveSegment.channel(p: Int): Channel = when (p) {
    Prop.OFFSET_X -> x
    Prop.OFFSET_Y -> y
    Prop.ALPHA -> alpha
    Prop.SCALE -> scale
    else -> {
        val m = ensureMotion()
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

internal fun LiveSegment.channelOrNull(p: Int): Channel? = when (p) {
    Prop.MOVER_X -> motion?.slot?.moverX
    Prop.MOVER_Y -> motion?.slot?.moverY
    else -> if (p <= Prop.SCALE || motion != null) channel(p) else null
}

internal class SplitInk(val parent: LiveSegment) {
    val progress = Channel(0f)
    val children = ArrayList<LiveSegment>()
    val nested = ArrayList<SplitInk>()
    val bounds = InkBounds()
    var useCanvasClip = false
        private set
    private var anchor: LiveSegment? = null
    private var offset = Offset.Zero
    val hasAnchor: Boolean get() = anchor != null

    // Choose after exit hooks and pairing, before any of the new tracks advance.
    fun reanchor(): Boolean {
        val child = children.firstOrNull { !it.exiting } ?: nested.firstOrNull { it.hasAnchor }?.parent
        anchor = child
        if (child == null) return false
        offset = Offset(child.x.value - parent.x.value, child.y.value - parent.y.value)
        return true
    }

    fun follow() {
        val a = anchor ?: return
        parent.x.snapTo(a.x.value - offset.x)
        parent.y.snapTo(a.y.value - offset.y)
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
        if (ls.motion?.painted != null || ls.fontScale > 1f) useCanvasClip = true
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

internal class SegmentMotion {
    var slot: SlotMotion? = null
    fun ensureSlot(): SlotMotion = slot ?: SlotMotion().also { slot = it }
    var removeOnFade = false
    val scaleX = Channel(1f)
    val scaleY = Channel(1f)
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
    val caret = Channel(0f)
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
        if (effectApiLevel >= 31 && other.blurred != null) blurred = BlurredInk(child)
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
