package des.c5inco.torph.demo.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import des.c5inco.torph.compose.MorphKinds
import des.c5inco.torph.compose.MorphPlugin
import des.c5inco.torph.demo.DemoType

private fun MorphPlugin.role() = when (name) {
    "words", "tokens", "caseless" -> "Matching"
    "scale", "trend" -> "Decoration"
    "countup" -> "Counting"
    "odometer", "numbers" -> "Digits"
    "rows", "roll" -> "Whole text"
    "groups" -> "Group motion"
    else -> "Motion"
}

// Show precedence, not a prediction of which segments a particular edit will produce.
internal fun stackGuidance(plugins: List<MorphPlugin>, multiline: Boolean): List<String> = buildList {
    val whole = plugins.firstOrNull { it.name == "rows" || it.name == "roll" || (multiline && it.name == "redline") }
    if (whole != null && whole.name != "redline") {
        if (plugins.any { it != whole && it.name != "trend" }) {
            add("${whole.name} handles the whole value. Remove it to use individual word or digit effects.")
        }
        return@buildList
    }
    val claimsAll = setOf("words", "flap", "reveal", "lookalike", "redline")
    if (whole?.name == "redline") {
        plugins.firstOrNull { it.name == "rows" || it.name == "roll" }?.let {
            add("Move ${it.name} above redline to handle multiline text first.")
        }
        plugins.firstOrNull { it != whole && (it.name in claimsAll || it.name == "tokens" || it.name == "numbers") }?.let {
            add("Remove redline to let ${it.name} match words in multiline text.")
        }
    }
    val groups = plugins.indexOfFirst { it.name == "groups" }
    if (groups > 0) {
        plugins.take(groups).firstOrNull { plugin -> plugin.runs?.let { it.enter == null && it.exit == null } == true }?.let {
            add("${it.name} animates segments individually. Move groups above ${it.name} to group replacements.")
        }
    }
    val cutter = whole ?: plugins.firstOrNull { it.name in claimsAll || it.groupedDigits }
    if (cutter != null && cutter.name != "odometer" && plugins.any { it.name == "odometer" }) {
        if (whole != null) add("Remove redline to roll digits in multiline text.")
        else add("${cutter.name} can claim numbers first. Move odometer above it to roll digits.")
    }
    val first = plugins.indexOfFirst { it.name in claimsAll }
    if (whole == null && first >= 0) {
        val blocked = plugins.drop(first + 1).firstOrNull {
            it.name in claimsAll || it.name == "tokens" || it.name == "numbers"
        }
        if (blocked != null) add("${plugins[first].name} claims every word. Move ${blocked.name} above it to match first.")
    }
    val owner = plugins.lastOrNull { MorphKinds.TEXT in it.kinds }
    val priority = mutableMapOf<String, String>()
    for (plugin in plugins) {
        val motion = plugin.animate[MorphKinds.TEXT]
        val fallback = if (plugin == owner) plugin.kinds[MorphKinds.TEXT] else null
        val phases = buildList {
            if (motion?.enter != null) add("entering")
            if (motion?.persist != null) add("moving")
            if (motion?.exit != null) add("leaving")
        }
        val overlaps = phases.filter { it in priority }.groupBy { priority.getValue(it) }
        for ((earlier, shared) in overlaps) {
            add("$earlier takes priority over ${plugin.name} for ${shared.joinToString(" and ")} text. Move ${plugin.name} above $earlier to switch.")
        }
        for (phase in phases) priority.getOrPut(phase) { plugin.name }
        // Inherited fades can mask a later fade(), but shouldn't trigger a warning themselves.
        if (fallback?.enter != null) priority.getOrPut("entering") { plugin.name }
        if (fallback?.persist != null) priority.getOrPut("moving") { plugin.name }
        if (fallback?.exit != null) priority.getOrPut("leaving") { plugin.name }
    }
}

@Composable
internal fun PluginStack(
    catalogue: Map<String, MorphPlugin>,
    layers: List<Effect>,
    multiline: Boolean,
    onChange: (List<String>) -> Unit,
) {
    val plugins = layers.map { it.plugins.single() }
    val names = plugins.map { it.name }
    val ink = MaterialTheme.colors.onBackground
    val muted = ink.copy(alpha = .68f)
    var adding by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(layers.firstOrNull { it.dials.isNotEmpty() }?.plugins?.single()?.name) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Plugin stack", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            if (names.size < catalogue.size) Box {
                Pill("Add", true, Modifier.semantics { contentDescription = "Add plugin" }, leading = Symbol.Add) { adding = true }
                DropdownMenu(adding, { adding = false }, Modifier.heightIn(max = 360.dp).background(MaterialTheme.colors.background)) {
                    catalogue.values.filter { it.name !in names }.sortedBy { it.name }.forEach { plugin ->
                        DropdownMenuItem(onClick = {
                            adding = false
                            expanded = plugin.name
                            onChange(names + plugin.name)
                        }) {
                            Text(plugin.name, Modifier.weight(1f), fontFamily = DemoType.geistMono)
                            Spacer(Modifier.width(16.dp))
                            Text(plugin.role(), color = muted, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
        Text(if (names.isEmpty()) "No plugins. Add one to change the base motion."
            else "First matching motion wins. Decorations run alongside it.", color = muted, fontSize = 13.sp)
        for (note in stackGuidance(plugins, multiline)) {
            Text(note, Modifier.background(ink.copy(alpha = .1f), RoundedCornerShape(10.dp)).padding(12.dp),
                fontSize = 14.sp, lineHeight = 19.sp)
        }
        layers.forEachIndexed { index, layer -> key(names[index]) {
            val name = names[index]
            val open = expanded == name && layer.dials.isNotEmpty()
            fun move(to: Int) = onChange(names.toMutableList().apply { add(to, removeAt(index)) })
            Column {
                Divider(color = ink.copy(alpha = .15f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${index + 1}", Modifier.width(24.dp), fontFamily = DemoType.geistMono, color = muted, fontSize = 13.sp)
                    val toggle = if (layer.dials.isEmpty()) Modifier else Modifier
                        .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
                        .clickable(onClickLabel = "Toggle $name settings") { expanded = if (open) null else name }
                    Column(Modifier.weight(1f).then(toggle).padding(vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("$name()", Modifier.weight(1f, fill = false), fontFamily = DemoType.geistMono, fontSize = 15.sp)
                            if (layer.dials.isNotEmpty()) SymbolIcon(if (open) Symbol.ExpandLess else Symbol.ExpandMore, 20.dp)
                        }
                        Text(plugins[index].role(), fontSize = 13.sp, color = muted)
                    }
                    if (names.size > 1) {
                        StackButton(Symbol.ArrowUp, "Move $name up", index > 0) { move(index - 1) }
                        StackButton(Symbol.ArrowDown, "Move $name down", index < names.lastIndex) { move(index + 1) }
                    }
                    StackButton(Symbol.Close, "Remove $name") { onChange(names - name) }
                }
                if (open) layer.dials.forEach { DialSlider(it) }
            }
        } }
    }
}

@Composable
private fun StackButton(symbol: Symbol, label: String, enabled: Boolean = true, action: () -> Unit) {
    IconButton(action, Modifier.semantics { contentDescription = label }, enabled = enabled) {
        SymbolIcon(symbol, 22.dp)
    }
}
