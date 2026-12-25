package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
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
import des.c5inco.torph.plugins.standard
import des.c5inco.torph.plugins.fade
import des.c5inco.torph.plugins.groups
import des.c5inco.torph.plugins.numbers
import des.c5inco.torph.plugins.odometer
import des.c5inco.torph.plugins.squash
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

class RetargetTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var state: TextMorphState

    private fun start(plugins: List<MorphPlugin>, test: () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        rule.runOnIdle {
            state.style = TextStyle(fontSize = 24.sp)
            state.options = MorphOptions(plugins = plugins, duration = 400.milliseconds, ease = MorphEase.Curve(MorphEasings.Linear))
            test()
        }
    }

    private fun change(value: String, plugins: List<MorphPlugin> = state.options.plugins) {
        state.options = state.options.copy(plugins = plugins)
        state.text = value
        state.measure(Constraints(), LayoutDirection.Ltr)
    }

    private fun springRoll(from: String, to: String) {
        start(listOf(odometer())) {
            state.options = state.options.copy(ease = MorphEase.Spring())
            change(from); change(to)
        }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(160)
    }

    @Test fun recutKeepsDownwardWheelAndItsChannels() {
        springRoll("9", "1")
        rule.runOnIdle {
            val wheel = state.ensurePreparedLive().single()
            val progress = wheel.stripProgress
            val value = progress.value
            val velocity = progress.velocityAt(state.lastFrameNanos)
            assertTrue(velocity > 0f)
            val x = wheel.x.value
            change("1", listOf(odometer(OdometerTrend.Up)))
            assertSame(wheel, state.ensurePreparedLive().single())
            assertEquals(MorphKinds.WHEEL_UP, wheel.segment.kind)
            assertEquals(x, wheel.x.value, 0f)
            assertEquals(value, progress.value, 0f)
            assertEquals(velocity, progress.velocityAt(state.lastFrameNanos), 0.001f)
        }
    }

    @Test fun idleRecutKeepsLiveBox() = start(listOf(odometer(OdometerTrend.Down))) {
        state.deferInitialPreparation = false
        change("7")
        val wheel = state.ensurePreparedLive().single()
        change("7", listOf(odometer(OdometerTrend.Up)))
        assertSame(wheel, state.ensurePreparedLive().single())
        assertEquals(MorphKinds.WHEEL_UP, wheel.segment.kind)
        assertFalse(state.isAnimating)
    }

    @Test fun recutSuppliesPreviousToNewCutter() = start(listOf(odometer())) {
        change("8"); change("3")
        val old = state.ensurePreparedLive().single().segment
        var previous: List<MorphSegment>? = null
        val cutter = morphPlugin("custom") {
            claim { _, _ -> true }
            segment { word, ctx -> previous = ctx.previous; listOf(MorphSegment(ctx.id(), word, kind = "new")) }
        }
        change("3", listOf(cutter))
        assertEquals(listOf(old), previous)
        assertEquals(old.id, state.ensurePreparedLive().single { !it.exiting }.segment.id)
    }

    @Test fun simultaneousEditRecutsUnchangedWords() = start(listOf(fade())) {
        change("keep one")
        change("keep two", listOf(morphPlugin("letters", extends = fade()) { letters = true }))
        assertEquals("keep two".map { it.toString() }, state.segments.map { it.text })
        change("keep six", listOf(fade()))
        assertEquals(listOf("k", "e", "e", "p", " ", "six"), state.segments.map { it.text })
    }

    @Test fun movingWordSplitsWithoutReentry() = recutFlight(false, false)
    @Test fun movingWordSplitsDuringEdit() = recutFlight(false, true)
    @Test fun movingLettersSurviveCoarserCut() = recutFlight(true, false)
    @Test fun movingLettersSurviveCoarserCutDuringEdit() = recutFlight(true, true)

    private fun recutFlight(coarser: Boolean, edit: Boolean) {
        val letters = morphPlugin("letters", extends = fade()) { letters = true }
        start(listOf(if (coarser) letters else fade())) {
            state.options = state.options.copy(ease = MorphEase.Spring())
            change("one keep"); change("keep one")
        }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(96)
        rule.runOnIdle {
            fun kept() = state.ensurePreparedLive().filter { !it.exiting && it.segment.index < 4 }.sortedBy { it.segment.index }
            val old = kept()
            val x = old.first().x.value
            val velocity = old.first().x.velocityAt(state.lastFrameNanos)
            assertTrue(abs(velocity) > 1f)
            val before = pixels()
            change(if (edit) "keep six" else "keep one", listOf(if (coarser) fade() else letters))
            val parts = kept()
            assertEquals(4, parts.size)
            if (coarser) assertEquals(old, parts)
            assertFalse(state.ensurePreparedLive().any { it.exiting && it.segment.text == "keep" })
            assertEquals(x, parts.first().x.value, 0.01f)
            for (part in parts) assertEquals(velocity, part.x.velocityAt(state.lastFrameNanos), 0.1f)
            assertFrame(before)
        }
    }

    @Test fun figureSplitKeepsVisibleInkAndChildren() = start(listOf(fade())) {
        change("pay $1,450")
        change("due $1,450")
        val before = pixels()
        change("due $1,450", listOf(numbers()))
        val digits = state.ensurePreparedLive().filter { !it.exiting && it.segment.index >= 4 }
        assertEquals(6, digits.size)
        assertTrue(digits.all { !it.entering && it.alpha.value == 1f })
        assertFrame(before)
        change("due $1,450", listOf(fade()))
        assertEquals(digits, state.ensurePreparedLive().filter { !it.exiting && it.segment.index >= 4 })
        assertFrame(before)
    }

    private fun assertFrame(before: IntArray) {
        val after = pixels()
        val ink = before.sumOf { it ushr 24 }
        val delta = before.indices.sumOf { abs((before[it] ushr 24) - (after[it] ushr 24)) }
        assertTrue("delta=$delta ink=$ink", ink > 0 && delta < ink * 0.02)
    }

    @Test fun secondSquashReorderPreservesTransformedInk() {
        start(listOf(squash())) {
            change("Red Green Blue"); change("Blue Red Green")
        }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(208)
        rule.runOnIdle {
            val m = state.ensurePreparedLive().first { it.segment.text == "R" && !it.exiting }.motion!!
            assertTrue(abs(m.rotation.value) > 1f && abs(m.scaleY.value - 1f) > 0.01f)
            val before = pixels()
            change("Green Blue Red")
            assertFrame(before)
        }
    }

    @Test fun repeatedMovesDoNotCompoundLetterOrigins() = start(listOf(morphPlugin("move") {
        letters = true
        text { persist { slide(); from(rotation = 12f) } }
    })) {
        change("Red Blue")
        repeat(4) { i ->
            change(if (i % 2 == 0) "Blue Red" else "Red Blue")
            val red = state.ensurePreparedLive().filter { !it.exiting && it.segment.text in listOf("R", "e", "d") && it.segment.index in
                (if (i % 2 == 0) 5..7 else 0..2) }
            assertEquals(3, red.size)
            val center = (red.minOf { it.cell.left } + red.maxOf { it.cell.right }) / 2f
            for (ls in red) assertEquals(center, ls.x.target + ls.width * ls.motion!!.originX, 0.1f)
        }
    }

    @Test fun tiltedRetargetKeepsLensAndPivotUntilRest() {
        start(listOf(morphPlugin("tilt") {
            text { persist {
                val left = target.x == 0f
                origin = if (left) TransformOrigin(0f, 0f) else TransformOrigin(1f, 1f)
                perspective(if (left) 500f else 100f)
                from { rotationY = 60f }
            } }
        })) { change("A B"); change("B A") }
        rule.mainClock.advanceTimeBy(80)
        val m = rule.runOnIdle {
            val motion = state.ensurePreparedLive().single { it.segment.text == "A" }.motion!!
            val lens = motion.projection!!
            val before = pixels()
            change("A B")
            assertSame(lens, motion.projection)
            assertEquals(1f, motion.originX, 0f)
            assertFrame(before)
            val a = state.ensurePreparedLive().single { it.segment.text == "A" }
            state.ensurePreparedLive().filter { it !== a }.forEach { it.alpha.snapTo(0f) }
            val ink = pixels()
            val pivot = 80f + a.x.value + a.width
            assertTrue(ink.indices.any { ink[it] != 0 && it % 1200 < pivot })
            assertFalse(ink.indices.any { ink[it] != 0 && it % 1200 > pivot + 1 })
            motion
        }
        rule.mainClock.advanceTimeBy(500)
        rule.runOnIdle { assertNull(m.projection) }
    }

    @Test fun idleKeyframedAxisKeepsRotatedPivotCompensation() = start(listOf(morphPlugin("pivot") {
        text { persist {
            origin = TransformOrigin(1f, 1f)
            keyframes { at(0f, offsetY = 0f); at(1f, offsetY = 0f) }
        } }
    })) {
        change("A B"); change("B A")
        val box = state.ensurePreparedLive().single { !it.exiting && it.segment.text == "A" }
        box.motion!!.originX = 0f
        box.motion!!.originY = 1f
        box.motion!!.rotation.snapTo(30f)
        box.y.snapTo(box.y.value)
        val y = box.y.value
        val before = pixels()
        change("A B")
        box.y.tick(0L)
        assertEquals(y + box.width / 2f, box.y.value, 0.01f)
        assertFrame(before)
    }

    @Test fun autoKeepsNeighbourDuringOvershoot() {
        springRoll("19", "20")
        rule.mainClock.advanceTimeBy(144)
        rule.runOnIdle {
            val unit = state.ensurePreparedLive().single { it.segment.index == 1 && !it.exiting }
            val progress = unit.stripProgress.value
            assertTrue(progress > 1f && progress < 2f)
            change("11")
            assertEquals("01", unit.strip!!.joinToString("") { it.layoutInput.text.text })
            assertEquals(progress - 1f, unit.stripProgress.value, 0.001f)
        }
    }

    @Test fun wordFallbackRetiresWheelKindBeforeNextExit() = start(listOf(odometer())) {
        state.options = state.options.copy(segmentation = Segmentation.WORD)
        change("7"); change("7", listOf(fade())); change("A")
        val seven = state.ensurePreparedLive().single { it.exiting && it.segment.text == "7" }
        assertNull(seven.segment.kind)
        assertEquals(0f, seven.alpha.target, 0f)
    }

    @Test fun paragraphCoarsensOnlyOversizedClaim() = start(listOf(odometer())) {
        val huge = "9".repeat(301)
        val prefix = "word ".repeat(151) + huge + " "
        change(prefix + "12"); change(prefix + "13")
        assertEquals(306, state.segments.size)
        assertTrue(state.segments.any { it.text == huge })
        assertNotNull(state.ensurePreparedLive().single { !it.exiting && it.segment.text == "3" }.strip)
    }

    @Test fun autoKeepsApproachingTarget() = start(listOf(odometer())) {
        change("10"); change("19")
        val wheel = state.ensurePreparedLive().single { it.segment.index == 1 }
        wheel.stripProgress.snapTo(4.4f)
        change("17")
        assertEquals(1, wheel.stripRoll)
        assertEquals("4567", wheel.strip!!.joinToString("") { it.layoutInput.text.text })
        assertEquals(0.4f, wheel.stripProgress.value, 0.001f)
    }

    @Test fun autoStopsOnNextVisibleGlyph() = start(listOf(odometer())) {
        change("1"); change("5")
        val wheel = state.ensurePreparedLive().single()
        wheel.stripProgress.snapTo(2.4f)
        change("4")
        assertEquals("34", wheel.strip!!.joinToString("") { it.layoutInput.text.text })
    }

    @Test fun springReversesAgainBeforeRowZero() {
        springRoll("0", "9")
        val wheel = rule.runOnIdle { state.ensurePreparedLive().single() }
        val progress = wheel.stripProgress
        rule.runOnIdle {
            val velocity = progress.velocityAt(state.lastFrameNanos)
            assertTrue(velocity > 0f)
            change("2")
            assertEquals(-velocity, progress.velocityAt(state.lastFrameNanos), 0.01f)
        }
        rule.mainClock.advanceTimeByFrame()
        rule.runOnIdle {
            val signed = progress.value
            val carried = progress.velocityAt(state.lastFrameNanos)
            assertTrue("progress=$signed velocity=$carried", signed in -0.99f..-0.01f && carried < 0f)
            val before = pixels()
            change("8")
            assertEquals("signed=$signed velocity=$carried", -signed, progress.value, 0.001f)
            assertEquals(-carried, progress.velocityAt(state.lastFrameNanos), 0.01f)
            assertEquals("67", wheel.strip!!.take(2).joinToString("") { it.layoutInput.text.text })
            assertArrayEquals(before, pixels())
        }
    }

    @Test fun changedGroupExtentPreservesFirstFrame() = start(listOf(standard())) {
        change("abcdefgh"); change("ijklmnop")
        state.ensurePreparedLive().filterNot { it.exiting }.forEach { it.alpha.snapTo(0.8f); it.scale.snapTo(0.65f) }
        val before = pixels()
        change("iQRSTUVW")
        val after = pixels()
        val delta = before.indices.sumOf { abs((before[it] ushr 24) - (after[it] ushr 24)) }
        android.util.Log.i("SplitFrames", "changed extent delta=$delta")
        assertTrue("delta=$delta", delta < before.sumOf { it ushr 24 } * 0.02)
    }

    @Test fun wordModeCapsClaimedFigures() = start(listOf(numbers())) {
        state.options = state.options.copy(segmentation = Segmentation.WORD)
        change("9".repeat(301))
        assertEquals(1, state.segments.size)
    }

    @Test fun longParagraphKeepsWheelWhenAlreadyOverCap() = start(listOf(odometer())) {
        val prefix = "word ".repeat(151)
        change(prefix + "12"); change(prefix + "13")
        assertNotNull(state.ensurePreparedLive().single { !it.exiting && it.segment.text == "3" }.strip)
    }

    @Test fun standardIntervalReplacesWheelHistory() = start(listOf(odometer())) {
        change("02"); change("12"); change("13")
        val original = state.ensurePreparedLive().single { !it.exiting && it.segment.text == "1" }
        assertEquals(MorphKinds.WHEEL_UP, original.motionKind)
        change("14", listOf(standard()))
        val one = state.ensurePreparedLive().single { !it.exiting && it.segment.text == "1" }
        assertSame(original, one)
        change("A", listOf(fade()))
        assertTrue(one in state.ensurePreparedLive() && one.exiting)
        assertEquals(0f, one.alpha.target, 0f)
    }

    @Test fun removedGetterIsNotReadOnRecovery() = start(listOf(fade())) {
        val broken = object : MorphPlugin {
            override val name = "broken"
            override val animate: Map<String, MotionHooks> get() = error("removed getter")
        }
        change("one"); change("two")
        assertThrows(IllegalStateException::class.java) { change("three", listOf(broken)) }
        change("four", listOf(fade()))
        assertEquals("four", state.ensurePreparedLive().filterNot { it.exiting }.sortedBy { it.cell.left }.joinToString("") { it.segment.text })
    }

    @Test fun rowCullingUsesEachDigitsBaseline() = start(listOf(odometer())) {
        state.options = state.options.copy(clip = MorphClip(overflow = 0.6f))
        change("1"); change("5")
        val wheel = state.ensurePreparedLive().single()
        assertNotNull(wheel.paragraphSlice)
        wheel.stripProgress.snapTo(2f)
        val reference = pixels()
        val strip = wheel.strip as WheelStrip
        val digits = List(10) { if (it == 1) state.textMeasurer.measure("1", TextStyle(fontSize = 4.sp)) else strip.row(it - 1) }
        wheel.strip = WheelStrip(1, strip.size, digits, 1)
        assertArrayEquals(reference, pixels())
    }

    @Test fun defaultWheelIncomingRowIsOpaque() = checkDefaultPair(0.25f)
    @Test fun defaultWheelOutgoingRowIsOpaque() = checkDefaultPair(0.75f)

    private fun checkDefaultPair(progress: Float) = start(listOf(odometer())) {
        state.style = state.style.copy(color = Color.Black)
        change("4"); change("5")
        val wheel = state.ensurePreparedLive().single()
        wheel.stripProgress.snapTo(progress)
        val actual = pixels()
        wheel.strip = wheel.strip!!.toList()
        assertArrayEquals(pixels(), actual)
    }

    @Test fun wideWheelKeepsShadowFromOutsideRow() = start(listOf(odometer())) {
        state.style = state.style.copy(color = Color.Black, shadow = Shadow(Color.Red, Offset(0f, 80f), 1f))
        state.options = state.options.copy(clip = MorphClip(overflow = 0.8f))
        change("1"); change("5")
        val wheel = state.ensurePreparedLive().single()
        wheel.stripProgress.snapTo(2f)
        val before = pixels()
        val strip = wheel.strip as WheelStrip
        val digits = List(10) { if (it == 1) strip.row(7) else strip.row(it - 1) }
        wheel.strip = WheelStrip(1, strip.size, digits, 1)
        assertFalse(before.contentEquals(pixels()))
    }

    @Test fun silentEnterDoesNotAcquireAnExitFade() = checkSilentHistory(false)
    @Test fun silentPersistDoesNotAcquireAnExitFade() = checkSilentHistory(true)

    private fun checkSilentHistory(persist: Boolean) = start(listOf(morphPlugin("silent") {
        kind("silent") {}
        whole { value, _ -> if (value.isEmpty()) emptyList() else listOf(MorphSegment("same", value, kind = "silent")) }
    })) {
        change(""); change("x")
        val box = state.ensurePreparedLive().single()
        if (persist) {
            change("y")
            assertSame(box, state.ensurePreparedLive().single())
        }
        change("", listOf(fade()))
        assertFalse(box in state.ensurePreparedLive())
    }

    @Test fun groupedArabicDigitsRollTogether() = start(listOf(odometer())) {
        change("١\u00a0٩٩٩"); change("٢\u00a0٠٠٠")
        val wheels = state.ensurePreparedLive().filter { it.strip != null }
        assertEquals(4, wheels.size)
        assertTrue(wheels.all { it.stripRoll == 1 && it.strip!!.last().layoutInput.text.text == it.segment.text })
    }

    @Test fun wideWheelRetargetCrossesIntegerContinuously() = start(listOf(odometer())) {
        state.options = state.options.copy(clip = MorphClip(overflow = 0.8f))
        change("1"); change("5")
        val wheel = state.ensurePreparedLive().single()
        wheel.stripProgress.snapTo(3.9f)
        change("6", listOf(morphPlugin("custom", extends = odometer()) {
            kind(MorphKinds.WHEEL_UP) { persist { slide() } }
        }))
        assertEquals(0.9f, wheel.stripProgress.value, 0.001f)
        wheel.stripProgress.snapTo(0.99999f)
        assertFrameAfterCrossing(wheel, pixels())
    }

    private fun assertFrameAfterCrossing(wheel: LiveSegment, before: IntArray) {
        wheel.stripProgress.snapTo(1.00001f)
        assertFrame(before)
    }

    @Test fun wideWheelSettlesWithoutDroppingInk() = start(listOf(odometer())) {
        state.style = state.style.copy(color = Color.Black, shadow = Shadow(Color.Red, Offset(0f, 72f), 3f))
        state.options = state.options.copy(clip = MorphClip(overflow = 0.8f))
        change("1"); change("5")
        val wheel = state.ensurePreparedLive().single()
        wheel.tick(0L)
        wheel.tick(399_999_999L)
        assertNotNull(wheel.strip)
        val before = pixels()
        wheel.tick(400_000_000L)
        assertNull(wheel.strip)
        val after = pixels()
        val delta = before.indices.sumOf { abs((before[it] ushr 24) - (after[it] ushr 24)) }
        val ink = after.sumOf { it ushr 24 }
        assertTrue("delta=$delta ink=$ink", ink > 0 && delta < ink * 0.02)
    }

    @Test fun wideWheelApproachesRestFromBothSides() = start(listOf(odometer())) {
        state.style = state.style.copy(color = Color.Black)
        state.options = state.options.copy(clip = MorphClip(overflow = 0.8f))
        change("1"); change("5")
        val wheel = state.ensurePreparedLive().single()
        wheel.stripProgress.snapTo(4f)
        val rest = pixels()
        val ink = rest.sumOf { it ushr 24 }
        for (progress in listOf(3.9999f, 4.0001f)) {
            wheel.stripProgress.snapTo(progress)
            val near = pixels()
            val delta = near.indices.sumOf { abs((near[it] ushr 24) - (rest[it] ushr 24)) }
            assertTrue("progress=$progress delta=$delta ink=$ink", ink > 0 && delta < ink * 0.02)
        }
    }

    @Test fun wideWheelShowsBothBandsUp() = checkBands("1", "5", true)
    @Test fun wideWheelShowsBothBandsDown() = checkBands("5", "1", true)
    @Test fun narrowWheelHidesBothBands() = checkBands("1", "5", false)

    private fun checkBands(from: String, to: String, wide: Boolean) = start(listOf(odometer())) {
        state.options = state.options.copy(clip = if (wide) MorphClip(overflow = 0.8f) else MorphClip.lineBox())
        change(from); change(to)
        val wheel = state.ensurePreparedLive().single()
        assertEquals(if (from < to) 1 else -1, wheel.stripRoll)
        wheel.stripProgress.snapTo(2f)
        val image = pixels()
        val top = 80 + wheel.cell.top.toInt()
        val bottom = 80 + wheel.cell.bottom.toInt()
        fun ink(start: Int, end: Int) = (start * 1200 until end * 1200).sumOf { image[it] ushr 24 }
        assertTrue(ink(top, bottom) > 0)
        assertEquals(wide, ink(0, top - 1) > 0)
        assertEquals(wide, ink(bottom + 1, 320) > 0)
    }

    @Test fun wideWheelRetainsBothNeighboursAcrossAnInteger() = start(listOf(odometer())) {
        state.options = state.options.copy(clip = MorphClip(overflow = 0.8f))
        change("1"); change("5")
        val wheel = state.ensurePreparedLive().single()
        for (row in listOf(-1f, 2f, 5f)) {
            wheel.stripProgress.snapTo(row - 0.0001f)
            val before = pixels()
            wheel.stripProgress.snapTo(row + 0.0001f)
            val after = pixels()
            val ink = before.sumOf { it ushr 24 }
            val delta = before.indices.sumOf { abs((before[it] ushr 24) - (after[it] ushr 24)) }
            assertTrue("row=$row delta=$delta ink=$ink", ink > 0 && delta < ink * 0.02)
        }
    }

    @Test fun reverseRollKeepsBothVisibleDigits() = start(listOf(odometer())) {
        change("1"); change("5")
        state.ensurePreparedLive().single().stripProgress.snapTo(2.4f)
        change("2")
        val wheel = state.ensurePreparedLive().single()
        assertEquals(listOf("4", "3", "2"), wheel.strip!!.map { it.layoutInput.text.text })
        assertEquals(0.6f, wheel.stripProgress.value, 0.001f)
    }

    @Test fun retargetCurrentGlyphKeepsItsNeighbour() = start(listOf(odometer(OdometerTrend.Up))) {
        change("1"); change("5")
        state.ensurePreparedLive().single().stripProgress.snapTo(2.4f)
        change("3")
        val wheel = state.ensurePreparedLive().single()
        assertEquals("34567890123", wheel.strip!!.joinToString("") { it.layoutInput.text.text })
        assertEquals(0.4f, wheel.stripProgress.value, 0.001f)
    }

    @Test fun scaledSplit() = splitFrame { it.scale.snapTo(0.65f) }
    @Test fun splitMidpointPreservesSharedInk() = start(listOf(fade())) {
        change(""); change("go MMMM")
        state.ensurePreparedLive().forEach { it.alpha.snapTo(1f) }
        change("go MMMMs")
        val progress = state.splitInk.single().progress
        val original = pixels().sumOf { it ushr 24 }
        progress.snapTo(0.5f)
        val midpoint = pixels().sumOf { it ushr 24 }
        assertEquals(original.toDouble(), midpoint.toDouble(), original * 0.03)
    }

    @androidx.test.filters.SdkSuppress(minSdkVersion = 31)
    @Test fun splitCopiesEffectInk() = checkSplitEffect(expectBlur = true)

    @androidx.test.filters.SdkSuppress(maxSdkVersion = 30)
    @Test fun splitCopiesEffectWithoutBlur() = checkSplitEffect(expectBlur = false)

    @Suppress("NewApi") // Deliberately request blur on both sides of the engine's SDK gate.
    private fun checkSplitEffect(expectBlur: Boolean) = start(listOf(morphPlugin("tint", extends = fade()) {
        text { enter { from { effect = 1f; blur = 4f }; draw { it.content(Color.Red) } } }
    })) {
        change(""); change("go world"); change("go worlds")
        val children = state.ensurePreparedLive().filter { it.split != null }
        assertEquals(5, children.size)
        for (child in children) {
            val motion = child.motion!!
            assertEquals(1f, motion.effect.value, 0f)
            if (expectBlur) assertNotNull(motion.blurred) else assertNull(motion.blurred)
            assertEquals(child.width, motion.painted!!.width, 0f)
        }
    }

    @Test fun splitKeepsInkOutsidePainterBox() = start(listOf(morphPlugin("offset", extends = fade()) {
        text { enter {
            if (segment.text == "world") {
                from { effect = 1f }
                draw { ink -> translate(400f, 0f) { ink.content() } }
            } else from { alpha = 0f }
        } }
    })) {
        change(""); change("go world")
        val before = pixels()
        assertTrue(before.indices.any { it % 1200 > 400 && before[it] != 0 })
        change("go worlds")
        assertFrame(before)
    }

    @Test fun splitPaintsSubstituteOnce() {
        var calls = 0
        start(listOf(morphPlugin("face", extends = fade()) {
            text { enter {
                if (segment.text == "world") {
                    from { effect = 1f }
                    draw(listOf("W")) { calls++; it.glyph(0) }
                }
            } }
        })) {
            change(""); change("go world"); change("go worlds")
            state.splitInk.single().progress.snapTo(0.5f)
            assertTrue(pixels().any { it != 0 })
            assertEquals(1, calls)
        }
    }

    @Test fun splitTracksRetargetedChildren() {
        start(listOf(fade())) { change("a office"); change("a much much longer office") }
        rule.mainClock.advanceTimeBy(116)
        rule.runOnIdle { change("a much much longer offices") }
        repeat(3) {
            rule.mainClock.advanceTimeByFrame()
            rule.runOnIdle {
                val ink = state.splitInk.single()
                val first = state.ensurePreparedLive().first { it.split === ink }
                assertEquals(first.x.value, ink.parent.x.value, 0.1f)
                assertEquals(first.y.value, ink.parent.y.value, 0.1f)
            }
        }
    }

    @Test fun splitFollowsSurvivorAfterDiscard() {
        val plugin = morphPlugin("discard", extends = fade()) {
            text { exit { discard() } }
        }
        start(listOf(plugin)) { change("i world") }
        rule.mainClock.advanceTimeByFrame()
        val offset = rule.runOnIdle {
            change("WWWWWW orlds")
            val ink = state.splitInk.single()
            ink.children.first { !it.exiting }.x.value - ink.parent.x.value
        }
        rule.mainClock.advanceTimeBy(48)
        rule.runOnIdle {
            val ink = state.splitInk.single()
            assertEquals(offset, ink.children.first { !it.exiting }.x.value - ink.parent.x.value, 0.1f)
        }
    }

    @Test fun splitReanchorsDuringRecut() {
        start(listOf(fade())) { change("a office"); change("a much much longer office") }
        rule.mainClock.advanceTimeBy(116)
        rule.runOnIdle { change("a much much longer offices") }
        rule.mainClock.advanceTimeByFrame()
        val offset = rule.runOnIdle {
            change("a much much longer ices")
            val ink = state.splitInk.single()
            assertTrue(ink.children.first().exiting)
            ink.children.first { !it.exiting }.x.value - ink.parent.x.value
        }
        rule.mainClock.advanceTimeBy(32)
        rule.runOnIdle {
            val ink = state.splitInk.single()
            assertEquals(offset, ink.children.first { !it.exiting }.x.value - ink.parent.x.value, 0.1f)
        }
    }

    @Test fun splitWithoutSurvivorsExitsAsAWord() = start(listOf(morphPlugin("turn", extends = fade()) {
        text { exit { to { alpha = 0f; rotation = 30f } } }
    })) {
        change("go world"); change("go worlds")
        val word = state.splitInk.single().parent
        change("go")
        assertTrue(state.splitInk.isEmpty())
        assertTrue(word in state.ensurePreparedLive() && word.exiting && word.alpha.target == 0f)
        assertEquals(30f, word.motion!!.rotation.target, 0f)
    }

    @Test fun retiringLastSplitChildMidHandoffDoesNotRestoreDiscardedInk() {
        val dropW = morphPlugin("drop-w", extends = fade()) {
            text {
                exit {
                    if (segment.text == "w") discard() else to { alpha = 0f }
                }
            }
        }
        start(listOf(dropW)) { change("i world"); change("WWWWWW orlds") }
        rule.mainClock.advanceTimeBy(32)
        rule.runOnIdle {
            val ink = state.splitInk.single()
            assertTrue("handoff should be in progress", ink.progress.value > 0.2f && ink.progress.value < 0.8f)
            assertTrue("discarded 'w' should not be in split children", ink.children.none { it.segment.text == "w" })
            val before = pixels()
            change("WWWWWW")
            assertTrue("already-visible split should remain active to finish handoff", state.splitInk.isNotEmpty())
            assertFrame(before)
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.runOnIdle {
            assertTrue("split handoff should finish and clear", state.splitInk.isEmpty())
            assertTrue("all exiting children should settle and clear", state.ensurePreparedLive().none { it.exiting })
        }
    }

    @Test fun splitAdvancesMovingParent() {
        start(listOf(fade())) {
            state.options = state.options.copy(ease = MorphEase.Spring())
            change("i office"); change("longer office")
        }
        rule.mainClock.advanceTimeBy(80)
        val x = rule.runOnIdle {
            change("longer offices")
            state.splitInk.single().parent.x.value
        }
        rule.mainClock.advanceTimeBy(32)
        rule.runOnIdle {
            assertTrue(state.splitInk.single().parent.x.value > x)
            val before = pixels()
            change("longer officer")
            assertFrame(before)
        }
    }
    @Test fun splitKeepsMovingLigatureInk() = start(listOf(fade())) {
        change("the office"); change("our office")
        state.ensurePreparedLive().single { it.segment.text == "office" }.x.offsetBy(18f)
        val before = pixels()
        change("our offices")
        assertFrame(before)
    }
    @Test fun offsetSplit() = splitFrame { it.x.offsetBy(33f); it.y.offsetBy(12f) }
    @Test fun bidiSplit() = splitFrame("שלום") { it.x.offsetBy(14f) }
    @Test fun groupSplit() = splitFrame("one two six seven", group = true) {}

    private fun splitFrame(prefix: String = "go", group: Boolean = false, adjust: (LiveSegment) -> Unit) = start(listOf(standard())) {
        change("")
        change("$prefix world")
        state.ensurePreparedLive().forEach { it.alpha.snapTo(0.8f) }
        val parent = state.ensurePreparedLive().single { it.segment.text == "world" }
        if (group) {
            assertTrue(parent.motion!!.originX < 0f)
        }
        adjust(parent)
        val before = pixels()
        change("$prefix worlds")
        assertEquals(5, state.ensurePreparedLive().count { it.segment.index in prefix.length + 1..prefix.length + 5 })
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

    @Test fun continuousPainterRetainsProgress() {
        start(listOf(morphPlugin("continuous", extends = fade()) {
            text { persist {
                from { effect = 1f }
                draw { ink -> translate(30f * ink.amount, 0f) { ink.content() } }
            } }
        })) { change("i keep"); change("WWWWWW keep") }
        rule.mainClock.advanceTimeBy(160)
        rule.runOnIdle {
            val effect = state.ensurePreparedLive().single { it.segment.text == "keep" }.motion!!.effect
            val amount = effect.value
            assertTrue(amount in 0.5f..0.8f)
            val before = pixels()
            change("WW keep")
            assertEquals(amount, effect.value, 0f)
            assertFrame(before)
        }
    }

    @Test fun revealRetarget() = face(des.c5inco.torph.plugins.reveal(), 64)
    @Test fun flapRetarget() = face(des.c5inco.torph.plugins.flap(), 112)
    @Test fun lookalikeRetarget() = face(des.c5inco.torph.plugins.lookalike(listOf("ABCDEFGH")), 64)

    private fun face(plugin: MorphPlugin, time: Long) {
        start(listOf(plugin)) { change("A"); change("G") }
        rule.mainClock.advanceTimeBy(time)
        rule.runOnIdle {
            val before = pixels()
            val shown = state.ensurePreparedLive().single().motion!!.painted!!.displayed
            assertNotEquals("G", shown)
            change("H")
            assertFrame(before)
            assertEquals(shown, state.ensurePreparedLive().single().motion!!.painted!!.displayed)
        }
    }

    @Test fun throwingPainterSnapsAndIsNotRetried() = start(listOf(morphPlugin("bad") {
        text { enter { from { effect = 1f }; draw { error("broken ink") } } }
    })) {
        change(""); change("b")
        assertThrows(IllegalStateException::class.java) { pixels() }
        assertFalse(state.isAnimating)
        assertTrue(pixels().any { it != 0 })
        assertEquals("b", state.ensurePreparedLive().single().segment.text)
        change("c", listOf(fade()))
        assertTrue(state.isAnimating)
    }

    @Test fun attachedArabicFiguresKeepTheirWheels() = start(listOf(odometer())) {
        for (pattern in listOf("#ر.س", "س#", "دج#")) {
            change(pattern.replace("#", "١٢٣")); change(pattern.replace("#", "١٢٤"))
            val boxes = state.ensurePreparedLive().filterNot { it.exiting }
            val digit = boxes.single { it.segment.text == "٤" }
            assertEquals(listOf("٣", "٤"), digit.strip!!.map { it.layoutInput.text.text })
            if (pattern == "دج#") assertTrue(boxes.any { it.segment.text == "دج" })
        }
    }

    @Test fun groupedExitFollowsSurvivingDigits() = start(listOf(odometer())) {
        change("1\u00a0234"); change("987")
        val leading = state.ensurePreparedLive().single { it.exiting && it.segment.text == "1" }
        assertTrue(leading.motion!!.slot!!.moverY.target > 0f)
    }

    @Test fun scriptChangeThenContinue() = interruptScriptChange("8")
    @Test fun scriptChangeThenReverse() = interruptScriptChange("0")

    private fun interruptScriptChange(target: String) = start(listOf(odometer())) {
        change("3"); change("7")
        val wheel = state.ensurePreparedLive().single()
        wheel.stripProgress.snapTo(2.4f)
        change("٦")
        wheel.stripProgress.snapTo(0.7f)
        val before = pixels()
        change(target)
        assertFrame(before)
    }

    @Test fun adjacentScriptChangeSwitchesFaceWithoutExtraTurn() = start(listOf(odometer())) {
        change("3"); change("7")
        val ls = state.ensurePreparedLive().single()
        ls.stripProgress.snapTo(2.4f)
        change("٦")
        assertEquals(1f, ls.stripProgress.target, 0f)
        assertEquals(0.4f, ls.stripProgress.value, 0.001f)
        assertEquals(listOf("5", "٦"), ls.strip!!.map { it.layoutInput.text.text })
    }

    @Test fun reversedWheelPreservesArabicRows() = start(listOf(odometer())) {
        change("١"); change("٥")
        state.ensurePreparedLive().single().stripProgress.snapTo(1.4f)
        change("0")
        val rows = state.ensurePreparedLive().single().strip!!.map { it.layoutInput.text.text }
        assertEquals(listOf("٣", "٢", "1", "0"), rows)
    }

    @Test fun recutContinuesWheel() = start(listOf(odometer())) {
        change("1"); change("5")
        state.ensurePreparedLive().single().stripProgress.snapTo(1.4f)
        val before = pixels()
        change("9", listOf(odometer(), fade()))
        assertFrame(before)
        val digit = state.ensurePreparedLive().single()
        assertEquals(0.4f, digit.stripProgress.value, 0.001f)
        assertEquals("23456789", digit.strip!!.joinToString("") { it.layoutInput.text.text })
    }

    @Test fun recutReverseKeepsWheel() = start(listOf(odometer())) {
        change("1"); change("5")
        state.ensurePreparedLive().single().stripProgress.snapTo(1.4f)
        val before = pixels()
        change("0", listOf(odometer(), fade()))
        assertFrame(before)
        val digit = state.ensurePreparedLive().single()
        assertEquals(0.6f, digit.stripProgress.value, 0.001f)
        assertEquals("3210", digit.strip!!.joinToString("") { it.layoutInput.text.text })
    }

    @Test fun recutExitKeepsWheel() = start(listOf(odometer())) {
        change("1"); change("5")
        state.ensurePreparedLive().single().stripProgress.snapTo(1.4f)
        val before = pixels()
        change("", listOf(odometer(), fade()))
        assertFrame(before)
    }

    @Test fun standardDigitLeavesThroughTextFade() = start(listOf(standard())) {
        change("7"); change("A", listOf(fade()))
        assertEquals(0f, state.ensurePreparedLive().single { it.exiting }.alpha.target, 0f)
    }

    @Test fun foreignWheelFadesWithItsStripFrozen() = start(listOf(odometer())) {
        change("1"); change("5")
        val wheel = state.ensurePreparedLive().single()
        wheel.stripProgress.snapTo(2.4f)
        change("6", listOf(numbers(), fade()))
        assertSame(wheel, state.ensurePreparedLive().single { it.exiting })
        assertNotNull(wheel.strip)
        assertEquals(2.4f, wheel.stripProgress.value, 0f)
        assertEquals(0f, wheel.alpha.target, 0f)
    }

    @Test fun throwingWholeRetriesSameInputWithDeferredLayout() = start(defaultPlugins) {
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

    @Test fun pluginListChangesKeepLiveMotion() = start(listOf(fade())) {
        change("one d"); change("longer d")
        val survivor = state.ensurePreparedLive().single { !it.exiting && it.segment.text == "d" }
        survivor.x.offsetBy(19f)
        val x = survivor.x.value
        fun checkPosition() {
            assertSame(survivor, state.ensurePreparedLive().single { !it.exiting && it.segment.text == "d" })
            assertEquals(x, survivor.x.value, 0.01f)
        }
        val letters = morphPlugin("letters", extends = fade()) { letters = true }
        change("longer d", listOf(letters))
        checkPosition()
        assertTrue(state.segments.all { it.text.length == 1 })
        change("longer d", defaultPlugins)
        checkPosition()
        change("longer d", listOf(fade()))
        checkPosition()
    }

    @Test fun ordinaryExitKeepsActiveGroupPivot() = start(listOf(standard())) {
        change("abcdef"); change("ghijkl")
        val last = state.ensurePreparedLive().single { it.segment.text == "l" }
        last.alpha.snapTo(0.6f)
        val pivot = last.motion!!.originX
        assertTrue(pivot < 0f)
        change("ghijk")
        assertTrue(last.exiting)
        assertEquals(pivot, last.motion!!.originX, 0f)
    }

    @Test fun exitRunKeepsVisibleWheels() = start(listOf(odometer(), groups())) {
        change("111111"); change("555555")
        state.ensurePreparedLive().forEach { it.stripProgress.snapTo(2.4f) }
        change("")
        assertEquals(6, state.ensurePreparedLive().size)
        assertTrue(state.ensurePreparedLive().all { it.exiting && it.strip != null && it.stripProgress.value == 2.4f })
    }

    @Test fun wordFallbackDoesNotConsumeCursor() = start(defaultPlugins) {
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
