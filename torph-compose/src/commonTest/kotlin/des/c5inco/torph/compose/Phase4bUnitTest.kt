package des.c5inco.torph.compose

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import des.c5inco.torph.core.ClaimContext
import des.c5inco.torph.core.MorphCutter
import des.c5inco.torph.core.MorphDiffResult
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.MorphSegmenter
import des.c5inco.torph.core.diffMorph
import des.c5inco.torph.core.isNumericWord
import des.c5inco.torph.core.segmentMorph
import des.c5inco.torph.plugins.OdometerTrend
import des.c5inco.torph.plugins.standard
import des.c5inco.torph.plugins.groups
import des.c5inco.torph.plugins.numbers
import des.c5inco.torph.plugins.odometer
import des.c5inco.torph.plugins.squash
import des.c5inco.torph.plugins.wave
import org.junit.Test
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * Unit tests for phase 4b: MorphPlugin extending MorphCutter, runs/groups(), upstream odometer()
 * wheel kinds and claiming, MorphPrepareContext.diff exposure, and shaping/keycap preservation.
 */
class Phase4bUnitTest {
    private val duration = 400.milliseconds
    private val linear = MorphEase.Curve(MorphEasings.Linear)
    private val cell = Rect(0f, 0f, 20f, 40f)

    @Test fun autoTrendUsesLocaleDecimalAndGroupingSymbols() {
        val plugins = listOf(odometer())
        for ((from, to) in listOf("1.450" to "998", "1.234.567" to "998.000", "1,95" to "1,8")) {
            val old = segmentMorph(from, Locale.GERMANY, MorphSegmenter, plugins)
            val diff = diffMorph(old, to, Locale.GERMANY, MorphSegmenter, plugins)
            assertEquals(setOf(MorphKinds.WHEEL_DOWN), diff.segments.mapNotNull { it.kind }.toSet(), from)
        }
    }

    @Test fun swissGroupingKeepsTheOdometerWheelHook() {
        val locale = Locale.forLanguageTag("de-CH")
        val plugins = listOf(odometer(), numbers())
        val from = "1’234.50"
        val to = "1’232.50"
        val old = segmentMorph(from, locale, MorphSegmenter, plugins)
        val diff = diffMorph(old, to, locale, MorphSegmenter, plugins)
        assertNull(diff.segments.single { it.text == "’" }.kind)
        val changed = diff.persist.single { it.was == "4" }
        assertEquals(MorphKinds.WHEEL_DOWN, changed.new.kind)
        val pipeline = MotionPipeline()
        pipeline.beginMorph(plugins, MorphPrepareContext(from, to, diff, duration, linear, locale = locale), em = 20f)
        try {
            val plan = pipeline.resolve(MorphPhase.PERSIST, changed.new, cell.topLeft, cell, cell.topLeft,
                index = 0, arriving = 0, leaving = 0, was = changed.was)
            assertEquals(listOf("4", "3", "2"), plan.strip?.glyphs)
        } finally {
            pipeline.endMorph()
        }
    }

    @Test fun autoKeepsLeadingDecimalSeparator() {
        val plugins = listOf(odometer())
        val old = segmentMorph("0.6", Locale.US, MorphSegmenter, plugins)
        val diff = diffMorph(old, ".5", Locale.US, MorphSegmenter, plugins)
        assertEquals(MorphKinds.WHEEL_DOWN, diff.segments.last().kind)
        assertFalse(plugins.single().claim(".", ClaimContext(Locale.US)))
    }

    @Test
    fun movedWordsKeepTheirSharedMotionAcrossReplacedSpaces() {
        val plugins = listOf(squash())
        val before = "Red Green Blue"
        val old = segmentMorph(before, Locale.US, MorphSegmenter, plugins)
        val diff = diffMorph(old, "Blue Red Green", Locale.US, MorphSegmenter, plugins)
        val runs = movedWordRuns(before, diff)
        assertEquals(listOf("Blue", "Red Green"), runs.map { range ->
            diff.text.substring(diff.persist[range.first].new.index, diff.persist[range.last].new.end)
        })
        val edited = diffMorph(old, "Blue Redder Green", Locale.US, MorphSegmenter, plugins)
        assertTrue(movedWordRuns(before, edited).none { range -> edited.persist[range.first].new.text == "R" })
    }

    @Test
    fun morphPluginExtendsMorphCutterAndExposesCuttingHooksViaDsl() {
        val cutter: MorphCutter = morphPlugin("custom-cutter") {
            letters = true
            maxShift = 12
            fold = { it.lowercase() }
            touches { it.contains('#') }
            claim { word, _ -> word.startsWith('#') }
            segment { word, ctx -> listOf(MorphSegment(ctx.id(word), word, kind = "tag")) }
            token { "#tag" }
            affinity { a, b -> if (a.startsWith('#') && b.startsWith('#')) 1.0 else null }
        }
        assertTrue(cutter.letters)
        assertEquals(12, cutter.maxShift)
        assertEquals("a", cutter.fold?.invoke("A"))
        assertEquals(true, cutter.touches("#hi"))
        assertEquals(false, cutter.touches("hi"))
        assertTrue(cutter.claim("#hi", ClaimContext(Locale.US)))
        assertEquals("#tag", cutter.token("#hi"))
        assertEquals(1.0, cutter.affinity("#a", "#b"))

        val segs = segmentMorph("#tag world", Locale.US, MorphSegmenter, listOf(cutter))
        assertEquals(listOf("#tag", " ", "w", "o", "r", "l", "d"), segs.map { it.text })
        assertEquals("tag", segs.first().kind)
    }

    @Test
    fun morphPrepareContextExposesMorphDiffResultPublicly() {
        var seenDiff: MorphDiffResult? = null
        val inspector = morphPlugin("inspector") {
            prepare { ctx ->
                seenDiff = ctx.diff
                ctx.diff.enter.size
            }
        }
        val old = segmentMorph("hello world", Locale.US, MorphSegmenter, listOf(standard()))
        val diff = diffMorph(old, "hello words", Locale.US, MorphSegmenter, listOf(standard()))
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(inspector), MorphPrepareContext("hello world", "hello words", diff, duration, linear))
        try {
            assertEquals(diff, seenDiff)
            assertEquals("hello words", seenDiff!!.text)
            assertTrue(seenDiff!!.splits.isNotEmpty())
        } finally {
            pipeline.endMorph()
        }
    }

    @Test
    fun standardIncludesNumbersGroupsAndFadeMatchingUpstream() {
        val c = standard()
        assertNotNull(c.runs, "standard() must include groups() runs")
        assertTrue(c.claim("$1,299", ClaimContext(Locale.US)), "standard() must claim numeric words via NumbersCutter")
        assertTrue(MorphKinds.DIGIT in c.kinds)
        assertTrue(MorphKinds.SYMBOL in c.kinds)
        assertTrue(MorphKinds.TEXT in c.kinds)
        assertEquals(groups(), groups())
        assertEquals("groups", groups().name)

        // groups() claims runs of 6 or more boxes, not 5.
        val five = List(5) { i -> MorphSegment("a$i", "a", i) }
        val six = List(6) { i -> MorphSegment("a$i", "a", i) }
        assertFalse(groups().runs!!.claim(five, MorphPhase.ENTER))
        assertTrue(groups().runs!!.claim(six, MorphPhase.ENTER))
        assertTrue(groups().runs!!.claim(six, MorphPhase.EXIT))
        assertTrue(c.runs!!.claim(six, MorphPhase.ENTER))
    }

    @Test fun odometerLeavesLongRunsToIndividualEffectsOrExplicitGroups() {
        val segs = List(6) { i -> MorphSegment("s$i", "a", i) }
        val diff = MorphDiffResult(emptyList(), segs, emptyList(), segs, emptyMap(), emptyMap(), emptyMap())
        val pipeline = MotionPipeline()
        fun checkRun(plugins: List<MorphPlugin>, owner: Int, offsetY: Float = 0f) {
            pipeline.beginMorph(plugins, MorphPrepareContext("", "aaaaaa", diff, duration, linear), em = 20f)
            try {
                assertEquals(owner, pipeline.claimRun(segs, MorphPhase.ENTER))
                assertEquals(owner, pipeline.claimRun(segs, MorphPhase.EXIT))
                if (owner == -1) {
                    val plan = pipeline.resolve(MorphPhase.ENTER, segs.first(), cell.topLeft, cell, cell.topLeft, 0, 6, 0)
                    assertEquals(0f, plan.alpha)
                    assertEquals(offsetY, plan.offsetY)
                    assertFalse(plan.hasScale)
                }
            } finally {
                pipeline.endMorph()
            }
        }
        checkRun(listOf(odometer()), -1)
        checkRun(listOf(odometer(), wave()), -1, offsetY = -12f)
        checkRun(listOf(odometer(), groups()), 1)
    }

    @Test
    fun groupsEnterAndExitScaleAboutRunCentreAndFadeWithUpstreamShares() {
        val segs = List(6) { i -> MorphSegment("s$i", "a", i) }
        val rects = List(6) { i -> Rect(i * 10f, 0f, (i + 1) * 10f, 20f) }
        val bounds = Rect(0f, 0f, 60f, 20f) // centre = (30, 10)
        val diff = MorphDiffResult(emptyList(), segs, emptyList(), segs, emptyMap(), emptyMap(), emptyMap())
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(groups()), MorphPrepareContext("", "aaaaaa", diff, duration, linear), em = 20f)
        try {
            val owner = pipeline.claimRun(segs, MorphPhase.ENTER)
            assertEquals(0, owner)
            // First box [0..10, 0..20]: centre (30, 10) => originX = (30 - 0)/10 = 3.0, originY = 0.5
            val first = pipeline.resolveRunMember(
                owner, MorphPhase.ENTER, segs[0], rects[0].topLeft, rects[0], rects[0].topLeft,
                index = 0, runSize = 6, runBounds = bounds, runRects = rects, runSegments = segs,
            )
            assertTrue(first.handled)
            assertEquals(0.8f, first.scale)
            assertEquals(0f, first.alpha)
            assertEquals(duration * 0.35, first.alphaDuration)
            assertEquals(LinearEase, first.alphaEase)
            assertEquals(TransformOrigin(3f, 0.5f), first.origin)

            // Last box [50..60, 0..20]: centre (30, 10) => originX = (30 - 50)/10 = -2.0, originY = 0.5
            val last = pipeline.resolveRunMember(
                owner, MorphPhase.ENTER, segs[5], rects[5].topLeft, rects[5], rects[5].topLeft,
                index = 5, runSize = 6, runBounds = bounds, runRects = rects, runSegments = segs,
            )
            assertEquals(TransformOrigin(-2f, 0.5f), last.origin)

            // Exit: scales to 0.8, fades over 0.45 * duration linearly, removeOnFade = true.
            val exitOwner = pipeline.claimRun(segs, MorphPhase.EXIT)
            assertEquals(0, exitOwner)
            val exitFirst = pipeline.resolveRunMember(
                exitOwner, MorphPhase.EXIT, segs[0], rects[0].topLeft, rects[0], rects[0].topLeft,
                index = 0, runSize = 6, runBounds = bounds, runRects = rects, runSegments = segs,
            )
            assertEquals(0.8f, exitFirst.scale)
            assertEquals(0f, exitFirst.alpha)
            assertEquals(duration * 0.45, exitFirst.alphaDuration)
            assertEquals(LinearEase, exitFirst.alphaEase)
            assertTrue(exitFirst.removeOnFade)
            assertEquals(TransformOrigin(3f, 0.5f), exitFirst.origin)
        } finally {
            pipeline.endMorph()
        }
    }

    @Test
    fun claimingARunWithNoHookHandsItBackInsteadOfFallingThroughToGroups() {
        val handBack = morphPlugin("keep") {
            runs {
                claim { _, _ -> true }
                // enter and exit left null: hands back to individual boxes, blocking groups()
            }
        }
        val segs = List(8) { i -> MorphSegment("s$i", "a", i) }
        val diff = MorphDiffResult(emptyList(), segs, emptyList(), segs, emptyMap(), emptyMap(), emptyMap())
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(handBack, groups()), MorphPrepareContext("", "aaaaaaaa", diff, duration, linear))
        try {
            assertEquals(-1, pipeline.claimRun(segs, MorphPhase.ENTER))
            assertEquals(-1, pipeline.claimRun(segs, MorphPhase.EXIT))
        } finally {
            pipeline.endMorph()
        }
    }

    @Test
    fun decorationsRunOnEachBoxOfAClaimedRunWithInRunTrueAndRunCounts() {
        val observed = ArrayList<String>()
        val marker = morphPlugin("marker") {
            decorate {
                enter { observed += "${segment.text}:$index/$arriving:$inRun:${delta}" }
                exit { observed += "-${segment.text}:$index/$leaving:$inRun" }
            }
        }
        val segs = List(6) { i -> MorphSegment("s$i", ('a' + i).toString(), i) }
        val rects = List(6) { i -> Rect(i * 10f, 0f, (i + 1) * 10f, 20f) }
        val bounds = Rect(0f, 0f, 60f, 20f)
        val diff = MorphDiffResult(emptyList(), segs, emptyList(), segs, emptyMap(), emptyMap(), emptyMap())
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(groups(), marker), MorphPrepareContext("", "abcdef", diff, duration, linear))
        try {
            val owner = pipeline.claimRun(segs, MorphPhase.ENTER)
            for (i in segs.indices) {
                pipeline.resolveRunMember(
                    owner, MorphPhase.ENTER, segs[i], rects[i].topLeft, rects[i], rects[i].topLeft,
                    index = i, runSize = segs.size, runBounds = bounds, runRects = rects, runSegments = segs,
                )
            }
            assertEquals("f:5/6:true:${Offset.Zero}", observed.last())
        } finally {
            pipeline.endMorph()
        }
    }

    @Test
    fun odometerKindsAndAffixesMatchUpstreamWheelKinds() {
        val odo = odometer()
        assertTrue(MorphKinds.WHEEL_UP in odo.kinds)
        assertTrue(MorphKinds.WHEEL_DOWN in odo.kinds)
        assertFalse("wheel-affix" in odo.kinds, "phase 3 stopgap wheel-affix must be removed")

        val initial = segmentMorph("$1,299", Locale.US, MorphSegmenter, listOf(odo))
        assertEquals(listOf("$", "1", ",", "2", "9", "9"), initial.map { it.text })
        assertEquals(
            listOf(null, MorphKinds.WHEEL_UP, null, MorphKinds.WHEEL_UP, MorphKinds.WHEEL_UP, MorphKinds.WHEEL_UP),
            initial.map { it.kind },
            "digits carry wheel-up; affixes carry null (plain text)",
        )

        // Rising: "$1,299" -> "$1,300" keeps every box's id (persist, not enter/exit pairs).
        val up = diffMorph(initial, "$1,300", Locale.US, MorphSegmenter, listOf(odo))
        assertTrue(up.enter.isEmpty(), "same length figure reuses all ids")
        assertTrue(up.exit.isEmpty(), "same length figure reuses all ids")
        assertEquals(6, up.persist.size)
        assertEquals(listOf("2" to "3", "9" to "0", "9" to "0"), up.persist.mapNotNull { p -> p.was?.let { it to p.new.text } })
        assertEquals(MorphKinds.WHEEL_UP, up.segments[3].kind)

        // Falling & shrinking: "$1,450" -> "$998" keeps '$' on left and right-aligns 9,9,8 onto 4,5,0 as wheel-down.
        val mid = diffMorph(up.segments, "$1,450", Locale.US, MorphSegmenter, listOf(odo))
        val down = diffMorph(mid.segments, "$998", Locale.US, MorphSegmenter, listOf(odo))
        assertEquals(listOf("1", ","), down.exit.map { it.text })
        assertTrue(down.enter.isEmpty())
        assertEquals(listOf("$", "9", "9", "8"), down.persist.map { it.new.text })
        assertEquals(listOf(null, MorphKinds.WHEEL_DOWN, MorphKinds.WHEEL_DOWN, MorphKinds.WHEEL_DOWN), down.segments.map { it.kind })
    }

    @Test
    fun odometerPersistsRollStripAndSendsLostPlaceInFiguresNewDirection() {
        val odo = odometer()
        val s1 = segmentMorph("$1,450", Locale.US, MorphSegmenter, listOf(odo))
        val down = diffMorph(s1, "$998", Locale.US, MorphSegmenter, listOf(odo))
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(odo), MorphPrepareContext("$1,450", "$998", down, duration, linear), em = 20f)
        try {
            // Persisting '4' -> '9' rolls DOWN: 4, 3, 2, 1, 0, 9.
            val fourToNine = down.persist.single { it.old.text == "4" }
            val rollPlan = pipeline.resolve(
                MorphPhase.PERSIST, fourToNine.new, cell.topLeft, cell, cell.topLeft,
                index = 0, arriving = 0, leaving = 2, was = fourToNine.old.text,
            )
            assertEquals(listOf("4", "3", "2", "1", "0", "9"), rollPlan.strip?.glyphs)
            assertEquals(-1, rollPlan.strip?.direction)

            // Lost place '1' exits DOWN (+cell.height) even though its old kind was wheel-up!
            val lostOne = down.exit.single { it.text == "1" }
            assertEquals(MorphKinds.WHEEL_UP, lostOne.kind, "old segment carried previous morph's wheel-up")
            val exitPlan = pipeline.resolve(
                MorphPhase.EXIT, lostOne, cell.topLeft, cell, cell.topLeft,
                index = 0, arriving = 0, leaving = 2,
            )
            assertEquals(cell.height, exitPlan.props[Prop.MOVER_Y].value, "falling figure sends lost place down (+h)")
        } finally {
            pipeline.endMorph()
        }
    }

    @Test
    fun disappearingFigurePlacesNeverLeaveInOppositeDirectionsUnderAutoTrend() {
        // Reproduce phase 3's gap: "15" -> "12" (down: '1' unchanged, '5'->'2' down), then "12" -> "".
        // Both '1' and '2' must leave DOWN (+cell.height), never in opposite directions.
        val odo = odometer(OdometerTrend.Auto)
        val s1 = segmentMorph("15", Locale.US, MorphSegmenter, listOf(odo))
        val s2 = diffMorph(s1, "12", Locale.US, MorphSegmenter, listOf(odo))
        assertEquals(listOf(MorphKinds.WHEEL_DOWN, MorphKinds.WHEEL_DOWN), s2.segments.map { it.kind })

        val s3 = diffMorph(s2.segments, "", Locale.US, MorphSegmenter, listOf(odo))
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(odo), MorphPrepareContext("12", "", s3, duration, linear), em = 20f)
        try {
            val moves = s3.exit.map { seg ->
                pipeline.resolve(MorphPhase.EXIT, seg, cell.topLeft, cell, cell.topLeft, 0, 0, 2).props[Prop.MOVER_Y].value
            }
            assertEquals(listOf(cell.height, cell.height), moves, "both places leave downward together")
        } finally {
            pipeline.endMorph()
        }
    }

    @Test
    fun firstPluginToClaimAFigureDecidesEveryKindWithoutSplittingBetweenPlugins() {
        // Third-party figure owner claiming numeric words with its own kinds ("my-digit", "my-affix").
        val custom = morphPlugin("custom-figures") {
            claim { word, _ -> isNumericWord(word) }
            segment { word, ctx ->
                word.map { ch ->
                    MorphSegment(ctx.id(), ch.toString(), kind = if (ch in '0'..'9') "my-digit" else "my-affix")
                }
            }
            kind("my-digit") { enter { from(scale = 0.2f) } }
            kind("my-affix") { enter { from(scale = 0.3f) } }
        }
        // Custom first before odometer() and numbers(): custom claims the whole figure ($ and digits).
        val customFirst = segmentMorph("$42%", Locale.US, MorphSegmenter, listOf(custom, odometer(), numbers()))
        assertEquals(listOf("my-affix", "my-digit", "my-digit", "my-affix"), customFirst.map { it.kind })

        // Odometer first before custom and numbers(): odometer decides every kind (wheel-up for digits, null for affixes).
        val odoFirst = segmentMorph("$42%", Locale.US, MorphSegmenter, listOf(odometer(), custom, numbers()))
        assertEquals(listOf(null, MorphKinds.WHEEL_UP, MorphKinds.WHEEL_UP, null), odoFirst.map { it.kind })

        // Numbers first before odometer() and custom: numbers decides every kind (digit and symbol).
        val numbersFirst = segmentMorph("$42%", Locale.US, MorphSegmenter, listOf(numbers(), odometer(), custom))
        assertEquals(listOf(MorphKinds.SYMBOL, MorphKinds.DIGIT, MorphKinds.DIGIT, MorphKinds.SYMBOL), numbersFirst.map { it.kind })
    }

    @Test
    fun keycapEmojiIsNotSplitByNumberOrOdometerClaimsOrLetters() {
        val keycap = "1\uFE0F\u20E3"
        val bareKeycap = "1\u20E3"
        for (plugin in listOf(numbers(), standard(), odometer(), morphPlugin("l", extends = standard()) { letters = true })) {
            val segs = segmentMorph("Step $keycap and $bareKeycap", Locale.US, MorphSegmenter, listOf(plugin))
            assertTrue(segs.any { it.text == keycap && it.kind == null }, "${plugin.name} must keep $keycap whole as plain text: $segs")
            assertTrue(segs.any { it.text == bareKeycap && it.kind == null }, "${plugin.name} must keep $bareKeycap whole as plain text: $segs")
        }
    }

    @Test
    fun lettersThroughNewDiffKeepsShapingScriptsWhole() {
        val letterPlugin = morphPlugin("letters") { letters = true }
        val mixed = segmentMorph("Hi مرحبا नमस्ते สวัสดี שלום", Locale.US, MorphSegmenter, listOf(letterPlugin))
        assertEquals(listOf("H", "i", " ", "مرحبا", " ", "नमस्ते", " ", "สวัสดี", " ", "שלום"), mixed.map { it.text })
    }

    @Test
    fun extendedOdometerWithOwnPrepareKeepsBothStateHalvesCleanly() {
        var seenOwn: Any? = null
        val custom = morphPlugin("custom-odo", extends = odometer()) {
            prepare { "own-state" }
            text { enter { seenOwn = state; from(alpha = 0f) } }
        }
        val s1 = segmentMorph("$1,450 hi", Locale.US, MorphSegmenter, listOf(custom))
        val diff = diffMorph(s1, "$998 bye", Locale.US, MorphSegmenter, listOf(custom))
        val pipeline = MotionPipeline()
        pipeline.beginMorph(listOf(custom), MorphPrepareContext("$1,450 hi", "$998 bye", diff, duration, linear), em = 20f)
        try {
            // Own text hook sees "own-state"
            val bye = diff.enter.first { it.text == "bye" }
            pipeline.resolve(MorphPhase.ENTER, bye, cell.topLeft, cell, cell.topLeft, 0, 1, 1)
            assertEquals("own-state", seenOwn)

            // Inherited odometer exit hook still reads odometer's own state (sends lost '1' DOWN).
            val lostOne = diff.exit.single { it.text == "1" }
            val exitPlan = pipeline.resolve(MorphPhase.EXIT, lostOne, cell.topLeft, cell, cell.topLeft, 0, 1, 1)
            assertEquals(cell.height, exitPlan.props[Prop.MOVER_Y].value)
        } finally {
            pipeline.endMorph()
        }
    }
}
