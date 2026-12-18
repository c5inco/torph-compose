package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt

private val EmptyTextReplacement = "H".repeat(10)
private val TwoLineTextReplacement = "$EmptyTextReplacement\n$EmptyTextReplacement"

/**
 * Caches single- and two-line heights for [MorphOptions.minLines] so repeated layout passes avoid
 * re-measuring placeholder paragraphs unless style, direction, or resolved fonts change.
 */
internal class MinLinesHeightCache {
    private var style: TextStyle? = null
    private var direction: LayoutDirection? = null
    private var sample: TextLayoutResult? = null
    private var oneHeight = 0f
    private var lineHeight = 0f

    fun height(textMeasurer: TextMeasurer, minLines: Int, style: TextStyle, direction: LayoutDirection): Int {
        if (minLines <= 1) return 0
        val stale = sample?.multiParagraph?.intrinsics?.hasStaleResolvedFonts == true
        if (stale || this.style != style || this.direction != direction) {
            val one = textMeasurer.measure(
                text = AnnotatedString(EmptyTextReplacement),
                style = style,
                softWrap = false,
                maxLines = 1,
                layoutDirection = direction,
            )
            val two = textMeasurer.measure(
                text = AnnotatedString(TwoLineTextReplacement),
                style = style,
                softWrap = false,
                maxLines = 2,
                layoutDirection = direction,
            )
            oneHeight = one.multiParagraph.height
            lineHeight = two.multiParagraph.height - one.multiParagraph.height
            this.style = style
            this.direction = direction
            sample = one
        }
        return (oneHeight + lineHeight * (minLines - 1)).roundToInt().coerceAtLeast(0)
    }

    fun constraints(
        textMeasurer: TextMeasurer,
        maxWidth: Int,
        maxHeight: Int,
        minLines: Int,
        style: TextStyle,
        direction: LayoutDirection,
    ): Constraints {
        val maxMinH = if (maxHeight == Constraints.Infinity) Constraints.Infinity - 1 else maxHeight
        val minH = if (minLines > 1) height(textMeasurer, minLines, style, direction).coerceAtMost(maxMinH) else 0
        return Constraints(minWidth = 0, maxWidth = maxWidth, minHeight = minH, maxHeight = maxHeight)
    }

    fun clear() {
        style = null
        direction = null
        sample = null
    }
}

/** True when [result] was truncated by `maxLines`, ellipsis, or non-`Visible` visual overflow. */
internal fun isTruncated(result: TextLayoutResult): Boolean {
    if (result.multiParagraph.didExceedMaxLines) return true
    if (result.layoutInput.overflow != TextOverflow.Visible && result.hasVisualOverflow) return true
    for (line in 0 until result.lineCount) {
        if (result.isLineEllipsized(line)) return true
    }
    return false
}

/**
 * Computes the union of paragraph and per-line bounds without allocating when [TextLayoutResult]
 * overflows its constrained box.
 */
internal inline fun TextLayoutResult.measureVisualBounds(
    onBounds: (minLeft: Float, maxRight: Float, minTop: Float, maxBottom: Float) -> Unit,
) {
    var minLeft = 0f
    var maxRight = maxOf(size.width.toFloat(), multiParagraph.width)
    var minTop = 0f
    var maxBottom = maxOf(size.height.toFloat(), multiParagraph.height)
    if (hasVisualOverflow) {
        for (line in 0 until lineCount) {
            minLeft = minOf(minLeft, getLineLeft(line))
            maxRight = maxOf(maxRight, getLineRight(line))
            minTop = minOf(minTop, getLineTop(line))
            maxBottom = maxOf(maxBottom, getLineBottom(line))
        }
    }
    onBounds(minLeft, maxRight, minTop, maxBottom)
}

/** Returns a copy with [overrideColor] applied to `layoutInput.style`, or `this` when unchanged. */
internal fun TextLayoutResult.withSemanticColor(overrideColor: Color): TextLayoutResult {
    if (!overrideColor.isSpecified || layoutInput.style.color == overrideColor) return this
    val input = layoutInput
    return copy(
        layoutInput = TextLayoutInput(
            text = input.text,
            style = input.style.copy(color = overrideColor),
            placeholders = input.placeholders,
            maxLines = input.maxLines,
            softWrap = input.softWrap,
            overflow = input.overflow,
            density = input.density,
            layoutDirection = input.layoutDirection,
            fontFamilyResolver = input.fontFamilyResolver,
            constraints = input.constraints,
        ),
    )
}

/**
 * Caches a paragraph-sized `BlendMode.SrcIn` [Paint] for [ShaderBrush] text so animating segments
 * sample one continuous paragraph gradient without per-frame shader allocations.
 */
internal class ParagraphBrushCache {
    private val paint = Paint().apply { blendMode = BlendMode.SrcIn }
    private var brush: ShaderBrush? = null
    private var width = -1f
    private var height = -1f

    fun paintFor(brush: ShaderBrush, width: Float, height: Float, alpha: Float): Paint {
        if (this.brush != brush || this.width != width || this.height != height) {
            paint.shader = brush.createShader(Size(width, height))
            this.brush = brush
            this.width = width
            this.height = height
        }
        paint.alpha = alpha.coerceIn(0f, 1f)
        return paint
    }

    fun clear() {
        brush = null
        paint.shader = null
        width = -1f
        height = -1f
    }
}
