package des.c5inco.torph.compose

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.LinearEasing
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** How segments travel. Mirrors torph's `ease` option: a timing curve or a physical spring. */
public sealed interface MorphEase {
    /** Duration-based easing; the duration comes from `TextMorph(duration = ...)`. */
    public data class Curve(val easing: Easing = MorphEasings.Default) : MorphEase

    /**
     * Physical spring in torph's units (stiffness, damping coefficient, mass). Duration is ignored.
     *
     * Unlike torph there is no `precision`: torph bakes a spring into a fixed-length CSS curve and
     * needs a cutoff to pick its length, while this runs the spring live, keeps its velocity when
     * retargeted, and stops once movement is under half a pixel (fades under 0.001 of alpha). Keyframes
     * stop within 0.001 of their progress, so on a short move a keyframed spring runs longer than the
     * same move with `from`.
     */
    public data class Spring(
        val stiffness: Float = 100f,
        val damping: Float = 10f,
        val mass: Float = 1f,
    ) : MorphEase {
        /** Damping ratio from torph's damping coefficient: c / (2√(km)). 1 = critically damped. */
        internal val dampingRatio: Float get() = damping / (2f * sqrt(stiffness * mass))
    }
}

/**
 * How long torph says this spring takes: until it stays within 0.001 of rest for 100 ms, as upstream's
 * `computeDuration` finds it. Hooks see it as the morph's duration. Cached per spring, as upstream
 * caches it, so the loop runs once for each set of parameters.
 */
internal val MorphEase.Spring.settleDuration: Duration
    get() = timing().duration

/**
 * This spring's position over its [settleDuration] as an [Easing] from 0 to 1, ending exactly at 1:
 * upstream's `linear()` curve, for a track that runs the spring over a duration of its own.
 */
internal fun MorphEase.Spring.asTimedEasing(): Easing = timing()

private class SpringTiming(val spring: MorphEase.Spring) : Easing {
    private val omega0 = sqrt(spring.stiffness.toDouble() / spring.mass)
    private val zeta = spring.damping / (2 * sqrt(spring.stiffness.toDouble() * spring.mass))
    val duration = springSettleMillis(omega0, zeta).milliseconds
    private val seconds = duration.inWholeMilliseconds / 1000.0

    override fun transform(fraction: Float): Float =
        if (fraction >= 1f) 1f else springPosition(fraction * seconds, omega0, zeta).toFloat()
}

// Most overrides in one morph use the same immutable spring. Keep that hit off the LRU lock.
@Volatile private var lastTiming: SpringTiming? = null

private fun MorphEase.Spring.timing(): SpringTiming {
    lastTiming?.let { if (it.spring == this) return it }
    val timing = synchronized(settleCache) { settleCache[this] } ?: SpringTiming(this).also {
        synchronized(settleCache) { settleCache[this] = it }
    }
    lastTiming = timing
    return timing
}

private const val SETTLE_CACHE_MAX = 64

private val settleCache = object : LinkedHashMap<MorphEase.Spring, SpringTiming>(SETTLE_CACHE_MAX, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<MorphEase.Spring, SpringTiming>): Boolean =
        size > SETTLE_CACHE_MAX
}

/** Upstream torph's `computeDuration` at precision 0.001, step for step. */
private fun springSettleMillis(omega0: Double, zeta: Double): Long {
    val step = 0.001
    var settledSince = 0.0
    var t = 0.0
    while (t < 10.0) {
        if (abs(springPosition(t, omega0, zeta) - 1) > 0.001) {
            settledSince = 0.0
        } else {
            settledSince += step
            if (settledSince > 0.1) return ceil((t - settledSince + step) * 1000).toLong()
        }
        t += step
    }
    return 10_000L
}

/**
 * Where a unit spring is at [t] seconds, as upstream's `springPosition`, with one deliberate
 * difference: at a damping ratio of 1 upstream divides by zero, gets NaN, counts it as settled and
 * reports about 0 ms. Near 1 this uses the critically damped solution instead, which joins the
 * other two smoothly (`Spring(100f, 20f)` settles in 924 ms, as do ratios 1 ± 5e-6).
 */
private fun springPosition(t: Double, omega0: Double, zeta: Double): Double {
    if (abs(zeta - 1) < 1e-6) return 1 - (1 + omega0 * t) * exp(-omega0 * t)
    if (zeta < 1) {
        val omegaD = omega0 * sqrt(1 - zeta * zeta)
        return 1 - exp(-zeta * omega0 * t) * (cos(omegaD * t) + (zeta * omega0 / omegaD) * sin(omegaD * t))
    }
    val s = sqrt(zeta * zeta - 1)
    val r1 = -omega0 * (zeta + s)
    val r2 = -omega0 * (zeta - s)
    val b = -r1 / (r2 - r1)
    val a = 1 - b
    return 1 - a * exp(r1 * t) - b * exp(r2 * t)
}

/** Curves that ship with torph's site and easing.dev, expressed as Compose [Easing]s. */
public object MorphEasings {
    /** torph's default: `cubic-bezier(0.19, 1, 0.22, 1)` (ease-out-expo). */
    public val Default: Easing = CubicBezierEasing(0.19f, 1f, 0.22f, 1f)
    public val EaseOutQuint: Easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    public val EaseInOutCubic: Easing = CubicBezierEasing(0.65f, 0f, 0.35f, 1f)
    public val EaseOutBack: Easing = CubicBezierEasing(0.34f, 1.56f, 0.64f, 1f)
    public val Material: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    /** CSS's `ease-out`: `cubic-bezier(0, 0, 0.58, 1)`. */
    public val EaseOut: Easing = CubicBezierEasing(0f, 0f, 0.58f, 1f)
    public val Linear: Easing = LinearEasing

    /** Named presets for pickers. */
    public val presets: List<Pair<String, Easing>> = listOf(
        "ease-out-expo (default)" to Default,
        "ease-out-quint" to EaseOutQuint,
        "ease-in-out-cubic" to EaseInOutCubic,
        "ease-out-back" to EaseOutBack,
        "material emphasized" to Material,
        "linear" to Linear,
    )
}

private val bezierRegex = Regex("""cubic-bezier\(\s*([-\d.eE]+)\s*,\s*([-\d.eE]+)\s*,\s*([-\d.eE]+)\s*,\s*([-\d.eE]+)\s*\)""")

/**
 * Parses a CSS `cubic-bezier(x1, y1, x2, y2)` string (or the keywords `linear`, `ease`, `ease-in`,
 * `ease-out`, `ease-in-out`) into an [Easing], so a CSS easing string can be used as written.
 */
public fun cssCubicBezier(css: String): Easing {
    val s = css.trim()
    when (s.lowercase()) {
        "linear" -> return LinearEasing
        "ease" -> return CubicBezierEasing(0.25f, 0.1f, 0.25f, 1f)
        "ease-in" -> return CubicBezierEasing(0.42f, 0f, 1f, 1f)
        "ease-out" -> return MorphEasings.EaseOut
        "ease-in-out" -> return CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
    }
    val m = bezierRegex.matchEntire(s) ?: throw IllegalArgumentException("Not a cubic-bezier: $css")
    val (a, b, c, d) = m.destructured
    return CubicBezierEasing(a.toFloat(), b.toFloat(), c.toFloat(), d.toFloat())
}
