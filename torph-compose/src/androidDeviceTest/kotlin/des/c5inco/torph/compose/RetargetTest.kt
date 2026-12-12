package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.Segmentation
import des.c5inco.torph.plugins.OdometerTrend
import des.c5inco.torph.plugins.classic
import des.c5inco.torph.plugins.fade
import des.c5inco.torph.plugins.numbers
import des.c5inco.torph.plugins.odometer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

class RetargetTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var state: TextMorphState

    private fun start(plugins: List<MorphPlugin>?, test: () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            state.style = TextStyle(fontSize = 24.sp)
            state.options = MorphOptions(plugins = plugins, duration = 400.milliseconds, ease = MorphEase.Curve(MorphEasings.Linear))
            test()
        }
    }

    private fun change(value: String, plugins: List<MorphPlugin>? = state.options.plugins) {
        state.options = state.options.copy(plugins = plugins)
        state.text = value
        state.measure(Constraints(), LayoutDirection.Ltr)
    }

    @Test fun reverseRollKeepsBothVisibleDigits() = start(listOf(odometer())) {
        change("1"); change("5")
        state.live.single().stripProgress.snapTo(2.4f)
        change("2")
        val wheel = state.live.single()
        assertEquals(listOf("4", "3", "2"), wheel.strip!!.map { it.layoutInput.text.text })
        assertEquals(0.6f, wheel.stripProgress.value, 0.001f)
    }

    @Test fun retargetCurrentGlyphKeepsItsNeighbour() = start(listOf(odometer(OdometerTrend.Up))) {
        change("1"); change("5")
        state.live.single().stripProgress.snapTo(2.4f)
        change("3")
        val wheel = state.live.single()
        assertEquals("34567890123", wheel.strip!!.joinToString("") { it.layoutInput.text.text })
        assertEquals(0.4f, wheel.stripProgress.value, 0.001f)
    }

    @Test fun scaledSplit() = splitFrame { it.scale.snapTo(0.65f) }
    @Test fun offsetSplit() = splitFrame { it.x.offsetBy(33f); it.y.offsetBy(12f) }
    @Test fun bidiSplit() = splitFrame("שלום") { it.x.offsetBy(14f) }
    @Test fun groupSplit() = splitFrame("one two six seven", group = true) {}

    private fun splitFrame(prefix: String = "go", group: Boolean = false, adjust: (LiveSegment) -> Unit) = start(listOf(classic())) {
        change("")
        change("$prefix world")
        state.live.forEach { it.alpha.snapTo(0.8f) }
        val parent = state.live.single { it.segment.text == "world" }
        if (group) {
            assertTrue(parent.motion!!.originX < 0f)
        }
        adjust(parent)
        val before = pixels()
        change("$prefix worlds")
        assertEquals(5, state.live.count { it.segment.index in prefix.length + 1..prefix.length + 5 })
        val after = pixels()
        val ink = before.sumOf { it ushr 24 }
        val delta = before.indices.sumOf { abs((before[it] ushr 24) - (after[it] ushr 24)) }
        android.util.Log.i("SplitFrames", "$prefix group=$group delta=$delta ink=$ink")
        assertTrue("delta=$delta ink=$ink", ink > 0 && delta < ink * 0.02)
    }

    private fun pixels(): IntArray {
        val image = ImageBitmap(1200, 320)
        CanvasDrawScope().draw(state.layoutResult!!.layoutInput.density, LayoutDirection.Ltr, Canvas(image), Size(1200f, 320f)) {
            translate(80f, 80f) { state.drawLiveSegments(this) }
        }
        return IntArray(1200 * 320).also { image.readPixels(it) }
    }

    @Test fun legacyDigitLeavesThroughTextFade() = start(null) {
        change("7"); change("A", listOf(fade()))
        assertEquals(0f, state.live.single { it.exiting }.alpha.target, 0f)
    }

    @Test fun foreignWheelFadesWithItsStripFrozen() = start(listOf(odometer())) {
        change("1"); change("5")
        val wheel = state.live.single()
        wheel.stripProgress.snapTo(2.4f)
        change("6", listOf(numbers(), fade()))
        assertSame(wheel, state.live.single { it.exiting })
        assertNotNull(wheel.strip)
        assertEquals(2.4f, wheel.stripProgress.value, 0f)
        assertEquals(0f, wheel.alpha.target, 0f)
    }

    @Test fun throwingWholeRetriesSameInputWithDeferredLayout() = start(null) {
        change("old")
        val deferred = state.deferredLayout!!
        var fail = true
        val plugin = morphPlugin("once") { whole { value, ctx ->
            if (fail) { fail = false; error("once") }
            listOf(MorphSegment(ctx.id(), value.uppercase()))
        } }
        assertThrows(IllegalStateException::class.java) { change("new", listOf(plugin)) }
        assertSame(deferred, state.deferredLayout)
        change("new")
        assertEquals("NEW", state.layoutResult!!.layoutInput.text.text)
    }

    @Test fun listChangesRecutWithoutChangingRawText() = start(listOf(fade())) {
        var cuts = 0
        val upper = morphPlugin("upper") { whole { value, ctx ->
            cuts++
            listOf(MorphSegment(ctx.id(), value.uppercase()))
        } }
        change("hello", listOf(upper)); change("hello", listOf(upper))
        assertEquals(1, cuts)
        change("hello", listOf(fade()))
        assertEquals("hello", state.layoutResult!!.layoutInput.text.text)
        assertTrue(state.isAnimating)
    }

    @Test fun listAndPathChangesKeepLiveMotion() = start(listOf(fade())) {
        change("one day"); change("two days")
        val letters = morphPlugin("letters", extends = fade()) { letters = true }
        change("two days", listOf(letters))
        assertTrue(state.isAnimating)
        assertTrue(state.segments.all { it.text.length == 1 })
        change("two days", null)
        assertTrue(state.isAnimating)
        change("two days", listOf(fade()))
        assertTrue(state.isAnimating)
    }

    @Test fun ordinaryExitKeepsActiveGroupPivot() = start(listOf(classic())) {
        change("abcdef"); change("ghijkl")
        val last = state.live.single { it.segment.text == "l" }
        last.alpha.snapTo(0.6f)
        val pivot = last.motion!!.originX
        assertTrue(pivot < 0f)
        change("ghijk")
        assertTrue(last.exiting)
        assertEquals(pivot, last.motion!!.originX, 0f)
    }

    @Test fun exitRunKeepsVisibleWheels() = start(listOf(odometer())) {
        change("111111"); change("555555")
        state.live.forEach { it.stripProgress.snapTo(2.4f) }
        change("")
        assertEquals(6, state.live.size)
        assertTrue(state.live.all { it.exiting && it.strip != null && it.stripProgress.value == 2.4f })
    }

    @Test fun wordFallbackDoesNotConsumeCursor() = start(null) {
        val cursors = mutableListOf<Int?>()
        val plugin = morphPlugin("numeric") {
            claim { word, _ -> word.all { it.isDigit() } }
            segment { word, ctx -> cursors.add(ctx.cursor); listOf(MorphSegment(ctx.id(), word)) }
        }
        state.options = state.options.copy(segmentation = Segmentation.WORD, cursorIndex = 7)
        change("total 12", listOf(plugin)); change("total 13")
        assertEquals(listOf(1, 1), cursors)
        cursors.clear()
        change("total 14 15")
        assertEquals(listOf(null, null), cursors)
    }
}
