package des.c5inco.torph.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
 * Reads the desktop reduced-motion setting where the toolkit exposes it (currently
 * `gnome.Gtk/EnableAnimations` via XSETTINGS on Linux; macOS and Windows report `false`), and
 * follows changes made while the app is running. Call [TextMorph] with
 * `respectReducedMotion = false` or `disabled = true` to override it explicitly.
 */
@Composable
public actual fun rememberReducedMotion(): Boolean {
    var reduced by remember { mutableStateOf(isDesktopReducedMotion()) }
    DisposableEffect(Unit) {
        val toolkit = desktopToolkitOrNull()
        val listener = PropertyChangeListener { reduced = isDesktopReducedMotion() }
        toolkit?.addPropertyChangeListener(GTK_ENABLE_ANIMATIONS, listener)
        toolkit?.addPropertyChangeListener(NET_ENABLE_ANIMATIONS, listener)
        onDispose {
            toolkit?.removePropertyChangeListener(GTK_ENABLE_ANIMATIONS, listener)
            toolkit?.removePropertyChangeListener(NET_ENABLE_ANIMATIONS, listener)
        }
    }
    return reduced
}

private fun desktopToolkitOrNull(): Toolkit? = try {
    if (GraphicsEnvironment.isHeadless()) null else Toolkit.getDefaultToolkit()
} catch (_: Exception) {
    null
} catch (_: AWTError) {
    null
} catch (_: LinkageError) {
    null
}
