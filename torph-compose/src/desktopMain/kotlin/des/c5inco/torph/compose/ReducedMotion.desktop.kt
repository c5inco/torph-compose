package des.c5inco.torph.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import java.awt.AWTError
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.beans.PropertyChangeListener
import java.util.concurrent.CopyOnWriteArraySet

private const val GTK_ENABLE_ANIMATIONS = "gnome.Gtk/EnableAnimations"
private const val NET_ENABLE_ANIMATIONS = "gnome.Net/EnableAnimations"

/**
 * Only the X11 toolkit exposes an animations setting (XSETTINGS). Elsewhere, skip AWT entirely so a
 * Compose app that never uses AWT (macOS, Windows, or an offscreen scene) does not start it.
 */
private val toolkitMayReportAnimations: Boolean by lazy {
    val os = System.getProperty("os.name").orEmpty().lowercase()
    !os.startsWith("mac") && !os.startsWith("windows") && !GraphicsEnvironment.isHeadless()
}

internal fun isDesktopReducedMotion(
    isHeadless: Boolean = !toolkitMayReportAnimations,
    desktopProperty: (String) -> Any? = { Toolkit.getDefaultToolkit().getDesktopProperty(it) },
): Boolean {
    if (isHeadless) return false
    return try {
        val animations = desktopProperty(GTK_ENABLE_ANIMATIONS) ?: desktopProperty(NET_ENABLE_ANIMATIONS)
        animations == false || (animations as? Number)?.toInt() == 0
    } catch (_: Exception) {
        false
    } catch (_: AWTError) {
        // Toolkit start-up can fail on a misconfigured display; reduced motion is only a hint.
        false
    } catch (_: LinkageError) {
        false
    }
}

/**
 * Process-wide reduced-motion value with one toolkit listener for every [TextMorph], registered on
 * first use and never removed, so the value follows changes made while the app is running.
 *
 * The value is a plain field rather than snapshot state: first use happens inside a composition,
 * where creating or writing a shared state object could be lost with a discarded snapshot or be
 * unreadable from the snapshot that triggered it. Each caller keeps its own state and subscribes.
 */
private object DesktopReducedMotion {
    private val lock = Any()
    private val subscribers = CopyOnWriteArraySet<(Boolean) -> Unit>()

    @Volatile
    var current: Boolean = false
        private set

    init {
        guardedToolkit { toolkit ->
            val listener = PropertyChangeListener { refresh() }
            toolkit.addPropertyChangeListener(GTK_ENABLE_ANIMATIONS, listener)
            toolkit.addPropertyChangeListener(NET_ENABLE_ANIMATIONS, listener)
        }
        // Read after attaching so a change between the two is not lost.
        refresh()
    }

    fun subscribe(subscriber: (Boolean) -> Unit) = subscribers.add(subscriber)

    fun unsubscribe(subscriber: (Boolean) -> Unit) = subscribers.remove(subscriber)

    // Serialised so a toolkit event racing the initial read cannot be overwritten by the older value.
    private fun refresh() = synchronized(lock) {
        val value = isDesktopReducedMotion()
        current = value
        for (subscriber in subscribers) subscriber(value)
    }
}

/**
 * Reads the desktop reduced-motion setting where the toolkit exposes it (currently
 * `gnome.Gtk/EnableAnimations` via XSETTINGS on Linux/X11; macOS and Windows report `false`), and
 * follows changes made while the app is running. Call [TextMorph] with
 * `respectReducedMotion = false` or `disabled = true` to override it explicitly.
 */
@Composable
public actual fun rememberReducedMotion(): Boolean {
    val reduced = remember { mutableStateOf(DesktopReducedMotion.current) }
    DisposableEffect(reduced) {
        val subscriber: (Boolean) -> Unit = { reduced.value = it }
        DesktopReducedMotion.subscribe(subscriber)
        // Catch a change between composing and subscribing.
        reduced.value = DesktopReducedMotion.current
        onDispose { DesktopReducedMotion.unsubscribe(subscriber) }
    }
    return reduced.value
}

/** Runs [block] with the AWT toolkit where it may report the setting; reduced motion is only a hint. */
private inline fun guardedToolkit(block: (Toolkit) -> Unit) {
    try {
        if (toolkitMayReportAnimations) block(Toolkit.getDefaultToolkit())
    } catch (_: Exception) {
    } catch (_: AWTError) {
    } catch (_: LinkageError) {
    }
}
