package des.c5inco.torph.compose

import android.os.Build

// Its own file class: PlatformInk's paints must not load where only the API level is read.
internal actual val effectApiLevel: Int get() = Build.VERSION.SDK_INT
