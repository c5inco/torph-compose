package des.c5inco.torph.compose

import des.c5inco.torph.core.Segment
import des.c5inco.torph.core.SegmentKind

/**
 * Built-in fade plugin: entering segments fade from 0 to 1; exiting segments fade to 0.
 *
 * Covers plain text, numeric symbols, and any digit that passes through (e.g. non-rolling digits
 * when a number is unpaired, or all digits when [NumbersPlugin] is disabled).
 */
internal data object FadePlugin : MorphPlugin {
    override val name: String = "fade"

    override fun needsSnapshots(state: Any?): Boolean = false

    private val hooks = MotionHooks(
        enter = { from(alpha = 0f) },
        exit = { to(alpha = 0f) },
    )

    override val animate: Map<String, MotionHooks> = mapOf(
        MorphKinds.TEXT to hooks,
        MorphKinds.SYMBOL to hooks,
        MorphKinds.DIGIT to hooks,
    )
}

/**
 * Built-in scale decoration: scales arriving and leaving segments between [from] and 1 alongside
 * whichever hook moves them.
 *
 * In Phase 1, [LegacyWithNumbers] and [LegacyWithoutNumbers] preserve torph-compose's 0.5x scale
 * behavior when `numbers` is on or off (including when `numbers` is turned off in the same update
 * that removes a previously rolled digit).
 */
internal data class ScalePlugin(
    val from: Float = 0.95f,
    internal val legacyKinds: Boolean = false,
    internal val skipRollingDigits: Boolean = false,
) : MorphPlugin {
    override val name: String = "scale"

    override fun needsSnapshots(state: Any?): Boolean = false

    private val hooks = MotionHooks(
        enter = { if (from != 1f) from(scale = from) else pass() },
        exit = { if (from != 1f) to(scale = from) else pass() },
    )

    private val nonRollingDigitHooks = MotionHooks(
        enter = { if (from != 1f && segment.roll == 0) from(scale = from) else pass() },
        exit = { if (from != 1f && segment.roll == 0) to(scale = from) else pass() },
    )

    override val decorate: Map<String, MotionHooks> = if (legacyKinds) {
        mapOf(
            MorphKinds.TEXT to hooks,
            MorphKinds.SYMBOL to hooks,
            MorphKinds.DIGIT to if (skipRollingDigits) nonRollingDigitHooks else hooks,
        )
    } else {
        mapOf(MorphKinds.TEXT to hooks)
    }

    companion object {
        val LegacyWithNumbers: ScalePlugin = ScalePlugin(from = 0.5f, legacyKinds = true, skipRollingDigits = true)
        val LegacyWithoutNumbers: ScalePlugin = ScalePlugin(from = 0.5f, legacyKinds = true, skipRollingDigits = false)
    }
}

/**
 * Built-in digit roll plugin: pairs exiting and entering digits at the same `(group, place)` into
 * an odometer strip (continuing seamlessly when interrupted mid-roll), and slides unpaired rolling
 * digits vertically inside their cell clip. Non-rolling digits (`roll == 0`) explicitly [pass].
 *
 * Exiting digits paired with an entering strip are discarded by the engine only when the winning
 * `enter` plan actually installs that [StripTrack], so overriding `digit` enter never orphans a
 * silently discarded exit and overriding `digit` exit never duplicates a running strip.
 */
internal data object NumbersPlugin : MorphPlugin {
    override val name: String = "numbers"

    override fun prepare(context: MorphPrepareContext): Any {
        var rollExits: HashMap<Long, Segment>? = null
        for (old in context.diff.exit) {
            if (old.kind != SegmentKind.DIGIT || old.roll == 0) continue
            val group = old.group ?: continue
            val place = old.place ?: continue
            val map = rollExits ?: HashMap<Long, Segment>().also { rollExits = it }
            map[rollKey(group, place)] = old
        }
        val exits = rollExits ?: return NumbersMorphState.Empty
        var enterPairs: HashMap<Long, Segment>? = null
        var pairedIds: HashMap<Long, Long>? = null
        for (new in context.diff.enter) {
            if (new.kind != SegmentKind.DIGIT || new.roll == 0) continue
            val group = new.group ?: continue
            val place = new.place ?: continue
            val from = exits[rollKey(group, place)] ?: continue
            (enterPairs ?: HashMap<Long, Segment>().also { enterPairs = it })[new.id] = from
            (pairedIds ?: HashMap<Long, Long>().also { pairedIds = it })[new.id] = from.id
        }
        return if (enterPairs == null) {
            NumbersMorphState.Empty
        } else {
            NumbersMorphState(enterPairs, pairedIds!!)
        }
    }

    override fun pairedEntries(state: Any?): Map<Long, Long> =
        (state as? NumbersMorphState)?.pairedIds ?: emptyMap()

    override fun needsSnapshots(state: Any?): Boolean =
        (state as? NumbersMorphState)?.enterPairs?.isNotEmpty() == true

    override val kinds: Map<String, MotionHooks> = mapOf(
        MorphKinds.DIGIT to MotionHooks(
            enter = {
                val roll = segment.roll
                if (roll == 0) {
                    pass()
                } else {
                    val morphState = state as? NumbersMorphState ?: NumbersMorphState.Empty
                    val from = morphState.enterPairs[segment.id]
                    if (from != null) {
                        val previous = snapshot(from.id)
                        val activeStrip = previous?.activeStrip
                        if (previous != null && activeStrip != null && activeStrip.direction == roll) {
                            // Mid-roll interruption in the same direction: start from the digit
                            // currently on screen at its exact previous coordinates, keeping
                            // fractional progress and velocity.
                            strip(
                                glyphs = digitSequence(activeStrip.currentGlyph, segment.text, roll),
                                direction = roll,
                                fromProgress = activeStrip.fraction,
                                initialVelocity = activeStrip.velocity,
                                fromX = previous.x,
                                fromY = previous.y,
                                claimedExitId = from.id,
                            )
                        } else {
                            strip(
                                glyphs = digitSequence(from.text, segment.text, roll),
                                direction = roll,
                                claimedExitId = from.id,
                            )
                        }
                    } else {
                        from(offsetY = roll * cell.height)
                        clip = true
                    }
                }
            },
            exit = {
                val roll = segment.roll
                if (roll == 0) {
                    pass()
                } else {
                    to(offsetY = -roll * cell.height)
                    clip = true
                }
            },
        ),
    )

    private class NumbersMorphState(
        val enterPairs: Map<Long, Segment>,
        val pairedIds: Map<Long, Long>,
    ) {
        companion object {
            val Empty = NumbersMorphState(emptyMap(), emptyMap())
        }
    }

    private fun rollKey(group: Int, place: Int): Long =
        (group.toLong() shl 32) or (place.toLong() and 0xFFFFFFFFL)

    /** Every digit from [from] to [to] moving in [roll] direction (wrapping 9 -> 0), in [to]'s script. */
    internal fun digitSequence(from: String, to: String, roll: Int): List<String> {
        val a = Character.getNumericValue(from[0]).coerceIn(0, 9)
        val b = Character.getNumericValue(to[0]).coerceIn(0, 9)
        val zero = to[0] - b
        val steps = if (roll > 0) (b - a + 10) % 10 else (a - b + 10) % 10
        val out = ArrayList<String>(steps + 1)
        for (k in 0..steps) {
            val d = if (roll > 0) (a + k) % 10 else (a - k + 10) % 10
            out.add((zero + d).toString())
        }
        return out
    }
}

// Cached immutable lists for the four (numbers, scale) combinations so default resolution allocates nothing.
private val PLUGINS_NUMBERS_SCALE: List<MorphPlugin> = listOf(NumbersPlugin, FadePlugin, ScalePlugin.LegacyWithNumbers)
private val PLUGINS_NUMBERS_ONLY: List<MorphPlugin> = listOf(NumbersPlugin, FadePlugin)
private val PLUGINS_FADE_SCALE: List<MorphPlugin> = listOf(FadePlugin, ScalePlugin.LegacyWithoutNumbers)
private val PLUGINS_FADE_ONLY: List<MorphPlugin> = listOf(FadePlugin)

/** Built-in plugin list matching today's [MorphOptions.numbers] and [MorphOptions.scale] flags. */
internal fun defaultPlugins(numbers: Boolean, scale: Boolean): List<MorphPlugin> = when {
    numbers && scale -> PLUGINS_NUMBERS_SCALE
    numbers -> PLUGINS_NUMBERS_ONLY
    scale -> PLUGINS_FADE_SCALE
    else -> PLUGINS_FADE_ONLY
}

/**
 * Internal DSL builder shaped for Phase 2's public `morphPlugin(name, extends) { ... }` API.
 * When [extends] is given, hooks merge hook-by-hook so overriding one phase keeps the rest.
 */
internal fun morphPlugin(
    name: String,
    extends: MorphPlugin? = null,
    block: MorphPluginBuilder.() -> Unit,
): MorphPlugin {
    val builder = MorphPluginBuilder(name, extends)
    builder.block()
    return builder.build()
}

internal class MorphPluginBuilder(
    private val name: String,
    private val base: MorphPlugin?,
) {
    var ease: MorphEase? = base?.ease
    private var prepareFn: ((MorphPrepareContext) -> Any?)? = base?.let { b -> { ctx -> b.prepare(ctx) } }
    private var pairedFn: ((Any?) -> Map<Long, Long>)? = base?.let { b -> { s -> b.pairedEntries(s) } }
    private val kinds = LinkedHashMap<String, MotionHooks>().apply { base?.kinds?.let(::putAll) }
    private val animate = LinkedHashMap<String, MotionHooks>().apply { base?.animate?.let(::putAll) }
    private val decorate = LinkedHashMap<String, MotionHooks>().apply { base?.decorate?.let(::putAll) }

    /** Set once this builder adds hooks or state of its own, which may read snapshots. */
    private var customized = false

    fun prepare(block: (MorphPrepareContext) -> Any?) {
        prepareFn = block
        pairedFn = null
        customized = true
    }

    fun text(block: MotionHooksBuilder.() -> Unit) = animate(MorphKinds.TEXT, block)

    fun animate(kind: String, block: MotionHooksBuilder.() -> Unit) {
        animate[kind] = mergeHooks(animate[kind], block)
    }

    fun kind(kind: String, block: MotionHooksBuilder.() -> Unit) {
        kinds[kind] = mergeHooks(kinds[kind], block)
    }

    fun decorate(kind: String = MorphKinds.ANY, block: MotionHooksBuilder.() -> Unit) {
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
        kinds = kinds.toMap(),
        animate = animate.toMap(),
        decorate = decorate.toMap(),
        prepareFn = prepareFn,
        pairedFn = pairedFn,
        snapshotsFn = if (customized) null else base?.let { b -> { s -> b.needsSnapshots(s) } },
    )
}

internal class MotionHooksBuilder(existing: MotionHooks? = null) {
    private var enterHook: MotionHook? = existing?.enter
    private var persistHook: MotionHook? = existing?.persist
    private var exitHook: MotionHook? = existing?.exit

    fun enter(block: MotionHook) { enterHook = block }
    fun persist(block: MotionHook) { persistHook = block }
    fun exit(block: MotionHook) { exitHook = block }

    internal fun build(): MotionHooks = MotionHooks(enterHook, persistHook, exitHook)
}

private class BuiltMorphPlugin(
    override val name: String,
    override val ease: MorphEase?,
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
