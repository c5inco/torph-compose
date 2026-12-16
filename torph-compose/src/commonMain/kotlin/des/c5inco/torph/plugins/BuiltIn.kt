package des.c5inco.torph.plugins

import des.c5inco.torph.compose.StandardPlugin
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
 */
public fun standard(): MorphPlugin = StandardPlugin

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
 * Plain text fades individually. Add [groups] for long replacements, or put [odometer] before
 * a text effect that extends [standard] so the wheels still claim figures first.
 * Extensions hook `MorphKinds.WHEEL_UP` and `MorphKinds.WHEEL_DOWN` for digits, not `MorphKinds.DIGIT`.
 */
public fun odometer(trend: OdometerTrend = OdometerTrend.Auto): MorphPlugin = wheels.getValue(trend)

/**
 * Text grows from [from] of its size as it arrives and shrinks to it as it leaves, alongside whatever
 * moves it.
 */
public fun scale(from: Float = 0.95f): MorphPlugin = ScaleTextPlugin(from)
