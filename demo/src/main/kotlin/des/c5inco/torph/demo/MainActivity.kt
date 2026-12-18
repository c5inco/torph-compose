package des.c5inco.torph.demo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Each benchmark warm-up opens the normal demo with the same renderer configuration.
        des.c5inco.torph.compose.TextMorphDiagnostics.forceEagerPreparation = false
        enableEdgeToEdge()
        setContent {
            val sample = intent.getStringExtra("shortChange")
            val mode = intent.getStringExtra("firstLayout")
            val colorBlur = intent.getStringExtra("colorBlur")
            when {
                sample != null -> des.c5inco.torph.demo.screens.ShortChangeScreen(sample)
                colorBlur != null -> des.c5inco.torph.demo.screens.ColorBlurBenchmarkScreen(colorBlur)
                mode == null -> DemoApp(Screen.entries.find { it.name == intent.getStringExtra("demoScreen") })
                else -> des.c5inco.torph.demo.screens.FirstLayoutScreen(
                    mode, intent.getIntExtra("labels", 8), intent.getBooleanExtra("repeated", false),
                    intent.getBooleanExtra("logTimings", false),
                )
            }
        }
    }
}
