package com.aipromptbridge.feature.snip

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.aipromptbridge.AppContainer
import com.aipromptbridge.core.engine.AiEngine
import com.aipromptbridge.core.history.HistoryRecorder
import com.aipromptbridge.core.profile.ConnectionProfile
import com.aipromptbridge.core.profile.ProfilePicker
import com.aipromptbridge.core.profile.ProfilePickerState
import com.aipromptbridge.core.prompt.PromptAction
import com.aipromptbridge.core.prompt.PromptCatalog
import com.aipromptbridge.core.prompt.PromptComposer
import com.aipromptbridge.core.prompt.PromptInput
import com.aipromptbridge.core.prompt.PromptRequest
import com.aipromptbridge.core.prompt.ResponseMode
import com.aipromptbridge.core.prompt.ResultDestination
import com.aipromptbridge.core.settings.toResponseMode
import com.aipromptbridge.core.provider.FailureKind
import com.aipromptbridge.core.provider.FailureMessages
import com.aipromptbridge.core.provider.GenerateResult
import com.aipromptbridge.core.snip.PixelRect
import com.aipromptbridge.core.tool.ToolId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Snip flow: Capturing -> Selecting (drag a region) -> Acting (action sheet). Failed can happen at any point. */
sealed interface SnipStage {
    data object Capturing : SnipStage
    data class Selecting(val screenshot: Bitmap) : SnipStage

    /**
     * [screenshot] stays for the backdrop and for Retake. [preview] is the selected region as it was prepared for upload
     * (shrunk when large), so the thumbnail shows what the model gets; it is the only copy of the region we keep.
     * When the selection is the whole screen and nothing was shrunk, [preview] may be the same object as [screenshot].
     */
    data class Acting(val screenshot: Bitmap, val preview: Bitmap, val payload: SnipPayload) : SnipStage
    data class Failed(val message: String) : SnipStage
}

/**
 * Idle -> Loading -> [Streaming ->] Done | Incomplete | Error. [Streaming] only happens when the request streams; the
 * COPY / SHARE response modes act on [Done] only, never on text that is still being written.
 */
sealed interface SnipResult {
    data object Idle : SnipResult
    data class Loading(val actionLabel: String) : SnipResult

    /** The answer so far, while it is being written. */
    data class Streaming(val actionLabel: String, val text: String) : SnipResult

    /**
     * The answer broke off after text had been shown: Stop was pressed ([failure] = null) or the request failed.
     * Kept for reading and copying; it is not copied, shared or recorded automatically, and it cannot be continued in chat.
     */
    data class Incomplete(val actionLabel: String, val text: String, val failure: String?) : SnipResult
    data class Done(
        val text: String,
        val destination: ResultDestination,
        /** Increases with every run. Identifies "this exchange", e.g. to key the chat that continues from it. */
        val runId: Int,
        val actionId: String,
        val actionLabel: String,
        /** What was asked: the custom instruction, or else the action's task. Becomes the first chat message. */
        val request: String,
    ) : SnipResult
    /** [message] says what to do; [detail] is the provider's own text, for anyone who needs it. */
    data class Error(val message: String, val missingApiKey: Boolean, val detail: String? = null) : SnipResult
}

/**
 * State of one Snip flow. Scoped to [SnipActivity], so it survives rotation and is dropped when the activity finishes.
 *
 * Memory: the full-screen frame (about 10 MB) is referenced only from [SnipStage] here (the capture bus hands it over and
 * forgets it, see [CaptureBus]). Nothing is static, so everything here becomes garbage with this ViewModel. There is
 * deliberately no `onCleared()` that recycles the bitmaps: a worker may still be encoding from the screenshot at that
 * moment, and recycling it under the worker would crash; the GC frees the pixels once the references are gone.
 */
class SnipViewModel(
    private val engine: AiEngine,
    private val catalog: PromptCatalog,
    private val history: HistoryRecorder,
    /** From Settings > Default response mode. */
    initialResponseMode: ResponseMode = ResponseMode.SHOW,
    /** Crop + shrink + encode. A parameter so tests can replace the Android-bound part. */
    private val encoder: (Bitmap, PixelRect) -> EncodedSnip = SnipImageEncoder::encode,
    /** Receives one line (sizes and byte counts only) per prepared payload. Null in release builds: nothing is logged. */
    private val payloadLog: ((String) -> Unit)? = null,
) : ViewModel() {

    private val _stage = MutableStateFlow<SnipStage>(SnipStage.Capturing)
    val stage: StateFlow<SnipStage> = _stage.asStateFlow()

    private val _result = MutableStateFlow<SnipResult>(SnipResult.Idle)
    val result: StateFlow<SnipResult> = _result.asStateFlow()

    private val _bar = MutableStateFlow<List<PromptAction>>(emptyList())
    val bar: StateFlow<List<PromptAction>> = _bar.asStateFlow()

    /** Where the result goes: SHOW (in the sheet), COPY (clipboard) or SHARE (system share sheet). */
    private val _responseMode = MutableStateFlow(initialResponseMode)
    val responseMode: StateFlow<ResponseMode> = _responseMode.asStateFlow()

    /** The saved profiles and the active one, loaded once off the main thread; null until then. */
    private val _profiles = MutableStateFlow<Pair<List<ConnectionProfile>, ConnectionProfile>?>(null)
    private val _profileOverride = MutableStateFlow<String?>(null)

    /**
     * The profile chip and its menu, the same picker as in the Text Edit sheet ([ProfilePicker] does the thinking). The
     * override is for THIS Snip only: it beats the action's profile and the active profile for every request from the sheet,
     * including the chat that continues a result, and is forgotten when the flow ends. Nothing here touches the disk after
     * start-up.
     */
    val profilePicker: StateFlow<ProfilePickerState> =
        combine(_profiles, _profileOverride) { loaded, override ->
            loaded?.let { (all, active) -> ProfilePicker.state(all, active, override) } ?: ProfilePickerState()
        }.stateIn(viewModelScope, SharingStarted.Eagerly, ProfilePickerState())

    /** The chosen profile name, or null for "Default". Already checked against the saved profiles. */
    val profileOverride: String? get() = profilePicker.value.selected

    /** [name] = null means "Default" again. Applies to the next request (Retry included); a running one is not touched. */
    fun selectProfile(name: String?) {
        _profileOverride.value = name
    }

    private var job: Job? = null
    private var cropJob: Job? = null
    private var runCounter = 0

    /**
     * True once [SnipActivity] has started the capture flow for this ViewModel. A restored activity whose ViewModel never
     * did is left over from a process death (the screenshot died with the process and none is coming), see [SnipActivity.onCreate].
     * A plain rotation keeps this ViewModel, so the flag is still set then.
     */
    var captureStarted = false
        private set

    fun onCaptureStarted() {
        captureStarted = true
    }

    @Volatile private var customAction: PromptAction? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val tool = catalog.tool(ToolId.SNIP)
            customAction = tool.actions[PromptComposer.CUSTOM_ID]
            _bar.value = tool.barActions()
            _profiles.value = engine.listProfiles() to engine.resolveProfile()
        }
    }

    /** Only the first event after start matters; later events are ignored (a late frame is recycled, nobody else holds it). */
    fun onCaptureEvent(event: CaptureEvent) {
        if (_stage.value !is SnipStage.Capturing) {
            if (event is CaptureEvent.Frame) event.bitmap.recycle()
            return
        }
        _stage.value = when (event) {
            is CaptureEvent.Frame -> SnipStage.Selecting(event.bitmap)
            is CaptureEvent.Failed -> SnipStage.Failed(event.reason)
        }
    }

    /**
     * Crops the selected region, shrinks it if it is large and encodes it, all OFF the main thread (see [SnipImageEncoder]).
     * A second confirm while the first is still being prepared is ignored, so one tap never costs two encodes.
     */
    fun onSelection(rect: PixelRect) {
        val selecting = _stage.value as? SnipStage.Selecting ?: return
        if (cropJob?.isActive == true) return
        cropJob = viewModelScope.launch {
            val encoded = withContext(Dispatchers.Default) { encoder(selecting.screenshot, rect) }
            payloadLog?.invoke(encoded.payload.info.debugLine())
            _result.value = SnipResult.Idle
            _stage.value = SnipStage.Acting(selecting.screenshot, encoded.preview, encoded.payload)
        }
    }

    /** Back to region selection with the same screenshot. */
    fun retake() {
        val acting = _stage.value as? SnipStage.Acting ?: return
        job?.cancel()
        _result.value = SnipResult.Idle
        _stage.value = SnipStage.Selecting(acting.screenshot)
    }

    fun setResponseMode(mode: ResponseMode) {
        _responseMode.value = mode
    }

    private var lastRun: Pair<PromptAction, String?>? = null

    fun run(action: PromptAction, custom: String? = null) {
        val acting = _stage.value as? SnipStage.Acting ?: return
        job?.cancel()
        lastRun = action to custom
        val runId = ++runCounter
        val request = custom?.trim().takeUnless { it.isNullOrBlank() } ?: action.task.ifBlank { action.label }
        _result.value = SnipResult.Loading(action.label)
        job = viewModelScope.launch {
            val outcome = engine.runAction(
                ToolId.SNIP,
                PromptRequest(
                    action = action,
                    input = PromptInput.Image(acting.payload.mimeType, acting.payload.base64),
                    customInstruction = custom,
                    responseMode = _responseMode.value,
                ),
                sessionProfile = profileOverride,
                // Called on the main thread, at most ~20 times a second, and never after this job ends or is cancelled.
                onPartial = { partial -> _result.value = SnipResult.Streaming(action.label, partial) },
            )
            _result.value = when (val result = outcome.result) {
                is GenerateResult.Success -> {
                    val text = result.content.trim()
                    // Text only: the question and the answer. The screenshot never leaves this ViewModel.
                    history.recordSnip(action.id, action.label, request, text)
                    SnipResult.Done(text, outcome.destination, runId, action.id, action.label, request)
                }
                is GenerateResult.Failure -> {
                    val said = FailureMessages.describe(result)
                    if (result.partialText.isNotBlank()) {
                        SnipResult.Incomplete(action.label, result.partialText, failure = said.message)
                    } else {
                        SnipResult.Error(said.message, missingApiKey = result.kind == FailureKind.NO_API_KEY, detail = said.detail)
                    }
                }
            }
        }
    }

    fun runCustom(instruction: String) {
        val action = customAction ?: return
        run(action, instruction)
    }

    /** Asks again with the same action and instruction on the same region (after an error or a stopped answer). */
    fun retry() {
        lastRun?.let { (action, custom) -> run(action, custom) }
    }

    /** Cancels the request (closing the connection). Text already on screen stays, as [SnipResult.Incomplete]. */
    fun stop() {
        val shown = _result.value as? SnipResult.Streaming
        job?.cancel()
        _result.value = if (shown != null && shown.text.isNotBlank()) {
            SnipResult.Incomplete(shown.actionLabel, shown.text.trim(), failure = null)
        } else {
            SnipResult.Idle
        }
    }
}

class SnipViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        SnipViewModel(
            container.engine,
            container.promptCatalog,
            container.historyRecorder,
            container.settingsStore.current.defaultResponse.toResponseMode(),
            payloadLog = if (container.isDebuggable) { line -> Log.d("SnipPayload", line) } else null,
        ) as T
}
