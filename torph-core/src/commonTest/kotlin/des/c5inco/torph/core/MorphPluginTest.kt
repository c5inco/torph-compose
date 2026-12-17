package des.c5inco.torph.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * Port of upstream torph 0.2.0's cutting and matching plugin tests from
 * `packages/torph/src/lib/text-morph/__tests__/plugins.test.ts` and
 * `packages/torph/src/plugins/__tests__/plugins.test.ts` (`words`, `caseless`, `tokens`,
 * `odometer`, `rows`, `countup`).
 */
class MorphPluginTest {
    private val en: MorphLocale = testLocale("en")

    // ── Small real upstream plugins as MorphCutter test subjects ──

    private fun wordsPlugin(): MorphCutter = object : MorphCutter {
        override val name: String = "words"
        override fun claim(word: String, context: ClaimContext): Boolean = true
        override fun segment(word: String, context: SegmentContext): List<MorphSegment> =
            listOf(MorphSegment(id = context.id(word), text = word))
    }

    private fun caselessPlugin(): MorphCutter = object : MorphCutter {
        override val name: String = "caseless"
        override val fold: (String) -> String = { it.lowercase() }
        override fun touches(value: String): Boolean = NumbersCutter.touches(value)
        override fun claim(word: String, context: ClaimContext): Boolean = NumbersCutter.claim(word, context)
        override fun segment(word: String, context: SegmentContext): List<MorphSegment> =
            NumbersCutter.segment(word, context)
        override fun token(word: String): String = NumbersCutter.token(word)
        override fun affinity(from: String, to: String): Double? =
            if (from.equals(to, ignoreCase = true)) 1.0 else NumbersCutter.affinity(from, to)
    }

    private fun tokensPlugin(): MorphCutter {
        val tokenRegex = Regex("""[A-Z]+(?![a-z])|[A-Z]?[a-z]+|\d+|[^A-Za-z\d]""")
        val joinedRegex = Regex("""[a-z\d][A-Z]|[_/]|\w[.:-]\w""")

        fun splitTokens(word: String): List<String> =
            tokenRegex.findAll(word).map { it.value }.toList().ifEmpty { listOf(word) }

        fun kept(old: List<String>, next: List<String>): List<Int> {
            var from = 0
            return next.map { tok ->
                var at = -1
                for (i in from until old.size) {
                    if (old[i] == tok) {
                        at = i
                        break
                    }
                }
                if (at >= 0) from = at + 1
                at
            }
        }

        return object : MorphCutter {
            override val name: String = "tokens"
            override fun claim(word: String, context: ClaimContext): Boolean = joinedRegex.containsMatchIn(word)
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> {
                val prev = context.previous.orEmpty()
                val next = splitTokens(word)
                return kept(prev.map { it.text }, next).mapIndexed { i, at ->
                    if (at >= 0) {
                        MorphSegment(id = prev[at].id, text = next[i])
                    } else {
                        MorphSegment(id = context.id(next[i]), text = next[i])
                    }
                }
            }

            override fun affinity(from: String, to: String): Double? {
                if (!joinedRegex.containsMatchIn(from) || !joinedRegex.containsMatchIn(to)) return null
                val x = splitTokens(from)
                val y = splitTokens(to)
                return kept(x, y).count { it >= 0 }.toDouble() / maxOf(x.size, y.size)
            }
        }
    }

    private fun odometerPlugin(trend: String = "auto"): MorphCutter {
        val figureRegex = Regex("""^[^\d\s]{0,3}\d[\d.,:'\u00A0\u202F]*[^\d\s]{0,3}$""")
        val partsRegex = Regex("""^(\D*)(\d(?:.*\d)?)(\D*)$""")

        fun parts(text: String): List<List<String>> {
            val match = partsRegex.matchEntire(text)
            val before = match?.groupValues?.get(1).orEmpty()
            val core = match?.groupValues?.get(2).orEmpty()
            val after = match?.groupValues?.get(3).orEmpty()
            return listOf(before, core, after).map { p -> p.map { it.toString() } }
        }

        fun valueOf(text: String): Double {
            val match = partsRegex.matchEntire(text)
            val before = match?.groupValues?.get(1).orEmpty()
            val core = match?.groupValues?.get(2).orEmpty()
            val n = core.replace(Regex("""[^\d.]"""), "").toDoubleOrNull() ?: 0.0
            return if (Regex("""[-\u2212(]""").containsMatchIn(before)) -n else n
        }

        fun direction(from: String, to: String): String =
            if (trend == "up" || (trend == "auto" && (from.isEmpty() || valueOf(to) >= valueOf(from)))) {
                "wheel-up"
            } else {
                "wheel-down"
            }

        return object : MorphCutter {
            override val name: String = "odometer"
            override fun claim(word: String, context: ClaimContext): Boolean = figureRegex.matches(word)
            override fun token(word: String): String? = null
            override fun affinity(from: String, to: String): Double? =
                if (figureRegex.matches(from) && figureRegex.matches(to)) 1.0 else null

            override fun segment(word: String, context: SegmentContext): List<MorphSegment> {
                val previous = context.previous.orEmpty()
                val prevText = previous.joinToString("") { it.text }
                val kind = direction(prevText, word)
                val next = parts(word)
                val perChar = previous.all { it.text.length == 1 }
                val old = if (perChar) parts(prevText) else listOf(emptyList(), emptyList(), emptyList())
                var at = 0
                val was = old.map { part ->
                    val slice = previous.subList(at, at + part.size)
                    at += part.size
                    slice
                }
                val out = ArrayList<MorphSegment>()
                for (p in next.indices) {
                    val chars = next[p]
                    val prevSlice = was[p]
                    val shift = if (p > 0) prevSlice.size - chars.size else 0
                    for (i in chars.indices) {
                        val kept = prevSlice.getOrNull(i + shift)
                        val ch = chars[i]
                        out.add(
                            MorphSegment(
                                id = kept?.id ?: context.id(),
                                text = ch,
                                kind = if (ch.length == 1 && ch[0] in '0'..'9') kind else null,
                            ),
                        )
                    }
                }
                return out
            }
        }
    }

    private fun rowsPlugin(key: (String) -> String = { it }): MorphCutter = object : MorphCutter {
        override val name: String = "rows"
        override fun whole(value: String, context: WholeContext): List<MorphSegment> {
            val was = LinkedHashMap<String, String>()
            for (seg in context.previous) {
                if (seg.kind == "row") was[key(seg.text)] = seg.id
            }
            val breaks = context.previous.filter { it.text == "\n" }
            val lines = value.split("\n")
            val out = ArrayList<MorphSegment>(lines.size * 2)
            for (i in lines.indices) {
                val line = lines[i]
                val k = key(line)
                val kept = was.remove(k)
                if (i > 0) {
                    out.add(MorphSegment(id = breaks.getOrNull(i - 1)?.id ?: context.id(), text = "\n"))
                }
                out.add(MorphSegment(id = kept ?: context.id(), text = line, kind = "row"))
            }
            return out
        }
    }

    // ── claims ──

    @Test
    fun `author plugin claims words before built-in numbers`() {
        val plugins = listOf(wordsPlugin(), NumbersCutter)
        val segs = segmentMorph("$5 off", en, SimpleSegmenter, plugins)
        assertEquals(listOf("$5", " ", "off"), segs.map { it.text })
        assertTrue(segs.all { it.kind == null })
    }

    @Test
    fun `words plugin keeps changed words whole`() {
        val plugins = listOf(wordsPlugin(), NumbersCutter)
        val old = segmentMorph("hello world", en, SimpleSegmenter, plugins)
        val r = diffMorph(old, "hello there", en, SimpleSegmenter, plugins)
        assertEquals(listOf("hello", " ", "there"), r.segments.map { it.text })
        assertEquals(old[0].id, r.segments[0].id)
        assertTrue(r.splits.isEmpty())
    }

    // ── replaces and replacedBy ──

    @Test
    fun `pairs an arriving segment with the leaving one it replaces`() {
        val old = segmentMorph("cat", en, SimpleSegmenter)
        val r = diffMorph(old, "cut", en, SimpleSegmenter)
        val enteringU = r.enter.single()
        val leavingA = r.exit.single()
        assertEquals("u", enteringU.text)
        assertEquals("a", leavingA.text)
        assertEquals(leavingA, r.replaces[enteringU.id])
        assertEquals(enteringU, r.replacedBy[leavingA.id])
    }

    @Test
    fun `pairs replacements i-th to i-th within the same gap only`() {
        val old = segmentMorph("abc", en, SimpleSegmenter)
        val r = diffMorph(old, "axyc", en, SimpleSegmenter)
        assertEquals(listOf("x", "y"), r.enter.map { it.text })
        assertEquals(listOf("b"), r.exit.map { it.text })
        assertEquals("b", r.replaces[r.enter[0].id]?.text)
        assertNull(r.replaces[r.enter[1].id])
        assertEquals("x", r.replacedBy[r.exit[0].id]?.text)
    }

    // ── ctx.was ──

    @Test
    fun `PersistedSegment was reports previous text only when staying segment text changed`() {
        val positional = object : MorphCutter {
            override val name: String = "places"
            override fun claim(word: String, context: ClaimContext): Boolean = true
            override fun segment(word: String, context: SegmentContext): List<MorphSegment> =
                word.mapIndexed { i, ch ->
                    MorphSegment(id = context.previous?.getOrNull(i)?.id ?: context.id(), text = ch.toString())
                }

            override fun affinity(from: String, to: String): Double = 1.0
        }
        val old = segmentMorph("cat", en, SimpleSegmenter, listOf(positional))
        val r = diffMorph(old, "cut", en, SimpleSegmenter, listOf(positional))
        val changed = r.persist.filter { it.was != null }.map { "${it.was}>${it.new.text}" }
        assertEquals(listOf("a>u"), changed)
        assertTrue(r.enter.isEmpty())
        assertTrue(r.exit.isEmpty())
        assertFalse(r.isEmpty)
    }

    // ── maxShift ──

    @Test
    fun `maxShift makes a word travelling too far exit and enter fresh`() {
        val near = object : MorphCutter {
            override val name: String = "near"
            override val maxShift: Int = 3
        }
        val plugins = listOf(near, NumbersCutter)
        val old = segmentMorph("Processing Transaction", en, SimpleSegmenter, plugins)
        val r = diffMorph(old, "Transaction Safe", en, SimpleSegmenter, plugins)
        val oldIds = old.map { it.id }.toSet()
        // "Transaction" moved 11 characters (> 3), so nothing stayed.
        assertTrue(r.persist.isEmpty())
        assertTrue(r.segments.none { it.id in oldIds })
    }

    @Test
    fun `maxShift keeps a word moving within the limit and rejects one char past it`() {
        val near = object : MorphCutter {
            override val name: String = "near"
            override val maxShift: Int = 3
        }
        val plugins = listOf(near, NumbersCutter)

        // Shift of 1 (<= 3): stays.
        val old1 = segmentMorph("a Transaction", en, SimpleSegmenter, plugins)
        val r1 = diffMorph(old1, "an Transaction", en, SimpleSegmenter, plugins)
        assertEquals(
            old1.find { it.text == "Transaction" }?.id,
            r1.segments.find { it.text == "Transaction" }?.id,
        )

        // Shift of 3 (== 3, boundary): stays.
        val r3 = diffMorph(old1, "abcd Transaction", en, SimpleSegmenter, plugins)
        assertEquals(
            old1.find { it.text == "Transaction" }?.id,
            r3.segments.find { it.text == "Transaction" }?.id,
        )

        // Shift of 4 (> 3, boundary): exits and enters fresh.
        val r4 = diffMorph(old1, "abcde Transaction", en, SimpleSegmenter, plugins)
        assertNotEquals(
            old1.find { it.text == "Transaction" }?.id,
            r4.segments.find { it.text == "Transaction" }?.id,
        )
    }

    // ── fold & caseless ──

    @Test
    fun `fold keeps every letter ID when only case changes on single word`() {
        val lower = object : MorphCutter {
            override val name: String = "lower"
            override val fold: (String) -> String = { it.lowercase() }
            override fun affinity(from: String, to: String): Double? =
                if (from.equals(to, ignoreCase = true)) 1.0 else null
        }
        val plugins = listOf(lower, NumbersCutter)
        val old = segmentMorph("hello", en, SimpleSegmenter, plugins)
        val r = diffMorph(old, "HELLO", en, SimpleSegmenter, plugins)
        assertEquals("HELLO", r.segments.joinToString("") { it.text })
        assertEquals(old.map { it.id }, r.segments.map { it.id })
        assertEquals(listOf("h", "e", "l", "l", "o"), r.persist.map { it.was })
    }

    @Test
    fun `caseless keeps every letter when a multi-word string changes case`() {
        val plugins = listOf(caselessPlugin())
        val old = segmentMorph("hello world", en, SimpleSegmenter, plugins)
        val r = diffMorph(old, "Hello World", en, SimpleSegmenter, plugins)
        assertEquals("Hello World", r.segments.joinToString("") { it.text })
        assertTrue(r.exit.isEmpty())
        assertEquals(listOf("h>H", "w>W"), r.persist.filter { it.was != null }.map { "${it.was}>${it.new.text}" })
    }

    // ── whole & rows ──

    @Test
    fun `whole cuts the entire value and tracks previous across initial and subsequent calls`() {
        val seen = ArrayList<Int>()
        val wholePlugin = object : MorphCutter {
            override val name: String = "one"
            override fun whole(value: String, context: WholeContext): List<MorphSegment> {
                seen.add(context.previous.size)
                return listOf(MorphSegment(id = context.previous.firstOrNull()?.id ?: context.id(), text = value))
            }
        }
        val first = segmentMorph("first", en, SimpleSegmenter, listOf(wholePlugin))
        val second = diffMorph(first, "second value", en, SimpleSegmenter, listOf(wholePlugin))
        assertEquals(listOf(0, 1), seen)
        assertEquals(first.single().id, second.segments.single().id)
        assertEquals("second value", second.segments.single().text)
        assertEquals("first", second.persist.single().was)
        assertEquals(0, second.segments.single().index)
        assertEquals(12, second.segments.single().end)
    }

    @Test
    fun `whole returning null defers to the word-first diff`() {
        val selectiveWhole = object : MorphCutter {
            override val name: String = "selective"
            override fun whole(value: String, context: WholeContext): List<MorphSegment>? =
                if (value.startsWith("WHOLE:")) listOf(MorphSegment(id = context.id(), text = value)) else null
        }
        val old = segmentMorph("hello world", en, SimpleSegmenter, listOf(selectiveWhole, NumbersCutter))
        val r = diffMorph(old, "hello there", en, SimpleSegmenter, listOf(selectiveWhole, NumbersCutter))
        assertEquals(old.find { it.text == "hello" }?.id, r.segments.find { it.text == "hello" }?.id)
    }

    @Test
    fun `rows keeps each row by key when reordered and records changed row text in was`() {
        val plugins = listOf(rowsPlugin { line -> line.substringBefore(' ') })
        val old = segmentMorph("Ada 30\nGrace 20\nKatherine 10", en, SimpleSegmenter, plugins)
        val oldRows = old.filter { it.kind == "row" }
        assertEquals(3, oldRows.size)

        val r = diffMorph(old, "Katherine 40\nAda 30\nGrace 20", en, SimpleSegmenter, plugins)
        val newRows = r.segments.filter { it.kind == "row" }
        assertEquals(listOf(oldRows[2].id, oldRows[0].id, oldRows[1].id), newRows.map { it.id })
        assertEquals("Katherine 40", newRows[0].text)
        val katherinePersist = r.persist.single { it.new.id == oldRows[2].id }
        assertEquals("Katherine 10", katherinePersist.was)
        assertNull(r.persist.single { it.new.id == oldRows[0].id }.was)
    }

    // ── letters ──

    @Test
    fun `letters splits arriving plain words into graphemes`() {
        val letterPlugin = object : MorphCutter {
            override val name: String = "letters"
            override val letters: Boolean = true
        }
        val plugins = listOf(letterPlugin, NumbersCutter)
        val old = segmentMorph("hello", en, SimpleSegmenter, plugins)
        val r = diffMorph(old, "hello world", en, SimpleSegmenter, plugins)
        assertEquals(
            listOf("h", "e", "l", "l", "o", " ", "w", "o", "r", "l", "d"),
            r.segments.map { it.text },
        )
    }

    // ── touches ──

    @Test
    fun `touches gates the single-word fast path`() {
        val claimedWords = ArrayList<String>()
        val gated = object : MorphCutter {
            override val name: String = "gated"
            override fun touches(value: String): Boolean = '#' in value
            override fun claim(word: String, context: ClaimContext): Boolean {
                claimedWords.add(word)
                return word.startsWith("#")
            }

            override fun segment(word: String, context: SegmentContext): List<MorphSegment> =
                listOf(MorphSegment(id = context.id(word), text = word, kind = "tag"))
        }

        // Neither old nor new touches '#': fast path skips checking claim on the old word ("cart").
        val old = segmentMorph("cart", en, SimpleSegmenter, listOf(gated))
        claimedWords.clear()
        val r = diffMorph(old, "card", en, SimpleSegmenter, listOf(gated))
        assertEquals(listOf("c", "a", "r"), r.persist.map { it.new.text })
        assertFalse("cart" in claimedWords, "touches=false should bypass diff-level claim on old word")

        // When '#' is present, touches() returns true and the tag is claimed.
        val tagOld = segmentMorph("#v1", en, SimpleSegmenter, listOf(gated))
        val tagNew = diffMorph(tagOld, "#v2", en, SimpleSegmenter, listOf(gated))
        assertEquals("tag", tagNew.segments.single().kind)
    }

    // ── token & cursor through diffMorph ──

    @Test
    fun `token is namespaced per plugin and never collides with plain words`() {
        val old = segmentMorph("# and 5", en, SimpleSegmenter)
        val r = diffMorph(old, "# and 9", en, SimpleSegmenter)
        // Literal "#" must stay matched to "#", not to the number whose token is "#".
        assertEquals(old.first { it.text == "#" }.id, r.segments.first { it.text == "#" }.id)
        assertEquals(NumbersCutter.DIGIT, r.segments.last().kind)
    }

    @Test
    fun `cursorIndex is adjusted for word offset and ignored when multiple claimed words exist`() {
        val oldSingle = segmentMorph("Price 1234", en, SimpleSegmenter)
        // Caret at offset 9 in "Price 12934" -> offset 3 inside "12934".
        val rSingle = diffMorph(oldSingle, "Price 12934", en, SimpleSegmenter, cursorIndex = 9)
        val oldNumIds = oldSingle.filter { it.kind == NumbersCutter.DIGIT }.map { it.id }
        val newNumIds = rSingle.segments.filter { it.kind == NumbersCutter.DIGIT }.map { it.id }
        // 1, 2 persist before caret; 9 enters; 3, 4 persist after caret.
        assertEquals(oldNumIds[0], newNumIds[0])
        assertEquals(oldNumIds[1], newNumIds[1])
        assertFalse(newNumIds[2] in oldNumIds)
        assertEquals(oldNumIds[2], newNumIds[3])
        assertEquals(oldNumIds[3], newNumIds[4])

        // Two claimed numbers: cursorIndex=2 must be suppressed.
        // Under cursor=2, "1,111" -> "11,111" aligns [0, null, 1, 2, 3, 4] (comma persists).
        // Under place matching (cursor suppressed), it aligns [null, 0, null, 2, 3, 4] (leading 1 and comma enter).
        val oldDouble = segmentMorph("1,111 and 34", en, SimpleSegmenter)
        val rDouble = diffMorph(oldDouble, "11,111 and 34", en, SimpleSegmenter, cursorIndex = 2)
        val oldPos = oldDouble.withIndex().associate { (i, s) -> s.id to i }
        val firstNumAlignment = rDouble.segments.take(6).map { oldPos[it.id] }
        assertEquals(listOf(null, 0, null, 2, 3, 4), firstNumAlignment)
    }

    // ── tokens plugin ──

    @Test
    fun `tokens keeps shared identifier humps and path segments`() {
        val plugins = listOf(tokensPlugin(), NumbersCutter)

        val oldId = segmentMorph("getUserName", en, SimpleSegmenter, plugins)
        val rId = diffMorph(oldId, "getUserEmail", en, SimpleSegmenter, plugins)
        assertEquals(listOf("get", "User", "Email"), rId.segments.map { it.text })
        assertEquals(oldId[0].id, rId.segments[0].id)
        assertEquals(oldId[1].id, rId.segments[1].id)

        val oldPath = segmentMorph("src/lib/a.ts", en, SimpleSegmenter, plugins)
        val rPath = diffMorph(oldPath, "src/lib/b.ts", en, SimpleSegmenter, plugins)
        assertEquals("src/lib/b.ts", rPath.segments.joinToString("") { it.text })
        assertEquals(oldPath.take(4).map { it.id }, rPath.segments.take(4).map { it.id })
    }

    // ── odometer plugin ──

    @Test
    fun `odometer aligns places from the right, keeps prefix, handles growth and clock colons`() {
        val plugins = listOf(odometerPlugin())

        // $1,299 -> $1,300 keeps every box, tags digits as wheel-up, and reports was on changed digits.
        val old1 = segmentMorph("$1,299", en, SimpleSegmenter, plugins)
        val r1 = diffMorph(old1, "$1,300", en, SimpleSegmenter, plugins)
        assertEquals(old1.map { it.id }, r1.segments.map { it.id })
        assertEquals(4, r1.segments.count { it.kind == "wheel-up" })
        assertEquals(listOf("2>3", "9>0", "9>0"), r1.persist.filter { it.was != null }.map { "${it.was}>${it.new.text}" })

        // $1,450 -> $998 keeps '$' and tags digits as wheel-down.
        val old2 = segmentMorph("$1,450", en, SimpleSegmenter, plugins)
        val r2 = diffMorph(old2, "$998", en, SimpleSegmenter, plugins)
        assertEquals(old2[0].id, r2.segments[0].id)
        assertEquals("$", r2.segments[0].text)
        assertEquals(3, r2.segments.count { it.kind == "wheel-down" })

        // 999 -> 1,000 keeps ones place.
        val old3 = segmentMorph("999", en, SimpleSegmenter, plugins)
        val r3 = diffMorph(old3, "1,000", en, SimpleSegmenter, plugins)
        assertEquals(old3.last().id, r3.segments.last().id)
        assertEquals(5, r3.segments.size)

        // Clock 04:59 -> 04:58 keeps all 5 boxes with 4 wheel kinds.
        val oldClock = segmentMorph("04:59", en, SimpleSegmenter, plugins)
        val rClock = diffMorph(oldClock, "04:58", en, SimpleSegmenter, plugins)
        assertEquals(oldClock.map { it.id }, rClock.segments.map { it.id })
        assertEquals(4, rClock.segments.count { it.kind?.startsWith("wheel-") == true })
    }

    // ── tween hook contract ──

    @Test
    fun `tween hook type supports countup-style intermediate frames and null passthrough`() {
        val countup = object : MorphCutter {
            override val name: String = "countup"
            override fun tween(from: String, to: String, context: TweenContext): List<TweenFrame>? {
                val a = from.toIntOrNull() ?: return null
                val b = to.toIntOrNull() ?: return null
                if (a == b) return null
                val steps = 4
                return (1..steps).map { i ->
                    val v = if (i == steps) to else (a + (b - a) * i / steps).toString()
                    TweenFrame(value = v, at = context.duration * (i - 1) / steps)
                }
            }
        }

        val frames = countup.tween("10", "50", TweenContext(duration = 400.milliseconds, locale = testLocale("en-US")))
        assertNotNull(frames)
        assertEquals(4, frames.size)
        assertEquals("50", frames.last().value)
        assertEquals(0.milliseconds, frames.first().at)
        assertNull(countup.tween("Saving", "Saved", TweenContext(duration = 400.milliseconds, locale = testLocale("en-US"))))
    }
}
