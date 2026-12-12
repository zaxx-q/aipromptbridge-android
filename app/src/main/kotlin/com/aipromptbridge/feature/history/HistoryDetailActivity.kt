package com.aipromptbridge.feature.history

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.aipromptbridge.AipbApp
import com.aipromptbridge.designsystem.AipbTheme
import com.aipromptbridge.feature.common.applySystemBarIcons
import com.aipromptbridge.feature.common.copyToClipboard
import com.aipromptbridge.feature.common.shareText
import com.aipromptbridge.feature.settings.resolveDarkTheme
import kotlinx.coroutines.launch

/**
 * One History entry (Compose): its input and output, or a chat's whole conversation, with Favorite, Copy, Share, Delete
 * and, for a chat, "Continue chat". Opened by [HistoryActivity] with an explicit Intent carrying a [HistoryDetailArgs]
 * Parcelable; not exported.
 *
 * The Activity only does what needs a Context: it draws [HistoryDetailContent] from the ViewModel's state and performs
 * the one-shot [HistoryDetailEffect]s (clipboard, share sheet, the chat sheet, leaving).
 */
class HistoryDetailActivity : ComponentActivity() {

    private val viewModel: HistoryDetailViewModel by viewModels {
        HistoryDetailViewModelFactory(
            (application as AipbApp).container,
            requireNotNull(HistoryDetailArgs.from(intent)) { "HistoryDetailActivity needs HistoryDetailArgs in its Intent" },
        )
    }

    /** The chat sheet is a separate Activity; when it closes the entry has to be read again (the chat may have grown). */
    private val chatSheet = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.onChatClosed()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (HistoryDetailArgs.from(intent) == null) {
            finish() // not exported, so only a bug can get here
            return
        }
        val container = (application as AipbApp).container

        val callbacks = HistoryDetailCallbacks(
            onBack = { finish() },
            onFavoriteChanged = viewModel::onFavoriteChanged,
            onCopy = viewModel::onCopyClicked,
            onShare = viewModel::onShareClicked,
            onContinueChat = viewModel::onContinueChatClicked,
            onDelete = viewModel::onDeleteClicked,
            onDeleteConfirmed = viewModel::onDeleteConfirmed,
            onDeleteDismissed = viewModel::onDeleteDismissed,
        )
        setContent {
            val settings by container.settingsStore.settings.collectAsStateWithLifecycle()
            val dark = resolveDarkTheme(settings.themeMode)
            SideEffect { applySystemBarIcons(dark) }
            val state by viewModel.state.collectAsStateWithLifecycle()
            AipbTheme(darkTheme = dark) {
                HistoryDetailContent(state = state, callbacks = callbacks)
            }
        }

        // One-shot effects are collected here, not in the composition: they need this Activity as their Context, and a
        // STARTED scope means none is performed while the screen is in the background (the channel holds it until back).
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.effects.collect(::perform)
            }
        }
    }

    private fun perform(effect: HistoryDetailEffect) {
        when (effect) {
            is HistoryDetailEffect.Copy -> copyToClipboard(effect.text)
            is HistoryDetailEffect.Share -> shareText(effect.text)
            is HistoryDetailEffect.OpenChat -> chatSheet.launch(ChatResumeActivity.intent(this, effect.sessionId))
            HistoryDetailEffect.Close -> finish()
            HistoryDetailEffect.Gone -> {
                Toast.makeText(this, "This entry no longer exists.", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }
}
