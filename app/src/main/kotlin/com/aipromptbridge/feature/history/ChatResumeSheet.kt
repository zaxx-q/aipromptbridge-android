package com.aipromptbridge.feature.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aipromptbridge.core.profile.ProfilePickerState
import com.aipromptbridge.core.tool.ToolId
import com.aipromptbridge.designsystem.AipbBottomSheet
import com.aipromptbridge.designsystem.AipbIcons
import com.aipromptbridge.designsystem.GlassIconButton
import com.aipromptbridge.designsystem.ProfilePickerChip
import com.aipromptbridge.feature.textedit.ChatMode
import com.aipromptbridge.feature.textedit.ChatViewModel
import com.aipromptbridge.feature.textedit.CollapsibleSelectionPill
import com.aipromptbridge.feature.textedit.isBusy

/**
 * A saved chat in the chat bottom sheet, to be carried on. The same [ChatMode] as Text Edit and Snip use, so it looks and
 * behaves like the chat did (streaming, Stop, Retry, the unsaved-message guard on closing); what differs is the header: the
 * profile chip and Close, then what the chat was about.
 *
 * "Replace" is never offered ([ChatViewModel.isReadOnly]): the app the text was selected in is not there any more.
 */
@Composable
fun ChatResumeSheet(
    chat: ChatViewModel,
    tool: ToolId?,
    /** Whether the saved chat kept the text selection it was about (chats saved by older versions did not). */
    hasSavedSelection: Boolean,
    picker: ProfilePickerState,
    onSelectProfile: (String?) -> Unit,
    onDismiss: () -> Unit,
    onCopy: (String) -> Unit,
    onOpenSetup: () -> Unit,
    onEditActions: () -> Unit,
) {
    val busy = chat.assistantState.collectAsStateWithLifecycle().value.isBusy
    // The chat is a second view-model: hand it the choice, now and whenever it changes.
    LaunchedEffect(chat, picker.selected) { chat.setProfileOverride(picker.selected) }

    AipbBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Shown once the profiles are loaded, so an empty capsule never flashes. Locked while an answer is coming:
                // changing the profile then would mislabel that answer.
                if (picker.label.isNotEmpty()) {
                    ProfilePickerChip(
                        state = picker,
                        onSelect = onSelectProfile,
                        modifier = Modifier.weight(1f),
                        enabled = !busy,
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                GlassIconButton(AipbIcons.Close, contentDescription = "Close", onClick = onDismiss)
            }

            ChatMode(
                viewModel = chat,
                onReplace = {}, // read-only: Replace is never shown
                onCopy = onCopy,
                onOpenSetup = onOpenSetup,
                onEditActions = onEditActions,
                header = { ResumedChatHeader(chat.selectedText, tool, hasSavedSelection) },
                // As the chat was first shown: Snip answers are only read, so they are rendered; Text Edit answers are shown as inserted.
                renderMarkdown = tool == ToolId.SNIP,
            )
        }
    }
}

@Composable
private fun ResumedChatHeader(selectedText: String, tool: ToolId?, hasSavedSelection: Boolean) {
    when {
        tool == ToolId.SNIP ->
            ResumeNote("The screenshot is not saved, so the model cannot look at the image again. You can keep talking about the answers above.")
        hasSavedSelection -> CollapsibleSelectionPill(selectedText)
        else -> ResumeNote("This chat was saved without the text it was about, so the model only knows the messages below.")
    }
}

@Composable
private fun ResumeNote(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(
            Icons.Outlined.Info,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}
