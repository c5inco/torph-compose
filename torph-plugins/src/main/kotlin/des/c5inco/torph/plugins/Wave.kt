package des.c5inco.torph.plugins

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import des.c5inco.torph.compose.InternalTorphApi
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.morphPlugin

/**
 * Letter by letter, text drops in from [height] above with a bounce and falls away under its own
 * weight. [stagger] is the delay between letters as a share of the duration. Its own ease is an
 * underdamped spring, used when `TextMorph` sets none.
 */
public fun wave(height: TextUnit = 0.6.em, stagger: Float = 0.12f): MorphPlugin =
    if (height == 0.6.em && stagger == 0.12f) DefaultWave else WavePlugin(height, stagger)

// Built once: `listOf(wave())` inline would otherwise rebuild it on every recomposition.
private val DefaultWave: MorphPlugin by lazy { WavePlugin(0.6.em, 0.12f) }

@OptIn(InternalTorphApi::class)
private data class WavePlugin(val height: TextUnit, val stagger: Float) : MorphPlugin by buildWave(height, stagger) {
    // Its own hooks read no pre-morph state: only classic()'s rolling digits do.
    override fun needsSnapshots(state: Any?): Boolean = classic().needsSnapshots(state)
}

// Speeds up like a drop.
private val Fall = MorphEase.Curve(CubicBezierEasing(0.4f, 0f, 1f, 1f))

private fun buildWave(height: TextUnit, step: Float): MorphPlugin = morphPlugin("wave", extends = classic()) {
    // Underdamped, so each letter lands with a little bounce.
    ease = MorphEase.Spring(stiffness = 320f, damping = 14f)
    letters = true
    text {
        enter {
            val d = delta
            delay = stagger(step, cap = 0.3f)
            from(offsetX = d.x, offsetY = d.y - height.toPx(), rotation = -6f, alpha = 0f)
        }
        // All at once, with no stagger: leaving text gets out of the way of what arrives. The fade
        // starts at once, so it reads as gone straight away.
        exit {
            val d = delta
            to(offsetX = d.x, offsetY = d.y + height.toPx(), rotation = 10f, duration = duration * 0.4, ease = Fall)
            to(alpha = 0f, duration = duration * 0.25, ease = EaseOut)
        }
    }
}
