package des.c5inco.torph.compose

import des.c5inco.torph.plugins.odometer
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import org.json.JSONArray
import org.json.JSONObject
import des.c5inco.torph.core.Segmentation
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

@androidx.test.filters.SdkSuppress(minSdkVersion = 26) // captureToImage needs PixelCopy.request(Window, …).
class BidiGeometryTest {
    @get:Rule val rule = createComposeRule()

    @Before fun prepare() = prepareTypographyDevice(rule)

    @Test fun mixedScriptWordPreservesParagraphOrderingAndRetargeting() {
        val h = TypographyReferenceHarness(rule, "bidi-mixed-word")
        h.mount()
        val baseStyle = TypographyCase("", "").style
        for (text in listOf("abcאב", "אבabc")) {
            for (paragraph in listOf(androidx.compose.ui.text.style.TextDirection.Rtl,
                    androidx.compose.ui.text.style.TextDirection.Ltr)) {
                for (container in LayoutDirection.entries) for (mode in listOf(Segmentation.WORD, Segmentation.AUTO)) {
                    val case = TypographyCase("mixed-$text-$paragraph-$container-$mode", text, mode = mode,
                        direction = container, style = baseStyle.copy(textDirection = paragraph))
                    h.compare(case)
                    rule.runOnIdle {
                        if (mode == Segmentation.WORD) {
                            assertEquals("The regression requires one word spanning both runs", listOf(text), h.state.segments.map { it.text })
                        }
                        assertNotEquals(h.plain.getBidiRunDirection(0), h.plain.getBidiRunDirection(text.lastIndex))
                    }
                }
            }
        }
        var case = TypographyCase("mixed-retarget-initial", "prefix abcאב", mode = Segmentation.AUTO)
        h.compare(case)
        val before = h.state.ensurePreparedLive().single { it.segment.text == "abcאב" }
        val id = before.id
        val origin = before.x.value + before.layout.getLineLeft(0)
        val baseline = before.y.value + before.layout.firstBaseline
        case = case.copy(id = "mixed-retarget-final", text = "שלום abcאב")
        h.retargetForAnimation(case)
        rule.runOnIdle {
            val retained = h.state.ensurePreparedLive().single { it.id == id }
            assertEquals(origin, retained.x.value + retained.layout.getLineLeft(0), 0f)
            assertEquals(baseline, retained.y.value + retained.layout.firstBaseline, 0f)
        }
        rule.mainClock.advanceTimeBy(1000)
        rule.waitForIdle()
        h.compare(case)
        h.compare(case.copy(id = "mixed-retarget-return", text = "prefix abcאב"))
    }

    @Test fun rollingRetargetPreservesOriginsAndSettlesToIndependentReference() {
        val h = TypographyReferenceHarness(rule, "bidi-animation", plugins = listOf(odometer()))
        h.mount()
        for (mode in Segmentation.entries) {
            var case = TypographyCase("rest-$mode", "שלום 123 (abc)", mode)
            h.compare(case)
            h.captureAnimationFrame("$mode-rest")
            for ((step, text) in listOf("שלום 456 (abc)", "שלום (567) abc").withIndex()) {
                val before = HashMap<String, List<Float>>()
                rule.runOnIdle { h.state.ensurePreparedLive().filter { !it.exiting }.forEach {
                    before[it.id] = listOf(it.x.value + it.layout.getLineLeft(0), it.y.value + it.layout.firstBaseline, it.alpha.value, it.scale.value)
                } }
                case = case.copy(id = "final-$mode-$step", text = text)
                h.retargetForAnimation(case)
                rule.runOnIdle {
                    assertTrue(h.state.isAnimating)
                    var checked = 0
                    h.state.ensurePreparedLive().filter { !it.exiting }.forEach { live -> before[live.id]?.let { old ->
                        val values = listOf(live.x.value + live.layout.getLineLeft(0), live.y.value + live.layout.firstBaseline, live.alpha.value, live.scale.value)
                        for (i in old.indices) assertEquals("$mode step=$step id=${live.id} channel=$i", old[i], values[i], 0.0001f)
                        checked++
                    } }
                    assertTrue("Persistent glyph origins must be checked", checked >= 2)
                }
                h.captureAnimationFrame("$mode-$step-retarget")
                rule.mainClock.advanceTimeBy(96)
                rule.waitForIdle()
                rule.runOnIdle {
                    assertTrue(h.state.isAnimating)
                    assertTrue(h.state.ensurePreparedLive().any { it.strip != null })
                    for (live in h.state.ensurePreparedLive()) {
                        assertTrue(live.cell.toString(), live.cell.width >= 0f)
                        live.strip?.let { assertTrue(live.stripProgress.value > -1 && live.stripProgress.value < it.size) }
                    }
                }
                h.captureAnimationFrame("$mode-$step-mid")
            }
            rule.mainClock.advanceTimeBy(1000)
            rule.waitForIdle()
            h.compare(case)
            rule.runOnIdle {
                assertFalse(h.state.isAnimating)
                assertFalse(h.state.ensurePreparedLive().any { it.exiting || it.strip != null })
            }
        }
    }

    @Test fun placementMatchesSelectionGeometryAndBasicTextAcrossDirections() {
        val h = TypographyReferenceHarness(rule, "bidi-geometry")
        h.mount()
        for (direction in LayoutDirection.entries) for (mode in Segmentation.entries) for ((id, text) in listOf(
            "mixed" to "שלום 123 (abc)", "isolate" to "abc \u2067שלום ١٢٣\u2069 xyz",
            "brackets" to "abc (שלום) xyz", "number-brackets" to "שלום (123) abc",
            "both-bracket-runs" to "שלום (123) abc (xyz)",
        )) {
            val case = TypographyCase("$id-$direction-$mode", text, mode = mode, direction = direction,
                reason = "Bidi geometry and rendering must match the independent paragraph")
            h.compare(case)
            rule.runOnIdle {
                val full = h.plain
                for (live in h.state.ensurePreparedLive()) {
                    assertTrue(live.cell.toString(), live.cell.width >= 0f)
                    val expected = full.getPathForRange(live.segment.index, live.segment.end).getBounds()
                    assertEquals(case.id, expected.left, live.cell.left, 0f)
                    assertEquals(case.id, expected.right, live.cell.right, 0f)
                }
                val records = JSONArray()
                for (i in text.indices) {
                    val box = full.getBoundingBox(i)
                    val selection = full.getPathForRange(i, i + 1).getBounds()
                    records.put(JSONObject().put("index", i).put("char", text.substring(i, i + 1))
                        .put("box", box.toString()).put("selection", selection.toString())
                        .put("primaryStart", full.getHorizontalPosition(i, true))
                        .put("primaryEnd", full.getHorizontalPosition(i + 1, true))
                        .put("secondaryStart", full.getHorizontalPosition(i, false))
                        .put("secondaryEnd", full.getHorizontalPosition(i + 1, false))
                        .put("run", full.getBidiRunDirection(i).name))
                }
                File(h.output, "${case.id}-edges.json").writeText(records.toString(2))
            }
        }
    }

    @Test fun mirroredBidiMatchesBasicText() {
        val h = TypographyReferenceHarness(rule, "bidi-mirrored")
        h.mount()
        val baseStyle = TypographyCase("", "").style
        for (direction in LayoutDirection.entries) for (mode in listOf(Segmentation.WORD, Segmentation.AUTO)) {
            for ((id, text) in listOf("hebrew" to "שלום 123 (abc)", "mixed" to "abc שלום")) {
                val mirrored = TypographyCase(
                    id = "mirror-$id-$direction-$mode",
                    text = text,
                    mode = mode,
                    direction = direction,
                    style = baseStyle.copy(textGeometricTransform = androidx.compose.ui.text.style.TextGeometricTransform(scaleX = -1f)),
                    reason = "Mirrored bidi rendering must match BasicText",
                )
                h.compare(mirrored)
                rule.runOnIdle {
                    for (live in h.state.ensurePreparedLive()) {
                        assertTrue(mirrored.id, live.cell.width >= 0f)
                    }
                }
            }
        }
    }

    @Test fun zeroScaleBidiAlignsCellsToCursor() {
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent { state = rememberTextMorphState() }
        val baseStyle = TypographyCase("", "").style.copy(
            textAlign = androidx.compose.ui.text.style.TextAlign.Right,
            textGeometricTransform = androidx.compose.ui.text.style.TextGeometricTransform(scaleX = 0f),
        )
        rule.runOnIdle {
            for (direction in LayoutDirection.entries) {
                state.style = baseStyle
                state.options = MorphOptions(segmentation = Segmentation.WORD, snap = true)
                state.text = "שלום 123"
                state.measure(androidx.compose.ui.unit.Constraints(minWidth = 300, maxWidth = 300), direction)
                val full = state.layoutResult!!
                val expectedX = full.getCursorRect(0).left
                assertTrue("Right-aligned line should not collapse to 0", expectedX > 0f)
                for (live in state.ensurePreparedLive()) {
                    assertEquals("$direction ${live.segment.text}", expectedX, live.cell.left, 0.5f)
                    assertEquals("$direction ${live.segment.text}", expectedX, live.cell.right, 0.5f)
                }
            }
        }
    }
}
