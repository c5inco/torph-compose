package des.c5inco.torph.plugins

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.morphPlugin
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.pluginCutRanges
import java.util.Locale
import des.c5inco.torph.core.WholeContext

private val joined = Regex("""[a-z0-9][A-Z]|[_/]|\w[.:-]\w""")
private val tokenPattern = Regex("""[A-Z]+(?![a-z])|[A-Z]?[a-z]+|[0-9]+|[^A-Za-z0-9]""")
private fun splitTokens(word: String): List<String> {
    val ends = pluginCutRanges(word, Locale.ROOT).mapTo(HashSet()) { it.last }
    var start = 0
    return tokenPattern.findAll(word).mapNotNull {
        val end = it.range.last
        if (end !in ends) null else word.substring(start, end + 1).also { start = end + 1 }
    }.toList()
}

private fun kept(old: List<String>, next: List<String>): List<Int> {
    val queues = HashMap<String, ArrayDeque<Int>>()
    old.forEachIndexed { i, token -> queues.getOrPut(token) { ArrayDeque() }.add(i) }
    var start = 0
    return next.map { token ->
        val candidates = queues[token] ?: return@map -1
        while (candidates.isNotEmpty() && candidates.first() < start) candidates.removeFirst()
        candidates.removeFirstOrNull()?.also { start = it + 1 } ?: -1
    }
}

/**
 * Cut paths and joined identifiers at punctuation, case and number boundaries.
 * This only changes matching. Use `listOf(tokens(), standard())` to animate arrivals and exits.
 */
public fun tokens(): MorphPlugin = tokenPlugin

private val tokenPlugin = morphPlugin("tokens") {
    claim { word, _ -> joined.containsMatchIn(word) }
    segment { word, ctx ->
        val next = splitTokens(word)
        val old = ctx.previous.orEmpty()
        kept(old.map { it.text }, next).mapIndexed { i, at ->
            MorphSegment(old.getOrNull(at)?.id ?: ctx.id(next[i]), next[i])
        }
    }
    affinity { a, b ->
        if (!joined.containsMatchIn(a) || !joined.containsMatchIn(b)) return@affinity null
        val x = splitTokens(a); val y = splitTokens(b)
        kept(x, y).count { it >= 0 }.toDouble() / maxOf(x.size, y.size)
    }
}

/** Keep each line by [key] as it moves through the list. */
public fun rows(key: (String) -> String = { it }): MorphPlugin = morphPlugin("rows", standard(), key) {
    whole { value, ctx ->
        val was = ctx.previous.filter { it.kind == "row" }.associateBy { key(it.text) }.toMutableMap()
        val breaks = ctx.previous.filter { it.isNewline }
        buildList {
            value.split('\n').forEachIndexed { i, line ->
                if (i > 0) add(MorphSegment(breaks.getOrNull(i - 1)?.id ?: ctx.id(), "\n"))
                if (line.isNotEmpty()) add(MorphSegment(was.remove(key(line))?.id ?: ctx.id(), line, kind = "row"))
            }
        }
    }
    kind("row") {
        persist {
            slide()
            if (was != null && was != segment.text) from(alpha = 0.35f, duration = duration / 2, delay = duration / 2)
        }
    }
}

// Unchanged lines anchor the gaps. Pair the edited lines within each gap by position.
private fun partners(a: List<String>, b: List<String>): IntArray {
    val result = IntArray(b.size) { -1 }
    if (a.size.toLong() * b.size > 1_000_000) return IntArray(b.size) { if (it in a.indices) it else -1 }
    val lengths = Array(a.size + 1) { IntArray(b.size + 1) }
    for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
        lengths[i][j] = if (a[i] == b[j]) 1 + lengths[i + 1][j + 1] else maxOf(lengths[i + 1][j], lengths[i][j + 1])
    }
    var i = 0; var j = 0; var old = 0; var next = 0
    fun gap() { while (old < i && next < j) result[next++] = old++ }
    while (i < a.size && j < b.size) {
        if (a[i] == b[j]) {
            gap(); result[j++] = i++; old = i; next = j
        } else if (lengths[i + 1][j] >= lengths[i][j + 1]) i++ else j++
    }
    i = a.size; j = b.size; gap()
    return result
}

private val piece = Regex("[^ ]+| ")
private fun byLine(value: String, ctx: WholeContext): List<MorphSegment> {
    val old = mutableListOf(mutableListOf<MorphSegment>())
    val breaks = mutableListOf<MorphSegment>()
    for (s in ctx.previous) if (s.isNewline) {
        breaks.add(s); old.add(mutableListOf())
    } else old.last().add(s)
    val lines = value.split('\n')
    val partners = partners(old.map { line -> line.joinToString("") { it.text } }, lines)
    return buildList {
        lines.forEachIndexed { n, line ->
            val pool = old.getOrNull(partners[n]).orEmpty()
            val words = piece.findAll(line).map { it.value }.toList()
            kept(pool.map { it.text }, words).forEachIndexed { i, at ->
                add(MorphSegment(pool.getOrNull(at)?.id ?: ctx.id(), words[i]))
            }
            if (n < lines.lastIndex) add(MorphSegment(breaks.getOrNull(partners[n])?.id ?: ctx.id(), "\n"))
        }
    }
}

/** Strike removed words and underline additions before closing the gaps. */
public fun redline(lingerFraction: Float = 1.5f, removed: Color = Color(0xffff6b6b), added: Color = Color(0xff6bdc8b)): MorphPlugin =
    morphPlugin("redline", standard(), Triple(lingerFraction, removed, added)) {
        require(lingerFraction.isFinite() && lingerFraction >= 0f)
        this.lingerFraction = lingerFraction
        individual()
        whole { value, ctx -> if ('\n' in value || ctx.previous.any { it.isNewline }) byLine(value, ctx) else null }
        claim { _, _ -> true }
        token { null }
        segment { word, ctx -> listOf(MorphSegment(ctx.id(word), word)) }
        text {
            exit {
                val total = lingerFraction + 0.4f
                val weight = em * 0.08f
                to(alpha = 0f, delay = duration * lingerFraction.toDouble(), duration = duration * 0.4, ease = Linear)
                if (!segment.text.isBlank()) {
                    to(duration = duration * total.toDouble(), ease = Linear) { effect = 1f }
                    draw { ink ->
                        val t = minOf(1f, ink.amount * total / 0.4f)
                        ink.content(lerp(ink.color, removed, t))
                        val y = ink.height * 0.55f
                        drawLine(removed, Offset(0f, y), Offset(ink.width * t, y), weight)
                    }
                }
            }
            enter {
                if (segment.text.isBlank()) return@enter
                val weight = em * 0.08f
                val time = duration * (lingerFraction + 1.0)
                from(alpha = 0f, duration = time / 5, ease = Linear)
                from(duration = time, ease = Linear) { effect = 1f }
                draw { ink ->
                    val strength = minOf(1f, ink.amount / 0.3f)
                    ink.content(lerp(ink.color, added, strength))
                    val y = ink.height - weight / 2
                    drawLine(added, Offset(0f, y), Offset(ink.width * minOf(1f, (1 - ink.amount) * 5), y), weight * strength)
                }
            }
        }
    }
