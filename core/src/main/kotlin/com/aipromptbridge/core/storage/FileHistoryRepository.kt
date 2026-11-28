package com.aipromptbridge.core.storage

import com.aipromptbridge.core.history.HistoryDraft
import com.aipromptbridge.core.history.HistoryItem
import com.aipromptbridge.core.history.HistoryPolicy
import com.aipromptbridge.core.history.HistoryRecord
import com.aipromptbridge.core.history.HistoryRepository
import com.aipromptbridge.core.history.HistoryRetention
import com.aipromptbridge.core.history.toRecord
import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

@Serializable
internal data class HistoryFile(
    val nextId: Long = 1,
    val records: List<HistoryRecord> = emptyList(),
    val favorites: Set<String> = emptySet(),
)

/** history.json: recorded action results plus favourite flags. A missing or unreadable file is simply "no history". */
class FileHistoryRepository(private val file: File) : HistoryRepository {
    private fun read(): HistoryFile =
        try {
            if (file.exists()) CoreJson.json.decodeFromString(HistoryFile.serializer(), file.readText(Charsets.UTF_8))
            else HistoryFile()
        } catch (e: SerializationException) {
            HistoryFile()
        }

    private fun write(data: HistoryFile) {
        file.writeTextAtomically(CoreJson.json.encodeToString(HistoryFile.serializer(), data))
    }

    @Synchronized override fun records(): List<HistoryRecord> = read().records
    @Synchronized override fun favorites(): Set<String> = read().favorites

    @Synchronized
    override fun add(draft: HistoryDraft, createdAt: Long, policy: HistoryPolicy): HistoryRecord = read().run {
        // Here `this` is the file as it was read: nextId, records and favorites are its fields.
        val record = policy.clip(draft).toRecord(nextId, createdAt)
        val kept = HistoryRetention.trim(records + record, favorites, policy.maxEntries, newestId = record.id)
        write(HistoryFile(nextId = nextId + 1, records = kept, favorites = HistoryRetention.pruneFavorites(favorites, kept)))
        record
    }

    @Synchronized
    override fun deleteRecord(id: Long) {
        val data = read()
        write(
            data.copy(
                records = data.records.filter { it.id != id },
                favorites = data.favorites - HistoryItem.recordId(id),
            ),
        )
    }

    @Synchronized
    override fun setFavorite(itemId: String, favorite: Boolean) {
        val data = read()
        val updated = if (favorite) data.favorites + itemId else data.favorites - itemId
        if (updated != data.favorites) write(data.copy(favorites = updated))
    }

    /** Keeps [HistoryFile.nextId], so an id is never handed out twice, even after a clear. */
    @Synchronized
    override fun clear() {
        write(HistoryFile(nextId = read().nextId))
    }
}
