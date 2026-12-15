package des.c5inco.torph.plugins

import androidx.annotation.RequiresApi
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.MorphPluginBuilder
import des.c5inco.torph.compose.morphPlugin
import des.c5inco.torph.core.MorphSegment
import kotlin.math.abs

/** Let each box run its own animation even when an entire run changes. */
internal fun MorphPluginBuilder.individual() {
    runs { claim { _, _ -> true }; enter(null); exit(null) }
}

/** Letters rise into focus, then blur as they leave. Hardware blur caps at 64 px.
 * Software canvases and Android below API 31 keep the motion without blur. */
@RequiresApi(31)
public fun blur(amount: TextUnit = 0.1.em, rise: TextUnit = 0.35.em, stagger: Float = 0.15f): MorphPlugin =
    morphPlugin("blur", standard(), Triple(amount, rise, stagger)) {
        ease = MorphEase.Spring(stiffness = 265f, damping = 32.6f)
        letters = true
        maxShift = 3
        individual()
        text {
            enter {
                delay = stagger(stagger, 0.3f)
                from { offsetY = delta.y + rise.toPx(); blur = amount.toPx(); alpha = 0f }
            }
            exit {
                delay = stagger(stagger, 0.3f)
                to { offsetY = delta.y - rise.toPx(); blur = amount.toPx(); alpha = 0f }
            }
        }
    }

private val drift = floatArrayOf(-0.5f, 0.35f, -0.2f, 0.6f, -0.4f, 0.15f, 0.5f, -0.3f)
private val wisp = MorphEase.Curve(CubicBezierEasing(0.3f, 0.2f, 0.4f, 1f))

/** Letters drift in alternating directions as they rise [rise] em. Hardware blur caps at 64 px.
 * Software canvases and Android below API 31 keep the motion without blur. */
@RequiresApi(31)
public fun smoke(rise: Float = 1.4f): MorphPlugin = morphPlugin("smoke", standard(), rise) {
    letters = true
    individual()
    text {
        enter {
            delay = duration * (0.15 + index * 0.25 / maxOf(1, arriving))
            keyframes(duration = duration * 1.2, ease = EaseOut) {
                at(0f) { offsetX = delta.x; offsetY = delta.y + em * 0.15f; scale = 1.15f; blur = em * 0.25f; alpha = 0f }
                at(0.5f) { blur = em * 0.08f; alpha = 0.6f }
            }
        }
        exit {
            if (index < 0) {
                discard()
                return@exit
            }
            val dx = drift[index % drift.size]
            delay = duration * (index * 0.25 / maxOf(1, leaving))
            keyframes(duration = duration * 1.3, ease = wisp) {
                at(0.3f) {
                    offsetX = delta.x + dx * 0.3f * em; offsetY = delta.y - rise * 0.35f * em
                    rotation = dx * 15f; scale = 1.1f; blur = em * 0.06f; alpha = 0.8f
                }
                at(1f) {
                    offsetX = delta.x + dx * em; offsetY = delta.y - rise * em
                    rotation = dx * 50f; skewX = -25f * dx; scale = 1.7f; blur = em * 0.3f; alpha = 0f
                }
            }
        }
    }
}

/** Rotate the whole value about a horizontal axis behind its face. */
public fun roll(direction: SlotDirection = SlotDirection.Up): MorphPlugin = morphPlugin("roll", standard(), direction) {
    val turn = if (direction == SlotDirection.Up) 90f else -90f
    whole { value, ctx -> if (value.isEmpty()) emptyList() else listOf(MorphSegment(ctx.id(), value, kind = "face")) }
    kind("face") {
        enter {
            perspective(12 * em, -0.6f * em)
            from { rotationX = -turn }
            keyframes { at(0f, alpha = 0f); at(0.4f, alpha = 1f) }
        }
        exit {
            perspective(12 * em, -0.6f * em)
            to { rotationX = turn }
            keyframes { at(0.6f, alpha = 1f); at(1f, alpha = 0f) }
        }
    }
}

/** Stagger arrivals outward from the first differing character. */
public fun ripple(spread: Float = 0.06f): MorphPlugin = morphPlugin("ripple", standard(), spread) {
    letters = true
    individual()
    prepare { it.fromText.commonPrefixWith(it.toText).length to it.toText.length }
    text {
        enter {
            val place = state as Pair<*, *>
            val start = place.first as Int
            val far = maxOf(1, start, (place.second as Int) - start)
            delay = duration * (abs(segment.index - start) * minOf(spread, 0.5f / far)).toDouble()
            from(offsetX = delta.x, offsetY = delta.y, scale = 0.4f, alpha = 0f)
        }
        exit { to(offsetX = delta.x, offsetY = delta.y, scale = 0.6f, alpha = 0f, duration = duration * 0.35, ease = EaseIn) }
    }
}

/** Drop new text onto the line and recoil at impact. */
public fun stamp(lift: Float = 1.8f): MorphPlugin = morphPlugin("stamp", standard(), lift) {
    individual()
    text {
        enter {
            keyframes(ease = Linear) {
                at(0f, offsetX = delta.x, offsetY = delta.y, scale = lift, alpha = 0f)
                at(0.26f, offsetX = delta.x * 0.8f, offsetY = delta.y * 0.8f, scale = lift * 0.8f + 0.184f, alpha = 0.2f)
                at(0.45f, offsetX = 0f, offsetY = 0f, scale = 0.92f, alpha = 1f)
                at(0.55f, offsetY = em * 0.05f)
                at(0.65f, offsetX = -em * 0.02f, offsetY = -em * 0.02f)
                at(0.75f, offsetX = em * 0.01f, offsetY = em * 0.01f)
                at(0.85f, offsetX = 0f, offsetY = 0f)
            }
        }
        exit { to(offsetX = delta.x, offsetY = delta.y, scale = 1.15f, alpha = 0f, duration = duration * 0.35, ease = EaseOut) }
    }
}
