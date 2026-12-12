package des.c5inco.torph.compose

import des.c5inco.torph.core.Segment
import des.c5inco.torph.core.SegmentKind

/**
 * The default look's fade as a plugin: entering segments fade from 0 to 1; exiting segments fade to 0.
 *
 * Used by tests only, through [defaultPlugins]: the default look runs without plugins. The public
 * `fade()` is [FadeTextPlugin], which moves plain text only, as upstream's does.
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
 * whichever hook moves them. Used by tests only: the public `scale()` is [ScaleTextPlugin].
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
            enter = StripHook { if (!rollDigitEnter()) pass() },
            exit = { if (!rollDigitExit()) pass() },
        ),
    )

    /**
     * Rolls a digit in: into a strip from the digit it pairs with, else sliding into its cell.
     * Returns false, declaring nothing, for a digit that does not roll.
     */
    internal fun MotionTrackScope.rollDigitEnter(roll: Int = segment.roll, wheel: Boolean = false): Boolean {
        if (roll == 0) return false
        val morphState = state as? NumbersMorphState ?: NumbersMorphState.Empty
        val from = morphState.enterPairs[segment.id]
        if (from != null) {
            val previous = snapshot(from.id)
            if (wheel && previous != null && previous.alpha < 1f) {
                from(alpha = previous.alpha, duration = duration / 2, ease = LinearEase)
            }
            val activeStrip = previous?.activeStrip
            if (previous != null && activeStrip != null && activeStrip.direction == roll) {
                // Mid-roll interruption in the same direction: start from the digit currently on
                // screen at its exact previous coordinates, keeping fractional progress and velocity.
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
                    fromX = if (wheel && previous != null) previous.x else Float.NaN,
                    fromY = if (wheel && previous != null) previous.y else Float.NaN,
                    claimedExitId = from.id,
                )
            }
        } else if (wheel) {
            strip(digitSequence("0", segment.text, roll), roll)
            from(alpha = 0f, duration = duration / 2, ease = LinearEase)
        } else {
            from(offsetY = roll * cell.height)
            clip = true
        }
        return true
    }

    /** Rolls a digit out of its cell; returns false, declaring nothing, for a digit that does not roll. */
    internal fun MotionTrackScope.rollDigitExit(): Boolean {
        val roll = segment.roll
        if (roll == 0) return false
        to(offsetY = -roll * cell.height)
        clip = true
        return true
    }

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

/**
 * The default look as a plugin list, by [MorphOptions.numbers] and [MorphOptions.scale]. Used by tests
 * only: the default look runs without plugins, and through the pipeline this list leaves line breaks
 * unscaled where the default look scales them.
 */
internal fun defaultPlugins(numbers: Boolean, scale: Boolean): List<MorphPlugin> = when {
    numbers && scale -> PLUGINS_NUMBERS_SCALE
    numbers -> PLUGINS_NUMBERS_ONLY
    scale -> PLUGINS_FADE_SCALE
    else -> PLUGINS_FADE_ONLY
}

internal val LinearEase: MorphEase = MorphEase.Curve(MorphEasings.Linear)

/**
 * Upstream torph's fade for an arriving segment: it slides with its neighbours ([MotionTrackScope.delta])
 * over the whole morph and fades in over its middle half, linearly.
 */
internal fun MotionTrackScope.fadeIn() {
    val decl = this as TrackDeclaration
    if (decl.context.phase == MorphPhase.EXIT) return
    val d = delta
    decl.setDirect(Prop.OFFSET_X, d.x, UNSET_DURATION, null, UNSET_DURATION)
    decl.setDirect(Prop.OFFSET_Y, d.y, UNSET_DURATION, null, UNSET_DURATION)
    val dur = duration
    decl.setDirect(Prop.ALPHA, 0f, dur * 0.25, LinearEase, dur * 0.5)
}

/** Upstream torph's fade for a leaving segment: it slides with its neighbours and fades out over the first quarter. */
internal fun MotionTrackScope.fadeOut() {
    val decl = this as TrackDeclaration
    if (decl.context.phase != MorphPhase.EXIT) return
    val d = delta
    decl.setDirect(Prop.OFFSET_X, d.x, UNSET_DURATION, null, UNSET_DURATION)
    decl.setDirect(Prop.OFFSET_Y, d.y, UNSET_DURATION, null, UNSET_DURATION)
    decl.setDirect(Prop.ALPHA, 0f, UNSET_DURATION, LinearEase, duration * 0.25)
}

private val UpstreamFadeHooks = MotionHooks(enter = { fadeIn() }, exit = { fadeOut() })

/** `fade()`: plain text fades in where it lands and out where it leaves, sliding with its neighbours. */
internal data object FadeTextPlugin : MorphPlugin {
    override val name: String = "fade"
    override val animate: Map<String, MotionHooks> = mapOf(MorphKinds.TEXT to UpstreamFadeHooks)
}

/** A wheel listed after a figure owner still supplies its ordinary text fallback. */
internal class OdometerText(private val wheel: MorphPlugin) : MorphPlugin {
    override val name = "odometer"
    override val ease = wheel.ease
    override val decorate = wheel.decorate
    override fun prepare(context: MorphPrepareContext) = wheel.prepare(context)
    override val kinds = wheel.kinds.filterKeys { it == MorphKinds.TEXT }
    override val animate = wheel.animate.filterKeys { it == MorphKinds.TEXT }
}

/** The old diff still supplies the figure's direction and place, until cutting moves to plugins. */
internal data class OdometerPlugin(val trend: Int) : MorphPlugin by NumbersPlugin {
    override val name: String = "odometer"
    override val classify: (Segment) -> String? = { if (it.kind == SegmentKind.NUMBER_SYMBOL) "wheel-affix" else null }

    private fun direction(segment: Segment): Int = if (trend != 0) trend else if (segment.roll < 0) -1 else 1

    override val kinds: Map<String, MotionHooks> = mapOf(
        MorphKinds.TEXT to UpstreamFadeHooks,
        "wheel-affix" to UpstreamFadeHooks,
        MorphKinds.DIGIT to MotionHooks(
            slot = SlotInk.Figures,
            enter = StripHook { with(NumbersPlugin) { rollDigitEnter(direction(segment), wheel = true) } },
            exit = {
                val travel = -direction(segment) * cell.height
                if (slotted) to(moverY = travel, alpha = 0f, duration = duration / 2, ease = LinearEase)
                else {
                    clip = true
                    to(offsetY = travel, alpha = 0f, duration = duration / 2, ease = LinearEase)
                }
            },
        ),
    )
}

/** Only the outer slot follows the neighbour. The inner slide never contributes to a later delta. */
internal data object NumbersOwnerPlugin : MorphPlugin {
    override val name: String = "numbers"
    private val hooks = MotionHooks(
        slot = SlotInk.Figures,
        enter = {
            val d = delta
            val travel = if (kind == MorphKinds.DIGIT) -lineClear else lineClear
            if (slotted) from(offsetX = d.x, offsetY = d.y, moverY = travel)
            else {
                clip = true
                from(offsetX = d.x, offsetY = d.y + travel)
            }
            from(alpha = 0f, duration = duration * 0.25, ease = LinearEase)
        },
        persist = { slide() },
        exit = {
            val d = delta
            if (slotted) to(offsetX = d.x, offsetY = d.y, moverY = lineClear)
            else {
                clip = true
                to(offsetX = d.x, offsetY = d.y + lineClear)
            }
            to(alpha = 0f, duration = duration * 0.45, ease = LinearEase)
            removeOnFade = true
        },
    )
    override val kinds: Map<String, MotionHooks> = mapOf(MorphKinds.DIGIT to hooks, MorphKinds.SYMBOL to hooks)
}

/**
 * `classic()`: [NumbersOwnerPlugin] with the fade as plain text's own kind, as upstream builds it, so
 * a plugin extending it keeps whichever text hooks it does not set.
 */
internal data object ClassicPlugin : MorphPlugin {
    override val name: String = "classic"

    override val kinds: Map<String, MotionHooks> = NumbersOwnerPlugin.kinds + (MorphKinds.TEXT to UpstreamFadeHooks)
}

/** `scale(from)`: plain text grows from [from] as it arrives and shrinks to it as it leaves, alongside what moves it. */
internal data class ScaleTextPlugin(val from: Float) : MorphPlugin {
    override val name: String = "scale"

    override val decorate: Map<String, MotionHooks> = mapOf(
        MorphKinds.TEXT to MotionHooks(
            enter = { if (from != 1f) from(scale = from) else pass() },
            exit = { if (from != 1f) to(scale = from) else pass() },
        ),
    )
}
