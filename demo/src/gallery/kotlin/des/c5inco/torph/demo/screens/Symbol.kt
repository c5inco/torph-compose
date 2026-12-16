package des.c5inco.torph.demo.screens

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.LocalContentAlpha
import androidx.compose.material.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import des.c5inco.torph.demo.DemoType

// Material Symbols Rounded, static subset at wght 300, opsz 24, FILL 0, GRAD 0.
internal enum class Symbol(val glyph: String) {
    Replay("\uE042"), SwapHoriz("\uE8D4"), Repeat("\uE040"), Contrast("\uEB37"),
    ArrowBack("\uE5C4"), ArrowForward("\uE5C8"), Menu("\uE5D2"), Check("\uE668"),
    Add("\uE145"), Close("\uE5CD"), ArrowUp("\uE5D8"), ArrowDown("\uE5DB"),
    ExpandMore("\uE313"), ExpandLess("\uE316"),
}

@Composable
internal fun SymbolIcon(
    symbol: Symbol,
    size: Dp = 24.dp,
    color: Color = LocalContentColor.current.copy(alpha = LocalContentAlpha.current),
) {
    val icon = if (LocalLayoutDirection.current == LayoutDirection.Rtl) when (symbol) {
        Symbol.ArrowBack -> Symbol.ArrowForward
        Symbol.ArrowForward -> Symbol.ArrowBack
        else -> symbol
    } else symbol
    // Keep the font's extra ascent outside the icon box. The button supplies the spoken label.
    BasicText(icon.glyph, Modifier.size(size).clearAndSetSemantics {}.wrapContentSize(unbounded = true),
        style = TextStyle(color = color, fontFamily = DemoType.symbols, fontSize = with(LocalDensity.current) { size.toSp() }))
}
