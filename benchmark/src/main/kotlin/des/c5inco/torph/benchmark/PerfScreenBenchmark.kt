package des.c5inco.torph.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.ClassRule
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TestRule

private const val PACKAGE = "des.c5inco.torph.demo.benchmark"

@RunWith(AndroidJUnit4::class)
class PerfScreenBenchmark {
    companion object {
        @ClassRule
        @JvmField
        val deviceState: TestRule = BenchmarkDeviceState()
    }

    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test fun startup() = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        iterations = 5,
        startupMode = StartupMode.COLD,
        compilationMode = CompilationMode.Partial(),
    ) {
        pressHome()
        startActivityAndWait()
    }

    @Test fun morph50() = morph(50)

    @GeometryWorkload
    @Test fun morph200() = morph(200)

    @GeometryWorkload
    @Test fun morph1000() = morph(1000)

    @GeometryWorkload
    @Test fun morph1000Edit() = morph(1000, edit = true)

    @Test fun morph50Grapheme() = morph(50, segmentation = "GRAPHEME")

    @Test fun morph200Grapheme() = morph(200, segmentation = "GRAPHEME")

    @Test fun shortLabel() = shortChange("label")
    @Test fun shortPrice() = shortChange("price")

    private fun shortChange(sample: String) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 3,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.Partial(),
        setupBlock = {
            pressHome()
            startActivityAndWait(demoIntent().putExtra("shortChange", sample))
            Thread.sleep(1_600)
        },
    ) { Thread.sleep(4_800) }

    private fun morph(
        chars: Int,
        edit: Boolean = false,
        segmentation: String = "AUTO",
    ) = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 3,
        startupMode = StartupMode.WARM,
        compilationMode = CompilationMode.Partial(),
        setupBlock = {
            pressHome()
            openPerf(chars, edit, segmentation)
        },
    ) {
        Thread.sleep(4_800)
    }

    private fun MacrobenchmarkScope.openPerf(chars: Int, edit: Boolean, segmentation: String) {
        startActivityAndWait(demoIntent("Perf"))
        device.wait(Until.hasObject(By.text("$chars chars")), 5_000)
        device.findObject(By.text("$chars chars")).click()
        device.findObject(By.text(if (edit) "Edit one word" else "Replace text")).click()
        device.findObject(By.text(segmentation)).click()
        Thread.sleep(1_600)
    }
}
