package des.c5inco.torph.compose

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextLayoutResult
import kotlin.math.roundToInt

internal actual val effectApiLevel: Int get() = Build.VERSION.SDK_INT

internal actual typealias InkBounds = RectF

internal actual fun Canvas.inkSaveCount(): Int = nativeCanvas.saveCount

internal actual fun Canvas.inkRestoreToCount(count: Int) = nativeCanvas.restoreToCount(count)

internal actual fun Canvas.inkSave(): Int = nativeCanvas.save()

internal actual fun Canvas.inkRestore() = nativeCanvas.restore()

internal actual fun Canvas.inkSaveLayer(bounds: InkBounds?): Int = nativeCanvas.saveLayer(bounds, null)

internal actual fun Canvas.inkSaveLayer(left: Float, top: Float, right: Float, bottom: Float): Int =
    nativeCanvas.saveLayer(left, top, right, bottom, null)

internal actual fun Canvas.inkSaveLayerAlpha(bounds: InkBounds?, alpha: Int): Int = nativeCanvas.saveLayerAlpha(bounds, alpha)

internal actual fun Canvas.inkSaveLayerAlpha(left: Float, top: Float, right: Float, bottom: Float, alpha: Int): Int =
    nativeCanvas.saveLayerAlpha(left, top, right, bottom, alpha)

private object AddLayerPaint {
    val paint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
}

internal actual fun Canvas.inkSaveAddLayer(bounds: InkBounds?, alpha: Int): Int {
    val paint = AddLayerPaint.paint
    paint.alpha = alpha
    return nativeCanvas.saveLayer(bounds, paint)
}

internal actual val Canvas.drawsBlur: Boolean get() = nativeCanvas.isHardwareAccelerated

internal actual class PerspectiveMatrix actual constructor() {
    private val matrix = Matrix()

    actual fun concat(canvas: Canvas, pivot: Offset, values: FloatArray) {
        val native = canvas.nativeCanvas
        matrix.setValues(values)
        native.translate(pivot.x, pivot.y)
        native.concat(matrix)
        native.translate(-pivot.x, -pivot.y)
    }
}

@RequiresApi(31)
internal actual class BlurredInk actual constructor(private val ls: LiveSegment) {
    private val node = RenderNode("torph")
    private val pad = 192
    private val scope = CanvasDrawScope()
    private var dynamic = false
    private var recordedColor = Color.Unspecified
    init {
        val w = ls.width.toInt() + 2 * pad
        val h = ls.height.toInt() + 2 * pad
        node.setPosition(0, 0, w, h)
        node.clipToBounds = false
    }

    actual fun recordPainted(painted: PaintedInk?, color: Color) = record(painted != null, color) {
        if (painted != null) painted.draw(this, 0f, 0f, 1f, color) else drawSegmentContent(ls, 0f, 0f, 1f, color)
    }

    actual fun recordRows(strip: List<TextLayoutResult>, progress: Float, clip: MorphClip, color: Color) = record(true, color) {
        drawRows(ls, strip, progress, 0f, 0f, 1f, clip, color)
    }

    // Inline only inside this API-gated class: beginRecording returns a platform RecordingCanvas.
    private inline fun record(changing: Boolean, color: Color, block: DrawScope.() -> Unit) {
        if (!changing && !dynamic && recordedColor == color && node.hasDisplayList()) return
        dynamic = changing
        recordedColor = color
        val input = ls.layout.layoutInput
        val canvas = node.beginRecording()
        try {
            scope.draw(input.density, input.layoutDirection, Canvas(canvas), Size(ls.width, ls.height)) {
                translate(pad.toFloat(), pad.toFloat(), block)
            }
        } finally { node.endRecording() }
    }

    actual fun draw(canvas: Canvas, x: Float, y: Float, alpha: Float, radius: Float) {
        node.setRenderEffect(effects[(radius * 2).roundToInt().coerceIn(0, effects.lastIndex)])
        node.alpha = alpha.coerceIn(0f, 1f)
        node.translationX = x - pad
        node.translationY = y - pad
        canvas.nativeCanvas.drawRenderNode(node)
    }

    companion object {
        private val effects = Array(129) { i ->
            if (i == 0) null else RenderEffect.createBlurEffect(i / 2f, i / 2f, Shader.TileMode.DECAL)
        }
    }
}

internal actual fun inkFace(resolved: Any): Any = resolved as? Typeface ?: Typeface.DEFAULT

internal actual fun glyphInkBounds(face: Any, em: Float, glyphs: String): Rect {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.typeface = face as Typeface
    paint.textSize = em
    val bounds = android.graphics.Rect()
    paint.getTextBounds(glyphs, 0, glyphs.length, bounds)
    return Rect(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
}
