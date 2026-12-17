package des.c5inco.torph.plugins

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.nativeCanvas
import org.jetbrains.skia.ClipMode
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.PathDirection

internal actual class Halftone actual constructor() {
    private val dots = PathBuilder()

    actual fun rewind() { dots.reset() }

    actual fun addDot(x: Float, y: Float, radius: Float) { dots.addCircle(x, y, radius, PathDirection.CLOCKWISE) }

    // Skia paths are immutable; the clip keeps its own copy, so the snapshot can go at once.
    actual fun clip(canvas: Canvas) {
        val path = dots.snapshot()
        try {
            canvas.nativeCanvas.clipPath(path, ClipMode.INTERSECT, true)
        } finally {
            path.close()
        }
    }
}
