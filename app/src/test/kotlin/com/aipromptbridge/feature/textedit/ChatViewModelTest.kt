package com.aipromptbridge.feature.textedit

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.aipromptbridge.core.session.ChatContext
import com.aipromptbridge.core.session.ChatSeed
import com.aipromptbridge.core.session.ChatSession
import com.aipromptbridge.core.session.StoredMessage
import com.aipromptbridge.core.tool.ToolId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    // ---- carrying on a saved chat (History's "Continue chat")

    /** A finished chat on disk: one question, one answer. */
    private fun savedChat(rig: Rig, context: ChatContext?, profile: String? = null, origin: String = "textedit:chat"): ChatSession =
        rig.sessions
            .create(origin, "the selected words", profile, now = 1, messages = listOf(StoredMessage("user", "what is this?"), StoredMessage("assistant", "A phrase.")))
            .copy(context = context)
            .also { rig.sessions.save(it) }

    private val explainContext = ChatContext(
        firstUserText = "[Task: Explain]\n\nthe selected words\n\nwhat is this?",
        selectedText = "the selected words",
    )

    private fun resume(rig: Rig, session: ChatSession) = ChatViewModel.resumed(rig.engine, rig.catalog, rig.sessions, session)

    @Test
    fun aNewChatSavesTheContextALaterContinueNeeds() {
        val rig = Rig(completeAnswer("A phrase."))
        val vm = viewModel(rig)

        vm.send("what is this?")
        waitFor("the answer in the transcript") { vm.messages.value.takeIf { it.size == 2 } }

        val saved = waitFor("the session on disk") { rig.sessions.all().singleOrNull()?.takeIf { it.messages.size == 2 } }
        assertEquals(
            ChatContext(firstUserText = "[Task: Selected Text]\n\nselected text\n\nwhat is this?", selectedText = "selected text"),
            saved.context,
        )
    }

    @Test
    fun aSeededChatSavesItsContextTheMomentItIsCreated() {
        val rig = Rig()
        ChatViewModel(
            rig.engine, rig.catalog, rig.sessions, "", true,
            seed = ChatSeed.forAction("Describe", "What is this?", "A cat."),
            barTool = ToolId.SNIP,
        )

        // Nothing else is ever sent here, and the chat may be closed right away: the context has to be in the first write.
        val saved = waitFor("the seeded session on disk") { rig.sessions.all().singleOrNull()?.takeIf { it.context != null } }
        assertEquals("[Task: Describe]\n\nWhat is this?", saved.context!!.firstUserText)
        assertEquals("", saved.context!!.selectedText)
    }

    @Test
    fun aResumedChatShowsTheWholeSavedConversationAtOnceAndWritesNothingYet() {
        val rig = Rig()
        val session = savedChat(rig, explainContext)

        val vm = resume(rig, session)

        assertEquals(listOf("what is this?", "A phrase."), vm.texts())
        assertEquals(listOf("user", "assistant"), vm.roles())
        assertEquals("the text it was about, for the header", "the selected words", vm.selectedText)
        assertTrue("there is no selection left to replace", vm.isReadOnly)
        assertEquals(ChatAssistantState.Idle, vm.assistantState.value)
        assertEquals("opening it saved nothing new", session, rig.sessions.all().single())
    }

    @Test
    fun aResumedChatContinuesTheSameSessionAndTheModelStillGetsTheOriginalContext() {
        val rig = Rig(completeAnswer("It is a short phrase."))
        val saved = savedChat(rig, explainContext)
        val vm = resume(rig, saved)

        vm.send("and in French?")
        waitFor("the answer") { vm.messages.value.takeIf { it.size == 4 } }

        val body = rig.transport.requests[0].body.orEmpty()
        assertTrue("the first message is the context-carrying one, as in the original chat", body.contains("[Task: Explain]"))
        assertTrue("the selected text is sent again", body.contains("the selected words"))
        assertTrue("the earlier answer is part of the request", body.contains("A phrase."))
        assertTrue("so is the new question", body.contains("and in French?"))

        val all = waitFor("the continued session on disk") { rig.sessions.all().takeIf { list -> list.singleOrNull()?.messages?.size == 4 } }
        assertEquals("the same session, not a new one", saved.id, all.single().id)
        assertEquals(
            listOf("what is this?", "A phrase.", "and in French?", "It is a short phrase."),
            all.single().messages.map { it.text },
        )
        assertEquals("the context is kept", explainContext, all.single().context)
    }

    @Test
    fun aResumedChatKeepsItsProfileAndNewTurnsRecordIt() {
        val rig = Rig(completeAnswer("ok"), completeAnswer("ok again"), withSecondProfile = true)
        val vm = resume(rig, savedChat(rig, explainContext, profile = "Q"))

        vm.send("hi")
        waitFor("the answer") { vm.messages.value.takeIf { it.size == 4 } }
        assertTrue("the saved profile is used", rig.transport.requests[0].body.orEmpty().contains("q-model"))
        assertEquals("Q", waitFor("saved") { rig.sessions.all().single().takeIf { it.messages.size == 4 } }.profileOverride)
        // The answer is published before the state goes back to Idle; a message sent in between would (rightly) be ignored.
        waitFor("Idle again") { vm.assistantState.value.takeIf { it is ChatAssistantState.Idle } }

        vm.setProfileOverride(null)
        vm.send("again")
        waitFor("the second answer") { vm.messages.value.takeIf { it.size == 6 } }
        assertFalse("changing the profile in the resumed sheet takes effect", rig.transport.requests[1].body.orEmpty().contains("q-model"))
        assertNull(waitFor("saved") { rig.sessions.all().single().takeIf { it.messages.size == 6 } }.profileOverride)
    }

    @Test
    fun aChatSavedBeforeContextExistedIsContinuedWithoutReplacingItsFirstMessage() {
        // Such a session has no context. The first message of the NEXT turn must not be mistaken for the chat's first message.
        val rig = Rig(completeAnswer("Sure."))
        val vm = resume(rig, savedChat(rig, context = null))

        vm.send("another question")
        waitFor("the answer") { vm.messages.value.takeIf { it.size == 4 } }

        val body = rig.transport.requests[0].body.orEmpty()
        assertTrue("the stored first message is still the first message", body.contains("what is this?"))
        assertTrue("the earlier answer is there", body.contains("A phrase."))
        assertEquals("the question appears once, as the last user turn", 1, Regex("another question").findAll(body).count())
        assertFalse("nothing is invented", body.contains("[Task:"))
        val saved = waitFor("saved") { rig.sessions.all().single().takeIf { it.messages.size == 4 } }
        assertNull("still no context", saved.context)
    }

    @Test
    fun aResumedSnipChatOffersSnipsQuickActionsAndHasNoImage() {
        val rig = Rig(completeAnswer("Sure."))
        val vm = resume(rig, savedChat(rig, ChatContext("[Task: Describe]\n\nWhat is this?"), origin = "snip:describe"))

        val bar = waitFor("the quick actions") { vm.bar.value.takeIf { it.isNotEmpty() } }
        assertEquals(rig.catalog.tool(ToolId.SNIP).barActions().map { it.id }, bar.map { it.id })

        vm.send("and the colours?")
        waitFor("the answer") { vm.messages.value.takeIf { it.size == 4 } }
        assertFalse("no image is attached: the screenshot was never stored", rig.transport.requests[0].body.orEmpty().contains("image"))
        assertTrue(rig.transport.requests[0].body.orEmpty().contains("[Task: Describe]"))
    }

    @Test
    fun retryOnAResumedChatRegeneratesTheLastAnswerInTheSameSession() {
        val rig = Rig(completeAnswer("A better phrase."))
        val saved = savedChat(rig, explainContext)
        val vm = resume(rig, saved)

        vm.retry()
        waitFor("the regenerated answer") { vm.messages.value.takeIf { it.size == 2 && it.last().text == "A better phrase." } }

        val all = waitFor("saved") { rig.sessions.all().takeIf { list -> list.singleOrNull()?.messages?.lastOrNull()?.text == "A better phrase." } }
        assertEquals(saved.id, all.single().id)
        assertFalse("the dropped answer is not sent again", rig.transport.requests[0].body.orEmpty().contains("A phrase."))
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
