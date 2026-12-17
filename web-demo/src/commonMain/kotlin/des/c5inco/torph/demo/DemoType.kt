package des.c5inco.torph.demo

import androidx.compose.ui.text.font.FontFamily

internal object DemoType {
    lateinit var fonts: Map<String, FontFamily>
    val geist
        get() = fonts.getValue("geist")

    val geistMono
        get() = fonts.getValue("geist_mono")

    val bitcountSingle
        get() = fonts.getValue("bitcount_single")
}
