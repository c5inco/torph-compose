package des.c5inco.torph.compose

import des.c5inco.torph.core.Segmentation
import des.c5inco.torph.plugins.LegacyRenderer
import java.util.Locale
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

private val defaultPlugins = listOf(NumbersOwnerPlugin, GroupsPlugin, FadeTextPlugin)

/** Everything that tunes a morph, held on [TextMorphState.options]. */
public data class MorphOptions @Deprecated("Use plugins instead of the scale and numbers flags.") public constructor(
    /**
     * The morph's ease, used as given. `TextMorph` fills it from the first plugin with its own
     * [MorphPlugin.ease] when its `ease` is null.
     */
    val ease: MorphEase = MorphEase.Curve(),
    val duration: Duration = 400.milliseconds,
    /** Scale entering/exiting segments between 0.5 and 1. */
    @Deprecated("Use the scale() plugin instead.")
    val scale: Boolean = true,
    /** Place-value matching and vertical rolling for numbers. */
    @Deprecated("Use the numbers() or odometer() plugin instead.")
    val numbers: Boolean = true,
    val locale: Locale = Locale.getDefault(),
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
    /**
     * Null selects numbers, groups and fade on the word-first diff. Use `listOf(classic())` for
     * the original renderer, or disable a legacy flag with no plugins. The first plugin to claim a
     * figure decides how its places match, and text is cut per letter when a plugin sets
     * [MorphPlugin.letters]. Pass a new list to change it: what the plugins declare is read once per
     * options instance.
     */
    val plugins: List<MorphPlugin>? = null,
) {
    @Suppress("DEPRECATION")
    public constructor(
        ease: MorphEase = MorphEase.Curve(),
        duration: Duration = 400.milliseconds,
        locale: Locale = Locale.getDefault(),
        cursorIndex: Int? = null,
        segmentation: Segmentation = Segmentation.AUTO,
        sizeMode: MorphSizeMode = MorphSizeMode.Animate,
        snap: Boolean = false,
        clip: MorphClip = MorphClip.Default,
        debug: Boolean = false,
        maxSegments: Int = 300,
        plugins: List<MorphPlugin>? = null,
    ) : this(ease, duration, true, true, locale, cursorIndex, segmentation, sizeMode, snap, clip, debug, maxSegments, plugins)

    /** The constructor as it was before plugins, kept so code compiled against it still links. */
    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    public constructor(
        ease: MorphEase = MorphEase.Curve(),
        duration: Duration = 400.milliseconds,
        scale: Boolean = true,
        numbers: Boolean = true,
        locale: Locale = Locale.getDefault(),
        cursorIndex: Int? = null,
        segmentation: Segmentation = Segmentation.AUTO,
        sizeMode: MorphSizeMode = MorphSizeMode.Animate,
        snap: Boolean = false,
        clip: MorphClip = MorphClip.Default,
        debug: Boolean = false,
        maxSegments: Int = 300,
    ) : this(ease, duration, scale, numbers, locale, cursorIndex, segmentation, sizeMode, snap, clip, debug, maxSegments, null)

    /** `copy` as it was before plugins, kept so code compiled against it still links. It keeps [plugins]. */
    @Deprecated("Kept for binary compatibility", level = DeprecationLevel.HIDDEN)
    public fun copy(
        ease: MorphEase = this.ease,
        duration: Duration = this.duration,
        scale: Boolean = this.scale,
        numbers: Boolean = this.numbers,
        locale: Locale = this.locale,
        cursorIndex: Int? = this.cursorIndex,
        segmentation: Segmentation = this.segmentation,
        sizeMode: MorphSizeMode = this.sizeMode,
        snap: Boolean = this.snap,
        clip: MorphClip = this.clip,
        debug: Boolean = this.debug,
        maxSegments: Int = this.maxSegments,
    ): MorphOptions = MorphOptions(
        ease, duration, scale, numbers, locale, cursorIndex, segmentation, sizeMode, snap, clip, debug, maxSegments, plugins,
    )

    /** Null here is reserved for the direct Compose renderer. */
    @Suppress("DEPRECATION")
    internal val motionPlugins: List<MorphPlugin>? = when {
        plugins == null -> if (numbers && scale) defaultPlugins else null
        plugins.singleOrNull() === LegacyRenderer -> null
        else -> {
            require(LegacyRenderer !in plugins) { "Use classic() alone, or standard() with other plugins" }
            plugins
        }
    }

    // Derived once per options instance: layout reads them on every pass.
    private var derived = false
    private var derivedNumbers = false
    private var derivedLetters = false

    /** The default path's number flag, or a change to the plugin list's digit hooks. */
    internal val segmentsNumbers: Boolean get() { derive(); return derivedNumbers }

    /** Whether a plugin asks for plain text a segment per letter. */
    internal val letters: Boolean get() { derive(); return derivedLetters }

    private fun derive() {
        if (derived) return
        val list = motionPlugins
        if (list == null) {
            derivedNumbers = numbers
            derivedLetters = false
        } else {
            var owns = false
            var letters = false
            for (i in list.indices) {
                val plugin = list[i]
                if (plugin.kinds.containsKey(MorphKinds.DIGIT)) owns = true
                if (plugin.letters) letters = true
            }
            derivedNumbers = owns
            derivedLetters = letters
        }
        derived = true
    }
}
