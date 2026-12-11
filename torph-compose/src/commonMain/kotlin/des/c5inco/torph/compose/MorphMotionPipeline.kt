package des.c5inco.torph.compose

import androidx.compose.animation.core.FloatAnimationSpec
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import des.c5inco.torph.core.DiffResult
import des.c5inco.torph.core.Segment
import des.c5inco.torph.core.SegmentKind
import kotlin.time.Duration

/** Sentinel for an unset [Duration] without boxing. */
internal val UNSET_DURATION: Duration = -Duration.INFINITE

/** Built-in segment kind keys for hook lookup. */
internal object MorphKinds {
    const val TEXT: String = "text"
    const val DIGIT: String = "digit"
    const val SYMBOL: String = "symbol"
    const val ANY: String = "*"
}

internal fun SegmentKind.toKindKey(): String = when (this) {
    SegmentKind.TEXT -> MorphKinds.TEXT
    SegmentKind.DIGIT -> MorphKinds.DIGIT
    SegmentKind.NUMBER_SYMBOL -> MorphKinds.SYMBOL
    SegmentKind.NEWLINE -> MorphKinds.TEXT
}

/** Lifecycle phase of a segment inside a morph. */
internal enum class MorphPhase { ENTER, PERSIST, EXIT }

/** Read-only snapshot of an active glyph strip on a live segment from the previous morph. */
internal data class StripSnapshot(
    val currentGlyph: String,
    val fraction: Float,
    val velocity: Float,
    val direction: Int,
)

/** Read-only frozen pre-morph screen state of a live segment from the previous morph. */
internal data class SegmentSnapshot(
    val segment: Segment,
    val x: Float,
    val y: Float,
    val alpha: Float,
    val scale: Float,
    val activeStrip: StripSnapshot?,
)

/**
 * Declarative glyph strip track (e.g. an odometer roll through intermediate digits).
 *
 * When [fromX] / [fromY] are specified (not `Float.NaN`), the segment starts at those exact
 * coordinates and animates to its target, avoiding floating-point round-trip drift.
 * When [claimedExitId] is non-null, the engine discards that exiting segment once this strip
 * is installed by the winning `enter` plan.
 */
internal class StripTrack(
    val glyphs: List<String>,
    val direction: Int,
    val fromProgress: Float = 0f,
    val initialVelocity: Float = 0f,
    val fromX: Float = Float.NaN,
    val fromY: Float = Float.NaN,
    val claimedExitId: Long? = null,
)

/** Per-morph inputs passed to [MorphPlugin.prepare] once before segment hooks run. */
internal class MorphPrepareContext(
    val fromText: String,
    val toText: String,
    val diff: DiffResult,
    val duration: Duration,
    val ease: MorphEase,
)

/**
 * Read-only context for a single segment's hook invocation.
 *
 * Reused across segments inside one morph to avoid per-segment allocations; hooks are synchronous
 * and must not retain a reference to this instance.
 */
internal class MotionContext {
    var phase: MorphPhase = MorphPhase.ENTER
        internal set
    lateinit var segment: Segment
        internal set
    var kind: String = MorphKinds.TEXT
        internal set
    var target: Offset = Offset.Zero
        internal set
    var cell: Rect = Rect.Zero
        internal set
    var currentPosition: Offset = Offset.Zero
        internal set
    /** Displacement from [target] to [currentPosition] (`currentPosition - target`). */
    var delta: Offset = Offset.Zero
        internal set
    /** Previous text of a persisting segment, or null for entering/exiting segments. */
    var was: String? = null
        internal set
    /**
     * Reading-order index (by text offset) among segments on this side (`enter` / `persist` /
     * `exit`), excluding newlines and digits paired into an odometer strip (`-1` when excluded).
     */
    var index: Int = 0
        internal set
    /** Count of arriving segments (excluding newlines and paired strip digits). */
    var arriving: Int = 0
        internal set
    /** Count of leaving segments (excluding newlines and paired strip digits). */
    var leaving: Int = 0
        internal set
    /** The morph's configured duration. */
    var duration: Duration = Duration.ZERO
        internal set
    /** The morph's configured ease. */
    var ease: MorphEase = MorphEase.Curve()
        internal set
    /** State returned by this plugin's [MorphPlugin.prepare] for the current morph. */
    var state: Any? = null
        internal set

    internal var snapshotLookup: ((Long) -> SegmentSnapshot?)? = null

    /** Frozen pre-morph screen state of a live segment from the previous morph, if present. */
    fun snapshot(id: Long): SegmentSnapshot? = snapshotLookup?.invoke(id)

    /**
     * Stagger delay matching upstream torph:
     * `index * min(step, cap / max(1, count - 1)) * duration`.
     */
    fun stagger(step: Float, cap: Float = 1f / 3f): Duration {
        val count = when (phase) {
            MorphPhase.ENTER -> arriving
            MorphPhase.EXIT -> leaving
            MorphPhase.PERSIST -> 0
        }
        if (count <= 1 || index <= 0 || step <= 0f) return Duration.ZERO
        val effectiveStep = minOf(step, cap / (count - 1).coerceAtLeast(1))
        return duration * (index * effectiveStep).toDouble()
    }
}

/**
 * Declarative track receiver for motion hooks.
 *
 * Hook resolution follows upstream torph: the first plugin in list order with a hook for a
 * segment's kind handles that segment even if the hook declares no tracks (which means "handled,
 * no extra motion"), unless the hook explicitly calls [pass] to defer to the next plugin and then
 * to the bare engine. Setting only [clip] counts as handling.
 *
 * Phase rules (ignored calls are no-ops):
 * - **`enter`:** [from], [strip], and [clip] apply. [to], [slide], and [discard] are ignored.
 * - **`persist`:** [from], [slide], [strip], and [clip] apply; active tracks retarget from their
 *   current value and velocity rather than snapping. [to] and [discard] are ignored.
 * - **`exit`:** [to], [clip], and [discard] apply. [from], [strip], and [slide] are ignored.
 * - **Decorations:** [discard] is always ignored in decorations. When a decoration and the winning
 *   hook animate the same property, values compose (offsets add; alpha and scale multiply) and the
 *   winning hook's timing applies.
 */
internal interface MotionTrackScope {
    val context: MotionContext
    val phase: MorphPhase get() = context.phase
    val segment: Segment get() = context.segment
    val kind: String get() = context.kind
    val target: Offset get() = context.target
    val cell: Rect get() = context.cell
    val currentPosition: Offset get() = context.currentPosition
    val delta: Offset get() = context.delta
    val was: String? get() = context.was
    val index: Int get() = context.index
    val arriving: Int get() = context.arriving
    val leaving: Int get() = context.leaving
    /** The morph's configured duration. */
    val duration: Duration get() = context.duration
    /** The morph's configured ease. */
    val ease: MorphEase get() = context.ease
    val state: Any? get() = context.state

    /** Hook-level default delay for tracks declared in this hook (clamped to [Channel.MAX_DELAY_NANOS]). */
    var delay: Duration

    /** Hook-level default easing override for tracks declared in this hook (`null` = morph's [ease]). */
    var trackEase: MorphEase?

    /** Hook-level default duration override for tracks declared in this hook (`null` = morph's [duration]). */
    var trackDuration: Duration?

    /** Clip this segment to its cell via [MorphOptions.clip]. Setting this handles the segment. */
    var clip: Boolean

    fun snapshot(id: Long): SegmentSnapshot? = context.snapshot(id)

    fun stagger(step: Float, cap: Float = 1f / 3f): Duration = context.stagger(step, cap)

    /**
     * Declare starting values away from rest (applies on `enter` and `persist`; ignored on `exit`).
     * Unspecified properties default to [Float.NaN] (not declared).
     */
    fun from(
        offsetX: Float = Float.NaN,
        offsetY: Float = Float.NaN,
        alpha: Float = Float.NaN,
        scale: Float = Float.NaN,
        delay: Duration = UNSET_DURATION,
        ease: MorphEase? = null,
        duration: Duration = UNSET_DURATION,
    )

    /**
     * Declare ending values away from rest (applies on `exit`; ignored on `enter` and `persist`).
     * Unspecified properties default to [Float.NaN] (not declared).
     */
    fun to(
        offsetX: Float = Float.NaN,
        offsetY: Float = Float.NaN,
        alpha: Float = Float.NaN,
        scale: Float = Float.NaN,
        delay: Duration = UNSET_DURATION,
        ease: MorphEase? = null,
        duration: Duration = UNSET_DURATION,
    )

    /**
     * Declare a glyph strip track that scrolls through [glyphs] in [direction] (`+1` or `-1`).
     * Applies on `enter` and `persist`; ignored on `exit`.
     */
    fun strip(
        glyphs: List<String>,
        direction: Int,
        fromProgress: Float = 0f,
        initialVelocity: Float = 0f,
        fromX: Float = Float.NaN,
        fromY: Float = Float.NaN,
        claimedExitId: Long? = null,
        delay: Duration = UNSET_DURATION,
        ease: MorphEase? = null,
        duration: Duration = UNSET_DURATION,
    )

    /**
     * Customize the `persist` slide timing without adding extra offsets.
     * Applies on `persist`; ignored on `enter` and `exit`.
     */
    fun slide(
        delay: Duration = UNSET_DURATION,
        ease: MorphEase? = null,
        duration: Duration = UNSET_DURATION,
    )

    /**
     * Remove an exiting segment immediately and skip decorations.
     * Applies only to primary `exit` hooks; ignored in decorations and on `enter`/`persist`.
     */
    fun discard()

    /**
     * Defer handling of this segment to the next plugin in list order (and then to the bare engine).
     * Inside a decoration, marks this decoration as not applying to the segment.
     */
    fun pass()
}

internal typealias MotionHook = MotionTrackScope.() -> Unit

internal class MotionHooks(
    val enter: MotionHook? = null,
    val persist: MotionHook? = null,
    val exit: MotionHook? = null,
) {
    fun forPhase(phase: MorphPhase): MotionHook? = when (phase) {
        MorphPhase.ENTER -> enter
        MorphPhase.PERSIST -> persist
        MorphPhase.EXIT -> exit
    }
}

/**
 * Internal motion plugin contract. Built-in effects (`NumbersPlugin`, `FadePlugin`, `ScalePlugin`)
 * implement this directly with no special path in the engine; Phase 2 publishes this shape.
 */
internal interface MorphPlugin {
    val name: String

    /** Optional default ease when the caller does not override it (wired in Phase 2). */
    val ease: MorphEase? get() = null

    /** Motion hooks for kinds this plugin owns (e.g. `"digit"`). */
    val kinds: Map<String, MotionHooks> get() = emptyMap()

    /** Motion hooks for kinds this plugin moves without owning (e.g. `"text"`). */
    val animate: Map<String, MotionHooks> get() = emptyMap()

    /**
     * Decoration hooks that run alongside whichever hook moves a segment (`kind` or `"*"`).
     *
     * When a decoration and the winning hook animate the same property, values compose (offsets
     * add; alpha and scale multiply) and the winning hook's timing applies. [MotionTrackScope.discard]
     * is ignored inside decorations.
     */
    val decorate: Map<String, MotionHooks> get() = emptyMap()

    /** Pure per-morph setup, run once before any segment hooks; result is passed as [MotionContext.state]. */
    fun prepare(context: MorphPrepareContext): Any? = null

    /**
     * Optional map of `enterSegmentId -> exitSegmentId` for segments this plugin plans to pair
     * into a single strip, so reading-order `arriving`/`leaving` counts exclude them when this
     * plugin's `enter` hook is not shadowed. Actual exit removal still requires the winning
     * `enter` plan to install a [StripTrack] with [StripTrack.claimedExitId].
     */
    fun pairedEntries(state: Any?): Map<Long, Long> = emptyMap()
}

/** Reusable per-hook accumulator so hook calls allocate nothing. */
internal class TrackDeclaration(override val context: MotionContext) : MotionTrackScope {
    var passed: Boolean = false
    var discarded: Boolean = false

    override var delay: Duration = Duration.ZERO
    override var trackEase: MorphEase? = null
    internal var rawTrackDuration: Duration = UNSET_DURATION
    override var trackDuration: Duration?
        get() = if (rawTrackDuration == UNSET_DURATION) null else rawTrackDuration
        set(value) { rawTrackDuration = value ?: UNSET_DURATION }
    override var clip: Boolean = false

    var hasOffsetX: Boolean = false
    var offsetX: Float = 0f
    var offsetXDelay: Duration = UNSET_DURATION
    var offsetXEase: MorphEase? = null
    var offsetXDuration: Duration = UNSET_DURATION

    var hasOffsetY: Boolean = false
    var offsetY: Float = 0f
    var offsetYDelay: Duration = UNSET_DURATION
    var offsetYEase: MorphEase? = null
    var offsetYDuration: Duration = UNSET_DURATION

    var hasAlpha: Boolean = false
    var alpha: Float = 1f
    var alphaDelay: Duration = UNSET_DURATION
    var alphaEase: MorphEase? = null
    var alphaDuration: Duration = UNSET_DURATION

    var hasScale: Boolean = false
    var scale: Float = 1f
    var scaleDelay: Duration = UNSET_DURATION
    var scaleEase: MorphEase? = null
    var scaleDuration: Duration = UNSET_DURATION

    var strip: StripTrack? = null
    var stripDelay: Duration = UNSET_DURATION
    var stripEase: MorphEase? = null
    var stripDuration: Duration = UNSET_DURATION

    var hasSlide: Boolean = false
    var slideDelay: Duration = UNSET_DURATION
    var slideEase: MorphEase? = null
    var slideDuration: Duration = UNSET_DURATION

    val hasAnyEffect: Boolean
        get() = clip || hasOffsetX || hasOffsetY || hasAlpha || hasScale || strip != null || hasSlide

    fun reset() {
        passed = false
        discarded = false
        delay = Duration.ZERO
        trackEase = null
        rawTrackDuration = UNSET_DURATION
        clip = false
        hasOffsetX = false; offsetX = 0f; offsetXDelay = UNSET_DURATION; offsetXEase = null; offsetXDuration = UNSET_DURATION
        hasOffsetY = false; offsetY = 0f; offsetYDelay = UNSET_DURATION; offsetYEase = null; offsetYDuration = UNSET_DURATION
        hasAlpha = false; alpha = 1f; alphaDelay = UNSET_DURATION; alphaEase = null; alphaDuration = UNSET_DURATION
        hasScale = false; scale = 1f; scaleDelay = UNSET_DURATION; scaleEase = null; scaleDuration = UNSET_DURATION
        strip = null; stripDelay = UNSET_DURATION; stripEase = null; stripDuration = UNSET_DURATION
        hasSlide = false; slideDelay = UNSET_DURATION; slideEase = null; slideDuration = UNSET_DURATION
    }

    override fun from(
        offsetX: Float,
        offsetY: Float,
        alpha: Float,
        scale: Float,
        delay: Duration,
        ease: MorphEase?,
        duration: Duration,
    ) {
        if (context.phase == MorphPhase.EXIT) return
        recordTracks(offsetX, offsetY, alpha, scale, delay, ease, duration)
    }

    override fun to(
        offsetX: Float,
        offsetY: Float,
        alpha: Float,
        scale: Float,
        delay: Duration,
        ease: MorphEase?,
        duration: Duration,
    ) {
        if (context.phase != MorphPhase.EXIT) return
        recordTracks(offsetX, offsetY, alpha, scale, delay, ease, duration)
    }

    private fun recordTracks(
        offsetX: Float,
        offsetY: Float,
        alpha: Float,
        scale: Float,
        delay: Duration,
        ease: MorphEase?,
        duration: Duration,
    ) {
        if (!offsetX.isNaN()) {
            hasOffsetX = true
            this.offsetX = offsetX
            offsetXDelay = delay
            offsetXEase = ease
            offsetXDuration = duration
        }
        if (!offsetY.isNaN()) {
            hasOffsetY = true
            this.offsetY = offsetY
            offsetYDelay = delay
            offsetYEase = ease
            offsetYDuration = duration
        }
        if (!alpha.isNaN()) {
            hasAlpha = true
            this.alpha = alpha
            alphaDelay = delay
            alphaEase = ease
            alphaDuration = duration
        }
        if (!scale.isNaN()) {
            hasScale = true
            this.scale = scale
            scaleDelay = delay
            scaleEase = ease
            scaleDuration = duration
        }
    }

    override fun strip(
        glyphs: List<String>,
        direction: Int,
        fromProgress: Float,
        initialVelocity: Float,
        fromX: Float,
        fromY: Float,
        claimedExitId: Long?,
        delay: Duration,
        ease: MorphEase?,
        duration: Duration,
    ) {
        if (context.phase == MorphPhase.EXIT) return
        strip = StripTrack(glyphs, direction, fromProgress, initialVelocity, fromX, fromY, claimedExitId)
        stripDelay = delay
        stripEase = ease
        stripDuration = duration
    }

    override fun slide(delay: Duration, ease: MorphEase?, duration: Duration) {
        if (context.phase != MorphPhase.PERSIST) return
        hasSlide = true
        slideDelay = delay
        slideEase = ease
        slideDuration = duration
    }

    override fun discard() {
        if (context.phase == MorphPhase.EXIT) {
            discarded = true
        }
    }

    override fun pass() {
        passed = true
    }
}

/**
 * Merged track plan for one segment (winning motion hook plus any matching decorations).
 *
 * Offsets compose additively, alpha and scale compose multiplicatively, and clip ORs.
 * When a decoration animates a property already declared by the winning hook (or an earlier
 * decoration), the values compose and the earlier (winning hook's) timing applies.
 * [TrackDeclaration.discarded] is ignored when merging a decoration.
 */
internal class MotionTrackPlan {
    var handled: Boolean = false
    var decorated: Boolean = false
    var discarded: Boolean = false
    var clip: Boolean = false

    var hasOffsetX: Boolean = false
    var offsetX: Float = 0f
    var offsetXDelay: Duration = Duration.ZERO
    var offsetXEase: MorphEase? = null
    var offsetXDuration: Duration = UNSET_DURATION

    var hasOffsetY: Boolean = false
    var offsetY: Float = 0f
    var offsetYDelay: Duration = Duration.ZERO
    var offsetYEase: MorphEase? = null
    var offsetYDuration: Duration = UNSET_DURATION

    var hasAlpha: Boolean = false
    var alpha: Float = 1f
    var alphaDelay: Duration = Duration.ZERO
    var alphaEase: MorphEase? = null
    var alphaDuration: Duration = UNSET_DURATION

    var hasScale: Boolean = false
    var scale: Float = 1f
    var scaleDelay: Duration = Duration.ZERO
    var scaleEase: MorphEase? = null
    var scaleDuration: Duration = UNSET_DURATION

    var strip: StripTrack? = null
    var stripDelay: Duration = Duration.ZERO
    var stripEase: MorphEase? = null
    var stripDuration: Duration = UNSET_DURATION

    var hasSlide: Boolean = false
    var slideDelay: Duration = Duration.ZERO
    var slideEase: MorphEase? = null
    var slideDuration: Duration = UNSET_DURATION

    fun reset() {
        handled = false
        decorated = false
        discarded = false
        clip = false
        hasOffsetX = false; offsetX = 0f; offsetXDelay = Duration.ZERO; offsetXEase = null; offsetXDuration = UNSET_DURATION
        hasOffsetY = false; offsetY = 0f; offsetYDelay = Duration.ZERO; offsetYEase = null; offsetYDuration = UNSET_DURATION
        hasAlpha = false; alpha = 1f; alphaDelay = Duration.ZERO; alphaEase = null; alphaDuration = UNSET_DURATION
        hasScale = false; scale = 1f; scaleDelay = Duration.ZERO; scaleEase = null; scaleDuration = UNSET_DURATION
        strip = null; stripDelay = Duration.ZERO; stripEase = null; stripDuration = UNSET_DURATION
        hasSlide = false; slideDelay = Duration.ZERO; slideEase = null; slideDuration = UNSET_DURATION
    }

    fun merge(decl: TrackDeclaration, isDecoration: Boolean) {
        if (decl.passed) return
        if (isDecoration) {
            if (!decl.hasAnyEffect) return
            decorated = true
        } else {
            handled = true
            if (decl.discarded) {
                discarded = true
                return
            }
        }
        if (decl.clip) clip = true

        if (decl.hasOffsetX) {
            val fresh = !hasOffsetX
            offsetX = if (fresh) decl.offsetX else offsetX + decl.offsetX
            hasOffsetX = true
            if (fresh) {
                offsetXDelay = resolveDelay(decl.offsetXDelay, decl.delay)
                offsetXEase = decl.offsetXEase ?: decl.trackEase
                offsetXDuration = resolveDuration(decl.offsetXDuration, decl.rawTrackDuration)
            }
        }
        if (decl.hasOffsetY) {
            val fresh = !hasOffsetY
            offsetY = if (fresh) decl.offsetY else offsetY + decl.offsetY
            hasOffsetY = true
            if (fresh) {
                offsetYDelay = resolveDelay(decl.offsetYDelay, decl.delay)
                offsetYEase = decl.offsetYEase ?: decl.trackEase
                offsetYDuration = resolveDuration(decl.offsetYDuration, decl.rawTrackDuration)
            }
        }
        if (decl.hasAlpha) {
            val fresh = !hasAlpha
            alpha = if (fresh) decl.alpha else alpha * decl.alpha
            hasAlpha = true
            if (fresh) {
                alphaDelay = resolveDelay(decl.alphaDelay, decl.delay)
                alphaEase = decl.alphaEase ?: decl.trackEase
                alphaDuration = resolveDuration(decl.alphaDuration, decl.rawTrackDuration)
            }
        }
        if (decl.hasScale) {
            val fresh = !hasScale
            scale = if (fresh) decl.scale else scale * decl.scale
            hasScale = true
            if (fresh) {
                scaleDelay = resolveDelay(decl.scaleDelay, decl.delay)
                scaleEase = decl.scaleEase ?: decl.trackEase
                scaleDuration = resolveDuration(decl.scaleDuration, decl.rawTrackDuration)
            }
        }
        val declStrip = decl.strip
        if (declStrip != null && strip == null) {
            strip = declStrip
            stripDelay = resolveDelay(decl.stripDelay, decl.delay)
            stripEase = decl.stripEase ?: decl.trackEase
            stripDuration = resolveDuration(decl.stripDuration, decl.rawTrackDuration)
        }
        if (decl.hasSlide && !hasSlide) {
            hasSlide = true
            slideDelay = resolveDelay(decl.slideDelay, decl.delay)
            slideEase = decl.slideEase ?: decl.trackEase
            slideDuration = resolveDuration(decl.slideDuration, decl.rawTrackDuration)
        }
    }

    private fun resolveDelay(propDelay: Duration, hookDelay: Duration): Duration =
        if (propDelay != UNSET_DURATION) propDelay else hookDelay

    private fun resolveDuration(propDuration: Duration, hookDuration: Duration): Duration =
        if (propDuration != UNSET_DURATION) propDuration else hookDuration
}

/**
 * Resolves motion hooks and decorations for a list of [MorphPlugin]s.
 *
 * Lookup order matches upstream torph:
 * 1. First plugin in list order that has an `animate[kind]` or owned `kinds[kind]` hook handles
 *    the segment (even if it declares no tracks, which means "handled, no motion"), unless that
 *    hook calls [MotionTrackScope.pass] to defer to the next plugin and then to the bare engine.
 * 2. Unless the winning hook called [MotionTrackScope.discard], every plugin's `decorate[kind]`
 *    and `decorate["*"]` hooks run in list order and compose with the winning tracks.
 */
internal class MotionPipeline {
    private val context = MotionContext()
    private val declaration = TrackDeclaration(context)
    private val plan = MotionTrackPlan()

    private var activePlugins: List<MorphPlugin> = emptyList()
    private var kindOwners: Map<String, MorphPlugin> = emptyMap()
    private var pluginStates: Array<Any?> = emptyArray()

    internal val hasActiveSnapshotLookup: Boolean get() = context.snapshotLookup != null

    fun beginMorph(
        plugins: List<MorphPlugin>,
        prepareContext: MorphPrepareContext,
        snapshotLookup: (Long) -> SegmentSnapshot?,
    ) {
        if (activePlugins !== plugins && activePlugins != plugins) {
            activePlugins = plugins
            kindOwners = buildKindOwners(plugins)
        }
        if (pluginStates.size < plugins.size) {
            pluginStates = arrayOfNulls(plugins.size)
        }
        context.duration = prepareContext.duration
        context.ease = prepareContext.ease
        context.snapshotLookup = snapshotLookup
        for (i in plugins.indices) {
            pluginStates[i] = plugins[i].prepare(prepareContext)
        }
    }

    fun endMorph() {
        context.snapshotLookup = null
        for (i in activePlugins.indices) {
            pluginStates[i] = null
        }
    }

    /**
     * Collects enter/exit segment IDs that unshadowed plugins plan to pair into strips, so
     * reading-order `arriving`/`leaving` counts exclude paired strip digits.
     */
    fun collectPlannedPairs(
        enters: List<Segment>,
        outEnterIds: MutableSet<Long>,
        outExitIds: MutableSet<Long>,
    ) {
        outEnterIds.clear()
        outExitIds.clear()
        val plugins = activePlugins
        for (pIdx in plugins.indices) {
            val pairs = plugins[pIdx].pairedEntries(pluginStates[pIdx])
            if (pairs.isEmpty()) continue
            val provider = plugins[pIdx]
            for (i in enters.indices) {
                val seg = enters[i]
                val exitId = pairs[seg.id] ?: continue
                if (firstEnterHookPlugin(seg.kind.toKindKey()) === provider) {
                    outEnterIds.add(seg.id)
                    outExitIds.add(exitId)
                }
            }
        }
    }

    private fun firstEnterHookPlugin(kind: String): MorphPlugin? {
        val owner = kindOwners[kind]
        val plugins = activePlugins
        for (i in plugins.indices) {
            val plugin = plugins[i]
            if (plugin.animate[kind]?.enter != null) return plugin
            if (owner === plugin && plugin.kinds[kind]?.enter != null) return plugin
        }
        return null
    }

    fun resolve(
        phase: MorphPhase,
        segment: Segment,
        target: Offset,
        cell: Rect,
        currentPosition: Offset,
        index: Int,
        arriving: Int,
        leaving: Int,
        was: String? = null,
    ): MotionTrackPlan {
        val kind = segment.kind.toKindKey()
        context.phase = phase
        context.segment = segment
        context.kind = kind
        context.target = target
        context.cell = cell
        context.currentPosition = currentPosition
        context.delta = Offset(currentPosition.x - target.x, currentPosition.y - target.y)
        context.was = was
        context.index = index
        context.arriving = arriving
        context.leaving = leaving
        plan.reset()

        val plugins = activePlugins
        val owner = kindOwners[kind]
        // 1. Primary motion hook: first plugin with a hook for this kind handles it unless it calls pass().
        // `animate` takes priority over `kinds`, hook by hook, as in upstream torph.
        for (i in plugins.indices) {
            val plugin = plugins[i]
            val animateHook = plugin.animate[kind]?.forPhase(phase)
            if (animateHook != null && runHook(animateHook, pluginStates[i], isDecoration = false)) {
                break
            }
            if (owner === plugin) {
                val kindHook = plugin.kinds[kind]?.forPhase(phase)
                if (kindHook != null && runHook(kindHook, pluginStates[i], isDecoration = false)) {
                    break
                }
            }
        }

        // 2. Decorations run alongside whichever hook moved the segment, unless discarded.
        if (!plan.discarded) {
            for (i in plugins.indices) {
                val plugin = plugins[i]
                val kindDec = plugin.decorate[kind]?.forPhase(phase)
                if (kindDec != null) {
                    runHook(kindDec, pluginStates[i], isDecoration = true)
                }
                val anyDec = plugin.decorate[MorphKinds.ANY]?.forPhase(phase)
                if (anyDec != null) {
                    runHook(anyDec, pluginStates[i], isDecoration = true)
                }
            }
        }

        return plan
    }

    private fun runHook(hook: MotionHook, pluginState: Any?, isDecoration: Boolean): Boolean {
        context.state = pluginState
        declaration.reset()
        declaration.hook()
        if (declaration.passed) return false
        plan.merge(declaration, isDecoration)
        return true
    }

    private fun buildKindOwners(plugins: List<MorphPlugin>): Map<String, MorphPlugin> {
        var owners: HashMap<String, MorphPlugin>? = null
        for (plugin in plugins) {
            if (plugin.kinds.isEmpty()) continue
            val map = owners ?: HashMap<String, MorphPlugin>().also { owners = it }
            for (kind in plugin.kinds.keys) {
                map[kind] = plugin
            }
        }
        return owners ?: emptyMap()
    }
}

/** Resolves a channel's [FloatAnimationSpec], reusing [defaultSpec] when no override is set. */
internal fun resolveChannelSpec(
    easeOverride: MorphEase?,
    durationOverride: Duration,
    defaultSpec: FloatAnimationSpec,
    opts: MorphOptions,
    threshold: Float,
): FloatAnimationSpec {
    if (easeOverride == null && durationOverride == UNSET_DURATION) return defaultSpec
    val ease = easeOverride ?: opts.ease
    val duration = if (durationOverride == UNSET_DURATION) opts.duration else durationOverride
    return ease.toFloatSpec(duration, threshold)
}
