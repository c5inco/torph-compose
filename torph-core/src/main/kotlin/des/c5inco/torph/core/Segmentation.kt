package des.c5inco.torph.core

/** How ordinary (non-numeric) text is split into segments. */
public enum class Segmentation {
    /** One segment per grapheme cluster. */
    GRAPHEME,
    /** One segment per word (spaces and punctuation become their own segments). */
    WORD,
    /**
     * torph's rule: text with a space or line break morphs word by word, and a single word per
     * grapheme. Unlike torph, a single word in a script that depends on contextual shaping (Arabic,
     * Indic scripts, Thai, ...) stays whole, since splitting it would break its shaping.
     */
    AUTO,
}
