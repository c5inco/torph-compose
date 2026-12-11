package des.c5inco.torph.compose

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.ceil

/** Reach from the line centre, shared by all soft slots of a morph. */
internal class SlotMask(private val above: Float, private val below: Float, private val fade: Float, private val clip: MorphClip?) {
    fun top(h: Float): Float = clip?.let { h * it.overflow } ?: ceil(maxOf(0f, above + fade - h / 2))
    fun bottom(h: Float): Float = clip?.let { h * it.overflow } ?: ceil(maxOf(0f, below + fade - h / 2))
    fun band(h: Float): Float = clip?.let { h * (it.overflow + it.inset) } ?: fade
    fun clear(h: Float): Float = h + maxOf(0f, top(h)) + maxOf(0f, bottom(h))

    companion object {
        val Hard = SlotMask(0f, 0f, 0f, null)

        fun measure(layout: TextLayoutResult, em: Float, ink: String, clip: MorphClip): SlotMask {
            if (clip != MorphClip.Default) return SlotMask(0f, 0f, 0f, clip)
            val input = layout.layoutInput
            val style = input.style
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.typeface = input.fontFamilyResolver.resolve(
                style.fontFamily, style.fontWeight ?: FontWeight.Normal,
                style.fontStyle ?: FontStyle.Normal, style.fontSynthesis ?: FontSynthesis.All,
            ).value as Typeface
            paint.textSize = em
            val bounds = Rect()
            paint.getTextBounds(ink, 0, ink.length, bounds)
            val centre = layout.firstBaseline - layout.getLineBottom(0) / 2
            return SlotMask(-bounds.top - centre, bounds.bottom + centre, 0.15f * em, null)
        }
    }
}
