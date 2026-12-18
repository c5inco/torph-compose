package des.c5inco.torph.compose

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.platform.FontLoadResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import des.c5inco.torph.core.MorphLocale
import org.jetbrains.skia.Canvas as SkiaCanvas
import org.jetbrains.skia.FilterBlurMode
import org.jetbrains.skia.Font as SkiaFont
import org.jetbrains.skia.MaskFilter
import org.jetbrains.skia.Paint as SkiaPaint
import org.jetbrains.skia.Typeface
import kotlin.math.roundToInt

internal actual class BidiRangeBounds actual constructor() {
    actual fun bounds(full: TextLayoutResult, start: Int, end: Int) =
        full.getPathForRange(start, end).getBounds()
}

internal actual fun needsBidi(content: String) = content.any { it.code >= 0x590 }

private class WebMeasurerEntry(
    val resolver: FontFamily.Resolver,
    val density: Density,
    val densityValue: Float,
    val fontScale: Float,
    val direction: LayoutDirection,
    val locales: LocaleList,
    val measurer: TextMeasurer,
)

private val webMeasurers = ArrayList<WebMeasurerEntry>()

@Composable
internal actual fun rememberSharedTextMeasurer(): TextMeasurer {
    val resolver = LocalFontFamilyResolver.current
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val locales = LocaleList.current
    return remember(resolver, density, density.density, density.fontScale, direction, locales) {
        val index = webMeasurers.indexOfFirst {
            it.resolver == resolver && it.density == density &&
                it.densityValue == density.density && it.fontScale == density.fontScale &&
                it.direction == direction && it.locales == locales
        }
        if (index >= 0) {
            val entry = webMeasurers.removeAt(index)
            webMeasurers.add(entry)
            entry.measurer
        } else {
            val measurer = TextMeasurer(
                defaultFontFamilyResolver = resolver,
                defaultDensity = density,
                defaultLayoutDirection = direction,
                cacheSize = 512,
            )
            if (webMeasurers.size == 16) webMeasurers.removeAt(0)
            webMeasurers.add(
                WebMeasurerEntry(resolver, density, density.density, density.fontScale, direction, locales, measurer)
            )
            measurer
        }
    }
}

private val springs = mutableMapOf<MorphEase.Spring, SpringTiming>()

internal actual fun MorphEase.Spring.timing(): SpringTiming {
    val t = springs.remove(this) ?: SpringTiming(this)
    if (springs.size >= 64) springs.remove(springs.keys.first())
    springs[this] = t
    return t
}

internal actual fun <K, V> maskCache() = LinkedHashMap<K, V>(8)

private val origin = kotlin.time.TimeSource.Monotonic.markNow()

internal actual fun clockNs() = origin.elapsedNow().inWholeNanoseconds

internal actual fun millis(ns: Long) = (ns / 1e6).toString() + "ms"

internal actual fun radians(d: Double) = d * (kotlin.math.PI / 180)

private fun tag(): String = js("new Intl.NumberFormat().resolvedOptions().locale")

internal actual fun systemLocale() = MorphLocale(tag())

internal actual fun rootLocale() = MorphLocale.ROOT

internal actual fun parseLocale(tag: String) = MorphLocale.forLanguageTag(tag)

internal actual fun digitAtStart(s: String): Int {
    val cp = s.scalarAt(0)
    if (!decimalDigit(cp)) return -1
    var zero = cp
    while (decimalDigit(zero - 1)) zero--
    return (cp - zero) % 10
}

internal actual fun glyph(cp: Int): String = js("String.fromCodePoint(cp)")

internal actual fun <T> unmodifiableList(list: List<T>): List<T> = list

private fun reduced(): Boolean = js("matchMedia('(prefers-reduced-motion: reduce)').matches")

private fun observeMotion(update: (Boolean) -> Unit): () -> Unit =
    js(
        """(() => {
    const query = matchMedia('(prefers-reduced-motion: reduce)');
    const listener = () => update(query.matches);
    query.addEventListener('change', listener);
    return () => query.removeEventListener('change', listener);
})()"""
    )

@Composable
public actual fun rememberReducedMotion(): Boolean {
    var reducedMotion by remember { mutableStateOf(reduced()) }
    DisposableEffect(Unit) {
        val stop = observeMotion { reducedMotion = it }
        onDispose { stop() }
    }
    return reducedMotion
}

// Draw plain single-glyph blurred segments directly with Skia's MaskFilter on Wasm so
// blur()/smoke() render through the glyph atlas instead of per-letter WebGL saveLayer FBOs.
private val wasmMaskBlurFilters = arrayOfNulls<MaskFilter>(129)
private val wasmMaskPaint = SkiaPaint().apply { isAntiAlias = true }
private val wasmFontCache = LinkedHashMap<Long, SkiaFont>()

private fun maskBlur(radius: Float): MaskFilter? {
    val index = (radius * 2f).roundToInt().coerceIn(0, wasmMaskBlurFilters.lastIndex)
    if (index == 0) return null
    return wasmMaskBlurFilters[index]
        ?: MaskFilter.makeBlur(FilterBlurMode.NORMAL, index / 2f, respectCTM = true)
            .also { wasmMaskBlurFilters[index] = it }
}

private object BlankGlyph : FastBlurredGlyph {
    override fun draw(canvas: SkiaCanvas, x: Float, y: Float, alpha: Float, radius: Float) {}
}

private class MaskBlurredGlyph(
    private val text: String,
    private val font: SkiaFont,
    private val dx: Float,
    private val baseline: Float,
    private val color: Color,
) : FastBlurredGlyph {
    override fun draw(canvas: SkiaCanvas, x: Float, y: Float, alpha: Float, radius: Float) {
        wasmMaskPaint.color = color.copy(alpha = color.alpha * alpha).toArgb()
        wasmMaskPaint.maskFilter = maskBlur(radius)
        canvas.drawString(text, x + dx, y + baseline, font, wasmMaskPaint)
    }
}

internal actual fun createFastBlurredGlyph(ls: LiveSegment, color: Color): FastBlurredGlyph? {
    val text = ls.segment.text
    if (text.isBlank()) return BlankGlyph
    if (text.length != 1) return null
    val ch = text[0]
    if (ch !in '!'..'~') return null
    val input = ls.layout.layoutInput
    val style = input.style
    if (style.brush != null || style.shadow != null || style.textDecoration != null || style.background.alpha > 0f) {
        return null
    }
    val weight = style.fontWeight ?: FontWeight.Normal
    val fontStyle = style.fontStyle ?: FontStyle.Normal
    val synthesis = style.fontSynthesis ?: FontSynthesis.All
    val resolved = input.fontFamilyResolver.resolve(style.fontFamily, weight, fontStyle, synthesis).value
    val typeface = (resolved as? FontLoadResult)?.typeface ?: resolved as? Typeface ?: return null
    if (typeface.getUTF32Glyph(ch.code) == 0.toShort()) return null
    if (!style.fontSize.isSp) return null
    val sizePx = with(input.density) { style.fontSize.toPx() }
    if (sizePx <= 0f) return null
    val embolden = weight >= FontWeight.SemiBold && !typeface.isBold && synthesis != FontSynthesis.None
    val skew = fontStyle == FontStyle.Italic && !typeface.isItalic && synthesis != FontSynthesis.None
    val key = (typeface.uniqueId.toLong() shl 32) xor
        (sizePx.toRawBits().toLong() and 0xffffffffL) xor
        (if (embolden) 1L shl 62 else 0L) xor
        (if (skew) 1L shl 61 else 0L)
    val font = wasmFontCache[key] ?: SkiaFont(typeface, sizePx).apply {
        isEmboldened = embolden
        if (skew) skewX = -0.25f
        if (wasmFontCache.size >= 32) wasmFontCache.remove(wasmFontCache.keys.first())
        wasmFontCache[key] = this
    }
    val slice = ls.paragraphSlice
    val baseline = slice?.let { it.baseline - it.bounds.top } ?: ls.layout.firstBaseline
    val dx = if (slice == null) ls.layout.getLineLeft(0) else (ls.width - font.measureTextWidth(text)) * 0.5f
    val effectiveColor = when {
        color != Color.Unspecified -> color
        style.color != Color.Unspecified -> style.color
        else -> Color.Black
    }
    return MaskBlurredGlyph(text, font, dx, baseline, effectiveColor)
}
