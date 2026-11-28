package com.aipromptbridge.core.history

/**
 * Retention caps for recorded history. Constructed once and immutable; invalid caps cannot exist because the
 * constructor rejects them.
 *
 *  - [maxEntries]: most recorded entries kept. When exceeded, the OLDEST non-favourite entries go first; favourites
 *    are only dropped if every remaining entry is a favourite, so this is a hard ceiling.
 *  - [maxTextLength]: longest input / output / instruction stored, in UTF-16 chars. Longer text is cut and ends in "…".
 */
data class HistoryPolicy(
    val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    val maxTextLength: Int = DEFAULT_MAX_TEXT_LENGTH,
) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(maxTextLength > ELLIPSIS.length) { "maxTextLength must leave room for the ellipsis" }
    }

    /** [text] unchanged when it fits, otherwise cut so that the result (including "…") is at most [maxTextLength] long. */
    fun clip(text: String): String {
        if (text.length <= maxTextLength) return text
        var end = maxTextLength - ELLIPSIS.length
        // Never leave half of a surrogate pair (emoji, rare CJK) at the cut.
        if (end > 0 && Character.isHighSurrogate(text[end - 1])) end--
        return text.substring(0, end).trimEnd() + ELLIPSIS
    }

    /** The draft with every text field clipped. */
    fun clip(draft: HistoryDraft): HistoryDraft = draft.copy(
        input = clip(draft.input),
        output = clip(draft.output),
        instruction = draft.instruction?.let { clip(it) },
    )

    companion object {
        const val DEFAULT_MAX_ENTRIES = 200
        const val DEFAULT_MAX_TEXT_LENGTH = 10_000
        private const val ELLIPSIS = "…"
    }
}
