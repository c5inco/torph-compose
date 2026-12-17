package des.c5inco.torph.plugins

import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.morphPlugin

/**
 * A letter that only changes case keeps its box and pops to the new case in place.
 */
public fun caseless(): MorphPlugin = DefaultCaseless

private val DefaultCaseless: MorphPlugin by lazy {
    val base = standard()
    morphPlugin("caseless", extends = base) {
        fold = { it.lowercase() }
        affinity { from, to ->
            if (from.lowercase() == to.lowercase()) 1.0 else base.affinity(from, to)
        }
        text {
            persist {
                if (was != null && was != segment.text) {
                    from(scale = 0.7f, alpha = 0.4f)
                }
            }
        }
    }
}
