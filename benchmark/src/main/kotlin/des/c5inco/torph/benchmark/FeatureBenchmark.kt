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

    @Test
    fun numberRolling() = frameTiming("Numbers") {
        repeat(8) {
            checkNotNull(device.findObject(By.text("Random"))).click()
            Thread.sleep(600)
        }
    }

    @Test
    fun numberIncrement() = frameTiming("Numbers") {
        repeat(16) {
            checkNotNull(device.findObject(By.text("+1"))).click()
            Thread.sleep(300)
        }
    }

    @Test
    fun interruption() = frameTiming("Interruption") {
        Thread.sleep(4_800)
    }

    @Test
    fun multiLine() = frameTiming("MultiLine") {
        repeat(6) {
            checkNotNull(device.findObject(By.text("Swap paragraph"))).click()
            Thread.sleep(800)
        }
    }

    @Test
    fun colorProducerPlain() = colorBlurTiming("plain")

    @Test
    fun colorProducerBlurStatic() = colorBlurTiming("blurStatic")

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
            Thread.sleep(1_200)
            val title = if (screen == "MultiLine") "Multi-line" else screen
            check(device.hasObject(By.text(title))) { "Expected benchmark screen: $title" }
        },
        measureBlock = measure,
    )
}
