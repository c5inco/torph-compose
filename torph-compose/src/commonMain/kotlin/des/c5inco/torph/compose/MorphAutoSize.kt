package des.c5inco.torph.compose

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import java.util.Collections

/** Fits each target paragraph to its parent. Persistent segments scale around their baseline. */
@Immutable
public sealed interface MorphAutoSize {
    /**
     * Selects the largest fitting step starting at [minFontSize], overriding `TextStyle.fontSize`.
     * All sizes must be in sp. If even the minimum overflows, the normal overflow policy applies.
     */
    @Immutable
    public data class StepBased(
        val minFontSize: TextUnit = 12.sp,
        val maxFontSize: TextUnit = 112.sp,
        val stepSize: TextUnit = 0.25.sp,
    ) : MorphAutoSize {
        init {
            require(minFontSize.isSp && maxFontSize.isSp && stepSize.isSp) { "Auto sizes must use sp" }
            require(minFontSize.value > 0f && minFontSize <= maxFontSize && maxFontSize.value.isFinite()) {
                "Expected 0 < minFontSize <= maxFontSize and finite sizes"
            }
            require(stepSize.value.isFinite() && stepSize.value >= 0.0001f) { "Expected a finite stepSize >= 0.0001sp" }
            require((maxFontSize.value - minFontSize.value) / stepSize.value < Int.MAX_VALUE.toFloat()) {
                "Too many auto-size steps"
            }
        }
    }

    /**
     * Selects the largest fitting font size from discrete [sizes], overriding `TextStyle.fontSize`.
     * Input sizes must be non-empty finite positive sp values; they are normalized to ascending
     * unique order. If even the smallest size overflows, the normal overflow policy applies.
     */
    @Immutable
    public class Presets(sizes: List<TextUnit>) : MorphAutoSize {
        /** Normalized unique sizes in ascending order. */
        public val sizes: List<TextUnit>

        init {
            require(sizes.isNotEmpty()) { "Preset sizes must not be empty" }
            for (size in sizes) {
                require(size.isSp && size.value.isFinite() && size.value > 0f) {
                    "Auto sizes must be finite positive sp"
                }
            }
            this.sizes = Collections.unmodifiableList(sizes.sortedBy { it.value }.distinct())
        }

        override fun equals(other: Any?): Boolean =
            this === other || (other is Presets && sizes == other.sizes)

        override fun hashCode(): Int = sizes.hashCode()

        override fun toString(): String = "Presets(sizes=$sizes)"
    }

    /**
     * Picks the first fitting [TextStyle] from priority-ordered [styles] (preferred first, fallback
     * last), merging each candidate over the caller's base `TextStyle` (`base.merge(step)`).
     *
     * Unlike [StepBased] and [Presets], each step can adjust paired typography attributes such as
     * `lineHeight`, `letterSpacing`, and `fontWeight` together with `fontSize` (which must be
     * unspecified or finite positive sp). If none of the styles fit, the last style is used and the
     * normal overflow policy applies.
     */
    @Immutable
    public class Styles(styles: List<TextStyle>) : MorphAutoSize {
        /** Priority-ordered candidate styles (preferred first, fallback last). */
        public val styles: List<TextStyle>

        init {
            require(styles.isNotEmpty()) { "Auto-size styles must not be empty" }
            for (style in styles) {
                val fontSize = style.fontSize
                require(!fontSize.isSpecified || (fontSize.isSp && fontSize.value.isFinite() && fontSize.value > 0f)) {
                    "Auto-size style fontSize must be unspecified or finite positive sp"
                }
            }
            this.styles = Collections.unmodifiableList(styles.toList())
        }

        override fun equals(other: Any?): Boolean =
            this === other || (other is Styles && styles == other.styles)

        override fun hashCode(): Int = styles.hashCode()

        override fun toString(): String = "Styles(styles=$styles)"
    }
}

internal inline fun MorphAutoSize.StepBased.fit(widthOnly: Boolean, measure: (TextUnit) -> TextLayoutResult): TextLayoutResult {
    // Search integer steps, comparing the actual rounded sp value at the upper edge.
    var high = kotlin.math.ceil((maxFontSize.value - minFontSize.value) / stepSize.value).toInt()
    if (minFontSize.value + stepSize.value * high > maxFontSize.value) high--
    return binarySearchFit(high, widthOnly) { index -> measure((minFontSize.value + stepSize.value * index).sp) }
}

internal inline fun MorphAutoSize.Presets.fit(widthOnly: Boolean, measure: (TextUnit) -> TextLayoutResult): TextLayoutResult =
    binarySearchFit(sizes.lastIndex, widthOnly) { index -> measure(sizes[index]) }

internal inline fun MorphAutoSize.Styles.fit(
    widthOnly: Boolean,
    baseStyle: TextStyle,
    measure: (TextStyle) -> TextLayoutResult,
    onRejected: (TextLayoutResult) -> Unit = {},
): TextLayoutResult {
    if (widthOnly) return measure(baseStyle.merge(styles.first()))
    for (i in 0 until styles.lastIndex) {
        val result = measure(baseStyle.merge(styles[i]))
        if (!result.hasVisualOverflow && !isTruncated(result)) return result
        onRejected(result)
    }
    return measure(baseStyle.merge(styles.last()))
}

private inline fun binarySearchFit(
    lastIndex: Int,
    widthOnly: Boolean,
    measure: (Int) -> TextLayoutResult,
): TextLayoutResult {
    if (widthOnly) return measure(lastIndex)
    var low = 0
    var high = lastIndex
    var best: TextLayoutResult? = null
    while (low <= high) {
        val mid = low + (high - low) / 2
        val result = measure(mid)
        // Visible must fit too. Skia reports truncation through overflow, even for ellipsis.
        if (mid == 0 || (!result.hasVisualOverflow && !isTruncated(result))) {
            best = result
            if (mid == high) break
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return checkNotNull(best)
}
