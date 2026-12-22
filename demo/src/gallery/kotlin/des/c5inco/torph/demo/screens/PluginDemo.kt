package des.c5inco.torph.demo.screens

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.intl.Locale
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.demo.DemoType
import des.c5inco.torph.plugins.*
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

internal enum class PreviewFont(val label: String, val family: FontFamily) {
    Geist("Geist", DemoType.geist),
    GeistMono("Geist Mono", DemoType.geistMono),
    BitcountSingle("Bitcount Single", DemoType.bitcountSingle),
}

/** One plugin as torph.lochie.me/plugins shows it: its values, and the duration it runs at there. */
internal class PluginDemo(
    val name: String,
    val blurb: String,
    val values: List<String>,
    val duration: Duration = 400.milliseconds,
    val expression: String = "$name()",
    val font: PreviewFont = PreviewFont.Geist,
    val locale: Locale? = null,
    val plugins: () -> List<MorphPlugin>,
) {
    val localeArgument get() = locale?.let { "locale = androidx.compose.ui.text.intl.Locale(\"${it.toLanguageTag()}\")," }
    val code: String get() {
        val timing = if (duration == 400.milliseconds) "" else "duration = ${duration.inWholeMilliseconds}.milliseconds, "
        return "TextMorph(text, ${localeArgument?.plus(" ").orEmpty()}${timing}plugins = listOf($expression))"
    }
}

private val prices = listOf("$1,299", "$1,300", "$1,450", "$998")
private val priceLocale = Locale("en-US")

internal fun pluginDemos() = listOf(
    PluginDemo(
        name = "numbers",
        locale = priceLocale,
        blurb = "Digits drop in from above. Separators rise from below.",
        values = prices,
        duration = 700.milliseconds,
        font = PreviewFont.BitcountSingle,
        plugins = { listOf(numbers()) },
    ),
    PluginDemo(
        name = "odometer",
        locale = priceLocale,
        blurb = "Each place turns through the digits between the two prices.",
        values = prices,
        duration = 700.milliseconds,
        font = PreviewFont.BitcountSingle,
        plugins = { listOf(odometer()) },
    ),
    PluginDemo(
        name = "standard",
        blurb = "Numbers, groups and text fades in one plugin.",
        values = (98..105).map { "$it views" },
        plugins = { listOf(standard()) },
    ),
    PluginDemo(
        name = "groups",
        blurb = "A replaced run of six or more boxes collapses and arrives as one shape.",
        values = listOf("SUNLIGHT", "FEEDBACK"),
        duration = 600.milliseconds,
        expression = "groups(), fade()",
        plugins = { listOf(groups(), fade()) },
    ),
    PluginDemo(
        name = "words",
        blurb = "Each day shares letters with the last; words() swaps the whole word instead.",
        values = listOf("Ship it Monday", "Ship it Tuesday", "Ship it Thursday", "Ship it Sunday"),
        expression = "words(), fade()",
        plugins = { listOf(words(), fade()) },
    ),
    PluginDemo(
        name = "caseless",
        blurb = "Only the case changes, so every letter keeps its box and pops in place.",
        values = listOf("hello world", "Hello World", "HELLO WORLD"),
        plugins = { listOf(caseless()) },
    ),
    PluginDemo(
        name = "mask",
        blurb = "Old words clear the line before new ones rise into view.",
        values = listOf("The wallet for\neveryday money", "The wallet for\neveryday savings",
            "The account for\nyour savings", "The account for\nyour whole family"),
        duration = 700.milliseconds,
        plugins = { listOf(mask()) },
    ),
    PluginDemo(
        name = "slot",
        blurb = "One word rolls out as the next rolls in, with no fade.",
        values = listOf("Status: Online", "Status: Away", "Status: Busy"),
        expression = "slot(), words()",
        plugins = { listOf(slot(), words()) },
    ),
    PluginDemo(
        name = "typewriter",
        blurb = "Matches slide into place. The caret erases unmatched letters, then types new ones.",
        values = listOf("Hello", "Hello world", "Goodbye world"),
        plugins = { listOf(typewriter()) },
    ),
    PluginDemo(
        name = "wave",
        blurb = "Letter by letter, text drops in with a bounce and falls away under its own weight.",
        values = listOf("Hello", "Howdy", "Hi there"),
        plugins = { listOf(wave()) },
    ),
    PluginDemo(
        name = "squash",
        blurb = "Letters hop to new places, crouching, stretching and landing with a splat.",
        values = listOf("Red Green Blue", "Blue Red Green", "Green Blue"),
        duration = 700.milliseconds,
        plugins = { listOf(squash()) },
    ),
    PluginDemo(
        name = "inflate",
        blurb = "Letter by letter, text inflates in past full size and settles; old text swells and pops away.",
        values = listOf("Party time", "Pop!", "Let's go"),
        plugins = { listOf(inflate()) },
    ),
    PluginDemo("countup", "Count through intermediate values with grouping.",
        listOf("$0", "$1,284", "$12,950", "$480"), font = PreviewFont.BitcountSingle, locale = priceLocale) { listOf(countup()) },
    PluginDemo("trend", "Flash green on a gain and red on a loss.",
        listOf("$1,284.20", "$1,289.15", "$1,271.32"), font = PreviewFont.BitcountSingle, locale = priceLocale) { listOf(trend()) },
    PluginDemo("reveal", "Turn masked digits over one at a time.",
        listOf("•••• •••• •••• 4242", "4929 1038 5521 4242"), font = PreviewFont.BitcountSingle) { listOf(reveal()) },
    PluginDemo("flap", "Flip through letters like a departures board.",
        listOf("DEPARTING", "BOARDING", "DELAYED", "ON TIME"), 900.milliseconds, font = PreviewFont.GeistMono) { listOf(flap()) },
    PluginDemo("lookalike", "Cycle through similar shapes before settling.",
        listOf("HACKER", "H4CK3R", "HAXOR", "H4X0R", "LEET", "1337"), 600.milliseconds,
        expression = "lookalike(rate = 80.milliseconds)", font = PreviewFont.GeistMono) {
        listOf(lookalike(rate = 80.milliseconds))
    },
    PluginDemo("scramble", "Decode the new text from random characters.",
        listOf("Connecting", "Connected", "Signal lost"), 700.milliseconds, font = PreviewFont.GeistMono) { listOf(scramble()) },
    PluginDemo("dissolve", "Break the ink into grains.",
        listOf("Signal lost", "Reconnecting", "Connected")) { listOf(dissolve()) },
    PluginDemo("shatter", "Scatter fragments of the old letters.",
        listOf("Glass", "Broken", "Repaired")) { listOf(shatter()) },
    PluginDemo("glitch", "Split the signal into coloured strips.",
        listOf("SYSTEM ONLINE", "SIGNAL LOST", "REBOOTING")) { listOf(glitch()) },
    PluginDemo("neon", "Flicker like a neon sign.", listOf("OPEN", "CLOSED", "OPEN LATE")) { listOf(neon()) },
    PluginDemo("tokens", "Keep shared parts of a path together.",
        listOf("src/lib/morph.ts", "src/lib/plugin.ts", "src/plugins/blur.ts"),
        expression = "tokens(), standard()", font = PreviewFont.GeistMono) { listOf(tokens(), standard()) },
    PluginDemo("rows", "Follow each name as the scores change.", listOf(
        "Ada        2,140\nGrace      1,980\nKatherine  1,720\nMargaret   1,505",
        "Katherine  2,290\nAda        2,140\nGrace      2,010\nMargaret   1,505",
        "Katherine  2,290\nMargaret   2,275\nAda        2,160\nGrace      2,010",
        "Grace      2,420\nKatherine  2,290\nMargaret   2,275\nAda        2,160",
    ), expression = "rows { it.substringBefore(' ') }", font = PreviewFont.GeistMono) {
        listOf(rows { it.substringBefore(' ') })
    },
    PluginDemo("redline", "Show edits before closing the gaps.", listOf(
        "function greet(name) {\n  return \"Hello \" + name;\n}",
        "function greet(name, greeting) {\n  const text = greeting + \" \" + name;\n  return text;\n}",
        "function greet(name, greeting = \"Hi\") {\n  return greeting + \" \" + name;\n}",
    ), font = PreviewFont.GeistMono) { listOf(redline()) },
    PluginDemo("roll", "Roll letters around a cylinder.", listOf("Monday", "Tuesday", "Wednesday")) { listOf(roll()) },
    PluginDemo("ripple", "Send a ripple through the letters.",
        listOf("hello world", "hello there", "well hello there")) { listOf(ripple()) },
    PluginDemo("stamp", "Stamp each new word onto the line.",
        listOf("Draft", "Draft Reviewed", "Draft Reviewed Approved", "Reviewed Approved Paid"),
        expression = "stamp(), words()") { listOf(stamp(), words()) },
)

@androidx.annotation.RequiresApi(31)
internal fun blurDemos() = listOf(
    PluginDemo("blur", "Rise into focus.", listOf("Processing Transaction", "Transaction Safe")) { listOf(blur()) },
    PluginDemo("smoke", "Drift up and disperse.", listOf("Incense", "Campfire", "Extinguished")) { listOf(smoke()) },
)
