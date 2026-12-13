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
import android.os.Build
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import des.c5inco.torph.plugins.*
import kotlinx.coroutines.delay
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** One plugin as torph.lochie.me/plugins shows it: its values, and the duration it runs at there. */
private class PluginDemo(
    val name: String,
    val blurb: String,
    val values: List<String>,
    val duration: Duration = 400.milliseconds,
    val code: String = "TextMorph(text, plugins = listOf($name()))",
    val mono: Boolean = false,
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
        blurb = "The original Compose look: text scales and digits roll.",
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
        code = "TextMorph(text, plugins = listOf(slot(), words()))",
        plugins = { listOf(slot(), words()) },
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
    PluginDemo("countup", "Count through intermediate values with grouping.",
        listOf("$0", "$1,284", "$12,950", "$480")) { listOf(countup()) },
    PluginDemo("trend", "Flash green on a gain and red on a loss.",
        listOf("$1,284.20", "$1,289.15", "$1,271.32")) { listOf(trend()) },
    PluginDemo("reveal", "Turn masked digits over one at a time.",
        listOf("•••• •••• •••• 4242", "4929 1038 5521 4242"), mono = true) { listOf(reveal()) },
    PluginDemo("flap", "Flip through letters like a departures board.",
        listOf("DEPARTING", "BOARDING", "DELAYED", "ON TIME"), 900.milliseconds, mono = true) { listOf(flap()) },
    PluginDemo("lookalike", "Cycle through similar shapes before settling.",
        listOf("HACKER", "H4CK3R", "HAXOR", "H4X0R", "LEET", "1337"), 600.milliseconds,
        "TextMorph(text, plugins = listOf(lookalike(rate = 80.milliseconds)))", mono = true) {
        listOf(lookalike(rate = 80.milliseconds))
    },
    PluginDemo("scramble", "Decode the new text from random characters.",
        listOf("Connecting", "Connected", "Signal lost"), 700.milliseconds) { listOf(scramble()) },
    PluginDemo("dissolve", "Break the ink into grains.",
        listOf("Signal lost", "Reconnecting", "Connected")) { listOf(dissolve()) },
    PluginDemo("shatter", "Scatter fragments of the old letters.",
        listOf("Glass", "Broken", "Repaired")) { listOf(shatter()) },
    PluginDemo("glitch", "Split the signal into coloured strips.",
        listOf("SYSTEM ONLINE", "SIGNAL LOST", "REBOOTING")) { listOf(glitch()) },
    PluginDemo("neon", "Flicker like a neon sign.", listOf("OPEN", "CLOSED", "OPEN LATE")) { listOf(neon()) },
    PluginDemo("tokens", "Keep shared parts of a path together.",
        listOf("src/lib/morph.ts", "src/lib/plugin.ts", "src/plugins/blur.ts")) { listOf(tokens()) },
    PluginDemo("rows", "Follow each name as the scores change.", listOf(
        "Ada        2,140\nGrace      1,980\nKatherine  1,720\nMargaret   1,505",
        "Katherine  2,290\nAda        2,140\nGrace      2,010\nMargaret   1,505",
        "Katherine  2,290\nMargaret   2,275\nAda        2,160\nGrace      2,010",
        "Grace      2,420\nKatherine  2,290\nMargaret   2,275\nAda        2,160",
    ), code = "TextMorph(text, plugins = listOf(rows { it.substringBefore(' ') }))", mono = true) {
        listOf(rows { it.substringBefore(' ') })
    },
    PluginDemo("redline", "Show edits before closing the gaps.", listOf(
        "function greet(name) {\n  return \"Hello \" + name;\n}",
        "function greet(name, greeting) {\n  const text = greeting + \" \" + name;\n  return text;\n}",
        "function greet(name, greeting = \"Hi\") {\n  return greeting + \" \" + name;\n}",
    ), mono = true) { listOf(redline()) },
    PluginDemo("roll", "Roll letters around a cylinder.", listOf("Monday", "Tuesday", "Wednesday")) { listOf(roll()) },
    PluginDemo("ripple", "Send a ripple through the letters.",
        listOf("hello world", "hello there", "well hello there")) { listOf(ripple()) },
    PluginDemo("stamp", "Stamp each new word onto the line.",
        listOf("Draft", "Draft Reviewed", "Draft Reviewed Approved", "Reviewed Approved Paid"),
        code = "TextMorph(text, plugins = listOf(stamp(), words()))") { listOf(stamp(), words()) },
) + if (Build.VERSION.SDK_INT >= 31) listOf(
    PluginDemo("blur", "Rise into focus.", listOf("Processing Transaction", "Transaction Safe")) { listOf(blur()) },
    PluginDemo("smoke", "Drift up and disperse.", listOf("Incense", "Campfire", "Extinguished")) { listOf(smoke()) },
) else emptyList()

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

        // Your own, on top of standard():
        val pop = morphPlugin("pop", extends = standard()) {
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
    Stage(if (demo.mono && '\n' in demo.values.first()) 144 else if ('\n' in demo.values.first()) 104 else 64) {
        TextMorph(
            text = demo.values[index],
            style = when {
                demo.name == "redline" -> MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                demo.mono -> MaterialTheme.typography.titleLarge.copy(fontFamily = FontFamily.Monospace)
                demo.values.any { it.length > 20 && '\n' !in it } -> MaterialTheme.typography.titleLarge
                else -> MaterialTheme.typography.headlineMedium
            },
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
