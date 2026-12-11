package des.c5inco.torph.compose

import androidx.compose.animation.core.FloatAnimationSpec
import androidx.compose.animation.core.FloatSpringSpec
import androidx.compose.animation.core.FloatTweenSpec
import kotlin.time.Duration

/**
 * One animated float with plain fields, driven by [TextMorphState]'s single frame loop.
 *
 * Unlike `Animatable`, reading or advancing it allocates nothing: values come straight from
 * [FloatAnimationSpec.getValueFromNanos]. Retargeting captures the current value and velocity, so
 * interrupted animations continue smoothly for both tweens and springs.
 */
internal class Channel(initial: Float) {
    var value: Float = initial
        private set
    var target: Float = initial
        private set
    var active: Boolean = false
        private set

    private var from = initial
    private var v0 = 0f
    private var start = UNSET
    private var delay = 0L
    private var duration = 0L
    private var spec: FloatAnimationSpec? = null
    /** Velocity handed over by [snapTo] for the next [animateTo] to start with. */
    private var carried = 0f
    private var inDelay = false

    /** True while the channel is waiting out a positive delay before its animation begins. */
    val isDelayed: Boolean get() = active && inDelay

    fun snapTo(v: Float, velocity: Float = 0f) {
        value = v; target = v; active = false; v0 = 0f; delay = 0L; inDelay = false; carried = velocity
    }

    /**
     * Moves the channel by [delta] into new coordinates. A channel still waiting out its delay
     * keeps its pending animation; any other stops and carries its velocity to the next [animateTo].
     */
    fun rebase(delta: Float, now: Long) {
        if (isDelayed) {
            value += delta; from += delta; target += delta
        } else {
            snapTo(value + delta, velocityAt(now))
        }
    }

    /** Shifts [value] and [target] on an idle channel while preserving any carried velocity. */
    fun offsetBy(delta: Float) {
        value += delta
        target += delta
    }

    /** Retarget to [t]. [now] is the last frame time, or [UNSET] when no frame loop is running. */
    fun animateTo(t: Float, s: FloatAnimationSpec, now: Long, delayNanos: Long = 0L) {
        val vel = if (active) velocityAt(now) else carried
        carried = 0f
        from = value
        delay = delayNanos.coerceIn(0L, MAX_DELAY_NANOS)
        // Holding still during a delay brings the channel to rest before the animation starts.
        v0 = if (delay > 0L) 0f else vel
        target = t
        spec = s
        start = now
        if (from == target && v0 == 0f) { active = false; delay = 0L; inDelay = false; return }
        duration = s.getDurationNanos(from, target, v0)
        active = duration > 0L || delay > 0L
        inDelay = active && delay > 0L
        if (!active) value = target
    }

    fun velocityAt(now: Long): Float {
        val s = spec
        if (!active || s == null || start == UNSET || now == UNSET) return 0f
        val elapsed = now - start - delay
        if (elapsed < 0L) return 0f
        return s.getVelocityFromNanos(elapsed.coerceIn(0L, duration), from, target, v0)
    }

    /** Advance to [now]; returns true while still moving. */
    fun tick(now: Long): Boolean {
        if (!active) return false
        val s = spec ?: run { snapTo(target); return false }
        if (start == UNSET) start = now
        val elapsed = now - start - delay
        if (elapsed < 0L) {
            value = from
            inDelay = true
        } else if (elapsed >= duration) {
            value = target
            active = false
            inDelay = false
        } else {
            value = s.getValueFromNanos(elapsed, from, target, v0)
            inDelay = false
        }
        return active
    }

    companion object {
        const val UNSET = Long.MIN_VALUE
        /** Upper bound on per-channel delay (10 s) so absurd or infinite delays cannot hang the loop. */
        const val MAX_DELAY_NANOS: Long = 10_000_000_000L
    }
}

/** Float spec for one channel: tween for curves, physical spring for springs. */
internal fun MorphEase.toFloatSpec(duration: Duration, threshold: Float): FloatAnimationSpec = when (this) {
    is MorphEase.Curve -> FloatTweenSpec(duration.inWholeMilliseconds.toInt().coerceAtLeast(0), 0, easing)
    is MorphEase.Spring -> FloatSpringSpec(
        dampingRatio = dampingRatio.coerceAtLeast(0.01f),
        stiffness = (stiffness / mass).coerceAtLeast(1f),
        visibilityThreshold = threshold,
    )
}
