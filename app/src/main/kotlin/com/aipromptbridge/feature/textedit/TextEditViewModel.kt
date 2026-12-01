package com.aipromptbridge.feature.textedit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.aipromptbridge.AppContainer
import com.aipromptbridge.core.diff.DiffSegment
import com.aipromptbridge.core.diff.WordDiff
import com.aipromptbridge.core.engine.AiEngine
import com.aipromptbridge.core.history.HistoryRecorder
import com.aipromptbridge.core.profile.ConnectionProfile
import com.aipromptbridge.core.profile.ProfilePicker
import com.aipromptbridge.core.profile.ProfilePickerState
import com.aipromptbridge.core.prompt.PromptAction
import com.aipromptbridge.core.prompt.PromptCatalog
import com.aipromptbridge.core.prompt.PromptComposer
import com.aipromptbridge.core.prompt.PromptInput
import com.aipromptbridge.core.prompt.PromptModifier
import com.aipromptbridge.core.prompt.PromptRequest
import com.aipromptbridge.core.prompt.ResultDestination
import com.aipromptbridge.core.provider.FailureKind
import com.aipromptbridge.core.provider.FailureMessages
import com.aipromptbridge.core.provider.GenerateResult
import com.aipromptbridge.core.tool.ToolId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * What the sheet is showing. A small state machine:
 *
 *     Idle -> Loading -> [Streaming ->] Result | Incomplete | Error      (any of them -> Loading again)
 *
 * [Streaming] only happens when the request streams (see AiEngine); a request that does not stream goes straight from
 * Loading to its end state, exactly as before.
 */
sealed interface EditUiState {
    data object Idle : EditUiState
    data class Loading(val actionId: String, val actionLabel: String) : EditUiState

    /** The answer so far, while it is being written. Plain text: no diff until the answer is complete. */
    data class Streaming(val actionId: String, val actionLabel: String, val text: String) : EditUiState

    /**
     * The answer broke off after text had been shown: Stop was pressed ([failure] = null) or the connection failed
     * ([failure] = what went wrong). The text is kept so it can be read and copied, but it is NOT offered as a replacement:
     * swapping a selection for half an answer is not what anyone wants.
     */
    data class Incomplete(val actionId: String, val actionLabel: String, val text: String, val failure: String?) : EditUiState

    /** [diff] is non-null only when the result may REPLACE the selection (edit actions). */
    data class Result(
        val actionId: String,
        val actionLabel: String,
        val text: String,
        val diff: List<DiffSegment>?,
    ) : EditUiState

    /** [message] says what to do; [detail] is the provider's own text, for anyone who needs it. */
    data class Error(val message: String, val missingApiKey: Boolean, val detail: String? = null) : EditUiState
}

class TextEditViewModel(
    private val engine: AiEngine,
    private val catalog: PromptCatalog,
    private val history: HistoryRecorder,
    val selectedText: String,
    val isReadOnly: Boolean,
) : ViewModel() {

    private val _state = MutableStateFlow<EditUiState>(EditUiState.Idle)
    val state: StateFlow<EditUiState> = _state.asStateFlow()

    private val _bar = MutableStateFlow<List<PromptAction>>(emptyList())
    /** One-tap actions in user-defined order (PromptCatalog barOrder). */
    val bar: StateFlow<List<PromptAction>> = _bar.asStateFlow()

    private val _modifiers = MutableStateFlow<List<PromptModifier>>(emptyList())
    /** Toggleable instructions (Shorter, Formal, ...). Shared by all tools, so they come from the global config. */
    val modifiers: StateFlow<List<PromptModifier>> = _modifiers.asStateFlow()

    private val _activeModifiers = MutableStateFlow<Set<String>>(emptySet())
    /**
     * Keys of the modifiers that are switched on. Like the original popup they apply to the NEXT run (and every run
     * after it, including the free-text instruction) and are forgotten when the sheet closes.
     */
    val activeModifiers: StateFlow<Set<String>> = _activeModifiers.asStateFlow()

    /** The saved profiles and the active one, loaded once off the main thread; null until then. */
    private val _profiles = MutableStateFlow<Pair<List<ConnectionProfile>, ConnectionProfile>?>(null)
    private val _profileOverride = MutableStateFlow<String?>(null)

    /**
     * The profile chip and its menu. The override is for THIS popup only (like the original app's dropdown): it beats the
     * action's profile and the active profile for every request from this sheet, including the chat, and is forgotten when
     * the sheet closes. Pure logic in [ProfilePicker]; nothing here touches the disk after start-up.
     */
    val profilePicker: StateFlow<ProfilePickerState> =
        combine(_profiles, _profileOverride) { loaded, override ->
            loaded?.let { (all, active) -> ProfilePicker.state(all, active, override) } ?: ProfilePickerState()
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ProfilePickerState())

    /** The chosen profile name, or null for "Default". Already checked against the saved profiles. */
    val profileOverride: String? get() = profilePicker.value.selected

    /** [name] = null means "Default" again. */
    fun selectProfile(name: String?) {
        _profileOverride.value = name
    }

    private val _autoReplace = MutableSharedFlow<String>(extraBufferCapacity = 1)
    /** Emits result text when an action with autoApply finishes (the activity then replaces + closes). */
    val autoReplace: SharedFlow<String> = _autoReplace.asSharedFlow()

    private var job: Job? = null
    private var lastRequest: Pair<PromptAction, String?>? = null
    @Volatile private var customAction: PromptAction? = null

    init {
        // Disk access (first prompt load merges + saves JSON) must not happen on the main thread.
        viewModelScope.launch(Dispatchers.IO) {
            val tool = catalog.tool(ToolId.TEXT_EDIT)
            customAction = tool.actions[PromptComposer.CUSTOM_ID]
            _bar.value = tool.barActions()
            _modifiers.value = catalog.config().modifiers
            _profiles.value = engine.listProfiles() to engine.resolveProfile()
        }
    }

    fun run(action: PromptAction, custom: String? = null) {
        job?.cancel()
        lastRequest = action to custom
        _state.value = EditUiState.Loading(action.id, action.label)
        job = viewModelScope.launch {
            val outcome = engine.runAction(
                ToolId.TEXT_EDIT,
                PromptRequest(
                    action,
                    PromptInput.Text(selectedText),
                    customInstruction = custom,
                    activeModifierKeys = _activeModifiers.value,
                ),
                sessionProfile = profileOverride,
                // Called on the main thread, at most ~20 times a second, and never after this job ends or is cancelled.
                onPartial = { partial -> _state.value = EditUiState.Streaming(action.id, action.label, partial) },
            )
            _state.value = when (val result = outcome.result) {
                is GenerateResult.Success -> {
                    val text = result.content.trim()
                    history.recordTextEdit(action.id, action.label, custom, selectedText, text)
                    val mayReplace = outcome.destination == ResultDestination.REPLACE
                    if (mayReplace && action.autoApply && !isReadOnly) _autoReplace.tryEmit(text)
                    EditUiState.Result(
                        actionId = action.id,
                        actionLabel = action.label,
                        text = text,
                        diff = if (mayReplace) WordDiff.diff(selectedText, text) else null,
                    )
                }

                is GenerateResult.Failure -> {
                    val said = FailureMessages.describe(result)
                    if (result.partialText.isNotBlank()) {
                        EditUiState.Incomplete(action.id, action.label, result.partialText, failure = said.message)
                    } else {
                        EditUiState.Error(said.message, missingApiKey = result.kind == FailureKind.NO_API_KEY, detail = said.detail)
                    }
                }
            }
        }
    }

    /** Switches one modifier on/off. Call from the main thread (it is a read-modify-write on a StateFlow). */
    fun toggleModifier(key: String) {
        val current = _activeModifiers.value
        _activeModifiers.value = if (key in current) current - key else current + key
    }

    /** The free-text instruction field ("Or tell it what to change…") uses the special _custom action. */
    fun runCustom(instruction: String) {
        val action = customAction ?: return
        run(action, instruction)
    }

    fun retry() {
        lastRequest?.let { (action, custom) -> run(action, custom) }
    }

    /**
     * Cancels the in-flight request (closes the HTTP connection too). Text that was already on screen stays, as
     * [EditUiState.Incomplete]; with nothing shown yet the sheet returns to idle.
     */
    fun stop() {
        val shown = _state.value as? EditUiState.Streaming
        job?.cancel()
        _state.value = if (shown != null && shown.text.isNotBlank()) {
            EditUiState.Incomplete(shown.actionId, shown.actionLabel, shown.text.trim(), failure = null)
        } else {
            EditUiState.Idle
        }
    }
}

class TextEditViewModelFactory(
    private val container: AppContainer,
    private val selectedText: String,
    private val isReadOnly: Boolean,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        TextEditViewModel(container.engine, container.promptCatalog, container.historyRecorder, selectedText, isReadOnly) as T
}
