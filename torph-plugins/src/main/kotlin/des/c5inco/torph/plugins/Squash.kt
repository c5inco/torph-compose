package des.c5inco.torph.plugins

import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import des.c5inco.torph.compose.InternalTorphApi
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.morphPlugin

/**
 * Like a cartoon: letters hop to new places, crouching, stretching and landing with a splat; new
 * ones drop in and bounce, old ones pop away. [stretch] is the most a letter stretches, as a share
 * of its size, and [hop] how high a letter hops. Upstream shows it with a 700 ms duration.
 */
public fun squash(stretch: Float = 0.5f, hop: TextUnit = 0.6.em): MorphPlugin =
    if (stretch == 0.5f && hop == 0.6.em) DefaultSquash else SquashPlugin(stretch, hop)

// Built once: `listOf(squash())` inline would otherwise rebuild it on every recomposition.
private val DefaultSquash: MorphPlugin by lazy { SquashPlugin(0.5f, 0.6.em) }

@OptIn(InternalTorphApi::class)
private data class SquashPlugin(val stretch: Float, val hop: TextUnit) : MorphPlugin by buildSquash(stretch, hop) {
    // Its own hooks read no pre-morph state: only classic()'s rolling digits do.
    override fun needsSnapshots(state: Any?): Boolean = classic().needsSnapshots(state)
}

// Squashes pivot on the baseline, so letters land on the line rather than shrinking into the air.
private val Baseline = TransformOrigin(0.5f, 1f)

// Each letter's lean, by its place: a jumble, so they don't move as one.
private val Tilt = floatArrayOf(-9f, 6f, -4f, 10f, -7f, 3f, 8f, -5f)

private fun tilt(index: Int): Float = Tilt[Math.floorMod(index, Tilt.size)]

private fun buildSquash(stretch: Float, hop: TextUnit): MorphPlugin = morphPlugin("squash", extends = classic()) {
    val s = stretch
    val tallX = 1 - s / 2
    val tallY = 1 + s
    val flatX = 1 + s
    val flatY = 1 - s / 2
    letters = true
    text {
        // A hop, not a slide: crouch, take off stretched, arc over, land squashed, wobble.
        persist {
            val x = delta.x
            val y = delta.y
            if (x == 0f && y == 0f) return@persist
            val t = tilt(index)
            val h = hop.toPx()
            origin = Baseline
            delay = duration * (0.03 * Math.floorMod(index, 4))
            keyframes(duration = duration * 1.4, ease = EaseInOut) {
                at(0f, offsetX = x, offsetY = y, scaleX = 1f, scaleY = 1f, rotation = 0f)
                at(0.12f, offsetX = x, offsetY = y, scaleX = flatX, scaleY = flatY, rotation = 0f)
                at(0.3f, offsetX = x * 0.75f, offsetY = y * 0.75f - h * 0.7f, scaleX = tallX, scaleY = tallY, rotation = t)
                at(0.48f, offsetX = x * 0.5f, offsetY = y * 0.5f - h, scaleX = 1f, scaleY = 1f, rotation = -t)
                at(0.64f, offsetX = x * 0.15f, offsetY = y * 0.15f - h * 0.5f, scaleX = tallX, scaleY = tallY, rotation = 0f)
                at(0.76f, offsetX = 0f, offsetY = 0f, scaleX = flatX, scaleY = flatY, rotation = 0f)
                at(0.87f, offsetX = 0f, offsetY = 0f, scaleX = 1 - s / 5, scaleY = 1 + s / 4, rotation = 0f)
                at(1f, offsetX = 0f, offsetY = 0f, scaleX = 1f, scaleY = 1f, rotation = 0f)
            }
        }
        // Dropped in tall, one after another: a splat, a bounce, a smaller bounce.
        enter {
            val x = delta.x
            val y = delta.y
            val t = tilt(index)
            val h = hop.toPx()
            origin = Baseline
            delay = stagger(0.05f, cap = 1f / 3f)
            keyframes(duration = duration * 1.5, ease = EaseOut) {
                at(0f, offsetX = x, offsetY = y - 1.2f * em, scaleX = tallX, scaleY = tallY, rotation = t, alpha = 0f)
                at(0.15f, alpha = 1f)
                at(0.4f, offsetX = 0f, offsetY = 0f, scaleX = flatX, scaleY = flatY, rotation = 0f)
                at(0.58f, offsetX = 0f, offsetY = -0.4f * h, scaleX = 0.92f, scaleY = 1.12f, rotation = -t / 2)
                at(0.74f, offsetX = 0f, offsetY = 0f, scaleX = 1.12f, scaleY = 0.9f, rotation = 0f)
                at(0.86f, offsetX = 0f, offsetY = -0.1f * h, scaleX = 1f, scaleY = 1f, rotation = 0f)
                at(1f, offsetX = 0f, offsetY = 0f, scaleX = 1f, scaleY = 1f, rotation = 0f)
            }
        }
        // A crouch, then up and away with a spin.
        exit {
            val d = delta
            val t = tilt(index)
            origin = Baseline
            keyframes(duration = duration * 0.8, ease = EaseIn) {
                at(0f, offsetX = 0f, offsetY = 0f, scaleX = 1f, scaleY = 1f, rotation = 0f, alpha = 1f)
                at(0.3f, offsetX = d.x * 0.2f, offsetY = d.y * 0.2f, scaleX = flatX, scaleY = flatY, rotation = 0f)
                at(1f, offsetX = d.x, offsetY = d.y - 1.4f * em, scaleX = tallX, scaleY = tallY, rotation = t * 3, alpha = 0f)
            }
        }
    }
}
