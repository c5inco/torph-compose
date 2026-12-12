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
import androidx.compose.ui.unit.sp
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
import kotlin.time.Duration

/** Segment layouts kept across text changes: a few screens of distinct words. */
private const val MAX_CACHED_LAYOUTS = 1024

/** A persisting segment whose resting place moved less than this skips its persist hook (upstream `STILL`). */
private const val STILL_PX = 0.1f

// Persist flags recorded before a layout rebase snaps the channels.
private const val PERSIST_HOOK = 1
private const val PERSIST_X_ACTIVE = 2
private const val PERSIST_Y_ACTIVE = 4

/** Compose's font size when a style sets none. */
private val DEFAULT_FONT_SIZE = 14.sp

/** Upstream typewriter's caret: a 0.06em sliver past the segment's right edge. */
private const val CARET_WIDTH_EM = 0.06f

/** Below this alpha a leaving segment has not been seen yet, so it takes no place in the exit order. */
private const val INVISIBLE_ALPHA = 0.001f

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
    internal val slotMasks = SlotMaskCache()
    private var carryingSlots = false
    private val byId = LongSegmentMap()
    private var activeById: LongSegmentMap? = null
    private val snapshotLookup: (Long) -> SegmentSnapshot? = { id ->
        activeById?.get(id)?.takeIf { it.hasFrozenSnapshot }?.toSegmentSnapshot()
    }
    // Per-morph scratch, cleared after each morph so nothing outlives it.
    private val rollExits = HashMap<Long, Segment>()
    private val candidatePairs = HashMap<Long, Long>()
    private val candidatePairedExits = HashSet<Long>()
    /** Advertised exit ids that are live exits of this morph, the only ones a strip may claim. */
    private val claimableExitIds = HashSet<Long>()
    private val claimedExitIds = HashSet<Long>()
    /** Pooled enter plans resolved in the pairing step, in diff.enter order. */
    private val preselectedEnters = ArrayList<PreselectedEnter>()
    /** Per persist entry: its live segment (null when it was not live) and new place. */
    private val persistLive = ArrayList<LiveSegment?>()
    private val persistPlaces = ArrayList<Pair<Offset, Rect>?>()
    private var persistFlags = IntArray(0)
    private var persistRanks = IntArray(0)
    private var enterRanks = IntArray(0)
    private var exitRanks = IntArray(0)
    private var rankOrder = IntArray(0)
    private var pendingOrder = IntArray(0)
    /** Arriving and leaving counts of the morph being set up, from [rankEntersAndExits]. */
    private var morphArriving = 0
    private var morphLeaving = 0
    /** Plugins for tests, ahead of [MorphOptions.plugins] and the default look. */
    internal var pluginsOverride: List<MorphPlugin>? = null
    /** How far each staying segment's resting place moved in the morph being set up. */
    private val anchorDeltas = AnchorDeltas()
    /** One em of the text being morphed, in pixels, while a morph is set up. */
    private var morphEm = 0f
    /** The duration hooks see in the morph being set up: a spring's settle time on the plugin path. */
    private var morphDuration: Duration = Duration.ZERO
    private var lettersSegmenter: Segmenter? = null
    internal val hasActiveMotionSnapshot: Boolean get() = motionPipeline.hasActiveSnapshotLookup
    private var loop: Job? = null
    /** The frame time channels last advanced to; read by tests that sample them. */
    internal var lastFrameNanos = Channel.UNSET
        private set
    private var generationAnimating = false

    private data class LayoutKey(
        val text: String,
        val style: TextStyle,
        val maxWidth: Int,
        val direction: LayoutDirection,
        val segmentation: Segmentation,
        val numbers: Boolean,
        val letters: Boolean,
        val locale: Locale,
        val maxSegments: Int,
    )

    // region layout pass

    /** Called from the layout modifier. Applies pending text changes and returns the size to occupy. */
    internal fun measure(constraints: Constraints, direction: LayoutDirection): IntSize {
        val opts = options
        // Plugins switched off, however the options were set: let go of their hooks, even with no
        // text change or a snapped one. One field check while nothing is held.
        if (motionPipeline.holdsPlugins && opts.plugins == null && pluginsOverride == null) motionPipeline.releasePlugins()
        val maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity
        val key = LayoutKey(
            text, style, maxWidth, direction, opts.segmentation, opts.segmentsNumbers, opts.letters, opts.locale, opts.maxSegments,
        )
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
            key.segmentation != prev.segmentation || key.numbers != prev.numbers || key.letters != prev.letters ||
                key.locale != prev.locale || key.maxSegments != prev.maxSegments
            )
        var diff: DiffResult? = null
        if (textChanged || segmentationChanged) {
            // A plugin's `letters` cuts plain text per grapheme, keeping words in shaping scripts whole.
            val letters = key.letters && opts.segmentation == Segmentation.AUTO
            val segOptions = SegmentOptions(
                if (letters) Segmentation.GRAPHEME else opts.segmentation, key.numbers, opts.cursorIndex, opts.maxSegments,
            )
            val cutter = if (letters) lettersSegmenter ?: LetterSegmenter(segmenter).also { lettersSegmenter = it } else segmenter
            val incoming = morphTrace("Morph:segment") { segmentText(key.text, opts.locale, cutter, segOptions, nextId) }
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
        val map = byId
        map.clear()
        for (i in live.indices) {
            val ls = live[i]
            if (!ls.exiting) map[ls.id] = ls
        }

        val plugins = pluginsOverride ?: opts.plugins
        try {
            if (plugins == null) {
                morphDefault(diff, full, map, moveSpec, fadeSpec, opts, now)
                if (carryingSlots) {
                    carryingSlots = false
                    for (ls in live) {
                        val slot = ls.motion?.slot ?: continue
                        if (ls.exiting) continue
                        slot.place(ls, Offset(ls.x.target, ls.y.target))
                        carryingSlots = true
                    }
                }
            } else {
                val density = full.layoutInput.density
                morphEm = emPx(full)
                // As upstream's resolveEase, hooks time themselves on a spring's settle time.
                val ease = opts.ease
                morphDuration = if (ease is MorphEase.Spring) ease.settleDuration else opts.duration
                motionPipeline.beginMorph(
                    plugins,
                    MorphPrepareContext(fromText, toText, diff, morphDuration, opts.ease),
                    em = morphEm,
                    density = density,
                    anchors = anchorDeltas,
                )
                val ink = motionPipeline.slotInk
                if (ink.isNotEmpty() &&
                    (diff.segments.any(motionPipeline::usesSoftSlot) || diff.exit.any(motionPipeline::usesSoftSlot))
                ) {
                    motionPipeline.slotLayout = full
                    motionPipeline.mask = slotMasks.measure(full, morphEm, ink, opts.clip)
                }
                // Internal test overrides (pluginsOverride) may call the internal snapshot() helper.
                if (motionPipeline.needsSnapshots() || pluginsOverride != null) {
                    // Freeze pre-morph state before any hook or persist/exit mutation runs.
                    for (i in live.indices) {
                        val ls = live[i]
                        if (!ls.exiting) ls.captureFrozenSnapshot(now)
                    }
                    activeById = map
                    motionPipeline.setSnapshotLookup(snapshotLookup)
                }
                morphSegments(diff, full, map, moveSpec, fadeSpec, opts, now)
            }
        } catch (t: Throwable) {
            // Setup threw part-way through (a plugin, say): show the committed segments at rest,
            // without start or complete callbacks, so live never disagrees with segments.
            snapToLayout(full, newSize, notify = false)
            throw t
        } finally {
            if (plugins == null) {
                map.clear()
                if (rollExits.isNotEmpty()) rollExits.clear()
                if (claimedExitIds.isNotEmpty()) claimedExitIds.clear()
            } else {
                clearMorphScratch()
            }
        }

        // Container size.
        if (opts.sizeMode == MorphSizeMode.Snap) {
            width.snapTo(newSize.width, 0f); height.snapTo(newSize.height, 0f)
        } else {
            width.animateTo(newSize.width, moveSpec, now, 0L)
            height.animateTo(newSize.height, moveSpec, now, 0L)
        }

        // A stationary copy of the old paragraph ghosts over a moving slot for the first 64 ms.
        if (plugins != null && (fullHandoff != null || handoffSource != null) && live.any { it.motion?.slot != null }) {
            handoffSource = null
            handoffProgress.snapTo(1f)
        } else if (fullHandoff != null) {
            val handoffMs = if (opts.ease is MorphEase.Spring) 64 else opts.duration.inWholeMilliseconds.coerceIn(0, 64).toInt()
            if (handoffMs > 0) {
                handoffSource = fullHandoff
                handoffProgress.snapTo(0f, 0f)
                handoffProgress.animateTo(1f, FloatTweenSpec(handoffMs, 0, LinearEasing), Channel.UNSET, 0L)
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

    /**
     * Morph setup for the default look (`plugins == null`), done directly as 7d89b9f did, without
     * hook resolution, plan merging, reading-order ranking or snapshots. MotionBehaviorParityTest
     * pins it. [defaultPlugins] no longer reproduces it: run through the pipeline, that list leaves
     * line breaks unscaled. Tracks a plugin morph left running are treated as the pipeline treated
     * them, so switching plugins off mid-morph lets delayed and keyframed tracks carry on.
     */
    private fun morphDefault(
        diff: DiffResult,
        full: TextLayoutResult,
        byId: LongSegmentMap,
        moveSpec: FloatAnimationSpec,
        fadeSpec: FloatAnimationSpec,
        opts: MorphOptions,
        now: Long,
    ) {
        val minScale = if (opts.scale) 0.5f else 1f
        val numbers = opts.numbers

        // 1. Persisting segments glide to their new rect.
        val persist = diff.persist
        for (i in persist.indices) {
            val pair = persist[i]
            val old = pair.first
            val new = pair.second
            val ls = byId[old.id]
            val placed = place(new, full)
            val target = placed.first
            val cell = placed.second
            if (ls == null) {
                live.add(makeLiveSegment(new, segmentLayout(new), cell, target, 1f, 1f))
                continue
            }
            // Read before the rebase, which snaps both axes and so moves their targets to their values.
            val restOffsetX = ls.x.target - ls.x.value
            val restOffsetY = ls.y.target - ls.y.value
            rebasePersisting(ls, new, full, now)
            ls.cell = cell
            if (ls.strip == null) { ls.entering = false; ls.clip = null }
            if (abs(ls.x.value + restOffsetX - target.x) >= STILL_PX ||
                abs(ls.y.value + restOffsetY - target.y) >= STILL_PX || old.text != new.text
            ) {
                ls.x.animateTo(target.x, moveSpec, now, 0L)
                ls.y.animateTo(target.y, moveSpec, now, 0L)
            } else {
                // Still heading where it rests: a plugin's delayed or keyframed slide carries on.
                settleSlide(ls.x, target.x, moveSpec, now)
                settleSlide(ls.y, target.y, moveSpec, now)
            }
            // A plugin's delayed or keyframed alpha and scale carry on, and its other tracks are left alone.
            settleToRest(ls.alpha, 1f, fadeSpec, now)
            settleToRest(ls.scale, 1f, fadeSpec, now)
        }

        // 2. Rolling digits: pair exiting and entering digits at the same (group, place).
        val exits = diff.exit
        var hasRollExits = false
        if (numbers) {
            for (i in exits.indices) {
                val old = exits[i]
                if (old.kind != SegmentKind.DIGIT || old.roll == 0) continue
                val group = old.group ?: continue
                val place = old.place ?: continue
                rollExits[rollKey(group, place)] = old
                hasRollExits = true
            }
        }

        // 3. Entering segments fade and (optionally) scale in; rolling digits roll in.
        val enters = diff.enter
        for (i in enters.indices) {
            val new = enters[i]
            val placed = place(new, full)
            val target = placed.first
            val cell = placed.second
            val layout = segmentLayout(new)
            val roll = if (numbers && new.kind == SegmentKind.DIGIT) new.roll else 0
            val from = if (roll != 0 && hasRollExits) {
                val group = new.group
                val place = new.place
                if (group != null && place != null) rollExits[rollKey(group, place)] else null
            } else null
            if (from != null) {
                val previous = byId[from.id]
                if (previous != null) claimedExitIds.add(from.id)
                val previousStrip = previous?.strip
                val ls = makeLiveSegment(new, layout, cell, target, 1f, 1f)
                ls.entering = true
                ls.stripRoll = roll
                val strip: List<TextLayoutResult>
                if (previous != null && previousStrip != null && previous.stripRoll == roll) {
                    val p = previous.stripProgress.value.coerceIn(0f, (previousStrip.size - 1).toFloat())
                    val k = p.toInt()
                    strip = digitStrip(previousStrip[k].layoutInput.text.text, new.text, roll)
                    ls.stripProgress.snapTo(p - k, previous.stripProgress.velocityAt(now))
                    ls.x.snapTo(previous.x.value, 0f)
                    ls.y.snapTo(previous.y.value, 0f)
                    ls.x.animateTo(target.x, moveSpec, now, 0L)
                    ls.y.animateTo(target.y, moveSpec, now, 0L)
                } else {
                    strip = digitStrip(from.text, new.text, roll)
                }
                ls.strip = strip
                ls.stripProgress.animateTo((strip.size - 1).toFloat(), fadeSpec, now, 0L)
                live.add(ls)
                continue
            }
            val startY = if (roll != 0) target.y + roll * cell.height else target.y
            val ls = makeLiveSegment(
                new, layout, cell, Offset(target.x, startY),
                if (roll != 0) 1f else 0f,
                if (roll != 0) 1f else minScale,
            )
            ls.entering = true
            if (roll != 0) ls.clip = cell
            live.add(ls)
            if (roll != 0) {
                ls.y.animateTo(target.y, moveSpec, now, 0L)
            } else {
                ls.alpha.animateTo(1f, fadeSpec, now, 0L)
                if (minScale != 1f) ls.scale.animateTo(1f, fadeSpec, now, 0L)
            }
        }

        // 4. Exiting segments fade (digits roll) out, then leave the list when settled.
        val claimedAny = claimedExitIds.isNotEmpty()
        for (i in exits.indices) {
            val old = exits[i]
            val ls = byId[old.id] ?: continue
            if (claimedAny && old.id in claimedExitIds) {
                live.remove(ls)
                continue
            }
            ls.exiting = true
            ls.entering = false
            ls.strip = null
            ls.stripProgress.snapTo(0f, 0f)
            val roll = if (numbers && old.kind == SegmentKind.DIGIT) old.roll else 0
            if (roll != 0) {
                ls.clip = ls.cell
                ls.y.animateTo(ls.y.value - roll * ls.cell.height, moveSpec, now, 0L)
            } else {
                ls.alpha.animateTo(0f, fadeSpec, now, 0L)
                if (minScale != 1f) ls.scale.animateTo(minScale, fadeSpec, now, 0L)
            }
        }
    }

    /**
     * Runs the plugin hooks for one morph and starts every segment's channels. Hooks see
     * reading-order indices, but segments join [live] in diff order, so overlapping segments paint
     * in the same order as before plugins.
     */
    private fun morphSegments(
        diff: DiffResult,
        full: TextLayoutResult,
        byId: LongSegmentMap,
        moveSpec: FloatAnimationSpec,
        fadeSpec: FloatAnimationSpec,
        opts: MorphOptions,
        now: Long,
    ) {
        val persist = diff.persist
        val enters = diff.enter
        val exits = diff.exit

        // 1. Rebase persisting segments onto the new layout. Flags are read first: a rebase snaps
        //    both channels, which stops them and moves their target to their value.
        if (persistFlags.size < persist.size) persistFlags = IntArray(persist.size)
        for (i in persist.indices) {
            val (old, new) = persist[i]
            val ls = byId[old.id]
            val placed = place(new, full)
            val (target, cell) = placed
            if (ls == null) {
                live.add(makeLiveSegment(new, segmentLayout(new), cell, target))
                persistLive.add(null)
                persistPlaces.add(null)
                continue
            }
            var flags = 0
            if (ls.x.active) flags = flags or PERSIST_X_ACTIVE
            if (ls.y.active) flags = flags or PERSIST_Y_ACTIVE
            val restOffsetX = ls.x.target - ls.x.value
            val restOffsetY = ls.y.target - ls.y.value
            rebasePersisting(ls, new, full, now)
            ls.cell = cell
            if (ls.strip == null) { ls.entering = false; ls.clip = null }
            val slot = ls.motion?.slot
            if (slot != null) {
                // A style change can accompany a text edit even when no font was loaded asynchronously.
                if (ls.paragraphSlice == null && ls.layout.layoutInput.style != full.layoutInput.style) {
                    val replacement = segmentLayout(new)
                    if (replacement !== ls.layout) {
                        ls.y.rebase(ls.layout.firstBaseline - replacement.firstBaseline, now)
                        ls.layout = replacement
                        ls.strip = ls.strip?.map { cachedSegmentLayout(it.layoutInput.text.text, segmentLayoutDirection(new)) }
                    }
                }
                slot.place(ls, target)
                if (motionPipeline.usesSoftSlot(new)) slot.mask = motionPipeline.mask
            }
            // A rebase shifts value and target together, so the old resting place keeps its offset
            // from the value. A segment still heading where it rests, with the same text, skips its hook.
            if (abs(ls.x.value + restOffsetX - target.x) >= STILL_PX ||
                abs(ls.y.value + restOffsetY - target.y) >= STILL_PX || old.text != new.text
            ) flags = flags or PERSIST_HOOK
            persistFlags[i] = flags
            // How far this staying segment's resting place moved: an arriving or leaving neighbour's delta.
            if (new.kind != SegmentKind.NEWLINE) {
                anchorDeltas.add(old.index, new.index, ls.x.value + restOffsetX - target.x, ls.y.value + restOffsetY - target.y)
            }
            persistLive.add(ls)
            persistPlaces.add(placed)
        }

        // 2. Pairing: before any indexed hook runs, probe the strip hooks (the built-in digit roll) of
        //    segments a plugin plans to pair into one strip, so arriving and leaving exclude the pairs
        //    on both sides. Strip hooks read no index or count; a public hook is not run here. A strip
        //    claims an exit only in this step, and only for an advertised pair whose exit is live.
        motionPipeline.collectCandidatePairs(candidatePairs, candidatePairedExits)
        var preselected = 0
        var pending = 0
        if (candidatePairs.isNotEmpty()) {
            var provisionalArriving = 0
            for (s in enters) if (s.kind != SegmentKind.NEWLINE && !candidatePairs.containsKey(s.id)) provisionalArriving++
            var provisionalLeaving = 0
            for (s in exits) {
                val ls = byId[s.id] ?: continue
                if (s.id in candidatePairedExits) claimableExitIds.add(s.id)
                else if (s.kind != SegmentKind.NEWLINE && ls.visibleForExit()) provisionalLeaving++
            }
            for (e in enters.indices) {
                val new = enters[e]
                if (new.kind == SegmentKind.NEWLINE) continue
                val advertisedExit = candidatePairs[new.id] ?: continue
                val placed = place(new, full)
                val publicFrom = motionPipeline.probeEnter(
                    new, placed.first, placed.second, placed.first, provisionalArriving, provisionalLeaving,
                )
                if (preselected == preselectedEnters.size) preselectedEnters.add(PreselectedEnter())
                val pre = preselectedEnters[preselected++]
                pre.id = new.id
                pre.enterIndex = e
                pre.advertisedExit = advertisedExit
                pre.placed = placed
                pre.publicFrom = publicFrom
                if (publicFrom >= 0) {
                    pre.paired = false
                    pending++
                } else {
                    claimPair(pre, motionPipeline.probedPlan())
                }
            }
        }

        // 3. Reading-order ranks per side. A segment whose public hook is still to run counts as unpaired.
        rankEntersAndExits(enters, exits, byId, preselected)

        // 3b. Public hooks of advertised pairs run once, in reading order, with their final index and counts.
        //     One that defers to a strip hook that pairs leaves the counts, so they are ranked again.
        if (pending > 0) {
            if (pendingOrder.size < pending) pendingOrder = IntArray(pending)
            var n = 0
            for (k in 0 until preselected) if (preselectedEnters[k].publicFrom >= 0) pendingOrder[n++] = k
            for (i in 1 until n) {
                val item = pendingOrder[i]
                val key = enterRanks[preselectedEnters[item].enterIndex]
                var j = i - 1
                while (j >= 0 && enterRanks[preselectedEnters[pendingOrder[j]].enterIndex] > key) {
                    pendingOrder[j + 1] = pendingOrder[j]
                    j--
                }
                pendingOrder[j + 1] = item
            }
            var pairedSince = 0
            var exitsClaimedSince = 0
            for (i in 0 until n) {
                val pre = preselectedEnters[pendingOrder[i]]
                val (target, cell) = pre.placed!!
                val plan = motionPipeline.resolvePrimaryFrom(
                    pre.publicFrom, enters[pre.enterIndex], target, cell,
                    enterRanks[pre.enterIndex] - pairedSince, morphArriving - pairedSince, morphLeaving - exitsClaimedSince,
                )
                if (claimPair(pre, plan)) {
                    pairedSince++
                    // Its exit leaves the count only if it was counted: visible when ranked.
                    val exit = byId[pre.advertisedExit]
                    if (exit != null && exit.visibleForExit()) exitsClaimedSince++
                }
            }
            if (pairedSince > 0) rankEntersAndExits(enters, exits, byId, preselected)
        }
        val arriving = morphArriving
        val leaving = morphLeaving

        if (persistRanks.size < persist.size) persistRanks = IntArray(persist.size)
        for (i in persist.indices) {
            val counted = persistLive[i] != null && (persistFlags[i] and PERSIST_HOOK) != 0 &&
                persist[i].second.kind != SegmentKind.NEWLINE
            persistRanks[i] = if (counted) 1 else -1
        }
        rankInReadingOrder(persist.size, persistRanks) { persist[it].second.index }

        // 4. Persisting segments slide to their new place; a moved or changed one runs its persist hook.
        for (i in persist.indices) {
            val ls = persistLive[i] ?: continue
            val (target, cell) = persistPlaces[i]!!
            val flags = persistFlags[i]
            if ((flags and PERSIST_HOOK) == 0) {
                // The slide still restarts over a fresh duration, consuming any carried velocity,
                // except a track still waiting out its delay toward the same place.
                settleSlide(ls.x, target.x, moveSpec, now)
                settleSlide(ls.y, target.y, moveSpec, now)
                for (p in Prop.ALPHA until Prop.COUNT) {
                    if (ls.motion?.slot != null && (p == Prop.ALPHA || p >= Prop.MOVER_X)) continue
                    val ch = ls.channelOrNull(p) ?: continue
                    settleToRest(ch, Prop.rest(p), fadeSpec, now)
                }
                continue
            }
            val (old, new) = persist[i]
            // Line breaks never reach a hook: they just slide.
            val plan = if (new.kind == SegmentKind.NEWLINE) motionPipeline.emptyPlan() else motionPipeline.resolve(
                phase = MorphPhase.PERSIST,
                segment = new,
                target = target,
                cell = cell,
                currentPosition = Offset(ls.x.value, ls.y.value),
                index = persistRanks[i],
                arriving = arriving,
                leaving = leaving,
                was = old.text,
            )
            applyPersistPlan(ls, plan, target, cell, flags, moveSpec, fadeSpec, opts, now)
        }

        // 5. Entering segments start from the tracks their winning hook and decorations declare,
        //    or simply appear when no plugin handles them.
        var cursor = 0
        for (i in enters.indices) {
            val new = enters[i]
            val pre = if (cursor < preselected && preselectedEnters[cursor].id == new.id) preselectedEnters[cursor++] else null
            val (target, cell) = pre?.placed ?: place(new, full)
            val layout = segmentLayout(new)
            val plan = when {
                // Its primary hook ran in the pairing step: only its decorations are left.
                pre != null -> motionPipeline.decorate(pre.plan, MorphPhase.ENTER, new, target, cell, target, enterRanks[i], arriving, leaving)
                new.kind == SegmentKind.NEWLINE -> motionPipeline.lineBreakPlan()
                else -> motionPipeline.resolve(MorphPhase.ENTER, new, target, cell, target, enterRanks[i], arriving, leaving)
            }
            // Claims were settled in the pairing step; any other strip animates without claiming.
            val stripTrack = plan.strip
            val baseStartX = if (stripTrack != null && !stripTrack.fromX.isNaN()) stripTrack.fromX else target.x
            val baseStartY = if (stripTrack != null && !stripTrack.fromY.isNaN()) stripTrack.fromY else target.y
            val trackX = plan.props[Prop.OFFSET_X]
            val trackY = plan.props[Prop.OFFSET_Y]
            val startX = enterStart(trackX, Prop.OFFSET_X, if (trackX.keyframed) target.x else baseStartX)
            val startY = enterStart(trackY, Prop.OFFSET_Y, if (trackY.keyframed) target.y else baseStartY)
            val startAlpha = enterStart(plan.props[Prop.ALPHA], Prop.ALPHA, 0f)
            val startScale = enterStart(plan.props[Prop.SCALE], Prop.SCALE, 0f)
            val ls = makeLiveSegment(new, layout, cell, Offset(startX, startY), startAlpha, startScale)
            ls.entering = true
            if (plan.clip) ls.clip = cell
            if (plan.needsExtendedMotion) {
                for (p in Prop.SCALE_X until Prop.COUNT) {
                    val t = plan.props[p]
                    if (t.has) ls.channel(p).snapTo(enterStart(t, p, 0f))
                }
            }
            applyEnterPlan(ls, plan, target, moveSpec, fadeSpec, opts, now)
            live.add(ls)
        }

        // 6. Exiting segments leave along their winning hook's tracks, or disappear at once when a
        //    strip claimed them, a hook discarded them, or no plugin handles them.
        val claimedAny = claimedExitIds.isNotEmpty()
        for (i in exits.indices) {
            val old = exits[i]
            val ls = byId[old.id] ?: continue
            if (claimedAny && old.id in claimedExitIds) {
                live.remove(ls) // its strip successor draws the old digit from here on
                continue
            }
            val position = Offset(ls.x.value, ls.y.value)
            motionPipeline.exitBaseline = (ls.paragraphSlice?.baseline ?: ls.layout.firstBaseline) + ls.y.target - ls.cell.top
            val plan = if (old.kind == SegmentKind.NEWLINE) {
                motionPipeline.lineBreakPlan()
            } else {
                motionPipeline.resolve(MorphPhase.EXIT, old, position, ls.cell, position, exitRanks[i], arriving, leaving)
            }
            if (plan.discarded || !plan.handled) {
                live.remove(ls)
                continue
            }
            ls.exiting = true
            ls.entering = false
            if (ls.strip != null && plan.slot) {
                // Carry the visible wheel out as a unit, including its fractional neighbour.
                ls.stripProgress.snapTo(ls.stripProgress.value)
            } else {
                ls.strip = null
                ls.stripProgress.snapTo(0f)
            }
            applyExitPlan(ls, plan, moveSpec, fadeSpec, opts, now)
        }
    }

    /** Keeps [plan] as [pre]'s primary plan, pairing it when its strip claims its advertised, live exit. */
    private fun claimPair(pre: PreselectedEnter, plan: MotionTrackPlan): Boolean {
        pre.plan.copyFrom(plan)
        val claimed = plan.strip?.claimedExitId
        pre.paired = claimed != null && claimed in claimableExitIds &&
            (claimed == pre.advertisedExit || motionPipeline.advertisedAlternative(pre.id, claimed)) &&
            claimedExitIds.add(claimed)
        if (pre.paired) pre.advertisedExit = checkNotNull(claimed)
        else if (claimed != null) pre.plan.strip = null
        return pre.paired
    }

    /**
     * Ranks arriving and leaving segments in reading order into [enterRanks] and [exitRanks], -1 for an
     * excluded one, and their counts into [morphArriving] and [morphLeaving]. Line breaks, paired digits
     * and their claimed exits are excluded, and so is a leaving segment not yet visible (such as a letter
     * still waiting to arrive).
     */
    private fun rankEntersAndExits(enters: List<Segment>, exits: List<Segment>, byId: LongSegmentMap, preselected: Int) {
        if (enterRanks.size < enters.size) enterRanks = IntArray(enters.size)
        var cursor = 0
        for (i in enters.indices) {
            val s = enters[i]
            var paired = false
            if (cursor < preselected && preselectedEnters[cursor].id == s.id) paired = preselectedEnters[cursor++].paired
            enterRanks[i] = if (s.kind == SegmentKind.NEWLINE || paired) -1 else 1
        }
        morphArriving = rankInReadingOrder(enters.size, enterRanks) { enters[it].index }

        if (exitRanks.size < exits.size) exitRanks = IntArray(exits.size)
        val pairedAny = claimedExitIds.isNotEmpty()
        for (i in exits.indices) {
            val s = exits[i]
            val ls = byId[s.id]
            val counted = s.kind != SegmentKind.NEWLINE && ls != null && ls.visibleForExit() &&
                !(pairedAny && s.id in claimedExitIds)
            exitRanks[i] = if (counted) 1 else -1
        }
        morphLeaving = rankInReadingOrder(exits.size, exitRanks) { exits[it].index }
    }

    private fun LiveSegment.visibleForExit(): Boolean {
        if (alpha.value <= INVISIBLE_ALPHA) return false
        val m = motion?.slot ?: return true
        // A delayed arrival still outside its window has not shown any ink yet.
        return !(m.moverY.isDelayed && abs(m.moverY.value) >= m.mask.clear(cell.height, m.baseline) ||
            m.moverX.isDelayed && abs(m.moverX.value) >= cell.width)
    }

    /**
     * Moves a persisting segment onto the new layout's coordinates, keeping its visual position and
     * carrying its velocity. A font may complete in the same pass as a text change, so persisting
     * segments pick up the fresh layout too; otherwise only enters would use the loaded font.
     */
    private fun rebasePersisting(ls: LiveSegment, new: Segment, full: TextLayoutResult, now: Long) {
        ls.segment = new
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
            ls.x.rebase(oldLeft, now)
            ls.y.rebase(oldBaseline - replacement.baseline, now)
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
                ls.x.rebase(-replacement.getLineLeft(0), now)
                ls.y.rebase(slice.baseline - replacement.firstBaseline, now)
                ls.paragraphSlice = null
            } else if (ls.layout.layoutInput.layoutDirection != direction ||
                ls.layout.layoutInput.style.textDirection != textDirection) {
                ls.x.rebase(ls.layout.getLineLeft(0) - replacement.getLineLeft(0), now)
                ls.y.rebase(ls.layout.firstBaseline - replacement.firstBaseline, now)
            }
            ls.layout = replacement
            ls.strip = ls.strip?.map { cachedSegmentLayout(it.layoutInput.text.text, direction) }
        }
    }

    /** Slides a position channel to [t], unless it is still waiting out a delay toward the same place. */
    private fun settleSlide(ch: Channel, t: Float, spec: FloatAnimationSpec, now: Long) {
        if (!((ch.isDelayed || ch.isKeyframed) && abs(ch.target - t) < STILL_PX)) ch.animateTo(t, spec, now, 0L)
    }

    /**
     * Brings a channel left away from [rest] back to it, unless it is still waiting out a delay toward
     * it or runs keyframes, which carry on as upstream's untouched animations do.
     */
    private fun settleToRest(ch: Channel, rest: Float, spec: FloatAnimationSpec, now: Long) {
        if (ch.isKeyframed) return
        if ((ch.value != rest || ch.active) && !(ch.isDelayed && ch.target == rest)) ch.animateTo(rest, spec, now, 0L)
    }

    private fun applyPersistPlan(
        ls: LiveSegment,
        plan: MotionTrackPlan,
        target: Offset,
        cell: Rect,
        flags: Int,
        moveSpec: FloatAnimationSpec,
        fadeSpec: FloatAnimationSpec,
        opts: MorphOptions,
        now: Long,
    ) {
        val slideSpec = if (plan.hasSlide) {
            resolveChannelSpec(plan.slideEase, plan.slideDuration, moveSpec, opts, morphDuration, 0.5f)
        } else moveSpec
        val slideDelay = if (plan.hasSlide) plan.slideDelay.inWholeNanoseconds else 0L

        for (p in 0 until Prop.COUNT) {
            val t = plan.props[p]
            if (Prop.isPosition(p)) {
                val ch = if (p == Prop.OFFSET_X) ls.x else ls.y
                val rest = if (p == Prop.OFFSET_X) target.x else target.y
                val activeFlag = if (p == Prop.OFFSET_X) PERSIST_X_ACTIVE else PERSIST_Y_ACTIVE
                if (t.keyframed) {
                    // The rebase may have stopped the axis, so whether it was moving comes from before it.
                    runKeyframes(ch, t, p, base = rest, startAbs = ch.value, restAbs = rest,
                        firstOverride = if ((flags and activeFlag) != 0) ch.value else Float.NaN, fadeSpec, opts, now)
                } else if (t.has) {
                    // A from() offset moves only an axis that was at rest. A moving axis retargets from
                    // where it is, keeping the velocity the rebase carried over.
                    if ((flags and activeFlag) == 0 && t.value != 0f) ch.offsetBy(t.value)
                    val spec = resolveChannelSpec(t.ease, t.duration, moveSpec, opts, morphDuration, 0.5f)
                    ch.animateTo(rest, spec, now, t.delay.inWholeNanoseconds)
                } else {
                    ch.animateTo(rest, slideSpec, now, slideDelay)
                }
                continue
            }
            val rest = Prop.rest(p)
            if (!t.has) {
                if (ls.motion?.slot != null && (p == Prop.ALPHA || p >= Prop.MOVER_X)) continue
                val ch = ls.channelOrNull(p) ?: continue
                settleToRest(ch, rest, fadeSpec, now)
                continue
            }
            val ch = ls.channel(p)
            if (t.keyframed) {
                runKeyframes(ch, t, p, base = 0f, startAbs = ch.value, restAbs = rest,
                    firstOverride = if (ch.active) ch.value else Float.NaN, fadeSpec, opts, now)
            } else {
                if (!ch.active && ch.value == rest) ch.snapTo(t.value)
                val spec = resolveChannelSpec(t.ease, t.duration, fadeSpec, opts, morphDuration, 0.001f)
                ch.animateTo(rest, spec, now, t.delay.inWholeNanoseconds)
            }
        }
        applyExtendedSetup(ls, plan, target)
        if (plan.clip) ls.clip = cell
    }

    /** Where property [p] starts on enter: [base] plus its offset for positions, its value otherwise. */
    private fun enterStart(t: PropTrack, p: Int, base: Float): Float {
        val v = when {
            !t.has -> Prop.rest(p)
            t.keyframed -> if (t.offsets[0] == 0f) t.values[0] else Prop.rest(p)
            else -> t.value
        }
        return if (Prop.isPosition(p)) base + v else v
    }

    /**
     * Runs [t]'s keyframes on [ch]: positions relative to [base], others as given, a missing first frame
     * at [startAbs] and a missing last one at [restAbs]. [firstOverride] replaces the first frame, so a
     * property still moving starts from where it is. The arrays become the channel's own.
     */
    private fun runKeyframes(
        ch: Channel,
        t: PropTrack,
        p: Int,
        base: Float,
        startAbs: Float,
        restAbs: Float,
        firstOverride: Float,
        fadeSpec: FloatAnimationSpec,
        opts: MorphOptions,
        now: Long,
    ) {
        val n = t.frameCount
        val prepend = t.offsets[0] > 0f
        val append = t.offsets[n - 1] < 1f
        val size = n + (if (prepend) 1 else 0) + (if (append) 1 else 0)
        val offsets = FloatArray(size)
        val values = FloatArray(size)
        var k = 0
        if (prepend) {
            values[0] = startAbs
            k = 1
        }
        val position = Prop.isPosition(p)
        for (i in 0 until n) {
            offsets[k] = t.offsets[i]
            values[k] = if (position) base + t.values[i] else t.values[i]
            k++
        }
        if (append) {
            offsets[k] = 1f
            values[k] = restAbs
        }
        if (!firstOverride.isNaN()) values[0] = firstOverride
        val spec = resolveChannelSpec(t.ease, t.duration, fadeSpec, opts, morphDuration, 0.001f)
        ch.animateKeyframes(offsets, values, spec, now, t.delay.inWholeNanoseconds)
    }

    /** Applies a plan's origin and sizes its caret, creating the segment's extra channels only when needed. */
    private fun applyExtendedSetup(ls: LiveSegment, plan: MotionTrackPlan, target: Offset) {
        if (!plan.needsExtendedMotion && !plan.removeOnFade && !(plan.slot && plan.strip != null)) return
        ls.channel(Prop.CARET) // creates ls.motion
        val m = ls.motion!!
        m.removeOnFade = plan.removeOnFade
        if (plan.slot) {
            val slot = m.ensureSlot()
            slot.mask = if (plan.hardClip) SlotMask.Hard else motionPipeline.mask
            slot.place(ls, target)
            slot.horizontal = slot.moverX.active || slot.moverX.value != 0f
            carryingSlots = true
        }
        // A plan that sets no origin turns about the centre, as its scope's origin said.
        m.originX = if (plan.originSet) plan.origin.pivotFractionX else 0.5f
        m.originY = if (plan.originSet) plan.origin.pivotFractionY else 0.5f
        if (plan.props[Prop.CARET].has) m.caretWidth = CARET_WIDTH_EM * morphEm
    }

    /**
     * Replaces each counted entry of [ranks] (1; excluded entries hold -1) with its reading-order
     * rank among counted entries, by the text offset [offsetOf] gives, and returns how many counted.
     */
    private inline fun rankInReadingOrder(size: Int, ranks: IntArray, crossinline offsetOf: (Int) -> Int): Int {
        if (rankOrder.size < size) rankOrder = IntArray(size)
        val order = rankOrder
        for (i in 0 until size) order[i] = i
        // Insertion sort into the reused buffer: no boxing, and linear when the diff is already in order.
        for (i in 1 until size) {
            val item = order[i]
            val key = offsetOf(item)
            var j = i - 1
            while (j >= 0 && offsetOf(order[j]) > key) {
                order[j + 1] = order[j]
                j--
            }
            order[j + 1] = item
        }
        var rank = 0
        for (k in 0 until size) {
            val i = order[k]
            if (ranks[i] > 0) ranks[i] = rank++
        }
        return rank
    }

    private fun clearMorphScratch() {
        motionPipeline.endMorph()
        anchorDeltas.clear()
        byId.clear()
        if (activeById != null) {
            activeById = null
            for (i in live.indices) live[i].clearFrozenSnapshot()
        }
        candidatePairs.clear()
        candidatePairedExits.clear()
        claimableExitIds.clear()
        claimedExitIds.clear()
        for (i in preselectedEnters.indices) preselectedEnters[i].clear()
        persistLive.clear()
        persistPlaces.clear()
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
        for (p in 0 until Prop.COUNT) {
            val t = plan.props[p]
            if (Prop.isPosition(p)) {
                val ch = if (p == Prop.OFFSET_X) ls.x else ls.y
                val rest = if (p == Prop.OFFSET_X) target.x else target.y
                // A primitive, so the default path's strips box nothing.
                val stripFrom = if (stripTrack == null) Float.NaN else if (p == Prop.OFFSET_X) stripTrack.fromX else stripTrack.fromY
                if (t.keyframed) {
                    runKeyframes(ch, t, p, base = rest, startAbs = ch.value, restAbs = rest, firstOverride = Float.NaN, fadeSpec, opts, now)
                } else if (t.has || !stripFrom.isNaN()) {
                    val spec = resolveChannelSpec(t.ease, t.duration, moveSpec, opts, morphDuration, 0.5f)
                    ch.animateTo(rest, spec, now, t.delay.inWholeNanoseconds)
                }
                continue
            }
            if (!t.has) continue
            val ch = ls.channel(p)
            val rest = Prop.rest(p)
            if (t.keyframed) {
                runKeyframes(ch, t, p, base = 0f, startAbs = ch.value, restAbs = rest, firstOverride = Float.NaN, fadeSpec, opts, now)
            } else {
                val spec = resolveChannelSpec(t.ease, t.duration, fadeSpec, opts, morphDuration, 0.001f)
                ch.animateTo(rest, spec, now, t.delay.inWholeNanoseconds)
            }
        }
        applyExtendedSetup(ls, plan, target)
        stripTrack?.let { applyStripTrack(ls, it, plan, fadeSpec, opts, now) }
    }

    /** Exit tracks run from where the segment is on screen: offsets are relative to its current place. */
    private fun applyExitPlan(
        ls: LiveSegment,
        plan: MotionTrackPlan,
        moveSpec: FloatAnimationSpec,
        fadeSpec: FloatAnimationSpec,
        opts: MorphOptions,
        now: Long,
    ) {
        if (plan.clip) ls.clip = ls.cell
        val rest = Offset(ls.x.target, ls.y.target)
        forEachProp(plan.mask) { p ->
            val t = plan.props[p]
            if (!t.has) return@forEachProp
            val ch = ls.channel(p)
            val position = Prop.isPosition(p)
            val firstOverride = if (ch.active) ch.value else Float.NaN
            if (t.keyframed) {
                val base = if (position) ch.value else 0f
                val rest = if (position) ch.value else Prop.rest(p)
                runKeyframes(ch, t, p, base, startAbs = ch.value, restAbs = rest, firstOverride, fadeSpec, opts, now)
            } else if (position) {
                val spec = resolveChannelSpec(t.ease, t.duration, moveSpec, opts, morphDuration, 0.5f)
                ch.animateTo(ch.value + t.value, spec, now, t.delay.inWholeNanoseconds)
            } else {
                val spec = resolveChannelSpec(t.ease, t.duration, fadeSpec, opts, morphDuration, 0.001f)
                ch.animateTo(t.value, spec, now, t.delay.inWholeNanoseconds)
            }
        }
        applyExtendedSetup(ls, plan, rest)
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
        val spec = resolveChannelSpec(plan.stripEase, plan.stripDuration, fadeSpec, opts, morphDuration, 0.001f)
        ls.stripProgress.animateTo((layouts.size - 1).toFloat(), spec, now, plan.stripDelay.inWholeNanoseconds)
    }

    /** One em of [full]'s text in pixels, for hooks' em lengths. */
    private fun emPx(full: TextLayoutResult): Float = with(full.layoutInput.density) {
        val size = full.layoutInput.style.fontSize
        when {
            size.isSp -> size.toPx()
            size.isEm -> size.value * DEFAULT_FONT_SIZE.toPx()
            else -> DEFAULT_FONT_SIZE.toPx()
        }
    }

    private fun finishGeneration(cancelled: Boolean, immediate: Boolean = false) {
        if (!cancelled) carryingSlots = false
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

    /** Odometer strip of layouts from [from] to [to] in [roll] direction, without an intermediate glyph list. */
    private fun digitStrip(from: String, to: String, roll: Int): List<TextLayoutResult> {
        val a = Character.getNumericValue(from[0]).coerceIn(0, 9)
        val b = Character.getNumericValue(to[0]).coerceIn(0, 9)
        val zero = to[0] - b
        val steps = if (roll > 0) (b - a + 10) % 10 else (a - b + 10) % 10
        val dir = if (useBidiSelectionBounds) LayoutDirection.Ltr else lastKey?.direction ?: LayoutDirection.Ltr
        val out = ArrayList<TextLayoutResult>(steps + 1)
        for (k in 0..steps) {
            val d = if (roll > 0) (a + k) % 10 else (a - k + 10) % 10
            out.add(cachedSegmentLayout((zero + d).toString(), dir))
        }
        return out
    }

    private fun rollKey(group: Int, place: Int): Long = (group.toLong() shl 32) or (place.toLong() and 0xFFFFFFFFL)

    /**
     * Open-addressed map from segment id to [LiveSegment], reused across morphs with no boxing.
     * Segment ids count up from 0 ([nextId]), so `Long.MIN_VALUE` is free to mark an empty slot.
     */
    private class LongSegmentMap {
        private var keys = LongArray(16) { EMPTY }
        private var values = arrayOfNulls<LiveSegment>(16)
        private var size = 0

        operator fun get(id: Long): LiveSegment? {
            val k = keys
            val mask = k.size - 1
            var slot = mix(id) and mask
            while (true) {
                val cur = k[slot]
                if (cur == id) return values[slot]
                if (cur == EMPTY) return null
                slot = (slot + 1) and mask
            }
        }

        operator fun set(id: Long, value: LiveSegment) {
            if ((size + 1) * 2 > keys.size) grow()
            val k = keys
            val mask = k.size - 1
            var slot = mix(id) and mask
            while (true) {
                val cur = k[slot]
                if (cur == EMPTY) {
                    k[slot] = id
                    values[slot] = value
                    size++
                    return
                }
                if (cur == id) {
                    values[slot] = value
                    return
                }
                slot = (slot + 1) and mask
            }
        }

        fun clear() {
            if (size == 0) return
            keys.fill(EMPTY)
            values.fill(null)
            size = 0
        }

        private fun grow() {
            val oldKeys = keys
            val oldValues = values
            val newCap = oldKeys.size * 2
            val newKeys = LongArray(newCap) { EMPTY }
            val newValues = arrayOfNulls<LiveSegment>(newCap)
            val mask = newCap - 1
            for (i in oldKeys.indices) {
                val id = oldKeys[i]
                if (id == EMPTY) continue
                var slot = mix(id) and mask
                while (newKeys[slot] != EMPTY) slot = (slot + 1) and mask
                newKeys[slot] = id
                newValues[slot] = oldValues[i]
            }
            keys = newKeys
            values = newValues
        }

        private fun mix(x: Long): Int {
            val h = x * -7046029254386353131L
            return (h xor (h ushr 32)).toInt()
        }

        private companion object {
            const val EMPTY = Long.MIN_VALUE
        }
    }

    /** An enter hook resolved in the pairing step, pooled across morphs. */
    private class PreselectedEnter {
        var id = 0L
        /** Its place in the diff's enter list. */
        var enterIndex = 0
        var advertisedExit = 0L
        /** The list position of the public hook still to run for it, or -1 once its primary plan is known. */
        var publicFrom = -1
        /** True when the hook installed a strip that claims an exiting segment. */
        var paired = false
        var placed: Pair<Offset, Rect>? = null
        val plan = MotionTrackPlan()

        fun clear() {
            placed = null
            paired = false
            publicFrom = -1
            plan.reset()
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
