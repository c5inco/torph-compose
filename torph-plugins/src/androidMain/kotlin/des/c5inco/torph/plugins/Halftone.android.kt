package des.c5inco.torph.plugins

import android.graphics.Path
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.nativeCanvas

internal actual class Halftone actual constructor() {
    private val dots = Path()

    actual fun rewind() = dots.rewind()

    actual fun addDot(x: Float, y: Float, radius: Float) = dots.addCircle(x, y, radius, Path.Direction.CW)

    actual fun clip(canvas: Canvas) { canvas.nativeCanvas.clipPath(dots) }
}
