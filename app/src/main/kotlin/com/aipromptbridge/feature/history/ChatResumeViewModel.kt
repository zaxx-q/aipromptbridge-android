package com.aipromptbridge.feature.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.aipromptbridge.AppContainer
import com.aipromptbridge.core.engine.AiEngine
import com.aipromptbridge.core.profile.ConnectionProfile
import com.aipromptbridge.core.profile.ProfilePicker
import com.aipromptbridge.core.profile.ProfilePickerState
import com.aipromptbridge.core.session.ChatSession
import com.aipromptbridge.core.session.SessionRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** What the "Continue chat" sheet has to show. */
sealed interface ChatResumeState {
    /** Reading the saved chat. The window is transparent, so nothing is drawn yet. */
    data object Loading : ChatResumeState

    data class Ready(val session: ChatSession) : ChatResumeState

    /** The chat was deleted after the person opened its History entry: there is nothing to continue. */
    data object Gone : ChatResumeState
}

/**
 * Loads the saved chat that [ChatResumeActivity] shows, off the main thread, and owns the sheet's profile chip. It is a
 * separate ViewModel from the chat's own ([com.aipromptbridge.feature.textedit.ChatViewModel]) because that one is built FROM
 * the loaded session, and both survive a rotation: the chat is read once, not again on every new window.
 *
 * The chip works as in the other sheets: a choice for THIS popup, handed to the chat. It starts on the profile the chat was
 * saved with, or on "Default" when that profile has since been deleted.
 */
class ChatResumeViewModel(
    private val sessions: SessionRepository,
    private val engine: AiEngine,
    private val sessionId: Long,
    io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val _state = MutableStateFlow<ChatResumeState>(ChatResumeState.Loading)
    val state: StateFlow<ChatResumeState> = _state.asStateFlow()

    private val _profiles = MutableStateFlow<Pair<List<ConnectionProfile>, ConnectionProfile>?>(null)
    private val _override = MutableStateFlow<String?>(null)

    val profilePicker: StateFlow<ProfilePickerState> =
        combine(_profiles, _override) { loaded, override ->
            loaded?.let { (all, active) -> ProfilePicker.state(all, active, override) } ?: ProfilePickerState()
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ProfilePickerState())

    /** [name] = null means "Default" again. */
    fun selectProfile(name: String?) {
        _override.value = name
    }

    init {
        viewModelScope.launch(io) {
            val session = sessions.get(sessionId)
            if (session == null) {
                _state.value = ChatResumeState.Gone
                return@launch
            }
            // The picker first, then Ready: the sheet's first frame already shows the right profile.
            _profiles.value = engine.listProfiles() to engine.resolveProfile()
            _override.value = session.profileOverride
            _state.value = ChatResumeState.Ready(session)
        }
    }
}

class ChatResumeViewModelFactory(
    private val container: AppContainer,
    private val sessionId: Long,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        ChatResumeViewModel(container.sessions, container.engine, sessionId) as T
}
