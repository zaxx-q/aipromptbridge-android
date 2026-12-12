package com.aipromptbridge.feature.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.aipromptbridge.AppContainer
import com.aipromptbridge.core.history.ChatItem
import com.aipromptbridge.core.history.HistoryFormat
import com.aipromptbridge.core.history.HistoryItem
import com.aipromptbridge.core.history.HistoryKind
import com.aipromptbridge.core.history.HistoryService
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Everything the History detail screen knows and does lives here, with no view code: [HistoryDetailActivity] draws
 * [HistoryDetailViewModel.state] with the Compose screen in HistoryDetailScreen.kt and performs the one-shot
 * [HistoryDetailViewModel.effects] (clipboard, share sheet, the chat sheet, leaving).
 */

/** One message of a saved chat, as the screen draws it. */
data class HistoryDetailMessage(val fromUser: Boolean, val text: String)

/** What the screen shows. [kind] and [title] are known at once (they come from the Intent); the rest after the load. */
data class HistoryDetailUiState(
    val kind: HistoryKind,
    /** The action label ("Fix Grammar") or, for a chat, its title. */
    val title: String,
    /** False until the entry has been read; the buttons stay disabled until then. */
    val loaded: Boolean = false,
    /** "Text Edit", "Snip & Ask" or "Chat · Snip & Ask". */
    val toolLabel: String = "",
    val dateText: String = "",
    val input: String = "",
    val output: String = "",
    /** A chat's WHOLE conversation, oldest first (the screen shows this instead of [input] / [output]). Empty for other kinds. */
    val messages: List<HistoryDetailMessage> = emptyList(),
    /** What Copy and Share send: the result, or for a chat the whole conversation. */
    val copyText: String = "",
    /** The saved session behind a chat entry: what "Continue chat" reopens. Null for other kinds. */
    val chatSessionId: Long? = null,
    val isFavorite: Boolean = false,
    /** True while the "Delete this entry?" confirmation is open; it lives here so it survives a rotation. */
    val confirmingDelete: Boolean = false,
) {
    /** Whether the entry is a chat that can be reopened. */
    val canContinueChat: Boolean get() = chatSessionId != null
}

/** One-shot things the screen must do exactly once (unlike state, which it just draws). */
sealed interface HistoryDetailEffect {
    data class Copy(val text: String) : HistoryDetailEffect
    data class Share(val text: String) : HistoryDetailEffect

    /** "Continue chat": open the saved chat [sessionId] in the chat sheet. */
    data class OpenChat(val sessionId: Long) : HistoryDetailEffect

    /** The entry was deleted: leave the screen. */
    data object Close : HistoryDetailEffect

    /** The entry disappeared by itself (e.g. trimmed by the entry cap): tell the person and leave. */
    data object Gone : HistoryDetailEffect
}

class HistoryDetailViewModel(
    private val history: HistoryService,
    private val args: HistoryDetailArgs,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val locale: () -> Locale = { Locale.getDefault() },
) : ViewModel() {

    private val mutableState = MutableStateFlow(HistoryDetailUiState(kind = args.kind, title = args.title))
    val state: StateFlow<HistoryDetailUiState> = mutableState.asStateFlow()

    private val effectChannel = Channel<HistoryDetailEffect>(Channel.BUFFERED)
    val effects: Flow<HistoryDetailEffect> = effectChannel.receiveAsFlow()

    /** Set once the entry is deleted or gone, so a late reload cannot bring it back or report it twice. */
    private var finished = false

    init {
        viewModelScope.launch {
            history.changes.collect {
                if (finished) return@collect
                val item = withContext(io) { history.find(args.itemId) }
                if (item == null) {
                    finished = true
                    effectChannel.send(HistoryDetailEffect.Gone)
                } else {
                    mutableState.update { show(item, it) }
                }
            }
        }
    }

    // ---- events ---------------------------------------------------------------------------------------------------

    fun onFavoriteChanged(favorite: Boolean) {
        val current = mutableState.value
        if (!current.loaded || favorite == current.isFavorite) return // also stops a checkbox <-> state echo
        mutableState.update { it.copy(isFavorite = favorite) }
        viewModelScope.launch(io) { history.setFavorite(args.itemId, favorite) }
    }

    fun onCopyClicked() {
        val current = mutableState.value
        if (current.loaded) emit(HistoryDetailEffect.Copy(current.copyText))
    }

    fun onShareClicked() {
        val current = mutableState.value
        if (current.loaded) emit(HistoryDetailEffect.Share(current.copyText))
    }

    fun onContinueChatClicked() {
        val current = mutableState.value
        val sessionId = current.chatSessionId
        if (current.loaded && sessionId != null) emit(HistoryDetailEffect.OpenChat(sessionId))
    }

    /**
     * Back from the chat sheet. The chat saved its turns to the session store without telling History, so this makes the
     * entry (and the list behind it) read it again: new messages, new last answer, new place in the list.
     */
    fun onChatClosed() = history.refresh()

    fun onDeleteClicked() {
        if (mutableState.value.loaded) mutableState.update { it.copy(confirmingDelete = true) }
    }

    fun onDeleteDismissed() = mutableState.update { it.copy(confirmingDelete = false) }

    fun onDeleteConfirmed() {
        finished = true
        mutableState.update { it.copy(confirmingDelete = false) }
        viewModelScope.launch {
            withContext(io) { history.delete(args.itemId) }
            effectChannel.send(HistoryDetailEffect.Close)
        }
    }

    private fun emit(effect: HistoryDetailEffect) {
        viewModelScope.launch { effectChannel.send(effect) }
    }

    private fun show(item: HistoryItem, previous: HistoryDetailUiState): HistoryDetailUiState {
        val chat = item as? ChatItem
        return previous.copy(
            kind = item.kind,
            title = item.title,
            loaded = true,
            toolLabel = toolLabel(item),
            dateText = HistoryFormat.dateTime(item.timestamp, history.currentZone(), locale()),
            input = item.input,
            output = item.output,
            messages = chat?.messages.orEmpty().map { HistoryDetailMessage(fromUser = it.role == USER_ROLE, text = it.text) },
            copyText = chat?.transcript ?: item.output,
            chatSessionId = chat?.sessionId,
            isFavorite = item.isFavorite,
        )
    }

    private companion object {
        const val USER_ROLE = "user" // stored roles are lower-case Role names
    }
}

class HistoryDetailViewModelFactory(
    private val container: AppContainer,
    private val args: HistoryDetailArgs,
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = HistoryDetailViewModel(container.history, args) as T
}
