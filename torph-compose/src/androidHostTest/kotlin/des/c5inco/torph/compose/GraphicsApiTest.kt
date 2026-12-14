package des.c5inco.torph.compose

import java.io.File
import java.util.jar.JarFile
import kotlin.test.assertTrue
import org.junit.Test

class GraphicsApiTest {
    @Test fun newerPlatformTypesStayInBlurredInk() {
        // JVM class files store referenced types as UTF-8 constants, including method descriptors.
        val declaration = Regex("""<class name="(android/[^\"]+)" since="(\d+)"""")
        val forbidden = File(System.getProperty("apiVersions")).useLines { lines ->
            lines.mapNotNull { declaration.find(it)?.groupValues }
                .filter { it[2].toInt() > 24 }.map { it[1] }.toSet()
        }
        val type = Regex("android/[\\w/$]+")
        var checkedDraw = false
        var checkedBlur = false
        fun checkClass(name: String, bytes: ByteArray) {
            val reference = type.findAll(bytes.toString(Charsets.ISO_8859_1)).firstOrNull { it.value in forbidden }
            if (name == "BlurredInk.class" || name == "BlurredInk\$Companion.class") {
                if (reference != null) checkedBlur = true
            } else {
                assertTrue(reference == null, "$name references ${reference?.value}")
                if (name == "MorphDrawKt.class") checkedDraw = true
            }
        }
        val pkg = "des/c5inco/torph/"
        for (owner in listOf(TextMorphState::class.java, des.c5inco.torph.plugins.MaskSide::class.java)) {
            val classes = File(owner.protectionDomain.codeSource.location.toURI())
            if (classes.isDirectory) {
                classes.resolve(pkg).walk().filter { it.extension == "class" }.forEach { checkClass(it.name, it.readBytes()) }
            } else JarFile(classes).use { jar ->
                for (entry in jar.entries()) if (entry.name.startsWith(pkg) && entry.name.endsWith(".class")) {
                    checkClass(entry.name.substringAfterLast('/'), jar.getInputStream(entry).use { it.readBytes() })
                }
            }
        }
        assertTrue(checkedDraw && checkedBlur)
    }
}
