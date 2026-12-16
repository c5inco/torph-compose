package des.c5inco.torph.benchmark

import android.content.Intent
import androidx.benchmark.macro.MacrobenchmarkScope

internal fun MacrobenchmarkScope.demoIntent(screen: String? = null) = Intent(Intent.ACTION_MAIN).apply {
    addCategory(Intent.CATEGORY_LAUNCHER)
    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    // Only the benchmark application ID has a suffix; the activity class is the same in both builds.
    setClassName(this@demoIntent.packageName, "des.c5inco.torph.demo.MainActivity")
    if (screen != null) putExtra("demoScreen", screen)
}
