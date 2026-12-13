package des.c5inco.torph.compose

import java.io.File
import java.util.jar.JarFile
import kotlin.test.assertTrue
import org.junit.Test

class GraphicsApiTest {
    @Test fun newerPlatformTypesStayInBlurredInk() {
        // JVM class files store referenced types as UTF-8 constants, including method descriptors.
        val forbidden = Regex("android/graphics/(RenderNode|RecordingCanvas|RenderEffect)")
        val classes = File(TextMorphState::class.java.protectionDomain.codeSource.location.toURI())
        var checkedDraw = false
        var checkedBlur = false
        fun checkClass(name: String, bytes: ByteArray) {
            val reference = forbidden.find(bytes.toString(Charsets.ISO_8859_1))
            if (name.startsWith("BlurredInk")) {
                if (reference != null) checkedBlur = true
            } else {
                assertTrue(reference == null, "$name references ${reference?.value}")
                if (name == "MorphDrawKt.class") checkedDraw = true
            }
        }
        val pkg = "des/c5inco/torph/compose/"
        if (classes.isDirectory) {
            classes.resolve(pkg).walk().filter { it.extension == "class" }.forEach { checkClass(it.name, it.readBytes()) }
        } else JarFile(classes).use { jar ->
            for (entry in jar.entries()) if (entry.name.startsWith(pkg) && entry.name.endsWith(".class")) {
                checkClass(entry.name.substringAfterLast('/'), jar.getInputStream(entry).use { it.readBytes() })
            }
        }
        assertTrue(checkedDraw && checkedBlur)
    }
}
