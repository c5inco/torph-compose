// Keep the 0.2.0 JVM facade so compiled callers and the Baseline Profile still resolve.
@file:JvmName("ReducedMotionKt")

package des.c5inco.torph.compose

import android.animation.ValueAnimator
import android.content.Context
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** True when the system asks for animations to be skipped (animator duration scale is 0). */
public fun isReducedMotion(context: Context): Boolean =
    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ValueAnimator.areAnimatorsEnabled()) ||
        animatorScaleOff(context)

private fun animatorScaleOff(context: Context): Boolean = try {
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
} catch (_: Exception) {
    false
}

// DisposableEffect and the observer both run on the main thread. Keep one registration while
// any label is mounted, without retaining the activity that mounted the first label.
private object AnimatorScale : ContentObserver(Handler(Looper.getMainLooper())) {
    private val subscribers = mutableSetOf<MutableState<Boolean>>()
    private var application: Context? = null

    fun subscribe(context: Context, state: MutableState<Boolean>) {
        if (subscribers.isEmpty()) {
            // A preview or test host without an application keeps its initial preference.
            val app = context.applicationContext ?: return
            try {
                app.contentResolver.registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, this,
                )
                application = app
            } catch (_: SecurityException) {
                // Keep the initial value when the host disallows observing settings.
            }
        }
        subscribers.add(state)
        // Battery Saver can disable animators even when the configured scale is positive.
        if (application != null) state.value = isReducedMotion(context)
    }

    fun unsubscribe(state: MutableState<Boolean>) {
        subscribers.remove(state)
        if (subscribers.isEmpty()) {
            application?.contentResolver?.unregisterContentObserver(this)
            application = null
        }
    }

    override fun onChange(selfChange: Boolean) {
        // ValueAnimator's process cache can still be zero when the setting turns back on.
        val off = animatorScaleOff(application ?: return)
        for (subscriber in subscribers) subscriber.value = off
    }
}

/** Follows Android's animator duration scale while composed. */
@Composable
public actual fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    val reduced = remember(context) { mutableStateOf(isReducedMotion(context)) }
    DisposableEffect(reduced) {
        AnimatorScale.subscribe(context, reduced)
        onDispose { AnimatorScale.unsubscribe(reduced) }
    }
    return reduced.value
}
