package des.c5inco.torph.plugins

import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.morphPlugin
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Matched text slides into place, even after the first edit. A caret backspaces unmatched letters
 * in reverse order, then types the arrivals. Letters that haven't appeared yet disappear without
 * a keystroke on interruption. Each [keystroke] takes the same time regardless of
 * the morph's duration, so a longer edit takes longer to type. A letter waits at
 * most 10 seconds, so past about 220 keystrokes at the default pace the rest type in together.
 */
public fun typewriter(keystroke: Duration = 45.milliseconds): MorphPlugin =
    if (keystroke == 45.milliseconds) DefaultTypewriter else TypewriterPlugin(keystroke)

// Built once: `listOf(typewriter())` inline would otherwise rebuild it on every recomposition.
private val DefaultTypewriter: MorphPlugin by lazy { TypewriterPlugin(45.milliseconds) }

private data class TypewriterPlugin(val keystroke: Duration) : MorphPlugin by buildTypewriter(keystroke)

private fun buildTypewriter(keystroke: Duration): MorphPlugin = morphPlugin("typewriter", extends = standard()) {
    letters = true
    runs {
        claim { _, _ -> true }
        enter(null)
        exit(null)
    }
    text {
        // Last letter first, each holding the caret until it goes. A letter not typed yet is not
        // shown, so it goes at once, without a keystroke.
        exit {
            if (index < 0) {
                discard()
                return@exit
            }
            keyframes(delay = keystroke * (leaving - 1 - index).coerceAtLeast(0), duration = keystroke, ease = Linear) {
                at(0f, alpha = 1f, caret = 1f)
                at(0.999f, alpha = 1f, caret = 1f)
                at(1f, alpha = 0f, caret = 0f)
            }
        }
        // Type in reading order once all departures have finished.
        enter {
            keyframes(delay = keystroke * (leaving + index.coerceAtLeast(0)), duration = keystroke, ease = Linear) {
                at(0f, alpha = 0f)
                at(0.001f, alpha = 1f, caret = 1f)
                at(0.999f, alpha = 1f, caret = 1f)
                at(1f, alpha = 1f, caret = 0f)
            }
        }
    }
}
