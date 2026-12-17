package des.c5inco.torph.core
private var nextId = 0L
private val counters = mutableMapOf<String, Long>()

internal actual fun newNumberId() = nextId++

internal actual fun newPluginId(name: String): Long {
    val n = counters[name] ?: 0L
    counters[name] = n + 1
    return n
}

internal actual fun String.scalarAt(i: Int): Int {
    val c = this[i]
    if (!c.isHighSurrogate() || i + 1 == length || !this[i + 1].isLowSurrogate()) return c.code
    return 65536 + ((c.code - 0xd800) shl 10) + (this[i + 1].code - 0xdc00)
}

internal actual fun String.scalarBefore(i: Int) =
    if (i >= 2 && this[i - 1].isLowSurrogate() && this[i - 2].isHighSurrogate()) scalarAt(i - 2)
    else this[i - 1].code

internal actual fun scalarSize(cp: Int) = if (cp >= 65536) 2 else 1

internal actual fun singleScalar(s: String) =
    s.isNotEmpty() && scalarSize(s.scalarAt(0)) == s.length

internal actual fun StringBuilder.appendScalar(cp: Int) {
    if (cp < 65536) append(cp.toChar())
    else {
        append((0xd800 + ((cp - 65536) shr 10)).toChar())
        append((0xdc00 + (cp and 1023)).toChar())
    }
}

internal actual fun letter(cp: Int): Boolean = js("""/\p{L}/u.test(String.fromCodePoint(cp))""")

internal actual fun decimalDigit(cp: Int): Boolean =
    js("""/\p{Nd}/u.test(String.fromCodePoint(cp))""")

internal actual fun letterOrDigit(cp: Int) = letter(cp) || decimalDigit(cp)

internal actual fun space(cp: Int): Boolean =
    js(
        """/[\u0009-\u000d\u001c-\u0020\u1680\u2000-\u2006\u2008-\u200a\u2028\u2029\u205f\u3000]/u.test(String.fromCodePoint(cp))"""
    )

internal actual fun currency(cp: Int): Boolean = js("""/\p{Sc}/u.test(String.fromCodePoint(cp))""")

internal actual fun control(cp: Int): Boolean =
    js("""/[\p{Cc}\p{Zl}\p{Zp}]/u.test(String.fromCodePoint(cp))""")

internal actual fun mark(cp: Int): Boolean = js("""/\p{M}/u.test(String.fromCodePoint(cp))""")

internal actual fun spacingOrEnclosing(cp: Int): Boolean =
    js("""/[\p{Mc}\p{Me}]/u.test(String.fromCodePoint(cp))""")

private fun compile(pattern: String): JsAny = js("new RegExp(pattern,'u')")

private fun matches(regex: JsAny, cp: Int): Boolean = js("regex.test(String.fromCodePoint(cp))")

private val scripts =
    compile(
        shapingScripts().joinToString("|") { name ->
            "\\p{Script=" +
                name.split('_').joinToString("_") {
                    it.lowercase().replaceFirstChar(Char::uppercaseChar)
                } +
                "}"
        }
    )

internal actual fun shapingLetterOrMark(cp: Int) = (letter(cp) || mark(cp)) && matches(scripts, cp)
