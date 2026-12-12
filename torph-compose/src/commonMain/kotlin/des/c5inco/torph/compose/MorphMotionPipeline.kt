package des.c5inco.torph.compose

import androidx.compose.animation.core.FloatAnimationSpec
import androidx.compose.animation.core.FloatTweenSpec
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import des.c5inco.torph.core.Segment
import des.c5inco.torph.core.SegmentKind
import kotlin.math.abs
import kotlin.time.Duration

/** How far a final keyframe on enter or persist may be from rest, as rounding, before it is rejected. */
private const val REST_TOLERANCE = 1e-4f

/** Sentinel for an unset [Duration] without boxing. */
internal val UNSET_DURATION: Duration = -Duration.INFINITE

internal fun SegmentKind.toKindKey(): String = when (this) {
    SegmentKind.TEXT -> MorphKinds.TEXT
    SegmentKind.DIGIT -> MorphKinds.DIGIT
    SegmentKind.NUMBER_SYMBOL -> MorphKinds.SYMBOL
    SegmentKind.NEWLINE -> MorphKinds.TEXT
}

/** The animated properties a hook declares, as indices into a plan's tracks. */
internal object Prop {
    const val OFFSET_X: Int = 0
    const val OFFSET_Y: Int = 1
    const val ALPHA: Int = 2
    const val SCALE: Int = 3
    const val SCALE_X: Int = 4
    const val SCALE_Y: Int = 5
    const val ROTATION: Int = 6
    const val CARET: Int = 7
    const val MOVER_X: Int = 8
    const val MOVER_Y: Int = 9
    const val COUNT: Int = 10

    /** Offsets, rotation and the caret rest at 0 and add when composed; the rest rest at 1 and multiply. */
    fun additive(p: Int): Boolean = isPosition(p) || p >= ROTATION
    fun rest(p: Int): Float = if (additive(p)) 0f else 1f
    fun isPosition(p: Int): Boolean = p == OFFSET_X || p == OFFSET_Y

    fun name(p: Int): String = when (p) {
        OFFSET_X -> "offsetX"
        OFFSET_Y -> "offsetY"
        ALPHA -> "alpha"
        SCALE -> "scale"
        SCALE_X -> "scaleX"
        SCALE_Y -> "scaleY"
        ROTATION -> "rotation"
        CARET -> "caret"
        MOVER_X -> "moverX"
        else -> "moverY"
    }

    /** Bits of the properties only [LiveSegment.motion] holds. */
    const val EXTENDED_MASK: Int = (1 shl COUNT) - (1 shl SCALE_X)
}

/** Runs [block] for each property whose bit is set in [mask], lowest first. */
internal inline fun forEachProp(mask: Int, block: (Int) -> Unit) {
    var m = mask
    while (m != 0) {
        val p = Integer.numberOfTrailingZeros(m)
        block(p)
        m = m and (m - 1)
    }
}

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

/**
 * One property's track: a single value away from rest ([value]) or keyframes ([frameCount] > 0),
 * with its timing. Reused between hooks, so nothing here outlives a morph.
 */
internal class PropTrack(private val unsetDelay: Duration, private val restValue: Float) {
    var has: Boolean = false
    var value: Float = restValue
    var delay: Duration = unsetDelay
    var ease: MorphEase? = null
    var duration: Duration = UNSET_DURATION
    var frameCount: Int = 0
    var offsets: FloatArray = EMPTY
    var values: FloatArray = EMPTY
    /** Which `keyframes` call last wrote frames here, so a second call replaces rather than appends. */
    var stamp: Int = 0

    val keyframed: Boolean get() = frameCount > 0

    fun reset() {
        has = false; value = restValue; delay = unsetDelay; ease = null; duration = UNSET_DURATION; frameCount = 0
    }

    fun addFrame(offset: Float, v: Float) {
        if (frameCount == offsets.size) {
            val size = maxOf(4, frameCount * 2)
            offsets = offsets.copyOf(size)
            values = values.copyOf(size)
        }
        offsets[frameCount] = offset
        values[frameCount] = v
        frameCount++
    }

    fun copyFrom(other: PropTrack) {
        has = other.has; value = other.value; delay = other.delay; ease = other.ease; duration = other.duration
        frameCount = 0
        for (i in 0 until other.frameCount) addFrame(other.offsets[i], other.values[i])
    }

    private companion object {
        val EMPTY = FloatArray(0)
    }
}

/**
 * How far each staying segment moved in this morph, its old resting place minus its new one, for
 * [MotionTrackScope.delta] on enter and exit. Filled by the engine on the plugin path only; sorted by
 * text offset on the first `delta` read, then searched by bisection.
 */
internal class AnchorDeltas {
    private var size = 0
    private var dx = FloatArray(0)
    private var dy = FloatArray(0)
    /** Per side, `textIndex shl 32 or entry`, sorted once a hook reads `delta`. */
    private var byOld = LongArray(0)
    private var byNew = LongArray(0)
    private var sorted = true

    fun clear() { size = 0; sorted = true }

    fun add(oldTextIndex: Int, newTextIndex: Int, deltaX: Float, deltaY: Float) {
        if (size == dx.size) {
            val n = maxOf(8, size * 2)
            byOld = byOld.copyOf(n); byNew = byNew.copyOf(n); dx = dx.copyOf(n); dy = dy.copyOf(n)
        }
        byOld[size] = (oldTextIndex.toLong() shl 32) or size.toLong()
        byNew[size] = (newTextIndex.toLong() shl 32) or size.toLong()
        dx[size] = deltaX; dy[size] = deltaY
        size++
        sorted = false
    }

    /** The nearest staying segment before [textIndex] in the new text, else after it. */
    fun forEnter(textIndex: Int): Offset {
        val i = nearest(byNew, textIndex, preferBefore = true)
        return if (i < 0) Offset.Zero else Offset(dx[i], dy[i])
    }

    /** The nearest staying segment after [textIndex] in the old text, else before it, as new minus old. */
    fun forExit(textIndex: Int): Offset {
        val i = nearest(byOld, textIndex, preferBefore = false)
        return if (i < 0) Offset.Zero else Offset(-dx[i], -dy[i])
    }

    private fun nearest(keys: LongArray, t: Int, preferBefore: Boolean): Int {
        if (size == 0) return -1
        if (!sorted) {
            java.util.Arrays.sort(byOld, 0, size)
            java.util.Arrays.sort(byNew, 0, size)
            sorted = true
        }
        // First key at or past t; a staying segment never shares an arriving or leaving one's offset.
        var lo = 0
        var hi = size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if ((keys[mid] shr 32) < t) lo = mid + 1 else hi = mid
        }
        val before = lo - 1
        var after = lo
        if (after < size && (keys[after] shr 32).toInt() == t) after++
        val pick = if (preferBefore) (if (before >= 0) before else after) else (if (after < size) after else before)
        return if (pick in 0 until size) (keys[pick] and 0xFFFFFFFFL).toInt() else -1
    }
}

/**
 * Read-only context for a single segment's hook invocation.
 *
 * Reused across segments inside one morph to avoid per-segment allocations; hooks are synchronous
 * and must not retain a reference to this instance.
 */
internal class MotionContext {
    var phase: MorphPhase = MorphPhase.ENTER
    private var _segment: Segment? = null
    var segment: Segment
        get() = checkNotNull(_segment) { "MotionContext.segment is only valid during a hook call" }
        set(value) { _segment = value }
    var kind: String = MorphKinds.TEXT
    var target: Offset = Offset.Zero
    var cell: Rect = Rect.Zero
    var lineClear = 0f
    var currentPosition: Offset = Offset.Zero
    /** A staying segment's `currentPosition - target`. */
    var persistDelta: Offset = Offset.Zero
    var anchors: AnchorDeltas? = null
    var was: String? = null
    var index: Int = 0
    var arriving: Int = 0
    var leaving: Int = 0
    var duration: Duration = Duration.ZERO
    var ease: MorphEase = MorphEase.Curve()
    var state: Any? = null
    var em: Float = 0f
    var density: Density = UnitDensity

    internal var snapshotLookup: ((Long) -> SegmentSnapshot?)? = null

    val delta: Offset
        get() = when (phase) {
            MorphPhase.PERSIST -> persistDelta
            MorphPhase.ENTER -> anchors?.forEnter(segment.index) ?: Offset.Zero
            MorphPhase.EXIT -> anchors?.forExit(segment.index) ?: Offset.Zero
        }

    /** Frozen pre-morph screen state of a live segment from the previous morph, if present. */
    fun snapshot(id: Long): SegmentSnapshot? = snapshotLookup?.invoke(id)

    fun toPx(unit: TextUnit): Float = when {
        unit.isEm -> unit.value * em
        unit.isSp -> with(density) { unit.toPx() }
        else -> 0f
    }

    /** Drops every per-morph reference so nothing outlives the morph. */
    fun clear() {
        _segment = null
        kind = MorphKinds.TEXT
        target = Offset.Zero
        cell = Rect.Zero
        currentPosition = Offset.Zero
        persistDelta = Offset.Zero
        anchors = null
        was = null
        index = 0
        arriving = 0
        leaving = 0
        state = null
        snapshotLookup = null
        density = UnitDensity
    }

    private companion object {
        val UnitDensity = Density(1f)
    }
}

/** Reusable per-hook accumulator so hook calls allocate nothing beyond what they declare. */
internal class TrackDeclaration(val context: MotionContext) : MotionTrackScope {
    /** True only while a hook runs on this scope. */
    var running: Boolean = false
    var passed: Boolean = false
    override var slotted = false
    var decoration = false
    private var fadeRemoval = false
    override var removeOnFade: Boolean
        get() = fadeRemoval
        set(value) { checkRunning(); fadeRemoval = value && context.phase == MorphPhase.EXIT }
    var discarded: Boolean = false

    val props: Array<PropTrack> = Array(Prop.COUNT) { PropTrack(UNSET_DURATION, Prop.rest(it)) }
    /** Bit per property in [props] this hook touched, so resetting and merging skip the rest. */
    var mask: Int = 0

    // The public setters check the hook still runs; the engine resets the backing fields.
    private var delayValue: Duration = Duration.ZERO
    override var delay: Duration
        get() = delayValue
        set(value) { checkRunning(); delayValue = value }
    private var trackEaseValue: MorphEase? = null
    override var trackEase: MorphEase?
        get() = trackEaseValue
        set(value) { checkRunning(); trackEaseValue = value }
    internal var rawTrackDuration: Duration = UNSET_DURATION
    override var trackDuration: Duration?
        get() = if (rawTrackDuration == UNSET_DURATION) null else rawTrackDuration
        set(value) { checkRunning(); rawTrackDuration = value ?: UNSET_DURATION }
    private var clipValue: Boolean = false
    override var clip: Boolean
        get() = clipValue
        set(value) { checkRunning(); clipValue = value }

    var originSet: Boolean = false
    private var originValue: TransformOrigin = TransformOrigin.Center
    override var origin: TransformOrigin
        get() = originValue
        set(value) { checkRunning(); originValue = value; originSet = true }

    var strip: StripTrack? = null
    var stripDelay: Duration = UNSET_DURATION
    var stripEase: MorphEase? = null
    var stripDuration: Duration = UNSET_DURATION

    var hasSlide: Boolean = false
    var slideDelay: Duration = UNSET_DURATION
    var slideEase: MorphEase? = null
    var slideDuration: Duration = UNSET_DURATION

    private var stamp = 0
    private var lastFrameOffset = 0f
    /** True only while a [keyframes] block runs: the reused collector is valid only then. */
    private var collecting = false
    private val collector = object : MorphKeyframes {
        override fun at(
            offset: Float,
            offsetX: Float,
            offsetY: Float,
            alpha: Float,
            scale: Float,
            scaleX: Float,
            scaleY: Float,
            rotation: Float,
            caret: Float,
            moverX: Float,
            moverY: Float,
        ) {
            check(running && collecting) { "A MorphKeyframes is valid only while its keyframes block runs" }
            require(offset in 0f..1f) { "A keyframe's offset must be from 0 to 1, was $offset" }
            require(offset >= lastFrameOffset) { "Keyframes must be in order: $offset came after $lastFrameOffset" }
            lastFrameOffset = offset
            frame(Prop.OFFSET_X, offset, offsetX)
            frame(Prop.OFFSET_Y, offset, offsetY)
            frame(Prop.ALPHA, offset, alpha)
            frame(Prop.SCALE, offset, scale)
            frame(Prop.SCALE_X, offset, scaleX)
            frame(Prop.SCALE_Y, offset, scaleY)
            frame(Prop.ROTATION, offset, rotation)
            frame(Prop.CARET, offset, caret)
            frame(Prop.MOVER_X, offset, moverX)
            frame(Prop.MOVER_Y, offset, moverY)
        }
    }

    // Hooks read their segment through the context the pipeline fills before each call.
    override val phase: MorphPhase get() = context.phase
    override val segment: Segment get() = context.segment
    override val kind: String get() = context.kind
    override val target: Offset get() = context.target
    override val cell: Rect get() = context.cell
    override val lineClear: Float get() = context.lineClear
    override val currentPosition: Offset get() = context.currentPosition
    override val delta: Offset get() = context.delta
    override val was: String? get() = context.was
    override val index: Int get() = context.index
    override val arriving: Int get() = context.arriving
    override val leaving: Int get() = context.leaving
    override val duration: Duration get() = context.duration
    override val ease: MorphEase get() = context.ease
    override val state: Any? get() = context.state
    override val em: Float get() = context.em
    override fun TextUnit.toPx(): Float = context.toPx(this)

    override fun stagger(step: Float, cap: Float): Duration {
        checkRunning()
        val count = when (context.phase) {
            MorphPhase.ENTER -> context.arriving
            MorphPhase.EXIT -> context.leaving
            MorphPhase.PERSIST -> 0
        }
        val index = context.index
        if (count <= 1 || index <= 0 || step <= 0f) return Duration.ZERO
        val effectiveStep = minOf(step, cap / (count - 1))
        return context.duration * (index * effectiveStep).toDouble()
    }

    fun hasEffectFor(isDecoration: Boolean): Boolean {
        if (clip || originSet || hasSlide || (!isDecoration && strip != null)) return true
        forEachProp(mask) { if (props[it].has) return true }
        return false
    }

    fun reset() {
        running = false
        collecting = false
        passed = false
        fadeRemoval = false
        discarded = false
        delayValue = Duration.ZERO
        trackEaseValue = null
        rawTrackDuration = UNSET_DURATION
        clipValue = false
        originSet = false
        originValue = TransformOrigin.Center
        forEachProp(mask) { props[it].reset() }
        mask = 0
        strip = null; stripDelay = UNSET_DURATION; stripEase = null; stripDuration = UNSET_DURATION
        hasSlide = false; slideDelay = UNSET_DURATION; slideEase = null; slideDuration = UNSET_DURATION
    }

    private fun checkRunning() {
        check(running) { "A MotionTrackScope is valid only while its hook runs" }
    }

    override fun from(
        offsetX: Float,
        offsetY: Float,
        alpha: Float,
        scale: Float,
        scaleX: Float,
        scaleY: Float,
        rotation: Float,
        caret: Float,
        moverX: Float,
        moverY: Float,
        delay: Duration?,
        ease: MorphEase?,
        duration: Duration?,
    ) {
        checkRunning()
        if (context.phase == MorphPhase.EXIT) return
        record(offsetX, offsetY, alpha, scale, scaleX, scaleY, rotation, caret, moverX, moverY, delay, ease, duration)
    }

    override fun to(
        offsetX: Float,
        offsetY: Float,
        alpha: Float,
        scale: Float,
        scaleX: Float,
        scaleY: Float,
        rotation: Float,
        caret: Float,
        moverX: Float,
        moverY: Float,
        delay: Duration?,
        ease: MorphEase?,
        duration: Duration?,
    ) {
        checkRunning()
        if (context.phase != MorphPhase.EXIT) return
        record(offsetX, offsetY, alpha, scale, scaleX, scaleY, rotation, caret, moverX, moverY, delay, ease, duration)
    }

    private fun record(
        offsetX: Float,
        offsetY: Float,
        alpha: Float,
        scale: Float,
        scaleX: Float,
        scaleY: Float,
        rotation: Float,
        caret: Float,
        moverX: Float,
        moverY: Float,
        delay: Duration?,
        ease: MorphEase?,
        duration: Duration?,
    ) {
        val d = delay ?: UNSET_DURATION
        val dur = duration ?: UNSET_DURATION
        set(Prop.OFFSET_X, offsetX, d, ease, dur)
        set(Prop.OFFSET_Y, offsetY, d, ease, dur)
        set(Prop.ALPHA, alpha, d, ease, dur)
        set(Prop.SCALE, scale, d, ease, dur)
        set(Prop.SCALE_X, scaleX, d, ease, dur)
        set(Prop.SCALE_Y, scaleY, d, ease, dur)
        set(Prop.ROTATION, rotation, d, ease, dur)
        set(Prop.CARET, caret, d, ease, dur)
        set(Prop.MOVER_X, moverX, d, ease, dur)
        set(Prop.MOVER_Y, moverY, d, ease, dur)
    }

    internal fun setDirect(p: Int, v: Float, delay: Duration = UNSET_DURATION, ease: MorphEase? = null, duration: Duration = UNSET_DURATION) {
        checkRunning()
        set(p, v, delay, ease, duration)
    }

    private fun accepts(p: Int): Boolean {
        if (p < Prop.MOVER_X || slotted) return true
        require(decoration) { "${Prop.name(p)} requires slot = true on kind ${context.kind}" }
        return false
    }

    private fun set(p: Int, v: Float, delay: Duration, ease: MorphEase?, duration: Duration) {
        if (v.isNaN() || !accepts(p)) return
        val t = props[p]
        mask = mask or (1 shl p)
        t.has = true
        t.value = v
        t.frameCount = 0
        t.delay = delay
        t.ease = ease
        t.duration = duration
    }

    override fun keyframes(
        delay: Duration?,
        ease: MorphEase?,
        duration: Duration?,
        frames: MorphKeyframes.() -> Unit,
    ) {
        checkRunning()
        check(!collecting) { "keyframes cannot be nested" }
        val call = ++stamp
        lastFrameOffset = 0f
        collecting = true
        try {
            collector.frames()
        } finally {
            collecting = false
        }
        forEachProp(mask) { p ->
            val t = props[p]
            if (t.stamp != call || t.frameCount == 0) return@forEachProp
            // Enter and persist end at rest: a segment left away from it would rest elsewhere in one
            // renderer than the other, and mislead the next morph's deltas. Rounding is forgiven.
            val last = t.frameCount - 1
            if (context.phase != MorphPhase.EXIT && t.offsets[last] >= 1f) {
                val rest = Prop.rest(p)
                require(abs(t.values[last] - rest) <= REST_TOLERANCE) {
                    "On ${context.phase.name.lowercase()}, a keyframed ${Prop.name(p)} must end at rest " +
                        "(${rest}), was ${t.values[last]}: leave the last frame out, or end it at rest"
                }
                t.values[last] = rest
            }
            t.has = true
            t.delay = delay ?: UNSET_DURATION
            t.ease = ease
            t.duration = duration ?: UNSET_DURATION
        }
    }

    private fun frame(p: Int, offset: Float, v: Float) {
        if (v.isNaN() || !accepts(p)) return
        val t = props[p]
        mask = mask or (1 shl p)
        if (t.stamp != stamp) {
            t.stamp = stamp
            t.frameCount = 0
        }
        t.addFrame(offset, v)
    }

    fun recordStrip(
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
        checkRunning()
        if (context.phase != MorphPhase.ENTER || glyphs.isEmpty()) return
        // Copied: a plugin may reuse its list, and a preselected strip is installed later.
        strip = StripTrack(glyphs.toList(), direction, fromProgress, initialVelocity, fromX, fromY, claimedExitId)
        stripDelay = delay
        stripEase = ease
        stripDuration = duration
    }

    override fun slide(delay: Duration?, ease: MorphEase?, duration: Duration?) {
        checkRunning()
        if (context.phase != MorphPhase.PERSIST) return
        hasSlide = true
        slideDelay = delay ?: UNSET_DURATION
        slideEase = ease
        slideDuration = duration ?: UNSET_DURATION
    }

    override fun discard() {
        checkRunning()
        if (context.phase == MorphPhase.EXIT) discarded = true
    }

    override fun pass() {
        checkRunning()
        passed = true
    }
}

/**
 * Declares a glyph strip track that scrolls through [glyphs] in [direction] (`+1` or `-1`), as the
 * built-in digit roll does. Applies on primary `enter` hooks only; ignored on `persist`, `exit`,
 * decorations, and when [glyphs] is empty. Internal until slots generalise it.
 */
internal fun MotionTrackScope.strip(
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
) {
    (this as TrackDeclaration).recordStrip(
        glyphs, direction, fromProgress, initialVelocity, fromX, fromY, claimedExitId, delay, ease, duration,
    )
}

/** Frozen pre-morph screen state of a live segment from the previous morph, if present. */
internal fun MotionTrackScope.snapshot(id: Long): SegmentSnapshot? = (this as TrackDeclaration).context.snapshot(id)

/**
 * Merged track plan for one segment (winning motion hook plus any matching decorations).
 *
 * Offsets, rotation and the caret compose additively, alpha and scales multiplicatively, and clip
 * ORs. When a decoration animates a property already declared by the winning hook (or an earlier
 * decoration), the values compose and the earlier (winning hook's) timing applies. A keyframed
 * property does not compose: the first track for it wins. [TrackDeclaration.discarded] is ignored
 * when merging a decoration.
 */
internal class MotionTrackPlan {
    var handled: Boolean = false
    var decorated: Boolean = false
    var discarded: Boolean = false
    var clip: Boolean = false
    var slot: Boolean = false
    var hardClip: Boolean = false
    var removeOnFade: Boolean = false

    val props: Array<PropTrack> = Array(Prop.COUNT) { PropTrack(Duration.ZERO, Prop.rest(it)) }
    /** Bit per property in [props] that holds a track. */
    var mask: Int = 0

    var originSet: Boolean = false
    var origin: TransformOrigin = TransformOrigin.Center

    var strip: StripTrack? = null
    var stripDelay: Duration = Duration.ZERO
    var stripEase: MorphEase? = null
    var stripDuration: Duration = UNSET_DURATION

    var hasSlide: Boolean = false
    var slideDelay: Duration = Duration.ZERO
    var slideEase: MorphEase? = null
    var slideDuration: Duration = UNSET_DURATION

    val hasOffsetX: Boolean get() = props[Prop.OFFSET_X].has
    val offsetX: Float get() = props[Prop.OFFSET_X].value
    val offsetXDelay: Duration get() = props[Prop.OFFSET_X].delay
    val offsetXEase: MorphEase? get() = props[Prop.OFFSET_X].ease
    val offsetXDuration: Duration get() = props[Prop.OFFSET_X].duration
    val hasOffsetY: Boolean get() = props[Prop.OFFSET_Y].has
    val offsetY: Float get() = props[Prop.OFFSET_Y].value
    val offsetYDelay: Duration get() = props[Prop.OFFSET_Y].delay
    val offsetYEase: MorphEase? get() = props[Prop.OFFSET_Y].ease
    val offsetYDuration: Duration get() = props[Prop.OFFSET_Y].duration
    val hasAlpha: Boolean get() = props[Prop.ALPHA].has
    val alpha: Float get() = props[Prop.ALPHA].value
    val alphaDelay: Duration get() = props[Prop.ALPHA].delay
    val alphaEase: MorphEase? get() = props[Prop.ALPHA].ease
    val alphaDuration: Duration get() = props[Prop.ALPHA].duration
    val hasScale: Boolean get() = props[Prop.SCALE].has
    val scale: Float get() = props[Prop.SCALE].value
    val scaleDelay: Duration get() = props[Prop.SCALE].delay
    val scaleEase: MorphEase? get() = props[Prop.SCALE].ease
    val scaleDuration: Duration get() = props[Prop.SCALE].duration

    /** True when the plan touches a property only [LiveSegment.motion] holds. */
    val needsExtendedMotion: Boolean
        get() = originSet || (mask and Prop.EXTENDED_MASK) != 0

    /** Marks [p] as holding a track and returns it, for the engine's own plans. */
    fun track(p: Int): PropTrack {
        mask = mask or (1 shl p)
        return props[p]
    }

    fun reset() {
        handled = false
        decorated = false
        discarded = false
        clip = false
        slot = false
        hardClip = false
        removeOnFade = false
        forEachProp(mask) { props[it].reset() }
        mask = 0
        originSet = false; origin = TransformOrigin.Center
        strip = null; stripDelay = Duration.ZERO; stripEase = null; stripDuration = UNSET_DURATION
        hasSlide = false; slideDelay = Duration.ZERO; slideEase = null; slideDuration = UNSET_DURATION
    }

    fun copyFrom(other: MotionTrackPlan) {
        handled = other.handled
        decorated = other.decorated
        discarded = other.discarded
        clip = other.clip
        slot = other.slot
        hardClip = other.hardClip
        removeOnFade = other.removeOnFade
        forEachProp(mask and other.mask.inv()) { props[it].reset() }
        forEachProp(other.mask) { props[it].copyFrom(other.props[it]) }
        mask = other.mask
        originSet = other.originSet; origin = other.origin
        strip = other.strip; stripDelay = other.stripDelay; stripEase = other.stripEase; stripDuration = other.stripDuration
        hasSlide = other.hasSlide; slideDelay = other.slideDelay; slideEase = other.slideEase; slideDuration = other.slideDuration
    }

    fun merge(decl: TrackDeclaration, isDecoration: Boolean) {
        if (decl.passed) return
        if (isDecoration) {
            if (!decl.hasEffectFor(isDecoration = true)) return
            decorated = true
        } else {
            handled = true
            removeOnFade = decl.removeOnFade
            if (decl.discarded) {
                discarded = true
                return
            }
        }
        if (decl.clip) clip = true
        if (decl.originSet && !originSet) {
            originSet = true
            origin = decl.origin
        }

        if (decl.hasSlide && !hasSlide) {
            hasSlide = true
            slideDelay = resolveDelay(decl.slideDelay, decl.delay)
            slideEase = decl.slideEase ?: decl.trackEase
            slideDuration = resolveDuration(decl.slideDuration, decl.rawTrackDuration)
        }

        forEachProp(decl.mask) { p ->
            val d = decl.props[p]
            if (!d.has) return@forEachProp
            val t = props[p]
            if (t.has) {
                // The first keyframed track for a property wins; single values compose.
                if (t.keyframed || d.keyframed) return@forEachProp
                t.value = if (Prop.additive(p)) t.value + d.value else t.value * d.value
                return@forEachProp
            }
            mask = mask or (1 shl p)
            if (d.keyframed) {
                t.copyFrom(d)
            } else {
                t.has = true
                t.value = d.value
                t.frameCount = 0
            }
            if (isDecoration && hasSlide && Prop.isPosition(p) && !d.keyframed) {
                t.delay = slideDelay
                t.ease = slideEase
                t.duration = slideDuration
            } else {
                t.delay = resolveDelay(d.delay, decl.delay)
                t.ease = d.ease ?: decl.trackEase
                t.duration = resolveDuration(d.duration, decl.rawTrackDuration)
            }
        }

        val declStrip = decl.strip
        if (!isDecoration && declStrip != null && declStrip.glyphs.isNotEmpty() && strip == null) {
            strip = declStrip
            stripDelay = resolveDelay(decl.stripDelay, decl.delay)
            stripEase = decl.stripEase ?: decl.trackEase
            stripDuration = resolveDuration(decl.stripDuration, decl.rawTrackDuration)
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
@OptIn(InternalTorphApi::class)
internal class MotionPipeline {
    private val context = MotionContext()
    private val declaration = TrackDeclaration(context)
    private val plan = MotionTrackPlan()

    private var activePluginsRef: List<MorphPlugin>? = null
    private var resolvedPlugins: Array<MorphPlugin> = emptyArray()
    private var kindTables: Array<Map<String, MotionHooks>> = emptyArray()
    private var animateTables: Array<Map<String, MotionHooks>> = emptyArray()
    private var decorateTables: Array<Map<String, MotionHooks>> = emptyArray()
    private var kindOwnerIndices: Map<String, Int> = emptyMap()
    private var slots: Map<String, MotionHooks> = emptyMap()
    private var classifiers: List<(Segment) -> String?> = emptyList()
    private val classified = HashMap<Long, String>()
    var slotLayout: TextLayoutResult? = null
    var exitBaseline: Float = 0f
    var slotInk: String = ""
        private set
    var mask: SlotMask = SlotMask.Hard
    private val alternatePairs = HashMap<Long, MutableSet<Long>>()
    private var pluginStates: Array<Any?> = emptyArray()

    internal val hasActiveSnapshotLookup: Boolean get() = context.snapshotLookup != null

    fun beginMorph(
        plugins: List<MorphPlugin>,
        prepareContext: MorphPrepareContext,
        snapshotLookup: ((Long) -> SegmentSnapshot?)? = null,
        em: Float = 0f,
        density: Density? = null,
        anchors: AnchorDeltas? = null,
    ) {
        if (activePluginsRef !== plugins) {
            rebuildResolvedPlugins(plugins)
        }
        val count = resolvedPlugins.size
        if (pluginStates.size < count) {
            pluginStates = arrayOfNulls(count)
        }
        context.duration = prepareContext.duration
        context.ease = prepareContext.ease
        context.snapshotLookup = snapshotLookup
        context.em = em
        if (density != null) context.density = density
        context.anchors = anchors
        for (i in 0 until count) {
            pluginStates[i] = resolvedPlugins[i].prepare(prepareContext)
        }
    }

    /** Whether a plugin list and its hook tables are held from an earlier plugin morph. */
    val holdsPlugins: Boolean get() = activePluginsRef != null

    /** Lets go of the last plugin list, its hook tables and the morph's ease, once plugins are off. */
    fun releasePlugins() {
        activePluginsRef = null
        resolvedPlugins = emptyArray()
        kindTables = emptyArray()
        animateTables = emptyArray()
        decorateTables = emptyArray()
        kindOwnerIndices = emptyMap()
        slots = emptyMap()
        classifiers = emptyList()
        slotInk = ""
        pluginStates = emptyArray()
        // A custom easing may hold on to plugin state too.
        context.ease = MorphEase.Curve()
    }

    fun setSnapshotLookup(snapshotLookup: ((Long) -> SegmentSnapshot?)?) {
        context.snapshotLookup = snapshotLookup
    }

    fun needsSnapshots(): Boolean {
        val count = resolvedPlugins.size
        for (i in 0 until count) {
            if (resolvedPlugins[i].needsSnapshots(pluginStates[i])) return true
        }
        return false
    }

    fun endMorph() {
        classified.clear()
        slotLayout = null
        alternatePairs.clear()
        mask = SlotMask.Hard
        context.clear()
        declaration.reset()
        plan.reset()
        for (i in resolvedPlugins.indices) {
            pluginStates[i] = null
        }
    }

    /**
     * Collects the enter and exit segment IDs every plugin's [MorphPlugin.pairedEntries] advertises,
     * so the engine can resolve those enter hooks (honouring `pass()`) before computing `arriving`
     * and `leaving` counts.
     */
    fun collectCandidatePairs(outPairs: MutableMap<Long, Long>, outExitIds: MutableSet<Long>) {
        outPairs.clear()
        outExitIds.clear()
        for (i in resolvedPlugins.indices) {
            val pairs = resolvedPlugins[i].pairedEntries(pluginStates[i])
            if (pairs.isEmpty()) continue
            for ((entry, exit) in pairs) {
                val first = outPairs[entry]
                if (first == null) outPairs[entry] = exit
                else if (first != exit) alternatePairs.getOrPut(entry) { HashSet() }.add(exit)
            }
            outExitIds.addAll(pairs.values)
        }
    }

    fun advertisedAlternative(entry: Long, exit: Long): Boolean = alternatePairs[entry]?.contains(exit) == true

    /** A plan no hook touched: a staying line break just slides. */
    fun emptyPlan(): MotionTrackPlan {
        plan.reset()
        return plan
    }

    /** A line break never reaches a hook: it fades in or out over the morph, as the default look's do. */
    fun lineBreakPlan(): MotionTrackPlan {
        plan.reset()
        plan.handled = true
        val alpha = plan.track(Prop.ALPHA)
        alpha.has = true
        alpha.value = 0f
        return plan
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
        setContext(phase, segment, target, cell, currentPosition, index, arriving, leaving, was)
        plan.reset()
        runPrimary()
        runDecorations()
        return plan
    }

    /**
     * The pairing step's probe for an arriving [segment] a plugin advertised a pair for: runs its
     * primary hooks in list order only while they are [StripHook]s, which read no index or count, so
     * no public hook sees a provisional one. Returns -1 when a strip hook moved the segment or no hook
     * did, with the plan in [probedPlan]; else the list position of the first public hook, for
     * [resolvePrimaryFrom] to run once the indices are final.
     */
    fun probeEnter(segment: Segment, target: Offset, cell: Rect, currentPosition: Offset, arriving: Int, leaving: Int): Int {
        setContext(MorphPhase.ENTER, segment, target, cell, currentPosition, index = -1, arriving, leaving, was = null)
        plan.reset()
        return runPrimary(from = 0, probe = true)
    }

    /** The plan [probeEnter] left, until the next call. */
    fun probedPlan(): MotionTrackPlan = plan

    /** Runs an arriving [segment]'s primary hooks from list position [from] on, without decorations. */
    fun resolvePrimaryFrom(
        from: Int,
        segment: Segment,
        target: Offset,
        cell: Rect,
        index: Int,
        arriving: Int,
        leaving: Int,
    ): MotionTrackPlan {
        setContext(MorphPhase.ENTER, segment, target, cell, target, index, arriving, leaving, was = null)
        plan.reset()
        runPrimary(from)
        return plan
    }

    /** Runs decorations on top of a primary plan from the pairing step, with final indices. */
    fun decorate(
        primary: MotionTrackPlan,
        phase: MorphPhase,
        segment: Segment,
        target: Offset,
        cell: Rect,
        currentPosition: Offset,
        index: Int,
        arriving: Int,
        leaving: Int,
    ): MotionTrackPlan {
        setContext(phase, segment, target, cell, currentPosition, index, arriving, leaving, was = null)
        plan.copyFrom(primary)
        context.lineClear = lineClear()
        runDecorations()
        return plan
    }

    private fun setContext(
        phase: MorphPhase,
        segment: Segment,
        target: Offset,
        cell: Rect,
        currentPosition: Offset,
        index: Int,
        arriving: Int,
        leaving: Int,
        was: String?,
    ) {
        context.phase = phase
        context.segment = segment
        context.kind = kindOf(segment)
        require(context.kind != MorphKinds.ANY) { "* is reserved for decorations" }
        context.target = target
        context.cell = cell
        context.currentPosition = currentPosition
        context.persistDelta = Offset(currentPosition.x - target.x, currentPosition.y - target.y)
        context.was = was
        context.index = index
        context.arriving = arriving
        context.leaving = leaving
    }

    private fun kindOf(segment: Segment): String = if (classifiers.isEmpty()) segment.kind.toKindKey()
        else classified.getOrPut(segment.id) { classifiers.firstNotNullOfOrNull { it(segment) } ?: segment.kind.toKindKey() }

    fun usesSoftSlot(segment: Segment): Boolean {
        if (segment.kind == SegmentKind.NEWLINE) return false
        val hooks = slots[kindOf(segment)] ?: return false
        return hooks.ink != SlotInk.Hard
    }

    private fun lineClear(): Float {
        val cell = context.cell
        if (!plan.slot || plan.hardClip) return cell.height
        val full = slotLayout ?: return cell.height
        val baseline = if (context.phase == MorphPhase.EXIT) exitBaseline
            else full.getLineBaseline(full.getLineForOffset(context.segment.index)) - cell.top
        return mask.clear(cell.height, baseline)
    }

    /**
     * Primary motion hook: per plugin, select at most one hook (`animate` over owned `kinds`), so
     * pass() always defers to the next plugin (never to `kinds` on the same plugin).
     */
    private fun runPrimary(from: Int = 0, probe: Boolean = false): Int {
        val phase = context.phase
        val kind = context.kind
        val slot = slots[kind]
        plan.slot = slot != null
        plan.hardClip = slot?.ink == SlotInk.Hard
        context.lineClear = lineClear()
        val ownerIndex = kindOwnerIndices[kind] ?: -1
        for (i in from until resolvedPlugins.size) {
            val hook = animateTables[i][kind]?.forPhase(phase)
                ?: (if (ownerIndex == i) kindTables[i][kind]?.forPhase(phase) else null)
                ?: continue
            // A probe stops at a public hook: it runs later, once, with its final index.
            if (probe && hook !is StripHook) return i
            if (runHook(hook, pluginStates[i], isDecoration = false)) return -1
        }
        return -1
    }

    /**
     * Decorations run alongside whichever hook moved the segment, unless it was discarded or is an
     * unhandled exit (which the bare engine removes immediately).
     */
    private fun runDecorations() {
        val phase = context.phase
        if (plan.discarded || (phase == MorphPhase.EXIT && !plan.handled)) return
        val kind = context.kind
        for (i in resolvedPlugins.indices) {
            val decTable = decorateTables[i]
            if (decTable.isEmpty()) continue
            val kindDec = decTable[kind]?.forPhase(phase)
            if (kindDec != null) runHook(kindDec, pluginStates[i], isDecoration = true)
            val anyDec = decTable[MorphKinds.ANY]?.forPhase(phase)
            if (anyDec != null) runHook(anyDec, pluginStates[i], isDecoration = true)
        }
    }

    private fun runHook(hook: MotionHook, pluginState: Any?, isDecoration: Boolean): Boolean {
        context.state = pluginState
        declaration.reset()
        declaration.slotted = plan.slot
        declaration.decoration = isDecoration
        declaration.running = true
        // A hook that throws aborts the morph, and endMorph's reset clears the flag then.
        declaration.hook()
        declaration.running = false
        if (declaration.passed) return false
        plan.merge(declaration, isDecoration)
        return true
    }

    private fun rebuildResolvedPlugins(plugins: List<MorphPlugin>) {
        // Until cutting moves to plugins, one figure has one owner. A later wheel must not
        // reclassify affixes or advertise pairs for a figure an earlier plugin already took.
        val count = plugins.size
        val copied = plugins.toTypedArray()
        var figureOwner: MorphPlugin? = null
        val kindsArr = Array(count) { i ->
            val plugin = copied[i]
            if (plugin is OdometerPlugin && figureOwner != null) copied[i] = OdometerText
            val kinds = copied[i].kinds
            if (figureOwner == null && MorphKinds.DIGIT in kinds) figureOwner = plugin
            kinds
        }
        val animateArr = Array(count) { copied[it].animate }
        val decorateArr = Array(count) { copied[it].decorate }
        var owners: HashMap<String, Int>? = null
        for (i in 0 until count) {
            val table = kindsArr[i]
            if (table.isEmpty()) continue
            val map = owners ?: HashMap<String, Int>().also { owners = it }
            for (kind in table.keys) {
                if (kind == MorphKinds.DIGIT && figureOwner is OdometerPlugin && copied[i] !== figureOwner) continue
                map[kind] = i
            }
        }
        resolvedPlugins = copied
        kindTables = kindsArr
        animateTables = animateArr
        decorateTables = decorateArr
        kindOwnerIndices = owners ?: emptyMap()
        classifiers = copied.mapNotNull { it.classify }
        slots = buildMap {
            for ((kind, i) in kindOwnerIndices) {
                val hooks = kindsArr[i].getValue(kind)
                if (hooks.slot) put(kind, hooks)
            }
            for (table in animateArr) {
                val text = table[MorphKinds.TEXT] ?: continue
                if (text.slot) { put(MorphKinds.TEXT, text); break }
            }
        }
        slotInk = slots.values.map {
            when (val ink = it.ink) {
                SlotInk.Figures -> "0123456789\$€£¥%,."
                SlotInk.Hard -> ""
                is SlotInk.Glyphs -> ink.text
            }
        }.distinct().joinToString("")
        // Last, so a getter that throws leaves the list to be rebuilt on the next morph.
        activePluginsRef = plugins
    }
}

/**
 * Resolves a channel's [FloatAnimationSpec], reusing [defaultSpec] when no override is set. A track
 * with an ease but no duration runs over [morphDuration], the duration hooks see. A track that sets a
 * duration under a spring runs the spring's curve squeezed into that duration, as upstream turns a
 * spring into a timed curve; without a duration the spring runs live. Only plugins set durations, so
 * the default look never takes that branch.
 */
internal fun resolveChannelSpec(
    easeOverride: MorphEase?,
    durationOverride: Duration,
    defaultSpec: FloatAnimationSpec,
    opts: MorphOptions,
    morphDuration: Duration,
    threshold: Float,
): FloatAnimationSpec {
    if (easeOverride == null && durationOverride == UNSET_DURATION) return defaultSpec
    val ease = easeOverride ?: opts.ease
    if (durationOverride != UNSET_DURATION && ease is MorphEase.Spring) {
        return FloatTweenSpec(durationOverride.inWholeMilliseconds.toInt().coerceAtLeast(0), 0, ease.asTimedEasing())
    }
    val duration = if (durationOverride == UNSET_DURATION) morphDuration else durationOverride
    return ease.toFloatSpec(duration, threshold)
}

/**
 * A hook that may install a strip, as the built-in digit roll does. The pairing step runs it before
 * indices are final (it reads neither index nor counts); every other hook runs once, after.
 */
internal class StripHook(private val hook: MotionHook) : (MotionTrackScope) -> Unit {
    override fun invoke(scope: MotionTrackScope): Unit = scope.hook()
}

/** Runs [hook] on this scope with [state] as its [MotionTrackScope.state], then restores it. */
internal fun MotionTrackScope.withState(state: Any?, hook: MotionHook) {
    val context = (this as TrackDeclaration).context
    val previous = context.state
    context.state = state
    try {
        hook()
    } finally {
        context.state = previous
    }
}
