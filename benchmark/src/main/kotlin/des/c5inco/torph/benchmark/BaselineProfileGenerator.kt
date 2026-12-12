package des.c5inco.torph.benchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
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
 * The rules are filtered to `des.c5inco.torph.**` and copied into
 * torph-compose/src/main/generated/baselineProfiles.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    companion object {
        // A zero animator scale would profile only the snap path, skipping every plugin hook.
        @ClassRule @JvmField val deviceState: TestRule = BenchmarkDeviceState()
    }

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generate() = rule.collect(
        // The plugin runs against :demo's non-minified release build, which has no id suffix.
        packageName = "des.c5inco.torph.demo",
    ) {
        pressHome()
        startActivityAndWait()

        visit("Perf") {
            for (chars in listOf(50, 200, 1000)) {
                device.findObject(By.text("$chars chars"))?.click()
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
            device.findObject(By.clazz("android.widget.EditText"))?.text = "Total 1,234.56 today"
            Thread.sleep(700)
            device.findObject(By.clazz("android.widget.EditText"))?.text = "Total 1,299.56 tomorrow"
            Thread.sleep(700)
        }
        visit("Scripts") { Thread.sleep(3_000) }
        // The default look skips the motion pipeline, so only plugins exercise it.
        visit("Plugins") {
            // Advance all samples together, including the price carry and classic counter.
            checkNotNull(device.wait(Until.findObject(By.checkable(true)), 5_000)) {
                "Plugins auto-advance switch not found within 5 seconds"
            }.click()
            Thread.sleep(5_000)
            repeat(4) {
                device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 4, 20)
                Thread.sleep(2_300)
            }
        }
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
