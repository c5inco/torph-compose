package des.c5inco.torph.compose

import android.graphics.Matrix
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/** Project the rotated z=0 plane directly. Android Camera's density-dependent distance
 * otherwise changes the apparent lens between devices. */
internal class Projection(val lens: Lens) {
    private val matrix = Matrix()
    private val values = FloatArray(9)

    fun apply(canvas: android.graphics.Canvas, pivot: Offset, motion: SegmentMotion) {
        val x = Math.toRadians(motion.rotationX.value.toDouble())
        val y = Math.toRadians(motion.rotationY.value.toDouble())
        val sx = sin(x).toFloat(); val cx = cos(x).toFloat()
        val sy = sin(y).toFloat(); val cy = cos(y).toFloat()
        val skew = tan(Math.toRadians(motion.skewX.value.toDouble())).toFloat()
        val z = lens.originZ
        values[0] = cy; values[1] = sy * sx + skew * cy; values[2] = -sy * cx * z
        values[3] = 0f; values[4] = cx; values[5] = sx * z
        values[6] = sy / lens.distance
        values[7] = (sy * skew - cy * sx) / lens.distance
        values[8] = 1f - z * (1f - cy * cx) / lens.distance
        matrix.setValues(values)
        canvas.translate(pivot.x, pivot.y)
        canvas.concat(matrix)
        canvas.translate(-pivot.x, -pivot.y)
    }
}

/** Record ordinary ink once. A painter or wheel can change its contents every frame. */
@RequiresApi(31)
internal class BlurredInk(private val ls: LiveSegment) {
    private val node = RenderNode("torph")
    private val pad = 192
    private val scope = CanvasDrawScope()
    private var dynamic = false
    init {
        val w = ls.width.toInt() + 2 * pad
        val h = ls.height.toInt() + 2 * pad
        node.setPosition(0, 0, w, h)
        node.clipToBounds = false
    }

    fun recordPainted(painted: PaintedInk?) = record(painted != null) {
        if (painted != null) painted.draw(this, 0f, 0f, 1f) else drawSegmentContent(ls, 0f, 0f, 1f)
    }

    fun recordRows(strip: List<TextLayoutResult>, progress: Float, clip: MorphClip) = record(true) {
        drawRows(ls, strip, progress, 0f, 0f, 1f, clip)
    }

    // Inline only inside this API-gated class: beginRecording returns a platform RecordingCanvas.
    private inline fun record(changing: Boolean, block: DrawScope.() -> Unit) {
        if (!changing && !dynamic && node.hasDisplayList()) return
        dynamic = changing
        val input = ls.layout.layoutInput
        val canvas = node.beginRecording()
        try {
            scope.draw(input.density, input.layoutDirection, Canvas(canvas), Size(ls.width, ls.height)) {
                translate(pad.toFloat(), pad.toFloat(), block)
            }
        } finally { node.endRecording() }
    }

    fun draw(canvas: android.graphics.Canvas, x: Float, y: Float, alpha: Float, radius: Float) {
        node.setRenderEffect(effects[(radius * 2).roundToInt().coerceIn(0, effects.lastIndex)])
        node.alpha = alpha.coerceIn(0f, 1f)
        node.translationX = x - pad
        node.translationY = y - pad
        canvas.drawRenderNode(node)
    }

    companion object {
        private val effects = Array(129) { i ->
            if (i == 0) null else RenderEffect.createBlurEffect(i / 2f, i / 2f, Shader.TileMode.DECAL)
        }
    }
}

internal class PainterFailure(val error: Exception) : RuntimeException(error)

internal class PaintedInk(
    private val ls: LiveSegment,
    private val glyphs: List<TextLayoutResult>,
    private val painter: MorphPainter,
    private val measure: (String) -> TextLayoutResult,
) : MorphInk {
    // A substitute face belongs to the whole parent, not to each of its letters.
    fun forChild(child: LiveSegment) = if (glyphs.isEmpty()) PaintedInk(child, glyphs, painter, measure) else null
    var displayed: String? = null
        private set
    private var scope: DrawScope? = null
    override val width get() = ls.width
    override val height get() = ls.height
    override val color get() = ls.layout.layoutInput.style.color.takeOrElse { Color.Black }
    override val amount get() = ls.motion!!.effect.value
    private var solo: TextLayoutResult? = null
    override fun content(color: Color, shadow: androidx.compose.ui.graphics.Shadow?) {
        val target = checkNotNull(scope)
        val slice = ls.paragraphSlice
        if (shadow == null || slice == null) return target.drawSegmentContent(ls, 0f, 0f, 1f, color, shadow)
        // A paragraph slice is clipped at its neighbours, which would cut the shadow into a box.
        // Draw the segment's own text instead, so the shadow follows its glyphs.
        val text = ls.segment.text
        val layout = solo?.takeIf { it.layoutInput.text.text == text } ?: measure(text).also { solo = it }
        target.drawText(layout, color, Offset((width - layout.size.width) / 2f, slice.baseline - layout.firstBaseline), shadow = shadow)
    }
    override fun glyph(index: Int) {
        val layout = glyphs[index]
        displayed = layout.layoutInput.text.text
        val y = (ls.paragraphSlice?.baseline ?: ls.layout.firstBaseline) - layout.firstBaseline
        checkNotNull(scope).drawText(layout, topLeft = Offset((width - layout.size.width) / 2f, y))
    }
    fun draw(target: DrawScope, x: Float, y: Float, alpha: Float) {
        scope = target
        displayed = null
        val canvas = target.drawContext.canvas.nativeCanvas
        val count = if (alpha < 1f) canvas.saveLayerAlpha(null, (alpha * 255).toInt()) else canvas.save()
        try {
            target.translate(x, y) { painter(this@PaintedInk) }
        } catch (failure: Exception) {
            throw PainterFailure(failure)
        } finally {
            canvas.restoreToCount(count)
            scope = null
        }
    }
}
