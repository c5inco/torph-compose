package des.c5inco.torph.demo.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.core.Segmentation
import des.c5inco.torph.demo.cycling
import des.c5inco.torph.plugins.classic
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.random.Random

private val walkWords = ("lorem ipsum dolor sit amet consectetur adipiscing elit sed do eiusmod tempor incididunt ut labore " +
    "et dolore magna aliqua ut enim ad minim veniam quis nostrud exercitation ullamco laboris").split(" ")

private fun walkParagraph(chars: Int, seed: Int): String {
    val r = Random(seed)
    val sb = StringBuilder()
    while (sb.length < chars) {
        if (sb.isNotEmpty()) sb.append(' ')
        sb.append(walkWords[r.nextInt(walkWords.size)])
        if (r.nextInt(7) == 0) sb.append(' ').append(r.nextInt(10_000))
    }
    return sb.substring(0, chars)
}

private const val TYPED = "Each keystroke retargets the classic morph mid-flight, 1,234 times over."

/**
 * Benchmark-only: every kind of change `classic()` handles, running at once, for the Baseline
 * Profile generator. Opened with the `classicWalk` launch extra; not part of the demo's menu.
 */
@Composable
fun ClassicWalkScreen() {
    val plugins = remember { listOf(classic()) }
    val style = MaterialTheme.typography.bodyLarge
    val color = MaterialTheme.colorScheme.onSurface
    var tick by remember { mutableIntStateOf(0) }
    // 70 ms: shorter than a morph, so most changes interrupt the one before.
    LaunchedEffect(Unit) { while (true) { delay(70); tick++ } }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        // Word morphs: whole words swap, shared words slide.
        val label by cycling(listOf("Your order is ready", "Your order is pending", "Order shipped today", "Your order is ready"), 600L)
        TextMorph(label, style = style, color = color, plugins = plugins)
        // Letter morphs: one segment per character.
        val word by cycling(listOf("Processing", "Proceeding", "Preceding", "Receding"), 550L)
        TextMorph(word, style = style, color = color, plugins = plugins, segmentation = Segmentation.GRAPHEME)
        // Digit rolls on the wheel, settled and interrupted mid-roll.
        val price by cycling(listOf("$1,450.00", "$1,462.50", "$987.25", "$12,950.00"), 700L)
        TextMorph(price, style = style, color = color, plugins = plugins)
        TextMorph(tick * 37 % 100_000, style = style, color = color, plugins = plugins)
        TextMorph(String.format(Locale.US, "%02d:%02d.%02d", tick / 857 % 60, tick * 7 / 100 % 60, tick * 7 % 100),
            style = style.copy(fontFeatureSettings = "tnum"), color = color, plugins = plugins)
        // Typing: every change interrupts the last.
        TextMorph(TYPED.take(tick % (TYPED.length + 10)), style = style, color = color, plugins = plugins)
        // Whole strings enter and leave.
        val whole by cycling(listOf("", "Connected", "", "Signal lost 42"), 500L)
        TextMorph(whole, style = style, color = color, plugins = plugins)
        // Long paragraphs: replaced outright, then edited one word at a time.
        val replaced by cycling(listOf(walkParagraph(1000, 1), walkParagraph(1000, 2), walkParagraph(1000, 3)), 900L)
        TextMorph(replaced, style = MaterialTheme.typography.bodySmall, color = color, plugins = plugins)
        val base = remember { walkParagraph(200, 4) }
        val edits = remember(base) {
            val parts = base.split(' ')
            (0 until 6).map { i -> parts.toMutableList().also { it[parts.size * (i + 2) / 9] = walkWords[i] }.joinToString(" ") }
        }
        val edited by cycling(edits, 450L)
        TextMorph(edited, style = MaterialTheme.typography.bodySmall, color = color, plugins = plugins)
    }
}
