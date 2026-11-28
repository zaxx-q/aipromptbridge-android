package com.aipromptbridge.core.history

/**
 * Storage for recorded action results and the favourite flags of ALL history entries (chats included, because the
 * session store has no favourite field). Chat sessions themselves stay in the session store.
 *
 * Every method is blocking and must be called off the main thread.
 */
interface HistoryRepository {
    /** Oldest first (insertion order). */
    fun records(): List<HistoryRecord>

    /** Item ids ([HistoryItem.id]) that are favourites. */
    fun favorites(): Set<String>

    /**
     * Stores [draft] as a new record (clipping its text with [policy]), then drops entries beyond [HistoryPolicy.maxEntries]:
     * oldest non-favourites first. One atomic step, so a crash cannot leave the store over its cap.
     */
    fun add(draft: HistoryDraft, createdAt: Long, policy: HistoryPolicy): HistoryRecord

    fun deleteRecord(id: Long)

    fun setFavorite(itemId: String, favorite: Boolean)

    /** Removes every record and every favourite flag. */
    fun clear()
}

/**
 * Shared bookkeeping of the cap, so the in-memory and the file-backed repository cannot disagree about which entries go.
 */
internal object HistoryRetention {
    /**
     * [records] (oldest first) trimmed to [maxEntries]. Entries that count as "protected" are kept first: favourites and
     * the entry with id [newestId], which is the one just added, so a new result can never be evicted by the very call
     * that stored it (even when every older entry is a favourite). Only when there are more protected entries than the
     * cap allows do the oldest of them go. Among entries of equal standing the newest are kept; "newest" means the
     * highest id (insertion order), not the timestamp, so a device clock that jumped back cannot make fresh entries
     * vanish. The result keeps the original (oldest first) order.
     */
    fun trim(records: List<HistoryRecord>, favorites: Set<String>, maxEntries: Int, newestId: Long? = null): List<HistoryRecord> {
        if (records.size <= maxEntries) return records
        val keep = records
            .sortedWith(
                compareByDescending<HistoryRecord> { it.id == newestId || HistoryItem.recordId(it.id) in favorites }
                    .thenByDescending { it.id },
            )
            .take(maxEntries)
            .map { it.id }
            .toSet()
        return records.filter { it.id in keep }
    }

    /** Favourite flags that still point at something: drops those of records that were trimmed or deleted. */
    fun pruneFavorites(favorites: Set<String>, records: List<HistoryRecord>): Set<String> {
        val liveRecords = records.map { HistoryItem.recordId(it.id) }.toSet()
        return favorites.filterTo(mutableSetOf()) { !it.startsWith(HistoryItem.RECORD_PREFIX) || it in liveRecords }
    }
}

class InMemoryHistoryRepository : HistoryRepository {
    private var records = emptyList<HistoryRecord>()
    private var favorites = emptySet<String>()
    private var nextId = 1L

    @Synchronized override fun records(): List<HistoryRecord> = records
    @Synchronized override fun favorites(): Set<String> = favorites

    @Synchronized
    override fun add(draft: HistoryDraft, createdAt: Long, policy: HistoryPolicy): HistoryRecord {
        val record = policy.clip(draft).toRecord(nextId++, createdAt)
        records = HistoryRetention.trim(records + record, favorites, policy.maxEntries, newestId = record.id)
        favorites = HistoryRetention.pruneFavorites(favorites, records)
        return record
    }

    @Synchronized
    override fun deleteRecord(id: Long) {
        records = records.filter { it.id != id }
        favorites = favorites - HistoryItem.recordId(id)
    }

    @Synchronized
    override fun setFavorite(itemId: String, favorite: Boolean) {
        favorites = if (favorite) favorites + itemId else favorites - itemId
    }

    @Synchronized
    override fun clear() {
        records = emptyList()
        favorites = emptySet()
    }
}
