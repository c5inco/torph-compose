package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.platform.FontLoadResult
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.Font
import org.jetbrains.skia.ImageFilter
import org.jetbrains.skia.Matrix33
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Picture
import org.jetbrains.skia.PictureRecorder
import org.jetbrains.skia.Typeface
import kotlin.math.roundToInt

// Skia draws every effect the engine uses, so no motion property is skipped on Desktop.
internal actual val effectApiLevel: Int get() = Int.MAX_VALUE

/** Android's `RectF` semantics: an empty rectangle is ignored by [union]. */
internal actual class InkBounds actual constructor() {
    var left = 0f; var top = 0f; var right = 0f; var bottom = 0f
    private val isEmpty get() = left >= right || top >= bottom

    actual fun setEmpty() { left = 0f; top = 0f; right = 0f; bottom = 0f }

    actual fun union(r: InkBounds) = union(r.left, r.top, r.right, r.bottom)

    actual fun union(left: Float, top: Float, right: Float, bottom: Float) {
        if (left >= right || top >= bottom) return
        if (isEmpty) {
            this.left = left; this.top = top; this.right = right; this.bottom = bottom
        } else {
            if (left < this.left) this.left = left
            if (top < this.top) this.top = top
            if (right > this.right) this.right = right
            if (bottom > this.bottom) this.bottom = bottom
        }
    }

    fun width() = right - left
}

internal actual fun ComposeCanvas.inkSaveCount(): Int = nativeCanvas.saveCount

internal actual fun ComposeCanvas.inkRestoreToCount(count: Int) { nativeCanvas.restoreToCount(count) }

internal actual fun ComposeCanvas.inkSave(): Int = nativeCanvas.save()

internal actual fun ComposeCanvas.inkRestore() { nativeCanvas.restore() }

private fun ComposeCanvas.layer(bounds: InkBounds?, paint: Paint?): Int = if (bounds == null) {
    nativeCanvas.saveLayer(null, paint)
} else {
    nativeCanvas.saveLayer(bounds.left, bounds.top, bounds.right, bounds.bottom, paint)
}

internal actual fun ComposeCanvas.inkSaveLayer(bounds: InkBounds?): Int = layer(bounds, null)

internal actual fun ComposeCanvas.inkSaveLayer(left: Float, top: Float, right: Float, bottom: Float): Int =
    nativeCanvas.saveLayer(left, top, right, bottom, null)

private val alphaPaint = Paint()

internal actual fun ComposeCanvas.inkSaveLayerAlpha(bounds: InkBounds?, alpha: Int): Int {
    alphaPaint.alpha = alpha
    return layer(bounds, alphaPaint)
}

internal actual fun ComposeCanvas.inkSaveLayerAlpha(left: Float, top: Float, right: Float, bottom: Float, alpha: Int): Int {
    alphaPaint.alpha = alpha
    return nativeCanvas.saveLayer(left, top, right, bottom, alphaPaint)
}

private val addPaint = Paint().apply { blendMode = BlendMode.PLUS }

internal actual fun ComposeCanvas.inkSaveAddLayer(bounds: InkBounds?, alpha: Int): Int {
    addPaint.alpha = alpha
    return layer(bounds, addPaint)
}

internal actual val ComposeCanvas.drawsBlur: Boolean get() = true

internal actual class PerspectiveMatrix actual constructor() {
    actual fun concat(canvas: ComposeCanvas, pivot: Offset, values: FloatArray) {
        val native = canvas.nativeCanvas
        native.translate(pivot.x, pivot.y)
        native.concat(Matrix33(values[0], values[1], values[2], values[3], values[4], values[5], values[6], values[7], values[8]))
        native.translate(-pivot.x, -pivot.y)
    }
}

/** A Skia picture of the ink, drawn through a blur image filter. */
internal actual class BlurredInk actual constructor(private val ls: LiveSegment) {
    private val pad = 192f
    private val scope = CanvasDrawScope()
    private val recorder = PictureRecorder()
    private val paint = Paint()
    private var picture: Picture? = null
    private var dynamic = false
    private var recordedColor = Color.Unspecified
    private var recordedWidth = 0f
    private var recordedHeight = 0f

    internal val recordedLayerSize: Size get() = Size(recordedWidth, recordedHeight)

    actual fun recordPainted(painted: PaintedInk?, color: Color) = record(painted != null, color) {
        if (painted != null) painted.draw(this, 0f, 0f, 1f, color) else drawSegmentContent(ls, 0f, 0f, 1f, color)
    }

    actual fun recordRows(strip: List<TextLayoutResult>, progress: Float, clip: MorphClip, color: Color) = record(true, color) {
        drawRows(ls, strip, progress, 0f, 0f, 1f, clip, color)
    }

    private inline fun record(changing: Boolean, color: Color, block: DrawScope.() -> Unit) {
        if (!changing && !dynamic && recordedColor == color && picture != null) return
        dynamic = changing
        recordedColor = color
        val input = ls.layout.layoutInput
        recordedWidth = ls.width + 2 * pad
        recordedHeight = ls.height + 2 * pad
        val canvas = recorder.beginRecording(0f, 0f, recordedWidth, recordedHeight)
        try {
            scope.draw(input.density, input.layoutDirection, canvas.asComposeCanvas(), Size(ls.width, ls.height)) {
                translate(pad, pad, block)
            }
        } finally {
            picture?.close()
            picture = recorder.finishRecordingAsPicture()
        }
    }

    actual fun draw(canvas: ComposeCanvas, x: Float, y: Float, alpha: Float, radius: Float) {
        val picture = picture ?: return
        val native = canvas.nativeCanvas
        paint.imageFilter = effects[(radius * 2).roundToInt().coerceIn(0, effects.lastIndex)]
        paint.setAlphaf(alpha.coerceIn(0f, 1f))
        val count = native.save()
        try {
            native.translate(x - pad, y - pad)
            native.saveLayer(0f, 0f, recordedWidth, recordedHeight, paint)
            native.drawPicture(picture)
        } finally {
            native.restoreToCount(count)
        }
    }

    companion object {
        private val effects by lazy {
            Array(129) { i -> if (i == 0) null else ImageFilter.makeBlur(i / 2f, i / 2f, FilterTileMode.DECAL) }
        }
    }
}

internal actual fun inkFace(resolved: Any): Any = when (resolved) {
    is FontLoadResult -> resolved.typeface ?: DefaultFace
    is Typeface -> resolved
    else -> DefaultFace
}

private object DefaultFace

internal actual fun glyphInkBounds(face: Any, em: Float, glyphs: String): Rect {
    val bounds = Font(face as? Typeface, em).use { it.measureText(glyphs) }
    return Rect(bounds.left, bounds.top, bounds.right, bounds.bottom)
}
