package des.c5inco.torph.compose

import androidx.compose.ui.graphics.TransformOrigin
import des.c5inco.torph.core.ClaimContext
import des.c5inco.torph.core.MorphCutter
import des.c5inco.torph.core.MorphSegment
import des.c5inco.torph.core.NumberSymbols
import des.c5inco.torph.core.NumbersCutter
import des.c5inco.torph.core.SegmentContext

internal fun digitSequence(from: String, to: String, roll: Int, fullTurn: Boolean = false): List<String> {
    val a = from.digitValue()
    val b = to.digitValue()
    val zero = to.codePointAt(0) - b
    val steps = if (fullTurn || (a == b && from != to)) 10 else ((b - a) * roll + 10) % 10
    val out = ArrayList<String>(steps + 1)
    for (k in 0..steps) {
        val d = if (roll > 0) (a + k) % 10 else (a - k + 10) % 10
        out.add(if (k == 0) from else String(Character.toChars(zero + d)))
    }
    return out
}

internal val LinearEase: MorphEase = MorphEase.Curve(MorphEasings.Linear)

internal fun MotionTrackScope.fadeIn() {
    val decl = this as TrackDeclaration
    if (decl.context.phase == MorphPhase.EXIT) return
    val d = delta
    decl.setDirect(Prop.OFFSET_X, d.x, UNSET_DURATION, null, UNSET_DURATION)
    decl.setDirect(Prop.OFFSET_Y, d.y, UNSET_DURATION, null, UNSET_DURATION)
    val dur = duration
    decl.setDirect(Prop.ALPHA, 0f, dur * 0.25, LinearEase, dur * 0.5)
}

internal fun MotionTrackScope.fadeOut() {
    val decl = this as TrackDeclaration
    if (decl.context.phase != MorphPhase.EXIT) return
    val d = delta
    decl.setDirect(Prop.OFFSET_X, d.x, UNSET_DURATION, null, UNSET_DURATION)
    decl.setDirect(Prop.OFFSET_Y, d.y, UNSET_DURATION, null, UNSET_DURATION)
    decl.setDirect(Prop.ALPHA, 0f, UNSET_DURATION, LinearEase, duration * 0.25)
    composeExitAlpha()
}

private val UpstreamFadeHooks = MotionHooks(enter = { fadeIn() }, exit = { fadeOut() })

internal data object FadeTextPlugin : MorphPlugin {
    override val name: String = "fade"
    override val animate: Map<String, MotionHooks> = mapOf(MorphKinds.TEXT to UpstreamFadeHooks)
}

internal const val GROUP_MIN: Int = 6
private const val GROUP_SCALE: Float = 0.8f
private const val GROUP_ENTER_FADE: Double = 0.35
private const val GROUP_EXIT_FADE: Double = 0.45

private fun RunTrackScope.runCenterOrigin(): TransformOrigin {
    val r = runRects[index]
    val ox = if (r.width > 0f) (runBounds.center.x - r.left) / r.width else 0.5f
    val oy = if (r.height > 0f) (runBounds.center.y - r.top) / r.height else 0.5f
    return TransformOrigin(ox, oy)
}

internal data object GroupsPlugin : MorphPlugin {
    override val name: String = "groups"

    override val runs: RunHooks = RunHooks(
        claim = { run, _ -> run.size >= GROUP_MIN },
        enter = {
            origin = runCenterOrigin()
            from(scale = GROUP_SCALE)
            from(alpha = 0f, duration = duration * GROUP_ENTER_FADE, ease = LinearEase)
        },
        exit = {
            origin = runCenterOrigin()
            to(scale = GROUP_SCALE)
            to(alpha = 0f, duration = duration * GROUP_EXIT_FADE, ease = LinearEase)
            removeOnFade = true
        },
    )
}

private const val COMBINING_ENCLOSING_KEYCAP = 0x20E3
private const val VARIATION_SELECTOR_START = 0xFE00
private const val VARIATION_SELECTOR_END = 0xFE0F
private const val VARIATION_SELECTOR_SUPPLEMENT_START = 0xE0100
private const val VARIATION_SELECTOR_SUPPLEMENT_END = 0xE01EF

private val ODOMETER_FIGURE = Regex("""^[^\p{Nd}\s]{0,3}\p{Nd}[\p{Nd}.,:'’٫٬\u00A0\u202F]*[^\p{Nd}\s]{0,3}$""")
private val ODOMETER_PARTS = Regex("""^([^\p{Nd}]*)(\p{Nd}(?:.*\p{Nd})?)([^\p{Nd}]*)$""")

internal fun String.digitValue(): Int = Character.digit(codePointAt(0), 10)

private fun isWheelDigit(s: String): Boolean = s.codePointCount(0, s.length) == 1 && s.digitValue() >= 0

internal fun isVariationSelector(codePoint: Int): Boolean =
    codePoint in VARIATION_SELECTOR_START..VARIATION_SELECTOR_END ||
        codePoint in VARIATION_SELECTOR_SUPPLEMENT_START..VARIATION_SELECTOR_SUPPLEMENT_END

internal fun isCombiningMark(codePoint: Int): Boolean = when (Character.getType(codePoint)) {
    Character.NON_SPACING_MARK.toInt(),
    Character.ENCLOSING_MARK.toInt(),
    Character.COMBINING_SPACING_MARK.toInt(),
    -> true
    else -> false
}

private fun containsCombiningOrKeycapMark(word: String): Boolean {
    var i = 0
    while (i < word.length) {
        val cp = word.codePointAt(i)
        if (cp == COMBINING_ENCLOSING_KEYCAP || isVariationSelector(cp) || isCombiningMark(cp)) return true
        i += Character.charCount(cp)
    }
    return false
}

private fun isOdometerFigure(word: String): Boolean =
    ODOMETER_FIGURE.matches(word) && !containsCombiningOrKeycapMark(word)

private fun shouldContinueCurrentSpin(active: StripSnapshot, targetDigit: Int): Boolean {
    val ahead = ((targetDigit - active.currentGlyph.digitValue()) * active.direction + 10) % 10
    val visible = if (active.fraction > 0f) 1 else 0
    return ahead in 1..maxOf(active.remainingRows, visible)
}

private fun adjacentWheelDigit(glyph: String, direction: Int): String {
    val current = glyph.digitValue()
    val zero = glyph.codePointAt(0) - current
    val next = (current + direction + 10) % 10
    return String(Character.toChars(zero + next))
}

private fun codePointStrings(text: String): List<String> {
    if (text.isEmpty()) return emptyList()
    val out = ArrayList<String>(text.length)
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val len = Character.charCount(cp)
        out.add(text.substring(i, i + len))
        i += len
    }
    return out
}

private fun splitOdometerParts(text: String): Triple<List<String>, List<String>, List<String>> {
    val match = ODOMETER_PARTS.matchEntire(text) ?: return Triple(emptyList(), emptyList(), emptyList())
    fun affix(value: String) = if (value.length < 2) codePointStrings(value) else
        des.c5inco.torph.core.pluginCutRanges(value, java.util.Locale.ROOT).map { value.substring(it) }
    return Triple(
        affix(match.groupValues[1]),
        codePointStrings(match.groupValues[2]),
        affix(match.groupValues[3]),
    )
}

private fun figureNumericValue(text: String, symbols: NumberSymbols): Double {
    val match = ODOMETER_PARTS.matchEntire(text) ?: return 0.0
    val before = match.groupValues[1]
    val core = match.groupValues[2]
    val cleaned = buildString(core.length) {
        if (before.endsWith(symbols.decimalSeparator)) append("0.")
        for (c in codePointStrings(core)) when {
            c.digitValue() >= 0 -> append(c.digitValue())
            c[0] == symbols.decimalSeparator || c[0] == '٫' -> append('.')
        }
    }
    val n = cleaned.toDoubleOrNull() ?: 0.0
    val negative = before.any { it == symbols.minusSign || it == '-' || it == '\u2212' || it == '(' }
    return if (negative) -n else n
}

private fun wheelDirectionFromKind(kind: String?): Int? = when (kind) {
    MorphKinds.WHEEL_UP -> 1
    MorphKinds.WHEEL_DOWN -> -1
    else -> null
}

internal data class OdometerPlugin(val trend: Int) : MorphPlugin {
    override val name: String = "odometer"

    override val groupedDigits: Boolean = true
    override fun touches(value: String): Boolean = value.indices.any { Character.isDigit(value.codePointAt(it)) }

    override fun claim(word: String, context: ClaimContext): Boolean = isOdometerFigure(word)

    override fun token(word: String): String? = null

    override fun affinity(from: String, to: String): Double? =
        if (isOdometerFigure(from) && isOdometerFigure(to)) 1.0 else null

    override fun segment(word: String, context: SegmentContext): List<MorphSegment> {
        val previous = context.previous ?: emptyList()
        val prevText = if (previous.isEmpty()) "" else buildString { for (s in previous) append(s.text) }
        val kind = directionKind(prevText, word, NumberSymbols.forLocale(context.locale))
        val (nextBefore, nextCore, nextAfter) = splitOdometerParts(word)
        val parts = splitOdometerParts(prevText)
        val (oldBefore, oldCore, oldAfter) = if (parts.first.size + parts.second.size + parts.third.size == previous.size)
            parts else Triple(emptyList(), emptyList(), emptyList())
        var at = 0
        val wasBefore = previous.subList(at, at + oldBefore.size).also { at += oldBefore.size }
        val wasCore = previous.subList(at, at + oldCore.size).also { at += oldCore.size }
        val wasAfter = previous.subList(at, at + oldAfter.size)

        val out = ArrayList<MorphSegment>(nextBefore.size + nextCore.size + nextAfter.size)
        fun emit(chars: List<String>, was: List<MorphSegment>, fromRight: Boolean) {
            val shift = if (fromRight) was.size - chars.size else 0
            for (i in chars.indices) {
                val oldIdx = i + shift
                val kept = if (oldIdx in was.indices) was[oldIdx] else null
                val ch = chars[i]
                out.add(
                    MorphSegment(
                        id = kept?.id ?: context.id(),
                        text = ch,
                        kind = if (isWheelDigit(ch)) kind else if (ch == "\u00A0") MorphKinds.TEXT else null,
                    ),
                )
            }
        }
        emit(nextBefore, wasBefore, fromRight = false)
        emit(nextCore, wasCore, fromRight = true)
        emit(nextAfter, wasAfter, fromRight = true)
        return out
    }

    override fun prepare(context: MorphPrepareContext): Any? {
        if (trend != 0) return null
        val diff = context.diff
        var hasWheelExit = false
        for (seg in diff.exit) {
            if (seg.kind == MorphKinds.WHEEL_UP || seg.kind == MorphKinds.WHEEL_DOWN) {
                hasWheelExit = true
                break
            }
        }
        if (!hasWheelExit) return null

        val oldCount = diff.persist.size + diff.exit.size
        val oldSegs = ArrayList<MorphSegment>(oldCount)
        val persistedNewKind = HashMap<String, String?>(diff.persist.size * 2)
        for (p in diff.persist) {
            oldSegs.add(p.old)
            persistedNewKind[p.old.id] = p.new.kind
        }
        for (e in diff.exit) oldSegs.add(e)
        oldSegs.sortBy { it.index }

        val exitDirs = HashMap<String, Int>()
        var i = 0
        while (i < oldSegs.size) {
            val s = oldSegs[i]
            if (isWordBreak(s)) {
                i++
                continue
            }
            val start = i
            var end = i + 1
            while (end < oldSegs.size && !isWordBreak(oldSegs[end]) && oldSegs[end].index == oldSegs[end - 1].end) {
                end++
            }
            var newDir: Int? = null
            var fallbackDir: Int? = null
            var anyExitWheel = false
            for (k in start until end) {
                val member = oldSegs[k]
                if (member.id in persistedNewKind) {
                    val nd = wheelDirectionFromKind(persistedNewKind[member.id])
                    if (nd != null) newDir = nd
                } else {
                    val od = wheelDirectionFromKind(member.kind)
                    if (od != null) {
                        anyExitWheel = true
                        fallbackDir = od
                    }
                }
            }
            if (anyExitWheel) {
                val chosen = newDir ?: fallbackDir ?: 1
                for (k in start until end) {
                    val member = oldSegs[k]
                    if (member.id !in persistedNewKind && wheelDirectionFromKind(member.kind) != null) {
                        exitDirs[member.id] = chosen
                    }
                }
            }
            i = end
        }
        return if (exitDirs.isEmpty()) null else OdometerExitDirs(exitDirs)
    }

    private fun directionKind(from: String, to: String, symbols: NumberSymbols): String = when (trend) {
        1 -> MorphKinds.WHEEL_UP
        -1 -> MorphKinds.WHEEL_DOWN
        else -> if (from.isEmpty() || figureNumericValue(to, symbols) >= figureNumericValue(from, symbols)) {
            MorphKinds.WHEEL_UP
        } else {
            MorphKinds.WHEEL_DOWN
        }
    }

    private fun isWordBreak(segment: MorphSegment): Boolean = segment.isNewline ||
        segment.text == " " || (segment.text == "\u00A0" && segment.kind == null)

    private val wheelHooks = MotionHooks(
        slot = SlotInk.Figures,
        enter = {
            val dir = wheelDirectionFromKind(kind) ?: if (trend < 0) -1 else 1
            if (isWheelDigit(segment.text)) {
                strip(digitSequence("0", segment.text, dir), dir)
            }
            from(alpha = 0f, duration = duration / 2, ease = LinearEase)
        },
        persist = {
            slide()
            val prev = was
            if (prev != null && prev != segment.text && isWheelDigit(prev) && isWheelDigit(segment.text)) {
                var dir = wheelDirectionFromKind(kind) ?: if (trend < 0) -1 else 1
                val active = activeStrip()
                if (active != null) {
                    if (trend == 0 && active.direction != dir &&
                        shouldContinueCurrentSpin(active, segment.text.digitValue())
                    ) {
                        dir = active.direction
                    }
                    val reverse = active.direction != dir
                    val swap = reverse && active.fraction > 0f
                    val first = if (swap) adjacentWheelDigit(active.currentGlyph, active.direction) else active.currentGlyph
                    val fraction = if (swap) 1f - active.fraction else active.fraction
                    strip(
                        glyphs = digitSequence(first, segment.text, dir, fullTurn = !reverse && first == segment.text && fraction > 0f),
                        direction = dir,
                        fromProgress = fraction,
                        initialVelocity = if (reverse) -active.velocity else active.velocity,
                    )
                } else {
                    strip(digitSequence(prev, segment.text, dir), dir)
                }
            }
        },
        exit = {
            val exitDir = if (trend != 0) {
                trend
            } else {
                (state as? OdometerExitDirs)?.byId?.get(segment.id)
                    ?: wheelDirectionFromKind(kind)
                    ?: 1
            }
            val travel = -exitDir * cell.height
            if (slotted) {
                to(moverY = travel, alpha = 0f, duration = duration / 2, ease = LinearEase)
            } else {
                clip = true
                to(offsetY = travel, alpha = 0f, duration = duration / 2, ease = LinearEase)
            }
        },
    )

    override val kinds: Map<String, MotionHooks> = StandardPlugin.kinds + mapOf(
        MorphKinds.WHEEL_UP to wheelHooks,
        MorphKinds.WHEEL_DOWN to wheelHooks,
    )

    private class OdometerExitDirs(val byId: Map<String, Int>)
}

internal data object NumbersOwnerPlugin : MorphPlugin, MorphCutter by NumbersCutter {
    override val name: String = "numbers"

    private val hooks = MotionHooks(
        slot = SlotInk.Figures,
        enter = {
            val d = delta
            val travel = if (kind == MorphKinds.DIGIT) -lineClear else lineClear
            if (slotted) from(offsetX = d.x, offsetY = d.y, moverY = travel)
            else {
                clip = true
                from(offsetX = d.x, offsetY = d.y + travel)
            }
            from(alpha = 0f, duration = duration * 0.25, ease = LinearEase)
        },
        persist = { slide() },
        exit = {
            val d = delta
            if (slotted) to(offsetX = d.x, offsetY = d.y, moverY = lineClear)
            else {
                clip = true
                to(offsetX = d.x, offsetY = d.y + lineClear)
            }
            to(alpha = 0f, duration = duration * 0.45, ease = LinearEase)
            removeOnFade = true
            composeExitAlpha()
        },
    )

    override val kinds: Map<String, MotionHooks> = mapOf(
        MorphKinds.DIGIT to hooks,
        MorphKinds.SYMBOL to hooks,
    )
}

internal data object StandardPlugin : MorphPlugin, MorphCutter by NumbersCutter {
    override val name: String = "standard"

    override val runs: RunHooks = GroupsPlugin.runs

    override val kinds: Map<String, MotionHooks> = NumbersOwnerPlugin.kinds + (MorphKinds.TEXT to UpstreamFadeHooks)
}

internal data class ScaleTextPlugin(val from: Float) : MorphPlugin {
    override val name: String = "scale"

    override val decorate: Map<String, MotionHooks> = mapOf(
        MorphKinds.TEXT to MotionHooks(
            enter = { if (from != 1f) from(scale = from) else pass() },
            exit = { if (from != 1f) to(scale = from) else pass() },
        ),
    )
}
