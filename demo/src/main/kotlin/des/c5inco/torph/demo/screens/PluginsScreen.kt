package des.c5inco.torph.demo.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.demo.Caption
import des.c5inco.torph.demo.CodeBlock
import des.c5inco.torph.demo.Gap
import des.c5inco.torph.demo.SectionTitle
import des.c5inco.torph.demo.Stage
import des.c5inco.torph.demo.ToggleRow
import des.c5inco.torph.plugins.caseless
import des.c5inco.torph.plugins.classic
import des.c5inco.torph.plugins.fade
import des.c5inco.torph.plugins.groups
import des.c5inco.torph.plugins.inflate
import des.c5inco.torph.plugins.mask
import des.c5inco.torph.plugins.numbers
import des.c5inco.torph.plugins.odometer
import des.c5inco.torph.plugins.slot
import des.c5inco.torph.plugins.squash
import des.c5inco.torph.plugins.typewriter
import des.c5inco.torph.plugins.wave
import des.c5inco.torph.plugins.words
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** One plugin as torph.lochie.me/plugins shows it: its values, and the duration it runs at there. */
private class PluginDemo(
    val name: String,
    val blurb: String,
    val values: List<String>,
    val duration: Duration = 400.milliseconds,
    val code: String,
    val plugins: () -> List<MorphPlugin>,
)

private val prices = listOf("$1,299", "$1,300", "$1,450", "$998")

private val demos = listOf(
    PluginDemo(
        name = "numbers",
        blurb = "Digits drop in from above. Separators rise from below.",
        values = prices,
        duration = 700.milliseconds,
        code = "TextMorph(text, duration = 700.milliseconds, plugins = listOf(numbers()))",
        plugins = { listOf(numbers()) },
    ),
    PluginDemo(
        name = "odometer",
        blurb = "Each place turns through the digits between the two prices.",
        values = prices,
        duration = 700.milliseconds,
        code = "TextMorph(text, duration = 700.milliseconds, plugins = listOf(odometer()))",
        plugins = { listOf(odometer()) },
    ),
    PluginDemo(
        name = "classic",
        blurb = "Count up through 100. Text fades and digits slide.",
        values = (98..105).map { "$it views" },
        code = "TextMorph(text, plugins = listOf(classic()))",
        plugins = { listOf(classic()) },
    ),
    PluginDemo(
        name = "groups",
        blurb = "A replaced run of six or more boxes collapses and arrives as one shape.",
        values = listOf("SUNLIGHT", "FEEDBACK"),
        duration = 600.milliseconds,
        code = "TextMorph(text, plugins = listOf(groups(), fade()))",
        plugins = { listOf(groups(), fade()) },
    ),
    PluginDemo(
        name = "words",
        blurb = "Each day shares letters with the last; words() swaps the whole word instead.",
        values = listOf("Ship it Monday", "Ship it Tuesday", "Ship it Thursday", "Ship it Sunday"),
        code = "TextMorph(text, plugins = listOf(words()))",
        plugins = { listOf(words()) },
    ),
    PluginDemo(
        name = "caseless",
        blurb = "Only the case changes, so every letter keeps its box and pops in place.",
        values = listOf("hello world", "Hello World", "HELLO WORLD"),
        code = "TextMorph(text, plugins = listOf(caseless()))",
        plugins = { listOf(caseless()) },
    ),
    PluginDemo(
        name = "mask",
        blurb = "Old words clear the line before new ones rise into view.",
        values = listOf("The wallet for\neveryday money", "The wallet for\neveryday savings",
            "The account for\nyour savings", "The account for\nyour whole family"),
        duration = 700.milliseconds,
        code = "TextMorph(text, duration = 700.milliseconds, plugins = listOf(mask()))",
        plugins = { listOf(mask()) },
    ),
    PluginDemo(
        name = "slot",
        blurb = "One word rolls out as the next rolls in, with no fade.",
        values = listOf("Status: Online", "Status: Away", "Status: Busy"),
        code = "TextMorph(text, plugins = listOf(slot()))",
        plugins = { listOf(slot()) },
    ),
    PluginDemo(
        name = "typewriter",
        blurb = "Old text backspaces from the end, then the new text types in, caret and all.",
        values = listOf("Hello", "Hello world", "Goodbye world"),
        code = "TextMorph(text, plugins = listOf(typewriter()))",
        plugins = { listOf(typewriter()) },
    ),
    PluginDemo(
        name = "wave",
        blurb = "Letter by letter, text drops in with a bounce and falls away under its own weight.",
        values = listOf("Hello", "Howdy", "Hi there"),
        code = "TextMorph(text, plugins = listOf(wave()))",
        plugins = { listOf(wave()) },
    ),
    PluginDemo(
        name = "squash",
        blurb = "Letters hop to new places, crouching, stretching and landing with a splat.",
        values = listOf("Red Green Blue", "Blue Red Green", "Green Blue", "Red Green Blue"),
        duration = 700.milliseconds,
        code = "TextMorph(text, duration = 700.milliseconds, plugins = listOf(squash()))",
        plugins = { listOf(squash()) },
    ),
    PluginDemo(
        name = "inflate",
        blurb = "Letter by letter, text inflates in past full size and settles; old text swells and pops away.",
        values = listOf("Party time", "Pop!", "Let's go"),
        code = "TextMorph(text, plugins = listOf(inflate()))",
        plugins = { listOf(inflate()) },
    ),
)

@Composable
fun PluginsScreen() {
    var auto by rememberSaveable { mutableStateOf(false) }
    Caption("Compare built-ins and catalogue plugins. Tap Next to morph.")
    ToggleRow("advance every 2 s", auto) { auto = it }
    for (demo in demos) PluginSection(demo, auto)
    CodeBlock(
        """
        // implementation("des.c5inco.torph:torph-plugins:<version>")
        import des.c5inco.torph.plugins.*

        TextMorph(text, plugins = listOf(wave()))

        // Your own, on top of classic():
        val pop = morphPlugin("pop", extends = classic()) {
            text {
                enter { from(alpha = 0f, scale = 0f); delay = stagger(0.04f) }
                exit { to(alpha = 0f, scale = 0f) }
            }
        }
        """,
    )
}

@Composable
private fun PluginSection(demo: PluginDemo, auto: Boolean) {
    var index by rememberSaveable(demo.name) { mutableIntStateOf(0) }
    LaunchedEffect(auto) {
        while (auto) {
            delay(2000)
            index = (index + 1) % demo.values.size
        }
    }
    SectionTitle(demo.name)
    Caption(demo.blurb)
    Gap()
    Stage(if ('\n' in demo.values.first()) 104 else 64) {
        TextMorph(
            text = demo.values[index],
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            duration = demo.duration,
            // A new list each recomposition compares equal, so it never restarts a morph.
            plugins = demo.plugins(),
        )
    }
    Gap()
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalButton(onClick = { index = (index + 1) % demo.values.size }) { Text("Next") }
        Caption(demo.code)
    }
}
