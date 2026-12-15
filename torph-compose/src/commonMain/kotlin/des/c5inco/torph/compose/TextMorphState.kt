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
import androidx.compose.ui.graphics.TransformOrigin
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
import des.c5inco.torph.core.ClaimContext
import des.c5inco.torph.core.DiffResult
import des.c5inco.torph.core.MorphCutter
import des.c5inco.torph.core.MorphDiffResult
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.Segment
import des.c5inco.torph.core.SegmentContext
import des.c5inco.torph.core.SegmentKind
import des.c5inco.torph.core.SegmentOptions
import des.c5inco.torph.core.Segmentation
import des.c5inco.torph.core.Segmenter
import des.c5inco.torph.core.TweenContext
import des.c5inco.torph.core.TweenFrame
import des.c5inco.torph.core.diffMorph
import des.c5inco.torph.core.diffSegments
import des.c5inco.torph.core.segmentMorph
import des.c5inco.torph.core.segmentText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.text.Bidi
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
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

    // Margins the drawing layer keeps around the node while a morph runs; zero once it settles.
    internal var inkLeft = 0
        private set
    internal var inkTop = 0
        private set
    internal var inkRight = 0
        private set
    internal var inkBottom = 0
        private set
    private var inkWidth = 0
    private var inkHeight = 0

    /**
     * Grows the layer's margins to the largest size this morph has had, plus [em] * 3 of bleed,
     * on both horizontal and vertical sides so leaving ink survives regardless of alignment or
     * direction, bounded to a representable `Constraints.fixed` pair that preserves [size].
     */
    internal fun updateInkBleed(size: IntSize, em: Float, @Suppress("UNUSED_PARAMETER") direction: LayoutDirection) {
        if (!isAnimating) {
            inkWidth = size.width; inkHeight = size.height
            inkLeft = 0; inkTop = 0; inkRight = 0; inkBottom = 0
            return
        }
        inkWidth = maxOf(inkWidth, size.width)
        inkHeight = maxOf(inkHeight, size.height)
        val bleed = kotlin.math.ceil(em.coerceIn(0f, 10_000f) * 3f).toInt()
        val wantX = bleed + (inkWidth - size.width).coerceAtLeast(0)
        val wantY = bleed + (inkHeight - size.height).coerceAtLeast(0)
        val wantW = size.width.toLong() + wantX.toLong() * 2L
        val wantH = size.height.toLong() + wantY.toLong() * 2L
        // Compose packs fixed Constraints into four width×height bit budgets (18×13, 16×15, 15×16, 13×18).
        var bestCapW = size.width
        var bestCapH = size.height
        var bestTrim = Long.MAX_VALUE
        for (i in 0..3) {
            val capW = when (i) { 0 -> 262_142; 1 -> 65_534; 2 -> 32_766; else -> 8_190 }
            val capH = when (i) { 0 -> 8_190; 1 -> 32_766; 2 -> 65_534; else -> 262_142 }
            if (size.width > capW || size.height > capH) continue
            val trim = (wantW - minOf(wantW, capW.toLong())) + (wantH - minOf(wantH, capH.toLong()))
            if (trim < bestTrim) {
                bestTrim = trim
                bestCapW = capW
                bestCapH = capH
            }
        }
        val availX = (bestCapW - size.width).coerceAtLeast(0)
        val availY = (bestCapH - size.height).coerceAtLeast(0)
        inkLeft = minOf(wantX, availX / 2)
        inkRight = minOf(wantX, availX - inkLeft)
        inkTop = minOf(wantY, availY / 2)
        inkBottom = minOf(wantY, availY - inkTop)
    }

    /** Current segments of [text] with resolved ids; the `old` side of the next diff. */
    public var segments: List<Segment> = emptyList()
        private set

    /** Most recent full-string layout, or null before the first measure. */
    public var layoutResult: TextLayoutResult? = null
        private set

    /** Number of logical displayed segments, including ones still exiting. */
    public val liveCount: Int get() = if (deferredLayout != null) segments.size else live.size

    private val preparedLive = ArrayList<LiveSegment>()
    internal val splitInk = ArrayList<SplitInk>()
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
    private class Sequence(val goal: LayoutKey, val frames: List<TweenFrame>) {
        var start = Channel.UNSET
        var next = 0
    }
    private var sequence: Sequence? = null
    private var passing = false
    private var hold: LingerLayout? = null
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
    private val motionPipeline = MotionPipeline(::slotMask)
    internal val slotMasks = SlotMaskCache()
    private var carryingSlots = false
    private val byId = LongSegmentMap()
    private val byMorphId = HashMap<String, LiveSegment>()
    private var activeByMorphId: HashMap<String, LiveSegment>? = null
    private val snapshotLookup: (String) -> SegmentSnapshot? = { id ->
        activeByMorphId?.get(id)?.takeIf { it.hasFrozenSnapshot }?.toSegmentSnapshot()
    }
    /** Current segments on the plugin path (`diffMorph`); the `old` side of the next plugin diff. */
    private var morphSegments: List<MorphSegment> = emptyList()
    /** Last laid-out text (equals [MorphDiffResult.text] on the plugin path, else raw [text]). */
    private var lastLaidOutText: String = ""
    /** True when the last layout ran on the plugin (`diffMorph`) path. */
    private var onPluginPath: Boolean = false
    // Per-morph scratch, cleared after each morph so nothing outlives it.
    private val rollExits = HashMap<Long, Segment>()
    private val claimedExitIds = HashSet<Long>()
    /** Per persist entry: its live segment (null when it was not live), new place, and pre-rebase active strip. */
    private val persistLive = ArrayList<LiveSegment?>()
    private val persistPlaces = ArrayList<Pair<Offset, Rect>?>()
    private val persistStrips = ArrayList<StripSnapshot?>()
    private var persistFlags = IntArray(0)
    private var persistRanks = IntArray(0)
    private var enterRanks = IntArray(0)
    private var exitRanks = IntArray(0)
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
        val plugins: List<MorphPlugin>?,
    )

    // region layout pass

    /**
     * Pure read-only intrinsic measurements for Compose `IntrinsicSize.Min`/`Max` queries.
     * Never mutates [lastKey], [frameTick], or live animation state so intrinsic probes neither
     * cancel an in-flight morph nor bounce layout constraints across passes.
     */
    internal fun measureIntrinsicWidth(min: Boolean, direction: LayoutDirection): Int {
        val currentText = text
        val currentStyle = style
        val opts = options
        val activePlugins = pluginsOverride ?: opts.motionPlugins
        val prev = lastKey
        val existing = layoutResult
        if (existing != null && prev != null &&
            prev.text == currentText && prev.style == currentStyle &&
            prev.direction == direction && prev.plugins == activePlugins &&
            !existing.multiParagraph.intrinsics.hasStaleResolvedFonts
        ) {
            val intrinsics = existing.multiParagraph.intrinsics
            return ceil(if (min) intrinsics.minIntrinsicWidth else intrinsics.maxIntrinsicWidth).toInt().coerceAtLeast(0)
        }
        val display = if (prev != null && prev.text == currentText && prev.plugins == activePlugins) lastLaidOutText else currentText
        val measured = textMeasurer.measure(
            text = AnnotatedString(display),
            style = currentStyle,
            constraints = Constraints(),
            layoutDirection = direction,
        )
        val intrinsics = measured.multiParagraph.intrinsics
        return ceil(if (min) intrinsics.minIntrinsicWidth else intrinsics.maxIntrinsicWidth).toInt().coerceAtLeast(0)
    }

    internal fun measureIntrinsicHeight(maxWidth: Int, direction: LayoutDirection): Int {
        val currentText = text
        val currentStyle = style
        val opts = options
        val boundWidth = if (maxWidth == Constraints.Infinity || maxWidth < 0) Constraints.Infinity else maxWidth
        val activePlugins = pluginsOverride ?: opts.motionPlugins
        val prev = lastKey
        val existing = layoutResult
        if (existing != null && prev != null &&
            prev.text == currentText && prev.style == currentStyle &&
            prev.direction == direction && prev.plugins == activePlugins &&
            !existing.multiParagraph.intrinsics.hasStaleResolvedFonts &&
            (prev.maxWidth == boundWidth || (boundWidth == Constraints.Infinity && existing.lineCount <= 1))
        ) {
            return existing.size.height.coerceAtLeast(0)
        }
        val display = if (prev != null && prev.text == currentText && prev.plugins == activePlugins) lastLaidOutText else currentText
        val measured = textMeasurer.measure(
            text = AnnotatedString(display),
            style = currentStyle,
            constraints = Constraints(maxWidth = boundWidth),
            layoutDirection = direction,
        )
        return measured.size.height.coerceAtLeast(0)
    }

    /** Called from the layout modifier. Applies pending text changes and returns the size to occupy. */
    internal fun measure(constraints: Constraints, direction: LayoutDirection): IntSize {
        val opts = options
        // Plugins switched off, however the options were set: let go of their hooks, even with no
        // text change or a snapped one. One field check while nothing is held.
        if (motionPipeline.holdsPlugins && opts.motionPlugins == null && pluginsOverride == null) motionPipeline.releasePlugins()
        val maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else Constraints.Infinity
        val key = LayoutKey(
            text, style, maxWidth, direction, opts.segmentation, opts.segmentsNumbers, opts.letters, opts.locale, opts.maxSegments,
            pluginsOverride ?: opts.motionPlugins,
        )
        val prev = lastKey
        // Keep an in-flight morph's frozen layouts until it settles when only fonts change.
        // Reading isAnimating here subscribes layout to completion, so the refresh is not lost.
        val refreshFonts = layoutResult?.multiParagraph?.intrinsics?.hasStaleResolvedFonts == true && !isAnimating
        val pending = sequence
        val onlyUnwrappedWidthChanged = prev != null && pending == null && !refreshFonts &&
            key.copy(maxWidth = prev.maxWidth) == prev &&
            layoutResult?.let {
                it.lineCount <= 1 && ceil(it.multiParagraph.maxIntrinsicWidth).toInt() <= minOf(prev.maxWidth, key.maxWidth)
            } == true
        if ((!onlyUnwrappedWidthChanged && key != (pending?.goal ?: prev)) || (pending != null && opts.snap) || refreshFonts || (deferredLayout != null && opts.debug)) {
            val frames = if (prev != null && prev.text != key.text && !opts.snap && key.plugins != null) {
                val context = TweenContext(opts.duration.inWholeMilliseconds)
                try {
                    key.plugins.firstNotNullOfOrNull { it.tween(prev.text, key.text, context) }
                } catch (failure: Exception) {
                    recoverInk(key)
                    throw failure
                }
            } else null
            sequence = null
            // Accepting the current frame keeps its temporary positions and their collapse targets.
            if (key != prev || opts.snap) {
                hold?.interrupt(lastFrameNanos, (opts.duration * 0.3).inWholeNanoseconds)
                hold = null
            }
            if (!frames.isNullOrEmpty() && frames.last().value == key.text && frames.first().atMs >= 0 &&
                frames.indices.all { it == 0 || frames[it - 1].atMs <= frames[it].atMs }) {
                sequence = Sequence(key, frames)
                beginGeneration()
            } else if (pending != null && key == prev) {
                if (!opts.snap) beginGeneration() else {
                    val full = checkNotNull(layoutResult)
                    snapToLayout(full, Size(full.size.width.toFloat(), full.size.height.toFloat()), false)
                }
            } else {
                lastKey = key
                morphTrace(if (prev == null) "Morph:firstApply" else "Morph:apply") { apply(key, opts, prev) }
            }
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
        val plugins = key.plugins
        // Changing cutters can change the rendered text even when the raw input stays the same.
        val textChanged = prev == null || key.text != prev.text || key.plugins != prev.plugins
        val deferred = deferredLayout
        val allowFragments = prev == null || deferred != null || useParagraphFragments
        val fullHandoff = deferred ?: if (useParagraphFragments && !isAnimating) layoutResult else null
        if (deferred != null) {
            deferredLayout = null
            if (prev != null && textChanged && !opts.snap) {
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
        val segmentationChanged = prev != null && (
            key.segmentation != prev.segmentation || key.numbers != prev.numbers || key.letters != prev.letters ||
                key.locale != prev.locale || key.maxSegments != prev.maxSegments
            )

        if (plugins != null) {
            applyWithPlugins(
                key, opts, prev, plugins, deferred, allowFragments, fullHandoff,
                textChanged, segmentationChanged, diag, applyStart, mark,
            )
            return
        }

        // Only a handoff needs legacy place metadata. A rolling digit that leaves without
        // a successor still needs its outer clip around the moving slot.
        if (onPluginPath && textChanged && opts.numbers) {
            val legacy = segmentText(lastLaidOutText, opts.locale, segmenter).associateBy { it.index }
            val moving = preparedLive.filter { !it.exiting && (it.entering || it.strip != null) }.associateBy { it.id }
            segments = segments.map { s ->
                val part = legacy[s.index]
                if (part == null || part.text != s.text || part.group == null) s else {
                    val active = moving[s.id]
                    val roll = if (active == null || part.kind != SegmentKind.DIGIT) 0 else active.stripRoll.takeIf { it != 0 } ?: 1
                    part.copy(id = s.id, roll = roll)
                }
            }
        }
        onPluginPath = false
        morphSegments = emptyList()
        lastLaidOutText = key.text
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

        var diff: DiffResult? = null
        if (textChanged || segmentationChanged) {
            val segOptions = SegmentOptions(opts.segmentation, key.numbers, opts.cursorIndex, opts.maxSegments)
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

        if (diff == null || !textChanged || prev == null || opts.snap ||
            (prev.text == key.text && diff.isEmpty && !isAnimating)) {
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

        startMorph(diff, full, newSize, opts, fullHandoff)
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

    /**
     * Plugin path (`plugins != null`): runs `diffMorph` before measuring so a transforming `whole()`
     * cut's [MorphDiffResult.text] is laid out, skips diffing when input text and segmentation are
     * unchanged, and enforces [MorphOptions.maxSegments].
     */
    private fun applyWithPlugins(
        key: LayoutKey,
        opts: MorphOptions,
        prev: LayoutKey?,
        plugins: List<MorphPlugin>,
        deferred: TextLayoutResult?,
        allowFragments: Boolean,
        fullHandoff: TextLayoutResult?,
        textChanged: Boolean,
        segmentationChanged: Boolean,
        diag: Boolean,
        applyStart: Long,
        initialMark: Long,
    ) {
        var mark = initialMark
        var morphDiff: MorphDiffResult? = null
        var previousMorphSegments: List<MorphSegment> = morphSegments
        var bridgeByMorphId: HashMap<String, Segment>? = null

        if (textChanged || segmentationChanged) {
            if (!onPluginPath && segments.isNotEmpty()) {
                // Switching from the classic renderer path: bridge live legacy segments so
                // persisting text keeps its LiveSegment and running tracks.
                previousMorphSegments = segments.map { s ->
                    MorphSegment(
                        id = "\u0000legacy\u0000${s.id}",
                        text = s.text,
                        index = s.index,
                        kind = s.kind.toMorphKindOrNull(),
                    )
                }
            }
            val result = try {
                val cut = morphTrace("Morph:diff") {
                    val old = if (textChanged) previousMorphSegments else emptyList()
                    runMorphDiff(old, key.text, opts, plugins, recut = prev?.plugins != plugins)
                }
                motionPipeline.install(plugins)
                cut
            } catch (failure: Throwable) {
                // A failed cutter or hook getter has not committed any new segments.
                lastKey = prev
                deferredLayout = deferred
                if (deferred != null) preparedLive.clear()
                throw failure
            }
            if (!onPluginPath && previousMorphSegments.isNotEmpty()) {
                val byLongId = segments.indices.associate { segments[it].id to previousMorphSegments[it] }
                for (ls in preparedLive) if (!ls.exiting) {
                    ls.morphSegment = byLongId[ls.id]
                    ls.motionKind = ls.morphSegment?.kind
                }
            }
            if (diag) { val n = System.nanoTime(); timings.diff = n - mark; mark = n }
            morphDiff = result
            morphSegments = result.segments
            lastLaidOutText = result.text
            onPluginPath = true

            // Keep legacy `segments` in sync (reusing existing Long ids for persisting segments so
            // fragmentSlices and switching back to `plugins == null` keep the same LiveSegments).
            val existingLongIds = HashMap<String, Long>(preparedLive.size * 2)
            for (i in preparedLive.indices) {
                val ls = preparedLive[i]
                if (!ls.exiting) {
                    ls.morphSegment?.let { existingLongIds[it.id] = ls.id }
                }
            }
            val map = HashMap<String, Segment>(result.segments.size * 2)
            val newSegments = ArrayList<Segment>(result.segments.size)
            for (ms in result.segments) {
                val id = existingLongIds[ms.id] ?: nextId++
                val seg = Segment(id, ms.text, ms.index, ms.toLegacySegmentKind())
                map[ms.id] = seg
                newSegments.add(seg)
            }
            segments = newSegments
            bridgeByMorphId = map
            if (prev != null && prev.plugins != plugins && prev.text == key.text && result.isEmpty &&
                !isAnimating && !opts.snap && prev.style == key.style && prev.maxWidth == key.maxWidth &&
                prev.direction == key.direction && prev.locale == key.locale) {
                // A kind-only change needs neither a new layout nor a new animation generation.
                val updated = result.segments.associateBy { it.id }
                for (ls in preparedLive) {
                    val id = checkNotNull(ls.morphSegment).id
                    ls.segment = map.getValue(id)
                    ls.morphSegment = updated.getValue(id)
                    ls.motionKind = motionPipeline.initialMotionKind(ls.morphSegment?.kind)
                }
                deferredLayout = deferred
                return
            }
        }

        val layoutText = if (onPluginPath) lastLaidOutText else key.text
        val full = morphTrace("Morph:fullMeasure") {
            textMeasurer.measure(
                text = AnnotatedString(layoutText),
                style = key.style,
                softWrap = true,
                layoutDirection = key.direction,
                constraints = if (key.maxWidth == Constraints.Infinity) Constraints() else Constraints(maxWidth = key.maxWidth),
            )
        }
        if (diag) { val n = System.nanoTime(); timings.measureText = n - mark; mark = n }
        layoutResult = full
        if (cacheStyle != key.style || cacheDirection != key.direction ||
            layoutCache.size + (bidiLtrLayoutCache?.size ?: 0) + (bidiRtlLayoutCache?.size ?: 0) > MAX_CACHED_LAYOUTS) {
            layoutCache.clear()
            bidiLtrLayoutCache?.clear()
            bidiRtlLayoutCache?.clear()
            cacheStyle = key.style
            cacheDirection = key.direction
        }
        val newSize = Size(full.size.width.toFloat(), full.size.height.toFloat())

        val eligible = canDeferPreparation(full)
        useParagraphFragments = allowFragments && deferInitialPreparation && eligible && !opts.debug
        if (!useParagraphFragments) {
            fragmentLayout = null
            fragmentSegments = null
            fragmentSlices.clear()
        }

        if (morphDiff == null || !textChanged || prev == null || opts.snap ||
            (prev.text == key.text && morphDiff.isEmpty && !isAnimating)) {
            morphTrace("Morph:prepareSnap") {
                if ((prev == null || deferred != null) && deferInitialPreparation && eligible && !opts.debug) {
                    finishGeneration(cancelled = true)
                    live.clear()
                    deferredLayout = full
                    width.snapTo(newSize.width)
                    height.snapTo(newSize.height)
                    frameTick.intValue++
                    if (textChanged && prev != null && morphDiff?.isEmpty == false) {
                        scope.launch { onAnimationStart?.invoke(); onAnimationComplete?.invoke() }
                    }
                } else {
                    snapToLayout(full, newSize, notify = textChanged && prev != null && morphDiff?.isEmpty == false)
                }
            }
            if (diag) timings.log(
                totalNs = System.nanoTime() - applyStart,
                chars = layoutText.length, segments = segments.size,
                persist = morphDiff?.persist?.size ?: 0, enter = morphDiff?.enter?.size ?: 0,
                exit = morphDiff?.exit?.size ?: 0, phase = if (prev == null) "initial" else "snap",
            )
            return
        }

        startPluginMorph(
            morphDiff, previousMorphSegments, bridgeByMorphId!!, plugins, prev.plugins != plugins,
            full, newSize, opts, fullHandoff, fromText = prev.text, toText = key.text,
        )
        if (diag) {
            val n = System.nanoTime()
            timings.animation = (n - mark) - timings.place - timings.segmentLayout
            timings.log(
                totalNs = n - applyStart,
                chars = layoutText.length,
                segments = morphDiff.segments.size,
                persist = morphDiff.persist.size,
                enter = morphDiff.enter.size,
                exit = morphDiff.exit.size,
            )
        }
    }

    /** Runs `diffMorph` respecting [MorphOptions.segmentation] and [MorphOptions.maxSegments]. */
    private fun runMorphDiff(
        old: List<MorphSegment>,
        newText: String,
        opts: MorphOptions,
        plugins: List<MorphPlugin>,
        recut: Boolean,
    ): MorphDiffResult {
        val cuts = if (segmenter is IcuSegmenter) segmenter.pluginCuts else segmenter
        val segMode = opts.segmentation
        val maxSegs = opts.maxSegments
        fun cut(cutters: List<MorphCutter>): MorphDiffResult {
            // Bound a single claim even when the prose alone exceeds the paragraph budget.
            val bounded = if (maxSegs <= 0 || newText.length <= maxSegs) cutters else cutters.map { cutter ->
                object : MorphCutter by cutter {
                    override fun segment(word: String, context: SegmentContext): List<MorphSegment>? {
                        val parts = cutter.segment(word, context) ?: return null
                        return if (parts.size > maxSegs) WholeWordFallbackCutter.segment(word, context) else parts
                    }
                }
            }
            return diffMorph(old, newText, opts.locale, cuts, bounded, opts.cursorIndex, recut)
        }
        if (segMode == Segmentation.WORD) {
            return capWords(old, cut(wordCapCutters(plugins, newText, opts)), opts)
        }
        val baseCutters: List<MorphCutter> = when {
            segMode == Segmentation.GRAPHEME && plugins.none { it.letters } -> plugins + LettersFallbackCutter
            segMode == Segmentation.AUTO && newText.any { it in '\u2066'..'\u2069' } && plugins.none { it.letters } ->
                plugins + IsolateCutter
            else -> plugins
        }
        // Fast pre-check for `letters = true` on long plain strings so we skip building an oversized
        // per-grapheme diff only to throw it away.
        if (maxSegs > 0 && newText.length > maxSegs && baseCutters.any { it.letters }) {
            val ascii = newText.all { it.code < 0x80 }
            val overCap = ascii || segmenter.graphemes(newText, opts.locale).size > maxSegs
            if (overCap) {
                return capWords(old, cut(wordCapCutters(plugins, newText, opts)), opts)
            }
        }
        return capWords(old, cut(baseCutters), opts)
    }

    private fun capWords(old: List<MorphSegment>, result: MorphDiffResult, opts: MorphOptions): MorphDiffResult {
        if (opts.maxSegments <= 0 || result.segments.size <= opts.maxSegments) return result
        // If even one box per word plus separators exceeds the budget, dropping claims
        // cannot bring the paragraph under the cap. Keep its figures working.
        var minimum = 0
        var inWord = false
        for (part in result.segments) {
            val separator = part.isNewline || part.text == " " || part.text == "\u00a0"
            if (separator || !inWord) minimum++
            if (minimum > opts.maxSegments) return result
            inWord = !separator
        }
        // Cut the rendered text, never re-run a transforming whole() hook.
        if (old.isEmpty()) {
            val words = segmentMorph(result.text, opts.locale, segmenter, listOf(WholeWordFallbackCutter))
            return if (words.size < result.segments.size) result.copy(enter = words, segments = words) else result
        }
        val fallback = diffMorph(old, result.text, opts.locale, segmenter, listOf(WholeWordFallbackCutter), opts.cursorIndex, recut = true)
        return if (fallback.segments.size < result.segments.size) fallback else result
    }

    private fun wordCapCutters(plugins: List<MorphPlugin>, value: String, opts: MorphOptions): List<MorphCutter> {
        // The catch-all claims every plain word. Only real claims count for the single-word caret.
        val cursor = opts.cursorIndex
        val claimed by lazy(LazyThreadSafetyMode.NONE) {
            val ctx = ClaimContext(opts.locale)
            segmentMorph(value, opts.locale, segmenter, listOf(WholeWordFallbackCutter)).singleOrNull { part ->
                !part.isNewline && part.text != " " && part.text != "\u00a0" && plugins.any { it.claim(part.text, ctx) }
            }
        }
        return plugins.map { plugin ->
            if (cursor == null && !plugin.letters) plugin else object : MorphCutter by plugin {
                override val letters = false
                override fun segment(word: String, context: SegmentContext): List<MorphSegment>? {
                    if (cursor == null || context.cursor != null) return plugin.segment(word, context)
                    val part = claimed
                    if (part == null || part.text != word || cursor !in part.index..part.end) return plugin.segment(word, context)
                    val local = SegmentContext(context.locale, context.previous, cursor - part.index, context::split, context::id)
                    return plugin.segment(word, local)
                }
            }
        } + WholeWordFallbackCutter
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
        if (onPluginPath) bindPluginSegments()
    }

    private fun bindPluginSegments() {
        for (i in morphSegments.indices) {
            preparedLive[i].morphSegment = morphSegments[i]
            preparedLive[i].motionKind = motionPipeline.initialMotionKind(morphSegments[i].kind)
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
                // Isolate controls may share a direction with digits at a different embedding
                // level. Their bounding box can span unrelated ink between the two runs.
                val singleRun = (s.index until s.end).all {
                    full.getBidiRunDirection(it) == direction && full.layoutInput.text[it] !in '\u2066'..'\u2069'
                }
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
        splitInk.clear()
        finishGeneration(cancelled = true)
        handoffSource = null
        handoffProgress.snapTo(1f)
        live.clear()
        for (s in segments) {
            val (target, cell) = place(s, full)
            live.add(makeLiveSegment(s, segmentLayout(s), cell, target))
        }
        if (onPluginPath) bindPluginSegments()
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

        try {
            val wheels = if (carryingSlots) live.filter { !it.exiting && it.strip is WheelStrip }
                .map { Triple(it, it.strip, it.stripProgress.value) } else null
            morphDefault(diff, full, map, moveSpec, fadeSpec, opts, now)
            for (id in claimedExitIds) map[id]?.let { it.split?.children?.remove(it) }
            wheels?.forEach { (ls, strip, progress) ->
                if (ls.exiting) {
                    ls.strip = strip
                    ls.stripProgress.snapTo(progress)
                }
            }
            if (!wheels.isNullOrEmpty() && claimedExitIds.isNotEmpty()) {
                for (next in live) {
                    if (!next.entering || next.strip == null || next.strip is WheelStrip) continue
                    val digit = next.segment
                    val key = rollKey(digit.group ?: continue, digit.place ?: continue)
                    val old = map[rollExits[key]?.id ?: continue] ?: continue
                    val wheel = old.strip as? WheelStrip ?: continue
                    val sign = if (old.stripRoll == next.stripRoll) 1 else -1
                    val pos = old.stripProgress.value
                    val row = if (sign == 1) kotlin.math.floor(pos).toInt() else kotlin.math.ceil(pos).toInt()
                    val fraction = (pos - row) * sign
                    val first = wheel.row(row).layoutInput.text.text
                    val rows = digitSequence(first, digit.text, next.stripRoll, first == digit.text && fraction > 0f)
                    next.strip = wheelStrip(rows, next.stripRoll, fraction, old)
                    next.stripProgress.snapTo(fraction, sign * old.stripProgress.velocityAt(now))
                    next.stripProgress.animateTo(rows.lastIndex.toFloat(), fadeSpec, now)
                    next.motion = old.motion
                    val target = Offset(next.x.target, next.y.target)
                    next.x.snapTo(old.x.value); next.y.snapTo(old.y.value)
                    next.x.animateTo(target.x, moveSpec, now); next.y.animateTo(target.y, moveSpec, now)
                }
            }
            if (carryingSlots) {
                carryingSlots = false
                for (ls in live) {
                    val slot = ls.motion?.slot ?: continue
                    if (ls.exiting) continue
                    slot.place(ls, Offset(ls.x.target, ls.y.target))
                    slot.mask = slotMask(ls.layout, slot.ink)
                    carryingSlots = true
                }
            }
        } catch (t: Throwable) {
            snapToLayout(full, newSize, notify = false)
            throw t
        } finally {
            map.clear()
            if (rollExits.isNotEmpty()) rollExits.clear()
            if (claimedExitIds.isNotEmpty()) claimedExitIds.clear()
        }

        finishStartMorph(full, newSize, opts, fullHandoff, moveSpec, now, hasPlugins = false)
    }

    private fun startPluginMorph(
        diff: MorphDiffResult,
        previousMorphSegments: List<MorphSegment>,
        bridgeByMorphId: Map<String, Segment>,
        plugins: List<MorphPlugin>,
        pluginsChanged: Boolean,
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
        val map = byMorphId
        map.clear()
        for (i in live.indices) {
            val ls = live[i]
            if (!ls.exiting) {
                val id = ls.morphSegment?.id
                if (id != null) map[id] = ls
            }
        }

        try {
            val density = full.layoutInput.density
            morphEm = emPx(full)
            // As upstream's resolveEase, hooks time themselves on a spring's settle time.
            val ease = opts.ease
            morphDuration = if (ease is MorphEase.Spring) ease.settleDuration else opts.duration
            motionPipeline.beginMorph(
                plugins,
                MorphPrepareContext(fromText, toText, diff, morphDuration, opts.ease, full.layoutInput.style.color, morphEm),
                em = morphEm,
                density = density,
                anchors = anchorDeltas,
                listChanged = pluginsChanged,
            )
            motionPipeline.slotLayout = full
            if (diff.splits.isNotEmpty()) {
                applySplits(diff.splits, map)
            }
            // Internal test overrides (pluginsOverride) may call the internal snapshot() helper.
            if (pluginsOverride != null) {
                for (i in live.indices) {
                    val ls = live[i]
                    if (!ls.exiting) ls.captureFrozenSnapshot(now)
                }
                activeByMorphId = map
                motionPipeline.setSnapshotLookup(snapshotLookup)
            }
            morphSegments(diff, previousMorphSegments, bridgeByMorphId, full, map, moveSpec, fadeSpec, opts, now)
            if (diff.exit.isNotEmpty()) {
                val linger = plugins.maxOfOrNull { it.linger } ?: 0f
                if (linger > 0 && linger.isFinite()) {
                    hold = LingerLayout((morphDuration * linger.toDouble()).inWholeNanoseconds, moveSpec, newSize, opts.sizeMode)
                    hold!!.open(diff, previousMorphSegments, live, textMeasurer, full, now)
                }
            }
        } catch (t: Throwable) {
            snapToLayout(full, newSize, notify = false)
            throw t
        } finally {
            clearMorphScratch()
        }

        finishStartMorph(full, hold?.size ?: newSize, opts, fullHandoff, moveSpec, now, hasPlugins = true)
    }

    private fun finishStartMorph(
        full: TextLayoutResult,
        newSize: Size,
        opts: MorphOptions,
        fullHandoff: TextLayoutResult?,
        moveSpec: FloatAnimationSpec,
        now: Long,
        hasPlugins: Boolean,
    ) {
        // Inner groups decide first, so an outer group can follow a surviving nested word.
        for (i in splitInk.lastIndex downTo 0) {
            val ink = splitInk[i]
            if (ink.reanchor()) continue
            // Once split ink has been presented with nonzero child weight, keep the composed
            // handoff alive with a frozen parent so discarded children never jump back into view.
            if (ink.progress.value > 0f && (ink.children.isNotEmpty() || ink.nested.isNotEmpty())) continue
            splitInk.removeAt(i)
            val word = ink.parent
            word.split?.nested?.remove(ink)
            // All discarded means no exit. Otherwise leave once on the first piece's exit tracks.
            val exit = ink.children.firstOrNull() ?: continue
            live.removeAll(ink.children)
            word.exiting = true
            word.entering = false
            word.x.copyFrom(exit.x, word.x.value - exit.x.value)
            word.y.copyFrom(exit.y, word.y.value - exit.y.value)
            word.alpha.copyFrom(exit.alpha)
            word.scale.copyFrom(exit.scale)
            exit.motion?.let { motion -> word.motion = SegmentMotion().apply { copyFrom(motion, word) } }
            word.split?.children?.add(word)
            live.add(word)
        }
        // Container size.
        if (opts.sizeMode == MorphSizeMode.Snap) {
            width.snapTo(newSize.width, 0f); height.snapTo(newSize.height, 0f)
        } else {
            width.animateTo(newSize.width, moveSpec, now, 0L)
            height.animateTo(newSize.height, moveSpec, now, 0L)
        }

        // A stationary copy of the old paragraph ghosts over a moving slot for the first 64 ms.
        if (hasPlugins && (fullHandoff != null || handoffSource != null) && live.any { it.motion?.slot != null }) {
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

        frameTick.intValue++
        if (!passing) beginGeneration()
    }

    private fun beginGeneration() {
        // Exactly one of complete/cancel per morph: a new morph cancels the one in flight.
        finishGeneration(cancelled = true)
        generationAnimating = true
        isAnimating = true
        val start = onAnimationStart
        if (start != null) scope.launch { start() }
        ensureLoop()
    }

    /**
     * Morph setup for classic(), done directly as 7d89b9f did, without
     * hook resolution, plan merging, reading-order ranking or snapshots. MotionBehaviorParityTest
     * pins it. Tracks a plugin morph left running are treated as the pipeline treated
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
     * Breaks each split old multi-grapheme [LiveSegment] into per-grapheme children positioned at
     * their exact coordinates inside the parent, preserving in-flight channels and velocities.
     */
    private fun applySplits(
        splits: Map<String, List<MorphSegment>>,
        map: HashMap<String, LiveSegment>,
    ) {
        val bidiRanges = BidiRangeBounds()
        for ((oldId, parts) in splits) {
            val parent = map.remove(oldId) ?: continue
            live.remove(parent)
            val slice = parent.paragraphSlice
            val parentLayout = parent.layout
            val parentLen = parentLayout.layoutInput.text.length
            val boxes = if (canUseAsciiRegions(parentLayout)) {
                FloatArray(parentLen * 4).also {
                    parentLayout.multiParagraph.fillBoundingBoxes(TextRange(0, parentLen), it, 0)
                }
            } else null
            // A paragraph slice uses absolute offsets; a standalone word starts at zero.
            val start = if (slice == null) parent.segment.index else 0
            val dx = parent.x.value - (slice?.bounds?.left ?: 0f)
            val baseline = parent.y.value + (slice?.baseline ?: parentLayout.firstBaseline)
            val motion = parent.motion
            val pivotX = parent.x.value + parent.width * (motion?.originX ?: 0.5f)
            val pivotY = parent.y.value + parent.height * (motion?.originY ?: 0.5f)
            // A slice of a ligature and a separately shaped letter need not have the same
            // outline. Hand off the entire old word, even if the paragraph itself was moving.
            val ink = SplitInk(parent)
            parent.split?.let { outer ->
                outer.children.remove(parent)
                outer.nested.add(ink)
            }
            ink.progress.animateTo(1f, FloatTweenSpec(64, 0, LinearEasing), lastFrameNanos)
            splitInk.add(ink)
            for (part in parts) {
                val childSeg = Segment(nextId++, part.text, part.index, part.toLegacySegmentKind())
                val local = if (start == 0) childSeg else childSeg.copy(index = part.index - start)
                val bounds = regionBounds(parentLayout, local, bidiRanges, boxes)
                val partCell = Rect(dx + bounds.left, parent.cell.top, dx + bounds.right, parent.cell.bottom)
                val partLayout = if (slice != null) parentLayout else {
                    val rtl = parentLayout.getBidiRunDirection(local.index) == ResolvedTextDirection.Rtl
                    cachedSegmentLayout(part.text, if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr)
                }
                val partX = partCell.left - if (slice != null) 0f else partLayout.getLineLeft(0)
                val partY = baseline - (slice?.baseline ?: partLayout.firstBaseline)
                val child = LiveSegment(childSeg, partLayout, partCell, Offset(partX, partY), parent.alpha.value, parent.scale.value)
                if (slice != null) {
                    val clip = slice.clipRect
                    val left = if (bounds.left == slice.bounds.left) clip?.left ?: bounds.left else bounds.left
                    val right = if (bounds.right == slice.bounds.right) clip?.right ?: bounds.right else bounds.right
                    child.paragraphSlice = ParagraphSlice(bounds, slice.baseline, Rect(left, -1_000_000f, right, 1_000_000f))
                }
                ink.children.add(child)
                child.split = ink
                child.morphSegment = part
                child.motionKind = parent.motionKind
                child.entering = parent.entering
                child.x.copyFrom(parent.x, partX - parent.x.value)
                child.y.copyFrom(parent.y, partY - parent.y.value)
                child.alpha.copyFrom(parent.alpha)
                child.scale.copyFrom(parent.scale)
                if (motion != null || parent.scale.value != 1f) {
                    child.motion = SegmentMotion().apply {
                        if (motion != null) copyFrom(motion, child)
                        if (child.width > 0f) originX = (pivotX - partX) / child.width
                        if (child.height > 0f) originY = (pivotY - partY) / child.height
                    }
                }
                live.add(child)
                map[part.id] = child
            }
        }
    }

    /**
     * Runs the plugin hooks (including run-level hooks) for one morph on [MorphDiffResult] and
     * starts every segment's channels.
     */
    private fun morphSegments(
        diff: MorphDiffResult,
        previousMorphSegments: List<MorphSegment>,
        bridgeByMorphId: Map<String, Segment>,
        full: TextLayoutResult,
        byId: HashMap<String, LiveSegment>,
        moveSpec: FloatAnimationSpec,
        fadeSpec: FloatAnimationSpec,
        opts: MorphOptions,
        now: Long,
    ) {
        val persist = diff.persist
        val enters = diff.enter
        val exits = diff.exit

        // 1. Rebase persisting segments onto the new layout. Flags and any active strip are read
        //    first: a rebase snaps both axes, which stops them and moves their target to their value.
        if (persistFlags.size < persist.size) persistFlags = IntArray(persist.size)
        for (i in persist.indices) {
            val persisted = persist[i]
            val old = persisted.old
            val new = persisted.new
            val ls = byId[old.id]
            val bridgeNew = bridgeByMorphId.getValue(new.id)
            val placed = place(bridgeNew, full)
            val (target, cell) = placed
            if (ls == null) {
                val created = makeLiveSegment(bridgeNew, segmentLayout(bridgeNew), cell, target)
                created.morphSegment = new
                created.motionKind = motionPipeline.initialMotionKind(new.kind)
                live.add(created)
                persistLive.add(null)
                persistPlaces.add(null)
                persistStrips.add(null)
                continue
            }
            val activeStrip = ls.activeStripSnapshot(now)
            val faceWidth = if (ls.motion?.painted?.displayed != null || ls.strip is WheelStrip) ls.width else 0f
            var flags = 0
            if (ls.x.active) flags = flags or PERSIST_X_ACTIVE
            if (ls.y.active) flags = flags or PERSIST_Y_ACTIVE
            val restOffsetX = ls.x.target - ls.x.value
            val restOffsetY = ls.y.target - ls.y.value
            ls.morphSegment = new
            if (old.text != new.text && !useParagraphFragments && ls.paragraphSlice == null) {
                val replacement = segmentLayout(bridgeNew)
                ls.x.rebase(ls.layout.getLineLeft(0) - replacement.getLineLeft(0), now)
                ls.y.rebase(ls.layout.firstBaseline - replacement.firstBaseline, now)
                ls.layout = replacement
            }
            rebasePersisting(ls, bridgeNew, full, now)
            ls.cell = cell
            if (faceWidth > 0f) ls.x.rebase((faceWidth - ls.width) / 2f, now)
            if (ls.strip == null) { ls.entering = false; ls.clip = null }
            val slot = ls.motion?.slot
            if (slot != null) {
                slot.place(ls, target)
                slot.mask = slotMask(ls.layout, slot.ink)
            }
            if (abs(ls.x.value + restOffsetX - target.x) >= STILL_PX ||
                abs(ls.y.value + restOffsetY - target.y) >= STILL_PX || old.text != new.text
            ) flags = flags or PERSIST_HOOK
            persistFlags[i] = flags
            if (!new.isNewline && new.text != " " && new.text != "\u00A0") {
                anchorDeltas.add(old.index, new.index, ls.x.value + restOffsetX - target.x, ls.y.value + restOffsetY - target.y)
            }
            persistLive.add(ls)
            persistPlaces.add(placed)
            persistStrips.add(activeStrip)
        }

        // 2. Run detection (`groups()` and custom `runs` hooks): offer maximal contiguous stretches
        //    of entering or leaving non-newline segments (broken by survivors or line breaks) to
        //    plugins' `runs` hooks before ranking individual enters and exits.
        var enterRunMembership: Array<ClaimedRunMember?>? = null
        var exitRunMembership: Array<ClaimedRunMember?>? = null
        if (motionPipeline.hasRunHooks) {
            if (enters.isNotEmpty()) {
                forEachRun(diff.segments, enters, null) { start, runSegs ->
                    val pluginIndex = motionPipeline.claimRun(runSegs, MorphPhase.ENTER)
                    if (pluginIndex < 0) return@forEachRun
                    val members = enterRunMembership ?: arrayOfNulls<ClaimedRunMember>(enters.size).also { enterRunMembership = it }
                    val rects = ArrayList<Rect>(runSegs.size)
                    val run = ClaimedRun(pluginIndex, runSegs, rects)
                    for (k in runSegs.indices) {
                        val seg = runSegs[k]
                        val bridge = bridgeByMorphId.getValue(seg.id)
                        val placed = place(bridge, full)
                        val layout = segmentLayout(bridge)
                        val w = if (useParagraphFragments) placed.second.width else layout.size.width.toFloat()
                        val h = if (useParagraphFragments) placed.second.height else layout.size.height.toFloat()
                        val rect = Rect(placed.first.x, placed.first.y, placed.first.x + w, placed.first.y + h)
                        members[start + k] = ClaimedRunMember(run, k, placed, layout)
                        rects.add(rect)
                    }
                    run.finishBounds()
                }
            }
            if (exits.isNotEmpty()) {
                val effectiveOld = if (diff.splits.isEmpty()) {
                    previousMorphSegments
                } else {
                    ArrayList<MorphSegment>(previousMorphSegments.size + diff.splits.size * 4).also { out ->
                        for (s in previousMorphSegments) {
                            val parts = diff.splits[s.id]
                            if (parts != null) out.addAll(parts) else out.add(s)
                        }
                    }
                }
                forEachRun(effectiveOld, exits, byId) { start, runSegs ->
                    val pluginIndex = motionPipeline.claimRun(runSegs, MorphPhase.EXIT)
                    if (pluginIndex < 0) return@forEachRun
                    val rects = runSegs.map { seg ->
                        val ls = byId.getValue(seg.id)
                        val x = ls.x.value
                        val y = ls.y.value
                        Rect(x, y, x + ls.width, y + ls.height)
                    }
                    val run = ClaimedRun(pluginIndex, runSegs, rects)
                    run.finishBounds()
                    val members = exitRunMembership ?: arrayOfNulls<ClaimedRunMember>(exits.size).also { exitRunMembership = it }
                    for (k in runSegs.indices) {
                        members[start + k] = ClaimedRunMember(run, k, placed = null, layout = null)
                    }
                }
            }
        }

        // 3. Reading-order ranks per side (excluding newlines, invisible exits, and run members).
        rankEntersAndExits(enters, exits, byId, enterRunMembership, exitRunMembership)
        val arriving = morphArriving
        val leaving = morphLeaving

        if (persistRanks.size < persist.size) persistRanks = IntArray(persist.size)
        for (i in persist.indices) {
            val counted = persistLive[i] != null && (persistFlags[i] and PERSIST_HOOK) != 0 && !persist[i].new.isNewline
            persistRanks[i] = if (counted) 1 else -1
        }
        val movingWords = if (opts.letters && persist.size > 1 && full.lineCount == 1) {
            movedWordRuns(previousMorphSegments.joinToString("") { it.text }, diff).filter { run ->
                run.all { persistRanks[it] >= 0 }
            }
        } else emptyList()
        for (run in movingWords) {
            for (i in run.first + 1..run.last) persistRanks[i] = -1
        }
        var rank = 0
        for (i in persist.indices) if (persistRanks[i] > 0) persistRanks[i] = rank++
        for (run in movingWords) {
            for (i in run.first + 1..run.last) persistRanks[i] = persistRanks[run.first]
        }

        // 4. Persisting segments slide to their new place; a moved or changed one runs its persist hook.
        var runIndex = 0
        var runLeft = 0f
        var runRight = 0f
        for (i in persist.indices) {
            val ls = persistLive[i] ?: continue
            val (target, cell) = persistPlaces[i]!!
            val flags = persistFlags[i]
            if ((flags and PERSIST_HOOK) == 0) {
                if (persist[i].old.kind != persist[i].new.kind) ls.motionKind = motionPipeline.initialMotionKind(persist[i].new.kind)
                settleSlide(ls.x, target.x, moveSpec, now)
                settleSlide(ls.y, target.y, moveSpec, now)
                for (p in Prop.ALPHA until Prop.COUNT) {
                    if (ls.motion?.slot != null && ((p == Prop.ALPHA && ls.alpha.active) || p >= Prop.MOVER_X)) continue
                    val ch = ls.channelOrNull(p) ?: continue
                    settleToRest(ch, Prop.rest(p), fadeSpec, now)
                }
                continue
            }
            val persisted = persist[i]
            val old = persisted.old
            val new = persisted.new
            motionPipeline.slotLayout = ls.layout
            motionPipeline.slotBaseline = (ls.paragraphSlice?.baseline ?: ls.layout.firstBaseline) + target.y - cell.top
            val plan = if (new.isNewline) motionPipeline.emptyPlan() else motionPipeline.resolve(
                phase = MorphPhase.PERSIST,
                segment = new,
                target = target,
                cell = cell,
                currentPosition = Offset(ls.x.value, ls.y.value),
                index = persistRanks[i],
                arriving = arriving,
                leaving = leaving,
                was = ls.motion?.painted?.displayed ?: old.text,
                activeStrip = persistStrips[i],
                previousKind = ls.motionKind,
            )
            ls.motionKind = if (new.isNewline) null else motionPipeline.resolvedKind
            val run = movingWords.getOrNull(runIndex)
            if (run != null && i in run) {
                if (i == run.first) {
                    runLeft = run.minOf { persistPlaces[it]!!.second.left }
                    runRight = run.maxOf { persistPlaces[it]!!.second.right }
                }
                if (ls.width > 0f && (plan.needsExtendedMotion || ls.motion != null || ls.hasVisibleTransform() || plan.props[Prop.SCALE].has)) {
                    val origin = if (plan.originSet) plan.origin else TransformOrigin.Center
                    val pivot = runLeft + (runRight - runLeft) * origin.pivotFractionX
                    plan.origin = TransformOrigin((pivot - target.x) / ls.width, origin.pivotFractionY)
                    plan.originSet = true
                }
                if (i == run.last) runIndex++
            }
            applyPersistPlan(ls, plan, target, cell, flags, moveSpec, fadeSpec, opts, now)
        }

        // 5. Entering segments: run members run their claimed run hook + decorations; others run
        //    per-segment hooks, or simply appear when no plugin handles them.
        motionPipeline.slotLayout = full
        for (i in enters.indices) {
            val new = enters[i]
            val bridgeNew = bridgeByMorphId.getValue(new.id)
            val runMember = enterRunMembership?.get(i)
            val placed = runMember?.placed ?: place(bridgeNew, full)
            val (target, cell) = placed
            val layout = runMember?.layout ?: segmentLayout(bridgeNew)
            val plan = when {
                runMember != null -> motionPipeline.resolveRunMember(
                    pluginIndex = runMember.run.pluginIndex,
                    phase = MorphPhase.ENTER,
                    segment = new,
                    target = target,
                    cell = cell,
                    currentPosition = target,
                    index = runMember.index,
                    runSize = runMember.run.segments.size,
                    runBounds = runMember.run.bounds,
                    runRects = runMember.run.rects,
                    runSegments = runMember.run.segments,
                )
                new.isNewline -> motionPipeline.lineBreakPlan()
                else -> motionPipeline.resolve(MorphPhase.ENTER, new, target, cell, target, enterRanks[i], arriving, leaving)
            }
            val stripTrack = plan.strip
            val baseStartX = if (stripTrack != null && !stripTrack.fromX.isNaN()) stripTrack.fromX else target.x
            val baseStartY = if (stripTrack != null && !stripTrack.fromY.isNaN()) stripTrack.fromY else target.y
            val trackX = plan.props[Prop.OFFSET_X]
            val trackY = plan.props[Prop.OFFSET_Y]
            val startX = enterStart(trackX, Prop.OFFSET_X, if (trackX.keyframed) target.x else baseStartX)
            val startY = enterStart(trackY, Prop.OFFSET_Y, if (trackY.keyframed) target.y else baseStartY)
            val startAlpha = enterStart(plan.props[Prop.ALPHA], Prop.ALPHA, 0f)
            val startScale = enterStart(plan.props[Prop.SCALE], Prop.SCALE, 0f)
            val ls = makeLiveSegment(bridgeNew, layout, cell, Offset(startX, startY), startAlpha, startScale)
            ls.morphSegment = new
            if (!new.isNewline) ls.motionKind = motionPipeline.resolvedKind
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

        // 6. Exiting segments: run members run their claimed run hook + decorations; others leave
        //    along their winning hook's tracks, or disappear at once when discarded or unhandled.
        for (i in exits.indices) {
            val old = exits[i]
            val ls = byId[old.id] ?: continue
            val position = Offset(ls.x.value, ls.y.value)
            motionPipeline.slotLayout = ls.layout
            motionPipeline.slotBaseline = (ls.paragraphSlice?.baseline ?: ls.layout.firstBaseline) + ls.y.target - ls.cell.top
            val runMember = exitRunMembership?.get(i)
            val plan = when {
                runMember != null -> motionPipeline.resolveRunMember(
                    pluginIndex = runMember.run.pluginIndex,
                    phase = MorphPhase.EXIT,
                    segment = old,
                    target = position,
                    cell = ls.cell,
                    currentPosition = position,
                    index = runMember.index,
                    runSize = runMember.run.segments.size,
                    runBounds = runMember.run.bounds,
                    runRects = runMember.run.rects,
                    runSegments = runMember.run.segments,
                )
                old.isNewline -> motionPipeline.lineBreakPlan()
                else -> motionPipeline.resolve(MorphPhase.EXIT, old, position, ls.cell, position, exitRanks[i], arriving, leaving,
                    previousKind = ls.motionKind)
            }
            if (plan.discarded || !plan.handled) {
                ls.split?.children?.remove(ls)
                live.remove(ls)
                continue
            }
            ls.exiting = true
            ls.entering = false
            if (ls.strip != null) {
                // Carry the visible wheel out as a unit, including its fractional neighbour.
                ls.stripProgress.snapTo(ls.stripProgress.value)
            }
            applyExitPlan(ls, plan, moveSpec, fadeSpec, opts, now)
        }
    }

    // buildDiffResult emits each side as an ordered subsequence of its expanded paragraph.
    private inline fun forEachRun(
        all: List<MorphSegment>,
        side: List<MorphSegment>,
        liveById: Map<String, LiveSegment>?,
        visit: (Int, List<MorphSegment>) -> Unit,
    ) {
        var index = 0
        var start = -1
        for (seg in all) {
            val moving = index < side.size && side[index].id == seg.id
            if (moving && !seg.isNewline && (liveById == null || seg.id in liveById)) {
                if (start < 0) start = index
            } else if (start >= 0) {
                visit(start, side.subList(start, index))
                start = -1
            }
            if (moving) index++
        }
        if (start >= 0) visit(start, side.subList(start, index))
    }

    /**
     * Ranks arriving and leaving segments in reading order into [enterRanks] and [exitRanks], -1 for an
     * excluded one, and their counts into [morphArriving] and [morphLeaving]. Line breaks, claimed run
     * members, and leaving segments not yet visible are excluded.
     */
    private fun rankEntersAndExits(
        enters: List<MorphSegment>,
        exits: List<MorphSegment>,
        byId: HashMap<String, LiveSegment>,
        enterRuns: Array<ClaimedRunMember?>?,
        exitRuns: Array<ClaimedRunMember?>?,
    ) {
        // MorphDiffResult orders each side by its own text, including expanded split children.
        if (enterRanks.size < enters.size) enterRanks = IntArray(enters.size)
        morphArriving = 0
        for (i in enters.indices) {
            val s = enters[i]
            val excluded = s.isNewline || enterRuns?.get(i) != null
            enterRanks[i] = if (excluded) -1 else morphArriving++
        }

        if (exitRanks.size < exits.size) exitRanks = IntArray(exits.size)
        morphLeaving = 0
        for (i in exits.indices) {
            val s = exits[i]
            val ls = byId[s.id]
            val counted = !s.isNewline && ls != null && ls.visibleForExit() &&
                exitRuns?.get(i) == null
            exitRanks[i] = if (counted) morphLeaving++ else -1
        }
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
            if (refreshStrip) ls.strip = ls.strip?.refreshLayouts {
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
            ls.strip = ls.strip?.refreshLayouts { cachedSegmentLayout(it.layoutInput.text.text, direction) }
        }
    }

    private fun List<TextLayoutResult>.refreshLayouts(layout: (TextLayoutResult) -> TextLayoutResult) =
        if (this is WheelStrip) refresh(layout) else map(layout)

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
        val transformed = ls.hasVisibleTransform()
        val compensated = transformed && plan.originSet && ls.compensatePivot(plan, now)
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
                        firstOverride = if (compensated || (flags and activeFlag) != 0) ch.value else Float.NaN, fadeSpec, opts, now)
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
                if (ls.motion?.slot != null && ((p == Prop.ALPHA && ls.alpha.active) || p >= Prop.MOVER_X)) continue
                val ch = ls.channelOrNull(p) ?: continue
                settleToRest(ch, rest, fadeSpec, now)
                continue
            }
            val ch = ls.channel(p)
            // A new painter starts its own face sequence. Keep the angle, not the
            // previous painter's index into a different set of faces.
            if (p == Prop.EFFECT && plan.painting?.restartEffect == true) ch.snapTo(enterStart(t, p, 0f))
            if (t.keyframed) {
                runKeyframes(ch, t, p, base = 0f, startAbs = ch.value, restAbs = rest,
                    firstOverride = if (ch.active) ch.value else Float.NaN, fadeSpec, opts, now)
            } else {
                if (!ch.active && ch.value == rest) ch.snapTo(t.value)
                val spec = resolveChannelSpec(t.ease, t.duration, fadeSpec, opts, morphDuration, 0.001f)
                ch.animateTo(rest, spec, now, t.delay.inWholeNanoseconds)
            }
        }
        applyExtendedSetup(ls, plan, target, transformed)
        if (plan.clip) ls.clip = cell
        val stripTrack = plan.strip
        if (stripTrack != null) {
            applyStripTrack(ls, stripTrack, plan, fadeSpec, opts, now)
        } else if (ls.strip is WheelStrip && ls.strip!!.last().layoutInput.text.text != ls.segment.text &&
            ls.segment.text.codePointCount(0, ls.segment.text.length) == 1 && ls.segment.text.digitValue() >= 0) {
            // A custom persist can supply its own motion without replacing a running drum.
            val old = ls.strip as WheelStrip
            val pos = ls.stripProgress.value
            val row = kotlin.math.floor(pos).toInt()
            val first = old.row(row).layoutInput.text.text
            val rows = digitSequence(first, ls.segment.text, ls.stripRoll, first == ls.segment.text && pos != row.toFloat())
            ls.strip = wheelStrip(rows, ls.stripRoll, pos - row, ls)
            ls.stripProgress.snapTo(pos - row, ls.stripProgress.velocityAt(now))
            ls.stripProgress.animateTo(rows.lastIndex.toFloat(), fadeSpec, now)
        } else if (ls.strip != null && ls.strip!!.lastOrNull()?.layoutInput?.text?.text != ls.segment.text) {
            ls.strip = null
            ls.stripProgress.snapTo(0f)
        }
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

    private fun LiveSegment.hasVisibleTransform(): Boolean {
        if (scale.value != 1f) return true
        val m = motion ?: return false
        return m.projected || m.scaleX.value != 1f || m.scaleY.value != 1f || m.rotation.value != 0f
    }

    private fun LiveSegment.compensatePivot(plan: MotionTrackPlan, now: Long): Boolean {
        val m = motion
        if (m?.projected == true) return false
        val dx = width * (plan.origin.pivotFractionX - (m?.originX ?: 0.5f))
        val dy = height * (plan.origin.pivotFractionY - (m?.originY ?: 0.5f))
        if (dx == 0f && dy == 0f) return false
        // drawLiveSegments rotates first, then scales. Offset the translation from changing pivots.
        val radians = Math.toRadians((m?.rotation?.value ?: 0f).toDouble())
        val c = cos(radians).toFloat()
        val s = sin(radians).toFloat()
        x.rebase((dx * c - dy * s) * scale.value * (m?.scaleX?.value ?: 1f) - dx, now)
        y.rebase((dx * s + dy * c) * scale.value * (m?.scaleY?.value ?: 1f) - dy, now)
        return true
    }

    /** Applies a plan's origin and sizes its caret, creating the segment's extra channels only when needed. */
    private fun applyExtendedSetup(ls: LiveSegment, plan: MotionTrackPlan, target: Offset, transformed: Boolean = false) {
        val needsSlot = plan.slot && (ls.entering || ls.exiting || plan.strip != null || ls.strip != null)
        val existing = ls.motion
        // Changing the pivot while a transform is visible would translate the ink on this frame.
        val keepProjection = existing?.projection != null && existing.projected
        val keepPivot = keepProjection || (!plan.originSet && transformed)
        if (!plan.needsExtendedMotion && !plan.removeOnFade && !needsSlot) {
            if (existing != null) {
                existing.removeOnFade = plan.removeOnFade
                if (!keepPivot && (ls.exiting || plan.props[Prop.SCALE].has)) {
                    existing.originX = 0.5f
                    existing.originY = 0.5f
                }
            }
            return
        }
        ls.channel(Prop.CARET) // creates ls.motion
        val m = ls.motion!!
        m.removeOnFade = plan.removeOnFade
        if (!keepProjection && (plan.props[Prop.ROTATION_X].has || plan.props[Prop.ROTATION_Y].has || plan.props[Prop.SKEW_X].has)) {
            m.projection = Projection(plan.lens ?: Lens(morphEm * 20f, 0f))
        }
        if (effectApiLevel >= 31 && (m.blur.active || m.blur.value > 0f)) m.blurred = BlurredInk(ls)
        plan.painting?.let { m.painted = PaintedInk(ls, it.glyphs.map { glyph -> cachedSegmentLayout(glyph) }, it.painter) { text -> cachedSegmentLayout(text) } }
        if (plan.slot) {
            val slot = m.ensureSlot()
            slot.ink = checkNotNull(plan.ink)
            slot.mask = slotMask(ls.layout, slot.ink)
            slot.place(ls, target)
            slot.horizontal = slot.moverX.active || slot.moverX.value != 0f
            carryingSlots = true
        }
        if (!keepPivot) {
            m.originX = if (plan.originSet) plan.origin.pivotFractionX else 0.5f
            m.originY = if (plan.originSet) plan.origin.pivotFractionY else 0.5f
        }
        if (plan.props[Prop.CARET].has) m.caretWidth = CARET_WIDTH_EM * morphEm
    }

    private fun clearMorphScratch() {
        motionPipeline.endMorph()
        anchorDeltas.clear()
        byId.clear()
        byMorphId.clear()
        if (activeByMorphId != null) {
            activeByMorphId = null
            for (i in live.indices) live[i].clearFrozenSnapshot()
        }
        persistLive.clear()
        persistPlaces.clear()
        persistStrips.clear()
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
        val tracks = if (stripTrack == null) plan.mask else plan.mask or (1 shl Prop.OFFSET_X) or (1 shl Prop.OFFSET_Y)
        forEachProp(tracks) { p ->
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
                return@forEachProp
            }
            if (!t.has) return@forEachProp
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
        val transformed = ls.hasVisibleTransform()
        val rest = Offset(ls.x.target, ls.y.target)
        if (transformed && plan.originSet) {
            ls.compensatePivot(plan, now)
            if (!plan.props[Prop.OFFSET_X].has) ls.x.animateTo(rest.x, moveSpec, now)
            if (!plan.props[Prop.OFFSET_Y].has) ls.y.animateTo(rest.y, moveSpec, now)
        }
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
                val composed = p == Prop.ALPHA && plan.composeAlpha && t.delay <= Duration.ZERO && ch.composeTo(t.value, spec, now)
                if (!composed) ch.animateTo(t.value, spec, now, t.delay.inWholeNanoseconds)
            }
        }
        applyExtendedSetup(ls, plan, rest, transformed)
    }

    private fun applyStripTrack(
        ls: LiveSegment,
        stripTrack: StripTrack,
        plan: MotionTrackPlan,
        fadeSpec: FloatAnimationSpec,
        opts: MorphOptions,
        now: Long,
    ) {
        val glyphs = stripTrack.glyphs
        ls.strip = if (ls.morphSegment?.kind == MorphKinds.WHEEL_UP || ls.morphSegment?.kind == MorphKinds.WHEEL_DOWN) {
            wheelStrip(glyphs, stripTrack.direction, stripTrack.fromProgress, ls)
        } else materializeStrip(glyphs)
        ls.stripRoll = stripTrack.direction
        ls.stripProgress.snapTo(stripTrack.fromProgress, stripTrack.initialVelocity)
        val spec = resolveChannelSpec(plan.stripEase, plan.stripDuration, fadeSpec, opts, morphDuration, 0.001f)
        ls.stripProgress.animateTo(ls.strip!!.lastIndex.toFloat(), spec, now, plan.stripDelay.inWholeNanoseconds)
    }

    private fun wheelStrip(rows: List<String>, direction: Int, start: Float, source: LiveSegment): WheelStrip {
        val previous = source.strip as? WheelStrip
        val pos = source.stripProgress.value
        val row = kotlin.math.floor(pos).toInt()
        val first = rows.first().digitValue()
        val zero = rows.last().codePointAt(0) - rows.last().digitValue()
        val digits = if (zero == '0'.code) DIGITS else List(10) { String(Character.toChars(zero + it)) }
        val initial = when {
            // The destination always uses its new script, even if it is already visible.
            previous != null && pos != row.toFloat() && rows.size > 2 -> {
                val a = previous.row(row)
                val b = previous.row(row + 1)
                if (source.stripRoll == direction) listOf(a, b) else listOf(b, a)
            }
            rows.first() != digits[first] -> listOf(cachedSegmentLayout(rows.first()))
            else -> emptyList()
        }
        return WheelStrip(first, rows.size, materializeStrip(digits), direction, start,
            previous?.neighbourAlpha(pos) ?: 0f, initial).apply {
            pitch = previous?.pitch ?: source.cell.height
            baseline = previous?.baseline ?: (source.motion?.slot?.baseline ?: 0f)
        }
    }

    private fun slotMask(layout: TextLayoutResult, ink: SlotInk): SlotMask =
        slotMasks.measure(layout, emPx(layout), ink, options.clip)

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
        sequence = null
        hold = null
        loop?.cancel()
        loop = null
        deferredLayout = null
        handoffSource = null
        lastFrameNanos = Channel.UNSET
        // The remembered scope may already be cancelled during composition disposal.
        finishGeneration(cancelled = true, immediate = true)
    }

    internal fun recoverPainter() = recoverInk(sequence?.goal ?: checkNotNull(lastKey))

    private fun recoverInk(goal: LayoutKey) {
        sequence = null
        hold = null
        splitInk.clear()
        handoffSource = null
        handoffProgress.snapTo(1f)
        if (lastKey == goal && layoutResult != null) {
            val full = checkNotNull(layoutResult)
            snapToLayout(full, Size(full.size.width.toFloat(), full.size.height.toFloat()), false)
        } else {
            // A scheduled cutter may itself be broken. Show the raw goal without
            // invoking the plugin again, and bridge these boxes on the next edit.
            lastKey = goal
            apply(goal.copy(plugins = null), options.copy(snap = true), null)
        }
        sizeTick.intValue++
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
        sequence?.let { run ->
            if (run.start == Channel.UNSET) run.start = now
            val elapsed = (now - run.start) / 1_000_000
            val first = run.next
            while (run.next < run.frames.size && run.frames[run.next].atMs <= elapsed) run.next++
            if (first != run.next) {
                val prev = lastKey
                val next = run.goal.copy(text = run.frames[run.next - 1].value)
                if (run.next == run.frames.size) sequence = null
                if (next != prev) {
                    passing = true
                    hold?.interrupt(now, (options.duration * 0.3).inWholeNanoseconds)
                    hold = null
                    lastKey = next
                    try {
                        apply(next, options, prev)
                    } catch (failure: Exception) {
                        recoverInk(run.goal)
                        // There is no synchronous caller to catch a frame callback error.
                        logMorphError("TextMorph", "Tween frame failed", failure)
                        return false
                    } finally { passing = false }
                    sizeTick.intValue++
                }
            }
        }
        if (hold?.closeIfDue(now, width, height) == true) {
            hold = null
            sizeTick.intValue++
        }
        var active = handoffProgress.tick(now)
        for (j in splitInk.lastIndex downTo 0) {
            val ink = splitInk[j]
            if (ink.progress.tick(now)) active = true else {
                ink.parent.split?.nested?.remove(ink)
                splitInk.removeAt(j)
            }
        }
        for (j in splitInk.indices) {
            val parent = splitInk[j].parent
            if (parent.split?.progress?.active == false) parent.split = null
        }
        if (!handoffProgress.active) handoffSource = null
        var i = 0
        while (i < live.size) {
            val ls = live[i]
            val moving = ls.tick(now)
            if (ls.split?.progress?.active == false) ls.split = null
            if (!moving && ls.exiting) {
                ls.split?.children?.remove(ls)
                live.removeAt(i)
                continue
            }
            active = active || moving
            i++
        }
        // Nested anchors move first, then their parents. Neither runs its old slide.
        for (j in splitInk.lastIndex downTo 0) splitInk[j].follow()
        val wMoving = width.tick(now)
        val hMoving = height.tick(now)
        val sizeMoving = wMoving || hMoving
        // One extra re-measure after settling so layout picks up the final value.
        if (sizeMoving || lastSizeMoving) sizeTick.intValue++
        lastSizeMoving = sizeMoving
        frameTick.intValue++
        return active || sizeMoving || sequence != null || hold != null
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

    private class ClaimedRun(
        val pluginIndex: Int,
        val segments: List<MorphSegment>,
        val rects: List<Rect>,
    ) {
        lateinit var bounds: Rect
            private set

        fun finishBounds() {
            var left = Float.POSITIVE_INFINITY
            var top = Float.POSITIVE_INFINITY
            var right = Float.NEGATIVE_INFINITY
            var bottom = Float.NEGATIVE_INFINITY
            for (rect in rects) {
                left = minOf(left, rect.left)
                top = minOf(top, rect.top)
                right = maxOf(right, rect.right)
                bottom = maxOf(bottom, rect.bottom)
            }
            bounds = Rect(left, top, right, bottom)
        }
    }

    private class ClaimedRunMember(
        val run: ClaimedRun,
        val index: Int,
        val placed: Pair<Offset, Rect>?,
        val layout: TextLayoutResult?,
    )

    // endregion
}

private val DIGITS = (0..9).map { it.toString() }

private object LettersFallbackCutter : MorphCutter {
    override val name: String = "torph-letters-fallback"
    override val letters: Boolean = true
}

private object IsolateCutter : MorphCutter by WholeWordFallbackCutter {
    override fun claim(word: String, context: ClaimContext): Boolean = word.any { it in '\u2066'..'\u2069' }
}

private object WholeWordFallbackCutter : MorphCutter {
    override val name: String = "torph-whole-word-fallback"
    override fun claim(word: String, context: ClaimContext): Boolean = true
    override fun segment(word: String, context: SegmentContext): List<MorphSegment> {
        val prev = context.previous
        // An isolate boundary can be at the opposite visual edge of the paragraph from
        // the word beside it. Keep the zero-width control out of the word's placement box.
        if (word.length > 1 && word.any { it in '\u2066'..'\u2069' }) {
            return buildList {
                fun appendPiece(start: Int, end: Int) {
                    val text = word.substring(start, end)
                    val previous = prev?.getOrNull(size)?.takeIf { it.text == text }
                    add(MorphSegment(previous?.id ?: context.id(text), text))
                }
                var start = 0
                for (i in word.indices) if (word[i] in '\u2066'..'\u2069') {
                    if (start < i) appendPiece(start, i)
                    appendPiece(i, i + 1)
                    start = i + 1
                }
                if (start < word.length) appendPiece(start, word.length)
            }
        }
        if (prev != null && prev.size == 1 && prev[0].text == word) {
            return listOf(prev[0].copy(kind = null))
        }
        return listOf(MorphSegment(id = context.id(word), text = word))
    }
}

private fun MorphSegment.toLegacySegmentKind(): SegmentKind = when {
    isNewline -> SegmentKind.NEWLINE
    kind == MorphKinds.DIGIT || kind == MorphKinds.WHEEL_UP || kind == MorphKinds.WHEEL_DOWN -> SegmentKind.DIGIT
    kind == MorphKinds.SYMBOL -> SegmentKind.NUMBER_SYMBOL
    else -> SegmentKind.TEXT
}

private fun SegmentKind.toMorphKindOrNull(): String? = when (this) {
    SegmentKind.DIGIT -> MorphKinds.DIGIT
    SegmentKind.NUMBER_SYMBOL -> MorphKinds.SYMBOL
    SegmentKind.TEXT, SegmentKind.NEWLINE -> null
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
