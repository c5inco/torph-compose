package des.c5inco.torph.plugins

import des.c5inco.torph.compose.ClassicPlugin
import des.c5inco.torph.compose.FadeTextPlugin
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.NumbersOwnerPlugin
import des.c5inco.torph.compose.ScaleTextPlugin

/**
 * torph's own look as one plugin: [numbers] and a [fade] for plain text, which it owns, so a plugin
 * built on it with `morphPlugin(name, extends = classic())` keeps whichever text hooks it does not set.
 *
 * Leaving `TextMorph(plugins = ...)` unset still draws this library's older look, which also scales
 * arriving and leaving text from half size; upstream's `groups()` is not ported yet.
 */
public fun classic(): MorphPlugin = ClassicPlugin

/** Plain text fades in where it lands and fades out where it leaves, sliding with its neighbours. */
public fun fade(): MorphPlugin = FadeTextPlugin

/**
 * Figures morph digit by digit: digits are matched by place value and roll the way the value went,
 * through the digits between, while signs, separators and digits that do not roll fade. Without a
 * plugin that owns digits, a number is plain text.
 */
public fun numbers(): MorphPlugin = NumbersOwnerPlugin

/**
 * Text grows from [from] of its size as it arrives and shrinks to it as it leaves, alongside whatever
 * moves it.
 */
public fun scale(from: Float = 0.95f): MorphPlugin = ScaleTextPlugin(from)
