package des.c5inco.torph.core

/**
 * One unit of morphing text produced by [segmentMorph] or [diffMorph].
 *
 * Unlike the legacy [Segment], [kind] is an open string so plugins can define their own segment
 * kinds, and number-specific metadata does not sit on every segment.
 *
 * @property id Stable identity. A segment that persists across a diff keeps its previous id.
 * @property text The characters this segment covers.
 * @property index Char offset of [text] in the source string.
 * @property kind Plugin-defined kind (for example `"digit"` or `"symbol"`), or `null` for
 *   ordinary text, spaces, and line breaks.
 */
public data class MorphSegment(
    val id: String,
    val text: String,
    val index: Int = 0,
    val kind: String? = null,
) {
    /** Char range covered by this segment in its source string. */
    public val range: IntRange get() = index until index + text.length

    /** Exclusive end offset in the source string. */
    public val end: Int get() = index + text.length

    /** True when this segment is a line break (`"\n"` or `"\r\n"`). */
    public val isNewline: Boolean get() = text == "\n" || text == "\r\n"
}

/**
 * A segment that stayed across a diff, carrying the same [MorphSegment.id].
 *
 * @property old The segment in the previous text (after any word split in [MorphDiffResult.splits]).
 * @property new The segment in the new text.
 */
public data class PersistedSegment(
    val old: MorphSegment,
    val new: MorphSegment,
) {
    /** Previous text when this staying segment's text changed, or `null` when its text is unchanged. */
    public val was: String? get() = if (old.text != new.text) old.text else null
}

/**
 * Result of [diffMorph].
 *
 * @property persist Pairs of staying segments sharing an id, in reading order of [segments].
 * @property enter Segments present only in the new text, in reading order.
 * @property exit Segments present only in the effective old text (after [splits]), in reading order.
 * @property segments Complete new segment list in reading order. Pass this back as `old` on the next diff.
 * @property splits Old multi-grapheme segments split into per-grapheme segments for character morphing
 *   or plugin cutting, keyed by the old segment's [MorphSegment.id].
 * @property replaces Maps each entering segment's id to the leaving segment it replaces in the same
 *   gap between unchanged neighbors, when one exists.
 * @property replacedBy Inverse of [replaces]: maps each leaving segment's id to the entering segment
 *   that replaces it.
 */
public data class MorphDiffResult(
    val persist: List<PersistedSegment>,
    val enter: List<MorphSegment>,
    val exit: List<MorphSegment>,
    val segments: List<MorphSegment>,
    val splits: Map<String, List<MorphSegment>>,
    val replaces: Map<String, MorphSegment>,
    val replacedBy: Map<String, MorphSegment>,
) {
    /**
     * Joined text of [segments]. Every [MorphSegment.index] and [MorphSegment.end] in [segments]
     * is an offset into this string (which may differ from the input text after a transforming
     * [MorphCutter.whole] cut). Computed once on first read.
     */
    public val text: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildString {
            for (seg in segments) append(seg.text)
        }
    }

    /**
     * True when nothing entered, exited, split, changed text, or changed character offset.
     * Computed once on first read.
     */
    public val isEmpty: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) {
        enter.isEmpty() && exit.isEmpty() && splits.isEmpty() &&
            persist.all { it.was == null && it.old.index == it.new.index }
    }
}
