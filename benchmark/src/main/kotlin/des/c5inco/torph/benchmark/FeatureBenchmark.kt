package des.c5inco.torph.benchmark

import android.os.Build
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Before
import org.junit.ClassRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TestRule

private const val PACKAGE = "des.c5inco.torph.demo.benchmark"

/**
 * Frame timing for the features [PerfScreenBenchmark] does not cover: place-value digit rolling,
 * retargeting under rapid updates, and draw-phase [androidx.compose.ui.graphics.ColorProducer]
 * updates with and without [des.c5inco.torph.plugins.blur].
 */
@OptIn(androidx.benchmark.macro.ExperimentalMacrobenchmarkApi::class)
@RunWith(AndroidJUnit4::class)
class FeatureBenchmark {
    companion object {
        @ClassRule
        @JvmField
        val deviceState: TestRule = BenchmarkDeviceState()
    }

    // API 33 resets profiles via uninstall/reinstall, which can block on package verification.
    // Compile with the installed baseline profile explicitly and retain the install on older Android.
    @Before
    fun compileWithoutReinstallOnOlderAndroid() {
        if (Build.VERSION.SDK_INT < 34) {
            val output = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
                .executeShellCommand("cmd package compile -f -m speed-profile $PACKAGE")
            check(output.trim() == "Success") { "Profile compilation failed: $output" }
        }
    }

    @get:Rule
    val rule = MacrobenchmarkRule()

    /** Currency counter jumping to random values: many digits change at once, each rolling. */
    @Test
    fun numberRolling() = frameTiming("Numbers") {
        repeat(8) {
            checkNotNull(device.findObject(By.text("Random"))).click()
            Thread.sleep(600)
        }
    }

    /** Single-digit steps, the common counter case: one or two digits roll per change. */
    @Test
    fun numberIncrement() = frameTiming("Numbers") {
        repeat(16) {
            checkNotNull(device.findObject(By.text("+1"))).click()
            Thread.sleep(300)
        }
    }

    /**
     * Ticking timer at 80 ms plus a live-typing simulation, so almost every morph is interrupted
     * before it settles. Exercises velocity-preserving retargeting.
     */
    @Test
    fun interruption() = frameTiming("Interruption") {
        Thread.sleep(4_800)
    }

    /** Multi-line paragraph swapped repeatedly, so wrapped lines re-flow. */
    @Test
    fun multiLine() = frameTiming("MultiLine") {
        repeat(6) {
            checkNotNull(device.findObject(By.text("Swap paragraph"))).click()
            Thread.sleep(800)
        }
    }

    /** Animated [ColorProducer] on default plain morphing (draw-only baseline). */
    @Test
    fun colorProducerPlain() = colorBlurTiming("plain")

    /** Static-color `blur()` morphing (control: RenderNode recorded once per segment). */
    @Test
    fun colorProducerBlurStatic() = colorBlurTiming("blurStatic")

    /** Animated [ColorProducer] combined with `blur()` (re-records RenderNode per distinct color). */
    @Test
    fun colorProducerBlur() = colorBlurTiming("blur")

    private fun colorBlurTiming(mode: String) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 3,
        startupMode = StartupMode.WARM,
        compilationMode = if (Build.VERSION.SDK_INT < 34) CompilationMode.Ignore() else CompilationMode.Partial(),
        setupBlock = {
            device.wakeUp()
            device.executeShellCommand("wm dismiss-keyguard")
            pressHome()
            startActivityAndWait(demoIntent().apply { putExtra("colorBlur", mode) })
            check(device.wait(Until.hasObject(By.desc("color-blur-ready:$mode")), 5_000)) {
                "Expected color-blur benchmark screen: $mode"
            }
            Thread.sleep(1_200)
        },
        measureBlock = {
            Thread.sleep(4_800)
        },
    )

    private fun frameTiming(screen: String, measure: MacrobenchmarkScope.() -> Unit) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 3,
        startupMode = StartupMode.WARM,
        compilationMode = if (Build.VERSION.SDK_INT < 34) CompilationMode.Ignore() else CompilationMode.Partial(),
        setupBlock = {
            device.wakeUp()
            device.executeShellCommand("wm dismiss-keyguard")
            pressHome()
            startActivityAndWait(demoIntent(screen))
            // Let the first layout and any entry animation settle before measuring.
            Thread.sleep(1_200)
            val title = if (screen == "MultiLine") "Multi-line" else screen
            check(device.hasObject(By.text(title))) { "Expected benchmark screen: $title" }
        },
        measureBlock = measure,
    )
}
