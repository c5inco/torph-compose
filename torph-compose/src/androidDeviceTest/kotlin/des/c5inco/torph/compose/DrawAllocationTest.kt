package des.c5inco.torph.compose

import android.os.Debug
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import androidx.test.ext.junit.runners.AndroidJUnit4
import des.c5inco.torph.core.Segmentation
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.milliseconds

/**
 * Steady-state per-frame allocation while ~200 segments animate. Measures process-wide
 * ART allocation across real frames, so the number includes Compose's own per-frame work;
 * the assertion is a generous ceiling meant to catch regressions like per-segment lambdas or
 * string building in the draw lambda, not to prove zero.
 */
@RunWith(AndroidJUnit4::class)
class DrawAllocationTest {
    @get:Rule
    val rule = createComposeRule()

    private val a = "lorem ipsum dolor sit amet consectetur adipiscing elit sed do eiusmod tempor incididunt ut labore et dolore magna aliqua ut enim ad minim veniam quis nostrud exercitation ullamco laboris nisi 123 aliquip"
    private val b = "lorem ipsum dolor sat amet consectetur adipiscing elit sed do eiusmod tempor incididunt ut labore et dolore magna aliqua ut enim ad minim veniam quis nostrud exercitation ullamco laboris nisi 987 aliquip!"

    @Test fun steadyStateDrawAllocatesLittle() = sample(null)
    @Test fun classicDrawAllocatesLittle() = sample(listOf(des.c5inco.torph.plugins.classic()))

    private fun sample(plugins: List<MorphPlugin>?) {
        var text by mutableStateOf(a)
        lateinit var state: TextMorphState
        rule.mainClock.autoAdvance = false
        rule.setContent {
            state = rememberTextMorphState()
            TextMorph(
                text = text,
                state = state,
                plugins = plugins,
                style = TextStyle(fontSize = 16.sp),
                segmentation = Segmentation.GRAPHEME,
                duration = 4000.milliseconds,
                respectReducedMotion = false,
            )
        }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        text = b
        // Warm-up: the diff frame plus a few animated frames (JIT, caches).
        repeat(10) { rule.mainClock.advanceTimeByFrame() }
        rule.waitForIdle() // Android measure/layout is outside the virtual frame clock.
        assertTrue("morph must start before allocation sampling", state.isAnimating)
        Runtime.getRuntime().gc()
        val frames = 60
        val before = allocatedBytes()
        repeat(frames) { rule.mainClock.advanceTimeByFrame() }
        val bytes = allocatedBytes() - before
        val perFrame = bytes / frames
        reportAllocation("${if (plugins == null) "default" else "classic"} live=${state.liveCount} bytes=$bytes bytes/frame=$perFrame")
        Log.i("DrawAllocationTest", "live=${state.liveCount} bytes/frame=$perFrame")
        assertTrue("segments should still be animating", state.isAnimating)
        // TODO: Lower back to 12 KB once this builds against Compose 1.13 or later. Compose 1.12
        //  allocates a ~40-byte lambda in every drawText of a TextLayoutResult (AndroidParagraph.paint),
        //  about 8 KB per frame at ~200 segments that the draw path here does not cause. With Compose
        //  1.10 or the 1.13 alphas this test reads 3-5 KB. See docs/BENCHMARKS.md, "Allocation guard".
        assertTrue("allocated $perFrame bytes/frame for ${state.liveCount} live segments", perFrame < 16 * 1024)
    }

    private fun allocatedBytes(): Long = Debug.getRuntimeStat("art.gc.bytes-allocated")?.toLongOrNull() ?: 0L
}

internal fun reportAllocation(value: String) {
    androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().sendStatus(2,
        android.os.Bundle().apply { putString("allocation", value) })
}
