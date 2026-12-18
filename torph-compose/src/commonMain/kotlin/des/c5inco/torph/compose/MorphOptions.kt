package des.c5inco.torph.compose

import androidx.compose.ui.text.style.TextOverflow
import des.c5inco.torph.core.Segmentation
import des.c5inco.torph.core.MorphLocale as Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** Whether the composable's bounds animate to the new text's size or jump straight to it. */
public enum class MorphSizeMode { Animate, Snap }

/**
 * Where a rolling or sliding digit stops being drawn, set with `TextMorph(clip = ...)`. By default a
 * digit may show a quarter of a line past the text's own line box and fades out across that margin:
 * soft, but the neighbouring digits peek out above and below. Give an [overflow] of 0 to keep every
 * digit inside the line box, so a figure sitting tight against other text never paints over it, or a
 * negative one to clip inside it, to the band the digits themselves occupy, like the window of a
 * mechanical counter.
 *
 * @property overflow how far past the line box, as a fraction of the line height, a digit may draw.
 *   Negative values clip inside the line box.
 * @property inset how far inside the line box, as a fraction of the line height, the fade completes.
 *   Keep it larger than `-overflow`, and smaller than the space between the line box and the glyphs'
 *   ink, or settled digits will be faded at their edges.
 */
public data class MorphClip(val overflow: Float = 0.25f, val inset: Float = 0.1f) {
    public companion object {
        /**
         * A quarter-line margin past the line box, fading until a tenth of a line inside it: how this
         * library has always drawn rolling digits.
         */
        public val Default: MorphClip = MorphClip()

        /**
         * Clipped to the line box, fading in its outer [inset] only. Close to torph on the web, which
         * clips at the line box and fades over 0.15em.
         */
        public fun lineBox(inset: Float = 0.12f): MorphClip = MorphClip(overflow = 0f, inset = inset)

        /** Clipped [margin] inside the line box, fading until [inset]: a counter's window. */
        public fun window(margin: Float = 0.06f, inset: Float = 0.13f): MorphClip = MorphClip(overflow = -margin, inset = inset)
    }
}

internal val defaultPlugins = listOf(NumbersOwnerPlugin, GroupsPlugin, FadeTextPlugin)

/** Timing, matching and rendering inputs for [textMorph]. */
public data class MorphOptions(
    /** Null uses the first non-null [MorphPlugin.ease], falling back to [MorphEase.Curve]. */
    val ease: MorphEase? = null,
    val duration: Duration = 400.milliseconds,
    val locale: Locale = systemLocale(),
    /** Caret position for editable text: the number under the caret is matched by position, not place. */
    val cursorIndex: Int? = null,
    val segmentation: Segmentation = Segmentation.AUTO,
    val sizeMode: MorphSizeMode = MorphSizeMode.Animate,
    /** Snap every change; set by `disabled`, reduced motion, or inspection mode. */
    val snap: Boolean = false,
    /** Where rolling and sliding digits are clipped; see [MorphClip]. */
    val clip: MorphClip = MorphClip.Default,
    /** Draw segment rects, ids and enter/exit colouring. */
    val debug: Boolean = false,
    /** Above this many segments, fall back to word segmentation. */
    val maxSegments: Int = 300,
    /** Ordered cutters and motion hooks. An empty list keeps word-first matching without hooks. */
    val plugins: List<MorphPlugin> = defaultPlugins,
    /** Whether the text should break at soft line breaks. */
    val softWrap: Boolean = true,
    /** Maximum number of visible lines for the text to span. */
    val maxLines: Int = Int.MAX_VALUE,
    /** Minimum height in terms of minimum number of visible lines. */
    val minLines: Int = 1,
    /** How visual overflow should be handled. */
    val overflow: TextOverflow = TextOverflow.Clip,
    /** Fit the target font independently of the animated container [sizeMode]. */
    val autoSize: MorphAutoSize? = null,
) {
    init {
        require(minLines > 0 && maxLines > 0) {
            "both minLines $minLines and maxLines $maxLines must be greater than zero"
        }
        require(minLines <= maxLines) {
            "minLines $minLines must be less than or equal to maxLines $maxLines"
        }
    }

    internal val resolvedEase = ease ?: plugins.firstNotNullOfOrNull { it.ease } ?: MorphEase.Curve()
}
