package com.aipromptbridge.core.history

import com.aipromptbridge.core.storage.FileHistoryRepository
import com.aipromptbridge.core.tool.ToolId
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The behaviour EVERY [HistoryRepository] must have. Written once against the interface; each implementation runs the
 * same tests by subclassing and supplying [create].
 */
abstract class HistoryRepositoryContract {
    protected abstract fun create(): HistoryRepository

    private val roomy = HistoryPolicy(maxEntries = 100, maxTextLength = 1_000)

    @Test
    fun startsEmpty() {
        val repo = create()
        assertTrue(repo.records().isEmpty())
        assertTrue(repo.favorites().isEmpty())
    }

    @Test
    fun addAssignsIncreasingIdsAndKeepsInsertionOrder() {
        val repo = create()
        val a = repo.add(draft(label = "A"), createdAt = 10, policy = roomy)
        val b = repo.add(draft(tool = ToolId.SNIP, label = "B"), createdAt = 20, policy = roomy)

        assertEquals(listOf(1L, 2L), listOf(a.id, b.id))
        assertEquals(listOf("A", "B"), repo.records().map { it.actionLabel })
        assertEquals(listOf(ToolId.TEXT_EDIT, ToolId.SNIP), repo.records().map { it.toolId })
        assertEquals(listOf(10L, 20L), repo.records().map { it.createdAt })
    }

    @Test
    fun addClipsLongText() {
        val repo = create()
        val record = repo.add(draft(input = "i".repeat(50), output = "o".repeat(50)), 1, HistoryPolicy(maxEntries = 5, maxTextLength = 10))
        assertEquals(10, record.input.length)
        assertEquals(10, record.output.length)
        assertEquals(record, repo.records().single())
    }

    @Test
    fun capDropsTheOldestEntriesFirst() {
        val repo = create()
        val policy = HistoryPolicy(maxEntries = 3, maxTextLength = 1_000)
        repeat(5) { repo.add(draft(label = "n${it + 1}"), createdAt = it.toLong(), policy = policy) }
        assertEquals(listOf("n3", "n4", "n5"), repo.records().map { it.actionLabel })
    }

    @Test
    fun capSparesFavoritesWhileNonFavoritesRemain() {
        val repo = create()
        val policy = HistoryPolicy(maxEntries = 3, maxTextLength = 1_000)
        val first = repo.add(draft(label = "n1"), 1, policy)
        repo.setFavorite(HistoryItem.recordId(first.id), true)
        repeat(4) { repo.add(draft(label = "n${it + 2}"), it + 2L, policy) }

        // n1 is the oldest but starred, so it stays; the oldest NON-favourites (n2, n3) go instead.
        assertEquals(listOf("n1", "n4", "n5"), repo.records().map { it.actionLabel })
        assertEquals(setOf("record:1"), repo.favorites())
    }

    @Test
    fun capIsAHardCeilingEvenWhenEverythingIsAFavorite() {
        val repo = create()
        val policy = HistoryPolicy(maxEntries = 2, maxTextLength = 1_000)
        repeat(4) {
            val record = repo.add(draft(label = "n${it + 1}"), it.toLong(), policy)
            repo.setFavorite(HistoryItem.recordId(record.id), true)
        }
        assertEquals(listOf("n3", "n4"), repo.records().map { it.actionLabel })
        // The flags of the dropped records are gone too, so no favourite points at nothing.
        assertEquals(setOf("record:3", "record:4"), repo.favorites())
    }

    @Test
    fun aNewEntryIsNeverEvictedByItsOwnInsertionEvenIfEveryOlderOneIsAFavorite() {
        val repo = create()
        val policy = HistoryPolicy(maxEntries = 2, maxTextLength = 1_000)
        repeat(2) { repo.setFavorite(HistoryItem.recordId(repo.add(draft(label = "fav${it + 1}"), it.toLong(), policy).id), true) }

        repo.add(draft(label = "fresh"), 99, policy)

        // The oldest favourite makes room; the fresh result is there.
        assertEquals(listOf("fav2", "fresh"), repo.records().map { it.actionLabel })
        assertEquals(setOf("record:2"), repo.favorites())
    }

    @Test
    fun theCapUsesInsertionOrderNotTheTimestamp() {
        val repo = create()
        val policy = HistoryPolicy(maxEntries = 2, maxTextLength = 1_000)
        repo.add(draft(label = "old"), createdAt = 1_000, policy = policy)
        repo.add(draft(label = "mid"), createdAt = 2_000, policy = policy)
        // The device clock jumped back: the newest entry carries the smallest timestamp, and must still survive.
        repo.add(draft(label = "new"), createdAt = 5, policy = policy)
        assertEquals(listOf("mid", "new"), repo.records().map { it.actionLabel })
    }

    @Test
    fun deleteRemovesTheRecordAndItsFavoriteFlagOnly() {
        val repo = create()
        val a = repo.add(draft(label = "A"), 1, roomy)
        val b = repo.add(draft(label = "B"), 2, roomy)
        repo.setFavorite(HistoryItem.recordId(a.id), true)
        repo.setFavorite(HistoryItem.recordId(b.id), true)
        repo.setFavorite(HistoryItem.chatId(9), true)

        repo.deleteRecord(a.id)

        assertEquals(listOf("B"), repo.records().map { it.actionLabel })
        assertEquals(setOf("record:2", "chat:9"), repo.favorites())
        repo.deleteRecord(12345) // unknown id: nothing happens
        assertEquals(1, repo.records().size)
    }

    @Test
    fun favoritesCanBeSetAndUnsetAndAreASet() {
        val repo = create()
        repo.setFavorite("chat:4", true)
        repo.setFavorite("chat:4", true) // twice is still once
        repo.setFavorite("record:1", true)
        assertEquals(setOf("chat:4", "record:1"), repo.favorites())

        repo.setFavorite("chat:4", false)
        assertEquals(setOf("record:1"), repo.favorites())
        repo.setFavorite("chat:99", false) // never set: no effect
        assertEquals(setOf("record:1"), repo.favorites())
    }

    @Test
    fun aChatFavoriteSurvivesTheCapBecauseNoRecordOwnsIt() {
        val repo = create()
        repo.setFavorite("chat:4", true)
        val policy = HistoryPolicy(maxEntries = 1, maxTextLength = 1_000)
        repeat(3) { repo.add(draft(), it.toLong(), policy) }
        assertEquals(setOf("chat:4"), repo.favorites())
    }

    @Test
    fun clearRemovesEverythingButNeverReusesAnId() {
        val repo = create()
        repo.add(draft(), 1, roomy)
        repo.setFavorite("record:1", true)
        repo.setFavorite("chat:2", true)

        repo.clear()

        assertTrue(repo.records().isEmpty())
        assertTrue(repo.favorites().isEmpty())
        assertEquals(2L, repo.add(draft(), 2, roomy).id)
    }
}

class InMemoryHistoryRepositoryTest : HistoryRepositoryContract() {
    override fun create(): HistoryRepository = InMemoryHistoryRepository()
}

class FileHistoryRepositoryTest : HistoryRepositoryContract() {
    private fun tempFile(): File =
        File(Files.createTempDirectory("aipb-history").toFile().also { it.deleteOnExit() }, "history.json")

    override fun create(): HistoryRepository = FileHistoryRepository(tempFile())

    @Test
    fun everythingSurvivesReopeningTheFile() {
        val file = tempFile()
        val first = FileHistoryRepository(file)
        val record = first.add(draft(label = "Fix Grammar", input = "teh", output = "the", instruction = "be formal"), 77, HistoryPolicy())
        first.setFavorite(HistoryItem.recordId(record.id), true)
        first.setFavorite(HistoryItem.chatId(3), true)

        val reopened = FileHistoryRepository(file)
        assertEquals(listOf(record), reopened.records())
        assertEquals(setOf("record:1", "chat:3"), reopened.favorites())
        assertEquals(2L, reopened.add(draft(), 78, HistoryPolicy()).id)
    }

    @Test
    fun aMissingOrCorruptFileMeansNoHistory() {
        val missing = FileHistoryRepository(File(Files.createTempDirectory("aipb-history").toFile(), "nope.json"))
        assertTrue(missing.records().isEmpty())

        val corrupt = FileHistoryRepository(tempFile().apply { writeText("{ definitely not json") })
        assertTrue(corrupt.records().isEmpty())
        assertTrue(corrupt.favorites().isEmpty())
        // ...and it recovers: the next add rewrites a valid file.
        corrupt.add(draft(), 1, HistoryPolicy())
        assertEquals(1, corrupt.records().size)
    }

    @Test
    fun aFileFromANewerBuildWithExtraFieldsStillLoads() {
        val file = tempFile().apply {
            writeText(
                """{"nextId":5,"records":[{"id":4,"tool":"text_edit_tool","actionId":"x","actionLabel":"X",
                    "input":"i","output":"o","createdAt":1,"somethingNew":true}],"favorites":["record:4"],"extra":1}""",
            )
        }
        val repo = FileHistoryRepository(file)
        assertEquals("X", repo.records().single().actionLabel)
        assertEquals(setOf("record:4"), repo.favorites())
        assertEquals(5L, repo.add(draft(), 2, HistoryPolicy()).id)
    }

    @Test
    fun setFavoriteDoesNotRewriteTheFileWhenNothingChanges() {
        val file = tempFile()
        val repo = FileHistoryRepository(file)
        repo.setFavorite("chat:1", false) // nothing to unset on a file that does not even exist yet
        assertTrue(!file.exists())
    }
}
