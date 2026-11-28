package com.aipromptbridge.core.history

/** What produced a history entry. Chats come from the saved sessions; Text and Snip from recorded action results. */
enum class HistoryKind { TEXT, SNIP, CHAT }

/**
 * What the filter chips on the History screen select. [ALL] accepts every kind; each other entry accepts exactly one.
 * Kept separate from [HistoryKind] because "All" is a choice of the UI, not a kind an entry can have.
 */
enum class HistoryFilter(private val only: HistoryKind?) {
    ALL(null),
    TEXT(HistoryKind.TEXT),
    SNIP(HistoryKind.SNIP),
    CHAT(HistoryKind.CHAT),
    ;

    fun accepts(kind: HistoryKind): Boolean = only == null || only == kind
}
