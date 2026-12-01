package com.aipromptbridge.core.profile

import com.aipromptbridge.core.settings.AppSettings
import com.aipromptbridge.core.storage.CoreJson
import com.aipromptbridge.core.storage.FileProfileRepository
import com.aipromptbridge.core.storage.FileSettingsRepository
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The two switches that control streaming, and how profiles saved before streaming existed are read. */
class StreamingSettingsTest {
    private fun tempFile(name: String, content: String? = null): File =
        File(Files.createTempDirectory("aipb-stream").toFile(), name).also { if (content != null) it.writeText(content) }

    // A profiles.json as every earlier version wrote it: the reserved key, always false.
    private val legacyProfiles = """
        {"active":"Work","profiles":[
          {"name":"Work","provider":"openai","model":"m","baseUrl":"","apiKeyPool":"","temperature":null,"maxOutputTokens":null,
           "requestTimeoutSeconds":60,"streaming":false,"thinking":false}]}
    """.trimIndent()

    @Test
    fun streamingIsOnByDefault() {
        assertTrue(ConnectionProfile("n", "openai", "m").streaming)
        assertTrue(ConnectionProfile.FALLBACK.streaming)
        assertTrue(AppSettings().streamingEnabled)
    }

    @Test
    fun profilesSavedByEarlierVersionsComeUpWithStreamingOn() {
        // The old key only ever held the reserved default (false). It says nothing about what the user wants.
        val repo = FileProfileRepository(tempFile("profiles.json", legacyProfiles))

        assertTrue(repo.profiles().single().streaming)
        assertEquals("Work", repo.activeProfileName())
    }

    @Test
    fun aChoiceMadeNowIsKeptAcrossRestarts() {
        val file = tempFile("profiles.json", legacyProfiles)
        val first = FileProfileRepository(file)
        first.save(first.profiles().map { it.copy(streaming = false) }, "Work")

        val afterRestart = FileProfileRepository(file)

        assertFalse(afterRestart.profiles().single().streaming)
        val text = file.readText()
        assertTrue("\"stream\": false" in text, text)
        assertFalse("\"streaming\"" in text, "the reserved key is not written any more")
    }

    @Test
    fun theOldKeyIsNotReadEvenWhenBothAreThere() {
        val both = CoreJson.json.decodeFromString(
            ProfilesFile.serializer(),
            """{"profiles":[{"name":"n","provider":"openai","model":"m","streaming":false,"stream":true}]}""",
        )
        assertTrue(both.profiles.single().streaming)
    }

    @Test
    fun anOlderBuildCanStillReadWhatThisOneWrites() {
        // Unknown keys are ignored, so the new key is invisible to it (and its streaming flag was never used anyway).
        val json = CoreJson.json.encodeToString(ProfilesFile.serializer(), ProfilesFile("n", listOf(ConnectionProfile("n", "openai", "m"))))
        assertTrue("\"stream\": true" in json)
    }

    @Test
    fun settingsFilesWithoutTheSwitchComeUpWithStreamingOn() {
        val repo = FileSettingsRepository(tempFile("settings.json", """{"themeMode":"dark","historyEnabled":false}"""))

        val loaded = repo.load()

        assertTrue(loaded.streamingEnabled)
        assertFalse(loaded.historyEnabled)
    }

    @Test
    fun theGlobalSwitchIsStored() {
        val file = tempFile("settings.json")
        FileSettingsRepository(file).save(AppSettings(streamingEnabled = false))

        assertFalse(FileSettingsRepository(file).load().streamingEnabled)
    }
}
