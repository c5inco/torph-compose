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

/** Read-only screen state of a live segment from the previous morph. */
internal data class SegmentSnapshot(
    val segment: Segment,
    val x: Float,
    val y: Float,
    val alpha: Float,
    val scale: Float,
    val activeStrip: StripSnapshot?,
)

/** Declarative glyph strip track (e.g. an odometer roll through intermediate digits). */
internal class StripTrack(
    val glyphs: List<String>,
    val direction: Int,
    val fromProgress: Float = 0f,
    val initialVelocity: Float = 0f,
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
    var index: Int = 0
        internal set
    var arriving: Int = 0
        internal set
    var leaving: Int = 0
        internal set
    var duration: Duration = Duration.ZERO
        internal set
    var ease: MorphEase = MorphEase.Curve()
        internal set
    var state: Any? = null
        internal set

    internal var snapshotLookup: ((Long) -> SegmentSnapshot?)? = null

    /** Read-only screen state of a live segment from the previous morph, if still present. */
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
 * A hook declares which properties start or end away from rest (with optional delay, easing, and
 * duration), or declares nothing to fall through to the next plugin and then to the bare engine.
 */
internal interface MotionTrackScope {
    val context: MotionContext
    val phase: MorphPhase get() = context.phase
    val segment: Segment get() = context.segment
    val kind: String get() = context.kind
    val target: Offset get() = context.target
    val cell: Rect get() = context.cell
    val currentPosition: Offset get() = context.currentPosition
    val index: Int get() = context.index
    val arriving: Int get() = context.arriving
    val leaving: Int get() = context.leaving
    val state: Any? get() = context.state

    /** Hook-level default delay for tracks declared in this hook. */
    var delay: Duration

    /** Hook-level default easing override for tracks declared in this hook (`null` = morph's ease). */
    var ease: MorphEase?

    /** Hook-level default duration override for tracks declared in this hook (`null` = morph's duration). */
    var duration: Duration?

    /** Clip this segment to its cell via [MorphOptions.clip]. */
    var clip: Boolean

    fun snapshot(id: Long): SegmentSnapshot? = context.snapshot(id)

    fun stagger(step: Float, cap: Float = 1f / 3f): Duration = context.stagger(step, cap)

    /**
     * Declare starting values away from rest (for `enter` or `persist`).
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
     * Declare ending values away from rest (for `exit`).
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

    /** Declare a glyph strip track that scrolls through [glyphs] in [direction] (`+1` or `-1`). */
    fun strip(
        glyphs: List<String>,
        direction: Int,
        fromProgress: Float = 0f,
        initialVelocity: Float = 0f,
        delay: Duration = UNSET_DURATION,
        ease: MorphEase? = null,
        duration: Duration = UNSET_DURATION,
    )

    /** Claim a `persist` slide with optional custom timing without adding extra offsets. */
    fun slide(
        delay: Duration = UNSET_DURATION,
        ease: MorphEase? = null,
        duration: Duration = UNSET_DURATION,
    )

    /**
     * Handle this segment with no tracks (blocking lower-priority plugins).
     * On `exit`, removes the segment immediately and skips decorations.
     */
    fun discard()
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

    /** Optional default ease when the caller does not override it. */
    val ease: MorphEase? get() = null

    /** Motion hooks for kinds this plugin owns (e.g. `"digit"`). */
    val kinds: Map<String, MotionHooks> get() = emptyMap()

    /** Motion hooks for kinds this plugin moves without owning (e.g. `"text"`). */
    val animate: Map<String, MotionHooks> get() = emptyMap()

    /** Decoration hooks that run alongside whichever hook moves a segment (`kind` or `"*"`). */
    val decorate: Map<String, MotionHooks> get() = emptyMap()

    /** Pure per-morph setup, run once before any segment hooks; result is passed as [MotionContext.state]. */
    fun prepare(context: MorphPrepareContext): Any? = null
}

/** Reusable per-hook accumulator so hook calls allocate nothing. */
internal class TrackDeclaration(override val context: MotionContext) : MotionTrackScope {
    var handled: Boolean = false
    var discarded: Boolean = false

    override var delay: Duration = Duration.ZERO
    override var ease: MorphEase? = null
    internal var rawDuration: Duration = UNSET_DURATION
    override var duration: Duration?
        get() = if (rawDuration == UNSET_DURATION) null else rawDuration
        set(value) { rawDuration = value ?: UNSET_DURATION }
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

    fun reset() {
        handled = false
        discarded = false
        delay = Duration.ZERO
        ease = null
        rawDuration = UNSET_DURATION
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
    ) = recordTracks(offsetX, offsetY, alpha, scale, delay, ease, duration)

    override fun to(
        offsetX: Float,
        offsetY: Float,
        alpha: Float,
        scale: Float,
        delay: Duration,
        ease: MorphEase?,
        duration: Duration,
    ) = recordTracks(offsetX, offsetY, alpha, scale, delay, ease, duration)

    private fun recordTracks(
        offsetX: Float,
        offsetY: Float,
        alpha: Float,
        scale: Float,
        delay: Duration,
        ease: MorphEase?,
        duration: Duration,
    ) {
        handled = true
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
        delay: Duration,
        ease: MorphEase?,
        duration: Duration,
    ) {
        handled = true
        strip = StripTrack(glyphs, direction, fromProgress, initialVelocity)
        stripDelay = delay
        stripEase = ease
        stripDuration = duration
    }

    override fun slide(delay: Duration, ease: MorphEase?, duration: Duration) {
        handled = true
        hasSlide = true
        slideDelay = delay
        slideEase = ease
        slideDuration = duration
    }

    override fun discard() {
        handled = true
        discarded = true
    }
}

/**
 * Merged track plan for one segment (winning motion hook plus any matching decorations).
 * Offsets compose additively; alpha and scale compose multiplicatively; clip ORs.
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
        if (!decl.handled) return
        if (isDecoration) decorated = true else handled = true
        if (decl.discarded) {
            discarded = true
            return
        }
        if (decl.clip) clip = true

        if (decl.hasOffsetX) {
            val fresh = !hasOffsetX
            offsetX = if (fresh) decl.offsetX else offsetX + decl.offsetX
            hasOffsetX = true
            val d = resolveDelay(decl.offsetXDelay, decl.delay)
            val e = decl.offsetXEase ?: decl.ease
            val dur = resolveDuration(decl.offsetXDuration, decl.rawDuration)
            if (fresh || d != Duration.ZERO) offsetXDelay = d
            if (fresh || e != null) offsetXEase = e
            if (fresh || dur != UNSET_DURATION) offsetXDuration = dur
        }
        if (decl.hasOffsetY) {
            val fresh = !hasOffsetY
            offsetY = if (fresh) decl.offsetY else offsetY + decl.offsetY
            hasOffsetY = true
            val d = resolveDelay(decl.offsetYDelay, decl.delay)
            val e = decl.offsetYEase ?: decl.ease
            val dur = resolveDuration(decl.offsetYDuration, decl.rawDuration)
            if (fresh || d != Duration.ZERO) offsetYDelay = d
            if (fresh || e != null) offsetYEase = e
            if (fresh || dur != UNSET_DURATION) offsetYDuration = dur
        }
        if (decl.hasAlpha) {
            val fresh = !hasAlpha
            alpha = if (fresh) decl.alpha else alpha * decl.alpha
            hasAlpha = true
            val d = resolveDelay(decl.alphaDelay, decl.delay)
            val e = decl.alphaEase ?: decl.ease
            val dur = resolveDuration(decl.alphaDuration, decl.rawDuration)
            if (fresh || d != Duration.ZERO) alphaDelay = d
            if (fresh || e != null) alphaEase = e
            if (fresh || dur != UNSET_DURATION) alphaDuration = dur
        }
        if (decl.hasScale) {
            val fresh = !hasScale
            scale = if (fresh) decl.scale else scale * decl.scale
            hasScale = true
            val d = resolveDelay(decl.scaleDelay, decl.delay)
            val e = decl.scaleEase ?: decl.ease
            val dur = resolveDuration(decl.scaleDuration, decl.rawDuration)
            if (fresh || d != Duration.ZERO) scaleDelay = d
            if (fresh || e != null) scaleEase = e
            if (fresh || dur != UNSET_DURATION) scaleDuration = dur
        }
        val declStrip = decl.strip
        if (declStrip != null) {
            strip = declStrip
            stripDelay = resolveDelay(decl.stripDelay, decl.delay)
            stripEase = decl.stripEase ?: decl.ease
            stripDuration = resolveDuration(decl.stripDuration, decl.rawDuration)
        }
        if (decl.hasSlide) {
            val fresh = !hasSlide
            hasSlide = true
            val d = resolveDelay(decl.slideDelay, decl.delay)
            val e = decl.slideEase ?: decl.ease
            val dur = resolveDuration(decl.slideDuration, decl.rawDuration)
            if (fresh || d != Duration.ZERO) slideDelay = d
            if (fresh || e != null) slideEase = e
            if (fresh || dur != UNSET_DURATION) slideDuration = dur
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
 * 1. First plugin in list order whose `animate[kind]` or owned `kinds[kind]` hook declares tracks
 *    wins. A hook that declares nothing falls through to the next plugin, then to the bare engine.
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
        for (i in plugins.indices) {
            pluginStates[i] = plugins[i].prepare(prepareContext)
        }
        context.duration = prepareContext.duration
        context.ease = prepareContext.ease
        context.snapshotLookup = snapshotLookup
    }

    fun endMorph() {
        context.snapshotLookup = null
        for (i in activePlugins.indices) {
            pluginStates[i] = null
        }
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
    ): MotionTrackPlan {
        val kind = segment.kind.toKindKey()
        context.phase = phase
        context.segment = segment
        context.kind = kind
        context.target = target
        context.cell = cell
        context.currentPosition = currentPosition
        context.index = index
        context.arriving = arriving
        context.leaving = leaving
        plan.reset()

        val plugins = activePlugins
        val owner = kindOwners[kind]
        // 1. Primary motion hook: first plugin in list order that handles this segment wins.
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
        if (!declaration.handled) return false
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
