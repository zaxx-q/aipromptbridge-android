package com.aipromptbridge.core.history

import com.aipromptbridge.core.session.SessionRepository
import java.time.Clock
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The one object the screens use for history. It merges the two stores behind a single list of [HistoryItem]s:
 * recorded action results (via [HistoryRepository]) and saved chat sessions (via [SessionRepository]).
 *
 * Time is injectable: [clock] supplies "now" and [zone] the time zone, so tests can pin both. [zone] is a function so a
 * device that changes time zone while the app is alive is picked up on the next call.
 *
 * All members that touch storage are blocking: call them from a background dispatcher.
 */
class HistoryService(
    private val repository: HistoryRepository,
    private val sessions: SessionRepository,
    private val policy: HistoryPolicy = HistoryPolicy(),
    private val clock: Clock = Clock.systemUTC(),
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val revision = MutableStateFlow(0L)

    /**
     * Ticks after every change made through this service. Screens re-read when it moves, so a favourite toggled on the
     * detail screen shows up on the list without either screen knowing about the other.
     */
    val changes: StateFlow<Long> = revision.asStateFlow()

    fun currentZone(): ZoneId = zone()

    /** Tells observers to re-read, e.g. when returning to the screen after other code saved a chat session. */
    fun refresh() {
        revision.update { it + 1 }
    }

    /** Every entry, newest first. */
    fun items(): List<HistoryItem> {
        val favorites = repository.favorites()
        val recorded = repository.records()
            .asReversed() // newest insertion first, so equal timestamps keep the newest on top
            .mapNotNull { HistoryItem.fromRecord(it, isFavorite = HistoryItem.recordId(it.id) in favorites) }
        val chats = sessions.all()
            .mapNotNull { ChatItem.from(it, isFavorite = HistoryItem.chatId(it.id) in favorites) }
        return (recorded + chats).sortedByDescending { it.timestamp }
    }

    /** One entry by [HistoryItem.id], or null if it is gone (deleted, trimmed by the cap, or an unknown tool). */
    fun find(id: String): HistoryItem? {
        val favorite = id in repository.favorites()
        return when {
            id.startsWith(HistoryItem.RECORD_PREFIX) ->
                numberOf(id, HistoryItem.RECORD_PREFIX)
                    ?.let { number -> repository.records().firstOrNull { it.id == number } }
                    ?.let { HistoryItem.fromRecord(it, favorite) }

            id.startsWith(HistoryItem.CHAT_PREFIX) ->
                numberOf(id, HistoryItem.CHAT_PREFIX)
                    ?.let { sessions.get(it) }
                    ?.let { ChatItem.from(it, favorite) }

            else -> null
        }
    }

    /** [items] narrowed by [query] and grouped into Today / Yesterday / Earlier using this service's clock and zone. */
    fun organize(items: List<HistoryItem>, query: HistoryQuery): List<HistorySection> =
        HistoryOrganizer.organize(items, query, clock.instant(), zone())

    fun sections(query: HistoryQuery): List<HistorySection> = organize(items(), query)

    /** Stores a finished action result. Applies the text-length and entry-count caps of [policy]. */
    fun record(draft: HistoryDraft): HistoryRecord =
        repository.add(draft, clock.millis(), policy).also { refresh() }

    fun setFavorite(id: String, favorite: Boolean) {
        if (id.startsWith(HistoryItem.RECORD_PREFIX) || id.startsWith(HistoryItem.CHAT_PREFIX)) {
            repository.setFavorite(id, favorite)
            refresh()
        }
    }

    /** Deletes one entry: a record, or (for a chat) the saved session itself. */
    fun delete(id: String) {
        when {
            id.startsWith(HistoryItem.RECORD_PREFIX) ->
                numberOf(id, HistoryItem.RECORD_PREFIX)?.let { repository.deleteRecord(it) }

            id.startsWith(HistoryItem.CHAT_PREFIX) ->
                numberOf(id, HistoryItem.CHAT_PREFIX)?.let {
                    sessions.delete(it)
                    repository.setFavorite(id, false)
                }
        }
        refresh()
    }

    /** Removes everything History shows: recorded results, saved chat sessions and all favourite flags. */
    fun clear() {
        repository.clear()
        sessions.deleteAll()
        refresh()
    }

    private fun numberOf(id: String, prefix: String): Long? = id.removePrefix(prefix).toLongOrNull()
}
