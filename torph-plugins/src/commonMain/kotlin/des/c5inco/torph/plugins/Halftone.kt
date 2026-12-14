package des.c5inco.torph.plugins

import androidx.compose.ui.graphics.Canvas

/** The dot screen `dissolve()` clips its ink to, rebuilt in place each frame. */
internal expect class Halftone() {
    fun rewind()
    fun addDot(x: Float, y: Float, radius: Float)
    fun clip(canvas: Canvas)
}
