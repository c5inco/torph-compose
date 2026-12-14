package des.c5inco.torph.plugins

import des.c5inco.torph.compose.ClassicPlugin
import des.c5inco.torph.compose.FadeTextPlugin
import des.c5inco.torph.compose.GroupsPlugin
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.NumbersOwnerPlugin
import des.c5inco.torph.compose.OdometerPlugin
import des.c5inco.torph.compose.ScaleTextPlugin

/**
 * This library's look as one plugin: [numbers], [groups] and a [fade] for plain text, which it
 * owns, so a plugin built on it with `morphPlugin(name, extends = standard())` keeps whichever text
 * hooks it does not set. Digits slide in masked slots; a replaced run of six or more boxes
 * collapses and arrives as one shape. Use [odometer] for rolling intermediate digits.
 *
 * This is the plugin called `classic()` in upstream torph 0.2.
 */
public fun standard(): MorphPlugin = ClassicPlugin

/**
 * The original Compose renderer: the old diff, rolling odometer strips and half-size text transitions.
 * Pass `plugins = listOf(classic())` alone. Unlike upstream, where `classic()` is the 0.2 default,
 * this selects a different renderer. Use [standard] to extend the 0.2 look. One change from the
 * renderer before plugins: leaving text is no longer cut off at a shrinking edge.
 */
public fun classic(): MorphPlugin = LegacyRenderer

internal data object LegacyRenderer : MorphPlugin {
    override val name: String = "classic"
}

/** Plain text fades in where it lands and fades out where it leaves, sliding with its neighbours. */
public fun fade(): MorphPlugin = FadeTextPlugin

/**
 * A wholly replaced run of six or more boxes scales towards its combined centre as it fades out,
 * and arrives as one shape in reverse.
 */
public fun groups(): MorphPlugin = GroupsPlugin

/**
 * Figures morph by place. Digits arrive from above and symbols from below, fading behind a mask.
 * Without a plugin that claims figures, a number is plain text.
 */
public fun numbers(): MorphPlugin = NumbersOwnerPlugin

/** Turn with the figure's value, or always in one direction. */
public enum class OdometerTrend { Auto, Up, Down }

private val wheels = OdometerTrend.entries.associateWith {
    OdometerPlugin(
        when (it) {
            OdometerTrend.Auto -> 0
            OdometerTrend.Up -> 1
            OdometerTrend.Down -> -1
        },
    )
}

/**
 * Each place turns through the intermediate digits on `"wheel-up"` and `"wheel-down"` slots, with
 * affixes as plain text. New places turn from zero.
 * Extensions hook `MorphKinds.WHEEL_UP` and `MorphKinds.WHEEL_DOWN` for digits, not `MorphKinds.DIGIT`.
 */
public fun odometer(trend: OdometerTrend = OdometerTrend.Auto): MorphPlugin = wheels.getValue(trend)

/**
 * Text grows from [from] of its size as it arrives and shrinks to it as it leaves, alongside whatever
 * moves it.
 */
public fun scale(from: Float = 0.95f): MorphPlugin = ScaleTextPlugin(from)
