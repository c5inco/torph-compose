package des.c5inco.torph.compose

import org.junit.Test
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import kotlin.test.assertTrue

/**
 * Code compiled against torph-compose before plugins calls these exact JVM signatures, so they must
 * stay public. The descriptors are copied from the classes built at 3cda79b.
 */
class JvmEntryPointsTest {
    @Test
    fun theTextMorphOverloadsFromBeforePluginsStillLink() {
        val textMorph = Class.forName("des.c5inco.torph.compose.TextMorphKt")
        assertMethod(
            textMorph, "TextMorph-b58rjM8",
            "(Ljava/lang/String;Landroidx/compose/ui/Modifier;Landroidx/compose/ui/text/TextStyle;JLdes/c5inco/torph/compose/MorphEase;" +
                "JZZLandroidx/compose/ui/text/intl/Locale;Ljava/lang/Integer;Ldes/c5inco/torph/core/Segmentation;" +
                "Ldes/c5inco/torph/compose/MorphSizeMode;Ldes/c5inco/torph/compose/MorphClip;ZZZLkotlin/jvm/functions/Function0;" +
                "Lkotlin/jvm/functions/Function0;Lkotlin/jvm/functions/Function0;Ldes/c5inco/torph/compose/TextMorphState;" +
                "Landroidx/compose/runtime/Composer;III)V",
        )
        assertMethod(
            textMorph, "TextMorph-TegcBts",
            "(Ljava/lang/Number;Landroidx/compose/ui/Modifier;Ljava/lang/Integer;Landroidx/compose/ui/text/TextStyle;J" +
                "Ldes/c5inco/torph/compose/MorphEase;JZLandroidx/compose/ui/text/intl/Locale;Ldes/c5inco/torph/core/Segmentation;" +
                "Ldes/c5inco/torph/compose/MorphSizeMode;Ldes/c5inco/torph/compose/MorphClip;ZZZLkotlin/jvm/functions/Function0;" +
                "Lkotlin/jvm/functions/Function0;Lkotlin/jvm/functions/Function0;Ldes/c5inco/torph/compose/TextMorphState;" +
                "Landroidx/compose/runtime/Composer;III)V",
        )
    }

    @Test
    fun theMorphOptionsConstructorAndCopyFromBeforePluginsStillLink() {
        val options = MorphOptions::class.java
        val fields = "Ldes/c5inco/torph/compose/MorphEase;JZZLjava/util/Locale;Ljava/lang/Integer;Ldes/c5inco/torph/core/Segmentation;" +
            "Ldes/c5inco/torph/compose/MorphSizeMode;ZLdes/c5inco/torph/compose/MorphClip;ZI"
        assertConstructor(options, "()V")
        assertConstructor(options, "(${fields}Lkotlin/jvm/internal/DefaultConstructorMarker;)V")
        assertConstructor(options, "(${fields}ILkotlin/jvm/internal/DefaultConstructorMarker;)V")
        assertMethod(options, "copy-WKFhF68", "($fields)Ldes/c5inco/torph/compose/MorphOptions;")
        assertMethod(
            options, "copy-WKFhF68\$default",
            "(Ldes/c5inco/torph/compose/MorphOptions;${fields}ILjava/lang/Object;)Ldes/c5inco/torph/compose/MorphOptions;",
        )
    }

    private fun assertMethod(type: Class<*>, name: String, descriptor: String) {
        val found = type.declaredMethods.filter { it.name == name }
        val match = found.firstOrNull { descriptor(it) == descriptor }
        assertTrue(match != null && Modifier.isPublic(match.modifiers), "$name$descriptor missing; has ${found.map(::descriptor)}")
    }

    private fun assertConstructor(type: Class<*>, descriptor: String) {
        val match = type.declaredConstructors.firstOrNull { descriptor(it) == descriptor }
        assertTrue(match != null && Modifier.isPublic(match.modifiers), "<init>$descriptor missing")
    }

    private fun descriptor(m: Method): String = "(" + m.parameterTypes.joinToString("") { it.descriptor() } + ")" + m.returnType.descriptor()

    private fun descriptor(c: Constructor<*>): String = "(" + c.parameterTypes.joinToString("") { it.descriptor() } + ")V"

    private fun Class<*>.descriptor(): String = when {
        this == Void.TYPE -> "V"
        this == java.lang.Boolean.TYPE -> "Z"
        this == java.lang.Integer.TYPE -> "I"
        this == java.lang.Long.TYPE -> "J"
        this == java.lang.Float.TYPE -> "F"
        this == java.lang.Double.TYPE -> "D"
        isArray -> "[" + componentType.descriptor()
        else -> "L" + name.replace('.', '/') + ";"
    }
}
