package des.c5inco.torph.demo.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import des.c5inco.torph.compose.MorphEase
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

private val ClaimsAll = setOf("words", "flap", "reveal", "lookalike", "redline")
private val WholeText = setOf("rows", "roll")

private fun MorphPlugin.disablesGrouping(): Boolean =
    runs?.let { it.enter == null && it.exit == null } == true

private fun MorphPlugin.handlesWhole(multiline: Boolean): Boolean =
    name in WholeText || (multiline && name == "redline")

private fun MorphPlugin.hasTextEnterOrExit(): Boolean =
    animate[MorphKinds.TEXT]?.let { it.enter != null || it.exit != null } == true

internal fun leadingSpring(plugins: List<MorphPlugin>, multiline: Boolean): MorphEase.Spring? {
    val whole = plugins.firstOrNull { it.handlesWhole(multiline) }
    if (whole != null && whole.name != "redline") return null
    for (plugin in plugins) {
        if (plugin.ease != null) return plugin.ease as? MorphEase.Spring
        if (plugin.hasTextEnterOrExit()) return null
    }
    return null
}

private fun MorphPlugin.mustFollow(earlier: MorphPlugin, multiline: Boolean): Boolean {
    if (name in WholeText || name == "odometer") return false
    if (multiline && name == "redline") return earlier.name == "groups"
    val keepsNonClaimMatcher = name !in ClaimsAll &&
        name !in setOf("numbers", "groups", "words", "tokens")
    return when (earlier.name) {
        "odometer" -> name != "groups" && name != "fade"
        "groups" -> disablesGrouping()
        "numbers" -> name != "groups" && name != "fade"
        "tokens" -> name in ClaimsAll || keepsNonClaimMatcher
        "words" -> keepsNonClaimMatcher
        else -> false
    }
}

private fun formatNames(names: List<String>): String = when (names.size) {
    0 -> ""
    1 -> names[0]
    2 -> "${names[0]} and ${names[1]}"
    else -> "${names.dropLast(1).joinToString(", ")}, and ${names.last()}"
}

internal data class StackPlacement(val names: List<String>, val note: String?)

internal fun insertPlugin(
    existing: List<MorphPlugin>,
    added: MorphPlugin,
    multiline: Boolean,
): StackPlacement {
    if (existing.isEmpty()) return StackPlacement(listOf(added.name), null)
    val names = existing.map { it.name }
    val blockedByWholeText = existing.any { it.name in WholeText }
    val blockedByWhole = existing.any { it.handlesWhole(multiline) }

    if (added.name == "scale" || added.name == "trend") {
        val textWinner = existing.firstOrNull { it.hasTextEnterOrExit() }?.name
        val note = when {
            added.name == "trend" && existing.any { it.name == "odometer" } ->
                "Placed trend at the bottom so it decorates without claiming numbers ahead of odometer."
            added.name == "scale" && blockedByWholeText -> null
            added.name == "scale" && (textWinner == "inflate" || textWinner == "smoke") ->
                "Placed scale at the bottom. Decorations run alongside earlier motion, though $textWinner's scale keyframes take precedence on text."
            added.name == "scale" && textWinner == "stamp" ->
                "Placed scale at the bottom. Decorations run alongside earlier motion, though stamp's enter scale keyframes take precedence."
            else -> "Placed ${added.name} at the bottom. Decorations run alongside the motion above them."
        }
        return StackPlacement(names + added.name, note)
    }

    if (added.name == "countup") {
        val note = when {
            blockedByWholeText -> null
            existing.any { it.name == "odometer" } ->
                "Placed countup at the bottom so counting runs without claiming numbers ahead of odometer."
            else ->
                "Placed countup at the bottom. Counting steps run from any slot without overriding earlier motion."
        }
        return StackPlacement(names + added.name, note)
    }

    val blocker = existing.indexOfFirst { p ->
        (added.hasTextEnterOrExit() && p.hasTextEnterOrExit()) ||
            (added.name in ClaimsAll && p.name in ClaimsAll)
    }
    val searchEnd = if (blocker >= 0) blocker else existing.size
    val barriers = existing.take(searchEnd).withIndex().filter { (_, p) -> added.mustFollow(p, multiline) }
    val index = if (barriers.isEmpty()) 0 else barriers.last().index + 1
    val keptAbove = barriers.map { it.value.name }.distinct()

    val placed = names.toMutableList().apply { add(index, added.name) }
    val note = when {
        blockedByWhole -> null
        keptAbove.isNotEmpty() -> when (keptAbove.singleOrNull()) {
            "odometer" -> "Placed ${added.name} below odometer so odometer keeps rolling numbers first."
            "numbers" -> "Placed ${added.name} below numbers so numbers keeps matching digits first."
            "groups" -> "Placed ${added.name} below groups so groups keeps grouping replaced runs."
            "words", "tokens" -> "Placed ${added.name} below ${keptAbove.single()} so ${keptAbove.single()} keeps splitting text first."
            else -> "Placed ${added.name} below ${formatNames(keptAbove)} so they keep priority."
        }
        added.name == "odometer" -> {
            existing.firstOrNull { it.name in ClaimsAll || it.groupedDigits }?.let {
                "Placed odometer at the top so it rolls numbers before ${it.name} claims them."
            }
        }
        added.name == "numbers" -> {
            existing.firstOrNull { it.name in ClaimsAll }?.let {
                "Placed numbers at the top so it handles digits before ${it.name} claims every word."
            }
        }
        added.name == "groups" -> {
            existing.firstOrNull { it.disablesGrouping() }?.let {
                "Placed groups at the top so replaced runs group together before ${it.name} splits them."
            }
        }
        added.name == "tokens" -> {
            existing.firstOrNull { it.name in ClaimsAll }?.let {
                "Placed tokens at the top so it splits paths before ${it.name} claims every word."
            } ?: "Placed tokens at the top so it splits text before ${existing.first().name} animates it."
        }
        added.name == "words" -> {
            if (existing.none { it.name in ClaimsAll }) {
                "Placed words at the top so it splits text before ${existing.first().name} animates it."
            } else null
        }
        else -> null
    }
    return StackPlacement(placed, note)
}

// Show precedence, not a prediction of which segments a particular edit will produce.
internal fun stackGuidance(plugins: List<MorphPlugin>, multiline: Boolean): List<String> = buildList {
    val whole = plugins.firstOrNull { it.handlesWhole(multiline) }
    if (whole != null && whole.name != "redline") {
        if (plugins.any { it != whole && it.name != "trend" }) {
            add("${whole.name} handles the whole value. Remove it to use individual word or digit effects.")
        }
        return@buildList
    }
    if (whole?.name == "redline") {
        plugins.firstOrNull { it.name in WholeText }?.let {
            add("Move ${it.name} above redline to handle multiline text first.")
        }
        plugins.firstOrNull { it != whole && (it.name in ClaimsAll || it.name == "tokens" || it.name == "numbers") }?.let {
            add("Remove redline to let ${it.name} match words in multiline text.")
        }
    }
    val groups = plugins.indexOfFirst { it.name == "groups" }
    if (groups > 0) {
        plugins.take(groups).firstOrNull { it.disablesGrouping() }?.let {
            add("${it.name} animates segments individually. Move groups above ${it.name} to group replacements.")
        }
    }
    val cutter = whole ?: plugins.firstOrNull { it.name in ClaimsAll || it.groupedDigits }
    if (cutter != null && cutter.name != "odometer" && plugins.any { it.name == "odometer" }) {
        if (whole != null) add("Remove redline to roll digits in multiline text.")
        else add("${cutter.name} can claim numbers first. Move odometer above it to roll digits.")
    }
    val first = plugins.indexOfFirst { it.name in ClaimsAll }
    if (whole == null && first >= 0) {
        val blocked = plugins.drop(first + 1).firstOrNull {
            it.name in ClaimsAll || it.name == "tokens" || it.name == "numbers"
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
        for (phase in phases) priority.putIfAbsent(phase, plugin.name)
        // Inherited fades can mask a later fade(), but shouldn't trigger a warning themselves.
        if (fallback?.enter != null) priority.putIfAbsent("entering", plugin.name)
        if (fallback?.persist != null) priority.putIfAbsent("moving", plugin.name)
        if (fallback?.exit != null) priority.putIfAbsent("leaving", plugin.name)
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
    var placementNote by rememberSaveable { mutableStateOf<String?>(null) }
    var noteMultiline by rememberSaveable { mutableStateOf(multiline) }
    LaunchedEffect(multiline) {
        if (noteMultiline != multiline) {
            placementNote = null
            noteMultiline = multiline
        }
    }
    val activePlacementNote = placementNote?.takeIf { noteMultiline == multiline }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Plugin stack", Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            if (names.size < catalogue.size) Box {
                Pill("Add", true, Modifier.semantics { contentDescription = "Add plugin" }, leading = Symbol.Add) { adding = true }
                DropdownMenu(adding, { adding = false }, Modifier.heightIn(max = 360.dp).background(MaterialTheme.colors.background)) {
                    catalogue.values.filter { it.name !in names }.sortedBy { it.name }.forEach { plugin ->
                        DropdownMenuItem(onClick = {
                            val placement = insertPlugin(plugins, plugin, multiline)
                            adding = false
                            expanded = plugin.name
                            placementNote = placement.note
                            noteMultiline = multiline
                            onChange(placement.names)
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
        activePlacementNote?.let { note ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .border(1.dp, ink.copy(alpha = .2f), RoundedCornerShape(10.dp))
                    .padding(start = 12.dp, top = 6.dp, end = 4.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    note,
                    Modifier.weight(1f).padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    color = ink.copy(alpha = .85f),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
                IconButton(
                    { placementNote = null },
                    Modifier.semantics { contentDescription = "Dismiss placement note" },
                ) {
                    SymbolIcon(Symbol.Close, 18.dp, muted)
                }
            }
        }
        for (note in stackGuidance(plugins, multiline)) {
            Text(note, Modifier.background(ink.copy(alpha = .1f), RoundedCornerShape(10.dp)).padding(12.dp),
                fontSize = 14.sp, lineHeight = 19.sp)
        }
        layers.forEachIndexed { index, layer -> key(names[index]) {
            val name = names[index]
            val open = expanded == name && layer.dials.isNotEmpty()
            fun move(to: Int) {
                placementNote = null
                onChange(names.toMutableList().apply { add(to, removeAt(index)) })
            }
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
                    StackButton(Symbol.Close, "Remove $name") {
                        placementNote = null
                        onChange(names - name)
                    }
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
