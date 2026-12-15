package des.c5inco.torph.compose

import android.Manifest
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds

@RunWith(AndroidJUnit4::class)
class LiveReducedMotionTest {
    @get:Rule val rule = createComposeRule()

    @SdkSuppress(minSdkVersion = 29) // adoptShellPermissionIdentity
    @Test
    fun mountedLabelSnapsInFlightAndAnimatesOnlyFutureChangesWhenReenabled() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val resolver = instrumentation.targetContext.contentResolver
        val key = Settings.Global.ANIMATOR_DURATION_SCALE
        val previous = Settings.Global.getString(resolver, key)
        var text by mutableStateOf("first")
        lateinit var state: TextMorphState
        lateinit var optedOut: TextMorphState
        rule.mainClock.autoAdvance = false

        fun awaitSnap(snap: Boolean) {
            rule.waitUntil(timeoutMillis = 5_000) {
                rule.mainClock.advanceTimeByFrame()
                state.options.snap == snap
            }
            rule.runOnIdle { assertFalse(optedOut.options.snap) }
        }

        instrumentation.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.WRITE_SECURE_SETTINGS)
        try {
            assertTrue(Settings.Global.putString(resolver, key, "1"))
            // The device may have started with animations disabled. Wait for the process cache too.
            rule.waitUntil(timeoutMillis = 5_000) { !isReducedMotion(instrumentation.targetContext) }
            rule.setContent {
                state = rememberTextMorphState()
                optedOut = rememberTextMorphState()
                TextMorph(text = text, state = state, duration = 10.seconds)
                TextMorph(text = text, state = optedOut, respectReducedMotion = false)
            }
            awaitSnap(false)
            text = "second"
            rule.mainClock.advanceTimeBy(100)
            rule.runOnIdle { assertTrue(state.isAnimating) }

            assertTrue(Settings.Global.putString(resolver, key, "0"))
            awaitSnap(true)
            rule.runOnIdle { assertFalse(state.isAnimating) }
            text = "third"
            rule.mainClock.advanceTimeBy(100)
            rule.runOnIdle { assertFalse(state.isAnimating) }

            assertTrue(Settings.Global.putString(resolver, key, "0.5"))
            awaitSnap(false)
            rule.runOnIdle { assertFalse(state.isAnimating) }
            text = "fourth"
            rule.mainClock.advanceTimeBy(100)
            rule.runOnIdle { assertTrue(state.isAnimating) }
        } finally {
            try {
                assertTrue(Settings.Global.putString(resolver, key, previous))
            } finally {
                instrumentation.uiAutomation.dropShellPermissionIdentity()
            }
        }
    }
}
