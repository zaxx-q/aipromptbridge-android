package com.aipromptbridge.core.profile

import com.aipromptbridge.core.engine.AiEngine
import com.aipromptbridge.core.keys.InMemoryKeyRepository
import com.aipromptbridge.core.keys.KeyEntry
import com.aipromptbridge.core.keys.KeyPoolRegistry
import com.aipromptbridge.core.prompt.InMemoryPromptsRepository
import com.aipromptbridge.core.prompt.PromptCatalog
import com.aipromptbridge.core.prompt.PromptInput
import com.aipromptbridge.core.prompt.PromptRequest
import com.aipromptbridge.core.provider.FakeTransport
import com.aipromptbridge.core.provider.GenerateResult
import com.aipromptbridge.core.provider.ok
import com.aipromptbridge.core.tool.ToolId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class ProfilePickerTest {
    private val fast = ConnectionProfile("Fast", "google", "gemini-flash", temperature = 0.7, maxOutputTokens = 2048)
    private val gpt = ConnectionProfile("GPT", "openai", "gpt-test")
    private val odd = ConnectionProfile("Odd", "no-such-provider", "m")
    private val all = listOf(fast, gpt)

    @Test
    fun defaultIsOfferedFirstAndNamesTheActiveProfile() {
        val choices = ProfilePicker.choices(all, active = fast)

        assertEquals(listOf(null, "Fast", "GPT"), choices.map { it.name })
        assertEquals("Default", choices[0].title)
        assertEquals("Active profile: Fast · gemini-flash", choices[0].detail)
    }

    @Test
    fun theDetailLineCarriesProviderModelAndParameters() {
        assertEquals("Google Gemini · gemini-flash · temperature 0.7 · max 2048 tokens", ProfilePicker.detail(fast))
        assertEquals("OpenAI · gpt-test", ProfilePicker.detail(gpt))
    }

    @Test
    fun anUnknownProviderIsShownByItsId() {
        assertEquals("no-such-provider · m", ProfilePicker.detail(odd))
    }

    @Test
    fun withoutAnOverrideTheChipShowsTheActiveProfile() {
        val state = ProfilePicker.state(all, active = fast, override = null)

        assertEquals("Fast · gemini-flash", state.label)
        assertNull(state.selected)
    }

    @Test
    fun anOverrideChangesTheChipAndIsMarkedSelected() {
        val state = ProfilePicker.state(all, active = fast, override = "GPT")

        assertEquals("GPT · gpt-test", state.label)
        assertEquals("GPT", state.selected)
    }

    @Test
    fun anOverrideForADeletedOrBlankProfileIsDroppedAndTheChipFallsBackToActive() {
        for (stale in listOf("Deleted", "", "  ")) {
            val state = ProfilePicker.state(all, active = fast, override = stale)
            assertNull(state.selected, "'$stale'")
            assertEquals("Fast · gemini-flash", state.label, "'$stale'")
        }
        assertNull(ProfilePicker.validOverride(null, all))
    }

    @Test
    fun theChipIsOnlyAControlWhenThereIsSomethingToChooseBetween() {
        assertFalse(ProfilePicker.state(emptyList(), ConnectionProfile.FALLBACK, null).canChoose)
        assertFalse(ProfilePicker.state(listOf(fast), fast, null).canChoose)
        assertTrue(ProfilePicker.state(all, fast, null).canChoose)
    }

    @Test
    fun withNothingConfiguredTheMenuStillExplainsWhatDefaultMeans() {
        val state = ProfilePicker.state(emptyList(), ConnectionProfile.FALLBACK, null)

        assertEquals(listOf(null), state.choices.map { it.name })
        assertEquals("Default · gemini-3.5-flash", state.label)
    }

    /** The point of the picker: what it selects is what the engine uses, ahead of the action's profile and the active one. */
    @Test
    fun theSelectedOverrideBeatsTheActionProfileAndTheActiveProfileInARealRequest() = runTest {
        val transport = FakeTransport(ok("""{"choices":[{"message":{"content":"done"}}]}"""))
        val repo = InMemoryProfileRepository(all, active = "Fast")
        val catalog = PromptCatalog(InMemoryPromptsRepository())
        val engine = AiEngine(repo, KeyPoolRegistry(InMemoryKeyRepository(mapOf("openai" to listOf(KeyEntry("k", "sk-1"))))), catalog, transport)
        val action = catalog.tool(ToolId.TEXT_EDIT).actions.getValue("proofread").copy(connectionProfile = "Fast")

        val picked = ProfilePicker.state(engine.listProfiles(), engine.resolveProfile(), override = "GPT").selected
        val outcome = engine.runAction(ToolId.TEXT_EDIT, PromptRequest(action, PromptInput.Text("x")), sessionProfile = picked)

        assertIs<GenerateResult.Success>(outcome.result)
        assertEquals("GPT", outcome.profile.name)
        assertTrue(transport.requests.single().url.endsWith("/chat/completions"))
    }

    @Test
    fun pickingDefaultAgainGoesBackToTheNormalResolution() = runTest {
        val transport = FakeTransport(ok("""{"candidates":[{"content":{"parts":[{"text":"ok"}]}}]}"""))
        val repo = InMemoryProfileRepository(all, active = "Fast")
        val catalog = PromptCatalog(InMemoryPromptsRepository())
        val engine = AiEngine(repo, KeyPoolRegistry(InMemoryKeyRepository(mapOf("google" to listOf(KeyEntry("k", "g-1"))))), catalog, transport)
        val action = catalog.tool(ToolId.TEXT_EDIT).actions.getValue("proofread")

        val picked = ProfilePicker.state(engine.listProfiles(), engine.resolveProfile(), override = null).selected
        val outcome = engine.runAction(ToolId.TEXT_EDIT, PromptRequest(action, PromptInput.Text("x")), sessionProfile = picked)

        assertEquals("Fast", outcome.profile.name)
    }
}
