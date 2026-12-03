package com.aipromptbridge.feature.history

import com.aipromptbridge.core.history.HistoryDraft
import com.aipromptbridge.core.history.HistoryKind
import com.aipromptbridge.core.history.HistoryService
import com.aipromptbridge.core.history.InMemoryHistoryRepository
import com.aipromptbridge.core.session.InMemorySessionRepository
import com.aipromptbridge.core.session.StoredMessage
import com.aipromptbridge.core.tool.ToolId
import com.aipromptbridge.feature.textedit.MainDispatcherRule
import com.aipromptbridge.feature.textedit.waitFor
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The History detail screen's logic: a chat shows and copies the WHOLE conversation and can be continued. */
class HistoryDetailViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val sessions = InMemorySessionRepository()
    private val service = HistoryService(InMemoryHistoryRepository(), sessions)

    private val twoExchanges = listOf(
        StoredMessage("user", "first question"),
        StoredMessage("assistant", "first answer"),
        StoredMessage("user", "second question"),
        StoredMessage("assistant", "second answer"),
    )

    private fun savedChat(messages: List<StoredMessage> = twoExchanges) =
        sessions.create("textedit:chat", "the words", now = 1_000, messages = messages)

    private fun viewModel(itemId: String, kind: HistoryKind, title: String = "t") =
        HistoryDetailViewModel(service, HistoryDetailArgs(itemId, kind, title), io = Dispatchers.Unconfined, locale = { Locale.US })

    private fun HistoryDetailViewModel.loaded() = waitFor("the entry to load") { state.value.takeIf { it.loaded } }

    /** The next one-shot effect, or null if none comes within [waitMs] (use a short wait when none is expected). */
    private fun HistoryDetailViewModel.nextEffect(waitMs: Long = 2_000) = runBlocking { withTimeoutOrNull(waitMs) { effects.first() } }

    @Test
    fun aChatShowsEveryMessageInOrderNotOnlyTheFirstQuestionAndTheLastAnswer() {
        val saved = savedChat()
        val vm = viewModel("chat:${saved.id}", HistoryKind.CHAT)

        val state = vm.loaded()

        assertEquals(
            listOf(
                HistoryDetailMessage(true, "first question"),
                HistoryDetailMessage(false, "first answer"),
                HistoryDetailMessage(true, "second question"),
                HistoryDetailMessage(false, "second answer"),
            ),
            state.messages,
        )
        assertEquals(saved.id, state.chatSessionId)
        assertTrue(state.canContinueChat)
    }

    @Test
    fun copyAndShareOfAChatSendTheWholeConversation() {
        val vm = viewModel("chat:${savedChat().id}", HistoryKind.CHAT)
        vm.loaded()
        val whole = "You:\nfirst question\n\nAssistant:\nfirst answer\n\nYou:\nsecond question\n\nAssistant:\nsecond answer"

        vm.onCopyClicked()
        assertEquals(HistoryDetailEffect.Copy(whole), vm.nextEffect())
        vm.onShareClicked()
        assertEquals(HistoryDetailEffect.Share(whole), vm.nextEffect())
    }

    @Test
    fun continueChatAsksTheScreenToOpenThatSavedChat() {
        val saved = savedChat()
        val vm = viewModel("chat:${saved.id}", HistoryKind.CHAT)
        vm.loaded()

        vm.onContinueChatClicked()

        assertEquals(HistoryDetailEffect.OpenChat(saved.id), vm.nextEffect())
    }

    @Test
    fun aResultHasNoConversationCopiesItsOutputAndCannotBeContinued() {
        val record = service.record(HistoryDraft(ToolId.TEXT_EDIT, "fix", "Fix Grammar", "he go", "he goes", null))
        val vm = viewModel("record:${record.id}", HistoryKind.TEXT)

        val state = vm.loaded()

        assertTrue(state.messages.isEmpty())
        assertNull(state.chatSessionId)
        assertFalse(state.canContinueChat)
        assertEquals("he goes", state.copyText)
        vm.onContinueChatClicked()
        assertNull("nothing happens for a result", vm.nextEffect(waitMs = 200))
        vm.onCopyClicked()
        assertEquals(HistoryDetailEffect.Copy("he goes"), vm.nextEffect())
    }

    @Test
    fun nothingIsSentBeforeTheEntryHasLoaded() {
        // An id that does not exist never loads: the screen is told it is gone, and the buttons stay inert.
        val vm = viewModel("chat:404", HistoryKind.CHAT)
        assertEquals(HistoryDetailEffect.Gone, vm.nextEffect())

        vm.onContinueChatClicked()
        vm.onCopyClicked()

        assertNull(vm.nextEffect(waitMs = 200))
    }

    @Test
    fun whenTheChatSheetClosesTheEntryShowsWhatWasAddedInIt() {
        val saved = savedChat()
        val vm = viewModel("chat:${saved.id}", HistoryKind.CHAT)
        assertEquals(4, vm.loaded().messages.size)

        // The chat sheet saves turns straight to the session store; History is not told.
        sessions.save(saved.copy(messages = twoExchanges + StoredMessage("user", "third question") + StoredMessage("assistant", "third answer"), updatedAt = 5_000))
        assertEquals("not seen until the screen is told", 4, vm.state.value.messages.size)

        vm.onChatClosed()

        val state = waitFor("the longer conversation") { vm.state.value.takeIf { it.messages.size == 6 } }
        assertEquals("third answer", state.messages.last().text)
        assertEquals("third answer", state.output)
        assertTrue(state.copyText.endsWith("Assistant:\nthird answer"))
    }
}
