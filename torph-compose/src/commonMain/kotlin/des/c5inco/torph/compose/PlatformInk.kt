package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult

internal expect val effectApiLevel: Int

internal expect class InkBounds() {
    fun setEmpty()
    fun union(r: InkBounds)
    fun union(left: Float, top: Float, right: Float, bottom: Float)
}

internal expect fun Canvas.inkSaveCount(): Int

internal expect fun Canvas.inkRestoreToCount(count: Int)

internal expect fun Canvas.inkSave(): Int

internal expect fun Canvas.inkRestore()

internal expect fun Canvas.inkSaveLayer(bounds: InkBounds?): Int

internal expect fun Canvas.inkSaveLayer(left: Float, top: Float, right: Float, bottom: Float): Int

internal expect fun Canvas.inkSaveLayerAlpha(bounds: InkBounds?, alpha: Int): Int

internal expect fun Canvas.inkSaveLayerAlpha(left: Float, top: Float, right: Float, bottom: Float, alpha: Int): Int

internal expect fun Canvas.inkSaveAddLayer(bounds: InkBounds?, alpha: Int): Int

internal expect val Canvas.drawsBlur: Boolean

internal expect class PerspectiveMatrix() {
    fun concat(canvas: Canvas, pivot: Offset, values: FloatArray)
}

internal expect class BlurredInk(ls: LiveSegment) {
    fun recordPainted(painted: PaintedInk?, color: Color = Color.Unspecified)
    fun recordRows(strip: List<TextLayoutResult>, progress: Float, clip: MorphClip, color: Color = Color.Unspecified)
    fun draw(canvas: Canvas, x: Float, y: Float, alpha: Float, radius: Float)
}

internal expect fun inkFace(resolved: Any): Any

internal expect fun glyphInkBounds(face: Any, em: Float, glyphs: String): Rect
