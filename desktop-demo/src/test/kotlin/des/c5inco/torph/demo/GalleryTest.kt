package des.c5inco.torph.demo

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import des.c5inco.torph.demo.screens.Gallery
import des.c5inco.torph.demo.screens.GalleryTheme
import des.c5inco.torph.demo.screens.NavigationDurationMs
import des.c5inco.torph.demo.screens.blurDemos
import des.c5inco.torph.demo.screens.pluginDemos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class GalleryTest {
    @get:Rule val rule = createComposeRule()

    private fun launch(modifier: Modifier = Modifier, fontScale: Float = 1f) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            var theme by remember { mutableStateOf(GalleryTheme.Dark) }
            var selected by remember { mutableStateOf<String?>(null) }
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                Gallery(remember { pluginDemos() + blurDemos() }, theme, { theme = it },
                    selected, { selected = it }, modifier)
            }
        }
        rule.mainClock.advanceTimeBy(64)
    }

    private fun settleNavigation() = rule.mainClock.advanceTimeBy(NavigationDurationMs + 64L)

    private fun addPlugin(name: String) {
        rule.mainClock.autoAdvance = true
        rule.onNodeWithContentDescription("Add plugin").performScrollTo().performClick()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(300)
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText(name).performScrollTo().assertIsDisplayed().performClick()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(300)
    }

    @Test fun autoSizePresetFitsEachBalanceAndExportsTheSelectedLimit() {
        launch(Modifier.width(390.dp))
        rule.onNodeWithText("Auto-size").performClick()
        settleNavigation()
        val preview = rule.onNodeWithTag("composer-preview")
        val code = rule.onNodeWithTag("composer-code")
        val toggle = rule.onNodeWithContentDescription("Auto-size")
        toggle.assertIsOn()
        rule.onNodeWithText("Replay").performClick()
        rule.mainClock.advanceTimeBy(64)
        preview.assertTextEquals("$1,250")
        val shortHeight = preview.fetchSemanticsNode().size.height
        rule.mainClock.advanceTimeBy(1400)
        preview.assertTextEquals("$1,250,000")
        val longHeight = preview.fetchSemanticsNode().size.height
        assertTrue(longHeight < shortHeight)
        rule.onNodeWithContentDescription("Maximum font size").performSemanticsAction(SemanticsActions.SetProgress) { it(24f) }
        rule.mainClock.advanceTimeBy(64)
        code.assertTextContains("maxFontSize = 24.sp", substring = true)
        code.assertTextContains("maxLines = 1", substring = true)
        code.assertTextContains("Modifier.widthIn(max = 240.dp)", substring = true)
        assertTrue(preview.fetchSemanticsNode().size.height < longHeight)
        val minimum = rule.onNodeWithContentDescription("Minimum font size")
        val step = rule.onNodeWithContentDescription("Step size")
        minimum.performSemanticsAction(SemanticsActions.SetProgress) { it(40f) }
        rule.mainClock.advanceTimeBy(64)
        minimum.assert(hasStateDescription("23 sp"))
        step.performSemanticsAction(SemanticsActions.SetProgress) { it(0.25f) }
        rule.mainClock.advanceTimeBy(64)
        step.assert(hasStateDescription("0.25 sp"))
        code.assertTextContains("minFontSize = 23.sp", substring = true)
        code.assertTextContains("stepSize = 0.25.sp", substring = true)
        toggle.performClick()
        rule.mainClock.advanceTimeBy(64)
        toggle.assertIsOff()
        code.assert(!hasText("MorphAutoSize", substring = true))
        minimum.assertDoesNotExist()
        step.assertDoesNotExist()
        rule.onNodeWithContentDescription("Maximum font size").assertDoesNotExist()
        toggle.performClick()
        rule.mainClock.advanceTimeBy(64)
        minimum.assert(hasStateDescription("23 sp"))
        step.assert(hasStateDescription("0.25 sp"))
    }

    @Test fun typeScaleAndPresetModesSwitchControlsAndExportKotlin() {
        launch(Modifier.width(800.dp))
        rule.mainClock.autoAdvance = true
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Type scale"))
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithText("Type scale").performClick()
        settleNavigation()
        val preview = rule.onNodeWithTag("composer-preview")
        val code = rule.onNodeWithTag("composer-code")
        rule.onNodeWithContentDescription("Auto-size").assertIsOn()
        rule.onNodeWithText("Styles").assertIsSelected()
        code.assertTextContains("MorphAutoSize.Styles(", substring = true)
        code.assertTextContains("lineHeight = 40.sp", substring = true)
        code.assertTextContains("heightIn(max = 88.dp)", substring = true)
        code.assertTextContains("maxLines = 2", substring = true)

        // Switching to a tighter Max height shrinks the fitted card text.
        rule.mainClock.advanceTimeBy(1400)
        preview.assertTextEquals("Monthly revenue\n$1,248,920")
        val standardHeight = preview.fetchSemanticsNode().size.height
        rule.onNodeWithContentDescription("Max height").performSemanticsAction(SemanticsActions.SetProgress) { it(56f) }
        rule.mainClock.advanceTimeBy(1400)
        assertTrue(preview.fetchSemanticsNode().size.height < standardHeight)
        code.assertTextContains("heightIn(max = 56.dp)", substring = true)

        // Switching the Type scale ladder updates the exported styles.
        rule.onNodeWithContentDescription("Type scale").performClick()
        rule.mainClock.advanceTimeBy(300)
        rule.onNodeWithText("Editorial").performClick()
        rule.mainClock.advanceTimeBy(300)
        code.assertTextContains("fontSize = 36.sp, lineHeight = 42.sp", substring = true)

        // Switching to Presets exposes toggleable sp chips and disables the last active chip.
        rule.onNodeWithText("Presets").performClick()
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithText("Presets").assertIsSelected()
        code.assertTextContains("MorphAutoSize.Presets(listOf(14.sp, 20.sp, 28.sp, 40.sp, 56.sp))", substring = true)
        rule.onNodeWithText("72 sp").performClick()
        rule.mainClock.advanceTimeBy(64)
        code.assertTextContains("72.sp", substring = true)
        for (chip in listOf("14 sp", "20 sp", "28 sp", "40 sp", "56 sp")) {
            rule.onNodeWithText(chip).performClick()
            rule.mainClock.advanceTimeBy(64)
        }
        code.assertTextContains("MorphAutoSize.Presets(listOf(72.sp))", substring = true)
        rule.onNodeWithText("72 sp").assertIsNotEnabled()
    }

    @Test fun fontSelectionReplaysAndStaysLocalToComposer() {
        launch()
        rule.onNodeWithText("odometer()").performClick()
        rule.mainClock.advanceTimeBy(1600)
        val font = rule.onNodeWithContentDescription("Font")
        font.assert(hasStateDescription("Bitcount Single"))
        rule.onNodeWithTag("composer-code").assertTextContains("Locale(\"en-US\")", substring = true)
        font.performClick()
        rule.mainClock.advanceTimeBy(300)
        rule.onNodeWithText("Geist Mono").performClick()
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithTag("composer-preview").assertTextEquals("$1,299")
        rule.mainClock.advanceTimeBy(1600)
        rule.onNodeWithTag("composer-preview").assertTextEquals("$1,300")
        addPlugin("wave")
        font.assert(hasStateDescription("Geist Mono"))
        rule.onNodeWithContentDescription("Back to Gallery").performClick()
        settleNavigation()
        rule.onNodeWithText("wave()").performClick()
        settleNavigation()
        rule.onNodeWithContentDescription("Font").assert(hasStateDescription("Geist"))
    }

    @Test fun groupingGuidanceFollowsStackOrder() {
        launch()
        rule.onNodeWithText("wave()").performClick()
        settleNavigation()
        addPlugin("groups")
        val warning = rule.onNodeWithText("Move groups above wave", substring = true)
        val placement = rule.onNodeWithText("Placed groups at the top", substring = true)
        warning.assertDoesNotExist()
        placement.assertExists()
        rule.onNodeWithTag("composer-code").assertTextContains("groups(),\n        wave(", substring = true)
        rule.onNodeWithContentDescription("Move groups down").performClick()
        rule.mainClock.advanceTimeBy(64)
        placement.assertDoesNotExist()
        warning.assertExists()
        rule.onNodeWithContentDescription("Move groups up").performClick()
        rule.mainClock.advanceTimeBy(64)
        warning.assertDoesNotExist()
    }

    @Test fun resizingKeepsLoopAndLeavesRoomForEditing() {
        var compact by mutableStateOf(false)
        rule.setContent {
            Gallery(remember { pluginDemos() }, GalleryTheme.Dark, {}, "wave", {},
                if (compact) Modifier.width(360.dp).height(200.dp) else Modifier.width(800.dp))
        }
        rule.mainClock.autoAdvance = false
        val loop = rule.onNodeWithText("Loop")
        loop.performClick()
        rule.mainClock.advanceTimeBy(64)
        compact = true
        rule.mainClock.advanceTimeBy(64)
        rule.mainClock.autoAdvance = true
        loop.performScrollTo().assertIsDisplayed().assertIsOn()
        rule.onNodeWithTag("composer-end").performScrollTo().assertIsDisplayed().performTextReplacement("Edited")
        rule.mainClock.autoAdvance = false
        compact = false
        rule.mainClock.advanceTimeBy(64)
        loop.assertIsOn()
        rule.onNodeWithTag("composer-end").assertTextContains("Edited")
    }

    @Test fun editAndSwapEnds() {
        launch()
        rule.onNodeWithText("wave()").performClick()
        rule.mainClock.advanceTimeBy(1600)
        rule.onNodeWithTag("composer-end").performTextReplacement("Hi \$user!")
        rule.mainClock.advanceTimeBy(2200)
        rule.onNodeWithTag("composer-preview").assertTextEquals("Hi \$user!")
        rule.onNodeWithTag("composer-code").assertTextContains("Hi \\\$user!", substring = true)
        rule.onNodeWithText("Swap ends").performClick()
        rule.mainClock.advanceTimeBy(2200)
        rule.onNodeWithTag("composer-preview").assertTextEquals("Hello")
        rule.onNodeWithTag("composer-start").assertTextContains("Hi \$user!")
        rule.onNodeWithTag("composer-end").assertTextContains("Hello")
        rule.onNodeWithTag("composer-code").assertTextContains("MorphEase.Spring(", substring = true)
        rule.onNodeWithText("Curve").performClick()
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithContentDescription("Toggle half speed").performClick()
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithTag("composer-code").assertTextContains("800.milliseconds", substring = true)
        rule.mainClock.advanceTimeBy(1600)
        rule.onNodeWithTag("composer-preview").assertTextEquals("Hello")
    }

    @Test fun playbackControlsReplayAndToggleLoop() {
        launch(Modifier.width(360.dp))
        rule.onNodeWithText("wave()").performClick()
        rule.mainClock.advanceTimeBy(1600)
        val preview = rule.onNodeWithTag("composer-preview")
        preview.assertTextEquals("Howdy")
        rule.onNodeWithText("Replay").assertIsDisplayed().performClick()
        rule.mainClock.advanceTimeBy(64)
        preview.assertTextEquals("Hello")
        rule.mainClock.advanceTimeBy(1600)
        preview.assertTextEquals("Howdy")
        val loop = rule.onNodeWithText("Loop")
        loop.assertIsOff().performClick()
        rule.mainClock.advanceTimeBy(900)
        preview.assertTextEquals("Hello")
        loop.assertIsOn().performClick()
        rule.mainClock.advanceTimeBy(2400)
        loop.assertIsOff()
        preview.assertTextEquals("Hello")
    }

    @Test fun stackPreservesSettingsAndExplainsMotionOrder() {
        launch()
        rule.onNodeWithText("wave()").performClick()
        settleNavigation()
        addPlugin("words")
        rule.onNodeWithText("Placed words at the top", substring = true).assertExists()
        rule.onNodeWithContentDescription("Move words up").assertIsNotEnabled()
        addPlugin("scale")
        rule.onNodeWithText("Placed scale at the bottom", substring = true).assertExists()
        rule.onNodeWithContentDescription("Starting scale").performSemanticsAction(SemanticsActions.SetProgress) { it(35f) }
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithTag("composer-code").assertTextContains("words(),\n        wave(height = 0.6.em, stagger = 0.12f),\n        scale(0.35f)", substring = true)
        rule.onNodeWithText("takes priority", substring = true).assertDoesNotExist()
        addPlugin("blur")
        rule.onNodeWithText("Placed blur below words", substring = true).assertExists()
        rule.onNodeWithText("blur takes priority over wave", substring = true).assertExists()
        rule.onNodeWithTag("composer-code").assertTextContains("words(),\n        blur(),\n        wave(", substring = true)
        rule.onNodeWithContentDescription("Move blur down").performClick()
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithText("Placed blur below words", substring = true).assertDoesNotExist()
        rule.onNodeWithText("wave takes priority over blur", substring = true).assertExists()
        rule.onNodeWithTag("composer-code").assertTextContains("wave(height = 0.6.em, stagger = 0.12f),\n        blur(),\n        scale(0.35f)", substring = true)
        rule.onNodeWithContentDescription("Remove blur").performClick()
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithText("takes priority", substring = true).assertDoesNotExist()
    }

    @Test fun presetsSplitIntoRemovablePlugins() {
        launch()
        rule.onNodeWithText("slot()").performClick()
        settleNavigation()
        val code = rule.onNodeWithTag("composer-code")
        code.assertTextContains("slot(),\n        words()", substring = true)
        for (name in listOf("slot", "words")) {
            rule.onNodeWithContentDescription("Remove $name").performClick()
            rule.mainClock.advanceTimeBy(64)
        }
        code.assertTextContains("plugins = emptyList()", substring = true)
        addPlugin("standard")
        addPlugin("odometer")
        rule.onNodeWithText("Move odometer above", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Placed odometer at the top", substring = true).assertExists()
        code.assertTextContains("odometer(),\n        standard()", substring = true)
        rule.onNodeWithContentDescription("Move odometer down").performClick()
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithText("Move odometer above", substring = true).assertExists()
        rule.onNodeWithContentDescription("Move odometer up").performClick()
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithText("Move odometer above", substring = true).assertDoesNotExist()
        code.assertTextContains("odometer(),\n        standard()", substring = true)
    }

    @Test fun roleAwareInsertionHandlesOdometerTrendAndDismissal() {
        launch()
        rule.onNodeWithText("odometer()").performClick()
        settleNavigation()
        val code = rule.onNodeWithTag("composer-code")

        addPlugin("wave")
        rule.onNodeWithText("Move odometer above", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Placed wave below odometer", substring = true)
            .assertExists()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        code.assertTextContains("odometer(),\n        wave(", substring = true)
        rule.onNodeWithText("Spring").assertIsSelected()
        code.assertTextContains("stiffness = 320.0f", substring = true)
        code.assertTextContains("damping = 14.0f", substring = true)

        addPlugin("trend")
        rule.onNodeWithText("Move odometer above", substring = true).assertDoesNotExist()
        val trendNote = rule.onNodeWithText("Placed trend at the bottom", substring = true)
        trendNote.assertExists()
        code.assertTextContains("odometer(),\n        wave(height = 0.6.em, stagger = 0.12f),\n        trend()", substring = true)

        rule.onNodeWithContentDescription("Dismiss placement note").performClick()
        rule.mainClock.advanceTimeBy(64)
        trendNote.assertDoesNotExist()

        addPlugin("countup")
        rule.onNodeWithText("Move odometer above", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Placed countup at the bottom", substring = true).assertExists()
        code.assertTextContains("trend(),\n        countup(", substring = true)

        addPlugin("blur")
        rule.onNodeWithText("Placed blur below odometer", substring = true).assertExists()
        rule.onNodeWithText("blur takes priority over wave", substring = true).assertExists()
        code.assertTextContains("odometer(),\n        blur(),\n        wave(", substring = true)
        rule.onNodeWithText("Spring").assertIsSelected()
        code.assertTextContains("stiffness = 265.0f", substring = true)
        code.assertTextContains("damping = 32.6f", substring = true)

        // Clicking the already-selected Timing pill is a no-op and keeps automatic Timing sync active.
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("Spring").performScrollTo().performClick()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(64)

        // Moving blur down restores wave's spring; adding inflate switches back to Curve.
        rule.mainClock.autoAdvance = true
        rule.onNodeWithContentDescription("Move blur down").performScrollTo().performClick()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(64)
        code.assertTextContains("stiffness = 320.0f", substring = true)
        code.assertTextContains("damping = 14.0f", substring = true)

        // Removing the leading curve plugin restores wave's spring while Timing is automatic.
        addPlugin("inflate")
        rule.onNodeWithText("Curve").assertIsSelected()
        code.assertTextContains("MorphEase.Curve(", substring = true)
        rule.onNodeWithContentDescription("Remove inflate").performClick()
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithText("Spring").assertIsSelected()
        code.assertTextContains("stiffness = 320.0f", substring = true)

        // Editing an endpoint to toggle multiline clears a stale single-line placement note.
        addPlugin("redline")
        val redlineNote = rule.onNodeWithText("Placed redline below odometer", substring = true)
        redlineNote.assertExists()
        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("composer-end").performScrollTo().performTextReplacement("$1,300\nnext")
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(64)
        redlineNote.assertDoesNotExist()
        rule.onNodeWithContentDescription("Remove redline").performClick()
        rule.mainClock.advanceTimeBy(64)

        // Adjusting a Timing slider locks customTiming so later stack edits preserve the custom values.
        rule.mainClock.autoAdvance = true
        rule.onNodeWithContentDescription("Stiffness").performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(450f) }
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(64)
        code.assertTextContains("stiffness = 450.0f", substring = true)
        rule.mainClock.autoAdvance = true
        rule.onNodeWithContentDescription("Move blur up").performScrollTo().performClick()
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(64)
        code.assertTextContains("stiffness = 450.0f", substring = true)
    }

    @Test fun returningFromComposerKeepsScrollAndSelection() {
        launch()
        rule.mainClock.autoAdvance = true
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("typewriter()"))
        rule.mainClock.advanceTimeBy(64)
        val label = rule.onNodeWithText("typewriter()")
        val bounds = label.fetchSemanticsNode().boundsInRoot
        label.performClick()
        settleNavigation()
        rule.onNodeWithTag("composer-end").assertTextContains("Hello world")
        rule.onNodeWithContentDescription("Back to Gallery").performClick()
        settleNavigation()
        assertEquals(bounds, label.fetchSemanticsNode().boundsInRoot)
    }

    @Test fun largeTextStacksTilesAndKeepsPreviewAboveSettings() {
        launch(Modifier.width(360.dp), fontScale = 1.6f)
        val wave = rule.onNodeWithText("wave()")
        val odometer = rule.onNodeWithText("odometer()")
        assertEquals(wave.fetchSemanticsNode().boundsInRoot.left, odometer.fetchSemanticsNode().boundsInRoot.left)
        wave.performClick()
        rule.mainClock.advanceTimeBy(1700)
        rule.mainClock.autoAdvance = true
        rule.onNodeWithText("Copy").performScrollTo()
        rule.onNodeWithTag("composer-preview").assertIsDisplayed()
        rule.onNodeWithText("Copy").assertIsDisplayed()
    }

    @Test fun replayRestoresTheSameDestination() {
        launch()
        rule.onAllNodesWithText("Next")[0].performClick()
        rule.mainClock.advanceTimeBy(2000)
        rule.onNodeWithText("Hi there").assertIsDisplayed()
        rule.onNodeWithText("Replay all").performClick()
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithText("Howdy").assertIsDisplayed()
        rule.mainClock.advanceTimeBy(2000)
        rule.onNodeWithText("Hi there").assertIsDisplayed()
    }
}
