package com.aipromptbridge.core.history

import com.aipromptbridge.core.model.Role
import com.aipromptbridge.core.session.InMemorySessionRepository
import com.aipromptbridge.core.session.SessionRepository
import com.aipromptbridge.core.storage.FileSessionRepository
import com.aipromptbridge.core.tool.ToolId
import java.io.File
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HistoryServiceTest {
    private val jakarta = ZoneId.of("Asia/Jakarta")
    private val now = Instant.ofEpochMilli(millisAt("2026-11-27T17:00:00", jakarta))

    private class Fixture(
        val repository: HistoryRepository = InMemoryHistoryRepository(),
        val sessions: SessionRepository = InMemorySessionRepository(),
        policy: HistoryPolicy = HistoryPolicy(),
        clock: Clock,
        zone: ZoneId,
    ) {
        val service = HistoryService(repository, sessions, policy, clock, { zone })

        /** Saves a conversation in the session store; [texts] alternate user, assistant, user, ... */
        fun chat(title: String, updatedAt: Long, texts: List<String> = emptyList(), origin: String = "textedit:chat"): Long {
            val created = sessions.create(origin, title, now = updatedAt)
            val withMessages = texts.foldIndexed(created) { index, acc, text ->
                acc.withMessage(if (index % 2 == 0) Role.USER else Role.ASSISTANT, text, updatedAt)
            }
            sessions.save(withMessages)
            return created.id
        }
    }

    private fun fixture(policy: HistoryPolicy = HistoryPolicy(), at: Instant = now) =
        Fixture(policy = policy, clock = Clock.fixed(at, ZoneId.of("UTC")), zone = jakarta)

    @Test
    fun itemsMergeRecordsAndChatsNewestFirst() {
        val f = fixture()
        f.repository.add(draft(label = "Fix Grammar"), createdAt = 1_000, policy = HistoryPolicy())
        f.chat("Trip", updatedAt = 3_000, texts = listOf("plan", "ok"))
        f.repository.add(draft(tool = ToolId.SNIP, label = "Quick Extract"), createdAt = 2_000, policy = HistoryPolicy())

        assertEquals(listOf("chat:1", "record:2", "record:1"), f.service.items().map { it.id })
        assertEquals(
            listOf(HistoryKind.CHAT, HistoryKind.SNIP, HistoryKind.TEXT),
            f.service.items().map { it.kind },
        )
    }

    @Test
    fun emptySessionsAndUnansweredQuestionsDoNotAppear() {
        val f = fixture()
        f.chat("Empty", updatedAt = 1_000)
        f.chat("Unanswered", updatedAt = 2_000, texts = listOf("hello?"))
        f.chat("Real", updatedAt = 3_000, texts = listOf("hello", "hi"))
        assertEquals(listOf("Real"), f.service.items().map { it.title })
    }

    @Test
    fun favoritesApplyToRecordsAndChatsAlike() {
        val f = fixture()
        val record = f.service.record(draft())
        val chatId = f.chat("Trip", updatedAt = 5_000, texts = listOf("a", "b"))

        f.service.setFavorite(HistoryItem.recordId(record.id), true)
        f.service.setFavorite(HistoryItem.chatId(chatId), true)

        assertTrue(f.service.items().all { it.isFavorite })
        assertEquals(listOf(true, true), f.service.items().map { f.service.find(it.id)!!.isFavorite })

        f.service.setFavorite(HistoryItem.chatId(chatId), false)
        assertEquals(
            mapOf(HistoryItem.recordId(record.id) to true, HistoryItem.chatId(chatId) to false),
            f.service.items().associate { it.id to it.isFavorite },
        )
    }

    @Test
    fun anUnknownIdPrefixIsIgnoredInsteadOfPollutingTheFavorites() {
        val f = fixture()
        f.service.setFavorite("banana:1", true)
        f.service.setFavorite("record:abc", false)
        assertTrue(f.repository.favorites().isEmpty())
        f.service.delete("banana:1") // no crash
        assertNull(f.service.find("banana:1"))
        assertNull(f.service.find("record:abc"))
        assertNull(f.service.find("record:99"))
        assertNull(f.service.find("chat:99"))
    }

    @Test
    fun findReturnsTheRightSubclass() {
        val f = fixture()
        val record = f.service.record(draft(label = "Rewrite", input = "in", output = "out"))
        val chatId = f.chat("Trip", updatedAt = 10, texts = listOf("a", "b"))

        val foundRecord = assertIs<TextEditItem>(f.service.find(HistoryItem.recordId(record.id)))
        val foundChat = assertIs<ChatItem>(f.service.find(HistoryItem.chatId(chatId)))
        assertEquals("out", foundRecord.output)
        assertEquals("b", foundChat.output)
        assertNull(f.service.find(HistoryItem.chatId(f.chat("Empty", 20)))) // an empty session is not history
    }

    @Test
    fun recordStampsTheInjectedClockAndAppliesTheCaps() {
        val f = fixture(policy = HistoryPolicy(maxEntries = 2, maxTextLength = 20))
        val record = f.service.record(draft(output = "o".repeat(200)))
        assertEquals(now.toEpochMilli(), record.createdAt)
        assertEquals(20, record.output.length)

        repeat(3) { f.service.record(draft(label = "n$it")) }
        assertEquals(2, f.service.items().size)
        assertEquals(listOf("n2", "n1"), f.service.items().map { it.title })
    }

    @Test
    fun deletingARecordLeavesTheOthersAlone() {
        val f = fixture()
        val a = f.service.record(draft(label = "A"))
        f.service.record(draft(label = "B"))
        f.service.setFavorite(HistoryItem.recordId(a.id), true)

        f.service.delete(HistoryItem.recordId(a.id))

        assertEquals(listOf("B"), f.service.items().map { it.title })
        assertTrue(f.repository.favorites().isEmpty())
    }

    @Test
    fun deletingAChatDeletesTheSessionItselfAndItsFavoriteFlag() {
        val f = fixture()
        val keep = f.chat("Keep", updatedAt = 1, texts = listOf("a", "b"))
        val drop = f.chat("Drop", updatedAt = 2, texts = listOf("c", "d"))
        f.service.setFavorite(HistoryItem.chatId(drop), true)

        f.service.delete(HistoryItem.chatId(drop))

        assertNull(f.sessions.get(drop))
        assertNotNull(f.sessions.get(keep))
        assertEquals(listOf("Keep"), f.service.items().map { it.title })
        assertTrue(f.repository.favorites().isEmpty())
    }

    @Test
    fun clearRemovesRecordsChatsAndFavoritesButAllOfThem() {
        val f = fixture()
        val record = f.service.record(draft())
        val chat = f.chat("Trip", updatedAt = 1, texts = listOf("a", "b"))
        f.service.setFavorite(HistoryItem.recordId(record.id), true)
        f.service.setFavorite(HistoryItem.chatId(chat), true)

        f.service.clear()

        assertTrue(f.service.items().isEmpty())
        assertTrue(f.sessions.all().isEmpty())
        assertTrue(f.repository.records().isEmpty())
        assertTrue(f.repository.favorites().isEmpty())
    }

    @Test
    fun changesTicksAfterEveryMutationSoObserversReRead() {
        val f = fixture()
        val start = f.service.changes.value

        val record = f.service.record(draft())
        val afterRecord = f.service.changes.value
        f.service.setFavorite(HistoryItem.recordId(record.id), true)
        val afterFavorite = f.service.changes.value
        f.service.delete(HistoryItem.recordId(record.id))
        val afterDelete = f.service.changes.value
        f.service.clear()
        val afterClear = f.service.changes.value
        f.service.refresh()
        val afterRefresh = f.service.changes.value

        val ticks = listOf(start, afterRecord, afterFavorite, afterDelete, afterClear, afterRefresh)
        assertEquals(ticks.sorted().distinct(), ticks, "every mutation moves the counter forward, exactly once or more")
    }

    @Test
    fun sectionsGroupUsingTheInjectedClockAndZone() {
        val f = fixture()
        f.repository.add(draft(label = "Today"), millisAt("2026-11-27T08:00:00", jakarta), HistoryPolicy())
        f.repository.add(draft(label = "Yesterday"), millisAt("2026-11-26T08:00:00", jakarta), HistoryPolicy())
        f.chat("Older chat", updatedAt = millisAt("2026-11-01T08:00:00", jakarta), texts = listOf("a", "b"))

        val sections = f.service.sections(HistoryQuery())

        assertEquals(listOf(DayBucket.TODAY, DayBucket.YESTERDAY, DayBucket.EARLIER), sections.map { it.bucket })
        assertEquals(listOf("Today", "Yesterday", "Older chat"), sections.flatMap { s -> s.items.map { it.title } })
    }

    @Test
    fun sameInstantLandsInDifferentSectionsWhenTheZoneChanges() {
        // The zone is read on every call, so a device that crosses a time zone is regrouped without restarting.
        var zone = ZoneId.of("Asia/Jakarta")
        val repo = InMemoryHistoryRepository()
        val service = HistoryService(repo, InMemorySessionRepository(), HistoryPolicy(), Clock.fixed(now, ZoneId.of("UTC"))) { zone }
        repo.add(draft(), Instant.parse("2026-11-26T20:00:00Z").toEpochMilli(), HistoryPolicy())

        assertEquals(DayBucket.TODAY, service.sections(HistoryQuery()).single().bucket)
        zone = ZoneId.of("America/New_York")
        assertEquals(DayBucket.YESTERDAY, service.sections(HistoryQuery()).single().bucket)
    }

    @Test
    fun searchFindsAChatThroughAMiddleMessage() {
        val f = fixture()
        f.chat("Trip", updatedAt = 1, texts = listOf("plan a trip", "ok", "add Kyoto", "done"))
        assertEquals(listOf("Trip"), f.service.sections(HistoryQuery(text = "kyoto")).flatMap { s -> s.items.map { it.title } })
    }

    @Test
    fun theFileBackedSessionStoreClearsInOneStepAndKeepsItsIdCounter() {
        val file = File(Files.createTempDirectory("aipb-sessions").toFile().also { it.deleteOnExit() }, "sessions.json")
        val sessions = FileSessionRepository(file)
        sessions.create("textedit:chat", "a", now = 1)
        sessions.create("snip:x", "b", now = 2)

        sessions.deleteAll()

        assertTrue(sessions.all().isEmpty())
        assertEquals(3L, sessions.create("textedit:chat", "c", now = 3).id)
    }

    @Test
    fun theInMemorySessionStoreClearsToo() {
        val sessions = InMemorySessionRepository()
        sessions.create("textedit:chat", "a", now = 1)
        sessions.deleteAll()
        assertTrue(sessions.all().isEmpty())
    }
}
