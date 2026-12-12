package des.c5inco.torph.compose

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.compose.runtime.State
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.ceil

/** Ink reach from the baseline. Line-height trimming can place it differently in each cell. */
internal class SlotMask(
    private val above: Float,
    private val below: Float,
    private val fade: Float,
    private val clip: MorphClip?,
    val digitBounds: Rect? = null,
) {
    fun top(h: Float, baseline: Float): Float = clip?.let { h * it.overflow } ?: ceil(maxOf(0f, above + fade - baseline))
    fun bottom(h: Float, baseline: Float): Float = clip?.let { h * it.overflow } ?: ceil(maxOf(0f, below + fade + baseline - h))
    fun band(h: Float): Float = clip?.let { h * (it.overflow + it.inset) } ?: fade
    fun clear(h: Float, baseline: Float): Float = h + maxOf(0f, top(h, baseline)) + maxOf(0f, bottom(h, baseline))

    companion object {
        val Hard = SlotMask(0f, 0f, 0f, MorphClip.lineBox(0f))
    }
}

internal class SlotMaskCache {
    private data class Key(val face: Typeface, val em: Float, val ink: SlotInk)
    private val masks = LinkedHashMap<Key, SlotMask>(8, 0.75f, true)
    private var lastKey: Key? = null
    private var lastMask: SlotMask? = null
    private var explicitClip: MorphClip? = null
    private var explicitMask: SlotMask? = null
    private var resolver: FontFamily.Resolver? = null
    private var style: TextStyle? = null
    private var font: State<Any>? = null
    fun isEmpty() = masks.isEmpty() && explicitMask == null

    fun measure(layout: TextLayoutResult, em: Float, ink: SlotInk, clip: MorphClip): SlotMask {
        val glyphs = when (ink) {
            SlotInk.Hard -> return SlotMask.Hard
            SlotInk.Figures -> "0123456789\$€£¥%,."
            is SlotInk.Glyphs -> ink.text
        }
        if (clip != MorphClip.Default) {
            if (explicitClip != clip) {
                explicitClip = clip
                explicitMask = SlotMask(0f, 0f, 0f, clip)
            }
            return explicitMask!!
        }
        val input = layout.layoutInput
        val s = input.style
        if (resolver !== input.fontFamilyResolver || style !== s) {
            font = input.fontFamilyResolver.resolve(
                s.fontFamily, s.fontWeight ?: FontWeight.Normal,
                s.fontStyle ?: FontStyle.Normal, s.fontSynthesis ?: FontSynthesis.All,
            )
            resolver = input.fontFamilyResolver
            style = s
        }
        // Read the resolved state even on hits: a downloaded font may have replaced its fallback.
        val typeface = font!!.value as? Typeface ?: Typeface.DEFAULT
        lastKey?.let { if (it.face == typeface && it.em == em && it.ink == ink) return lastMask!! }
        val key = Key(typeface, em, ink)
        val mask = masks[key] ?: run {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.typeface = typeface
            paint.textSize = em
            val bounds = Rect()
            paint.getTextBounds(glyphs, 0, glyphs.length, bounds)
            if (masks.size == 8) masks.remove(masks.keys.first())
            val above = -bounds.top.toFloat()
            val below = bounds.bottom.toFloat()
            val digits = if (ink == SlotInk.Figures) {
                // Punctuation can extend much lower than any digit. Keep a pixel for subpixel placement.
                paint.getTextBounds(glyphs, 0, 10, bounds)
                bounds.inset(0, -1)
                bounds
            } else null
            SlotMask(above, below, 0.15f * em, null, digits).also { masks[key] = it }
        }
        lastKey = key
        lastMask = mask
        return mask
    }
}
