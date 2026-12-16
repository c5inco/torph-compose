package des.c5inco.torph.compose

import androidx.compose.animation.core.FloatAnimationSpec
import androidx.compose.animation.core.FloatTweenSpec
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import des.c5inco.torph.core.MorphSegment
import kotlin.math.abs
import kotlin.time.Duration

/** How far a final keyframe on enter or persist may be from rest, as rounding, before it is rejected. */
private const val REST_TOLERANCE = 1e-4f

/** Sentinel for an unset [Duration] without boxing. */
internal val UNSET_DURATION: Duration = -Duration.INFINITE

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
    const val ROTATION_X = 8
    const val ROTATION_Y = 9
    const val SKEW_X = 10
    const val BLUR = 11
    const val EFFECT = 12
    const val MOVER_X = 13
    const val MOVER_Y = 14
    const val COUNT = 15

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
        ROTATION_X -> "rotationX"
        ROTATION_Y -> "rotationY"
        SKEW_X -> "skewX"
        BLUR -> "blur"
        EFFECT -> "effect"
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
    val remainingRows: Int = 0,
)

/**
 * Declarative glyph strip track (e.g. an odometer roll through intermediate digits).
 */
internal class StripTrack(
    val glyphs: List<String>,
    val direction: Int,
    val fromProgress: Float = 0f,
    val initialVelocity: Float = 0f,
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
 * [MotionTrackScope.delta] on enter and exit. Filled by the engine; sorted by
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
    private var _segment: MorphSegment? = null
    var segment: MorphSegment
        get() = checkNotNull(_segment) { "MotionContext.segment is only valid during a hook call" }
        set(value) { _segment = value }
    var kind: String = MorphKinds.TEXT
    var target: Offset = Offset.Zero
    var cell: Rect = Rect.Zero
    var measureClear: (() -> Float)? = null
    var lineClear = Float.NaN
        get() {
            if (field.isNaN()) field = measureClear?.invoke() ?: cell.height
            return field
        }
    var currentPosition: Offset = Offset.Zero
    /** A staying segment's `currentPosition - target`. */
    var persistDelta: Offset = Offset.Zero
    var anchors: AnchorDeltas? = null
    var was: String? = null
    var index: Int = 0
    var arriving: Int = 0
    var leaving: Int = 0
    var inRun: Boolean = false
    var runBounds: Rect = Rect.Zero
    var runRects: List<Rect> = emptyList()
    var runSegments: List<MorphSegment> = emptyList()
    var duration: Duration = Duration.ZERO
    var ease: MorphEase = MorphEase.Curve()
    var state: Any? = null
    var em: Float = 0f
    var density: Density = UnitDensity
    var activeStrip: StripSnapshot? = null

    val delta: Offset
        get() = if (inRun) {
            Offset.Zero
        } else {
            when (phase) {
                MorphPhase.PERSIST -> persistDelta
                MorphPhase.ENTER -> anchors?.forEnter(segment.index) ?: Offset.Zero
                MorphPhase.EXIT -> anchors?.forExit(segment.index) ?: Offset.Zero
            }
        }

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
        inRun = false
        runBounds = Rect.Zero
        runRects = emptyList()
        runSegments = emptyList()
        state = null
        activeStrip = null
        density = UnitDensity
    }

    private companion object {
        val UnitDensity = Density(1f)
    }
}

/** Reusable per-hook accumulator so hook calls allocate nothing beyond what they declare. */
@OptIn(InternalTorphApi::class)
internal class TrackDeclaration(val context: MotionContext, val props: Array<PropTrack>) : RunTrackScope {
    /** True only while a hook runs on this scope. */
    var running: Boolean = false
    var passed: Boolean = false
    override var slotted = false
    var ignoreUnslottedMover = false
    private var fadeRemoval = false
    override var removeOnFade: Boolean
        get() = fadeRemoval
        set(value) { checkRunning(); fadeRemoval = value && context.phase == MorphPhase.EXIT }
    var discarded: Boolean = false
    /**
     * On an exit, alpha fades from wherever an unfinished arrival fade would be, not from the value
     * it has now: as upstream's single-keyframe `animate({ opacity: 0 })` composes over a running one.
     */
    var composeAlpha: Boolean = false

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
    private val collector = object : MorphKeyframes, MotionTrackInfo by this@TrackDeclaration {
        override fun at(offset: Float, properties: MotionProperties.() -> Unit) {
            val values = MotionProperties(this).apply(properties)
            at(offset)
            values.collect(effectApiLevel) { p, v -> this@TrackDeclaration.frame(p, offset, v) }
        }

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
        ) = at(offset, offsetX, offsetY, alpha, scale, scaleX, scaleY, rotation, Float.NaN, Float.NaN, Float.NaN,
            caret, moverX, moverY, Float.NaN, Float.NaN)

        override fun at(
            offset: Float,
            offsetX: Float,
            offsetY: Float,
            alpha: Float,
            scale: Float,
            scaleX: Float,
            scaleY: Float,
            rotation: Float,
            rotationX: Float,
            rotationY: Float,
            skewX: Float,
            caret: Float,
            moverX: Float,
            moverY: Float,
            blur: Float,
            effect: Float,
        ) = with(this@TrackDeclaration) {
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
            frame(Prop.ROTATION_X, offset, rotationX)
            frame(Prop.ROTATION_Y, offset, rotationY)
            frame(Prop.SKEW_X, offset, skewX)
            frame(Prop.EFFECT, offset, effect)
            if (effectApiLevel >= 31) frame(Prop.BLUR, offset, blur)
        }
    }

    // Hooks read their segment through the context the pipeline fills before each call.
    override val phase: MorphPhase get() = context.phase
    override val segment: MorphSegment get() = context.segment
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
    override val inRun: Boolean get() = context.inRun
    override val runBounds: Rect get() = context.runBounds
    override val runRects: List<Rect> get() = context.runRects
    override val runSegments: List<MorphSegment> get() = context.runSegments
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

    fun hasDecoration(): Boolean {
        if (clip || originSet || hasSlide || lens != null || painting != null) return true
        forEachProp(mask) { if (props[it].has) return true }
        return false
    }

    fun reset() {
        running = false
        lens = null
        painting = null
        collecting = false
        passed = false
        fadeRemoval = false
        composeAlpha = false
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

    var lens: Lens? = null
    var painting: Painting? = null

    override fun perspective(distance: Float, originZ: Float) {
        checkRunning()
        require(distance.isFinite() && distance > 0 && originZ.isFinite())
        lens = Lens(distance, originZ)
    }

    override fun draw(glyphs: List<String>, restartEffect: Boolean, painter: MorphPainter) {
        checkRunning()
        painting = Painting(glyphs, restartEffect, painter)
    }

    override fun from(delay: Duration?, ease: MorphEase?, duration: Duration?, properties: MotionProperties.() -> Unit) =
        endpoint(false, delay, ease, duration, properties)

    override fun to(delay: Duration?, ease: MorphEase?, duration: Duration?, properties: MotionProperties.() -> Unit) =
        endpoint(true, delay, ease, duration, properties)

    private fun endpoint(exit: Boolean, delay: Duration?, ease: MorphEase?, duration: Duration?, properties: MotionProperties.() -> Unit) {
        checkRunning()
        if (exit != (context.phase == MorphPhase.EXIT)) return
        MotionProperties(this).apply(properties).collect(effectApiLevel) { p, v ->
            set(p, v, delay ?: UNSET_DURATION, ease, duration ?: UNSET_DURATION)
        }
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
    ) = from(offsetX, offsetY, alpha, scale, scaleX, scaleY, rotation, Float.NaN, Float.NaN, Float.NaN,
        caret, moverX, moverY, Float.NaN, Float.NaN, delay, ease, duration)

    override fun from(
        offsetX: Float,
        offsetY: Float,
        alpha: Float,
        scale: Float,
        scaleX: Float,
        scaleY: Float,
        rotation: Float,
        rotationX: Float,
        rotationY: Float,
        skewX: Float,
        caret: Float,
        moverX: Float,
        moverY: Float,
        blur: Float,
        effect: Float,
        delay: Duration?,
        ease: MorphEase?,
        duration: Duration?,
    ) {
        checkRunning()
        if (context.phase == MorphPhase.EXIT) return
        record(offsetX, offsetY, alpha, scale, scaleX, scaleY, rotation, rotationX, rotationY, skewX,
            caret, moverX, moverY, blur, effect, delay, ease, duration)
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
    ) = to(offsetX, offsetY, alpha, scale, scaleX, scaleY, rotation, Float.NaN, Float.NaN, Float.NaN,
        caret, moverX, moverY, Float.NaN, Float.NaN, delay, ease, duration)

    override fun to(
        offsetX: Float,
        offsetY: Float,
        alpha: Float,
        scale: Float,
        scaleX: Float,
        scaleY: Float,
        rotation: Float,
        rotationX: Float,
        rotationY: Float,
        skewX: Float,
        caret: Float,
        moverX: Float,
        moverY: Float,
        blur: Float,
        effect: Float,
        delay: Duration?,
        ease: MorphEase?,
        duration: Duration?,
    ) {
        checkRunning()
        if (context.phase != MorphPhase.EXIT) return
        record(offsetX, offsetY, alpha, scale, scaleX, scaleY, rotation, rotationX, rotationY, skewX,
            caret, moverX, moverY, blur, effect, delay, ease, duration)
    }

    private fun record(
        offsetX: Float,
        offsetY: Float,
        alpha: Float,
        scale: Float,
        scaleX: Float,
        scaleY: Float,
        rotation: Float,
        rotationX: Float,
        rotationY: Float,
        skewX: Float,
        caret: Float,
        moverX: Float,
        moverY: Float,
        blur: Float,
        effect: Float,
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
        set(Prop.ROTATION_X, rotationX, d, ease, dur)
        set(Prop.ROTATION_Y, rotationY, d, ease, dur)
        set(Prop.SKEW_X, skewX, d, ease, dur)
        set(Prop.EFFECT, effect, d, ease, dur)
        if (effectApiLevel >= 31) set(Prop.BLUR, blur, d, ease, dur)
    }

    internal fun setDirect(p: Int, v: Float, delay: Duration = UNSET_DURATION, ease: MorphEase? = null, duration: Duration = UNSET_DURATION) {
        checkRunning()
        set(p, v, delay, ease, duration)
    }

    private fun accepts(p: Int): Boolean {
        if (p < Prop.MOVER_X || slotted) return true
        require(ignoreUnslottedMover) { "${Prop.name(p)} requires a slot on kind ${context.kind}" }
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
            t.has = false
            t.frameCount = 0
        }
        t.addFrame(offset, v)
    }

    fun recordStrip(
        glyphs: List<String>,
        direction: Int,
        fromProgress: Float,
        initialVelocity: Float,
        delay: Duration,
        ease: MorphEase?,
        duration: Duration,
    ) {
        checkRunning()
        if (context.phase == MorphPhase.EXIT || glyphs.isEmpty()) return
        strip = StripTrack(glyphs.toList(), direction, fromProgress, initialVelocity)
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
 * Declares a glyph strip track that scrolls through [glyphs] in [direction] (`+1` or `-1`), as
 * `odometer()` does. Applies on primary `enter` and `persist` hooks only; ignored on `exit`,
 * decorations, and when [glyphs] is empty.
 */
internal fun MotionTrackScope.strip(
    glyphs: List<String>,
    direction: Int,
    fromProgress: Float = 0f,
    initialVelocity: Float = 0f,
    delay: Duration = UNSET_DURATION,
    ease: MorphEase? = null,
    duration: Duration = UNSET_DURATION,
) {
    (this as TrackDeclaration).recordStrip(
        glyphs, direction, fromProgress, initialVelocity, delay, ease, duration,
    )
}

/** Current active glyph strip on a persisting segment, or null if none is running. */
internal fun MotionTrackScope.activeStrip(): StripSnapshot? = (this as TrackDeclaration).context.activeStrip

/**
 * Merged track plan for one segment (winning motion hook plus any matching decorations).
 */
internal class MotionTrackPlan {
    var lens: Lens? = null
    var painting: Painting? = null
    var handled: Boolean = false
    var decorated: Boolean = false
    var discarded: Boolean = false
    var clip: Boolean = false
    var ink: SlotInk? = null
    val slot: Boolean get() = ink != null
    var removeOnFade: Boolean = false
    var composeAlpha: Boolean = false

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
        lens = null
        painting = null
        decorated = false
        discarded = false
        clip = false
        ink = null
        removeOnFade = false
        composeAlpha = false
        forEachProp(mask) { props[it].reset() }
        mask = 0
        originSet = false; origin = TransformOrigin.Center
        strip = null; stripDelay = Duration.ZERO; stripEase = null; stripDuration = UNSET_DURATION
        hasSlide = false; slideDelay = Duration.ZERO; slideEase = null; slideDuration = UNSET_DURATION
    }

    fun copyFrom(other: MotionTrackPlan) {
        handled = other.handled
        lens = other.lens
        painting = other.painting
        decorated = other.decorated
        discarded = other.discarded
        clip = other.clip
        ink = other.ink
        removeOnFade = other.removeOnFade
        composeAlpha = other.composeAlpha
        forEachProp(mask and other.mask.inv()) { props[it].reset() }
        forEachProp(other.mask) { props[it].copyFrom(other.props[it]) }
        mask = other.mask
        originSet = other.originSet; origin = other.origin
        strip = other.strip; stripDelay = other.stripDelay; stripEase = other.stripEase; stripDuration = other.stripDuration
        hasSlide = other.hasSlide; slideDelay = other.slideDelay; slideEase = other.slideEase; slideDuration = other.slideDuration
    }

    /** Primary hooks write into our tracks. Resolve hook-wide defaults only after the hook returns. */
    fun finishPrimary(decl: TrackDeclaration) {
        handled = true
        removeOnFade = decl.removeOnFade
        composeAlpha = decl.composeAlpha && decl.context.phase == MorphPhase.EXIT
        discarded = decl.discarded
        if (discarded) {
            decl.reset()
            return
        }
        finishCommon(decl)
        mask = decl.mask
        decl.mask = 0 // The plan now owns resetting these tracks.
        forEachProp(mask) { p ->
            val t = props[p]
            // A hook can catch a keyframe validation error after collecting some frames.
            if (!t.has) {
                t.reset()
                mask = mask and (1 shl p).inv()
                return@forEachProp
            }
            t.delay = resolveDelay(t.delay, decl.delay)
            t.ease = t.ease ?: decl.trackEase
            t.duration = resolveDuration(t.duration, decl.rawTrackDuration)
        }
        if (decl.strip != null) {
            strip = decl.strip
            stripDelay = resolveDelay(decl.stripDelay, decl.delay)
            stripEase = decl.stripEase ?: decl.trackEase
            stripDuration = resolveDuration(decl.stripDuration, decl.rawTrackDuration)
        }
    }

    private fun finishCommon(decl: TrackDeclaration) {
        if (lens == null) lens = decl.lens
        if (painting == null) painting = decl.painting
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
    }

    fun decorate(decl: TrackDeclaration) {
        if (!decl.hasDecoration()) return
        decorated = true
        finishCommon(decl)
        forEachProp(decl.mask) { p ->
            val d = decl.props[p]
            if (!d.has) return@forEachProp
            val t = props[p]
            if (t.has) {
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
            if (hasSlide && Prop.isPosition(p) && !d.keyframed) {
                t.delay = slideDelay
                t.ease = slideEase
                t.duration = slideDuration
            } else {
                t.delay = resolveDelay(d.delay, decl.delay)
                t.ease = d.ease ?: decl.trackEase
                t.duration = resolveDuration(d.duration, decl.rawTrackDuration)
            }
        }
    }

    private fun resolveDelay(propDelay: Duration, hookDelay: Duration): Duration =
        if (propDelay != UNSET_DURATION) propDelay else hookDelay

    private fun resolveDuration(propDuration: Duration, hookDuration: Duration): Duration =
        if (propDuration != UNSET_DURATION) propDuration else hookDuration
}

/**
 * Resolves motion hooks, run hooks, and decorations for a list of [MorphPlugin]s.
 *
 * Lookup order matches upstream torph:
 * 1. Contiguous replaced runs are offered to `runs.claim` in list order; the first claiming plugin
 *    either moves the run or hands it back to per-segment hooks when it has no hook for that side.
 * 2. For individual segments, the first plugin in list order that has an `animate[kind]` or owned
 *    `kinds[kind]` hook (last plugin listing `kind` in `kinds` owns it) handles the segment, unless
 *    it calls [MotionTrackScope.pass] to defer to the next plugin.
 * 3. Unless discarded or an unhandled exit, every plugin's `decorate[kind]` and `decorate["*"]`
 *    hooks run in list order and compose with the winning tracks.
 */
internal class MotionPipeline(private val measureMask: ((TextLayoutResult, SlotInk) -> SlotMask)? = null) {
    private val context = MotionContext().also { it.measureClear = ::lineClear }
    private val plan = MotionTrackPlan()
    private val declaration = TrackDeclaration(context, plan.props)
    private val decoration = TrackDeclaration(context, Array(Prop.COUNT) { PropTrack(UNSET_DURATION, Prop.rest(it)) })

    private class Call(
        val index: Int,
        var hook: MotionHook,
        val ink: SlotInk? = null,
        val foreign: Boolean = false,
        val wildcard: Boolean = false,
    )
    private class Dispatch(val primary: Array<Call>, val decorations: Array<Call>, val fallbackInk: SlotInk?)
    private var tables: Map<String, Array<Dispatch>> = emptyMap()

    private var activePluginsRef: List<MorphPlugin>? = null
    private var resolvedPlugins: Array<MorphPlugin> = emptyArray()
    private var kindHooks: Array<Map<String, MotionHooks>> = emptyArray()
    private var animationHooks: Array<Map<String, MotionHooks>> = emptyArray()
    private var decorationHooks: Array<Map<String, MotionHooks>> = emptyArray()
    private var runTables: Array<RunHooks?> = emptyArray()
    private var pluginsChanged = false
    private var classifiers: List<(MorphSegment) -> String?> = emptyList()
    private val classified = HashMap<String, String?>()
    val resolvedKind: String? get() = initialMotionKind(context.kind)
    var slotLayout: TextLayoutResult? = null
    var slotBaseline: Float = 0f
    private var pluginStates: Array<Any?> = emptyArray()

    /** True when at least one active plugin defines [MorphPlugin.runs]. */
    val hasRunHooks: Boolean
        get() {
            for (i in runTables.indices) if (runTables[i] != null) return true
            return false
        }

    fun beginMorph(
        plugins: List<MorphPlugin>,
        prepareContext: MorphPrepareContext,
        em: Float = 0f,
        density: Density? = null,
        anchors: AnchorDeltas? = null,
        listChanged: Boolean = false,
    ) {
        pluginsChanged = listChanged
        install(plugins)
        val count = resolvedPlugins.size
        if (pluginStates.size < count) {
            pluginStates = arrayOfNulls(count)
        }
        context.duration = prepareContext.duration
        context.ease = prepareContext.ease
        context.em = em
        if (density != null) context.density = density
        context.anchors = anchors
        for (i in 0 until count) {
            pluginStates[i] = resolvedPlugins[i].prepare(prepareContext)
        }
    }

    /** Snapped and animated boxes both remember a kind only if it owns motion in some phase. */
    fun initialMotionKind(kind: String?): String? = kind?.takeIf { tables[it]?.any { phase -> phase.primary.isNotEmpty() } == true }

    fun endMorph() {
        pluginsChanged = false
        classified.clear()
        slotLayout = null
        context.clear()
        declaration.reset()
        decoration.reset()
        plan.reset()
        pluginStates.fill(null)
    }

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

    /**
     * Offers [run] to plugins' [MorphPlugin.runs] in list order. Returns the index of the claiming
     * plugin when it also provides a hook for [phase], or -1 when unclaimed or handed back.
     */
    fun claimRun(run: List<MorphSegment>, phase: MorphPhase): Int {
        for (i in runTables.indices) {
            val hooks = runTables[i] ?: continue
            if (hooks.claim(run, phase)) {
                return if (hooks.forPhase(phase) != null) i else -1
            }
        }
        return -1
    }

    /** Resolves one member of a run claimed by [pluginIndex], then runs all decorations for it. */
    fun resolveRunMember(
        pluginIndex: Int,
        phase: MorphPhase,
        segment: MorphSegment,
        target: Offset,
        cell: Rect,
        currentPosition: Offset,
        index: Int,
        runSize: Int,
        runBounds: Rect,
        runRects: List<Rect>,
        runSegments: List<MorphSegment>,
        was: String? = null,
    ): MotionTrackPlan {
        val arriving = if (phase == MorphPhase.ENTER) runSize else 0
        val leaving = if (phase == MorphPhase.EXIT) runSize else 0
        setContext(phase, segment, target, cell, currentPosition, index, arriving, leaving, was, activeStrip = null)
        context.inRun = true
        context.runBounds = runBounds
        context.runRects = runRects
        context.runSegments = runSegments
        plan.reset()
        context.lineClear = cell.height
        val hook = runTables[pluginIndex]?.forPhase(phase)
        if (hook != null) {
            runRunHook(hook, pluginStates[pluginIndex])
        }
        runDecorations(dispatch())
        return plan
    }

    fun resolve(
        phase: MorphPhase,
        segment: MorphSegment,
        target: Offset,
        cell: Rect,
        currentPosition: Offset,
        index: Int,
        arriving: Int,
        leaving: Int,
        was: String? = null,
        activeStrip: StripSnapshot? = null,
        previousKind: String? = null,
    ): MotionTrackPlan {
        setContext(phase, segment, target, cell, currentPosition, index, arriving, leaving, was, activeStrip)
        context.inRun = false
        context.runBounds = Rect.Zero
        context.runRects = emptyList()
        context.runSegments = emptyList()
        plan.reset()
        // A previous cutter's kind can outlive its owner when the plugin list changes.
        val kind = context.kind
        var table = dispatch()
        val orphan = pluginsChanged && phase != MorphPhase.ENTER && kind != MorphKinds.TEXT &&
            kind == previousKind && table.primary.isEmpty()
        if (orphan) {
            context.kind = MorphKinds.TEXT
            table = dispatch()
        }
        runPrimary(table)
        if (orphan && phase == MorphPhase.EXIT && !plan.handled && !plan.discarded) {
            runHook(declaration, { fadeOut() }, null, foreignSlot = false)
        }
        runDecorations(table)
        return plan
    }

    private fun setContext(
        phase: MorphPhase,
        segment: MorphSegment,
        target: Offset,
        cell: Rect,
        currentPosition: Offset,
        index: Int,
        arriving: Int,
        leaving: Int,
        was: String?,
        activeStrip: StripSnapshot?,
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
        context.activeStrip = activeStrip
    }

    private fun kindOf(segment: MorphSegment): String {
        if (classifiers.isNotEmpty()) {
            if (!classified.containsKey(segment.id)) {
                classified[segment.id] = classifiers.firstNotNullOfOrNull { it(segment) }
            }
            classified[segment.id]?.let { return it }
        }
        return segment.kind ?: MorphKinds.TEXT
    }

    private fun lineClear(): Float {
        val cell = context.cell
        val ink = plan.ink ?: return cell.height
        val full = slotLayout ?: return cell.height
        val baseline = if (context.phase != MorphPhase.ENTER) slotBaseline
            else full.getLineBaseline(full.getLineForOffset(context.segment.index)) - cell.top
        return measureMask?.invoke(full, ink)?.clear(cell.height, baseline) ?: cell.height
    }

    private fun dispatch(): Dispatch = (tables[context.kind] ?: tables.getValue(MorphKinds.ANY))[context.phase.ordinal]

    private fun runPrimary(table: Dispatch) {
        context.lineClear = Float.NaN
        for (call in table.primary) {
            if (plan.ink != call.ink) context.lineClear = Float.NaN
            plan.ink = call.ink
            if (runHook(declaration, call.hook, pluginStates[call.index], call.foreign)) return
        }
        plan.ink = table.fallbackInk
        context.lineClear = Float.NaN
    }

    /**
     * Decorations run alongside whichever hook moved the segment, unless it was discarded or is an
     * unhandled exit (which the bare engine removes immediately).
     */
    private fun runDecorations(table: Dispatch) {
        if (plan.discarded || (context.phase == MorphPhase.EXIT && !plan.handled)) return
        for (call in table.decorations) {
            runHook(decoration, call.hook, pluginStates[call.index], foreignSlot = true)
        }
    }

    private fun runRunHook(hook: RunMotionHook, pluginState: Any?) {
        context.state = pluginState
        declaration.reset()
        declaration.slotted = false
        declaration.ignoreUnslottedMover = false
        declaration.running = true
        declaration.hook()
        declaration.running = false
        if (declaration.passed) declaration.reset() else plan.finishPrimary(declaration)
    }

    private fun runHook(scope: TrackDeclaration, hook: MotionHook, pluginState: Any?, foreignSlot: Boolean): Boolean {
        context.state = pluginState
        scope.reset()
        scope.slotted = plan.slot
        scope.ignoreUnslottedMover = foreignSlot
        scope.running = true
        scope.hook()
        scope.running = false
        if (scope.passed) {
            scope.reset()
            return false
        }
        if (scope === declaration) plan.finishPrimary(scope) else plan.decorate(scope)
        return true
    }

    private fun Map<String, MotionHooks>.sameShape(other: Map<String, MotionHooks>): Boolean {
        if (this === other) return true
        if (size != other.size) return false
        for ((kind, hooks) in this) {
            val next = other[kind] ?: return false
            if (hooks.slot != next.slot || (hooks.enter == null) != (next.enter == null) ||
                (hooks.persist == null) != (next.persist == null) || (hooks.exit == null) != (next.exit == null)
            ) return false
        }
        return true
    }

    fun install(plugins: List<MorphPlugin>) {
        if (activePluginsRef === plugins) return
        val reuse = activePluginsRef == plugins
        if (reuse && resolvedPlugins.indices.all { resolvedPlugins[it] === plugins[it] }) {
            activePluginsRef = plugins
            return
        }
        val count = plugins.size
        val copied = plugins.toTypedArray()
        val kindsArr = Array(count) { copied[it].kinds }
        val animateArr = Array(count) { copied[it].animate }
        val decorateArr = Array(count) { copied[it].decorate }
        val runsArr = Array(count) { copied[it].runs }
        val newClassifiers = copied.mapNotNull { it.classify }
        val rebind = reuse && copied.indices.all { i ->
            kindHooks[i].sameShape(kindsArr[i]) && animationHooks[i].sameShape(animateArr[i]) &&
                decorationHooks[i].sameShape(decorateArr[i])
        }
        if (rebind) {
            // Hooks may close over the fresh instance. Stage every binding before publishing any.
            val bindings = ArrayList<Pair<Call, MotionHook>>()
            for ((kind, phases) in tables) for (phase in MorphPhase.entries) {
                val dispatch = phases[phase.ordinal]
                for (call in dispatch.primary) {
                    val hook = animateArr[call.index][kind]?.forPhase(phase)
                        ?: kindsArr[call.index].getValue(kind).forPhase(phase)
                    bindings.add(call to checkNotNull(hook))
                }
                for (call in dispatch.decorations) {
                    val key = if (call.wildcard) MorphKinds.ANY else kind
                    bindings.add(call to checkNotNull(decorateArr[call.index].getValue(key).forPhase(phase)))
                }
            }
            for ((call, hook) in bindings) call.hook = hook
        } else {
            tables = compile(kindsArr, animateArr, decorateArr)
        }
        resolvedPlugins = copied
        kindHooks = kindsArr
        animationHooks = animateArr
        decorationHooks = decorateArr
        runTables = runsArr
        classifiers = newClassifiers
        activePluginsRef = plugins
    }

    private fun compile(
        kindsArr: Array<Map<String, MotionHooks>>,
        animateArr: Array<Map<String, MotionHooks>>,
        decorateArr: Array<Map<String, MotionHooks>>,
    ): Map<String, Array<Dispatch>> {
        val keys = mutableSetOf(MorphKinds.TEXT, MorphKinds.ANY)
        for (i in kindsArr.indices) {
            keys.addAll(kindsArr[i].keys)
            keys.addAll(animateArr[i].keys)
            keys.addAll(decorateArr[i].keys)
        }
        return keys.associateWith { kind ->
            val ownerIndex = if (kind == MorphKinds.ANY) -1 else kindsArr.indexOfLast { kind in it }
            val owner = kindsArr.getOrNull(ownerIndex)?.get(kind)
            Array(MorphPhase.entries.size) { ordinal ->
                val phase = MorphPhase.entries[ordinal]
                val primary = ArrayList<Call>()
                val decorations = ArrayList<Call>()
                for (i in kindsArr.indices) {
                    if (kind != MorphKinds.ANY) decorateArr[i][kind]?.forPhase(phase)?.let { decorations.add(Call(i, it)) }
                    decorateArr[i][MorphKinds.ANY]?.forPhase(phase)?.let {
                        decorations.add(Call(i, it, wildcard = true))
                    }
                    if (kind == MorphKinds.ANY) continue
                    // pass() skips the entire plugin, including any kind hook it overrides.
                    val animation = animateArr[i][kind]
                    val override = animation?.forPhase(phase)
                    val hook = override ?: if (ownerIndex == i) owner?.forPhase(phase) else null
                    if (hook != null) {
                        val useOwner = override == null || (kind != MorphKinds.TEXT && owner != null)
                        primary.add(Call(i, hook, if (useOwner) owner?.slot else animation.slot, useOwner && i != ownerIndex))
                    }
                }
                Dispatch(primary.toTypedArray(), decorations.toTypedArray(), if (kind == MorphKinds.TEXT) null else owner?.slot)
            }
        }
    }
}

/**
 * Resolves a channel's [FloatAnimationSpec], reusing [defaultSpec] when no override is set.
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
    val ease = easeOverride ?: opts.resolvedEase
    if (durationOverride != UNSET_DURATION && ease is MorphEase.Spring) {
        return FloatTweenSpec(durationOverride.inWholeMilliseconds.toInt().coerceAtLeast(0), 0, ease.asTimedEasing())
    }
    val duration = if (durationOverride == UNSET_DURATION) morphDuration else durationOverride
    return ease.toFloatSpec(duration, threshold)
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

/** Runs [hook] on this run scope with [state] as its [MotionTrackScope.state], then restores it. */
internal fun RunTrackScope.withRunState(state: Any?, hook: RunMotionHook) {
    val context = (this as TrackDeclaration).context
    val previous = context.state
    context.state = state
    try {
        hook()
    } finally {
        context.state = previous
    }
}
