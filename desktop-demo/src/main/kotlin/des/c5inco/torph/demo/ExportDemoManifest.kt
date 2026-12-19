package des.c5inco.torph.demo

import des.c5inco.torph.demo.screens.Curve
import des.c5inco.torph.demo.screens.Effect
import des.c5inco.torph.demo.screens.PluginDemo
import des.c5inco.torph.demo.screens.PreviewFont
import des.c5inco.torph.demo.screens.StyleLadder
import des.c5inco.torph.demo.screens.Timing
import des.c5inco.torph.demo.screens.TypeScaleHeightDp
import des.c5inco.torph.demo.screens.autoSizeDemo
import des.c5inco.torph.demo.screens.balanceSizing
import des.c5inco.torph.demo.screens.blurDemos
import des.c5inco.torph.demo.screens.pluginDemos
import des.c5inco.torph.demo.screens.snippet
import des.c5inco.torph.demo.screens.typeScaleDemo
import java.io.File

private val featuredOrder = listOf(
    "wave",
    "odometer",
    autoSizeDemo.name,
    "flap",
    "inflate",
    "slot",
    typeScaleDemo.name,
    "scramble",
)

private fun PluginDemo.webId(): String = when (this) {
    autoSizeDemo -> "auto-size"
    typeScaleDemo -> "type-scale"
    else -> name
}

private fun PluginDemo.displayTitle(): String = when (this) {
    autoSizeDemo, typeScaleDemo -> name
    else -> "$name()"
}

private fun PluginDemo.fontVariant(): String = when (font) {
    PreviewFont.Geist -> "sans"
    PreviewFont.GeistMono -> "mono"
    PreviewFont.BitcountSingle -> "digits"
}

private fun PluginDemo.exportedCode(): String = when (this) {
    autoSizeDemo -> snippet(
        start = values[0],
        end = values[1],
        effect = Effect("fade()", plugins()),
        timing = Timing(duration.inWholeMilliseconds.toInt(), Curve.Default, null),
        localeArgument = localeArgument,
        sizing = balanceSizing,
    )
    typeScaleDemo -> snippet(
        start = values[0],
        end = values[1],
        effect = Effect("fade()", plugins()),
        timing = Timing(duration.inWholeMilliseconds.toInt(), Curve.Default, null),
        localeArgument = localeArgument,
        sizing = StyleLadder.MaterialDisplay.sizing,
        maxHeightDp = TypeScaleHeightDp,
        fontLabel = font.label,
    )
    else -> code
}

private fun fitLineFor(values: List<String>, fallback: String): String? {
    val fallbackLines = fallback.lines()
    val fallbackMaxLine = fallbackLines.maxOfOrNull { it.length } ?: 0
    val fallbackMaxUpper = fallbackLines.filter { it.length == fallbackMaxLine }.maxOfOrNull { line -> line.count { it.isUpperCase() } } ?: 0
    val widestLine = values
        .flatMap { it.lines() }
        .maxWithOrNull(compareBy<String>({ it.length }, { line -> line.count { it.isUpperCase() } }))
        ?: return null
    val widestUpper = widestLine.count { it.isUpperCase() }
    return widestLine.takeIf { it.length > fallbackMaxLine || (it.length == fallbackMaxLine && widestUpper > fallbackMaxUpper) }
}

private fun jsonString(value: String): String = buildString(value.length + 2) {
    append('"')
    for (ch in value) {
        when (ch) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (ch.code < 0x20) append("\\u%04x".format(ch.code)) else append(ch)
        }
    }
    append('"')
}

internal fun buildDemoManifestJson(): String {
    val allDemos = (pluginDemos() + blurDemos() + autoSizeDemo + typeScaleDemo)
        .sortedBy { featuredOrder.indexOf(it.name).takeIf { i -> i >= 0 } ?: featuredOrder.size }

    return buildString {
        appendLine("{")
        appendLine("  \"demos\": [")
        allDemos.forEachIndexed { index, demo ->
            val fallback = demo.values.getOrElse(1) { demo.values.first() }
            val fit = fitLineFor(demo.values, fallback)
            val isSizing = demo === autoSizeDemo || demo === typeScaleDemo
            appendLine("    {")
            appendLine("      \"id\": ${jsonString(demo.webId())},")
            appendLine("      \"title\": ${jsonString(demo.displayTitle())},")
            appendLine("      \"isSizingDemo\": $isSizing,")
            appendLine("      \"blurb\": ${jsonString(demo.blurb)},")
            append("      \"values\": [")
            append(demo.values.joinToString(", ") { jsonString(it) })
            appendLine("],")
            appendLine("      \"fallback\": ${jsonString(fallback)},")
            appendLine("      \"fit\": ${fit?.let(::jsonString) ?: "null"},")
            appendLine("      \"durationMs\": ${demo.duration.inWholeMilliseconds},")
            appendLine("      \"variant\": ${jsonString(demo.fontVariant())},")
            append("      \"plugins\": [")
            append(demo.plugins().joinToString(", ") { jsonString(it.name) })
            appendLine("],")
            appendLine("      \"locale\": ${demo.locale?.toLanguageTag()?.let(::jsonString) ?: "null"},")
            appendLine("      \"code\": ${jsonString(demo.exportedCode())}")
            val comma = if (index < allDemos.lastIndex) "," else ""
            appendLine("    }$comma")
        }
        appendLine("  ]")
        appendLine("}")
    }
}

fun main(args: Array<String>) {
    val outputPath = args.firstOrNull() ?: "site/src/data/demos.json"
    val json = buildDemoManifestJson()
    val outFile = File(outputPath)
    outFile.parentFile?.mkdirs()
    outFile.writeText(json)
    println("Exported demos manifest to ${outFile.absolutePath}")
}
