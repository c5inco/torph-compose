package des.c5inco.torph.plugins

import des.c5inco.torph.compose.InternalTorphApi
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.morphPlugin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Old text backspaces from the end, then the new text types in, letter by letter with a caret
 * passing along. Each [keystroke] takes the same time whatever the morph's duration, so a long
 * change takes longer to type; text that stays slides over the morph's duration. A letter waits at
 * most 10 seconds, so past about 220 keystrokes at the default pace the rest type in together.
 */
public fun typewriter(keystroke: Duration = 45.milliseconds): MorphPlugin =
    if (keystroke == 45.milliseconds) DefaultTypewriter else TypewriterPlugin(keystroke)

// Built once: `listOf(typewriter())` inline would otherwise rebuild it on every recomposition.
private val DefaultTypewriter: MorphPlugin by lazy { TypewriterPlugin(45.milliseconds) }

@OptIn(InternalTorphApi::class)
private data class TypewriterPlugin(val keystroke: Duration) : MorphPlugin by buildTypewriter(keystroke) {
    // Its own hooks read no pre-morph state: only classic()'s rolling digits do.
    override fun needsSnapshots(state: Any?): Boolean = classic().needsSnapshots(state)
}

private fun buildTypewriter(keystroke: Duration): MorphPlugin = morphPlugin("typewriter", extends = classic()) {
    letters = true
    text {
        // Last letter first, each holding the caret until it goes. A letter not typed yet is not
        // shown, so it goes at once, without a keystroke.
        exit {
            if (index < 0) {
                discard()
                return@exit
            }
            delay = keystroke * (leaving - 1 - index).coerceAtLeast(0)
            keyframes(duration = keystroke, ease = Linear) {
                at(0f, alpha = 1f, caret = 1f)
                at(0.999f, alpha = 1f, caret = 1f)
                at(1f, alpha = 0f, caret = 0f)
            }
        }
        // Once the old text is gone, in reading order, the caret passing along.
        enter {
            delay = keystroke * (leaving + index.coerceAtLeast(0))
            keyframes(duration = keystroke, ease = Linear) {
                at(0f, alpha = 0f)
                at(0.001f, alpha = 1f, caret = 1f)
                at(0.999f, alpha = 1f, caret = 1f)
                at(1f, alpha = 1f, caret = 0f)
            }
        }
    }
}
