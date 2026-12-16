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
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.demo.Caption
import des.c5inco.torph.demo.CodeBlock
import des.c5inco.torph.demo.Gap
import des.c5inco.torph.demo.SectionTitle
import des.c5inco.torph.demo.Stage
import des.c5inco.torph.demo.ToggleRow
import android.os.Build
import kotlinx.coroutines.delay

internal val demos = pluginDemos() + if (Build.VERSION.SDK_INT >= 31) blurDemos() else emptyList()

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
    Stage(if (demo.font == PreviewFont.GeistMono && '\n' in demo.values.first()) 144 else if ('\n' in demo.values.first()) 104 else 64) {
        TextMorph(
            text = demo.values[index],
            locale = demo.locale ?: androidx.compose.ui.text.intl.Locale.current,
            style = when {
                demo.name == "redline" -> MaterialTheme.typography.bodySmall
                demo.font != PreviewFont.Geist -> MaterialTheme.typography.titleLarge
                demo.values.any { it.length > 20 && '\n' !in it } -> MaterialTheme.typography.titleLarge
                else -> MaterialTheme.typography.headlineMedium
            }.copy(fontFamily = demo.font.family),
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
