package com.aipromptbridge.core.history

import com.aipromptbridge.core.model.Role
import com.aipromptbridge.core.session.ChatSession
import com.aipromptbridge.core.session.ChatTranscript
import com.aipromptbridge.core.session.StoredMessage
import com.aipromptbridge.core.tool.ToolId

/**
 * One row of the unified history. The UI only ever talks to this type; WHERE an entry came from (a recorded action
 * result or a saved chat session) is hidden behind the abstract members, so adding a new source means adding one
 * subclass here and nothing in the screens changes.
 *
 * Hierarchy (sealed, so `when` over it is exhaustive):
 *
 *     HistoryItem
 *      |- ActionResultItem        shared behaviour of a recorded single action
 *      |   |- TextEditItem
 *      |   '- SnipItem
 *      '- ChatItem               a saved chat session
 *
 * Items are immutable values. Changing the favourite flag returns a NEW item of the same subclass ([withFavorite]).
 */
sealed class HistoryItem {
    /** Unique across all sources, e.g. "record:12" or "chat:7". Stable, so it can key lists, favourites and intents. */
    abstract val id: String
    abstract val kind: HistoryKind

    /** The action label ("Fix Grammar"), or the chat title. */
    abstract val title: String

    /** What went in: the selected text / the question about the image / the first message of a chat. */
    abstract val input: String

    /** What came out: the result / the latest assistant answer of a chat. */
    abstract val output: String

    /** Epoch millis used for ordering and for the Today / Yesterday / Earlier grouping. */
    abstract val timestamp: Long
    abstract val isFavorite: Boolean

    /** Everything that search looks through. Subclasses override it to widen or narrow what is searchable. */
    open val searchText: String get() = listOf(title, input, output).joinToString("\n")

    abstract fun withFavorite(favorite: Boolean): HistoryItem

    /**
     * Case-insensitive search. The query is split on whitespace and EVERY word has to occur somewhere in [searchText],
     * so "grammar mail" finds an entry that contains both words in any order. A blank query matches everything.
     */
    fun matches(query: String): Boolean {
        val words = query.trim().split(WHITESPACE).filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val haystack = searchText
        return words.all { haystack.contains(it, ignoreCase = true) }
    }

    companion object {
        const val RECORD_PREFIX = "record:"
        const val CHAT_PREFIX = "chat:"
        private val WHITESPACE = Regex("\\s+")

        fun recordId(id: Long): String = "$RECORD_PREFIX$id"
        fun chatId(id: Long): String = "$CHAT_PREFIX$id"

        /** Builds the subclass that matches the record's tool, or null for a tool this build does not know. */
        fun fromRecord(record: HistoryRecord, isFavorite: Boolean = false): HistoryItem? = when (record.toolId) {
            ToolId.TEXT_EDIT -> TextEditItem(record, isFavorite)
            ToolId.SNIP -> SnipItem(record, isFavorite)
            null -> null
        }
    }
}

/**
 * Behaviour shared by recorded single actions. The stored [record] is `protected`: callers use the overridden
 * properties, never the storage shape.
 */
sealed class ActionResultItem : HistoryItem() {
    protected abstract val record: HistoryRecord

    final override val id: String get() = recordId(record.id)
    final override val timestamp: Long get() = record.createdAt
    final override val title: String get() = record.actionLabel
    final override val output: String get() = record.output
}

/** A Text Edit result. Its input is the selected text, preceded by the user's own instruction when there was one. */
data class TextEditItem(
    override val record: HistoryRecord,
    override val isFavorite: Boolean = false,
) : ActionResultItem() {
    override val kind: HistoryKind get() = HistoryKind.TEXT

    override val input: String
        get() = listOfNotNull(record.instruction?.takeIf { it.isNotBlank() }, record.input.takeIf { it.isNotBlank() })
            .joinToString("\n\n")

    override fun withFavorite(favorite: Boolean): TextEditItem = copy(isFavorite = favorite)
}

/** A Snip result. Its input is the question asked about the image; the screenshot itself is never stored. */
data class SnipItem(
    override val record: HistoryRecord,
    override val isFavorite: Boolean = false,
) : ActionResultItem() {
    override val kind: HistoryKind get() = HistoryKind.SNIP
    override val input: String get() = record.input

    override fun withFavorite(favorite: Boolean): SnipItem = copy(isFavorite = favorite)
}

/** A saved chat session. Not recorded by History itself: it is read from the session store. */
data class ChatItem(
    private val session: ChatSession,
    override val isFavorite: Boolean = false,
) : HistoryItem() {
    override val id: String get() = chatId(session.id)
    override val kind: HistoryKind get() = HistoryKind.CHAT
    override val timestamp: Long get() = session.updatedAt
    override val title: String get() = session.title.ifBlank { DEFAULT_TITLE }
    override val input: String get() = session.messages.firstOrNull { it.isFrom(Role.USER) }?.text.orEmpty()
    override val output: String get() = session.messages.lastOrNull { it.isFrom(Role.ASSISTANT) }?.text.orEmpty()

    /** A chat is searchable through the WHOLE conversation, not only through the two messages shown as input/output. */
    override val searchText: String get() = (listOf(title) + session.messages.map { it.text }).joinToString("\n")

    val messageCount: Int get() = session.messages.size

    /** The id of the saved session behind this entry: what reopens the chat. */
    val sessionId: Long get() = session.id

    /**
     * Every message, oldest first. [input] and [output] are only the first question and the last answer; a screen that shows
     * the chat shows this.
     */
    val messages: List<StoredMessage> get() = session.messages

    /** The whole conversation as text, for Copy and Share. */
    val transcript: String get() = ChatTranscript.format(session.messages)

    /** The tool the chat was started from ("textedit:chat" -> Text Edit), or null for an origin this build does not know. */
    val tool: ToolId? get() = session.tool

    override fun withFavorite(favorite: Boolean): ChatItem = copy(isFavorite = favorite)

    companion object {
        private const val DEFAULT_TITLE = "Chat"

        /**
         * Null for a session nobody chatted in. Opening the chat tab creates a session at once, so the store holds many
         * empty ones, and a question that never got an answer has no output to show.
         */
        fun from(session: ChatSession, isFavorite: Boolean = false): ChatItem? {
            val conversation = session.messages.any { it.isFrom(Role.USER) } && session.messages.any { it.isFrom(Role.ASSISTANT) }
            return if (conversation) ChatItem(session, isFavorite) else null
        }

        // Stored roles are lower-case Role names (see ChatSession.withMessage).
        private fun StoredMessage.isFrom(role: Role): Boolean = this.role == role.name.lowercase()
    }
}
