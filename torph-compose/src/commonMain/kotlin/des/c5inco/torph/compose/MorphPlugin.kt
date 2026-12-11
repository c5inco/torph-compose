package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.TextUnit
import des.c5inco.torph.core.DiffResult
import des.c5inco.torph.core.Segment
import kotlin.time.Duration

/**
 * Marks engine internals that are public only so a plugin can delegate to another plugin, as the
 * plugins in `torph-plugins` delegate to `classic()`. They change without notice: digit pairing
 * becomes slots in a later version.
 */
@RequiresOptIn(
    message = "Engine internals, public only so a plugin can delegate to another one. They change without notice.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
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
 * The segment kinds the engine emits, as keys for a plugin's hook maps. Kinds are plain strings, as
 * in upstream torph.
 */
public object MorphKinds {
    /** Plain text: a word, a letter, or the space between words. */
    public const val TEXT: String = "text"

    /** One digit of a number, matched by place value. */
    public const val DIGIT: String = "digit"

    /** A sign, separator or currency symbol attached to a number. */
    public const val SYMBOL: String = "symbol"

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
    internal val diff: DiffResult,
    /** The morph's duration. */
    public val duration: Duration,
    /** The morph's ease, after a plugin's own [MorphPlugin.ease] was applied. */
    public val ease: MorphEase,
)

/** A motion hook: declares tracks for one segment on its [MotionTrackScope]. */
public typealias MotionHook = MotionTrackScope.() -> Unit

/** The hooks a plugin has for one kind, one per side of the morph. A null hook is no hook. */
public class MotionHooks(
    /** Runs for an arriving segment. */
    public val enter: MotionHook? = null,
    /** Runs for a staying segment that moved or changed its text. */
    public val persist: MotionHook? = null,
    /** Runs for a leaving segment. */
    public val exit: MotionHook? = null,
) {
    internal fun forPhase(phase: MorphPhase): MotionHook? = when (phase) {
        MorphPhase.ENTER -> enter
        MorphPhase.PERSIST -> persist
        MorphPhase.EXIT -> exit
    }
}

/**
 * A plugin: how segments move, as in upstream torph 0.2. Pass a list to `TextMorph(plugins = ...)`.
 *
 * For each segment, the first plugin in list order with a hook for the segment's kind and side moves
 * it: its [animate] hook, or its [kinds] hook when it owns that kind (the last plugin listing a kind
 * in [kinds] owns it). A hook that calls [MotionTrackScope.pass] defers to the next plugin. With no
 * hook left, an arriving segment appears, a staying one slides, and a leaving one disappears. Then
 * every plugin's [decorate] hooks for the kind, and for [MorphKinds.ANY], run alongside.
 *
 * Hooks declare property tracks and the engine runs them, so a later morph picks each one up from
 * where it is. Line breaks never reach a hook: the engine fades them itself.
 *
 * The plugins `classic()`, `fade()`, `numbers()` and `scale()` compare equal when their options are,
 * so a list built on every recomposition does not restart a morph. A plugin made with [morphPlugin]
 * is equal only to itself: remember it, or build it once outside composition.
 */
public interface MorphPlugin {
    /** A name for messages and debugging. */
    public val name: String

    /** The morph's ease when the caller sets none: the first plugin in the list with one wins. */
    public val ease: MorphEase? get() = null

    /**
     * Draws plain text a segment per letter rather than per word, so every letter moves on its own.
     * Applies when `segmentation` is [des.c5inco.torph.core.Segmentation.AUTO]. A word in a script
     * that shapes letters together (Arabic, Indic scripts, Thai and others) still stays whole.
     */
    public val letters: Boolean get() = false

    /** Hooks for kinds this plugin owns, such as [MorphKinds.DIGIT]. */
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

    /** Runs once per morph before any hook; hooks read the result as [MotionTrackScope.state]. */
    public fun prepare(context: MorphPrepareContext): Any? = null

    /**
     * Entering segment id to the exiting segment id this plugin rolls into one strip, as
     * `numbers()` pairs digits. Engine internals: slots replace it.
     */
    @InternalTorphApi
    public fun pairedEntries(state: Any?): Map<Long, Long> = emptyMap()

    /** Whether this plugin reads the segments' pre-morph state in this morph. Engine internals. */
    @InternalTorphApi
    public fun needsSnapshots(state: Any?): Boolean = false
}

/**
 * What a hook sees and declares, for one segment. Valid only while its hook runs: declaring a track
 * after the hook returned throws, and the read-only values then describe another segment.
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
public interface MotionTrackScope {
    /** Which side of the morph this segment is on. */
    public val phase: MorphPhase

    /** The segment. On exit, as it was. */
    public val segment: Segment

    /** The segment's kind, such as [MorphKinds.TEXT]. */
    public val kind: String

    /** Where the segment rests after the morph (top left). On exit, where it is now. */
    public val target: Offset

    /** The segment's cell: its horizontal extent and its line's height. */
    public val cell: Rect

    /** Where the segment is on screen now. An arriving segment is at [target]. */
    public val currentPosition: Offset

    /**
     * How far the segment should travel with the text around it. On enter, how far the nearest
     * staying neighbour (before it, else after it) moved, its old resting place minus its new one, so
     * `from(offsetX = delta.x)` starts the segment where the neighbour was. On persist,
     * `currentPosition - target`, including what an interrupted morph left running. On exit, how far
     * the nearest staying neighbour (after it, else before it) moves, new resting place minus old, so
     * `to(offsetX = delta.x)` keeps the segment with it. Upstream's `delta` plus `from`.
     */
    public val delta: Offset

    /** A staying segment's text before the morph; null on enter and exit. */
    public val was: String?

    /**
     * The segment's place in reading order among the segments on its side that run hooks: arriving,
     * staying and moved, or leaving. Digits that roll into a paired strip are not counted, and their
     * enter hooks run first, with index -1.
     */
    public val index: Int

    /** How many segments arrive, counted as for [index]. */
    public val arriving: Int

    /** How many segments leave, counted as for [index]. */
    public val leaving: Int

    /** The morph's duration. */
    public val duration: Duration

    /** The morph's ease. */
    public val ease: MorphEase

    /** This plugin's [MorphPlugin.prepare] result for this morph. */
    public val state: Any?

    /** The text's font size in pixels: one em. */
    public val em: Float

    /** This length in pixels: an em length is relative to [em], an sp length to the screen's density. */
    public fun TextUnit.toPx(): Float

    /** Delay for this hook's tracks that set none. */
    public var delay: Duration

    /** Ease for this hook's tracks that set none; null uses the morph's [ease]. */
    public var trackEase: MorphEase?

    /** Duration for this hook's tracks that set none; null uses the morph's [duration]. */
    public var trackDuration: Duration?

    /** Clip the segment to its cell, softened by `TextMorph(clip = ...)`, as rolling digits are. */
    public var clip: Boolean

    /** The pivot for scale and rotation, as a fraction of the segment's box. Defaults to its centre. */
    public var origin: TransformOrigin

    /**
     * A delay that staggers segments in reading order, as upstream plugins do:
     * `index * min(step, cap / (count - 1)) * duration`, with `count` the segments on this side.
     */
    public fun stagger(step: Float, cap: Float = 1f / 3f): Duration

    /**
     * Where properties start on enter and persist, before they move to rest. Unset (NaN) properties
     * are not declared. [rotation] is in degrees; [caret] is how visible a text-coloured bar 0.06 em
     * wide against the segment's right edge is, from 0 to 1. [delay], [ease] and [duration] override
     * the hook's.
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
        delay: Duration? = null,
        ease: MorphEase? = null,
        duration: Duration? = null,
    )

    /** Where properties end on exit. The parameters are as for [from]. */
    public fun to(
        offsetX: Float = Float.NaN,
        offsetY: Float = Float.NaN,
        alpha: Float = Float.NaN,
        scale: Float = Float.NaN,
        scaleX: Float = Float.NaN,
        scaleY: Float = Float.NaN,
        rotation: Float = Float.NaN,
        caret: Float = Float.NaN,
        delay: Duration? = null,
        ease: MorphEase? = null,
        duration: Duration? = null,
    )

    /**
     * Properties through several values, like CSS keyframes: [ease] runs over the whole animation and
     * values interpolate linearly between frames. A property with no frame at 0 starts where it is;
     * one with no frame at 1 ends at rest. On enter, the first frame holds during the delay; on persist
     * and exit, a property still moving starts from where it is, and an idle one jumps to its first
     * frame when the delay ends.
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

/** The frames of [MotionTrackScope.keyframes]. */
public interface MorphKeyframes {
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
    )
}

/**
 * Builds a plugin. With [extends], it starts from that plugin's hooks, ease, letters and state, and
 * each hook set here replaces only the one it names: upstream's `{ ...classic(), ... }`.
 *
 * ```
 * val pop = morphPlugin("pop", extends = classic()) {
 *     text {
 *         enter { from(alpha = 0f, scale = 0f) }
 *         exit { to(alpha = 0f, scale = 0f); delay = stagger(0.04f) }
 *     }
 * }
 * ```
 */
public fun morphPlugin(
    name: String,
    extends: MorphPlugin? = null,
    block: MorphPluginBuilder.() -> Unit,
): MorphPlugin {
    val builder = MorphPluginBuilder(name, extends)
    builder.block()
    return builder.build()
}

/** Receiver of [morphPlugin]. */
@OptIn(InternalTorphApi::class)
public class MorphPluginBuilder internal constructor(
    private val name: String,
    private val base: MorphPlugin?,
) {
    /** See [MorphPlugin.ease]. */
    public var ease: MorphEase? = base?.ease

    /** See [MorphPlugin.letters]. */
    public var letters: Boolean = base?.letters ?: false

    private var prepareFn: ((MorphPrepareContext) -> Any?)? = base?.let { b -> { ctx -> b.prepare(ctx) } }
    private var pairedFn: ((Any?) -> Map<Long, Long>)? = base?.let { b -> { s -> b.pairedEntries(s) } }
    private val kinds = LinkedHashMap<String, MotionHooks>().apply { base?.kinds?.let(::putAll) }
    private val animate = LinkedHashMap<String, MotionHooks>().apply { base?.animate?.let(::putAll) }
    private val decorate = LinkedHashMap<String, MotionHooks>().apply { base?.decorate?.let(::putAll) }

    /** Set once this builder adds hooks or state of its own, which may read snapshots. */
    private var customized = false

    /** See [MorphPlugin.prepare]. Replaces the base plugin's state. */
    public fun prepare(block: (MorphPrepareContext) -> Any?) {
        prepareFn = block
        pairedFn = null
        customized = true
    }

    /** Hooks for plain text: `animate(MorphKinds.TEXT)`. */
    public fun text(block: MotionHooksBuilder.() -> Unit): Unit = animate(MorphKinds.TEXT, block)

    /** Hooks for [kind] without owning it; see [MorphPlugin.animate]. */
    public fun animate(kind: String, block: MotionHooksBuilder.() -> Unit) {
        animate[kind] = mergeHooks(animate[kind], block)
    }

    /** Hooks for a [kind] this plugin owns; see [MorphPlugin.kinds]. */
    public fun kind(kind: String, block: MotionHooksBuilder.() -> Unit) {
        kinds[kind] = mergeHooks(kinds[kind], block)
    }

    /** Decorations for [kind], or every kind; see [MorphPlugin.decorate]. */
    public fun decorate(kind: String = MorphKinds.ANY, block: MotionHooksBuilder.() -> Unit) {
        decorate[kind] = mergeHooks(decorate[kind], block)
    }

    private fun mergeHooks(existing: MotionHooks?, block: MotionHooksBuilder.() -> Unit): MotionHooks {
        customized = true
        val builder = MotionHooksBuilder(existing)
        builder.block()
        return builder.build()
    }

    internal fun build(): MorphPlugin = BuiltMorphPlugin(
        name = name,
        ease = ease,
        letters = letters,
        kinds = kinds.toMap(),
        animate = animate.toMap(),
        decorate = decorate.toMap(),
        prepareFn = prepareFn,
        pairedFn = pairedFn,
        snapshotsFn = if (customized) null else base?.let { b -> { s -> b.needsSnapshots(s) } },
    )
}

/** Receiver of a kind's block in [MorphPluginBuilder]: sets that kind's hooks. */
public class MotionHooksBuilder internal constructor(existing: MotionHooks? = null) {
    private var enterHook: MotionHook? = existing?.enter
    private var persistHook: MotionHook? = existing?.persist
    private var exitHook: MotionHook? = existing?.exit

    /** See [MotionHooks.enter]. */
    public fun enter(block: MotionHook) { enterHook = block }

    /** See [MotionHooks.persist]. */
    public fun persist(block: MotionHook) { persistHook = block }

    /** See [MotionHooks.exit]. */
    public fun exit(block: MotionHook) { exitHook = block }

    internal fun build(): MotionHooks = MotionHooks(enterHook, persistHook, exitHook)
}

@OptIn(InternalTorphApi::class)
private class BuiltMorphPlugin(
    override val name: String,
    override val ease: MorphEase?,
    override val letters: Boolean,
    override val kinds: Map<String, MotionHooks>,
    override val animate: Map<String, MotionHooks>,
    override val decorate: Map<String, MotionHooks>,
    private val prepareFn: ((MorphPrepareContext) -> Any?)?,
    private val pairedFn: ((Any?) -> Map<Long, Long>)?,
    /** The base's answer while the builder added nothing of its own; null means always capture. */
    private val snapshotsFn: ((Any?) -> Boolean)?,
) : MorphPlugin {
    override fun prepare(context: MorphPrepareContext): Any? = prepareFn?.invoke(context)
    override fun pairedEntries(state: Any?): Map<Long, Long> = pairedFn?.invoke(state) ?: emptyMap()
    override fun needsSnapshots(state: Any?): Boolean = snapshotsFn?.invoke(state) ?: true
}
