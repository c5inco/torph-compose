package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.TextUnit
import des.c5inco.torph.core.ClaimContext
import des.c5inco.torph.core.MorphCutter
import des.c5inco.torph.core.MorphDiffResult
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.SegmentContext
import des.c5inco.torph.core.TweenContext
import des.c5inco.torph.core.TweenFrame
import des.c5inco.torph.core.WholeContext
import des.c5inco.torph.core.MorphLocale as Locale
import kotlin.time.Duration

/** Only the innermost plugin DSL receiver is implicit. */
@DslMarker
@Retention(AnnotationRetention.BINARY)
public annotation class MorphDsl

/**
 * Marks engine internals that are public only so a plugin can delegate to another plugin, as the
 * plugins in `torph-plugins` delegate to `standard()`. They change without notice.
 */
@RequiresOptIn(
    message = "Engine internals, public only so a plugin can delegate to another one. They change without notice.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.CLASS)
public annotation class InternalTorphApi

/** Which side of a morph a segment is on. */
public enum class MorphPhase {
    /** The segment arrives. */
    ENTER,

    /** The segment stays, and moved or changed its text. */
    PERSIST,

    /** The segment leaves. */
    EXIT,
}

/**
 * The segment kinds the engine and built-in plugins emit, as keys for a plugin's hook maps. Kinds
 * are plain strings, as in upstream torph.
 */
public object MorphKinds {
    /** Plain text: a word, a letter, or the space between words. */
    public const val TEXT: String = "text"

    /** One digit of a number claimed by `numbers()`, matched by place value. */
    public const val DIGIT: String = "digit"

    /** A sign, separator or currency symbol attached to a number claimed by `numbers()`. */
    public const val SYMBOL: String = "symbol"

    /** A digit wheel turning upward, emitted by `odometer()`. */
    public const val WHEEL_UP: String = "wheel-up"

    /** A digit wheel turning downward, emitted by `odometer()`. */
    public const val WHEEL_DOWN: String = "wheel-down"

    /** In [MorphPlugin.decorate], every kind. */
    public const val ANY: String = "*"
}

/**
 * What [MorphPlugin.prepare] sees, once per morph before any hook runs. Upstream's `read(root,
 * style, change)`, without a DOM to read.
 */
public class MorphPrepareContext internal constructor(
    /** The text on screen before this morph. */
    public val fromText: String,
    /** The text this morph goes to. */
    public val toText: String,
    /** The diff result for this morph. */
    public val diff: MorphDiffResult,
    /** The morph's duration. Under a [MorphEase.Spring], how long torph says the spring takes to settle. */
    public val duration: Duration,
    /** The morph's ease, after a plugin's own [MorphPlugin.ease] was applied. */
    public val ease: MorphEase,
    /** Target text colour and font size in pixels, for preparing shared ink before drawing. */
    public val color: Color = Color.Unspecified,
    public val em: Float = 0f,
    /** The locale used for segmentation and number formatting. */
    public val locale: Locale = systemLocale(),
)

/** A motion hook: declares tracks for one segment on its [MotionTrackScope]. */
public typealias MotionHook = MotionTrackScope.() -> Unit

/** A run-level motion hook: declares tracks for one member of a claimed contiguous run. */
public typealias RunMotionHook = RunTrackScope.() -> Unit

/** What a slot window must keep visible at rest. */
public sealed interface SlotInk {
    /** Digits and common numeric affixes. */
    public data object Figures : SlotInk
    /** Clip exactly to the cell, including any italic or accent overhang. */
    public data object Hard : SlotInk
    /** Measure representative glyphs to leave room for the soft fade. */
    public data class Glyphs(val text: String) : SlotInk {
        init { require(text.isNotEmpty()) { "Use SlotInk.Hard for a hard window" } }
    }
}

/** The hooks a plugin has for one kind, one per side of the morph. A null hook is no hook. */
public class MotionHooks(
    /** Runs for an arriving segment. */
    public val enter: MotionHook? = null,
    /** Runs for a staying segment that moved or changed its text. */
    public val persist: MotionHook? = null,
    /** Runs for a leaving segment. */
    public val exit: MotionHook? = null,
    /**
     * Window for this kind or text animation. Null means no slot. A non-text `animate` override
     * uses the kind owner's window when present, ignoring the override's own slot setting.
     */
    public val slot: SlotInk? = null,
) {
    internal fun forPhase(phase: MorphPhase): MotionHook? = when (phase) {
        MorphPhase.ENTER -> enter
        MorphPhase.PERSIST -> persist
        MorphPhase.EXIT -> exit
    }
}

/**
 * Moves a wholly replaced contiguous run of entering or leaving segments as one shape, in place of
 * its members' individual hooks.
 *
 * The first plugin whose [claim] returns true wins the run. If that plugin supplies no hook for
 * that side (`enter == null` on enter, or `exit == null` on exit), the run is handed back to its
 * members' own hooks and does not fall through to later plugins (such as `groups()`).
 */
public class RunHooks(
    /** Returns true to claim this contiguous run on [phase] ([MorphPhase.ENTER] or [MorphPhase.EXIT]). */
    public val claim: (run: List<MorphSegment>, phase: MorphPhase) -> Boolean,
    /** Runs for each member of a claimed entering run, or null to hand the run back to per-segment hooks. */
    public val enter: RunMotionHook? = null,
    /** Runs for each member of a claimed leaving run, or null to hand the run back to per-segment hooks. */
    public val exit: RunMotionHook? = null,
) {
    internal fun forPhase(phase: MorphPhase): RunMotionHook? = when (phase) {
        MorphPhase.ENTER -> enter
        MorphPhase.EXIT -> exit
        MorphPhase.PERSIST -> null
    }
}

/**
 * A plugin: how text is cut, matched, and moved, as in upstream torph 0.2. Extends [MorphCutter]
 * for cutting and matching and adds declarative motion hooks. Pass a list to `TextMorph(plugins = ...)`.
 *
 * Cutting and matching: the first plugin in list order whose [claim] returns true cuts a word via
 * [segment] and decides every kind in it.
 *
 * Motion: for each segment, the first plugin in list order with a hook for the segment's kind and
 * side moves it: its [animate] hook, or its [kinds] hook when it owns that kind (the last plugin
 * listing a kind in [kinds] owns it). A hook that calls [MotionTrackScope.pass] defers to the next
 * plugin. With no hook left, an arriving segment appears, a staying one slides, and a leaving one
 * disappears. Then every plugin's [decorate] hooks for the kind, and for [MorphKinds.ANY], run
 * alongside.
 *
 * Runs: contiguous stretches of entering or leaving segments (broken by survivors or line breaks)
 * are offered to plugins' [runs] in list order before per-segment hooks run.
 *
 * A leaving segment no plugin handles disappears at once, before any decoration runs: `listOf(scale())`
 * scales arriving text but not leaving text.
 *
 * Hooks declare property tracks and the engine runs them, so a later morph picks each one up from
 * where it is. Hooks run synchronously during layout, on the main thread. Line breaks never reach a
 * hook: the engine fades them itself. A delay is capped at 10 seconds.
 *
 * The built-in plugins compare equal when their options are, so a list built on every recomposition
 * does not restart a morph. A plugin made with [morphPlugin] is equal only to itself unless it has
 * a `key`: remember it, build it once outside composition, or give it a key. Lists and hook maps
 * must be immutable. Equal plugins must be interchangeable: include everything the hooks read in
 * the key. The engine may keep an earlier equal instance. If another option changes and a fresh
 * equal list reaches the engine, it uses those instances' callbacks and prepare state instead.
 * Do not rely on which equal instance runs.
 */
public interface MorphPlugin : MorphCutter {
    /** How long to hold removed text, as a multiple of the morph duration. Longest wins. */
    public val lingerFraction: Float get() = 0f

    /** The morph's ease when the caller sets none: the first plugin in the list with one wins. */
    public val ease: MorphEase? get() = null

    /**
     * Pure classifier. The first non-null kind wins and is reused throughout the morph. Falls back
     * to [MorphSegment.kind] and then [MorphKinds.TEXT]. This does not change matching. A kind
     * without hooks appears on enter, slides on persist and disappears on exit.
     */
    public val classify: ((MorphSegment) -> String?)? get() = null

    /** Hooks for kinds this plugin owns. The last plugin listing a kind in [kinds] owns it. */
    public val kinds: Map<String, MotionHooks> get() = emptyMap()

    /** Hooks for kinds this plugin moves without owning, such as [MorphKinds.TEXT]. */
    public val animate: Map<String, MotionHooks> get() = emptyMap()

    /**
     * Hooks that run alongside whichever hook moves a segment, by kind or [MorphKinds.ANY]. Where a
     * decoration and the moving hook declare the same property, offsets and rotation add, alpha and
     * scales multiply, and the moving hook's timing applies. A keyframed property does not compose:
     * the first track declared for it wins.
     */
    public val decorate: Map<String, MotionHooks> get() = emptyMap()

    /** Moves a wholly replaced contiguous run as one shape, in place of its segments' own hooks. */
    public val runs: RunHooks? get() = null

    /** Runs once per morph before any hook; hooks read the result as [MotionTrackScope.state]. */
    public fun prepare(context: MorphPrepareContext): Any? = null
}

/** Read-only segment data shared by tracks, keyframes and endpoints. */
@MorphDsl
public interface MotionTrackInfo {
    /** Which side of the morph this segment is on. */
    public val phase: MorphPhase

    /** The segment. On exit, as it was. */
    public val segment: MorphSegment

    /** The segment's kind, such as [MorphKinds.TEXT]. */
    public val kind: String

    /** Where the segment rests after the morph (top left). On exit, where it is now. */
    public val target: Offset

    /** The segment's cell: its horizontal extent and its line's height. */
    public val cell: Rect

    /** Whether the segment's resolved kind has a slot for the selected hook, even under a different owner. */
    public val slotted: Boolean

    /** Vertical travel in pixels needed to clear the slot, including both fade margins. */
    public val lineClear: Float

    /** Where the segment is on screen now. An arriving segment is at [target]. */
    public val currentPosition: Offset

    /**
     * How far the segment should travel with the text around it. On enter, how far the nearest
     * staying neighbour (before it, else after it) moved, its old resting place minus its new one, so
     * `from(offsetX = delta.x)` starts the segment where the neighbour was. On persist,
     * `currentPosition - target`, including what an interrupted morph left running. On exit, how far
     * the nearest staying neighbour (after it, else before it) moves, new resting place minus old, so
     * `to(offsetX = delta.x)` keeps the segment with it. Upstream's `delta` plus `from`. Inside a
     * claimed run, [Offset.Zero].
     */
    public val delta: Offset

    /** A staying segment's text before the morph; null on enter and exit. */
    public val was: String?

    /**
     * The segment's place in reading order among the segments on its side that run hooks: arriving,
     * staying and moved, or leaving. Segments taken by a claimed run are excluded from the non-run
     * counts; inside a run (and its decorations), [index] is this member's position in the run. A
     * leaving segment not yet visible, such as a letter still waiting to arrive when a morph is
     * interrupted, is not counted either: its hooks see index -1. Letters moving together in
     * an intact word share one persist index.
     */
    public val index: Int

    /** How many segments arrive (or the run's length when [inRun] is true on enter). */
    public val arriving: Int

    /** How many segments leave (or the run's length when [inRun] is true on exit). */
    public val leaving: Int

    /** True when this hook (or decoration) runs for a segment moving as part of a claimed run. */
    public val inRun: Boolean

    /** The morph's duration. Under a [MorphEase.Spring], how long torph says the spring takes to settle. */
    public val duration: Duration

    /** The morph's ease. */
    public val ease: MorphEase

    /** This plugin's [MorphPlugin.prepare] result for this morph. */
    public val state: Any?

    /** The text's font size in pixels: one em. */
    public val em: Float

    /** This length in pixels: an em length is relative to [em], an sp length to the screen's density. */
    public fun TextUnit.toPx(): Float
}

/**
 * What a hook sees and declares, for one segment. Valid only while its hook runs: declaring or
 * setting anything after the hook returned throws, and the read-only values then describe another
 * segment. The engine reuses one scope for every hook, so a scope kept and used inside a later hook
 * cannot be caught, and writes into that hook's segment: never keep it. Implemented only by the
 * engine.
 *
 * Positions are in pixels in the composable's own coordinates, with y down. Offsets are from the
 * segment's resting place on [MorphPhase.ENTER] and [MorphPhase.PERSIST], and from where it is on
 * screen on [MorphPhase.EXIT], so a leaving segment's own slide stops where it is.
 *
 * Which calls apply where (others are ignored):
 * - [from] on enter and persist: where a property starts before it moves to rest. On persist, an
 *   offset applies only to an axis at rest; a moving axis keeps going from where it is.
 * - [to] on exit: where a property ends.
 * - [keyframes] on every side: a property through several values.
 * - [slide] on persist: the timing of the slide to the new place.
 * - [discard] on exit: remove the segment at once.
 */
@SubclassOptInRequired(InternalTorphApi::class)
public interface MotionTrackScope : MotionTrackInfo {
    /** Delay for this hook's tracks that set none. */
    public var delay: Duration

    /** Ease for this hook's tracks that set none; null uses the morph's [ease]. */
    public var trackEase: MorphEase?

    /** Duration for this hook's tracks that set none; null uses the morph's [duration]. */
    public var trackDuration: Duration?

    /** Clip the segment to its cell, softened by `TextMorph(clip = ...)`, as rolling digits are. */
    public var clip: Boolean

    /** On a primary exit, remove the segment once alpha settles at zero, even if other tracks remain. */
    public var removeOnFade: Boolean

    /** The pivot for scale and rotation, as a fraction of the segment's box. Defaults to its centre. */
    public var origin: TransformOrigin

    /** Perspective distance and z pivot in pixels. Defaults to 20 em and 0. */
    public fun perspective(distance: Float, originZ: Float = 0f)

    /** Draw the box in local coordinates while its effect track runs. Set [restartEffect]
     * for a fresh sequence of faces whose indices cannot carry across a retarget. */
    public fun draw(glyphs: List<String> = emptyList(), restartEffect: Boolean = false, painter: MorphPainter)

    public fun from(delay: Duration? = null, ease: MorphEase? = null, duration: Duration? = null, properties: MotionProperties.() -> Unit)
    public fun to(delay: Duration? = null, ease: MorphEase? = null, duration: Duration? = null, properties: MotionProperties.() -> Unit)

    /**
     * A delay that staggers segments in reading order, as upstream plugins do:
     * `index * min(step, cap / (count - 1)) * duration`, with `count` the segments on this side.
     */
    public fun stagger(step: Float, cap: Float = 1f / 3f): Duration

    /**
     * Where properties start on enter and persist, before they move to rest. Unset (NaN) properties
     * are not declared. [rotation] is in degrees; [caret] is how visible a text-coloured bar 0.06 em
     * wide against the segment's right edge is, from 0 to 1. [delay], [ease] and [duration] override
     * the hook's. [moverX] and [moverY] translate the contents in pixels inside a slot, independently
     * of the outer offsets. Declaring a mover (including a keyframe) without a slot throws in a
     * primary hook that declares its own unslotted kind. When another plugin owns that kind without
     * a slot, or a decoration runs on an unslotted kind, just the mover tracks are ignored.
     */
    public fun from(
        offsetX: Float = Float.NaN,
        offsetY: Float = Float.NaN,
        alpha: Float = Float.NaN,
        scale: Float = Float.NaN,
        scaleX: Float = Float.NaN,
        scaleY: Float = Float.NaN,
        rotation: Float = Float.NaN,
        caret: Float = Float.NaN,
        moverX: Float = Float.NaN,
        moverY: Float = Float.NaN,
        delay: Duration? = null,
        ease: MorphEase? = null,
        duration: Duration? = null,
    )

    /**
     * [from] with every [MotionProperties] property. [blur] applies only on API 31 and up, as
     * [MotionProperties.blur] does; below that it is ignored and the ink stays sharp.
     */
    public fun from(
        offsetX: Float = Float.NaN,
        offsetY: Float = Float.NaN,
        alpha: Float = Float.NaN,
        scale: Float = Float.NaN,
        scaleX: Float = Float.NaN,
        scaleY: Float = Float.NaN,
        rotation: Float = Float.NaN,
        rotationX: Float = Float.NaN,
        rotationY: Float = Float.NaN,
        skewX: Float = Float.NaN,
        caret: Float = Float.NaN,
        moverX: Float = Float.NaN,
        moverY: Float = Float.NaN,
        blur: Float = Float.NaN,
        effect: Float = Float.NaN,
        delay: Duration? = null,
        ease: MorphEase? = null,
        duration: Duration? = null,
    )

    /** Exit offsets are relative to the current position. Mover destinations are absolute within the box. */
    public fun to(
        offsetX: Float = Float.NaN,
        offsetY: Float = Float.NaN,
        alpha: Float = Float.NaN,
        scale: Float = Float.NaN,
        scaleX: Float = Float.NaN,
        scaleY: Float = Float.NaN,
        rotation: Float = Float.NaN,
        caret: Float = Float.NaN,
        moverX: Float = Float.NaN,
        moverY: Float = Float.NaN,
        delay: Duration? = null,
        ease: MorphEase? = null,
        duration: Duration? = null,
    )

    /**
     * [to] with every [MotionProperties] property. [blur] applies only on API 31 and up, as
     * [MotionProperties.blur] does; below that it is ignored and the ink stays sharp.
     */
    public fun to(
        offsetX: Float = Float.NaN,
        offsetY: Float = Float.NaN,
        alpha: Float = Float.NaN,
        scale: Float = Float.NaN,
        scaleX: Float = Float.NaN,
        scaleY: Float = Float.NaN,
        rotation: Float = Float.NaN,
        rotationX: Float = Float.NaN,
        rotationY: Float = Float.NaN,
        skewX: Float = Float.NaN,
        caret: Float = Float.NaN,
        moverX: Float = Float.NaN,
        moverY: Float = Float.NaN,
        blur: Float = Float.NaN,
        effect: Float = Float.NaN,
        delay: Duration? = null,
        ease: MorphEase? = null,
        duration: Duration? = null,
    )

    /**
     * Properties through several values, like CSS keyframes: [ease] runs over the whole animation and
     * values interpolate linearly between frames. A property with no frame at 0 starts where it is;
     * one with no frame at 1 ends at rest. On enter and persist, a frame at 1 must be at rest (offsets
     * and rotation 0, scales and alpha 1, the caret 0) to within 1e-4, or this throws
     * [IllegalArgumentException]; an exit may end anywhere. On enter, the first frame holds during the
     * delay; on persist and exit, a property still moving starts from where it is, and an idle one
     * jumps to its first frame when the delay ends. Replacing a moving property with keyframes keeps
     * where it is but not its velocity, as Web Animations does in upstream torph. The [frames] receiver
     * is valid only while [frames] runs: one saved and used in a later block cannot be caught, and writes
     * into that block, like a kept scope. Keyframes calls do not nest. A call that throws leaves this
     * hook's declaration undefined, so a hook must not catch it and carry on.
     */
    public fun keyframes(
        delay: Duration? = null,
        ease: MorphEase? = null,
        duration: Duration? = null,
        frames: MorphKeyframes.() -> Unit,
    )

    /** The timing of a staying segment's slide to its new place, without moving it further. */
    public fun slide(delay: Duration? = null, ease: MorphEase? = null, duration: Duration? = null)

    /** Removes a leaving segment at once, with no decorations. */
    public fun discard()

    /** Leaves this segment to the next plugin. In a decoration, the decoration does not apply. */
    public fun pass()
}

/**
 * Scope for [RunHooks.enter] and [RunHooks.exit]: adds the claimed run's geometry and members to
 * [MotionTrackScope]. Implemented only by the engine.
 */
@SubclassOptInRequired(InternalTorphApi::class)
public interface RunTrackScope : MotionTrackScope {
    /** Bounding box covering every segment in the run, in composable coordinates. */
    public val runBounds: Rect

    /** Each member segment's visual bounding box in the run, in reading order. */
    public val runRects: List<Rect>

    /** Every segment in the run, in reading order. */
    public val runSegments: List<MorphSegment>
}

/** The frames of [MotionTrackScope.keyframes]. Valid only while its block runs; implemented only by the engine. */
@SubclassOptInRequired(InternalTorphApi::class)
public interface MorphKeyframes : MotionTrackInfo {
    public fun at(offset: Float, properties: MotionProperties.() -> Unit)

    /**
     * A frame at [offset], from 0 to 1 and not before the previous frame. Only the properties given
     * are set here; the parameters are as for [MotionTrackScope.from].
     */
    public fun at(
        offset: Float,
        offsetX: Float = Float.NaN,
        offsetY: Float = Float.NaN,
        alpha: Float = Float.NaN,
        scale: Float = Float.NaN,
        scaleX: Float = Float.NaN,
        scaleY: Float = Float.NaN,
        rotation: Float = Float.NaN,
        caret: Float = Float.NaN,
        moverX: Float = Float.NaN,
        moverY: Float = Float.NaN,
    )

    /** [at] with every [MotionProperties] property. [blur] is ignored below API 31. */
    public fun at(
        offset: Float,
        offsetX: Float = Float.NaN,
        offsetY: Float = Float.NaN,
        alpha: Float = Float.NaN,
        scale: Float = Float.NaN,
        scaleX: Float = Float.NaN,
        scaleY: Float = Float.NaN,
        rotation: Float = Float.NaN,
        rotationX: Float = Float.NaN,
        rotationY: Float = Float.NaN,
        skewX: Float = Float.NaN,
        caret: Float = Float.NaN,
        moverX: Float = Float.NaN,
        moverY: Float = Float.NaN,
        blur: Float = Float.NaN,
        effect: Float = Float.NaN,
    )
}

/**
 * Builds a plugin. With [extends], it starts from that plugin's cutting hooks, motion hooks, runs,
 * ease, letters and state, and each hook set here replaces only the one it names: upstream's
 * `{ ...classic(), ... }` (use `extends = standard()` here).
 *
 * With a [key], plugins built with the same [name], an equal [extends] and an equal key compare equal,
 * as upstream's `key` tells its plugins apart, so a list built on every recomposition does not restart
 * a morph. Make the key cover every option the hooks read. Without one, a plugin is equal only to
 * itself.
 */
public fun morphPlugin(
    name: String,
    extends: MorphPlugin? = null,
    key: Any? = null,
    block: MorphPluginBuilder.() -> Unit,
): MorphPlugin {
    val builder = MorphPluginBuilder(name, extends, key)
    builder.block()
    return builder.build()
}

/** Receiver of [morphPlugin]. */
@OptIn(InternalTorphApi::class)
@MorphDsl
public class MorphPluginBuilder internal constructor(
    private val name: String,
    private val base: MorphPlugin?,
    private val key: Any?,
) {
    /** See [MorphPlugin.ease]. */
    public var ease: MorphEase? = base?.ease
    public var lingerFraction: Float = base?.lingerFraction ?: 0f

    /** See [MorphCutter.letters]. */
    public var letters: Boolean = base?.letters ?: false

    /** See [MorphCutter.maxShift]. */
    public var maxShift: Int? = base?.maxShift

    /** See [MorphCutter.fold]. */
    public var fold: ((String) -> String)? = base?.fold

    private var touchesFn: ((String) -> Boolean?)? = null
    private var claimFn: ((String, ClaimContext) -> Boolean)? = null
    private var segmentFn: ((String, SegmentContext) -> List<MorphSegment>?)? = null
    private var wholeFn: ((String, WholeContext) -> List<MorphSegment>?)? = null
    private var tokenFn: ((String) -> String?)? = null
    private var affinityFn: ((String, String) -> Double?)? = null
    private var tweenFn: ((String, String, TweenContext) -> List<TweenFrame>?)? = null

    /** See [MorphCutter.touches]. Replaces the base's [MorphCutter.touches] when set. */
    public fun touches(block: (String) -> Boolean?) { touchesFn = block }

    /** See [MorphCutter.claim]. Replaces the base's [MorphCutter.claim] when set. */
    public fun claim(block: (String, ClaimContext) -> Boolean) { claimFn = block }

    /** See [MorphCutter.segment]. Replaces the base's [MorphCutter.segment] when set. */
    public fun segment(block: (String, SegmentContext) -> List<MorphSegment>?) { segmentFn = block }

    /** See [MorphCutter.whole]. Replaces the base's [MorphCutter.whole] when set. */
    public fun whole(block: (String, WholeContext) -> List<MorphSegment>?) { wholeFn = block }

    /** See [MorphCutter.token]. Replaces the base's [MorphCutter.token] when set. */
    public fun token(block: (String) -> String?) { tokenFn = block }

    /** See [MorphCutter.affinity]. Replaces the base's [MorphCutter.affinity] when set. */
    public fun affinity(block: (String, String) -> Double?) { affinityFn = block }

    /** See [MorphCutter.tween]. The first non-null sequence in plugin order wins. */
    public fun tween(block: (String, String, TweenContext) -> List<TweenFrame>?) { tweenFn = block }

    private val baseClassifier = base?.classify
    private var classifier = baseClassifier

    /** Return null to defer to the base's classifier, then to the segment's own kind and the next plugin. */
    public fun classify(block: (MorphSegment) -> String?) {
        val inherited = baseClassifier
        classifier = if (inherited == null) block else { segment -> block(segment) ?: inherited(segment) }
    }

    /** This plugin's own [prepare], when set. */
    private var ownPrepare: ((MorphPrepareContext) -> Any?)? = null
    // The base's maps, read once: a getter may build new hooks on every read.
    private val kinds = LinkedHashMap<String, MotionHooks>().apply { base?.kinds?.let(::putAll) }
    private val animate = LinkedHashMap<String, MotionHooks>().apply { base?.animate?.let(::putAll) }
    private val decorate = LinkedHashMap<String, MotionHooks>().apply { base?.decorate?.let(::putAll) }
    private var runsHooks: RunHooks? = base?.runs
    private var ownRunPhases: Int = 0

    /** Per table and kind, the phases this builder set itself (bits by [MorphPhase] ordinal); the rest are the base's. */
    private val ownKinds = HashMap<String, Int>()
    private val ownAnimate = HashMap<String, Int>()
    private val ownDecorate = HashMap<String, Int>()

    /**
     * See [MorphPlugin.prepare]. Hooks set here read the result as their state. With `extends`, the
     * hooks kept from the base plugin still read the base's own state.
     */
    public fun prepare(block: (MorphPrepareContext) -> Any?) {
        ownPrepare = block
    }

    /** Hooks for plain text: `animate(MorphKinds.TEXT)`. */
    public fun text(block: MotionHooksBuilder.() -> Unit): Unit = animate(MorphKinds.TEXT, block)

    /** Hooks for [kind] without owning it; see [MorphPlugin.animate]. */
    public fun animate(kind: String, block: MotionHooksBuilder.() -> Unit) {
        animate[kind] = mergeHooks(animate[kind], ownAnimate, kind, block)
    }

    /** Hooks for a [kind] this plugin owns; see [MorphPlugin.kinds]. */
    public fun kind(kind: String, block: MotionHooksBuilder.() -> Unit) {
        kinds[kind] = mergeHooks(kinds[kind], ownKinds, kind, block)
    }

    /** Decorations for [kind], or every kind; see [MorphPlugin.decorate]. */
    public fun decorate(kind: String = MorphKinds.ANY, block: DecorationHooksBuilder.() -> Unit) {
        decorate[kind] = mergeHooks(decorate[kind], ownDecorate, kind, block)
    }

    /** Run-level claim and motion hooks; see [MorphPlugin.runs]. */
    public fun runs(block: RunHooksBuilder.() -> Unit) {
        val builder = RunHooksBuilder(runsHooks)
        builder.block()
        ownRunPhases = ownRunPhases or builder.setPhases
        runsHooks = builder.build()
    }

    private fun mergeHooks(
        existing: MotionHooks?,
        own: HashMap<String, Int>,
        kind: String,
        block: MotionHooksBuilder.() -> Unit,
    ): MotionHooks {
        val builder = MotionHooksBuilder(existing)
        builder.block()
        own[kind] = (own[kind] ?: 0) or builder.setPhases
        return builder.build(builder.slot)
    }

    internal fun build(): MorphPlugin {
        val own = ownPrepare
        val b = base
        if (own != null && b != null) {
            return BuiltMorphPlugin(
                name = name,
                key = key,
                base = b,
                ease = ease,
                lingerFraction = lingerFraction,
                letters = letters,
                maxShift = maxShift,
                fold = fold,
                touchesFn = touchesFn,
                claimFn = claimFn,
                segmentFn = segmentFn,
                wholeFn = wholeFn,
                tokenFn = tokenFn,
                affinityFn = affinityFn,
                tweenFn = tweenFn,
                classify = classifier,
                kinds = readingState(kinds, ownKinds, StateHalf.Split),
                animate = readingState(animate, ownAnimate, StateHalf.Split),
                decorate = readingState(decorate, ownDecorate, StateHalf.Split),
                runs = readingRunState(runsHooks, ownRunPhases, StateHalf.Split),
                prepareFn = { ctx -> SplitState(b.prepare(ctx), own(ctx)) },
            )
        }
        if (b != null) {
            return BuiltMorphPlugin(
                name = name,
                key = key,
                base = b,
                ease = ease,
                lingerFraction = lingerFraction,
                letters = letters,
                maxShift = maxShift,
                fold = fold,
                touchesFn = touchesFn,
                claimFn = claimFn,
                segmentFn = segmentFn,
                wholeFn = wholeFn,
                tokenFn = tokenFn,
                affinityFn = affinityFn,
                tweenFn = tweenFn,
                classify = classifier,
                kinds = readingState(kinds, ownKinds, StateHalf.Inherited),
                animate = readingState(animate, ownAnimate, StateHalf.Inherited),
                decorate = readingState(decorate, ownDecorate, StateHalf.Inherited),
                runs = readingRunState(runsHooks, ownRunPhases, StateHalf.Inherited),
                prepareFn = { ctx -> b.prepare(ctx) },
            )
        }
        return BuiltMorphPlugin(
            name = name,
            key = key,
            base = null,
            ease = ease,
            lingerFraction = lingerFraction,
            letters = letters,
            maxShift = maxShift,
            fold = fold,
            touchesFn = touchesFn,
            claimFn = claimFn,
            segmentFn = segmentFn,
            wholeFn = wholeFn,
            tokenFn = tokenFn,
            affinityFn = affinityFn,
            tweenFn = tweenFn,
            classify = classifier,
            kinds = kinds.toMap(),
            animate = animate.toMap(),
            decorate = decorate.toMap(),
            runs = runsHooks,
            prepareFn = own,
        )
    }
}

/** A plugin's state when it has its own [MorphPluginBuilder.prepare] on top of a base plugin's. */
private class SplitState(val base: Any?, val own: Any?)

/** The base plugin's state within [state], or [state] itself when it was not split. */
private fun baseHalf(state: Any?): Any? = if (state is SplitState) state.base else state

/** The state a plugin's own hooks read within [state], or [state] itself when it was not split. */
private fun ownHalf(state: Any?): Any? = if (state is SplitState) state.own else state

/** How a builder's hooks read a plugin's state. */
private enum class StateHalf {
    /** The plugin prepares its own state on top of the base's: kept hooks read the base's, new ones its own. */
    Split,

    /** The plugin has no state of its own: kept hooks read the base's whole, new ones what its own hooks read. */
    Inherited,
}

private fun readingState(
    hooks: Map<String, MotionHooks>,
    own: Map<String, Int>,
    half: StateHalf,
): Map<String, MotionHooks> {
    val out = LinkedHashMap<String, MotionHooks>(hooks.size)
    for ((kind, h) in hooks) {
        val set = own[kind] ?: 0
        out[kind] = MotionHooks(
            reading(h.enter, fromBase = set and (1 shl MorphPhase.ENTER.ordinal) == 0, half),
            reading(h.persist, fromBase = set and (1 shl MorphPhase.PERSIST.ordinal) == 0, half),
            reading(h.exit, fromBase = set and (1 shl MorphPhase.EXIT.ordinal) == 0, half),
            h.slot,
        )
    }
    return out
}

private fun reading(hook: MotionHook?, fromBase: Boolean, half: StateHalf): MotionHook? {
    if (hook == null) return null
    if (fromBase && half == StateHalf.Inherited) return hook
    return if (fromBase) {
        { withState(baseHalf(state), hook) }
    } else {
        { withState(ownHalf(state), hook) }
    }
}

private fun readingRunState(runs: RunHooks?, own: Int, half: StateHalf): RunHooks? {
    if (runs == null) return null
    return RunHooks(
        claim = runs.claim,
        enter = readingRun(runs.enter, fromBase = own and (1 shl MorphPhase.ENTER.ordinal) == 0, half),
        exit = readingRun(runs.exit, fromBase = own and (1 shl MorphPhase.EXIT.ordinal) == 0, half),
    )
}

private fun readingRun(hook: RunMotionHook?, fromBase: Boolean, half: StateHalf): RunMotionHook? {
    if (hook == null) return null
    if (fromBase && half == StateHalf.Inherited) return hook
    return if (fromBase) {
        { withRunState(baseHalf(state), hook) }
    } else {
        { withRunState(ownHalf(state), hook) }
    }
}

/** Receiver of a kind's block in [MorphPluginBuilder]: sets that kind's hooks. */
public class MotionHooksBuilder internal constructor(existing: MotionHooks? = null) : DecorationHooksBuilder(existing) {
    /** See [MotionHooks.slot]. */
    public var slot: SlotInk? = existing?.slot
}

/** Decorations can add tracks, but cannot change the selected motion's window. */
@MorphDsl
public open class DecorationHooksBuilder internal constructor(existing: MotionHooks?) {
    private var enterHook: MotionHook? = existing?.enter
    private var persistHook: MotionHook? = existing?.persist
    private var exitHook: MotionHook? = existing?.exit

    /** The phases set here, a bit per [MorphPhase] ordinal. */
    internal var setPhases: Int = 0
        private set

    /** See [MotionHooks.enter]. */
    public fun enter(block: MotionHook) { enterHook = block; setPhases = setPhases or (1 shl MorphPhase.ENTER.ordinal) }

    /** See [MotionHooks.persist]. */
    public fun persist(block: MotionHook) { persistHook = block; setPhases = setPhases or (1 shl MorphPhase.PERSIST.ordinal) }

    /** See [MotionHooks.exit]. */
    public fun exit(block: MotionHook) { exitHook = block; setPhases = setPhases or (1 shl MorphPhase.EXIT.ordinal) }

    internal fun build(slot: SlotInk?): MotionHooks = MotionHooks(enterHook, persistHook, exitHook, slot)
}

/** Receiver of [MorphPluginBuilder.runs]: sets run-level claim and enter/exit hooks. */
@MorphDsl
public class RunHooksBuilder internal constructor(existing: RunHooks? = null) {
    private var claimFn: ((List<MorphSegment>, MorphPhase) -> Boolean)? = existing?.claim
    private var enterHook: RunMotionHook? = existing?.enter
    private var exitHook: RunMotionHook? = existing?.exit

    internal var setPhases: Int = 0
        private set

    /** See [RunHooks.claim]. */
    public fun claim(block: (run: List<MorphSegment>, phase: MorphPhase) -> Boolean) {
        claimFn = block
    }

    /** See [RunHooks.enter]. Pass null to hand claimed entering runs back to per-segment hooks. */
    public fun enter(block: RunMotionHook?) {
        enterHook = block
        setPhases = setPhases or (1 shl MorphPhase.ENTER.ordinal)
    }

    /** See [RunHooks.exit]. Pass null to hand claimed leaving runs back to per-segment hooks. */
    public fun exit(block: RunMotionHook?) {
        exitHook = block
        setPhases = setPhases or (1 shl MorphPhase.EXIT.ordinal)
    }

    internal fun build(): RunHooks? {
        val c = claimFn ?: return null
        return RunHooks(c, enterHook, exitHook)
    }
}

@OptIn(InternalTorphApi::class)
private class BuiltMorphPlugin(
    override val name: String,
    /** With a key, equal to a plugin built with the same name, base and an equal key; else only to itself. */
    private val key: Any?,
    private val base: MorphPlugin?,
    override val ease: MorphEase?,
    override val lingerFraction: Float,
    override val letters: Boolean,
    override val maxShift: Int?,
    override val fold: ((String) -> String)?,
    private val touchesFn: ((String) -> Boolean?)?,
    private val claimFn: ((String, ClaimContext) -> Boolean)?,
    private val segmentFn: ((String, SegmentContext) -> List<MorphSegment>?)?,
    private val wholeFn: ((String, WholeContext) -> List<MorphSegment>?)?,
    private val tokenFn: ((String) -> String?)?,
    private val affinityFn: ((String, String) -> Double?)?,
    private val tweenFn: ((String, String, TweenContext) -> List<TweenFrame>?)?,
    override val classify: ((MorphSegment) -> String?)?,
    override val kinds: Map<String, MotionHooks>,
    override val animate: Map<String, MotionHooks>,
    override val decorate: Map<String, MotionHooks>,
    override val runs: RunHooks?,
    private val prepareFn: ((MorphPrepareContext) -> Any?)?,
) : MorphPlugin {
    override val groupedDigits: Boolean get() = base?.groupedDigits == true

    override fun touches(value: String): Boolean? = when {
        touchesFn != null -> touchesFn.invoke(value)
        claimFn != null -> null
        else -> base?.touches(value)
    }

    override fun claim(word: String, context: ClaimContext): Boolean =
        if (claimFn != null) claimFn.invoke(word, context) else base?.claim(word, context) ?: false

    override fun segment(word: String, context: SegmentContext): List<MorphSegment>? =
        if (segmentFn != null) segmentFn.invoke(word, context) else base?.segment(word, context)

    override fun whole(value: String, context: WholeContext): List<MorphSegment>? =
        if (wholeFn != null) wholeFn.invoke(value, context) else base?.whole(value, context)

    override fun token(word: String): String? =
        if (tokenFn != null) tokenFn.invoke(word) else base?.token(word)

    override fun affinity(from: String, to: String): Double? =
        if (affinityFn != null) affinityFn.invoke(from, to) else base?.affinity(from, to)

    override fun tween(from: String, to: String, context: TweenContext): List<TweenFrame>? =
        if (tweenFn != null) tweenFn.invoke(from, to, context) else base?.tween(from, to, context)

    override fun prepare(context: MorphPrepareContext): Any? = prepareFn?.invoke(context)

    override fun equals(other: Any?): Boolean = when {
        this === other -> true
        key == null || other !is BuiltMorphPlugin -> false
        else -> name == other.name && key == other.key && base == other.base
    }

    override fun hashCode(): Int =
        if (key == null) super.hashCode() else (31 * name.hashCode() + key.hashCode()) * 31 + base.hashCode()

    override fun toString(): String = "MorphPlugin($name)"
}
