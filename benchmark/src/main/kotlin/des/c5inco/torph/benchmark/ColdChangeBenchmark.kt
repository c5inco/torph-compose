package des.c5inco.torph.benchmark

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val PACKAGE = "des.c5inco.torph.demo.benchmark"

@RunWith(AndroidJUnit4::class)
class ColdChangeBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Test
    fun firstChangesAfterColdStart() = rule.measureRepeated(
        packageName = PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 10,
        startupMode = StartupMode.COLD,
        compilationMode = CompilationMode.Partial(),
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait(demoIntent("Perf"))
        Thread.sleep(3_200)
        device.wait(Until.hasObject(By.text("1000 chars")), 5_000)
        device.findObject(By.text("1000 chars")).click()
        Thread.sleep(3_200)
    }
}
