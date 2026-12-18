package des.c5inco.torph.compose

import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/** Fits each target paragraph to its parent. Persistent segments scale around their baseline. */
public sealed interface MorphAutoSize {
    /**
     * Selects the largest fitting step starting at [minFontSize], overriding `TextStyle.fontSize`.
     * All sizes must be in sp. If even the minimum overflows, the normal overflow policy applies.
     */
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
}

internal inline fun MorphAutoSize.StepBased.fit(widthOnly: Boolean, measure: (TextUnit) -> TextLayoutResult): TextLayoutResult {
    var low = 0
    // Search integer steps, comparing the actual rounded sp value at the upper edge.
    var high = kotlin.math.ceil((maxFontSize.value - minFontSize.value) / stepSize.value).toInt()
    if (minFontSize.value + stepSize.value * high > maxFontSize.value) high--
    if (widthOnly) return measure((minFontSize.value + stepSize.value * high).sp)
    var best: TextLayoutResult? = null
    while (low <= high) {
        val mid = low + (high - low) / 2
        val result = measure((minFontSize.value + stepSize.value * mid).sp)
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
