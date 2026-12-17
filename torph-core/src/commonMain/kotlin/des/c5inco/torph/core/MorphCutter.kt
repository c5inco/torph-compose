package des.c5inco.torph.core

import kotlin.time.Duration

/** Context passed to [MorphCutter.claim]. */
public data class ClaimContext(
    val locale: MorphLocale,
)

/**
 * Context passed to [MorphCutter.whole].
 *
 * @property locale Locale for boundary and formatting rules.
 * @property previous The previous value's segments, or empty on initial segmentation.
 */
public class WholeContext(
    public val locale: MorphLocale,
    public val previous: List<MorphSegment>,
    private val idAllocator: (String?) -> String,
) {
    /**
     * Allocates a unique plugin-namespaced segment id that avoids every id in [previous].
     *
     * Identity across updates comes from reusing ids from [previous] directly; this helper only
     * mints fresh unique ids.
     */
    public fun id(base: String? = null): String = idAllocator(base)
}

/**
 * Context passed to [MorphCutter.segment].
 *
 * @property locale Locale for boundary and formatting rules.
 * @property previous The paired old word's segments, or `null` when this word is fresh.
 * @property cursor Caret offset within this word when the value holds a single claimed word, else `null`.
 */
public class SegmentContext internal constructor(
    public val locale: MorphLocale,
    public val previous: List<MorphSegment>? = null,
    public val cursor: Int? = null,
    private val splitter: () -> List<MorphSegment>,
    private val idAllocator: (String?) -> String,
    internal val cellBudget: CellBudget? = null,
) {
    /** Creates a [SegmentContext] without an internal update cell budget. */
    public constructor(
        locale: MorphLocale,
        previous: List<MorphSegment>? = null,
        cursor: Int? = null,
        splitter: () -> List<MorphSegment>,
        idAllocator: (String?) -> String,
    ) : this(locale, previous, cursor, splitter, idAllocator, cellBudget = null)

    /**
     * Splits [previous] into one segment per grapheme cluster (keeping complex-script segments
     * whole) and records those splits so the engine can break apart multi-character boxes before
     * animating. Once split, the unsplit old segment's id is no longer available for reuse.
     * Returns empty when [previous] is `null`.
     */
    public fun split(): List<MorphSegment> = splitter()

    /**
     * Allocates a plugin-namespaced segment id: derived from [base] when provided, or a fresh
     * monotonically unique id when [base] is `null`. Derived and minted ids live in disjoint
     * namespaces, and a minted `id()` never returns an old segment's id.
     *
     * Identity across updates comes from reusing ids in [previous] (or [split]); when [base] is
     * provided on a paired word, this helper prefers an unused id in [previous] matching [base]
     * before minting a new suffixed id.
     */
    public fun id(base: String? = null): String = idAllocator(base)
}

/** Context passed to [MorphCutter.tween]. */
public data class TweenContext(
    val duration: Duration,
    val locale: MorphLocale,
)

/** One intermediate value in a [MorphCutter.tween] sequence, scheduled at [at] from the change. */
public data class TweenFrame(
    val value: String,
    val at: Duration,
)

/**
 * The pure-Kotlin cutting and matching half of a torph plugin.
 *
 * Controls how text is cut into [MorphSegment]s and how words and graphemes match across changes.
 * Every hook is optional with a no-op default; plugins are consulted in list order.
 */
public interface MorphCutter {
    /** Namespaces this plugin's generated ids and LCS tokens; must not contain U+0000. */
    public val name: String

    /** Keep a non-breaking space between decimal digits inside the figure offered to claim. */
    public val groupedDigits: Boolean get() = false

    /**
     * When true, plain text is cut per grapheme cluster rather than per word.
     * Words in scripts requiring contextual shaping still stay whole.
     */
    public val letters: Boolean get() = false

    /**
     * Farthest distance, in characters, a word may move and stay the same word; beyond this it
     * exits and arrives fresh. `null` imposes no limit.
     */
    public val maxShift: Int? get() = null

    /**
     * Optional folding function for character-level matching (for example `{ it.lowercase() }`
     * for case-insensitive matching). Graphemes that fold to the same key keep their segment id.
     */
    public val fold: ((String) -> String)? get() = null

    /**
     * Fast-path gate: return `false` when [value] cannot hold any word this plugin claims,
     * `true` when it might, or `null` to omit gating (falling back to checking [claim]).
     */
    public fun touches(value: String): Boolean? = null

    /** Returns true when this plugin claims [word] for custom cutting via [segment]. */
    public fun claim(word: String, context: ClaimContext): Boolean = false

    /**
     * Cuts a claimed [word] into segments. Return `null` to defer to default segmentation.
     *
     * Returned segments must have non-empty text, non-empty distinct ids that do not collide with
     * other segments, boundaries on grapheme clusters of [word], and concatenated
     * [MorphSegment.text] equal to [word]; otherwise the result is treated as `null`.
     */
    public fun segment(word: String, context: SegmentContext): List<MorphSegment>? = null

    /**
     * Cuts the entire [value] in place of the word-first diff. Return `null` to defer to the
     * next plugin or the word-first diff.
     *
     * A whole cut may draw text that differs from [value]; [MorphSegment.index] is stamped
     * sequentially as an offset into [MorphDiffResult.text], which is the string the engine lays
     * out. The caller should skip diffing when the raw input value is unchanged. Identity across
     * updates comes from reusing ids from [WholeContext.previous]; [WholeContext.id] only produces
     * fresh unique ids.
     *
     * Returned segments must have non-empty text, non-empty distinct ids, boundaries on grapheme
     * clusters of their joined text, and a non-empty list when [value] is non-empty; otherwise the
     * result is treated as `null`.
     */
    public fun whole(value: String, context: WholeContext): List<MorphSegment>? = null

    /**
     * LCS identity for a word this plugin claimed; words sharing a token pair positionally.
     * Return `null` to use the word itself.
     */
    public fun token(word: String): String? = null

    /**
     * Custom similarity score in `0.0..1.0` between an unmatched old word [from] and new word [to],
     * or `null` to defer to the next plugin or character similarity.
     */
    public fun affinity(from: String, to: String): Double? = null

    /**
     * Intermediate values between [from] and [to], or `null` to try the next plugin.
     * The engine plays the first non-null sequence if its times are finite, nonnegative and
     * nondecreasing and its last value equals [to]. Otherwise it morphs directly.
     */
    public fun tween(from: String, to: String, context: TweenContext): List<TweenFrame>? = null
}
