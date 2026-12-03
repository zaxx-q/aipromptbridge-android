package com.aipromptbridge.feature.history

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aipromptbridge.AipbApp
import com.aipromptbridge.core.tool.ToolId
import com.aipromptbridge.feature.common.copyToClipboard
import com.aipromptbridge.feature.settings.AipbAppTheme
import com.aipromptbridge.feature.textedit.ChatViewModel
import com.aipromptbridge.feature.textedit.ResumedChatViewModelFactory
import com.aipromptbridge.nav.Destination
import com.aipromptbridge.nav.mainActivityIntent

/**
 * History's "Continue chat": reopens a saved chat in the same bottom sheet the chat was had in, over the History screen,
 * so the conversation can go on. New messages are saved to the SAME session (see [ChatViewModel.resumed]), and the History
 * entry shows them when this closes.
 *
 * NOT exported: it takes a session number, so only this app may start it. (ProcessTextActivity, which any app can start,
 * deliberately has no way to open a saved chat.)
 */
class ChatResumeActivity : ComponentActivity() {

    private val sessionId: Long by lazy { intent.getLongExtra(EXTRA_SESSION_ID, NO_SESSION) }
    private val container by lazy { (application as AipbApp).container }

    private val loader: ChatResumeViewModel by viewModels { ChatResumeViewModelFactory(container, sessionId) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (sessionId == NO_SESSION) {
            finish() // not exported, so only a bug can get here
            return
        }

        setContent {
            AipbAppTheme(container.settingsStore) {
                val state by loader.state.collectAsStateWithLifecycle()
                val picker by loader.profilePicker.collectAsStateWithLifecycle()
                when (val current = state) {
                    ChatResumeState.Loading -> Unit
                    ChatResumeState.Gone -> LaunchedEffect(Unit) {
                        Toast.makeText(this@ChatResumeActivity, "This chat no longer exists", Toast.LENGTH_SHORT).show()
                        finish()
                    }

                    is ChatResumeState.Ready -> {
                        val session = current.session
                        // One chat ViewModel per saved chat; a rotation keeps it (it is scoped to this activity).
                        val chat = viewModel<ChatViewModel>(
                            key = "resume-${session.id}",
                            factory = ResumedChatViewModelFactory(container, session),
                        )
                        ChatResumeSheet(
                            chat = chat,
                            tool = session.tool,
                            hasSavedSelection = !session.context?.selectedText.isNullOrBlank(),
                            picker = picker,
                            onSelectProfile = loader::selectProfile,
                            onDismiss = { finish() },
                            onCopy = { copyToClipboard(it) },
                            onOpenSetup = {
                                startActivity(mainActivityIntent(this@ChatResumeActivity, Destination.API_KEYS))
                                finish()
                            },
                            onEditActions = {
                                val destination = if (session.tool == ToolId.SNIP) Destination.SNIP_ACTIONS else Destination.TEXT_ACTIONS
                                startActivity(mainActivityIntent(this@ChatResumeActivity, destination))
                                finish()
                            },
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val EXTRA_SESSION_ID = "com.aipromptbridge.history.CHAT_SESSION_ID"
        private const val NO_SESSION = -1L

        /** An explicit Intent to continue the saved chat [sessionId] ([com.aipromptbridge.core.history.ChatItem.sessionId]). */
        fun intent(context: Context, sessionId: Long): Intent =
            Intent(context, ChatResumeActivity::class.java).putExtra(EXTRA_SESSION_ID, sessionId)
    }
}
