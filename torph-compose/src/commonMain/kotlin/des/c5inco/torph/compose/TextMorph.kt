package des.c5inco.torph.compose

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.style.TextOverflow
import des.c5inco.torph.core.Segmentation
import des.c5inco.torph.core.formatNumber
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Text that morphs between values: shared characters glide to their new position, new ones fade
 * in, removed ones fade out, and digits slide by place value. A port of torph for Jetpack Compose.
 *
 * Everything is drawn on one node. Eligible first layouts draw the whole paragraph once;
 * short-label morphs reuse its shaped regions rather than laying out each glyph separately.
 * Accessibility exposes the final rendered string after `whole` transforms as text semantics along
 * with the layout result. During a tween the previous label remains until the final frame is laid
 * out. Override with `Modifier.clearAndSetSemantics`.
 *
 * @param text Target string. Any change starts (or retargets) a morph.
 * @param style Text style. Its colour or brush is used unless [color] is specified.
 * @param ease Timing curve or spring. Null uses the first plugin's own [MorphPlugin.ease], else the
 *   default curve.
 * @param duration Duration for [MorphEase.Curve]; ignored for springs.
 * @param locale Drives grapheme/word boundaries and number symbols.
 * @param cursorIndex Caret position when the text is being edited; the number under the caret is
 *   matched by position instead of place so typing doesn't shift every digit.
 * @param segmentation Grapheme, word, or per-word auto detection of shaping-sensitive scripts.
 * @param sizeMode Animate or snap the composable's own bounds.
 * @param clip How far past the line box rolling digits may draw; see [MorphClip].
 * @param disabled Snap every change; callbacks still fire.
 * @param respectReducedMotion Snap when [rememberReducedMotion] reports reduced motion (Android animator scale 0, or GTK animations off on Linux Desktop).
 * @param debug Draw segment rects, ids and enter/exit colours.
 * @param onAnimationStart Fired when a diff is applied.
 * @param onAnimationComplete Fired when every segment of that morph has settled.
 * @param onAnimationCancel Fired instead of complete when superseded or detached.
 * @param state Supply your own to inspect the morph. Attach to only one container at a time.
 * @param plugins Defaults to numbers, groups and fade. An empty list keeps word-first matching
 *   without motion hooks.
 * @param softWrap Whether the text should break at soft line breaks.
 * @param maxLines Maximum number of visible lines for the text to span.
 * @param minLines Minimum height in terms of minimum number of visible lines.
 * @param overflow How visual overflow should be handled.
 * @param autoSize Fit each target to the available space and smoothly resize persistent segments.
 * @param onTextLayout Called whenever a new [TextLayoutResult] is calculated.
 */
@Composable
public fun TextMorph(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = TextStyle.Default,
    color: Color = Color.Unspecified,
    ease: MorphEase? = null,
    duration: Duration = 400.milliseconds,
    locale: Locale = Locale.current,
    cursorIndex: Int? = null,
    segmentation: Segmentation = Segmentation.AUTO,
    sizeMode: MorphSizeMode = MorphSizeMode.Animate,
    clip: MorphClip = MorphClip.Default,
    disabled: Boolean = false,
    respectReducedMotion: Boolean = true,
    debug: Boolean = false,
    onAnimationStart: (() -> Unit)? = null,
    onAnimationComplete: (() -> Unit)? = null,
    onAnimationCancel: (() -> Unit)? = null,
    state: TextMorphState = rememberTextMorphState(),
    plugins: List<MorphPlugin> = defaultPlugins,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Clip,
    autoSize: MorphAutoSize? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    val resolvedStyle = when {
        color.isSpecified -> if (style.color == color && style.brush == null) style else style.copy(color = color)
        style.brush != null || style.color.isSpecified -> style
        else -> style.copy(color = Color.Black)
    }
    // Pass explicit `color` as a FixedColorProducer so `MorphAutoSize.Styles` can apply it over
    // candidate step colors/brushes during measurement without overriding outgoing segments at draw.
    val colorOverride = if (color.isSpecified) FixedColorProducer(color) else null
    TextMorphImpl(
        text = text,
        modifier = modifier,
        style = resolvedStyle,
        colorProducer = colorOverride,
        ease = ease,
        duration = duration,
        locale = locale,
        cursorIndex = cursorIndex,
        segmentation = segmentation,
        sizeMode = sizeMode,
        clip = clip,
        disabled = disabled,
        respectReducedMotion = respectReducedMotion,
        debug = debug,
        onAnimationStart = onAnimationStart,
        onAnimationComplete = onAnimationComplete,
        onAnimationCancel = onAnimationCancel,
        state = state,
        plugins = plugins,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        overflow = overflow,
        autoSize = autoSize,
        onTextLayout = onTextLayout,
    )
}

/**
 * [TextMorph] overload taking a draw-phase [ColorProducer] so color animations redraw without
 * recomposing or relayout. When [color] returns [Color.Unspecified], [style]'s color or brush is
 * used.
 */
@Composable
public fun TextMorph(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = TextStyle.Default,
    color: ColorProducer,
    ease: MorphEase? = null,
    duration: Duration = 400.milliseconds,
    locale: Locale = Locale.current,
    cursorIndex: Int? = null,
    segmentation: Segmentation = Segmentation.AUTO,
    sizeMode: MorphSizeMode = MorphSizeMode.Animate,
    clip: MorphClip = MorphClip.Default,
    disabled: Boolean = false,
    respectReducedMotion: Boolean = true,
    debug: Boolean = false,
    onAnimationStart: (() -> Unit)? = null,
    onAnimationComplete: (() -> Unit)? = null,
    onAnimationCancel: (() -> Unit)? = null,
    state: TextMorphState = rememberTextMorphState(),
    plugins: List<MorphPlugin> = defaultPlugins,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Clip,
    autoSize: MorphAutoSize? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
) {
    TextMorphImpl(
        text = text,
        modifier = modifier,
        style = style,
        colorProducer = color,
        ease = ease,
        duration = duration,
        locale = locale,
        cursorIndex = cursorIndex,
        segmentation = segmentation,
        sizeMode = sizeMode,
        clip = clip,
        disabled = disabled,
        respectReducedMotion = respectReducedMotion,
        debug = debug,
        onAnimationStart = onAnimationStart,
        onAnimationComplete = onAnimationComplete,
        onAnimationCancel = onAnimationCancel,
        state = state,
        plugins = plugins,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        overflow = overflow,
        autoSize = autoSize,
        onTextLayout = onTextLayout,
    )
}

/**
 * Numeric overload: formats [value] in [locale] (grouping on) and morphs the result, with exactly
 * [decimals] fraction digits, or up to 3 when it is null, as torph does. It converts [locale] to
 * [java.util.Locale] before calling [formatNumber]. `numbers()` and `standard()`
 * slide digits behind a mask. Use `odometer()` to roll through intermediate digits. NaN and
 * infinities show the locale's symbols, such as `NaN`, `∞` and `-∞` in English.
 */
@Composable
public fun TextMorph(
    value: Number,
    modifier: Modifier = Modifier,
    decimals: Int? = null,
    style: TextStyle = TextStyle.Default,
    color: Color = Color.Unspecified,
    ease: MorphEase? = null,
    duration: Duration = 400.milliseconds,
    locale: Locale = Locale.current,
    segmentation: Segmentation = Segmentation.AUTO,
    sizeMode: MorphSizeMode = MorphSizeMode.Animate,
    clip: MorphClip = MorphClip.Default,
    disabled: Boolean = false,
    respectReducedMotion: Boolean = true,
    debug: Boolean = false,
    onAnimationStart: (() -> Unit)? = null,
    onAnimationComplete: (() -> Unit)? = null,
    onAnimationCancel: (() -> Unit)? = null,
    state: TextMorphState = rememberTextMorphState(),
    plugins: List<MorphPlugin> = defaultPlugins,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Clip,
    autoSize: MorphAutoSize? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
): Unit = TextMorph(
    text = formatNumber(value, decimals, locale.toJavaLocale()),
    modifier = modifier,
    style = style,
    color = color,
    ease = ease,
    duration = duration,
    locale = locale,
    cursorIndex = null,
    segmentation = segmentation,
    sizeMode = sizeMode,
    clip = clip,
    disabled = disabled,
    respectReducedMotion = respectReducedMotion,
    debug = debug,
    onAnimationStart = onAnimationStart,
    onAnimationComplete = onAnimationComplete,
    onAnimationCancel = onAnimationCancel,
    state = state,
    plugins = plugins,
    softWrap = softWrap,
    maxLines = maxLines,
    minLines = minLines,
    overflow = overflow,
    autoSize = autoSize,
    onTextLayout = onTextLayout,
)

/**
 * Numeric [TextMorph] overload taking a draw-phase [ColorProducer] so color animations redraw
 * without recomposing or relayout.
 */
@Composable
public fun TextMorph(
    value: Number,
    modifier: Modifier = Modifier,
    decimals: Int? = null,
    style: TextStyle = TextStyle.Default,
    color: ColorProducer,
    ease: MorphEase? = null,
    duration: Duration = 400.milliseconds,
    locale: Locale = Locale.current,
    segmentation: Segmentation = Segmentation.AUTO,
    sizeMode: MorphSizeMode = MorphSizeMode.Animate,
    clip: MorphClip = MorphClip.Default,
    disabled: Boolean = false,
    respectReducedMotion: Boolean = true,
    debug: Boolean = false,
    onAnimationStart: (() -> Unit)? = null,
    onAnimationComplete: (() -> Unit)? = null,
    onAnimationCancel: (() -> Unit)? = null,
    state: TextMorphState = rememberTextMorphState(),
    plugins: List<MorphPlugin> = defaultPlugins,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Clip,
    autoSize: MorphAutoSize? = null,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
): Unit = TextMorph(
    text = formatNumber(value, decimals, locale.toJavaLocale()),
    modifier = modifier,
    style = style,
    color = color,
    ease = ease,
    duration = duration,
    locale = locale,
    cursorIndex = null,
    segmentation = segmentation,
    sizeMode = sizeMode,
    clip = clip,
    disabled = disabled,
    respectReducedMotion = respectReducedMotion,
    debug = debug,
    onAnimationStart = onAnimationStart,
    onAnimationComplete = onAnimationComplete,
    onAnimationCancel = onAnimationCancel,
    state = state,
    plugins = plugins,
    softWrap = softWrap,
    maxLines = maxLines,
    minLines = minLines,
    overflow = overflow,
    autoSize = autoSize,
    onTextLayout = onTextLayout,
)

@Composable
private fun TextMorphImpl(
    text: String,
    modifier: Modifier,
    style: TextStyle,
    colorProducer: ColorProducer?,
    ease: MorphEase?,
    duration: Duration,
    locale: Locale,
    cursorIndex: Int?,
    segmentation: Segmentation,
    sizeMode: MorphSizeMode,
    clip: MorphClip,
    disabled: Boolean,
    respectReducedMotion: Boolean,
    debug: Boolean,
    onAnimationStart: (() -> Unit)?,
    onAnimationComplete: (() -> Unit)?,
    onAnimationCancel: (() -> Unit)?,
    state: TextMorphState,
    plugins: List<MorphPlugin>,
    softWrap: Boolean,
    maxLines: Int,
    minLines: Int,
    overflow: TextOverflow,
    autoSize: MorphAutoSize?,
    onTextLayout: ((TextLayoutResult) -> Unit)?,
) {
    val reduced = rememberReducedMotion()
    val inspection = LocalInspectionMode.current
    val options = MorphOptions(
        ease = ease,
        duration = duration,
        locale = locale.toJavaLocale(),
        cursorIndex = cursorIndex,
        segmentation = segmentation,
        sizeMode = sizeMode,
        clip = clip,
        snap = disabled || inspection || (respectReducedMotion && reduced),
        debug = debug,
        plugins = plugins,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        overflow = overflow,
        autoSize = autoSize,
    )
    Spacer(
        modifier.textMorph(
            state = state,
            text = text,
            style = style,
            options = options,
            color = colorProducer,
            onTextLayout = onTextLayout,
            onAnimationStart = onAnimationStart,
            onAnimationComplete = onAnimationComplete,
            onAnimationCancel = onAnimationCancel,
        ),
    )
}

internal data class FixedColorProducer(val color: Color) : ColorProducer {
    override fun invoke(): Color = color
}

private fun Locale.toJavaLocale(): java.util.Locale = java.util.Locale.forLanguageTag(toLanguageTag())
