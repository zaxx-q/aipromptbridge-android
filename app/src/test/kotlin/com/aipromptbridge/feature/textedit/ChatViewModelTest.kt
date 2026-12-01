package com.aipromptbridge.feature.textedit

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.aipromptbridge.core.session.ChatSeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The chat state machine: one request at a time, Stop keeps what was shown, a broken answer keeps its text, Retry starts over. */
class ChatViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private fun viewModel(rig: Rig) = ChatViewModel(rig.engine, rig.catalog, rig.sessions, "selected text", false)

    private fun ChatViewModel.roles() = messages.value.map { it.role }
    private fun ChatViewModel.texts() = messages.value.map { it.text }

    @Test
    fun aChatCreatedWithAProfileChoiceUsesItFromTheFirstMessageAndSavesItOnTheSession() {
        val rig = Rig(completeAnswer("ok"), withSecondProfile = true)
        val vm = ChatViewModel(rig.engine, rig.catalog, rig.sessions, "selected text", false, initialProfileOverride = "Q")

        vm.send("hi")
        waitFor("the answer in the transcript") { vm.messages.value.takeIf { it.size == 2 } }

        assertTrue("the request went to the chosen profile's model", rig.transport.requests[0].body.orEmpty().contains("q-model"))
        val saved = waitFor("the session on disk") { rig.sessions.all().singleOrNull()?.takeIf { it.messages.size == 2 } }
        assertEquals("Q", saved.profileOverride)
    }

    @Test
    fun aSeededChatRecordsTheProfileChoiceWhenItIsCreatedNotOnlyAtTheNextMessage() {
        // A Snip result continued in chat writes its session at once, before any message is sent.
        val rig = Rig(completeAnswer("more"), withSecondProfile = true)
        val vm = ChatViewModel(
            rig.engine, rig.catalog, rig.sessions, "", true,
            seed = ChatSeed.forAction("Describe", "What is this?", "A cat."),
            initialProfileOverride = "Q",
        )

        val saved = waitFor("the seeded session on disk") { rig.sessions.all().singleOrNull() }
        assertEquals("Q", saved.profileOverride)
        assertEquals(2, vm.messages.value.size)

        vm.setProfileOverride(null) // "Default" again: the next request uses the active profile
        vm.send("and?")
        waitFor("the follow-up answer") { vm.messages.value.takeIf { it.size == 4 } }
        assertTrue("Default means the active profile", rig.transport.requests[0].body.orEmpty().contains("\"m\""))
        assertFalse(rig.transport.requests[0].body.orEmpty().contains("q-model"))
    }

    @Test
    fun aStreamedAnswerBecomesTheAssistantMessageAndIsSaved() {
        val rig = Rig(completeAnswer("Hel", "lo ", "there"))
        val vm = viewModel(rig)
        val seen = CopyOnWriteArrayList<ChatAssistantState>()
        val watcher = CoroutineScope(Dispatchers.Default)
        watcher.launch { vm.assistantState.collect { seen += it } }

        vm.send("hi")
        waitFor("the answer in the transcript") { vm.messages.value.takeIf { it.size == 2 } }
        waitFor("Idle again") { vm.assistantState.value.takeIf { it is ChatAssistantState.Idle } }

        assertTrue("a Streaming state was shown", seen.any { it is ChatAssistantState.Streaming })
        assertEquals(listOf("user", "assistant"), vm.roles())
        assertEquals("Hello there", vm.messages.value.last().text)
        waitFor("the session on disk") { rig.sessions.all().singleOrNull()?.takeIf { it.messages.size == 2 } }
        watcher.cancel()
    }

    @Test
    fun whileAnAnswerIsWrittenAnotherMessageIsIgnoredAndStopKeepsTheTextForTheNextQuestion() {
        val rig = Rig(silentAfter("The cat ", "sat "), completeAnswer("Then it slept."))
        val vm = viewModel(rig)
        vm.send("tell me")
        waitFor("text on screen") { (vm.assistantState.value as? ChatAssistantState.Streaming)?.takeIf { it.text.contains("sat") } }
        assertTrue("Streaming counts as busy", vm.assistantState.value.isBusy)

        vm.send("ignored while busy")
        settle(50)
        assertEquals("no second request was started", 1, rig.transport.streamCalls)

        vm.stop()
        assertEquals(ChatAssistantState.Idle, vm.assistantState.value)
        assertEquals(listOf("user", "assistant"), vm.roles())
        assertEquals("the shown text is the assistant message", "The cat sat", vm.messages.value.last().text)
        waitFor("the connection to close") { rig.transport.closed.takeIf { it == 1 } }

        vm.send("and then?")
        waitFor("the follow-up answer") { vm.messages.value.takeIf { it.size == 4 } }
        assertTrue("the follow-up request carries the kept answer", rig.transport.requests[1].body.orEmpty().contains("The cat sat"))
        waitFor("the session on disk") { rig.sessions.all().singleOrNull()?.takeIf { it.messages.size == 4 } }
    }

    @Test
    fun anAnswerThatBreaksOffKeepsItsTextAndRetryAsksAgainWithoutIt() {
        val rig = Rig(brokenAfter("Half "), completeAnswer("Full ", "answer"))
        val vm = viewModel(rig)
        vm.send("hi")

        val error = waitFor("an Error") { vm.assistantState.value as? ChatAssistantState.Error }
        assertEquals(listOf("hi", "Half"), vm.texts())
        assertTrue("the error says why it stopped", error.message.isNotBlank())

        vm.retry()
        waitFor("the regenerated answer") { vm.messages.value.takeIf { it.size == 2 && it.last().text == "Full answer" } }
        assertFalse("the broken text is not sent again", rig.transport.requests[1].body.orEmpty().contains("Half"))
    }

    @Test
    fun stopBeforeAnyTextKeepsNothing() {
        val rig = Rig(StreamScript(emptyList(), hangs = true))
        val vm = viewModel(rig)
        vm.send("hi")
        waitFor("the request to open") { rig.transport.opened.takeIf { it == 1 } }

        vm.stop()

        assertEquals(listOf("user"), vm.roles())
        assertEquals(ChatAssistantState.Idle, vm.assistantState.value)
    }

    @Test
    fun aFailureBeforeAnyTextIsAnErrorWithPlainWordsAndDetail() {
        val rig = Rig(StreamScript("""{"error":{"message":"Incorrect API key"}}""", status = 401))
        val vm = viewModel(rig)
        vm.send("hi")

        val error = waitFor("an Error") { vm.assistantState.value as? ChatAssistantState.Error }

        assertTrue(error.message, error.message.contains("API key was not accepted"))
        assertTrue(error.detail.orEmpty(), error.detail.orEmpty().contains("Incorrect API key"))
        assertEquals("the question stays, there is no answer", listOf("user"), vm.roles())
    }
}
