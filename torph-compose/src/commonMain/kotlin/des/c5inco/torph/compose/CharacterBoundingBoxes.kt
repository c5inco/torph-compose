package des.c5inco.torph.compose

import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange

internal expect fun fillCharacterBoundingBoxes(
    full: TextLayoutResult,
    range: TextRange,
    array: FloatArray,
    arrayStart: Int,
)
