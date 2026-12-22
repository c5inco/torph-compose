package des.c5inco.torph.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RedrawIsolationTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun siblingRedrawDoesNotRedrawTheText() {
        var tick by mutableIntStateOf(0)
        var textDraws = 0
        rule.mainClock.autoAdvance = false
        rule.setContent {
            val state = rememberTextMorphState()
            Column {
                Spacer(Modifier.size(10.dp).drawBehind { drawRect(if (tick % 2 == 0) Color.Red else Color.Blue) })
                Spacer(Modifier.textMorph(state, "Hello world", TextStyle(fontSize = 24.sp)).drawBehind { textDraws++ })
            }
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        val settled = textDraws

        repeat(5) {
            tick++
            rule.mainClock.advanceTimeByFrame()
            rule.waitForIdle()
        }
        assertEquals("text redrawn by its sibling's redraws", settled, textDraws)
    }
}
