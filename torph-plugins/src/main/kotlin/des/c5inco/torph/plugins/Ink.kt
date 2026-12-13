package des.c5inco.torph.plugins

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.takeOrElse
import des.c5inco.torph.compose.MorphEase
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.MotionTrackScope
import des.c5inco.torph.compose.morphPlugin
import kotlin.random.Random

/** A halftone screen with [grain] em between dots at its sparsest. */
public fun dissolve(grain: Float = 0.3f): MorphPlugin = morphPlugin("dissolve", standard(), grain) {
    require(grain.isFinite() && grain > 0f)
    letters = true
    individual()
    fun MotionTrackScope.screen() {
        val unit = em
        val dots = android.graphics.Path()
        draw { ink ->
            val step = ((0.07f + (grain - 0.07f) * ink.amount) * unit).coerceAtLeast(1f)
            dots.rewind()
            var y = step / 2
            while (y < ink.height + step) {
                var x = step / 2
                while (x < ink.width + step) {
                    dots.addCircle(x, y, unit * 0.058f, android.graphics.Path.Direction.CW)
                    x += step
                }
                y += step
            }
            val canvas = drawContext.canvas.nativeCanvas
            canvas.save(); canvas.clipPath(dots); ink.content(); canvas.restore()
        }
    }
    text {
        enter { screen(); from(ease = EaseOut) { effect = 1f; alpha = 0f; offsetX = delta.x; offsetY = delta.y } }
        exit { screen(); to(ease = EaseIn, duration = duration * 0.6) { effect = 1f; alpha = 0f; offsetX = delta.x; offsetY = delta.y } }
    }
}

private class Shard(val x: Float, val y: Float, val turn: Float, vararg val points: Float)
private val shards = arrayOf(
    Shard(-1f, -0.6f, -40f, 0f, 0f, 0.6f, 0f, 0.35f, 0.55f, 0f, 0.7f),
    Shard(1f, -0.8f, 35f, 0.6f, 0f, 1f, 0f, 1f, 0.45f, 0.35f, 0.55f),
    Shard(-0.7f, 0.4f, 25f, 0f, 0.7f, 0.35f, 0.55f, 0.55f, 1f, 0f, 1f),
    Shard(0.8f, 0.5f, -30f, 0.35f, 0.55f, 1f, 0.45f, 1f, 1f, 0.55f, 1f),
)
private val gather = MorphEase.Curve(CubicBezierEasing(0.2f, 0.8f, 0.3f, 1f))
private val fall = MorphEase.Curve(CubicBezierEasing(0.4f, 0f, 0.9f, 0.6f))

/** Assemble the ink from four polygonal shards and let them fall away on exit. */
public fun shatter(spread: Float = 0.5f): MorphPlugin = morphPlugin("shatter", standard(), spread) {
    individual()
    fun MotionTrackScope.fragments(drop: Float) {
        val unit = em
        val box = cell
        val paths = shards.map { shard ->
            val p = shard.points
            Path().apply {
                moveTo(p[0] * box.width, p[1] * box.height)
                for (i in 2 until p.size step 2) lineTo(p[i] * box.width, p[i + 1] * box.height)
                close()
            }
        }
        draw { ink ->
            val t = ink.amount
            if (t <= 0.02f) ink.content() else for (i in shards.indices) {
                val shard = shards[i]
                translate(shard.x * spread * unit * t, (shard.y * spread + drop) * unit * t) {
                    rotate(shard.turn * t, Offset(ink.width / 2, ink.height / 2)) {
                        clipPath(paths[i]) { ink.content() }
                    }
                }
            }
        }
    }
    text {
        enter { fragments(0f); from(ease = gather) { effect = 1f; alpha = 0f; offsetX = delta.x; offsetY = delta.y } }
        exit { fragments(0.8f); to(ease = fall) { effect = 1f; alpha = 0f; offsetX = delta.x; offsetY = delta.y } }
    }
}

/** Slice the box into a fresh series of hard cuts with split colour channels. */
public fun glitch(colors: Pair<Color, Color> = Color(0xffff2a6d) to Color(0xff05d9e8), cuts: Int = 7): MorphPlugin =
    morphPlugin("glitch", standard(), colors to cuts) {
        require(cuts > 0)
        individual()
        fun MotionTrackScope.bands(leaving: Boolean) {
            val top = FloatArray(cuts) { Random.nextFloat() * 0.7f }
            val bottom = FloatArray(cuts) { 1f - Random.nextFloat() * (0.9f - top[it]) }
            val split = FloatArray(cuts) { (0.03f + Random.nextFloat() * 0.06f) * em * (1f - it.toFloat() / cuts) }
            keyframes(ease = Linear, duration = duration * if (leaving) 0.45 else 0.8) {
                for (i in 0 until cuts) {
                    val t = i.toFloat() / cuts
                    val remaining = 1f - t
                    val slide = if (leaving) t else remaining
                    val x = delta.x * slide + (Random.nextFloat() - 0.5f) * 0.24f * em * remaining
                    val skew = (Random.nextFloat() - 0.5f) * 24f * remaining
                    val opacity = if (leaving && Random.nextFloat() < 0.3f) 0.4f else 1f
                    fun cut(at: Float) = at(at) {
                        offsetX = x; offsetY = delta.y * slide; skewX = skew; alpha = opacity; effect = remaining
                    }
                    cut(t); cut((i + 1f) / cuts - 0.000001f)
                }
                if (leaving) at(1f, alpha = 0f, offsetX = delta.x, offsetY = delta.y)
            }
            draw { ink ->
                val i = ((1f - ink.amount) * cuts + 0.001f).toInt().coerceIn(0, cuts - 1)
                clipRect(0f, top[i] * ink.height, ink.width, bottom[i] * ink.height) {
                    translate(split[i], 0f) { ink.content(colors.first) }
                    translate(-split[i], 0f) { ink.content(colors.second) }
                    ink.content()
                }
            }
        }
        text { enter { bands(false) }; exit { bands(true) } }
    }

/** Flicker like a fluorescent tube. Android text shadows also work below Android 12. */
public fun neon(color: Color = Color.Unspecified): MorphPlugin = morphPlugin("neon", standard(), color) {
    individual()
    prepare { context ->
        val tint = color.takeOrElse { context.color.takeOrElse { Color.Black } }
        List(11) { Shadow(tint, blurRadius = context.em * 0.04f * it) }
    }
    fun MotionTrackScope.flicker(levels: FloatArray, arriving: Boolean) {
        @Suppress("UNCHECKED_CAST")
        val glow = state as List<Shadow>
        keyframes(duration = duration * if (arriving) 1.6 else 0.5, ease = Linear,
            delay = if (arriving) duration * (index % 3 * 0.08) else null) {
            for (i in levels.indices) {
                val t = i.toFloat() / levels.size
                val level = levels[i]
                at(t) { alpha = level; effect = level }
                if (i < levels.lastIndex) at((i + 1f) / levels.size - 0.00001f) { alpha = level; effect = level }
            }
            if (!arriving) at(1f, alpha = 0f)
        }
        draw { ink ->
            val i = (ink.amount * 10f + 0.5f).toInt().coerceIn(0, 10)
            ink.content(shadow = glow[i]); ink.content(shadow = glow[i / 4])
        }
    }
    text {
        enter {
            from(offsetX = delta.x, offsetY = delta.y, ease = EaseOut)
            flicker(floatArrayOf(0f, 0.7f, 0.1f, 0.9f, 0.9f, 0.2f, 1f), true)
        }
        exit {
            to(offsetX = delta.x, offsetY = delta.y, duration = duration / 2)
            flicker(floatArrayOf(1f, 0.3f, 0.8f), false)
        }
    }
}
