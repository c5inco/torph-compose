package des.c5inco.torph.demo

import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import des.c5inco.torph.demo.screens.Gallery
import des.c5inco.torph.demo.screens.GalleryTheme
import des.c5inco.torph.demo.screens.blurDemos
import des.c5inco.torph.demo.screens.pluginDemos
import java.awt.datatransfer.StringSelection

fun main() = application {
    var selected by remember { mutableStateOf<String?>(null) }
    var theme by remember { mutableStateOf(GalleryTheme.Dark) }
    Window(onCloseRequest = ::exitApplication, title = "Torph",
        state = rememberWindowState(width = 1080.dp, height = 760.dp),
        onKeyEvent = {
            if (it.key == Key.Escape && it.type == KeyEventType.KeyDown && selected != null) {
                selected = null
                true
            } else false
        }) {
        Gallery(remember { pluginDemos() + blurDemos() }, theme, { theme = it }, selected, { selected = it })
    }
}

internal object DemoType {
    val geist = FontFamily(Font("geist.ttf"))
    val geistMono = FontFamily(Font("geist_mono.ttf"))
    val bitcountSingle = FontFamily(Font("bitcount_single.ttf"))
    val symbols = FontFamily(Font("material_symbols_rounded_300.ttf"))
}

@OptIn(ExperimentalComposeUiApi::class)
internal fun plainTextClipEntry(text: String): ClipEntry =
    ClipEntry(StringSelection(text))
