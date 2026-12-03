package com.aipromptbridge.feature.history

import com.aipromptbridge.core.session.ChatSession
import com.aipromptbridge.core.session.StoredMessage
import com.aipromptbridge.feature.textedit.MainDispatcherRule
import com.aipromptbridge.feature.textedit.Rig
import com.aipromptbridge.feature.textedit.waitFor
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Loading the saved chat behind "Continue chat", and the profile chip of the sheet it opens. */
class ChatResumeViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private fun savedChat(rig: Rig, profile: String?): ChatSession =
        rig.sessions.create(
            origin = "textedit:chat",
            title = "the words",
            profileOverride = profile,
            now = 1,
            messages = listOf(StoredMessage("user", "q"), StoredMessage("assistant", "a")),
        )

    private fun viewModel(rig: Rig, id: Long) = ChatResumeViewModel(rig.sessions, rig.engine, id, io = Dispatchers.Unconfined)

    @Test
    fun aSavedChatIsLoadedAndTheChipStartsOnTheProfileItWasSavedWith() {
        val rig = Rig(withSecondProfile = true)
        val saved = savedChat(rig, profile = "Q")

        val vm = viewModel(rig, saved.id)

        val ready = waitFor("the chat to load") { vm.state.value as? ChatResumeState.Ready }
        assertEquals(saved, ready.session)
        assertEquals("Q", vm.profilePicker.value.selected)
        assertTrue("the chip names the saved profile's model", vm.profilePicker.value.label.contains("q-model"))
        assertTrue("there are two profiles to choose between", vm.profilePicker.value.canChoose)
    }

    @Test
    fun aChatSavedWithoutAProfileStartsOnDefault() {
        val rig = Rig(withSecondProfile = true)
        val vm = viewModel(rig, savedChat(rig, profile = null).id)

        waitFor("the chat to load") { vm.state.value as? ChatResumeState.Ready }

        assertNull(vm.profilePicker.value.selected)
        assertEquals("the chip shows the active profile", "P · m", vm.profilePicker.value.label)
    }

    @Test
    fun aProfileThatHasBeenDeletedSinceIsNotKeptSelected() {
        val rig = Rig(withSecondProfile = true)
        val vm = viewModel(rig, savedChat(rig, profile = "Deleted").id)

        waitFor("the chat to load") { vm.state.value as? ChatResumeState.Ready }

        assertNull("an unknown profile falls back to Default", vm.profilePicker.value.selected)
    }

    @Test
    fun choosingAProfileInTheSheetChangesTheChipAndDefaultGoesBack() {
        val rig = Rig(withSecondProfile = true)
        val vm = viewModel(rig, savedChat(rig, profile = null).id)
        waitFor("the chat to load") { vm.state.value as? ChatResumeState.Ready }

        vm.selectProfile("Q")
        assertEquals("Q", vm.profilePicker.value.selected)
        vm.selectProfile(null)
        assertNull(vm.profilePicker.value.selected)
    }

    @Test
    fun aChatThatNoLongerExistsIsReportedAsGoneNotLoadedForever() {
        val rig = Rig()

        val vm = viewModel(rig, 99)

        waitFor("Gone") { vm.state.value.takeIf { it is ChatResumeState.Gone } }
    }
}
