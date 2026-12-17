package des.c5inco.torph.compose

import androidx.compose.runtime.Composable

/**
 * Reads the platform reduced-motion setting: `prefers-reduced-motion` on the web, the animator duration scale on Android, and
 * `gnome.Gtk/EnableAnimations` on Linux/X11 Desktop. macOS and Windows Desktop always report `false`,
 * so pass `disabled = true` to [TextMorph] from your own preference there. Call [TextMorph] with
 * `respectReducedMotion = false` to ignore it.
 */
@Composable
public expect fun rememberReducedMotion(): Boolean
