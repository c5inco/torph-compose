package des.c5inco.torph.core

public actual class MorphLocale(tag: String) {
    public val tag: String = canonical(tag)

    override fun equals(other: Any?): Boolean = other is MorphLocale && tag == other.tag

    override fun hashCode(): Int = tag.hashCode()

    public companion object {
        public val ROOT: MorphLocale = MorphLocale("und")

        public fun forLanguageTag(tag: String): MorphLocale = MorphLocale(tag)
    }
}

private fun canonical(tag: String): String =
    js("(() => {try{return Intl.getCanonicalLocales(tag)[0]}catch{return 'und'}})()")

private fun systemTag(): String = js("new Intl.NumberFormat().resolvedOptions().locale")

internal actual fun defaultLocale() = MorphLocale(systemTag())

private fun parts(tag: String): String =
    js(
        """(() => {
    const parts=new Intl.NumberFormat([tag,'en-US'],{useGrouping:true}).formatToParts(-12345.6);
    return ['decimal','group','minusSign'].map(t=>parts.find(p=>p.type===t).value).join('')
})()"""
    )

internal actual fun symbols(locale: MorphLocale): NumberSymbols {
    val p = parts(locale.tag)
    return NumberSymbols(p[0], p[1], p[2])
}

private fun number(tag: String, n: String, min: Int, max: Int): String =
    js(
        "new Intl.NumberFormat([tag,'en-US'],{minimumFractionDigits:min,maximumFractionDigits:max,useGrouping:true}).format(n)"
    )

/** Intl supports zero through 100 fraction digits. Keep out-of-range requests renderable. */
public actual fun formatNumber(value: Number, decimals: Int?, locale: MorphLocale): String {
    val precision = decimals?.coerceIn(0, 100)
    val decimal = when (value) {
        is Long, is Float -> value.toString()
        else -> value.toDouble().toString()
    }
    return number(locale.tag, decimal, precision ?: 0, precision ?: 3)
}
