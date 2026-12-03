package com.aipromptbridge.core.history

import com.aipromptbridge.core.tool.ToolId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The item hierarchy: one type to the UI, each subclass overriding what it means by input, output, id and search. */
class HistoryItemTest {

    @Test
    fun theRightSubclassIsBuiltForEachTool() {
        val text = HistoryItem.fromRecord(record(1, tool = ToolId.TEXT_EDIT))
        val snip = HistoryItem.fromRecord(record(2, tool = ToolId.SNIP))
        val chat = ChatItem.from(session(3))

        assertIs<TextEditItem>(text)
        assertIs<SnipItem>(snip)
        assertIs<ChatItem>(chat)
        assertEquals(listOf(HistoryKind.TEXT, HistoryKind.SNIP, HistoryKind.CHAT), listOf(text.kind, snip.kind, chat.kind))
    }

    @Test
    fun aRecordOfAnUnknownToolIsSkippedInsteadOfCrashing() {
        val fromTheFuture = record(1).copy(tool = "audio_tool")
        assertNull(fromTheFuture.toolId)
        assertNull(HistoryItem.fromRecord(fromTheFuture))
    }

    @Test
    fun aRecordAndAChatWithTheSameNumberStillGetDifferentIds() {
        val recordItem = HistoryItem.fromRecord(record(7))!!
        val chatItem = ChatItem.from(session(7))!!
        assertEquals("record:7", recordItem.id)
        assertEquals("chat:7", chatItem.id)
        // Records of both tools share ONE id space (one file), so the tool does not appear in the id.
        assertEquals("record:8", HistoryItem.fromRecord(record(8, tool = ToolId.SNIP))!!.id)
    }

    @Test
    fun everyItemIsUsedThroughTheBaseTypeWithItsOwnBehaviour() {
        val items: List<HistoryItem> = listOf(
            HistoryItem.fromRecord(record(1, label = "Fix Grammar", input = "teh cat", output = "the cat"))!!,
            HistoryItem.fromRecord(record(2, tool = ToolId.SNIP, label = "Quick Extract", input = "what does it say?", output = "Hello"))!!,
            ChatItem.from(session(3, title = "Trip plan", messages = listOf("user" to "plan a trip", "assistant" to "day 1", "user" to "more", "assistant" to "day 2")))!!,
        )

        assertEquals(listOf("Fix Grammar", "Quick Extract", "Trip plan"), items.map { it.title })
        assertEquals(listOf("teh cat", "what does it say?", "plan a trip"), items.map { it.input })
        // A chat's output is its LATEST answer.
        assertEquals(listOf("the cat", "Hello", "day 2"), items.map { it.output })
    }

    @Test
    fun textEditInputCarriesTheUsersInstructionBeforeTheSelection() {
        val withInstruction = HistoryItem.fromRecord(record(1, input = "teh cat", instruction = "make it formal"))!!
        assertEquals("make it formal\n\nteh cat", withInstruction.input)

        val blankInstruction = HistoryItem.fromRecord(record(2, input = "teh cat", instruction = "  "))!!
        assertEquals("teh cat", blankInstruction.input)

        // Snip has no such field: its input is the question, as stored.
        val snip = HistoryItem.fromRecord(record(3, tool = ToolId.SNIP, input = "what is this?", instruction = "ignored"))!!
        assertEquals("what is this?", snip.input)
    }

    @Test
    fun chatsAreSearchableThroughTheWholeConversationButOthersOnlyThroughTitleInputOutput() {
        val chat = ChatItem.from(
            session(1, title = "Trip", messages = listOf("user" to "plan", "assistant" to "ok", "user" to "add Kyoto", "assistant" to "done")),
        )!!
        // "Kyoto" is in a middle message: neither the chat's input (first user message) nor its output (last answer).
        assertFalse("Kyoto" in chat.input + chat.output)
        assertTrue(chat.matches("kyoto"))

        val text = HistoryItem.fromRecord(record(2, label = "Rewrite", input = "alpha", output = "beta"))!!
        assertTrue(text.matches("rewrite"))
        assertTrue(text.matches("ALPHA"))
        assertFalse(text.matches("gamma"))
    }

    @Test
    fun everyWordOfTheQueryMustMatchInAnyOrder() {
        val item = HistoryItem.fromRecord(record(1, label = "Fix Grammar", input = "an email to Sam", output = "An email for Sam."))!!
        assertTrue(item.matches("sam email"))
        assertTrue(item.matches("  grammar   EMAIL "))
        assertFalse(item.matches("sam phone"))
        assertTrue(item.matches(""))
        assertTrue(item.matches("   "))
    }

    @Test
    fun withFavoriteReturnsANewItemOfTheSameSubclassAndLeavesTheOriginalAlone() {
        val items = listOf(
            HistoryItem.fromRecord(record(1))!!,
            HistoryItem.fromRecord(record(2, tool = ToolId.SNIP))!!,
            ChatItem.from(session(3))!!,
        )
        for (item in items) {
            val starred = item.withFavorite(true)
            assertTrue(starred.isFavorite)
            assertFalse(item.isFavorite)
            assertEquals(item::class, starred::class)
            assertEquals(item.id, starred.id)
            assertEquals(item, starred.withFavorite(false))
        }
    }

    @Test
    fun onlyRealConversationsBecomeChatItems() {
        assertNull(ChatItem.from(session(1, messages = emptyList())), "the empty session created when the chat tab opens")
        assertNull(ChatItem.from(session(2, messages = listOf("user" to "hello"))), "a question that never got an answer")
        assertNull(ChatItem.from(session(3, messages = listOf("assistant" to "hello"))))
        assertNotNull(ChatItem.from(session(4)))
    }

    @Test
    fun aChatKnowsWhichToolStartedIt() {
        assertEquals(ToolId.TEXT_EDIT, ChatItem.from(session(1, origin = "textedit:chat"))!!.tool)
        assertEquals(ToolId.SNIP, ChatItem.from(session(2, origin = "snip:describe"))!!.tool)
        assertNull(ChatItem.from(session(3, origin = "audio:transcribe"))!!.tool)
        assertEquals(4, ChatItem.from(session(4, messages = listOf("user" to "a", "assistant" to "b", "user" to "c", "assistant" to "d")))!!.messageCount)
    }

    @Test
    fun aChatExposesEveryMessageNotOnlyTheFirstQuestionAndTheLastAnswer() {
        val item = ChatItem.from(
            session(7, messages = listOf("user" to "q1", "assistant" to "a1", "user" to "q2", "assistant" to "a2", "user" to "q3", "assistant" to "a3")),
        )!!

        // input / output stay what the list shows ...
        assertEquals("q1", item.input)
        assertEquals("a3", item.output)
        // ... while the whole conversation is available, in order, for the screen that opens the chat
        assertEquals(listOf("q1", "a1", "q2", "a2", "q3", "a3"), item.messages.map { it.text })
        assertEquals(listOf("user", "assistant", "user", "assistant", "user", "assistant"), item.messages.map { it.role })
        assertEquals(7L, item.sessionId)
        assertEquals("chat:7", item.id)
    }

    @Test
    fun aChatTranscriptHoldsTheWholeConversationInOrder() {
        val item = ChatItem.from(session(1, messages = listOf("user" to "q1", "assistant" to "a1", "user" to "q2", "assistant" to "a2")))!!

        assertEquals("You:\nq1\n\nAssistant:\na1\n\nYou:\nq2\n\nAssistant:\na2", item.transcript)
    }

    @Test
    fun aChatWithoutATitleStillGetsOne() {
        assertEquals("Chat", ChatItem.from(session(1, title = " "))!!.title)
    }

    @Test
    fun aChatIsOrderedByItsLastActivity() {
        assertEquals(42_000L, ChatItem.from(session(1, updatedAt = 42_000))!!.timestamp)
    }

    @Test
    fun filterAcceptsExactlyItsKind() {
        assertTrue(HistoryKind.entries.all { HistoryFilter.ALL.accepts(it) })
        assertTrue(HistoryFilter.TEXT.accepts(HistoryKind.TEXT))
        assertFalse(HistoryFilter.TEXT.accepts(HistoryKind.SNIP))
        assertFalse(HistoryFilter.SNIP.accepts(HistoryKind.CHAT))
        assertTrue(HistoryFilter.CHAT.accepts(HistoryKind.CHAT))
    }
}
