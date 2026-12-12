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
 * plugins in `torph-plugins` delegate to `classic()`. They change without notice.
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
    /** The morph's duration. Under a [MorphEase.Spring], how long torph says the spring takes to settle. */
    public val duration: Duration,
    /** The morph's ease, after a plugin's own [MorphPlugin.ease] was applied. */
    public val ease: MorphEase,
)

/** A motion hook: declares tracks for one segment on its [MotionTrackScope]. */
public typealias MotionHook = MotionTrackScope.() -> Unit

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
 * A plugin: how segments move, as in upstream torph 0.2. Pass a list to `TextMorph(plugins = ...)`.
 *
 * For each segment, the first plugin in list order with a hook for the segment's kind and side moves
 * it: its [animate] hook, or its [kinds] hook when it owns that kind (the last plugin listing a kind
 * in [kinds] owns it). See [kinds] for the wheel exception.
 * A hook that calls [MotionTrackScope.pass] defers to the next plugin. With no
 * hook left, an arriving segment appears, a staying one slides, and a leaving one disappears. Then
 * every plugin's [decorate] hooks for the kind, and for [MorphKinds.ANY], run alongside.
 *
 * A leaving segment no plugin handles disappears at once, before any decoration runs: `listOf(scale())`
 * scales arriving text but not leaving text.
 *
 * Hooks declare property tracks and the engine runs them, so a later morph picks each one up from
 * where it is. Hooks run synchronously during layout, on the main thread. Line breaks never reach a
 * hook: the engine fades them itself. A delay is capped at 10 seconds.
 *
 * The plugins `classic()`, `fade()`, `numbers()` and `scale()` compare equal when their options are,
 * so a list built on every recomposition does not restart a morph. A plugin made with [morphPlugin]
 * is equal only to itself unless it has a `key`: remember it, build it once outside composition, or
 * give it a key. Treat a plugin list and a plugin's hook maps as immutable: to change them, pass a new
 * list, as the engine reads them again only when the list changes.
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

    /**
     * Pure classifier. The first non-null kind wins and is reused throughout the morph. This does
     * not change matching. A kind without hooks appears on enter, slides on persist and disappears on exit.
     */
    public val classify: ((Segment) -> String?)? get() = null

    /**
     * Hooks for kinds this plugin owns. Between non-wheel digit owners the last wins. When a
     * wheel competes with sliding figures, the first figure plugin decides digits and affixes.
     * A winning wheel routes symbols to `"wheel-affix"`, so [MorphKinds.SYMBOL] hooks and
     * decorations do not apply to them.
     */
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
     * `odometer()` pairs digits.
     */
    @InternalTorphApi
    public fun pairedEntries(state: Any?): Map<Long, Long> = emptyMap()

    /**
     * Whether this plugin reads the segments' pre-morph state in this morph: by default, whenever it
     * pairs anything, as an interrupted roll continues from the strip on screen. Engine internals.
     */
    @InternalTorphApi
    public fun needsSnapshots(state: Any?): Boolean = pairedEntries(state).isNotEmpty()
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
     * `to(offsetX = delta.x)` keeps the segment with it. Upstream's `delta` plus `from`.
     */
    public val delta: Offset

    /** A staying segment's text before the morph; null on enter and exit. */
    public val was: String?

    /**
     * The segment's place in reading order among the segments on its side that run hooks: arriving,
     * staying and moved, or leaving. Digits that roll into a paired strip are not counted. A leaving
     * segment not yet visible, such as a letter still waiting to arrive when a morph is interrupted, is
     * not counted either: its hooks see index -1. An arriving segment's enter hook runs once, with its
     * final index. One exception: a digit hook that hands its digit to `odometer()`, by [pass] or by
     * running the built-in digit hook itself, which then rolls it into a paired strip, has read an
     * index and counts that still include that digit and the one it rolls from. Hooks that run after
     * it see corrected values.
     */
    public val index: Int

    /** How many segments arrive, counted as for [index]. */
    public val arriving: Int

    /** How many segments leave, counted as for [index]. */
    public val leaving: Int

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

/** The frames of [MotionTrackScope.keyframes]. Valid only while its block runs; implemented only by the engine. */
@SubclassOptInRequired(InternalTorphApi::class)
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
        moverX: Float = Float.NaN,
        moverY: Float = Float.NaN,
    )
}

/**
 * Builds a plugin. With [extends], it starts from that plugin's hooks, ease, letters and state, and
 * each hook set here replaces only the one it names: upstream's `{ ...classic(), ... }`.
 *
 * With a [key], plugins built with the same [name], an equal [extends] and an equal key compare equal,
 * as upstream's `key` tells its plugins apart, so a list built on every recomposition does not restart
 * a morph. Make the key cover every option the hooks read. Without one, a plugin is equal only to
 * itself.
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
    key: Any? = null,
    block: MorphPluginBuilder.() -> Unit,
): MorphPlugin {
    val builder = MorphPluginBuilder(name, extends, key)
    builder.block()
    return builder.build()
}

/** Receiver of [morphPlugin]. */
@OptIn(InternalTorphApi::class)
public class MorphPluginBuilder internal constructor(
    private val name: String,
    private val base: MorphPlugin?,
    private val key: Any?,
) {
    /** See [MorphPlugin.ease]. */
    public var ease: MorphEase? = base?.ease

    /** See [MorphPlugin.letters]. */
    public var letters: Boolean = base?.letters ?: false

    private val baseClassifier = base?.classify
    private var classifier = baseClassifier

    /** Return null to defer to the base's classifier, then to the next plugin. */
    public fun classify(block: (Segment) -> String?) {
        val inherited = baseClassifier
        classifier = if (inherited == null) block else { segment -> block(segment) ?: inherited(segment) }
    }

    /** This plugin's own [prepare], when set. */
    private var ownPrepare: ((MorphPrepareContext) -> Any?)? = null
    // The base's maps, read once: a getter may build new hooks on every read.
    private val kinds = LinkedHashMap<String, MotionHooks>().apply { base?.kinds?.let(::putAll) }
    private val animate = LinkedHashMap<String, MotionHooks>().apply { base?.animate?.let(::putAll) }
    private val decorate = LinkedHashMap<String, MotionHooks>().apply { base?.decorate?.let(::putAll) }

    /** Per table and kind, the phases this builder set itself (bits by [MorphPhase] ordinal); the rest are the base's. */
    private val ownKinds = HashMap<String, Int>()
    private val ownAnimate = HashMap<String, Int>()
    private val ownDecorate = HashMap<String, Int>()

    /**
     * See [MorphPlugin.prepare]. Hooks set here read the result as their state. With `extends`, the
     * hooks kept from the base plugin still read the base's own state, so `odometer()`'s digits still
     * roll.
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
            // Both states, each hook reading its own half: the base's hooks the base's.
            return BuiltMorphPlugin(
                name = name,
                key = key,
                base = b,
                ease = ease,
                letters = letters,
                classify = classifier,
                kinds = readingState(kinds, ownKinds, StateHalf.Split),
                animate = readingState(animate, ownAnimate, StateHalf.Split),
                decorate = readingState(decorate, ownDecorate, StateHalf.Split),
                prepareFn = { ctx -> SplitState(b.prepare(ctx), own(ctx)) },
                pairedFn = { s -> rollPairs(b.pairedEntries(baseHalf(s)), ownHalf(s)) },
                // Its own state may be a built-in plugin's, read by that plugin's hooks it calls.
                snapshotsFn = AlwaysSnapshots,
            )
        }
        if (b != null) {
            // The base's state, whole: its own hooks read it as they always have, and this plugin's new
            // hooks read what the base's own hooks do, as upstream's spread hands them the base's `read`.
            return BuiltMorphPlugin(
                name = name,
                key = key,
                base = b,
                ease = ease,
                letters = letters,
                classify = classifier,
                kinds = readingState(kinds, ownKinds, StateHalf.Inherited),
                animate = readingState(animate, ownAnimate, StateHalf.Inherited),
                decorate = readingState(decorate, ownDecorate, StateHalf.Inherited),
                prepareFn = { ctx -> b.prepare(ctx) },
                pairedFn = { s -> rollPairs(b.pairedEntries(s), s) },
                // Its new hooks may hand an inherited odometer() roll state to odometer()'s digit hooks,
                // which read snapshots even when the base asks for none.
                snapshotsFn = { s -> b.needsSnapshots(s) || NumbersPlugin.needsSnapshots(s) },
            )
        }
        return BuiltMorphPlugin(
            name = name,
            key = key,
            base = null,
            ease = ease,
            letters = letters,
            classify = classifier,
            kinds = kinds.toMap(),
            animate = animate.toMap(),
            decorate = decorate.toMap(),
            prepareFn = own,
            pairedFn = NumbersPlugin::pairedEntries,
            // As above: its own state may be a built-in plugin's.
            snapshotsFn = if (own != null) AlwaysSnapshots else null,
        )
    }
}

private fun rollPairs(base: Map<Long, Long>, state: Any?): Map<Long, Long> {
    val own = NumbersPlugin.pairedEntries(state)
    return if (own.isEmpty() || own === base) base else if (base.isEmpty()) own else base + own
}

private val AlwaysSnapshots: (Any?) -> Boolean = { true }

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

/**
 * [hooks] wrapped so each reads its part of the plugin's state. A phase not in [own], the phases the
 * builder set itself, is kept from the base and reads the base's.
 */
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
    // A kept hook of a plugin without state of its own reads the base's state as given.
    if (fromBase && half == StateHalf.Inherited) return hook
    val wrapped: MotionHook = if (fromBase) {
        { withState(baseHalf(state), hook) }
    } else {
        { withState(ownHalf(state), hook) }
    }
    // A wrapped strip hook is still one, so the pairing step still probes it.
    return if (hook is StripHook) StripHook(wrapped) else wrapped
}

/** Receiver of a kind's block in [MorphPluginBuilder]: sets that kind's hooks. */
public class MotionHooksBuilder internal constructor(existing: MotionHooks? = null) : DecorationHooksBuilder(existing) {
    /** See [MotionHooks.slot]. */
    public var slot: SlotInk? = existing?.slot
}

/** Decorations can add tracks, but cannot change the selected motion's window. */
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

/** Kotlin delegation to MorphPlugin alone cannot carry this internal capability. */
internal val MorphPlugin.isWheel: Boolean get() = this is OdometerPlugin || this is BuiltMorphPlugin && wheel

@OptIn(InternalTorphApi::class)
private class BuiltMorphPlugin(
    override val name: String,
    /** With a key, equal to a plugin built with the same name, base and an equal key; else only to itself. */
    private val key: Any?,
    private val base: MorphPlugin?,
    override val ease: MorphEase?,
    override val letters: Boolean,
    override val classify: ((Segment) -> String?)?,
    override val kinds: Map<String, MotionHooks>,
    override val animate: Map<String, MotionHooks>,
    override val decorate: Map<String, MotionHooks>,
    private val prepareFn: ((MorphPrepareContext) -> Any?)?,
    private val pairedFn: ((Any?) -> Map<Long, Long>)?,
    /**
     * Always true with its own prepare, whose state may be a built-in plugin's that the plugin's
     * hooks hand to that plugin's; else the base's answer, or an odometer() roll state's that needs
     * them, or none without a base, as public hooks cannot read snapshots otherwise.
     */
    private val snapshotsFn: ((Any?) -> Boolean)?,
) : MorphPlugin {
    val wheel = base?.isWheel == true
    override fun prepare(context: MorphPrepareContext): Any? = prepareFn?.invoke(context)
    override fun pairedEntries(state: Any?): Map<Long, Long> = pairedFn?.invoke(state) ?: emptyMap()
    override fun needsSnapshots(state: Any?): Boolean = snapshotsFn?.invoke(state) ?: false

    override fun equals(other: Any?): Boolean = when {
        this === other -> true
        key == null || other !is BuiltMorphPlugin -> false
        else -> name == other.name && key == other.key && base == other.base
    }

    override fun hashCode(): Int =
        if (key == null) System.identityHashCode(this) else (31 * name.hashCode() + key.hashCode()) * 31 + base.hashCode()

    override fun toString(): String = "MorphPlugin($name)"
}
