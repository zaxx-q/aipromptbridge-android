package com.aipromptbridge.feature.textedit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.aipromptbridge.AppContainer
import com.aipromptbridge.core.engine.AiEngine
import com.aipromptbridge.core.model.ContentPart
import com.aipromptbridge.core.model.Role
import com.aipromptbridge.core.prompt.PromptAction
import com.aipromptbridge.core.prompt.PromptCatalog
import com.aipromptbridge.core.prompt.SettingKeys
import com.aipromptbridge.core.provider.FailureKind
import com.aipromptbridge.core.provider.FailureMessages
import com.aipromptbridge.core.provider.GenerateResult
import com.aipromptbridge.core.session.ChatContext
import com.aipromptbridge.core.session.ChatHistory
import com.aipromptbridge.core.session.ChatSeed
import com.aipromptbridge.core.session.ChatSession
import com.aipromptbridge.core.session.ContextMarker
import com.aipromptbridge.core.session.SessionRepository
import com.aipromptbridge.core.session.StoredMessage
import com.aipromptbridge.core.tool.ToolId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface ChatAssistantState {
    data object Idle : ChatAssistantState

    /** Waiting for the first text (or for the whole answer, when the request does not stream). */
    data object Generating : ChatAssistantState

    /** The answer so far, while it is being written. It becomes a normal assistant message when it is complete. */
    data class Streaming(val text: String) : ChatAssistantState
    /** [message] says what to do; [detail] is the provider's own text, for anyone who needs it. */
    data class Error(val message: String, val missingApiKey: Boolean, val detail: String? = null) : ChatAssistantState
}

/** A request is running: nothing else may be sent, and closing the sheet would cancel it. */
val ChatAssistantState.isBusy: Boolean get() = this is ChatAssistantState.Generating || this is ChatAssistantState.Streaming

/**
 * Multi-turn chat used by Text Edit (about a text selection) and Snip (about a captured image).
 *
 * What the model sees is built by [ChatHistory]: stored text messages, with the first user message replaced by the
 * context-carrying version ([firstModelText]) on EVERY request, plus the optional [image] on that same message.
 * Sessions on disk stay text-only; the image lives in memory for as long as this ViewModel does.
 *
 * A saved chat can be carried on later ([resumed], used by History's "Continue chat"): the messages come from the stored
 * session, the model-facing first message from its saved [ChatContext], and new turns are written to the SAME session. A
 * resumed Snip chat has no image, because the screenshot is never stored.
 */
class ChatViewModel(
    private val engine: AiEngine,
    private val catalog: PromptCatalog,
    private val sessions: SessionRepository,
    val selectedText: String,
    val isReadOnly: Boolean,
    val initialActionLabel: String = "Selected Text",
    /** Session origin, e.g. "textedit:chat" or "snip:describe". */
    private val origin: String = "textedit:chat",
    private val title: String = selectedText.take(40).ifBlank { "Text Edit Chat" },
    /** Whose one-tap actions the chat offers: Text Edit's or Snip's. */
    private val barTool: ToolId = ToolId.TEXT_EDIT,
    /** Sent with the first user message of every request (in memory only). */
    private val image: ContentPart.Image? = null,
    /** An exchange that already happened (a Snip result) which this chat continues from. */
    private val seed: ChatSeed? = null,
    /**
     * The profile picked in the sheet when this chat is created (null = "Default"). A seeded chat writes its session
     * immediately, so the choice has to be known by then, not only once [setProfileOverride] is called after composition.
     */
    initialProfileOverride: String? = null,
    /** A saved conversation to carry on. Its messages are shown at once and new turns are saved to it, not to a new session. */
    resume: ChatSession? = null,
) : ViewModel() {

    private val _messages = MutableStateFlow(resume?.messages.orEmpty())
    val messages: StateFlow<List<StoredMessage>> = _messages.asStateFlow()

    private val _assistantState = MutableStateFlow<ChatAssistantState>(ChatAssistantState.Idle)
    val assistantState: StateFlow<ChatAssistantState> = _assistantState.asStateFlow()

    private val _bar = MutableStateFlow<List<PromptAction>>(emptyList())
    val bar: StateFlow<List<PromptAction>> = _bar.asStateFlow()

    @Volatile private var activeSession: ChatSession? = resume
    @Volatile private var systemInstruction: String = ""
    private var job: Job? = null

    /** The session the running request continues from: what [stop] appends a half-written answer to. */
    @Volatile private var inFlightBase: ChatSession? = null

    /**
     * The profile picked for this popup (Text Edit's picker), or null for "Default". Used by every request from now on and
     * recorded on the saved session with its next write. Changing it never writes by itself.
     */
    @Volatile private var profileOverride: String? = resume?.profileOverride ?: initialProfileOverride

    fun setProfileOverride(name: String?) {
        profileOverride = name
    }

    /**
     * What the model is told the first user message was. Null until the first message of a text chat is sent, and for a
     * resumed chat that was saved before its context was (the model then sees the first message as it is stored).
     */
    private var firstModelText: String? = resume?.context?.firstUserText ?: seed?.modelUserText

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val config = catalog.config()
            systemInstruction = config.tool(ToolId.TEXT_EDIT).setting(SettingKeys.CHAT_SYSTEM_INSTRUCTION).ifBlank {
                config.chatWindowSystemInstruction
            }
            _bar.value = config.tool(barTool).barActions()

            // A seeded chat (a Snip result continued in chat) already has content, so its session exists from the start.
            // A plain text chat creates its session on the FIRST MESSAGE: merely opening the sheet must not write a file
            // (it used to save an empty session every time, even when Chat was never used).
            if (seed != null) ensureSession()
        }
    }

    /**
     * Creates the session once (including the seeded exchange, if any, in the same single write). Both [init] and [send]
     * go through here, so a message sent before start-up finished can never end up in a second, unseeded session.
     * Blocking: IO only.
     */
    @Synchronized
    private fun ensureSession(): ChatSession {
        activeSession?.let { return it }
        val created = sessions.create(
            origin = origin,
            title = title,
            profileOverride = profileOverride,
            now = System.currentTimeMillis(),
            messages = seed?.toStoredMessages().orEmpty(),
        )
        // A seeded chat is complete as created and may never be written again, so its context goes in now. A text chat
        // is written by [commit] right after this (with the context), so it needs no second write here.
        val session = if (seed != null) stamped(created).also { if (it != created) sessions.save(it) } else created
        if (seed != null) _messages.value = session.messages
        activeSession = session
        return session
    }

    fun send(userText: String) {
        val trimmed = userText.trim()
        if (trimmed.isBlank() || _assistantState.value.isBusy) return

        // The first message of a text chat carries the task marker and the selected text for the model; the chat
        // itself only shows what the user typed. (A seeded or resumed chat already has its first message.)
        if (firstModelText == null && _messages.value.none { it.role == USER_ROLE }) {
            firstModelText = "${ContextMarker.forAction(initialActionLabel)}\n\n$selectedText\n\n$trimmed"
        }

        job?.cancel()
        _assistantState.value = ChatAssistantState.Generating
        job = viewModelScope.launch {
            val base = withContext(Dispatchers.IO) { ensureSession() }
            val withUser = base.withMessage(Role.USER, trimmed, System.currentTimeMillis())
            commit(withUser)
            requestReply(withUser)
        }
    }

    fun runAction(action: PromptAction) {
        send(action.task.ifBlank { action.label })
    }

    /**
     * Asks again WITHOUT adding another user turn: after an error the failed question is still the last message and is
     * simply re-sent; after an answer, that answer is dropped and regenerated.
     */
    fun retry() {
        val session = activeSession ?: return
        val last = session.messages.lastOrNull() ?: return
        if (_assistantState.value.isBusy) return

        job?.cancel()
        _assistantState.value = ChatAssistantState.Generating
        job = viewModelScope.launch {
            val basis = if (last.role == "assistant") {
                session.withoutLastMessage(System.currentTimeMillis()).also { commit(it) }
            } else {
                session
            }
            requestReply(basis)
        }
    }

    /**
     * Cancels the running request (closing the connection). What was already on screen is KEPT as the assistant's message,
     * so the conversation reads the way the user saw it and the next question continues from it. Retry drops it and asks
     * again. With nothing shown yet there is nothing to keep.
     */
    fun stop() {
        val shown = (_assistantState.value as? ChatAssistantState.Streaming)?.text?.trim().orEmpty()
        val base = inFlightBase
        job?.cancel()
        _assistantState.value = ChatAssistantState.Idle
        if (shown.isNotEmpty() && base != null) {
            // viewModelScope starts on the main thread immediately, so commit() has published the message (and replaced the
            // session a follow-up message builds on) before this function returns; only the disk write happens later.
            job = viewModelScope.launch { commit(base.withMessage(Role.ASSISTANT, shown, System.currentTimeMillis())) }
        }
    }

    private suspend fun requestReply(session: ChatSession) {
        val history = ChatHistory.build(systemInstruction, session.messages, firstModelText, image)
        inFlightBase = session
        val result = engine.chat(history, sessionProfile = profileOverride) { partial ->
            _assistantState.value = ChatAssistantState.Streaming(partial)
        }
        inFlightBase = null
        when (result) {
            is GenerateResult.Success -> {
                commit(session.withMessage(Role.ASSISTANT, result.content.trim(), System.currentTimeMillis()))
                _assistantState.value = ChatAssistantState.Idle
            }
            is GenerateResult.Failure -> {
                // Text that was already shown stays as the answer (Retry replaces it); the error says why it stops there.
                if (result.partialText.isNotBlank()) {
                    commit(session.withMessage(Role.ASSISTANT, result.partialText, System.currentTimeMillis()))
                }
                val said = FailureMessages.describe(result)
                _assistantState.value = ChatAssistantState.Error(
                    message = said.message,
                    missingApiKey = result.kind == FailureKind.NO_API_KEY,
                    detail = said.detail,
                )
            }
        }
    }

    /**
     * [session] with what this chat knows about itself written onto it: the profile the latest request used, and the
     * context a later "Continue chat" needs. Stamping at the one place that writes (not in each caller) also keeps a write
     * derived from an older copy of the session from undoing either. A session with no context to give keeps its own.
     */
    private fun stamped(session: ChatSession): ChatSession {
        val context = firstModelText?.let { ChatContext(firstUserText = it, selectedText = selectedText) } ?: session.context
        return if (session.profileOverride == profileOverride && session.context == context) {
            session
        } else {
            session.copy(profileOverride = profileOverride, context = context)
        }
    }

    /** Publishes [session] to the UI immediately, then persists it off the main thread. */
    private suspend fun commit(session: ChatSession) {
        val toSave = stamped(session)
        activeSession = toSave
        _messages.value = toSave.messages
        withContext(Dispatchers.IO) { sessions.save(toSave) }
    }

    companion object {
        private const val USER_ROLE = "user"

        /**
         * The chat of a saved [session], carried on. It is read-only (the text it was about was selected in an app that is
         * no longer there, so there is nothing to Replace), offers the quick actions of the tool it started from, and keeps
         * the profile it was using.
         */
        fun resumed(engine: AiEngine, catalog: PromptCatalog, sessions: SessionRepository, session: ChatSession): ChatViewModel =
            ChatViewModel(
                engine = engine,
                catalog = catalog,
                sessions = sessions,
                selectedText = session.context?.selectedText.orEmpty(),
                isReadOnly = true,
                origin = session.origin,
                title = session.title,
                barTool = session.tool ?: ToolId.TEXT_EDIT,
                resume = session,
            )
    }
}

/** Creates the [ChatViewModel] of a saved session ([ChatViewModel.resumed]). */
class ResumedChatViewModelFactory(
    private val container: AppContainer,
    private val session: ChatSession,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        ChatViewModel.resumed(container.engine, container.promptCatalog, container.sessions, session) as T
}

class ChatViewModelFactory(
    private val container: AppContainer,
    private val selectedText: String,
    private val isReadOnly: Boolean,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T =
        ChatViewModel(
            container.engine,
            container.promptCatalog,
            container.sessions,
            selectedText,
            isReadOnly,
        ) as T
}
