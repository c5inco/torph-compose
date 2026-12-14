package des.c5inco.torph.benchmark

import android.content.Intent
import android.os.Bundle
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import org.junit.ClassRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TestRule

/**
 * Generates the Baseline Profile shipped in `:torph-compose` by driving every demo screen, so
 * segmentation, the diff, placement, number rolling and the frame loop are all exercised.
 * Run with one device attached (not an emulator):
 *
 *     ./gradlew :torph-compose:generateBaselineProfile
 *
 * The rules are filtered to the Compose and core libraries and copied into
 * torph-compose/src/main/generated/baselineProfiles.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    companion object {
        private const val PACKAGE = "des.c5inco.torph.demo"

        // A zero animator scale would profile only the snap path, skipping every plugin hook.
        @ClassRule @JvmField val deviceState: TestRule = BenchmarkDeviceState()
    }

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() {
        collect()
        keepInlineCachedRules()
    }

    private fun collect() = rule.collect(
        // The plugin runs against :demo's non-minified release build, which has no id suffix.
        packageName = PACKAGE,
    ) {
        pressHome()
        startActivityAndWait()

        visit("Perf") {
            for (chars in listOf(50, 200, 1000)) {
                checkNotNull(device.findObject(By.text("$chars chars"))).click()
                Thread.sleep(4_600) // three 1.5 s cycles
            }
        }
        visit("Numbers") {
            repeat(6) {
                device.findObject(By.text("Random"))?.click()
                Thread.sleep(500)
                device.findObject(By.text("+1"))?.click()
                Thread.sleep(300)
            }
        }
        visit("Interruption") { Thread.sleep(3_000) }
        visit("Multi-line") {
            repeat(4) {
                device.findObject(By.text("Swap paragraph"))?.click()
                Thread.sleep(700)
            }
        }
        visit("Typing") {
            // Change a price, then split an existing word under the default look.
            for (text in listOf("Total 1,299 today", "Total 1,300 today", "Total 1,300 to day")) {
                checkNotNull(device.findObject(By.clazz("android.widget.EditText"))).text = text
                Thread.sleep(700)
            }
        }
        visit("Scripts") { Thread.sleep(3_000) }
        visit("Plugins") {
            // Advance all samples together, including the price carry and classic counter.
            checkNotNull(device.wait(Until.findObject(By.checkable(true)), 5_000)) {
                "Plugins auto-advance switch not found within 5 seconds"
            }.click()
            Thread.sleep(5_000)
            // Off-screen samples advance too, but only visible effects draw.
            // Compose can omit scroll events during a morph. Stop at the final code sample.
            val end = By.textContains("torph-plugins:<version>")
            val x = device.displayWidth / 2
            val height = device.displayHeight
            repeat(30) {
                if (device.hasObject(end)) return@visit
                device.swipe(x, height * 3 / 4, x, height / 4, 100)
                Thread.sleep(2_300)
            }
            check(device.hasObject(end)) { "Did not reach the end of Plugins" }
        }

        // classic(), the pre-plugin renderer: the screens above barely reach its diff, setup and
        // drawing, so give it its own time. Perf first, relaunched with every sample in classic().
        startActivityAndWait(launch { putExtra("benchmarkLook", "classic") })
        visit("Perf") {
            for (chars in listOf(50, 200, 1000)) {
                checkNotNull(device.findObject(By.text("$chars chars"))).click()
                for (change in listOf("Replace text", "Edit one word")) {
                    checkNotNull(device.findObject(By.text(change))).click()
                    Thread.sleep(3_100) // two 1.5 s cycles
                }
                // Letters: one segment per character, below the 300-segment cap.
                if (chars <= 200) {
                    checkNotNull(device.findObject(By.text("GRAPHEME"))).click()
                    Thread.sleep(3_100)
                    checkNotNull(device.findObject(By.text("AUTO"))).click()
                }
            }
            checkNotNull(device.findObject(By.text("Replace text"))).click()
        }
        // Then words, letters, rolling and interrupted digits, typing, whole strings entering and
        // leaving, and long paragraphs, all in classic() at once.
        startActivityAndWait(launch { putExtra("classicWalk", true) })
        Thread.sleep(6_000)
        // The paragraphs sit below the fold; bring them on screen so they draw too.
        val x = device.displayWidth / 2
        device.swipe(x, device.displayHeight * 3 / 4, x, device.displayHeight / 4, 100)
        Thread.sleep(6_000)
        device.pressBack()
    }

    /**
     * BaselineProfileRule drops every rule profman prints with an inline cache (`+...`, b/216508418).
     * Those are the methods the JIT had optimised when a profile was saved, so on a phone they are
     * the hottest ones: per-frame drawing and morph setup. collect() leaves the merged profile on the
     * device, so dump it again and keep those rules without their inline caches. The Gradle plugin
     * merges every `-baseline-prof-` file in the test output and applies the module's filter.
     */
    private fun keepInlineCachedRules() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val shell = UiDevice.getInstance(instrumentation)
        shell.executeShellCommand("pm dump-profiles --dump-classes-and-methods $PACKAGE")
        val dump = shell.executeShellCommand("cat /data/misc/profman/$PACKAGE-primary.prof.txt").lines()
        check(dump.any { it.startsWith("L") }) { "No profile dumped for $PACKAGE: ${dump.take(3)}" }
        val rules = dump.filter { '+' in it && !it.startsWith("[") }.map { it.substringBefore('+') }
        val dir = File(checkNotNull(InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")))
        val file = File(dir, "BaselineProfileGenerator_inlineCached-baseline-prof-.txt")
        file.writeText(rules.joinToString("\n"))
        // Only files reported this way become test artifacts the Gradle plugin collects.
        instrumentation.sendStatus(2, Bundle().apply { putString("additionalTestOutputFile_inlineCached", file.absolutePath) })
    }

    private fun launch(extras: Intent.() -> Unit) = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        setClassName("des.c5inco.torph.demo", "des.c5inco.torph.demo.MainActivity")
        extras()
    }

    private fun MacrobenchmarkScope.visit(screen: String, block: MacrobenchmarkScope.() -> Unit) {
        val row = By.text(screen)
        val home = device.wait(Until.findObject(By.scrollable(true)), 5_000)
        // Back can restore a list scrolled to Perf, below the next destination.
        val item = device.findObject(row)
            ?: home?.scrollUntil(Direction.DOWN, Until.findObject(row))
            ?: home?.scrollUntil(Direction.UP, Until.findObject(row))
        checkNotNull(item) { "Missing demo screen: $screen" }.click()
        Thread.sleep(800)
        block()
        device.pressBack()
        device.waitForIdle()
    }
}
