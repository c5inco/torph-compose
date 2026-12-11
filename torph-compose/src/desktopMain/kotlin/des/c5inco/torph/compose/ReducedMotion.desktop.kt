package des.c5inco.torph.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import java.awt.AWTError
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import java.beans.PropertyChangeListener

private const val GTK_ENABLE_ANIMATIONS = "gnome.Gtk/EnableAnimations"
private const val NET_ENABLE_ANIMATIONS = "gnome.Net/EnableAnimations"

internal fun isDesktopReducedMotion(
    isHeadless: Boolean = GraphicsEnvironment.isHeadless(),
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
 * Process-wide reduced-motion state: one toolkit listener for every [TextMorph], registered on first
 * use and never removed, so the value follows changes made while the app is running.
 */
private object DesktopReducedMotion {
    val reduced = mutableStateOf(false)

    init {
        guardedToolkit { toolkit ->
            val listener = PropertyChangeListener { reduced.value = isDesktopReducedMotion() }
            toolkit.addPropertyChangeListener(GTK_ENABLE_ANIMATIONS, listener)
            toolkit.addPropertyChangeListener(NET_ENABLE_ANIMATIONS, listener)
        }
        // Read after attaching so a change between the two is not lost.
        reduced.value = isDesktopReducedMotion()
    }
}

/**
 * Reads the desktop reduced-motion setting where the toolkit exposes it (currently
 * `gnome.Gtk/EnableAnimations` via XSETTINGS on Linux; macOS and Windows report `false`), and
 * follows changes made while the app is running. Call [TextMorph] with
 * `respectReducedMotion = false` or `disabled = true` to override it explicitly.
 */
@Composable
public actual fun rememberReducedMotion(): Boolean = DesktopReducedMotion.reduced.value

/** Runs [block] with the AWT toolkit unless headless or the toolkit cannot start; reduced motion is only a hint. */
private inline fun guardedToolkit(block: (Toolkit) -> Unit) {
    try {
        if (!GraphicsEnvironment.isHeadless()) block(Toolkit.getDefaultToolkit())
    } catch (_: Exception) {
    } catch (_: AWTError) {
    } catch (_: LinkageError) {
    }
}
