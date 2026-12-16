package des.c5inco.torph.compose

import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/** Properties of one endpoint or keyframe. Distances are pixels, angles are degrees.
 * New properties add setters without changing the signatures of from, to or at. */
public class MotionProperties internal constructor(info: MotionTrackInfo) : MotionTrackInfo by info {
    public var offsetX: Float = Float.NaN
    public var offsetY: Float = Float.NaN
    public var alpha: Float = Float.NaN
    public var scale: Float = Float.NaN
    public var scaleX: Float = Float.NaN
    public var scaleY: Float = Float.NaN
    public var rotation: Float = Float.NaN
    public var rotationX: Float = Float.NaN
    public var rotationY: Float = Float.NaN
    public var skewX: Float = Float.NaN
    public var caret: Float = Float.NaN
    public var moverX: Float = Float.NaN
    public var moverY: Float = Float.NaN
    /** Hardware blur radius in pixels, rounded to half pixels and capped at 64.
     * Software canvases and Android below API 31 draw sharp ink. */
    @get:RequiresApi(31) @set:RequiresApi(31)
    public var blur: Float = Float.NaN
    /** Amount passed to the custom draw hook. Rests at zero. */
    public var effect: Float = Float.NaN

    internal inline fun collect(sdk: Int, set: (Int, Float) -> Unit) {
        set(Prop.OFFSET_X, offsetX); set(Prop.OFFSET_Y, offsetY)
        set(Prop.ALPHA, alpha); set(Prop.SCALE, scale)
        set(Prop.SCALE_X, scaleX); set(Prop.SCALE_Y, scaleY)
        set(Prop.ROTATION, rotation); set(Prop.CARET, caret)
        set(Prop.ROTATION_X, rotationX); set(Prop.ROTATION_Y, rotationY)
        set(Prop.SKEW_X, skewX); set(Prop.EFFECT, effect)
        set(Prop.MOVER_X, moverX); set(Prop.MOVER_Y, moverY)
        // The caller passes SDK_INT, injectable for the pre-31 fallback test.
        @Suppress("NewApi")
        if (sdk >= 31) set(Prop.BLUR, blur)
    }
}

/** A segment's local canvas. [content] draws the original ink, [glyph] a premeasured substitute. */
public interface MorphInk {
    public val width: Float
    public val height: Float
    public val color: Color
    public val amount: Float
    public fun content(color: Color = Color.Unspecified, shadow: androidx.compose.ui.graphics.Shadow? = null)
    public fun glyph(index: Int)
}

public typealias MorphPainter = DrawScope.(MorphInk) -> Unit

internal class Painting(val glyphs: List<String>, val restartEffect: Boolean, val painter: MorphPainter)
internal class Lens(val distance: Float, val originZ: Float)
