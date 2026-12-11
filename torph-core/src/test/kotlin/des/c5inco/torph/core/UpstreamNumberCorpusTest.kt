package des.c5inco.torph.core

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Port of upstream torph 0.2.0's shared number corpus (`packages/test-cases/src/number-cases.ts`,
 * `number-verify.ts`, and `packages/torph/src/lib/text-morph/utils/__tests__/number-segment.test.ts`).
 *
 * Every expectation is derived from upstream's case definitions.
 */
class UpstreamNumberCorpusTest {
    private data class Result(val pass: Boolean, val detail: String)

    private data class AlignOptions(
        val cursor: Int? = null,
        val decimalChar: String = ".",
    )

    private data class NumberCorpusCase(
        val label: String,
        val verify: () -> Result,
    )

    private fun alignment(
        from: String,
        to: String,
        options: AlignOptions = AlignOptions(),
    ): List<Int?> {
        val before = segmentNumber(from)
        val after = segmentNumber(to, before, options.cursor, options.decimalChar)
        val positions = before.withIndex().associate { (i, s) -> s.id to i }
        return after.map { positions[it.id] }
    }

    private fun render(places: List<Int?>): String =
        places.joinToString(",", "[", "]") { it?.toString() ?: "·" }

    private fun verifyAlignment(
        from: String,
        to: String,
        expected: List<Int?>,
        options: AlignOptions = AlignOptions(),
    ): Result {
        val places = alignment(from, to, options)
        val pass = places == expected
        return Result(
            pass,
            if (pass) "${render(places)} as expected" else "expected ${render(expected)}, got ${render(places)}",
        )
    }

    private fun verifyPlaces(
        from: String,
        to: String,
        pairs: List<Pair<Int, Int?>>,
        options: AlignOptions = AlignOptions(),
    ): Result {
        val places = alignment(from, to, options)
        val wrong = pairs.filter { (newIndex, oldIndex) -> places.getOrNull(newIndex) != oldIndex }
        return Result(
            wrong.isEmpty(),
            if (wrong.isNotEmpty()) {
                wrong.joinToString("; ") { (ni, oi) ->
                    "\"${to[ni]}\" at $ni should come from ${oi ?: "nowhere"}, came from ${places.getOrNull(ni) ?: "nowhere"}"
                }
            } else {
                "${pairs.size} places held ${render(places)}"
            },
        )
    }

    private fun verifyPersistedCount(
        from: String,
        to: String,
        min: Int,
        options: AlignOptions = AlignOptions(),
    ): Result {
        val places = alignment(from, to, options)
        val held = places.count { it != null }
        return Result(
            held >= min,
            if (held >= min) "$held of ${places.size} persisted" else "only $held persisted, expected >= $min",
        )
    }

    private fun verifyUniqueIds(values: List<String>, options: AlignOptions = AlignOptions()): Result {
        var prev: List<MorphSegment>? = null
        for (value in values) {
            val segs = segmentNumber(value, prev, options.cursor, options.decimalChar)
            val seen = HashSet<String>()
            for (s in segs) {
                if (!seen.add(s.id)) {
                    return Result(false, "\"$value\" repeats ID ${s.id}")
                }
            }
            prev = segs
        }
        return Result(true, "IDs unique across ${values.size} steps")
    }

    private fun verifyNumberCycleStability(
        a: String,
        b: String,
        anchorIndex: Int,
        options: AlignOptions = AlignOptions(),
    ): Result {
        var segs = segmentNumber(a)
        val anchor = segs.getOrNull(anchorIndex)
            ?: return Result(false, "no character at index $anchorIndex of \"$a\"")
        for (i in 0 until 4) {
            val next = if (i % 2 == 0) b else a
            segs = segmentNumber(next, segs, null, options.decimalChar)
            if (segs.none { it.id == anchor.id }) {
                return Result(false, "\"${anchor.text}\" (${anchor.id}) dropped at cycle ${i + 1} (\"$next\")")
            }
        }
        val landed = segs.indexOfFirst { it.id == anchor.id }
        val pass = landed == anchorIndex
        return Result(
            pass,
            if (pass) {
                "\"${anchor.text}\" stable at index $anchorIndex across 4 cycles"
            } else {
                "\"${anchor.text}\" returned to index $landed, not $anchorIndex"
            },
        )
    }

    private fun verifyNoLateralShift(
        from: String,
        to: String,
        minPersisted: Int = 1,
        options: AlignOptions = AlignOptions(),
    ): Result {
        val places = alignment(from, to, options)
        val held = places.count { it != null }
        if (held < minPersisted) {
            return Result(false, "only $held characters persisted, expected at least $minPersisted")
        }
        val shifted = places.withIndex().filter { (i, origin) -> origin != null && origin != i }
        return Result(
            shifted.isEmpty(),
            if (shifted.isNotEmpty()) {
                shifted.joinToString("; ") { (i, origin) -> "\"${to[i]}\" slides $origin -> $i" }
            } else {
                "$held characters held their column"
            },
        )
    }

    private fun combineResults(vararg results: Result): Result =
        Result(results.all { it.pass }, results.joinToString("; ") { it.detail })

    private val numberCases: List<NumberCorpusCase> = listOf(
        // ── Place matching ──
        NumberCorpusCase("Counter tick") { verifyAlignment("100", "101", listOf(0, 1, null)) },
        NumberCorpusCase("Integer grows left") { verifyAlignment("99", "199", listOf(null, 0, 1)) },
        NumberCorpusCase("Mismatched digit mid-number") {
            verifyAlignment("1,234", "1,834", listOf(0, 1, null, 3, 4))
        },
        NumberCorpusCase("Every digit changes") {
            verifyAlignment("1234", "5678", listOf(null, null, null, null))
        },

        // ── Group separators ──
        NumberCorpusCase("Separator slides up a magnitude") {
            verifyAlignment("999,999", "1,000,000", listOf(null, null, null, null, null, 3, null, null, null))
        },
        NumberCorpusCase("Separator slides back down") {
            verifyAlignment("12,345", "1,234", listOf(0, null, 1, 3, 4))
        },
        NumberCorpusCase("Separator survives a round trip") {
            verifyNumberCycleStability("9,999", "10,000", 1)
        },

        // ── Affixes: currency, units, signs ──
        NumberCorpusCase("Currency to millions") {
            verifyPlaces("$999.50", "$1,000,000.00", listOf(0 to 0, 10 to null, 6 to null))
        },
        NumberCorpusCase("Trailing unit held") {
            verifyAlignment("1.25 MB", "1.5 MB", listOf(0, 1, null, 4, 5, 6))
        },
        NumberCorpusCase("Percent sign held") { verifyAlignment("0%", "50%", listOf(null, 0, 1)) },
        NumberCorpusCase("Negative sign enters") { verifyAlignment("5", "-5", listOf(null, 0)) },

        // ── Fractions and the decimal pivot ──
        NumberCorpusCase("Fraction grows right") { verifyAlignment("1.5", "1.55", listOf(0, 1, 2, null)) },
        NumberCorpusCase("Fixed decimals") { verifyPlaces("3.14", "2.72", listOf(1 to 1)) },
        NumberCorpusCase("Fixed-width clock") {
            verifyAlignment("09:59", "10:00", listOf(null, null, 2, null, null))
        },

        // ── Locale ──
        NumberCorpusCase("German separators") {
            verifyAlignment(
                "1.234,56",
                "12.345,67",
                listOf(0, 2, null, 3, 4, null, 5, null, null),
                AlignOptions(decimalChar = ","),
            )
        },
        NumberCorpusCase("Locale formatting") {
            verifyPersistedCount("1.234.567,89", "9.876.543,21", 4, AlignOptions(decimalChar = ","))
        },
        NumberCorpusCase("French narrow spaces") {
            verifyAlignment(
                "1\u202F234,56",
                "12\u202F345,67",
                listOf(0, 2, null, 3, 4, null, 5, null, null),
                AlignOptions(decimalChar = ","),
            )
        },

        // ── Cursor matching ──
        NumberCorpusCase("Cursor insert") {
            verifyAlignment("1234", "12934", listOf(0, 1, null, 2, 3), AlignOptions(cursor = 3))
        },
        NumberCorpusCase("Cursor delete") {
            verifyAlignment("$4.20", "$4.2", listOf(0, 1, 2, 3), AlignOptions(cursor = 4))
        },
        NumberCorpusCase("Typing a currency field") {
            verifyUniqueIds(listOf("$", "$2", "$20", "$420", "$4,020", "$4.20"))
        },
        NumberCorpusCase("Cursor grows a separator") {
            verifyAlignment("123", "1,234", listOf(0, null, 1, 2, null), AlignOptions(cursor = 5))
        },
        NumberCorpusCase("Cursor insert beside the same digit") {
            verifyAlignment("1,111", "11,111", listOf(0, null, 1, 2, 3, 4), AlignOptions(cursor = 2))
        },

        // ── Symbols and affixes that are not currency ──
        NumberCorpusCase("Currency symbol swaps") { verifyNoLateralShift("$99.00", "€99.00", 5) },
        NumberCorpusCase("Delta badge") {
            verifyAlignment("+2.4%", "\u22120.8%", listOf(null, null, 2, null, 4))
        },
        NumberCorpusCase("Compact suffix") { verifyAlignment("999K", "1.2K", listOf(null, null, null, 3)) },
        NumberCorpusCase("Scoreline") { verifyNoLateralShift("0 - 0", "1 - 0", 4) },

        // ── Tabular figures ──
        NumberCorpusCase("Tabular digits hold their column") { verifyNoLateralShift("1,234", "9,876") },
        NumberCorpusCase("Tabular currency counter") { verifyNoLateralShift("$1,234.50", "$9,876.50", 4) },
        NumberCorpusCase("Tabular width change") {
            verifyPlaces("9,999", "10,000", listOf(2 to 1, 0 to null))
        },

        // ── Edges ──
        NumberCorpusCase("Repeated digit shrinks") { verifyAlignment("1111", "111", listOf(1, 2, 3)) },
        NumberCorpusCase("Empty and back") {
            combineResults(
                verifyAlignment("", "42", listOf(null, null)),
                verifyUniqueIds(listOf("", "42", "")),
            )
        },

        // ── Invariants ──
        NumberCorpusCase("IDs stay unique") {
            verifyUniqueIds(listOf("1", "11", "111", "1,111", "11,111", "1,111", "111", "11", "1"))
        },
    )

    @Test
    fun `all 32 upstream number corpus cases pass`() {
        assertEquals(32, numberCases.size)
        for (c in numberCases) {
            val result = c.verify()
            assertTrue(result.pass, "[${c.label}] ${result.detail}")
        }
    }

    @Test
    fun `upstream number corpus transitions align identically through diffMorph on MorphSegmenter and SimpleSegmenter`() {
        val en = Locale.US
        val de = Locale.GERMANY
        val pairs = listOf(
            Triple("100", "101", en),
            Triple("99", "199", en),
            Triple("1,234", "1,834", en),
            Triple("999,999", "1,000,000", en),
            Triple("12,345", "1,234", en),
            Triple("$1,234.50", "$9,876.50", en),
            Triple("9,999", "10,000", en),
            Triple("1.234,50", "1.284,50", de),
            Triple("1111", "111", en),
        )
        for (segmenter in listOf<Segmenter>(MorphSegmenter, SimpleSegmenter)) {
            for ((from, to, locale) in pairs) {
                val decimal = decimalSeparator(locale)
                val directBefore = segmentNumber(from, decimalChar = decimal)
                val directAfter = segmentNumber(to, directBefore, decimalChar = decimal)
                val directPos = directBefore.withIndex().associate { (i, s) -> s.id to i }
                val expectedAlignment = directAfter.map { directPos[it.id] }

                val morphBefore = segmentMorph(from, locale, segmenter)
                val morphAfter = diffMorph(morphBefore, to, locale, segmenter)
                val morphPos = morphBefore.withIndex().associate { (i, s) -> s.id to i }
                val actualAlignment = morphAfter.segments.map { morphPos[it.id] }

                assertEquals(
                    expectedAlignment,
                    actualAlignment,
                    "[$segmenter] diffMorph alignment for \"$from\" -> \"$to\" ($locale)",
                )
                assertEquals(to, morphAfter.text)
            }
        }
    }

    @Test
    fun `decimalSeparator reads locale and falls back to dot for invalid tag`() {
        assertEquals(".", decimalSeparator(Locale.forLanguageTag("en")))
        assertEquals(".", decimalSeparator(Locale.US))
        assertEquals(",", decimalSeparator(Locale.forLanguageTag("de-DE")))
        assertEquals(",", decimalSeparator(Locale.forLanguageTag("fr-FR")))
        assertEquals(".", decimalSeparator(Locale.forLanguageTag("en_US")))
        assertEquals(".", decimalSeparator(Locale.forLanguageTag("not-a-valid-tag")))
    }

    @Test
    fun `segmentNumber assigns contiguous character offsets and digit or symbol kinds`() {
        val segs = segmentNumber("$1,234.50")
        assertEquals("$1,234.50", segs.joinToString("") { it.text })
        assertEquals((0 until 9).toList(), segs.map { it.index })
        assertEquals((1..9).toList(), segs.map { it.end })
        assertEquals(
            listOf("symbol", "digit", "symbol", "digit", "digit", "digit", "symbol", "digit", "digit"),
            segs.map { it.kind },
        )
    }
}
