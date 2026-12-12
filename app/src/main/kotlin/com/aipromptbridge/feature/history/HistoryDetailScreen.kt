package com.aipromptbridge.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aipromptbridge.core.history.HistoryKind
import com.aipromptbridge.designsystem.Aipb
import com.aipromptbridge.designsystem.AipbAccent
import com.aipromptbridge.designsystem.AipbIcons
import com.aipromptbridge.designsystem.AipbSurface
import com.aipromptbridge.designsystem.AipbTopBar
import com.aipromptbridge.designsystem.accent
import com.aipromptbridge.designsystem.ChoiceChip
import com.aipromptbridge.designsystem.ConfirmDialog
import com.aipromptbridge.designsystem.IconChip
import com.aipromptbridge.designsystem.Panel
import com.aipromptbridge.designsystem.PrimaryButton
import com.aipromptbridge.designsystem.SecondaryButton
import com.aipromptbridge.designsystem.SectionHeader

/** Everything the History detail screen can ask for; the screen itself holds no logic (same pattern as [HistoryCallbacks]). */
class HistoryDetailCallbacks(
    val onBack: () -> Unit,
    val onFavoriteChanged: (Boolean) -> Unit,
    val onCopy: () -> Unit,
    val onShare: () -> Unit,
    val onContinueChat: () -> Unit,
    val onDelete: () -> Unit,
    val onDeleteConfirmed: () -> Unit,
    val onDeleteDismissed: () -> Unit,
)

/**
 * Stateless History detail: a header (kind icon, title, tool, date), a Favorite toggle, then either the entry's Input
 * and Output or, for a chat, its whole Conversation; the actions stay pinned at the bottom. Behaviour arrives through
 * [callbacks]; [HistoryDetailActivity] connects it to [HistoryDetailViewModel].
 *
 * One filled (brand) button per screen: "Continue chat" on a chat, "Copy" on every other entry.
 */
@Composable
fun HistoryDetailContent(state: HistoryDetailUiState, callbacks: HistoryDetailCallbacks) {
    AipbSurface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            AipbTopBar(title = "History entry", onBack = callbacks.onBack)
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                item(key = "header") { Header(state) }
                // Nothing below the header is drawn before the entry has been read: no empty panels that then jump,
                // and no Favorite toggle that would ignore a tap (the ViewModel only accepts it once loaded).
                if (state.loaded) {
                    item(key = "favorite") {
                        ChoiceChip(
                            label = "Favorite",
                            selected = state.isFavorite,
                            onClick = { callbacks.onFavoriteChanged(!state.isFavorite) },
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
                            icon = if (state.isFavorite) AipbIcons.StarFilled else AipbIcons.Star,
                            toggle = true,
                            accent = AipbAccent.Amber,
                        )
                    }
                    if (state.kind == HistoryKind.CHAT) {
                        item(key = "conversation") { SectionHeader("Conversation", accent = AipbAccent.Mint) }
                        itemsIndexed(state.messages, key = { index, _ -> "message-$index" }) { _, message ->
                            MessagePanel(message)
                        }
                    } else {
                        item(key = "input") { TextSection("Input", AipbAccent.Violet, state.input) }
                        item(key = "output") { TextSection("Output", AipbAccent.Mint, state.output) }
                    }
                }
            }
            ActionBar(state, callbacks)
        }
    }

    if (state.confirmingDelete) {
        ConfirmDialog(
            title = DELETE_ENTRY_TITLE,
            message = DELETE_ENTRY_MESSAGE,
            confirmLabel = "Delete",
            onConfirm = callbacks.onDeleteConfirmed,
            onDismiss = callbacks.onDeleteDismissed,
        )
    }
}

@Composable
private fun Header(state: HistoryDetailUiState) {
    val accent = kindAccent(state.kind)
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        IconChip(kindIcon(state.kind), accent, size = 48.dp)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                state.title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.toolLabel.isNotEmpty()) {
                Text(state.toolLabel, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            if (state.dateText.isNotEmpty()) {
                Text(state.dateText, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

/** A labelled glass panel with selectable text (a long press selects, as the old text view did). */
@Composable
private fun TextSection(label: String, accent: AipbAccent, text: String) {
    // One Column per lazy item: a lazy item with two root children is easy to misread, and this makes the stacking explicit.
    Column {
        SectionHeader(label, accent = accent)
        Panel(modifier = Modifier.padding(horizontal = 16.dp), accent = accent) {
            SelectionContainer {
                Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** One chat message: a role line ("You" violet, "Assistant" mint) over its text, in a panel tinted like the role. */
@Composable
private fun MessagePanel(message: HistoryDetailMessage) {
    val accent = if (message.fromUser) AipbAccent.Violet else AipbAccent.Mint
    Panel(
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        accent = accent,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(6.dp).background(Aipb.extra.accent(accent), CircleShape))
            Text(
                if (message.fromUser) "You" else "Assistant",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { heading() },
            )
        }
        SelectionContainer {
            Text(message.text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

/**
 * The pinned actions. A chat leads with "Continue chat" (filled) and then Copy / Share / Delete as equal glass
 * buttons; any other entry leads with Copy. Text only, no icons, so three buttons still fit on a narrow screen.
 * Disabled until the entry has been read.
 */
@Composable
private fun ActionBar(state: HistoryDetailUiState, callbacks: HistoryDetailCallbacks) {
    val enabled = state.loaded
    val isChat = state.kind == HistoryKind.CHAT
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (isChat) {
            PrimaryButton("Continue chat", onClick = callbacks.onContinueChat, modifier = Modifier.fillMaxWidth(), enabled = enabled)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isChat) {
                SecondaryButton("Copy", onClick = callbacks.onCopy, modifier = Modifier.weight(1f), enabled = enabled)
            } else {
                PrimaryButton("Copy", onClick = callbacks.onCopy, modifier = Modifier.weight(1f), enabled = enabled)
            }
            SecondaryButton("Share", onClick = callbacks.onShare, modifier = Modifier.weight(1f), enabled = enabled)
            SecondaryButton("Delete", onClick = callbacks.onDelete, modifier = Modifier.weight(1f), enabled = enabled, accent = AipbAccent.Rose)
        }
    }
}
