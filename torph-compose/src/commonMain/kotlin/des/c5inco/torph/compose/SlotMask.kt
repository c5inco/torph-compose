package des.c5inco.torph.compose

import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.ceil

/** Ink reach from the baseline. Line-height trimming can place it differently in each cell. */
internal class SlotMask(private val above: Float, private val below: Float, private val fade: Float, private val clip: MorphClip?) {
    fun top(h: Float, baseline: Float): Float = clip?.let { h * it.overflow } ?: ceil(maxOf(0f, above + fade - baseline))
    fun bottom(h: Float, baseline: Float): Float = clip?.let { h * it.overflow } ?: ceil(maxOf(0f, below + fade + baseline - h))
    fun band(h: Float): Float = clip?.let { h * (it.overflow + it.inset) } ?: fade
    fun clear(h: Float, baseline: Float): Float = h + maxOf(0f, top(h, baseline)) + maxOf(0f, bottom(h, baseline))

    companion object {
        val Hard = SlotMask(0f, 0f, 0f, MorphClip.lineBox(0f))
    }
}

internal class SlotMaskCache {
    private data class Key(val face: Typeface?, val em: Float, val ink: SlotInk, val clip: MorphClip)
    private val masks = LinkedHashMap<Key, SlotMask>(8, 0.75f, true)
    fun isEmpty() = masks.isEmpty()

    fun measure(layout: TextLayoutResult, em: Float, ink: SlotInk, clip: MorphClip): SlotMask {
        val glyphs = when (ink) {
            SlotInk.Hard -> return SlotMask.Hard
            SlotInk.Figures -> "0123456789\$€£¥%,."
            is SlotInk.Glyphs -> ink.text
        }
        val input = layout.layoutInput
        val style = input.style
        val typeface = if (clip != MorphClip.Default) null else input.fontFamilyResolver.resolve(
            style.fontFamily, style.fontWeight ?: FontWeight.Normal,
            style.fontStyle ?: FontStyle.Normal, style.fontSynthesis ?: FontSynthesis.All,
        ).value as? Typeface ?: Typeface.DEFAULT
        val key = Key(typeface, em, ink, clip)
        masks[key]?.let { return it }
        val mask = if (typeface == null) SlotMask(0f, 0f, 0f, clip) else {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.typeface = typeface
            paint.textSize = em
            val bounds = Rect()
            paint.getTextBounds(glyphs, 0, glyphs.length, bounds)
            SlotMask(-bounds.top.toFloat(), bounds.bottom.toFloat(), 0.15f * em, null)
        }
        if (masks.size == 8) masks.remove(masks.keys.first())
        masks[key] = mask
        return mask
    }
}
