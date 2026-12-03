package com.aipromptbridge.core.session

import com.aipromptbridge.core.model.Role
import com.aipromptbridge.core.storage.FileSessionRepository
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionTest {
    @Test
    fun contextMarkerFormat() = assertEquals("[Task: Fix Grammar]", ContextMarker.forAction("Fix Grammar"))

    @Test
    fun contextMarkerFirstMessageFormat() {
        val actionLabel = "Fix Grammar"
        val selectedText = "He go to school."
        val userPrompt = "Make it past tense."
        val formatted = "${ContextMarker.forAction(actionLabel)}\n\n$selectedText\n\n$userPrompt"
        assertEquals("[Task: Fix Grammar]\n\nHe go to school.\n\nMake it past tense.", formatted)
    }

    @Test
    fun inMemoryRepositoryCreatesIncrementingIds() {
        val repo = InMemorySessionRepository()
        val a = repo.create("textedit:proofread", "A", now = 1)
        val b = repo.create("snip:describe", "B", now = 2)
        assertEquals(listOf(1L, 2L), listOf(a.id, b.id))
        assertEquals(listOf(b.id, a.id), repo.all().map { it.id }) // newest first
        repo.delete(a.id)
        assertNull(repo.get(a.id))
    }

    @Test
    fun messagesConvertAndFileRepositoryRoundTrips() {
        val file = Files.createTempDirectory("aipb-sessions").toFile().resolve("sessions.json")
        val repo = FileSessionRepository(file)
        val session = repo.create("textedit:explain", "Explain", profileOverride = "Fast", now = 10)
            .withMessage(Role.USER, "hello", 11)
            .withMessage(Role.ASSISTANT, "hi there", 12)
        repo.save(session)

        val loaded = FileSessionRepository(file).get(session.id)!!
        assertEquals("Fast", loaded.profileOverride)
        assertEquals(listOf(Role.USER, Role.ASSISTANT), loaded.toChatMessages().map { it.role })
        assertEquals("hi there", loaded.toChatMessages().last().text)
        assertEquals(12L, loaded.updatedAt)
    }

    @Test
    fun theContextAChatNeedsToBeContinuedSurvivesTheFileAndSurvivesLaterSaves() {
        val file = Files.createTempDirectory("aipb-sessions").toFile().resolve("sessions.json")
        val repo = FileSessionRepository(file)
        val context = ChatContext(firstUserText = "[Task: Explain]\n\nthe selected words\n\nwhat is this?", selectedText = "the selected words")
        val session = repo.create("textedit:chat", "the selected words", now = 1)
            .copy(context = context)
            .withMessage(Role.USER, "what is this?", 2)
            .withMessage(Role.ASSISTANT, "A phrase.", 3)
        repo.save(session)

        val loaded = FileSessionRepository(file).get(session.id)!!
        assertEquals(context, loaded.context)

        // a later turn is written from the in-memory copy, which still carries it
        repo.save(loaded.withMessage(Role.USER, "more?", 4))
        assertEquals(context, FileSessionRepository(file).get(session.id)!!.context)
    }

    @Test
    fun aSessionSavedBeforeContextExistedStillLoadsAndHasNone() {
        val file = Files.createTempDirectory("aipb-sessions").toFile().resolve("sessions.json")
        // exactly the shape the previous version wrote: no "context" key
        file.writeText(
            """{"nextId":6,"sessions":[{"id":5,"origin":"textedit:chat","title":"Old","profileOverride":"Fast",""" +
                """"messages":[{"role":"user","text":"hi"},{"role":"assistant","text":"hello"}],"createdAt":1,"updatedAt":2}]}""",
        )

        val loaded = FileSessionRepository(file).get(5)!!

        assertNull(loaded.context)
        assertEquals("Fast", loaded.profileOverride)
        assertEquals(listOf("hi", "hello"), loaded.messages.map { it.text })
    }

    @Test
    fun aSessionKnowsWhichToolStartedIt() {
        fun origin(value: String) = ChatSession(1, value, "t", createdAt = 0, updatedAt = 0).tool
        assertEquals(com.aipromptbridge.core.tool.ToolId.TEXT_EDIT, origin("textedit:chat"))
        assertEquals(com.aipromptbridge.core.tool.ToolId.SNIP, origin("snip:describe"))
        assertNull(origin("audio:transcribe"))
        assertNull(origin("snipper:x")) // the prefix is the whole word up to the colon, not any start
    }

    @Test
    fun aTranscriptNamesEachSpeakerAndKeepsMultiLineMessagesIntact() {
        val text = ChatTranscript.format(
            listOf(StoredMessage("user", "line one\nline two"), StoredMessage("assistant", "- a\n- b")),
        )
        assertEquals("You:\nline one\nline two\n\nAssistant:\n- a\n- b", text)
        assertEquals("", ChatTranscript.format(emptyList()))
        assertEquals("Moi:\nbonjour", ChatTranscript.format(listOf(StoredMessage("user", "bonjour")), userLabel = "Moi"))
        assertTrue(ChatTranscript.format(listOf(StoredMessage("system", "rules"))).startsWith("System:"))
    }
}
