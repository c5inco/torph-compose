package des.c5inco.torph.compose

import androidx.compose.animation.core.FloatAnimationSpec
import androidx.compose.animation.core.FloatSpringSpec
import androidx.compose.animation.core.FloatTweenSpec
import androidx.compose.animation.core.LinearEasing
import kotlin.time.Duration

internal class Channel(initial: Float) {
    var value: Float = initial
        private set
    var target: Float = initial
        private set
    var active: Boolean = false
        private set

    private var from = initial
    private var v0 = 0f
    var start: Long = UNSET
        private set
    private var delay = 0L
    private var duration = 0L
    private var playbackRate = 1.0
    private var spec: FloatAnimationSpec? = null
    private var carried = 0f
    private var inDelay = false

    private var kfOffsets: FloatArray? = null
    private var kfValues: FloatArray? = null

    val isKeyframed: Boolean get() = kfOffsets != null

    val isDelayed: Boolean get() = active && inDelay

    fun snapTo(v: Float, velocity: Float = 0f) {
        value = v; target = v; active = false; v0 = 0f; delay = 0L; inDelay = false; carried = velocity
        kfOffsets = null; kfValues = null
    }

    fun rebase(delta: Float, now: Long) {
        if (isDelayed || isKeyframed) {
            offsetBy(delta)
        } else {
            snapTo(value + delta, velocityAt(now))
        }
    }

    /**
     * Runs [values] at [offsets] (ascending, first 0 and last 1, at least two) as one animation:
     * [s] eases progress from 0 to 1 and the value interpolates linearly between neighbouring frames,
     * extrapolating when the ease overshoots. While a delay runs, the channel holds its current value,
     * so a first frame that differs from it applies when the delay ends. The arrays become the
     * channel's own.
     */
    fun animateKeyframes(offsets: FloatArray, values: FloatArray, s: FloatAnimationSpec, now: Long, delayNanos: Long = 0L) {
        carried = 0f
        from = value
        delay = delayNanos.coerceIn(0L, MAX_DELAY_NANOS)
        v0 = 0f
        target = values[values.size - 1]
        spec = s
        start = now
        kfOffsets = offsets
        kfValues = values
        duration = s.getDurationNanos(0f, 1f, 0f)
        playbackRate = 1.0
        active = duration > 0L || delay > 0L
        inDelay = active && delay > 0L
        if (!active) { value = target; kfOffsets = null; kfValues = null }
    }

    fun copyFrom(other: Channel, shift: Float = 0f) {
        value = other.value + shift
        target = other.target + shift
        active = other.active
        from = other.from + shift
        v0 = other.v0
        start = other.start
        delay = other.delay
        duration = other.duration
        playbackRate = other.playbackRate
        spec = other.spec
        carried = other.carried
        inDelay = other.inDelay
        val oOffsets = other.kfOffsets
        val oValues = other.kfValues
        if (oOffsets != null && oValues != null) {
            kfOffsets = oOffsets.copyOf()
            kfValues = if (shift == 0f) oValues.copyOf() else FloatArray(oValues.size) { oValues[it] + shift }
        } else {
            kfOffsets = null
            kfValues = null
        }
    }

    fun offsetBy(delta: Float) {
        value += delta
        from += delta
        target += delta
        kfValues?.let { for (i in it.indices) it[i] += delta }
    }

    fun animateTo(t: Float, s: FloatAnimationSpec, now: Long, delayNanos: Long = 0L) {
        val vel = if (active) velocityAt(now) else carried
        carried = 0f
        kfOffsets = null
        kfValues = null
        from = value
        delay = delayNanos.coerceIn(0L, MAX_DELAY_NANOS)
        v0 = if (delay > 0L) 0f else vel
        target = t
        spec = s
        start = now
        if (from == target && v0 == 0f) { active = false; delay = 0L; inDelay = false; return }
        duration = s.getDurationNanos(from, target, v0)
        playbackRate = 1.0
        active = duration > 0L || delay > 0L
        inDelay = active && delay > 0L
        if (!active) value = target
    }

    fun composeTo(t: Float, s: FloatAnimationSpec, now: Long): Boolean {
        val running = spec
        if (!active || running == null || isKeyframed || playbackRate != 1.0 || start == UNSET || now == UNSET) return false
        if (kotlin.math.abs(target - t) <= kotlin.math.abs(value - t)) return false
        val nanos = s.getDurationNanos(0f, 1f, 0f)
        if (nanos <= 0L) return false
        val offsets = FloatArray(COMPOSE_FRAMES + 1)
        val values = FloatArray(COMPOSE_FRAMES + 1)
        for (k in 0..COMPOSE_FRAMES) {
            val tau = nanos * k / COMPOSE_FRAMES
            val elapsed = now + tau - start - delay
            val under = when {
                elapsed < 0L -> from
                elapsed >= duration -> target
                else -> running.getValueFromNanos(elapsed, from, target, v0)
            }
            offsets[k] = k.toFloat() / COMPOSE_FRAMES
            values[k] = under + (t - under) * s.getValueFromNanos(tau, 0f, 1f, 0f)
        }
        offsets[COMPOSE_FRAMES] = 1f
        animateKeyframes(offsets, values, FloatTweenSpec((nanos / 1_000_000L).toInt(), 0, LinearEasing), now)
        return true
    }

    fun velocityAt(now: Long): Float {
        val s = spec
        if (!active || s == null || start == UNSET || now == UNSET) return 0f
        val elapsed = now - start - delay
        if (elapsed < 0L) return 0f
        val offsets = kfOffsets
        val values = kfValues
        if (offsets != null && values != null) {
            val t = elapsed.coerceIn(0L, duration)
            val t2 = minOf(t + 1_000_000L, duration)
            if (t2 <= t) return 0f
            val a = keyframeValue(offsets, values, s.getValueFromNanos(t, 0f, 1f, 0f))
            val b = keyframeValue(offsets, values, s.getValueFromNanos(t2, 0f, 1f, 0f))
            return (b - a) / ((t2 - t) / 1_000_000_000f)
        }
        return s.getVelocityFromNanos(elapsed.coerceIn(0L, duration), from, target, v0)
    }

    fun capExit(now: Long, cap: Long) {
        if (!active) return
        val played = if (start == UNSET) 0L else now - start
        val left = duration + delay - played
        if (left <= cap) return
        if (cap <= 0L) return snapTo(target)
        delay -= played
        start = now
        playbackRate = left.toDouble() / cap
    }

    fun tick(now: Long): Boolean {
        if (!active) return false
        val s = spec ?: run { snapTo(target); return false }
        if (start == UNSET) start = now
        val elapsed = ((now - start) * playbackRate).toLong() - delay
        if (elapsed < 0L) {
            value = from
            inDelay = true
        } else if (elapsed >= duration) {
            value = target
            active = false
            inDelay = false
            kfOffsets = null
            kfValues = null
        } else {
            val offsets = kfOffsets
            val values = kfValues
            value = if (offsets != null && values != null) {
                keyframeValue(offsets, values, s.getValueFromNanos(elapsed, 0f, 1f, 0f))
            } else {
                s.getValueFromNanos(elapsed, from, target, v0)
            }
            inDelay = false
        }
        return active
    }

    companion object {
        const val UNSET = Long.MIN_VALUE
        const val MAX_DELAY_NANOS: Long = 10_000_000_000L
        private const val COMPOSE_FRAMES = 12
    }
}

internal fun keyframeValue(offsets: FloatArray, values: FloatArray, progress: Float): Float {
    val last = offsets.size - 1
    var i = 0
    if (progress >= offsets[last]) {
        i = last - 1
    } else {
        while (i < last - 1 && progress >= offsets[i + 1]) i++
    }
    val span = offsets[i + 1] - offsets[i]
    if (span <= 0f) return if (progress >= offsets[i + 1]) values[i + 1] else values[i]
    return values[i] + (values[i + 1] - values[i]) * ((progress - offsets[i]) / span)
}

internal fun MorphEase.toFloatSpec(duration: Duration, threshold: Float): FloatAnimationSpec = when (this) {
    is MorphEase.Curve -> FloatTweenSpec(duration.inWholeMilliseconds.toInt().coerceAtLeast(0), 0, easing)
    is MorphEase.Spring -> FloatSpringSpec(
        dampingRatio = dampingRatio.coerceAtLeast(0.01f),
        stiffness = (stiffness / mass).coerceAtLeast(1f),
        visibilityThreshold = threshold,
    )
}
