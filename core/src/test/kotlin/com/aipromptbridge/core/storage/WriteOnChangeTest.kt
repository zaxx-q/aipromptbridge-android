package com.aipromptbridge.core.storage

import com.aipromptbridge.core.history.HistoryPolicy
import com.aipromptbridge.core.history.draft
import com.aipromptbridge.core.keys.KeyEntry
import com.aipromptbridge.core.profile.ConnectionProfile
import com.aipromptbridge.core.prompt.DefaultPrompts
import com.aipromptbridge.core.prompt.InMemoryPromptsRepository
import com.aipromptbridge.core.prompt.PromptCatalog
import com.aipromptbridge.core.prompt.PromptsConfig
import com.aipromptbridge.core.prompt.PromptsRepository
import com.aipromptbridge.core.session.ChatSeed
import com.aipromptbridge.core.tool.ToolId
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Counts how often the catalog touches its repository, so "no wasted disk writes" is a test and not a hope. */
private class CountingPromptsRepository(
    private val delegate: PromptsRepository = InMemoryPromptsRepository(),
    var failSaves: Boolean = false,
) : PromptsRepository {
    var loads = 0
        private set
    var saves = 0
        private set

    override fun load(): PromptsConfig? {
        loads++
        return delegate.load()
    }

    override fun save(config: PromptsConfig) {
        saves++
        if (failSaves) throw IOException("disk full")
        delegate.save(config)
    }
}

class PromptCatalogWriteTest {
    private val defaults = DefaultPrompts.build()

    @Test
    fun firstRunWritesTheMergedConfigExactlyOnce() {
        val repo = CountingPromptsRepository()
        val catalog = PromptCatalog(repo, defaults)

        catalog.config()
        catalog.config()
        catalog.tool(ToolId.SNIP)

        assertEquals(1, repo.loads)
        assertEquals(1, repo.saves)
    }

    @Test
    fun coldStartOverAnUpToDateFileWritesNothing() {
        val repo = CountingPromptsRepository()
        PromptCatalog(repo, defaults).config() // first run, writes once
        val savesAfterFirstRun = repo.saves

        // Three more cold starts (new catalog objects = new processes), same defaults.
        repeat(3) { PromptCatalog(repo, defaults).config() }

        assertEquals(savesAfterFirstRun, repo.saves, "a normal cold start must not rewrite prompts.json")
    }

    @Test
    fun anAppUpdateThatChangesDefaultsWritesOnceAndThenSettles() {
        val repo = CountingPromptsRepository()
        PromptCatalog(repo, defaults).config()
        val before = repo.saves

        val textEdit = defaults.tool(ToolId.TEXT_EDIT)
        val proofread = textEdit.actions.getValue("proofread")
        val updatedDefaults = defaults.copy(
            tools = defaults.tools + (ToolId.TEXT_EDIT.key to textEdit.copy(
                actions = textEdit.actions + ("proofread" to proofread.copy(task = proofread.task + " (v2)")),
            )),
        )

        val updated = PromptCatalog(repo, updatedDefaults)
        assertTrue(updated.tool(ToolId.TEXT_EDIT).actions.getValue("proofread").task.endsWith("(v2)"))
        assertEquals(before + 1, repo.saves)

        PromptCatalog(repo, updatedDefaults).config()
        assertEquals(before + 1, repo.saves, "the next start sees the new defaults on disk and writes nothing")
    }

    @Test
    fun userEditsAreWrittenOnceAndSurviveTheNextColdStartWithoutAWrite() {
        val repo = CountingPromptsRepository()
        val catalog = PromptCatalog(repo, defaults)
        catalog.config()
        val before = repo.saves

        catalog.updateTool(ToolId.TEXT_EDIT) { tool ->
            val action = tool.actions.getValue("proofread")
            tool.copy(actions = tool.actions + ("proofread" to action.copy(task = "my own task", isDefault = false)))
        }
        assertEquals(before + 1, repo.saves)

        val restarted = PromptCatalog(repo, defaults)
        assertEquals("my own task", restarted.tool(ToolId.TEXT_EDIT).actions.getValue("proofread").task)
        assertEquals(before + 1, repo.saves)
    }

    @Test
    fun savingTheSameContentAgainWritesNothing() {
        val repo = CountingPromptsRepository()
        val catalog = PromptCatalog(repo, defaults)
        val current = catalog.config()
        val before = repo.saves

        catalog.update(current)
        catalog.updateTool(ToolId.SNIP) { it }
        catalog.updateModifiers { it }
        catalog.resetToDefaults() // still equal to the defaults, so nothing to write

        assertEquals(before, repo.saves)
    }

    @Test
    fun aDiskErrorAtStartupDoesNotCrashAndTheNextEditStillTriesToSave() {
        val repo = CountingPromptsRepository(failSaves = true)
        val catalog = PromptCatalog(repo, defaults)

        assertTrue(catalog.tool(ToolId.TEXT_EDIT).actions.isNotEmpty(), "keeps working from memory")
        val failedAttempts = repo.saves

        repo.failSaves = false
        catalog.updateModifiers { it } // identical content, but the disk never got it: must still be written
        assertEquals(failedAttempts + 1, repo.saves)
    }

    @Test
    fun aFailedEditLeavesTheInMemoryConfigOnTheLastSavedState() {
        val repo = CountingPromptsRepository()
        val catalog = PromptCatalog(repo, defaults)
        val original = catalog.config()
        repo.failSaves = true

        assertFailsWith<IOException> { catalog.updateModifiers { emptyList() } }

        assertEquals(original, catalog.config())
    }
}

class FileWriteOnChangeTest {
    private fun tempDir(): File = Files.createTempDirectory("aipb-wo").toFile().also { it.deleteOnExit() }

    /** Pins the modification time far in the past: any rewrite of the file (tmp + rename) would change it. */
    private fun File.pinMtime(): Long = 1_000_000_000L.also { assertTrue(setLastModified(it)) }

    private fun File.untouched(pinned: Long) = assertEquals(pinned, lastModified(), "$name was rewritten")

    private class XorCipher : SecretCipher {
        override fun encrypt(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
        override fun decrypt(encrypted: ByteArray) = encrypt(encrypted)
    }

    @Test
    fun realPromptsFileIsNotRewrittenByASecondColdStart() {
        val file = File(tempDir(), "prompts.json")
        PromptCatalog(FilePromptsRepository(file)).config()
        assertTrue(file.exists())
        val pinned = file.pinMtime()

        PromptCatalog(FilePromptsRepository(file)).config()

        file.untouched(pinned)
    }

    @Test
    fun savingIdenticalProfilesDoesNotRewriteTheFile() {
        val file = File(tempDir(), "profiles.json")
        val repo = FileProfileRepository(file)
        val profiles = listOf(ConnectionProfile("Fast", "google", "flash"))
        repo.save(profiles, "Fast")
        val pinned = file.pinMtime()

        repo.save(profiles, "Fast")
        FileProfileRepository(file).save(profiles, "Fast") // also from a fresh instance

        file.untouched(pinned)
    }

    @Test
    fun profilesAreParsedOncePerProcess() {
        val file = File(tempDir(), "profiles.json")
        FileProfileRepository(file).save(listOf(ConnectionProfile("Fast", "google", "flash")), "Fast")
        val repo = FileProfileRepository(file)

        assertEquals("Fast", repo.activeProfileName())
        file.writeText("not json at all") // would be quarantined if a second read happened

        assertEquals(listOf("Fast"), repo.profiles().map { it.name })
        assertFalse(File(file.parentFile, "profiles.json.corrupt").exists())
    }

    @Test
    fun aCorruptFileIsMovedAsideInsteadOfBeingOverwrittenSilently() {
        val file = File(tempDir(), "prompts.json").apply { writeText("{ precious user edits, sadly not json") }

        val catalog = PromptCatalog(FilePromptsRepository(file))
        assertTrue(catalog.tool(ToolId.TEXT_EDIT).actions.isNotEmpty())

        val aside = File(file.parentFile, "prompts.json.corrupt")
        assertTrue(aside.exists())
        assertEquals("{ precious user edits, sadly not json", aside.readText())
        assertNotNull(FilePromptsRepository(file).load(), "a fresh, valid file was written")
    }

    @Test
    fun noOpSessionOperationsDoNotRewriteTheFile() {
        val file = File(tempDir(), "sessions.json")
        val repo = FileSessionRepository(file)
        val session = repo.create("textedit:chat", "Chat")
        val pinned = file.pinMtime()

        repo.save(session)          // identical copy
        repo.delete(9_999)          // unknown id
        file.untouched(pinned)

        repo.deleteAll()
        val emptyPinned = file.pinMtime()
        repo.deleteAll()            // already empty
        file.untouched(emptyPinned)
    }

    @Test
    fun aSeededSessionIsCreatedWithItsMessagesInOneStep() {
        val repo = FileSessionRepository(File(tempDir(), "sessions.json"))
        val seed = ChatSeed.forAction("Describe", "What is this?", "A cat.")

        val session = repo.create("snip:describe", "What is this?", messages = seed.toStoredMessages())

        assertEquals(listOf("user" to "What is this?", "assistant" to "A cat."), session.messages.map { it.role to it.text })
        assertEquals(session, repo.get(session.id))
    }

    @Test
    fun noOpHistoryOperationsDoNotRewriteTheFile() {
        val file = File(tempDir(), "history.json")
        val repo = FileHistoryRepository(file)
        val record = repo.add(draft(), createdAt = 1, policy = HistoryPolicy())
        val pinned = file.pinMtime()

        repo.deleteRecord(record.id + 100)   // unknown id
        repo.setFavorite("record:${record.id + 100}", false) // not a favourite
        file.untouched(pinned)

        repo.clear()
        val emptyPinned = file.pinMtime()
        repo.clear()                          // already empty
        file.untouched(emptyPinned)
    }

    @Test
    fun savingTheSameKeysDoesNotReEncryptOrRewrite() {
        val file = File(tempDir(), "keys.enc")
        val repo = EncryptedFileKeyRepository(file, XorCipher())
        val keys = listOf(KeyEntry("Key 1", "secret-1"))
        repo.saveKeys("google", keys)
        val pinned = file.pinMtime()

        repo.saveKeys("google", keys)
        repo.saveKeys("openai", emptyList()) // a pool that has no keys and still has none

        file.untouched(pinned)
        repo.saveKeys("google", keys + KeyEntry("Key 2", "secret-2")) // a real change still writes
        assertTrue(file.lastModified() != pinned)
    }
}
