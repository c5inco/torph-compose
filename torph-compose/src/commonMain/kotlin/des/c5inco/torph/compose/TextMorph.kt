package des.c5inco.torph.compose

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.intl.Locale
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
 * Accessibility uses the final rendered string after `whole` transforms. During a tween the
 * previous label remains until the final frame is laid out. Override with `Modifier.clearAndSetSemantics`.
 *
 * @param text Target string. Any change starts (or retargets) a morph.
 * @param style Text style. Its colour is used unless [color] is specified.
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
) {
    val reduced = rememberReducedMotion()
    val inspection = LocalInspectionMode.current
    val resolvedColor = when {
        color.isSpecified -> color
        style.color.isSpecified -> style.color
        else -> Color.Black
    }
    val resolvedStyle = if (style.color == resolvedColor) style else style.copy(color = resolvedColor)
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
    )
    Spacer(
        modifier
            .semantics { contentDescription = state.accessibleText }
            .textMorph(
                state, text, resolvedStyle, options,
                onAnimationStart = onAnimationStart,
                onAnimationComplete = onAnimationComplete,
                onAnimationCancel = onAnimationCancel,
            ),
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
): Unit = TextMorph(
    formatNumber(value, decimals, locale.toJavaLocale()), modifier, style, color, ease, duration,
    locale, null, segmentation, sizeMode, clip, disabled, respectReducedMotion, debug,
    onAnimationStart, onAnimationComplete, onAnimationCancel, state, plugins,
)

private fun Locale.toJavaLocale(): java.util.Locale = java.util.Locale.forLanguageTag(toLanguageTag())
