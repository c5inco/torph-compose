package des.c5inco.torph.plugins

import des.c5inco.torph.compose.ClassicPlugin
import des.c5inco.torph.compose.FadeTextPlugin
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.NumbersOwnerPlugin
import des.c5inco.torph.compose.OdometerPlugin
import des.c5inco.torph.compose.ScaleTextPlugin

/**
 * This library's look as one plugin: [numbers] and a [fade] for plain text, which it owns, so a plugin
 * built on it with `morphPlugin(name, extends = classic())` keeps whichever text hooks it does not set.
 * Digits slide in masked slots. Use [odometer] for intermediate digits.
 *
 * Leaving `TextMorph(plugins = ...)` unset still draws this library's older look, which also scales
 * arriving and leaving text from half size; upstream's `groups()` is not ported yet.
 */
public fun classic(): MorphPlugin = ClassicPlugin

/** Plain text fades in where it lands and fades out where it leaves, sliding with its neighbours. */
public fun fade(): MorphPlugin = FadeTextPlugin

/**
 * Figures morph by place. Digits arrive from above and symbols from below, fading behind a mask.
 * Without a plugin that owns digits, a number is plain text.
 */
public fun numbers(): MorphPlugin = NumbersOwnerPlugin

/** Turn with the figure's value, or always in one direction. */
public enum class OdometerTrend { Auto, Up, Down }

private val wheels = OdometerTrend.entries.associateWith { OdometerPlugin(when (it) {
    OdometerTrend.Auto -> 0
    OdometerTrend.Up -> 1
    OdometerTrend.Down -> -1
}) }

/** Each place turns through the intermediate digits. New places turn from zero. */
public fun odometer(trend: OdometerTrend = OdometerTrend.Auto): MorphPlugin = wheels.getValue(trend)

/**
 * Text grows from [from] of its size as it arrives and shrinks to it as it leaves, alongside whatever
 * moves it.
 */
public fun scale(from: Float = 0.95f): MorphPlugin = ScaleTextPlugin(from)
