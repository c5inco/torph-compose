package des.c5inco.torph.compose

import androidx.compose.animation.core.FloatAnimationSpec
import androidx.compose.animation.core.FloatTweenSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrain
import des.c5inco.torph.core.DiffResult
import des.c5inco.torph.core.Segment
import des.c5inco.torph.core.SegmentKind
import des.c5inco.torph.core.SegmentOptions
import des.c5inco.torph.core.Segmentation
import des.c5inco.torph.core.Segmenter
import des.c5inco.torph.core.diffSegments
import des.c5inco.torph.core.segmentText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.Bidi
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

/** Segment layouts kept across text changes: a few screens of distinct words. */
private const val MAX_CACHED_LAYOUTS = 1024

/** Movement below half a pixel is treated as stationary for skipping persist hooks. */
private const val STILL_PX = 0.5f

/**
 * Owns the segment list, animation channels and layout cache behind [TextMorph]. Create with
 * [rememberTextMorphState] and attach with [Modifier.textMorph] for custom containers.
 */
public class TextMorphState internal constructor(
    /** The measurer used for every layout, including the debug overlay. */
    internal val textMeasurer: TextMeasurer,
    private val scope: CoroutineScope,
    private val segmenter: Segmenter,
) {
    /** Target text. Setting it (from composition) schedules a morph in the next layout pass. */
    public var text: String by mutableStateOf("")

    /** Resolved style, including colour. Changing it re-measures without morphing. */
    public var style: TextStyle by mutableStateOf(TextStyle.Default)

    /** Timing, matching and rendering options. Read in the layout and draw passes. */
    public var options: MorphOptions by mutableStateOf(MorphOptions())

    /** See the matching [TextMorph] parameters. Exactly one of complete/cancel follows each start. */
    public var onAnimationStart: (() -> Unit)? = null
    public var onAnimationComplete: (() -> Unit)? = null
    public var onAnimationCancel: (() -> Unit)? = null

    /** True between `onAnimationStart` and the matching complete/cancel. */
    public var isAnimating: Boolean by mutableStateOf(false)
        private set

    /** Current segments of [text] with resolved ids; the `old` side of the next diff. */
    public var segments: List<Segment> = emptyList()
        private set

    /** Most recent full-string layout, or null before the first measure. */
    public var layoutResult: TextLayoutResult? = null
        private set

    /** Number of logical displayed segments, including ones still exiting. */
    public val liveCount: Int get() = if (deferredLayout != null) segments.size else live.size

    private val preparedLive = ArrayList<LiveSegment>()
    private var preparingDeferred = false
    internal val preparedSegmentCount: Int get() = preparedLive.size

    // Geometry/debug consumers can request individual segments explicitly. The normal
    // paragraph draw returns before this getter and never prepares segments during drawing.
    internal val live: ArrayList<LiveSegment>
        get() {
            if (deferredLayout != null && !preparingDeferred && preparedLive.size != segments.size) {
                val full = deferredLayout!!
                preparingDeferred = true
                preparationKey = lastKey
                try {
                    morphTrace("Morph:prepareInspected") {
                        snapToLayout(full, Size(full.size.width.toFloat(), full.size.height.toFloat()), false)
                    }
                } finally {
                    preparationKey = null
                    preparingDeferred = false
                }
            }
            return preparedLive
        }

    /** Per-state baseline override; eligible production layouts defer preparation by default. */
    internal var deferInitialPreparation = !TextMorphDiagnostics.forceEagerPreparation
    internal var deferredLayout: TextLayoutResult? = null
        private set
    private var preparationKey: LayoutKey? = null
    internal var handoffSource: TextLayoutResult? = null
        private set
    internal val handoffProgress = Channel(1f)
    internal var handoffBounds = Rect.Zero
        private set
    internal var useParagraphFragments = false
        private set
    private var fragmentLayout: TextLayoutResult? = null
    private var fragmentSegments: List<Segment>? = null
    private val fragmentSlices = HashMap<Long, ParagraphSlice>()

    /** Bumped once per animation frame (and per structural change); the draw lambda reads it. */
    internal val frameTick = mutableIntStateOf(0)

    /** Bumped only while the container size animates; the layout modifier reads it. */
    private val sizeTick = mutableIntStateOf(0)
    private val width = Channel(0f)
    private val height = Channel(0f)
    private var lastSizeMoving = false

    private var nextId = 0L
    private var lastKey: LayoutKey? = null
    private val layoutCache = HashMap<String, TextLayoutResult>()
    // Created only for bidi content. The same neutral text can resolve in opposite directions
    // within one paragraph, so it must not reuse the other run's standalone layout.
    private var bidiLtrLayoutCache: HashMap<String, TextLayoutResult>? = null
    private var bidiRtlLayoutCache: HashMap<String, TextLayoutResult>? = null
    private var cacheStyle: TextStyle? = null
    private var cacheDirection: LayoutDirection? = null
    /** Per-character (left, top, right, bottom) boxes of [charBoxesFor], filled once per layout for [place]. */
    private var charBoxes = FloatArray(0)
    private var charBoxesFor: TextLayoutResult? = null
    private var boundaryLayout: TextLayoutResult? = null
    private var useSegmentBoundaries = false
    private var useBidiSelectionBounds = false
    private var bidiRangeBounds: BidiRangeBounds? = null
    private var boundaryBoxes = FloatArray(0)
    private var boundaryPositions = FloatArray(0)

    private val timings = MorphTimings()
    private val motionPipeline = MotionPipeline()
    private val frozenLive = FrozenLiveState()
    private val plannedPairedEnters = HashSet<Long>()
    private val plannedPairedExits = HashSet<Long>()
    private val claimedExitIds = HashSet<Long>()
    /** Internal plugin override for tests and upcoming Phase 2 `MorphOptions.plugins`. */
    internal var pluginsOverride: List<MorphPlugin>? = null
    internal val hasActiveMotionSnapshot: Boolean get() = motionPipeline.hasActiveSnapshotLookup
    private var loop: Job? = null
    private var lastFrameNanos = Channel.UNSET
    private var generationAnimating = false

    private data class LayoutKey(
        val text: String,
        val style: TextStyle,
        val maxWidth: Int,
        val direction: LayoutDirection,
        val segmentation: Segmentation,
        val numbers: Boolean,
        val locale: Locale,
        val maxSegments: Int,
    )

    // region layout pass

    /** Called from the layout modifier. Applies pending text changes and returns the size to occupy. */
    internal fun measure(constraints: Constraints, direction: LayoutDirection): IntSize {
        val opts = options
        val maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity
        val key = LayoutKey(text, style, maxWidth, direction, opts.segmentation, opts.numbers, opts.locale, opts.maxSegments)
        val prev = lastKey
        // Keep an in-flight morph's frozen layouts until it settles when only fonts change.
        // Reading isAnimating here subscribes layout to completion, so the refresh is not lost.
        val refreshFonts = layoutResult?.multiParagraph?.intrinsics?.hasStaleResolvedFonts == true && !isAnimating
        if (key != prev || refreshFonts || (deferredLayout != null && opts.debug)) {
            lastKey = key
            morphTrace(if (prev == null) "Morph:firstApply" else "Morph:apply") { apply(key, opts, prev) }
        }
        sizeTick.intValue // subscribe: re-measure while the size animates
        return constraints.constrain(IntSize(ceil(width.value).toInt(), ceil(height.value).toInt()))
    }

    /**
     * Re-measures [key]. When its text differs from [prev]'s (null on the first pass) the new text is
     * diffed into [segments] and morphed to, or snapped to when [MorphOptions.snap] is set. When only
     * the options that shape segmentation changed, the same text is re-segmented and snapped to.
     */
    private fun apply(key: LayoutKey, opts: MorphOptions, prev: LayoutKey?) {
        val diag = TextMorphDiagnostics.logTimings
        if (diag) timings.reset()
        val applyStart = if (diag) System.nanoTime() else 0L
        var mark = applyStart
        val deferred = deferredLayout
        val allowFragments = prev == null || deferred != null || useParagraphFragments
        val fullHandoff = deferred ?: if (useParagraphFragments && !isAnimating) layoutResult else null
        if (deferred != null) {
            deferredLayout = null
            if (prev != null && key.text != prev.text && !opts.snap) {
                // Prepare the OLD paragraph with its original style/direction before changing
                // layoutResult or clearing its cache for the new environment.
                preparationKey = prev
                try {
                    morphTrace("Morph:prepareDeferred") {
                        prepareDeferredParagraph(deferred)
                    }
                } finally {
                    preparationKey = null
                }
            }
        }
        if (diag && deferred != null) {
            val deferredNs = System.nanoTime() - applyStart
            timings.reset()
            timings.deferred = deferredNs
            mark = System.nanoTime()
        }
        val full = morphTrace("Morph:fullMeasure") {
            textMeasurer.measure(
                text = AnnotatedString(key.text),
                style = key.style,
                softWrap = true,
                layoutDirection = key.direction,
                constraints = if (key.maxWidth == Constraints.Infinity) Constraints() else Constraints(maxWidth = key.maxWidth),
            )
        }
        if (diag) { val n = System.nanoTime(); timings.measureText = n - mark; mark = n }
        layoutResult = full
        // Text that keeps introducing new words would otherwise grow the cache without bound. Live
        // segments hold their own layouts, so clearing only costs re-measuring the next change.
        if (cacheStyle != key.style || cacheDirection != key.direction ||
            layoutCache.size + (bidiLtrLayoutCache?.size ?: 0) + (bidiRtlLayoutCache?.size ?: 0) > MAX_CACHED_LAYOUTS) {
            layoutCache.clear()
            bidiLtrLayoutCache?.clear()
            bidiRtlLayoutCache?.clear()
            cacheStyle = key.style
            cacheDirection = key.direction
        }
        val newSize = Size(full.size.width.toFloat(), full.size.height.toFloat())

        val textChanged = key.text != prev?.text
        val segmentationChanged = prev != null && (
            key.segmentation != prev.segmentation || key.numbers != prev.numbers ||
                key.locale != prev.locale || key.maxSegments != prev.maxSegments
            )
        var diff: DiffResult? = null
        if (textChanged || segmentationChanged) {
            val segOptions = SegmentOptions(opts.segmentation, opts.numbers, opts.cursorIndex, opts.maxSegments)
            val incoming = morphTrace("Morph:segment") { segmentText(key.text, opts.locale, segmenter, segOptions, nextId) }
            if (diag) { val n = System.nanoTime(); timings.segment = n - mark; mark = n }
            diff = diffSegments(segments, incoming, opts.locale)
            if (diag) { val n = System.nanoTime(); timings.diff = n - mark; mark = n }
            segments = diff.segments
            nextId = diff.nextId
        }

        val eligible = canDeferPreparation(full)
        useParagraphFragments = allowFragments && deferInitialPreparation && eligible &&
            !opts.debug
        if (!useParagraphFragments) {
            fragmentLayout = null
            fragmentSegments = null
            fragmentSlices.clear()
        }

        if (diff == null || !textChanged || prev == null || opts.snap) {
            // Initial layout, re-wrap or re-segment without a text change, or snapping: rebuild
            // everything in place. A snapped text change still fires its callbacks, in order.
            morphTrace("Morph:prepareSnap") {
                if ((prev == null || deferred != null) && deferInitialPreparation && eligible && !opts.debug) {
                    finishGeneration(cancelled = true)
                    live.clear()
                    deferredLayout = full
                    width.snapTo(newSize.width)
                    height.snapTo(newSize.height)
                    frameTick.intValue++
                    if (textChanged && prev != null && diff?.isEmpty == false) {
                        scope.launch { onAnimationStart?.invoke(); onAnimationComplete?.invoke() }
                    }
                } else {
                    snapToLayout(full, newSize, notify = textChanged && prev != null && diff?.isEmpty == false)
                }
            }
            if (diag) timings.log(
                totalNs = System.nanoTime() - applyStart,
                chars = key.text.length, segments = segments.size,
                persist = diff?.persist?.size ?: 0, enter = diff?.enter?.size ?: 0,
                exit = diff?.exit?.size ?: 0, phase = if (prev == null) "initial" else "snap",
            )
            return
        }

        startMorph(diff, full, newSize, opts, fullHandoff, fromText = prev.text, toText = key.text)
        if (diag) {
            val n = System.nanoTime()
            // Placement and segment measuring happen inside startMorph; the rest is animation setup.
            timings.animation = (n - mark) - timings.place - timings.segmentLayout
            timings.log(
                totalNs = n - applyStart,
                chars = key.text.length,
                segments = diff.segments.size,
                persist = diff.persist.size,
                enter = diff.enter.size,
                exit = diff.exit.size,
            )
        }
    }

    private fun refreshHandoffBounds(full: TextLayoutResult) {
        val source = handoffSource ?: return
        var extentX = maxOf(source.size.width.toFloat(), full.size.width.toFloat(), source.size.height.toFloat(), full.size.height.toFloat())
        var extentY = maxOf(source.size.height.toFloat(), full.size.height.toFloat())
        for (segment in preparedLive) {
            extentX = maxOf(extentX, kotlin.math.abs(segment.x.value) + segment.width, segment.cell.right)
            extentY = maxOf(extentY, kotlin.math.abs(segment.y.value) + segment.height, segment.cell.bottom)
        }
        handoffBounds = Rect(-extentX, -extentY, extentX * 2f, extentY * 2f)
    }

    private fun canDeferPreparation(full: TextLayoutResult): Boolean =
        full.lineCount == 1 && full.layoutInput.text.length <= 64 &&
            full.layoutInput.text.length.toLong() * segments.size <= 4096 &&
            !(full.layoutInput.style.letterSpacing.value < 0f) &&
            (full.layoutInput.style.textGeometricTransform?.scaleX ?: 1f) > 0f &&
            full.layoutInput.style.shadow == null && full.layoutInput.style.baselineShift == null

    private fun prepareDeferredParagraph(full: TextLayoutResult) {
        preparedLive.clear()
        for (segment in segments) {
            val slice = fragmentSlice(segment, full)
            preparedLive.add(LiveSegment(segment, full, slice.bounds, slice.bounds.topLeft).also {
                it.paragraphSlice = slice
            })
        }
    }

    private fun canUseAsciiRegions(full: TextLayoutResult): Boolean =
        full.lineCount == 1 && full.getParagraphDirection(0) == ResolvedTextDirection.Ltr &&
            full.layoutInput.text.text.all { it in ' '..'~' }

    private fun regionBounds(full: TextLayoutResult, segment: Segment, ranges: BidiRangeBounds, boxes: FloatArray?): Rect {
        if (boxes == null) return ranges.bounds(full, segment.index, segment.end)
        var left = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        for (i in segment.index until segment.end) {
            left = minOf(left, boxes[i * 4])
            right = maxOf(right, boxes[i * 4 + 2])
        }
        return Rect(left, full.getLineTop(0), right, full.getLineBottom(0))
    }

    /** Union native unit selections into nonoverlapping visual intervals (single line only). */
    private fun selectionIntervals(full: TextLayoutResult, segment: Segment, ranges: BidiRangeBounds): FloatArray {
        val intervals = FloatArray((segment.end - segment.index) * 2)
        var count = 0
        for (offset in segment.index until segment.end) {
            val rect = ranges.bounds(full, offset, offset + 1)
            if (rect.width <= 0f) continue
            var at = count
            while (at > 0 && intervals[(at - 1) * 2] > rect.left) {
                intervals[at * 2] = intervals[(at - 1) * 2]
                intervals[at * 2 + 1] = intervals[(at - 1) * 2 + 1]
                at--
            }
            intervals[at * 2] = rect.left
            intervals[at * 2 + 1] = rect.right
            count++
        }
        var merged = 0
        for (i in 0 until count) {
            val left = intervals[i * 2]
            val right = intervals[i * 2 + 1]
            if (merged > 0 && left <= intervals[merged * 2 - 1]) {
                intervals[merged * 2 - 1] = maxOf(intervals[merged * 2 - 1], right)
            } else {
                intervals[merged * 2] = left
                intervals[merged * 2 + 1] = right
                merged++
            }
        }
        return intervals.copyOf(merged * 2)
    }

    private fun fragmentSlice(segment: Segment, full: TextLayoutResult): ParagraphSlice {
        if (fragmentLayout !== full || fragmentSegments !== segments) {
            fragmentLayout = full
            fragmentSegments = segments
            fragmentSlices.clear()
            val ranges = BidiRangeBounds()
            val boxes = if (canUseAsciiRegions(full)) charBoxes(full) else null
            var left: ParagraphSlice? = null
            var right: ParagraphSlice? = null
            for (s in segments) {
                val cell = regionBounds(full, s, ranges, boxes)
                val direction = full.getBidiRunDirection(s.index)
                val singleRun = (s.index until s.end).all { full.getBidiRunDirection(it) == direction }
                val slice = if (singleRun) {
                    ParagraphSlice(cell, full.getLineBaseline(0) - cell.top,
                        clipRect = Rect(cell.left, -1_000_000f, cell.right, 1_000_000f))
                } else {
                    val intervals = selectionIntervals(full, s, ranges)
                    if (intervals.size <= 2) {
                        ParagraphSlice(cell, full.getLineBaseline(0) - cell.top,
                            clipRect = Rect(intervals.getOrElse(0) { cell.left }, -1_000_000f,
                                intervals.getOrElse(1) { cell.right }, 1_000_000f))
                    } else ParagraphSlice(cell, full.getLineBaseline(0) - cell.top, clipIntervals = intervals)
                }
                fragmentSlices[s.id] = slice
                if (cell.width > 0f) {
                    if (left == null || cell.left < left.bounds.left) left = slice
                    if (right == null || cell.right > right.bounds.right) right = slice
                }
            }
            // Give outer overhang to the visual edge regions. Hard adjacent clips partition
            // the complete paragraph, including ink outside its advance/line boxes.
            if (left == null && segments.isNotEmpty()) {
                val first = fragmentSlices.getValue(segments.first().id)
                left = first
                right = first
            }
            left?.let {
                val rect = it.clipRect
                if (rect != null) it.clipRect = rect.copy(left = -1_000_000f)
                else it.clipIntervals!![0] = -1_000_000f
            }
            right?.let {
                val rect = it.clipRect
                if (rect != null) it.clipRect = rect.copy(right = 1_000_000f)
                else it.clipIntervals!![it.clipIntervals.lastIndex] = 1_000_000f
            }
        }
        return fragmentSlices.getValue(segment.id)
    }

    private fun makeLiveSegment(segment: Segment, layout: TextLayoutResult, cell: Rect, initial: Offset,
        alpha: Float = 1f, scale: Float = 1f): LiveSegment =
        LiveSegment(segment, layout, cell, initial, alpha, scale).also {
            if (useParagraphFragments) it.paragraphSlice = fragmentSlice(segment, layoutResult!!)
        }

    private fun snapToLayout(full: TextLayoutResult, newSize: Size, notify: Boolean) {
        finishGeneration(cancelled = true)
        handoffSource = null
        handoffProgress.snapTo(1f)
        live.clear()
        for (s in segments) {
            val (target, cell) = place(s, full)
            live.add(makeLiveSegment(s, segmentLayout(s), cell, target))
        }
        width.snapTo(newSize.width)
        height.snapTo(newSize.height)
        frameTick.intValue++
        if (notify) scope.launch { onAnimationStart?.invoke(); onAnimationComplete?.invoke() }
    }

    private fun startMorph(
        diff: DiffResult,
        full: TextLayoutResult,
        newSize: Size,
        opts: MorphOptions,
        fullHandoff: TextLayoutResult?,
        fromText: String,
        toText: String,
    ) {
        val now = if (loop?.isActive == true) lastFrameNanos else Channel.UNSET
        val moveSpec = opts.ease.toFloatSpec(opts.duration, 0.5f)
        val fadeSpec = opts.ease.toFloatSpec(opts.duration, 0.001f)
        val byId = HashMap<Long, LiveSegment>(live.size)
        for (ls in live) if (!ls.exiting) byId[ls.id] = ls

        val plugins = pluginsOverride ?: defaultPlugins(opts.numbers, opts.scale)
        val prepareContext = MorphPrepareContext(fromText, toText, diff, opts.duration, opts.ease)

        try {
            // Freeze pre-morph state before any hook or persist/exit mutation runs.
            frozenLive.capture(byId, now)
            motionPipeline.beginMorph(plugins, prepareContext) { id -> frozenLive.snapshot(id) }

            val persistSorted = persistInReadingOrder(diff.persist)
            val enterSorted = inReadingOrder(diff.enter)
            val exitSorted = inReadingOrder(diff.exit)

            motionPipeline.collectPlannedPairs(enterSorted, plannedPairedEnters, plannedPairedExits)
            var arrivingCount = 0
            for (s in enterSorted) {
                if (s.kind != SegmentKind.NEWLINE && s.id !in plannedPairedEnters) arrivingCount++
            }
            var leavingCount = 0
            for (s in exitSorted) {
                if (s.kind != SegmentKind.NEWLINE && byId.containsKey(s.id) && s.id !in plannedPairedExits) leavingCount++
            }

            // Persisting segments glide to their new rect, with optional plugin hooks/decorations.
            var persistIndex = 0
            for ((old, new) in persistSorted) {
                val ls = byId[old.id]
                val (target, cell) = place(new, full)
                if (ls == null) {
                    live.add(makeLiveSegment(new, segmentLayout(new), cell, target))
                    continue
                }
                ls.segment = new
                // A font may complete in the same pass as a text change. Persisting segments must
                // pick up the fresh layout too; otherwise only enters would use the loaded font.
                val direction = segmentLayoutDirection(new)
                val textDirection = if (useBidiSelectionBounds) {
                    if (direction == LayoutDirection.Rtl) TextDirection.Rtl else TextDirection.Ltr
                } else style.textDirection
                val slice = ls.paragraphSlice
                if (useParagraphFragments) {
                    val refreshStrip = ls.layout.multiParagraph.intrinsics.hasStaleResolvedFonts ||
                        ls.layout.layoutInput.style != full.layoutInput.style ||
                        ls.layout.layoutInput.layoutDirection != full.layoutInput.layoutDirection
                    val replacement = fragmentSlice(new, full)
                    val oldLeft = if (slice == null) ls.layout.getLineLeft(0) else 0f
                    val oldBaseline = slice?.baseline ?: ls.layout.firstBaseline
                    ls.x.snapTo(ls.x.value + oldLeft, ls.x.velocityAt(now))
                    ls.y.snapTo(ls.y.value + oldBaseline - replacement.baseline, ls.y.velocityAt(now))
                    ls.layout = full
                    ls.paragraphSlice = replacement
                    if (refreshStrip) ls.strip = ls.strip?.map {
                        cachedSegmentLayout(it.layoutInput.text.text, if (useBidiSelectionBounds) LayoutDirection.Ltr else direction)
                    }
                } else if (slice != null || ls.layout.multiParagraph.intrinsics.hasStaleResolvedFonts ||
                    ls.layout.layoutInput.layoutDirection != direction ||
                    ls.layout.layoutInput.style.textDirection != textDirection) {
                    val replacement = segmentLayout(new)
                    // Keep the current visual origin/baseline when a retained neutral changes run.
                    // Its standalone RTL inset may differ even though the logical text is unchanged.
                    if (slice != null) {
                        ls.x.snapTo(ls.x.value - replacement.getLineLeft(0), ls.x.velocityAt(now))
                        ls.y.snapTo(ls.y.value + slice.baseline - replacement.firstBaseline, ls.y.velocityAt(now))
                        ls.paragraphSlice = null
                    } else if (ls.layout.layoutInput.layoutDirection != direction ||
                        ls.layout.layoutInput.style.textDirection != textDirection) {
                        ls.x.snapTo(ls.x.value + ls.layout.getLineLeft(0) - replacement.getLineLeft(0), ls.x.velocityAt(now))
                        ls.y.snapTo(ls.y.value + ls.layout.firstBaseline - replacement.firstBaseline, ls.y.velocityAt(now))
                    }
                    ls.layout = replacement
                    ls.strip = ls.strip?.map { cachedSegmentLayout(it.layoutInput.text.text, direction) }
                }
                ls.cell = cell
                if (ls.strip == null) { ls.entering = false; ls.clip = null }

                val targetMoved = abs(ls.x.target - target.x) >= STILL_PX || abs(ls.y.target - target.y) >= STILL_PX
                val segmentTextChanged = old.text != new.text
                if (!targetMoved && !segmentTextChanged) {
                    // Already heading where it rests with the same text: skip persist hooks,
                    // align any sub-pixel target change, and keep rest-recovery behavior.
                    if (ls.x.target != target.x) ls.x.animateTo(target.x, moveSpec, now)
                    if (ls.y.target != target.y) ls.y.animateTo(target.y, moveSpec, now)
                    recoverRestChannels(ls, fadeSpec, now)
                    continue
                }
                val idx = if (new.kind == SegmentKind.NEWLINE) -1 else persistIndex++
                val plan = motionPipeline.resolve(
                    phase = MorphPhase.PERSIST,
                    segment = new,
                    target = target,
                    cell = cell,
                    currentPosition = Offset(ls.x.value, ls.y.value),
                    index = idx,
                    arriving = arrivingCount,
                    leaving = leavingCount,
                    was = old.text,
                )
                applyPersistPlan(ls, plan, target, cell, moveSpec, fadeSpec, opts, now)
            }

            // Entering segments start from the tracks declared by their winning hook + decorations
            // (or appear immediately in the bare engine when no plugin handles them).
            var enterIndex = 0
            for (new in enterSorted) {
                val (target, cell) = place(new, full)
                val layout = segmentLayout(new)
                val idx = if (new.kind == SegmentKind.NEWLINE || new.id in plannedPairedEnters) -1 else enterIndex++
                val plan = motionPipeline.resolve(
                    phase = MorphPhase.ENTER,
                    segment = new,
                    target = target,
                    cell = cell,
                    currentPosition = target,
                    index = idx,
                    arriving = arrivingCount,
                    leaving = leavingCount,
                )
                val stripTrack = plan.strip
                stripTrack?.claimedExitId?.let { claimedExitIds.add(it) }
                val baseStartX = if (stripTrack != null && !stripTrack.fromX.isNaN()) stripTrack.fromX else target.x
                val baseStartY = if (stripTrack != null && !stripTrack.fromY.isNaN()) stripTrack.fromY else target.y
                val startX = if (plan.hasOffsetX) baseStartX + plan.offsetX else baseStartX
                val startY = if (plan.hasOffsetY) baseStartY + plan.offsetY else baseStartY
                val startAlpha = if (plan.hasAlpha) plan.alpha else 1f
                val startScale = if (plan.hasScale) plan.scale else 1f
                val ls = makeLiveSegment(new, layout, cell, Offset(startX, startY), startAlpha, startScale)
                ls.entering = true
                if (plan.clip) ls.clip = cell
                applyEnterPlan(ls, plan, target, moveSpec, fadeSpec, opts, now)
                live.add(ls)
            }

            // Recompute exact leaving count excluding exits actually claimed by a winning enter strip.
            var actualLeavingCount = 0
            for (old in exitSorted) {
                if (old.kind != SegmentKind.NEWLINE && byId.containsKey(old.id) && old.id !in claimedExitIds) {
                    actualLeavingCount++
                }
            }

            // Exiting segments animate along the tracks declared by their winning hook + decorations,
            // or disappear immediately when claimed by a winning strip, discarded, or unhandled.
            var exitIndex = 0
            for (old in exitSorted) {
                val ls = byId[old.id] ?: continue
                if (old.id in claimedExitIds) {
                    live.remove(ls)
                    continue
                }
                val idx = if (old.kind == SegmentKind.NEWLINE) -1 else exitIndex++
                val plan = motionPipeline.resolve(
                    phase = MorphPhase.EXIT,
                    segment = old,
                    target = Offset(ls.x.value, ls.y.value),
                    cell = ls.cell,
                    currentPosition = Offset(ls.x.value, ls.y.value),
                    index = idx,
                    arriving = arrivingCount,
                    leaving = actualLeavingCount,
                )
                if (plan.discarded || (!plan.handled && !plan.decorated)) {
                    live.remove(ls)
                    continue
                }
                ls.exiting = true
                ls.entering = false
                ls.strip = null
                ls.stripProgress.snapTo(0f)
                applyExitPlan(ls, plan, moveSpec, fadeSpec, opts, now)
            }
        } finally {
            motionPipeline.endMorph()
            frozenLive.clear()
            plannedPairedEnters.clear()
            plannedPairedExits.clear()
            claimedExitIds.clear()
        }

        // Container size.
        if (opts.sizeMode == MorphSizeMode.Snap) {
            width.snapTo(newSize.width); height.snapTo(newSize.height)
        } else {
            width.animateTo(newSize.width, moveSpec, now)
            height.animateTo(newSize.height, moveSpec, now)
        }

        if (fullHandoff != null) {
            val handoffMs = if (opts.ease is MorphEase.Spring) 64 else opts.duration.inWholeMilliseconds.coerceIn(0, 64).toInt()
            if (handoffMs > 0) {
                handoffSource = fullHandoff
                handoffProgress.snapTo(0f)
                handoffProgress.animateTo(1f, FloatTweenSpec(handoffMs, 0, LinearEasing), Channel.UNSET)
            }
        }
        refreshHandoffBounds(full)

        // Exactly one of complete/cancel per morph: a new morph cancels the one in flight.
        finishGeneration(cancelled = true)
        generationAnimating = true
        isAnimating = true
        frameTick.intValue++
        val start = onAnimationStart
        if (start != null) scope.launch { start() }
        ensureLoop()
    }

    private fun recoverRestChannels(ls: LiveSegment, fadeSpec: FloatAnimationSpec, now: Long) {
        if ((ls.alpha.value != 1f || ls.alpha.active) && !(ls.alpha.isDelayed && ls.alpha.target == 1f)) {
            ls.alpha.animateTo(1f, fadeSpec, now)
        }
        if ((ls.scale.value != 1f || ls.scale.active) && !(ls.scale.isDelayed && ls.scale.target == 1f)) {
            ls.scale.animateTo(1f, fadeSpec, now)
        }
    }

    private fun applyPersistPlan(
        ls: LiveSegment,
        plan: MotionTrackPlan,
        target: Offset,
        cell: Rect,
        moveSpec: FloatAnimationSpec,
        fadeSpec: FloatAnimationSpec,
        opts: MorphOptions,
        now: Long,
    ) {
        val slideSpec = if (plan.hasSlide) {
            resolveChannelSpec(plan.slideEase, plan.slideDuration, moveSpec, opts, 0.5f)
        } else moveSpec
        val slideDelay = if (plan.hasSlide) plan.slideDelay.inWholeNanoseconds else 0L

        if (plan.hasOffsetX) {
            if (plan.offsetX != 0f) ls.x.snapTo(ls.x.value + plan.offsetX, ls.x.velocityAt(now))
            val spec = resolveChannelSpec(plan.offsetXEase, plan.offsetXDuration, moveSpec, opts, 0.5f)
            ls.x.animateTo(target.x, spec, now, plan.offsetXDelay.inWholeNanoseconds)
        } else {
            ls.x.animateTo(target.x, slideSpec, now, slideDelay)
        }

        if (plan.hasOffsetY) {
            if (plan.offsetY != 0f) ls.y.snapTo(ls.y.value + plan.offsetY, ls.y.velocityAt(now))
            val spec = resolveChannelSpec(plan.offsetYEase, plan.offsetYDuration, moveSpec, opts, 0.5f)
            ls.y.animateTo(target.y, spec, now, plan.offsetYDelay.inWholeNanoseconds)
        } else {
            ls.y.animateTo(target.y, slideSpec, now, slideDelay)
        }

        if (plan.hasAlpha) {
            if (!ls.alpha.active && ls.alpha.value == 1f) ls.alpha.snapTo(plan.alpha)
            val spec = resolveChannelSpec(plan.alphaEase, plan.alphaDuration, fadeSpec, opts, 0.001f)
            ls.alpha.animateTo(1f, spec, now, plan.alphaDelay.inWholeNanoseconds)
        } else if ((ls.alpha.value != 1f || ls.alpha.active) && !(ls.alpha.isDelayed && ls.alpha.target == 1f)) {
            ls.alpha.animateTo(1f, fadeSpec, now)
        }

        if (plan.hasScale) {
            if (!ls.scale.active && ls.scale.value == 1f) ls.scale.snapTo(plan.scale)
            val spec = resolveChannelSpec(plan.scaleEase, plan.scaleDuration, fadeSpec, opts, 0.001f)
            ls.scale.animateTo(1f, spec, now, plan.scaleDelay.inWholeNanoseconds)
        } else if ((ls.scale.value != 1f || ls.scale.active) && !(ls.scale.isDelayed && ls.scale.target == 1f)) {
            ls.scale.animateTo(1f, fadeSpec, now)
        }

        if (plan.clip) ls.clip = cell
        plan.strip?.let { applyStripTrack(ls, it, plan, fadeSpec, opts, now) }
    }

    private fun applyEnterPlan(
        ls: LiveSegment,
        plan: MotionTrackPlan,
        target: Offset,
        moveSpec: FloatAnimationSpec,
        fadeSpec: FloatAnimationSpec,
        opts: MorphOptions,
        now: Long,
    ) {
        val stripTrack = plan.strip
        val hasStartX = plan.hasOffsetX || (stripTrack != null && !stripTrack.fromX.isNaN())
        val hasStartY = plan.hasOffsetY || (stripTrack != null && !stripTrack.fromY.isNaN())
        if (hasStartX) {
            val spec = resolveChannelSpec(plan.offsetXEase, plan.offsetXDuration, moveSpec, opts, 0.5f)
            ls.x.animateTo(target.x, spec, now, plan.offsetXDelay.inWholeNanoseconds)
        }
        if (hasStartY) {
            val spec = resolveChannelSpec(plan.offsetYEase, plan.offsetYDuration, moveSpec, opts, 0.5f)
            ls.y.animateTo(target.y, spec, now, plan.offsetYDelay.inWholeNanoseconds)
        }
        if (plan.hasAlpha) {
            val spec = resolveChannelSpec(plan.alphaEase, plan.alphaDuration, fadeSpec, opts, 0.001f)
            ls.alpha.animateTo(1f, spec, now, plan.alphaDelay.inWholeNanoseconds)
        }
        if (plan.hasScale) {
            val spec = resolveChannelSpec(plan.scaleEase, plan.scaleDuration, fadeSpec, opts, 0.001f)
            ls.scale.animateTo(1f, spec, now, plan.scaleDelay.inWholeNanoseconds)
        }
        stripTrack?.let { applyStripTrack(ls, it, plan, fadeSpec, opts, now) }
    }

    private fun applyExitPlan(
        ls: LiveSegment,
        plan: MotionTrackPlan,
        moveSpec: FloatAnimationSpec,
        fadeSpec: FloatAnimationSpec,
        opts: MorphOptions,
        now: Long,
    ) {
        if (plan.clip) ls.clip = ls.cell
        if (plan.hasOffsetX) {
            val spec = resolveChannelSpec(plan.offsetXEase, plan.offsetXDuration, moveSpec, opts, 0.5f)
            ls.x.animateTo(ls.x.value + plan.offsetX, spec, now, plan.offsetXDelay.inWholeNanoseconds)
        }
        if (plan.hasOffsetY) {
            val spec = resolveChannelSpec(plan.offsetYEase, plan.offsetYDuration, moveSpec, opts, 0.5f)
            ls.y.animateTo(ls.y.value + plan.offsetY, spec, now, plan.offsetYDelay.inWholeNanoseconds)
        }
        if (plan.hasAlpha) {
            val spec = resolveChannelSpec(plan.alphaEase, plan.alphaDuration, fadeSpec, opts, 0.001f)
            ls.alpha.animateTo(plan.alpha, spec, now, plan.alphaDelay.inWholeNanoseconds)
        }
        if (plan.hasScale) {
            val spec = resolveChannelSpec(plan.scaleEase, plan.scaleDuration, fadeSpec, opts, 0.001f)
            ls.scale.animateTo(plan.scale, spec, now, plan.scaleDelay.inWholeNanoseconds)
        }
    }

    private fun applyStripTrack(
        ls: LiveSegment,
        stripTrack: StripTrack,
        plan: MotionTrackPlan,
        fadeSpec: FloatAnimationSpec,
        opts: MorphOptions,
        now: Long,
    ) {
        val layouts = materializeStrip(stripTrack.glyphs)
        ls.stripRoll = stripTrack.direction
        ls.strip = layouts
        ls.stripProgress.snapTo(stripTrack.fromProgress, stripTrack.initialVelocity)
        val spec = resolveChannelSpec(plan.stripEase, plan.stripDuration, fadeSpec, opts, 0.001f)
        ls.stripProgress.animateTo((layouts.size - 1).toFloat(), spec, now, plan.stripDelay.inWholeNanoseconds)
    }

    private fun finishGeneration(cancelled: Boolean, immediate: Boolean = false) {
        if (!generationAnimating) return
        generationAnimating = false
        isAnimating = false
        val cb = if (cancelled) onAnimationCancel else onAnimationComplete
        if (cb != null) {
            if (immediate) cb() else scope.launch { cb() }
        }
    }

    // endregion

    // region frame loop

    /** Forgotten remembered states must not keep animating or leave a start without its cancel. */
    internal fun dispose() {
        loop?.cancel()
        loop = null
        deferredLayout = null
        handoffSource = null
        lastFrameNanos = Channel.UNSET
        // The remembered scope may already be cancelled during composition disposal.
        finishGeneration(cancelled = true, immediate = true)
    }

    private fun ensureLoop() {
        if (loop?.isActive == true) return
        loop = scope.launch {
            while (true) {
                val active = withFrameNanos { now -> tick(now) }
                if (!active) break
            }
            lastFrameNanos = Channel.UNSET
            finishGeneration(cancelled = false)
        }
    }

    /** Advance every channel to [now]; drop settled exits. Returns true while anything still moves. */
    private fun tick(now: Long): Boolean {
        lastFrameNanos = now
        var active = handoffProgress.tick(now)
        if (!handoffProgress.active) handoffSource = null
        var i = 0
        while (i < live.size) {
            val ls = live[i]
            val moving = ls.tick(now)
            if (!moving && ls.exiting) {
                live.removeAt(i)
                continue
            }
            active = active || moving
            i++
        }
        val wMoving = width.tick(now)
        val hMoving = height.tick(now)
        val sizeMoving = wMoving || hMoving
        // One extra re-measure after settling so layout picks up the final value.
        if (sizeMoving || lastSizeMoving) sizeTick.intValue++
        lastSizeMoving = sizeMoving
        frameTick.intValue++
        return active || sizeMoving
    }

    // endregion

    // region geometry

    /** Top-left draw offset and the line cell (for clipping rolls) of [s] inside [full]. */
    private fun place(s: Segment, full: TextLayoutResult): Pair<Offset, Rect> {
        if (!TextMorphDiagnostics.logTimings) return placeImpl(s, full)
        val layoutBefore = timings.segmentLayout
        val t0 = System.nanoTime()
        val result = placeImpl(s, full)
        // Exclude nested segment measuring so the two numbers don't double-count.
        timings.place += (System.nanoTime() - t0) - (timings.segmentLayout - layoutBefore)
        timings.placeCalls++
        return result
    }

    private fun placeImpl(s: Segment, full: TextLayoutResult): Pair<Offset, Rect> {
        val textLen = full.layoutInput.text.length
        if (textLen == 0) return Offset.Zero to Rect.Zero
        val start = s.index.coerceIn(0, textLen - 1)
        val line = full.getLineForOffset(start)
        val lineTop = full.getLineTop(line)
        val lineBottom = full.getLineBottom(line)
        val baseline = full.getLineBaseline(line)
        if (s.kind == SegmentKind.NEWLINE) {
            val r = full.getCursorRect(start)
            return Offset(r.left, lineTop) to Rect(r.left, lineTop, r.left, lineBottom)
        }
        val end = s.end.coerceAtMost(textLen)
        if (boundaryLayout !== full) {
            val previous = boundaryLayout
            val previouslyUsedBoundaries = useSegmentBoundaries
            boundaryLayout = full
            val content = full.layoutInput.text.text
            // A bidi caret has two possible horizontal edges. Character boxes can select the
            // wrong one at a run boundary (even yielding positive but oversized boxes).
            // Selection paths use the paragraph's visual runs instead. Keep mirrored transforms
            // on the legacy signed-box path until their drawing semantics are independently tested.
            useBidiSelectionBounds = (full.layoutInput.style.textGeometricTransform?.scaleX ?: 1f) > 0f &&
                content.any { it >= '\u0590' } && Bidi.requiresBidi(content.toCharArray(), 0, content.length)
            // ASCII has no bidi controls or combining sequences. Restrict the shortcut to
            // nonnegative spacing and positive horizontal scale so positions remain monotonic.
            useSegmentBoundaries = textLen > segments.size * 2 &&
                full.layoutInput.text.text.all { it in ' '..'~' || it == '\n' } &&
                !(full.layoutInput.style.letterSpacing.value < 0f) &&
                (full.layoutInput.style.textGeometricTransform?.scaleX ?: 1f) > 0f
            if (useSegmentBoundaries) {
                val reused = if (previouslyUsedBoundaries && previous != null) reusableBoxPrefix(previous, full) else 0
                if (boundaryPositions.size < textLen + 1) boundaryPositions = boundaryPositions.copyOf(textLen + 1)
                boundaryPositions.fill(Float.NaN, reused, textLen + 1)
            }
        }
        if (useParagraphFragments) {
            val slice = fragmentSlice(s, full)
            return slice.bounds.topLeft to slice.bounds
        }
        if (useBidiSelectionBounds) {
            val ranges = bidiRangeBounds ?: BidiRangeBounds().also { bidiRangeBounds = it }
            val selection = ranges.bounds(full, start, end)
            val seg = segmentLayout(s)
            // Align actual line origins, not the rounded integer layout widths. A standalone
            // RTL line can have a fractional inset even when the paragraph's selection is exact.
            val x = selection.left - seg.getLineLeft(0)
            val y = baseline - seg.firstBaseline
            val cell = if (selection.top == lineTop && selection.bottom == lineBottom) selection
                else Rect(selection.left, lineTop, selection.right, lineBottom)
            return Offset(x, y) to cell
        }
        val bounds = if (useSegmentBoundaries) asciiSegmentBounds(full, start, end, line, boundaryPositions) else null
        var left = bounds?.left ?: Float.POSITIVE_INFINITY
        var right = bounds?.right ?: Float.NEGATIVE_INFINITY
        if (bounds == null) {
            val boxStart: Int
            val boxes: FloatArray
            if (useSegmentBoundaries) {
                // Wrapped ranges and line ends need upstream-aware character boxes. Fill only
                // this range rather than every interior character in the paragraph.
                val diag = TextMorphDiagnostics.logTimings
                val t0 = if (diag) System.nanoTime() else 0L
                if (boundaryBoxes.size < (end - start) * 4) boundaryBoxes = FloatArray((end - start) * 4)
                fillCharacterBoundingBoxes(full, TextRange(start, end), boundaryBoxes, 0)
                if (diag) { timings.box += System.nanoTime() - t0; timings.boxCalls += end - start }
                boxes = boundaryBoxes
                boxStart = start
            } else {
                boxes = charBoxes(full)
                boxStart = 0
            }
            var i = start
            while (i < end) {
                val boxLeft = boxes[4 * (i - boxStart)]
                val boxRight = boxes[4 * (i - boxStart) + 2]
                if (boxRight - boxLeft > 0f || boxLeft != 0f) {
                    if (boxLeft < left) left = boxLeft
                    if (boxRight > right) right = boxRight
                }
                i++
            }
        }
        if (left == Float.POSITIVE_INFINITY) {
            val r = full.getCursorRect(start)
            left = r.left; right = r.left
        }
        val seg = segmentLayout(s)
        val y = baseline - seg.firstBaseline
        // Centre the segment's own layout inside the measured box so kerning differences split evenly.
        val x = left + ((right - left) - seg.size.width) / 2f
        return Offset(x, y) to Rect(left, lineTop, right, lineBottom)
    }

    /**
     * Every character's box in [full], filled in one batch on first use. Per-character
     * `getBoundingBox` looked up the line and measured both edges on every call, and allocated two
     * rects; the batch shares each edge between neighbouring characters and allocates nothing.
     *
     * Boxes still held for the previous layout are kept for the leading lines that
     * [reusableBoxPrefix] proves unchanged, so an edit only pays for the lines from the change on.
     */
    private fun charBoxes(full: TextLayoutResult): FloatArray {
        if (charBoxesFor === full) return charBoxes
        val diag = TextMorphDiagnostics.logTimings
        val t0 = if (diag) System.nanoTime() else 0L
        val textLen = full.layoutInput.text.length
        val reused = charBoxesFor?.let { reusableBoxPrefix(it, full) } ?: 0
        // copyOf keeps the reused prefix, which sits at the same indices in the new text.
        if (charBoxes.size < textLen * 4) charBoxes = charBoxes.copyOf(textLen * 4)
        if (reused < textLen) fillCharacterBoundingBoxes(full, TextRange(reused, textLen), charBoxes, reused * 4)
        charBoxesFor = full
        if (diag) { timings.box += System.nanoTime() - t0; timings.boxCalls += textLen - reused }
        return charBoxes
    }

    private fun segmentLayoutDirection(s: Segment): LayoutDirection {
        val full = layoutResult
        return if (useBidiSelectionBounds && full != null && s.index < full.layoutInput.text.length) {
            var resolved = full.getBidiRunDirection(s.index)
            // A whole ICU word may span opposite-direction runs. Giving that entire word
            // its first run's direction reorders its other runs (e.g. abcאב in an RTL
            // paragraph). Preserve the paragraph base in that case; a single-run neutral
            // still needs its resolved run direction for bracket mirroring.
            var offset = s.index + 1
            while (offset < s.end) {
                if (full.getBidiRunDirection(offset) != resolved) {
                    resolved = full.getParagraphDirection(s.index)
                    break
                }
                offset++
            }
            if (resolved == ResolvedTextDirection.Rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
        } else preparationKey?.direction ?: lastKey?.direction ?: LayoutDirection.Ltr
    }

    private fun segmentLayout(s: Segment): TextLayoutResult =
        if (useParagraphFragments) layoutResult!! else cachedSegmentLayout(if (s.kind == SegmentKind.NEWLINE) "" else s.text, segmentLayoutDirection(s))

    private fun cachedSegmentLayout(text: String, direction: LayoutDirection = lastKey?.direction ?: LayoutDirection.Ltr): TextLayoutResult {
        val segmentStyle = preparationKey?.style ?: style
        val cache = if (!useBidiSelectionBounds) layoutCache else if (direction == LayoutDirection.Rtl) {
            bidiRtlLayoutCache ?: HashMap<String, TextLayoutResult>().also { bidiRtlLayoutCache = it }
        } else {
            bidiLtrLayoutCache ?: HashMap<String, TextLayoutResult>().also { bidiLtrLayoutCache = it }
        }
        cache[text]?.let { if (!it.multiParagraph.intrinsics.hasStaleResolvedFonts) return it }
        val diag = TextMorphDiagnostics.logTimings
        val t0 = if (diag) System.nanoTime() else 0L
        val measured = morphTrace("Morph:segmentMeasure") {
            textMeasurer.measure(
                text = AnnotatedString(text),
                style = if (useBidiSelectionBounds) segmentStyle.copy(textDirection =
                    if (direction == LayoutDirection.Rtl) TextDirection.Rtl else TextDirection.Ltr) else segmentStyle,
                softWrap = false,
                maxLines = 1,
                layoutDirection = direction,
            )
        }
        if (diag) { timings.segmentLayout += System.nanoTime() - t0; timings.layoutMisses++ }
        cache[text] = measured
        return measured
    }

    /** Measures each glyph in a [StripTrack] through the segment layout cache. */
    private fun materializeStrip(glyphs: List<String>): List<TextLayoutResult> {
        val dir = if (useBidiSelectionBounds) LayoutDirection.Ltr else lastKey?.direction ?: LayoutDirection.Ltr
        val out = ArrayList<TextLayoutResult>(glyphs.size)
        for (i in glyphs.indices) {
            out.add(cachedSegmentLayout(glyphs[i], dir))
        }
        return out
    }

    private fun inReadingOrder(list: List<Segment>): List<Segment> {
        var prev = Int.MIN_VALUE
        for (i in list.indices) {
            val idx = list[i].index
            if (idx < prev) return list.sortedBy { it.index }
            prev = idx
        }
        return list
    }

    private fun persistInReadingOrder(list: List<Pair<Segment, Segment>>): List<Pair<Segment, Segment>> {
        var prev = Int.MIN_VALUE
        for (i in list.indices) {
            val idx = list[i].second.index
            if (idx < prev) return list.sortedBy { it.second.index }
            prev = idx
        }
        return list
    }

    /**
     * Reusable pre-morph snapshot buffer so [MotionContext.snapshot] always reads frozen pre-morph
     * coordinates, channels, and strips without allocating per segment unless queried.
     */
    private class FrozenLiveState {
        private var count = 0
        private var segments = arrayOfNulls<Segment>(0)
        private var xs = FloatArray(0)
        private var ys = FloatArray(0)
        private var alphas = FloatArray(0)
        private var scales = FloatArray(0)
        private var stripGlyphs = arrayOfNulls<String>(0)
        private var stripFractions = FloatArray(0)
        private var stripVelocities = FloatArray(0)
        private var stripDirections = IntArray(0)
        private val indexById = HashMap<Long, Int>()

        fun capture(byId: Map<Long, LiveSegment>, now: Long) {
            clear()
            val n = byId.size
            if (n > segments.size) {
                segments = arrayOfNulls(n)
                xs = FloatArray(n)
                ys = FloatArray(n)
                alphas = FloatArray(n)
                scales = FloatArray(n)
                stripGlyphs = arrayOfNulls(n)
                stripFractions = FloatArray(n)
                stripVelocities = FloatArray(n)
                stripDirections = IntArray(n)
            }
            var i = 0
            for ((id, ls) in byId) {
                indexById[id] = i
                segments[i] = ls.segment
                xs[i] = ls.x.value
                ys[i] = ls.y.value
                alphas[i] = ls.alpha.value
                scales[i] = ls.scale.value
                val strip = ls.strip
                if (strip != null && strip.isNotEmpty()) {
                    val p = ls.stripProgress.value.coerceIn(0f, (strip.size - 1).toFloat())
                    val k = p.toInt()
                    stripGlyphs[i] = strip[k].layoutInput.text.text
                    stripFractions[i] = p - k
                    stripVelocities[i] = ls.stripProgress.velocityAt(now)
                    stripDirections[i] = ls.stripRoll
                } else {
                    stripGlyphs[i] = null
                }
                i++
            }
            count = i
        }

        fun snapshot(id: Long): SegmentSnapshot? {
            val i = indexById[id] ?: return null
            val seg = segments[i] ?: return null
            val glyph = stripGlyphs[i]
            val activeStrip = if (glyph != null) {
                StripSnapshot(glyph, stripFractions[i], stripVelocities[i], stripDirections[i])
            } else null
            return SegmentSnapshot(seg, xs[i], ys[i], alphas[i], scales[i], activeStrip)
        }

        fun clear() {
            if (count > 0) {
                segments.fill(null, 0, count)
                stripGlyphs.fill(null, 0, count)
                count = 0
            }
            indexById.clear()
        }
    }

    // endregion
}

/**
 * Creates and remembers a [TextMorphState]. A new state is created when the text measurer's
 * environment (owning view, density, font resolver, layout direction, default locales) changes. Layouts are
 * shared through a bounded cache with other states in the same Compose view and environment;
 * segment ids, animation channels and geometry remain per state.
 */
@Composable
public fun rememberTextMorphState(): TextMorphState {
    return rememberTextMorphState(rememberSharedTextMeasurer())
}

@Composable
internal fun rememberTextMorphState(measurer: TextMeasurer): TextMorphState {
    val scope = rememberCoroutineScope()
    val segmenter = remember { IcuSegmenter() }
    val state = remember(measurer) { TextMorphState(measurer, scope, segmenter) }
    DisposableEffect(state) { onDispose { state.dispose() } }
    return state
}

/**
 * How many leading characters of [new] have exactly the boxes they had in [old]: the whole lines
 * before the first changed character whose start, end, extent and paragraph direction are
 * unchanged. Line breaking can look ahead, and paragraph direction can depend on later text, so this
 * compares the laid-out lines rather than assuming the text before an edit keeps its layout.
 */
internal fun reusableBoxPrefix(old: TextLayoutResult, new: TextLayoutResult): Int {
    // Font completion can change interior advances even when the line's total extent is equal.
    if (old.multiParagraph.intrinsics.hasStaleResolvedFonts) return 0
    val a = old.layoutInput
    val b = new.layoutInput
    if (a.style != b.style || a.constraints != b.constraints || a.layoutDirection != b.layoutDirection ||
        a.density != b.density || a.fontFamilyResolver != b.fontFamilyResolver ||
        a.softWrap != b.softWrap || a.maxLines != b.maxLines || a.overflow != b.overflow
    ) return 0
    val oldText = a.text.text
    val newText = b.text.text
    val limit = minOf(oldText.length, newText.length)
    var common = 0
    while (common < limit && oldText[common] == newText[common]) common++
    var reusable = 0
    for (line in 0 until minOf(old.lineCount, new.lineCount)) {
        val start = new.getLineStart(line)
        val end = new.getLineEnd(line)
        if (end > common) break
        if (old.getLineStart(line) != start || old.getLineEnd(line) != end ||
            old.getLineLeft(line) != new.getLineLeft(line) || old.getLineRight(line) != new.getLineRight(line) ||
            old.getLineTop(line) != new.getLineTop(line) || old.getLineBottom(line) != new.getLineBottom(line) ||
            old.getParagraphDirection(start) != new.getParagraphDirection(start)
        ) break
        reusable = end
    }
    return reusable
}

/**
 * Interior ASCII ranges in an LTR line have monotonically increasing character edges. The
 * insertion positions at their boundaries equal the union of their character boxes, including
 * kerning. Line ends need upstream positions, so keep those on the bounding-box path.
 * Call only for printable ASCII/newline text with nonnegative letter spacing.
 */
internal fun asciiSegmentBounds(
    full: TextLayoutResult,
    start: Int,
    end: Int,
    line: Int,
    positions: FloatArray,
): Rect? {
    if (start >= end || end >= full.getLineEnd(line) ||
        full.getParagraphDirection(start) != ResolvedTextDirection.Ltr
    ) return null
    val left = asciiBoundaryPosition(full, start, positions)
    val right = asciiBoundaryPosition(full, end, positions)
    return Rect(left, full.getLineTop(line), right, full.getLineBottom(line))
}

/** Neighbouring segments share an edge; calculate each insertion position at most once. */
private fun asciiBoundaryPosition(full: TextLayoutResult, offset: Int, positions: FloatArray): Float {
    val cached = positions[offset]
    if (!cached.isNaN()) return cached
    return full.getHorizontalPosition(offset, usePrimaryDirection = true).also { positions[offset] = it }
}
