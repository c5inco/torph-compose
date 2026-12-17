package des.c5inco.torph.demo

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.activity.compose.LocalActivity
import androidx.core.view.WindowCompat
import des.c5inco.torph.compose.rememberReducedMotion
import des.c5inco.torph.demo.screens.Gallery
import des.c5inco.torph.demo.screens.GalleryTheme
import des.c5inco.torph.demo.screens.demos
import des.c5inco.torph.demo.screens.navigationTransform
import des.c5inco.torph.demo.screens.DebugScreen
import des.c5inco.torph.demo.screens.InterruptionScreen
import des.c5inco.torph.demo.screens.MultiLineScreen
import des.c5inco.torph.demo.screens.NumbersScreen
import des.c5inco.torph.demo.screens.PerfScreen
import des.c5inco.torph.demo.screens.PlaygroundScreen
import des.c5inco.torph.demo.screens.PluginsScreen
import des.c5inco.torph.demo.screens.ScriptsScreen
import des.c5inco.torph.demo.screens.Symbol
import des.c5inco.torph.demo.screens.SymbolIcon
import des.c5inco.torph.demo.screens.TypingScreen

enum class Screen(val title: String, val blurb: String) {
    Playground("Playground", "Type anything; tune duration, easing, springs, scale and numbers."),
    Numbers("Numbers", "Place-value rolling, locales, decimals."),
    Typing("Typing", "cursorIndex keeps digits in place while you edit."),
    MultiLine("Multi-line", "Wrapped paragraphs re-flow with measured line breaks."),
    Scripts("Scripts", "Arabic, Devanagari, Thai: grapheme vs word vs auto segmentation."),
    Plugins("Plugins", "Compare numbers, odometer, mask, slot and other plugins."),
    Interruption("Interruption", "Rapid updates retarget mid-flight with velocity preserved."),
    Debug("Debug overlay", "Segment rects, ids, enter/exit colouring."),
    Perf("Perf", "50 / 200 / 1000 characters with a frame-time readout."),
}

private sealed interface Route {
    val depth: Int
    data object Gallery : Route { override val depth = 0 }
    data object Examples : Route { override val depth = 1 }
    data class Detail(val screen: Screen) : Route { override val depth = 2 }
}

@Composable
fun DemoApp(initialScreen: Screen? = null) {
    var theme by rememberSaveable { mutableStateOf(GalleryTheme.Dark) }
    val dark = theme.isDark(isSystemInDarkTheme())
    val window = LocalActivity.current?.window
    val view = LocalView.current
    if (window != null) SideEffect {
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
    }
    val reduced = rememberReducedMotion()
    val scheme = if (dark) darkColorScheme(primary = Color.White, background = Color.Black, surface = Color.Black)
        else lightColorScheme(primary = Color.Black, background = Color.White, surface = Color.White)
    MaterialTheme(colorScheme = scheme, typography = DemoType.typography) {
        var screen by rememberSaveable { mutableStateOf(initialScreen) }
        var examples by rememberSaveable { mutableStateOf(false) }
        var selected by rememberSaveable { mutableStateOf<String?>(null) }
        val holder = rememberSaveableStateHolder()
        BackHandler(screen != null || examples || selected != null) {
            when {
                screen != null -> screen = null
                examples -> examples = false
                else -> selected = null
            }
        }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val detail = screen
            val route: Route = when {
                detail != null -> Route.Detail(detail)
                examples -> Route.Examples
                else -> Route.Gallery
            }
            AnimatedContent(
                targetState = route,
                modifier = Modifier.fillMaxSize().clipToBounds(),
                transitionSpec = {
                    navigationTransform(forward = targetState.depth > initialState.depth, reduced = reduced)
                },
                label = "app-navigation",
            ) { current ->
                when (current) {
                    Route.Gallery -> holder.SaveableStateProvider("gallery") {
                        Gallery(demos, theme, { theme = it },
                            selected, { selected = it }, Modifier.safeDrawingPadding(), onExamples = { examples = true })
                    }
                    Route.Examples -> Home(onOpen = { screen = it }, onBack = { examples = false })
                    is Route.Detail -> Detail(current.screen, onBack = { screen = null })
                }
            }
        }
    }
}

@Composable
private fun BackButton(onBack: () -> Unit) {
    IconButton(onBack, Modifier.semantics { contentDescription = "Back" }) {
        SymbolIcon(Symbol.ArrowBack, color = LocalContentColor.current)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Home(onOpen: (Screen) -> Unit, onBack: () -> Unit) {
    Scaffold(modifier = Modifier.fillMaxSize(), topBar = {
        TopAppBar(title = { Text("Examples") }, navigationIcon = {
            BackButton(onBack)
        })
    }) { padding ->
        LazyColumn(contentPadding = padding) {
            items(Screen.entries) { s ->
                ListItem(
                    headlineContent = { Text(s.title) },
                    supportingContent = { Text(s.blurb) },
                    modifier = Modifier.clickable { onOpen(s) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Detail(screen: Screen, onBack: () -> Unit) {
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text(screen.title) },
                navigationIcon = {
                    BackButton(onBack)
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(PaddingValues(horizontal = 16.dp, vertical = 8.dp)),
        ) {
            when (screen) {
                Screen.Playground -> PlaygroundScreen()
                Screen.Numbers -> NumbersScreen()
                Screen.Typing -> TypingScreen()
                Screen.MultiLine -> MultiLineScreen()
                Screen.Scripts -> ScriptsScreen()
                Screen.Plugins -> PluginsScreen()
                Screen.Interruption -> InterruptionScreen()
                Screen.Debug -> DebugScreen()
                Screen.Perf -> PerfScreen()
            }
            Spacer(Modifier.fillMaxWidth().height(32.dp))
        }
    }
}
