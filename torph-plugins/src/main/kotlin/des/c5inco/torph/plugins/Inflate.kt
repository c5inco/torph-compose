package des.c5inco.torph.plugins

import androidx.compose.animation.core.CubicBezierEasing
import des.c5inco.torph.compose.InternalTorphApi
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.morphPlugin

/**
 * Letter by letter, text inflates in past full size and settles; old text swells and pops away.
 * [overshoot] is how far past full size a letter swells, as a share of its size, and [stagger] the
 * delay between letters as a share of the duration.
 */
public fun inflate(overshoot: Float = 0.2f, stagger: Float = 0.1f): MorphPlugin =
    if (overshoot == 0.2f && stagger == 0.1f) DefaultInflate else InflatePlugin(overshoot, stagger)

// Built once: `listOf(inflate())` inline would otherwise rebuild it on every recomposition.
private val DefaultInflate: MorphPlugin by lazy { InflatePlugin(0.2f, 0.1f) }

@OptIn(InternalTorphApi::class)
private data class InflatePlugin(val overshoot: Float, val stagger: Float) : MorphPlugin by buildInflate(overshoot, stagger) {
    // Its own hooks read no pre-morph state: only classic()'s rolling digits do.
    override fun needsSnapshots(state: Any?): Boolean = classic().needsSnapshots(state)
}

private val Inflating = MorphEase.Curve(CubicBezierEasing(0.3f, 0.7f, 0.4f, 1f))

private fun buildInflate(overshoot: Float, step: Float): MorphPlugin = morphPlugin("inflate", extends = classic()) {
    val swell = 1f + overshoot
    letters = true
    text {
        enter {
            val d = delta
            delay = stagger(step, cap = 0.3f)
            keyframes(ease = Inflating) {
                at(0f, offsetX = d.x, offsetY = d.y, scale = 0f, alpha = 0f)
                at(0.6f, scale = swell, alpha = 1f)
                at(1f, offsetX = 0f, offsetY = 0f, scale = 1f)
            }
        }
        // All at once: a quick swell, then gone, out of the way of what arrives.
        exit {
            val d = delta
            keyframes(duration = duration * 0.5, ease = EaseIn) {
                at(0f, scale = 1f)
                at(0.4f, scale = swell, alpha = 1f)
                at(1f, offsetX = d.x, offsetY = d.y, scale = 0f, alpha = 0f)
            }
        }
    }
}
