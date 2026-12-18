package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Project the rotated z=0 plane directly. Android Camera's density-dependent distance
 * otherwise changes the apparent lens between devices. */
internal class Projection(val lens: Lens) {
    private val matrix = PerspectiveMatrix()
    private val values = FloatArray(9)

    fun apply(canvas: Canvas, pivot: Offset, motion: SegmentMotion) {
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
        matrix.concat(canvas, pivot, values)
    }
}

internal class PainterFailure(val error: Exception) : RuntimeException(error)

internal class PaintedInk(
    private val ls: LiveSegment,
    private var glyphs: List<TextLayoutResult>,
    private val painter: MorphPainter,
    private val measure: (LiveSegment, String) -> TextLayoutResult,
) : MorphInk {
    // A substitute face belongs to the whole parent, not to each of its letters.
    fun forChild(child: LiveSegment) = if (glyphs.isEmpty()) PaintedInk(child, glyphs, painter, measure) else null
    var displayed: String? = null
        private set
    private var scope: DrawScope? = null
    private var overrideColor: Color = Color.Unspecified
    override val width get() = ls.width
    override val height get() = ls.height
    override val color get() = overrideColor.takeOrElse { ls.layout.layoutInput.style.color.takeOrElse { Color.Black } }
    override val amount get() = ls.motion!!.effect.value
    private var solo: TextLayoutResult? = null
    fun refreshLayouts() {
        solo = null
        if (glyphs.isNotEmpty()) glyphs = glyphs.map { measure(ls, it.layoutInput.text.text) }
    }

    override fun content(color: Color, shadow: androidx.compose.ui.graphics.Shadow?) {
        val target = checkNotNull(scope)
        val drawColor = color.takeOrElse { overrideColor }
        val slice = ls.paragraphSlice
        if (shadow == null || slice == null) return target.drawSegmentContent(ls, 0f, 0f, 1f, drawColor, shadow)
        // A paragraph slice is clipped at its neighbours, which would cut the shadow into a box.
        // Draw the segment's own text instead, so the shadow follows its glyphs.
        val text = ls.segment.text
        val layout = solo?.takeIf { it.layoutInput.text.text == text } ?: measure(ls, text).also { solo = it }
        target.drawText(layout, drawColor, Offset((width - layout.size.width) / 2f, slice.baseline - layout.firstBaseline), shadow = shadow)
    }
    override fun glyph(index: Int) {
        val layout = glyphs[index]
        displayed = layout.layoutInput.text.text
        val y = (ls.paragraphSlice?.baseline ?: ls.layout.firstBaseline) - layout.firstBaseline
        checkNotNull(scope).drawText(layout, color = overrideColor, topLeft = Offset((width - layout.size.width) / 2f, y))
    }
    fun draw(target: DrawScope, x: Float, y: Float, alpha: Float, color: Color = Color.Unspecified) {
        scope = target
        overrideColor = color
        displayed = null
        val canvas = target.drawContext.canvas
        val count = if (alpha < 1f) canvas.inkSaveLayerAlpha(null, (alpha * 255).toInt()) else canvas.inkSave()
        try {
            target.translate(x, y) { painter(this@PaintedInk) }
        } catch (failure: Exception) {
            throw PainterFailure(failure)
        } finally {
            canvas.inkRestoreToCount(count)
            scope = null
            overrideColor = Color.Unspecified
        }
    }
}
