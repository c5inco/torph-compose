package des.c5inco.torph.plugins

import des.c5inco.torph.compose.MorphPhase
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.MorphPluginBuilder
import des.c5inco.torph.compose.MotionTrackScope
import des.c5inco.torph.compose.morphPlugin
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.MorphSegmenter
import des.c5inco.torph.core.pluginCutRanges
import java.util.Locale
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private fun String.characters() = pluginCutRanges(this, Locale.ROOT).map { substring(it) }

private fun MorphPluginBuilder.byPosition() {
    individual()
    claim { _, _ -> true }
    token { null }
    affinity { _, _ -> 1.0 }
    segment { word, context ->
        word.characters().mapIndexed { i, glyph -> MorphSegment(context.previous?.getOrNull(i)?.id ?: context.id(), glyph) }
    }
}

/** Turn each changed place over and exchange its glyph edge-on. */
public fun reveal(stagger: Float = 0.08f): MorphPlugin = morphPlugin("reveal", standard(), stagger) {
    byPosition()
    text {
        persist {
            val old = was ?: return@persist
            if (old == segment.text) return@persist
            draw(listOf(old), restartEffect = true) { if (it.amount > 0.5f) it.glyph(0) else it.content() }
            val wait = duration * (index * stagger).toDouble()
            from(delay = wait, duration = duration * 2 / 3, ease = Linear) { effect = 1f }
            keyframes(delay = wait, duration = duration * 2 / 3, ease = Linear) {
                at(0f) { rotationY = 0f }
                at(0.25f) { rotationY = 28f }
                at(0.5f) { rotationY = 90f }
                at(0.5f) { rotationY = -90f }
                at(0.75f) { rotationY = -28f }
            }
        }
    }
}

/**
 * Flip forward through the drum, showing at most [flips] faces per change. The default drum turns
 * figures through letters; pass `"0123456789"` for prices and counters.
 */
public fun flap(glyphs: String = " ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789:", flips: Int = 6): MorphPlugin =
    morphPlugin("flap", standard(), glyphs to flips) {
        require(flips > 0)
        val drum = glyphs.characters()
        byPosition()
        fun MotionTrackScope.turn(old: String) {
            val target = segment.text
            val end = drum.indexOf(target.uppercase())
            val start = drum.indexOf(old.uppercase()).coerceAtLeast(0)
            val count = if (end < 0) 1 else ((end - start + drum.size) % drum.size).coerceIn(1, flips)
            val faces = List(count) { i -> if (i == count - 1) target else drum[(end - count + i + 1 + drum.size) % drum.size] }
            val persist = phase == MorphPhase.PERSIST
            draw(faces + old, restartEffect = true) {
                it.glyph(if (it.amount == 1f && persist) count
                    else ((1f - it.amount) * count).toInt().coerceIn(0, count - 1))
            }
            keyframes(ease = Linear) {
                at(0f) { effect = 1f }
                repeat(count) { i ->
                    at(i.toFloat() / count) { rotationX = -90f }
                    at((i + 0.5f) / count) { rotationX = -28f }
                    at((i + 1f) / count) { rotationX = 0f }
                }
            }
        }
        text {
            enter { turn(" ") }
            persist { slide(); was?.takeIf { it != segment.text }?.let { turn(it) } }
            exit { to(duration = duration / 2, ease = EaseIn) { rotationX = 90f; alpha = 0f } }
        }
    }

private val families = listOf("OQØ0Dθo°", "Il1|!iíjJ", "S5\$sz2Z", "B83&Ee", "A4ΛVvuUnm", "G6bCc(", "T7Yy+t", "g9qpPR", "a@d", "hkKXx", "rfF", "wWM")

/** Walk through a family of similar looking glyphs at a fixed rate. */
public fun lookalike(families: List<String> = des.c5inco.torph.plugins.families, rate: Duration = 45.milliseconds): MorphPlugin =
    morphPlugin("lookalike", standard(), families.toList() to rate) {
        require(rate.isPositive() && rate.isFinite())
        byPosition()
        val groups = families.map { it.characters() }
        fun MotionTrackScope.walk(old: String) {
            val target = segment.text
            val a = groups.find { old in it }
            val b = groups.find { target in it }
            fun near(group: List<String>?, c: String) = if (group == null) c else group[(group.indexOf(c) + 1) % group.size]
            val steps = if (a != null && a == b) {
                val i = a.indexOf(old); val j = a.indexOf(target)
                List(kotlin.math.abs(i - j)) { a[i + (it + 1) * j.compareTo(i)] }
            } else listOf(near(a, old), near(b, target), target).filterNot { it == old }
            if (steps.isEmpty()) return
            val wait = rate * index / 2
            val time = wait + rate * steps.lastIndex
            if (time == Duration.ZERO) return
            val first = if (phase == MorphPhase.ENTER) steps.first() else old
            from(duration = time, ease = Linear) { effect = 1f }
            val scale = (time / rate).toFloat()
            val delaySteps = (wait / rate).toFloat()
            draw(listOf(first) + steps, restartEffect = true) { ink ->
                val t = (1f - ink.amount) * scale - delaySteps
                ink.glyph(if (t <= 0) 0 else (t.toInt() + 1).coerceAtMost(steps.size))
            }
        }
        text {
            enter { from(alpha = 0f, duration = duration / 3); walk(" ") }
            persist { slide(); was?.takeIf { it != segment.text }?.let { walk(it) } }
            exit { to(alpha = 0f, duration = duration / 2, ease = EaseIn) }
        }
    }

/** Cycle through random substitutes, locking each arriving letter in reading order. */
public fun scramble(glyphs: String = "abcdefghijklmnopqrstuvwxyz0123456789", rate: Duration = 40.milliseconds,
                    stagger: Float = 0.08f): MorphPlugin = morphPlugin("scramble", standard(), Triple(glyphs, rate, stagger)) {
    require(rate.isPositive() && rate.isFinite() && glyphs.isNotEmpty())
    val alphabet = glyphs.characters()
    letters = true
    individual()
    fun MotionTrackScope.cycle(entering: Boolean) {
        if (segment.text.isBlank() || MorphSegmenter.graphemes(segment.text, Locale.ROOT).size > 1) return
        val wait = stagger(stagger, 0.5f)
        val time = if (entering) duration / 2 else wait + duration / 4
        val count = ceil(time / rate).toInt().coerceIn(1, 1024)
        val steps = IntArray(count) { alphabet.indices.random() }
        if (entering) {
            from(alpha = 0f, delay = wait, duration = 1.milliseconds)
            from(delay = wait, duration = time, ease = Linear) { effect = 1f }
        } else to(duration = time, ease = Linear) { effect = 1f }
        draw(alphabet) { ink ->
            val t = if (entering) 1f - ink.amount else ink.amount
            ink.glyph(steps[(t * count).toInt().coerceIn(0, count - 1)])
        }
    }
    text { enter { cycle(true) }; exit { cycle(false) } }
}
