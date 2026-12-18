package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult

// Native canvas calls the draw path needs and Compose's Canvas lacks, made on [Canvas.nativeCanvas]: layers with no bounds or
// only an alpha, additive layers, save counts, perspective and blur. Android makes exactly the
// android.graphics calls it always made; Desktop makes the same calls on Skia.

/**
 * The API level motion properties are checked against: Android's `SDK_INT`. Desktop's Skia has
 * every effect, so it reports [Int.MAX_VALUE].
 */
internal expect val effectApiLevel: Int

/** Layer bounds of a split, grown as its images are measured. Android's `RectF`. */
internal expect class InkBounds() {
    fun setEmpty()
    fun union(r: InkBounds)
    fun union(left: Float, top: Float, right: Float, bottom: Float)
}

internal expect fun Canvas.inkSaveCount(): Int

internal expect fun Canvas.inkRestoreToCount(count: Int)

internal expect fun Canvas.inkSave(): Int

internal expect fun Canvas.inkRestore()

/** An isolated layer, unbounded when [bounds] is null. */
internal expect fun Canvas.inkSaveLayer(bounds: InkBounds?): Int

internal expect fun Canvas.inkSaveLayer(left: Float, top: Float, right: Float, bottom: Float): Int

internal expect fun Canvas.inkSaveLayerAlpha(bounds: InkBounds?, alpha: Int): Int

internal expect fun Canvas.inkSaveLayerAlpha(left: Float, top: Float, right: Float, bottom: Float, alpha: Int): Int

/** A layer added onto what is below it at [alpha] out of 255. */
internal expect fun Canvas.inkSaveAddLayer(bounds: InkBounds?, alpha: Int): Int

/** Whether [BlurredInk] can draw here. Android needs a hardware canvas for its render node. */
internal expect val Canvas.drawsBlur: Boolean

/** A reused 3x3 matrix in row-major order, perspective row last, concatenated about a pivot. */
internal expect class PerspectiveMatrix() {
    fun concat(canvas: Canvas, pivot: Offset, values: FloatArray)
}

/** Record ordinary ink once. A painter or wheel can change its contents every frame. */
internal expect class BlurredInk(ls: LiveSegment) {
    fun recordPainted(painted: PaintedInk?, color: Color = Color.Unspecified)
    fun recordRows(strip: List<TextLayoutResult>, progress: Float, clip: MorphClip, color: Color = Color.Unspecified)
    fun draw(canvas: Canvas, x: Float, y: Float, alpha: Float, radius: Float)
}

/** The face slot masks measure with, from a font resolver's resolved value. */
internal expect fun inkFace(resolved: Any): Any

/** Ink bounds of [glyphs] in [face] at [em] pixels, relative to the baseline origin. */
internal expect fun glyphInkBounds(face: Any, em: Float, glyphs: String): Rect
