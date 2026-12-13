package des.c5inco.torph.plugins

import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.morphPlugin
import des.c5inco.torph.core.MorphSegment

/**
 * A changed word swaps whole, instead of morphing the letters it shares.
 *
 * Unlike motion plugins in this catalogue, `words()` only changes cutting and matching, so it
 * composes ahead of [standard] or another motion plugin such as [slot] without taking over its
 * motion hooks.
 */
public fun words(): MorphPlugin = DefaultWords

private val DefaultWords: MorphPlugin by lazy {
    morphPlugin("words") {
        claim { _, _ -> true }
        segment { word, ctx -> listOf(MorphSegment(id = ctx.id(word), text = word)) }
    }
}
