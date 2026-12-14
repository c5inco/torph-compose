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
            if (intent.getBooleanExtra("classicWalk", false)) des.c5inco.torph.demo.screens.ClassicWalkScreen()
            else if (sample != null) des.c5inco.torph.demo.screens.ShortChangeScreen(sample)
            else if (mode == null) DemoApp()
            else des.c5inco.torph.demo.screens.FirstLayoutScreen(
                mode, intent.getIntExtra("labels", 8), intent.getBooleanExtra("repeated", false),
                intent.getBooleanExtra("logTimings", false),
            )
        }
    }
}
