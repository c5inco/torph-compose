package des.c5inco.torph.compose

import androidx.compose.animation.core.FloatAnimationSpec
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import des.c5inco.torph.core.MorphDiffResult
import des.c5inco.torph.core.MorphSegment

/** A temporary paragraph for track changes. Only positions and size change at collapse;
 * ink, strikes and exit animations continue on the same boxes. */
internal class LingerLayout(
    private val delay: Long,
    private val spec: FloatAnimationSpec,
    private val finalSize: Size,
    private val mode: MorphSizeMode,
) {
    private var start = Channel.UNSET
    private val targets = HashMap<LiveSegment, Offset>()
    private val mergedLines = HashMap<LiveSegment, Int>()
    private val held = ArrayList<LiveSegment>()
    var size = finalSize
        private set
    var layout: TextLayoutResult? = null
        private set

    fun open(diff: MorphDiffResult, old: List<MorphSegment>, live: List<LiveSegment>, measurer: TextMeasurer,
             full: TextLayoutResult, now: Long): Boolean {
        val exits = diff.exit.mapTo(HashSet()) { it.id }
        val gaps = HashMap<String?, MutableList<MorphSegment>>()
        var anchor: String? = null
        for (segment in old) {
            for (piece in diff.splits[segment.id] ?: listOf(segment)) {
                if (piece.id in exits) gaps.getOrPut(anchor) { ArrayList() }.add(piece) else anchor = piece.id
            }
        }
        val offsets = HashMap<String, Int>()
        val merged = buildString {
            var previousExit = false
            fun emit(s: MorphSegment) {
                val exit = s.id in exits
                if (exit != previousExit && lastOrNull()?.isWhitespace() == false &&
                    s.text.firstOrNull()?.isWhitespace() == false) append(' ')
                offsets[s.id] = length
                append(s.text)
                previousExit = exit
            }
            gaps[null]?.forEach { emit(it) }
            for (s in diff.segments) {
                emit(s)
                gaps[s.id]?.forEach { emit(it) }
            }
        }
        val input = full.layoutInput
        val layout = measurer.measure(
            text = merged,
            style = input.style,
            overflow = if (input.overflow == TextOverflow.Visible) TextOverflow.Visible else TextOverflow.Clip,
            softWrap = input.softWrap,
            constraints = input.constraints.copy(maxHeight = Constraints.Infinity),
            layoutDirection = input.layoutDirection,
        )
        if (layout.lineCount > input.maxLines ||
            layout.size.height > input.constraints.maxHeight ||
            (layout.didOverflowWidth && input.overflow != TextOverflow.Visible)
        ) {
            return false
        }
        size = layout.contentSize()
        this.layout = layout
        val ranges = BidiRangeBounds()
        for (ls in live) {
            val segment = ls.segment
            val index = offsets[segment.id] ?: continue
            if (segment.isNewline || segment.text.isEmpty()) continue
            if (ls.exiting) {
                if (segment.id !in exits) continue
                held.add(ls)
            }
            val line = layout.getLineForOffset(index)
            mergedLines[ls] = line
            val end = minOf(index + segment.text.length, layout.getLineEnd(line))
            val x = ranges.bounds(layout, index, end).left
            val y = layout.getLineBaseline(line) - (ls.paragraphSlice?.baseline ?: ls.layout.firstBaseline)
            if (!ls.exiting) targets[ls] = Offset(ls.x.target, ls.y.target)
            val left = x - (if (ls.paragraphSlice == null) ls.layout.getLineLeft(0) else 0f)
            if (ls.entering && !ls.exiting) {
                ls.x.snapTo(left); ls.y.snapTo(y)
            } else {
                ls.x.animateTo(left, spec, now); ls.y.animateTo(y, spec, now)
            }
        }
        start = now
        return true
    }

    fun realign(next: TextLayoutResult) {
        val old = checkNotNull(layout)
        for ((segment, line) in mergedLines) {
            segment.x.offsetBy(next.getLineLeft(line) - old.getLineLeft(line))
        }
        layout = next
    }

    fun shiftTarget(segment: LiveSegment, delta: Float) {
        // Held tracks already moved with the merged paragraph. Only their collapse targets move here.
        if (segment !in mergedLines) segment.x.offsetBy(delta)
        val target = targets[segment] ?: return
        targets[segment] = target.copy(x = target.x + delta)
    }

    fun interrupt(now: Long, cap: Long) {
        for (ls in held) {
            for (p in 0 until Prop.COUNT) ls.channelOrNull(p)?.capExit(now, cap)
            ls.stripProgress.capExit(now, cap)
        }
    }

    fun closeIfDue(now: Long, width: Channel, height: Channel): Boolean {
        if (start == Channel.UNSET) start = now
        if (now - start < delay) return false
        for ((ls, target) in targets) {
            ls.x.animateTo(target.x, spec, now); ls.y.animateTo(target.y, spec, now)
        }
        if (mode == MorphSizeMode.Snap) {
            width.snapTo(finalSize.width); height.snapTo(finalSize.height)
        } else {
            width.animateTo(finalSize.width, spec, now); height.animateTo(finalSize.height, spec, now)
        }
        return true
    }
}
