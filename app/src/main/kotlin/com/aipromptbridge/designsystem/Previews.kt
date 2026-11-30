package com.aipromptbridge.designsystem

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.aipromptbridge.core.diff.WordDiff
import com.aipromptbridge.core.keys.KeyEditing
import com.aipromptbridge.core.profile.ConnectionProfile

/**
 * Design-system gallery. Open this file in Android Studio's Split/Design view to compare against
 * `design/stitch/<screen>/screen.png` without running the app. Each preview renders in light AND dark.
 */
@Preview(name = "Light", showBackground = true, backgroundColor = 0xFFF2F4FF)
@Preview(name = "Dark", showBackground = true, backgroundColor = 0xFF05060F, uiMode = Configuration.UI_MODE_NIGHT_YES)
annotation class ThemePreviews

@Composable
private fun PreviewFrame(content: @Composable () -> Unit) {
    AipbTheme {
        AipbSurface {
            Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                content()
            }
        }
    }
}

@ThemePreviews
@Composable
private fun HeroPreview() = PreviewFrame {
    BridgeScene()
    AipbTitle(
        "AIPromptBridge",
        style = MaterialTheme.typography.headlineMedium.copy(textAlign = TextAlign.Center),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        StatusPill(subtitleWithMono("Ready", ConnectionProfile.FALLBACK.model), AipbAccent.Mint, pulsing = true)
    }
}

@ThemePreviews
@Composable
private fun RowsPreview() = PreviewFrame {
    Column {
        SectionHeader("Connection", accent = AipbAccent.Blue)
        SettingsRow(
            title = "Connection profiles",
            subtitle = subtitleWithMono("Built-in default", ConnectionProfile.FALLBACK.model),
            icon = AipbIcons.Provider,
            accent = AipbAccent.Blue,
            onClick = {},
        )
        RowDivider()
        SettingsRow(title = "API keys", subtitle = KeyEditing.summary(2), icon = AipbIcons.Key, accent = AipbAccent.Amber, onClick = {})
        SectionHeader("History", accent = AipbAccent.Amber)
        SwitchRow(
            title = "Save history",
            subtitle = "Keep the text of new results on this device. Screenshots are never saved.",
            checked = true,
            onCheckedChange = {},
            icon = AipbIcons.History,
            accent = AipbAccent.Amber,
        )
        RowDivider()
        SwitchRow(title = "Show in bar", checked = false, onCheckedChange = {}, icon = AipbIcons.Edit, accent = AipbAccent.Violet)
    }
}

@ThemePreviews
@Composable
private fun EmptyStatePreview() = PreviewFrame {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlowEmblem(AipbIcons.History, AipbAccent.Amber)
        Text(
            "No history yet. Results from Text Edit and Snip & Ask, and your saved chats, show up here.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@ThemePreviews
@Composable
private fun HeaderRowPreview() = PreviewFrame {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SegmentedToggle(listOf(ToggleOption("Edit", "edit_note"), ToggleOption("Chat", "chat")), selectedIndex = 0, onSelect = {})
        ProfileChip("Fast · gemini-3.5-flash", modifier = Modifier.weight(1f))
    }
}

@ThemePreviews
@Composable
private fun ActionChipsPreview() = PreviewFrame {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ActionChip("Fix Grammar", "spellcheck", selected = true, onClick = {})
        ActionChip("Humanizer", "face", selected = false, onClick = {})
        ActionChip("Rewrite", "edit_note", selected = false, onClick = {})
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ChoiceChip("All 12", selected = true, onClick = {})
        ChoiceChip("Text 7", selected = false, onClick = {}, accent = AipbAccent.Violet)
        ChoiceChip("Snip 3", selected = false, onClick = {}, accent = AipbAccent.Cyan)
    }
}

@ThemePreviews
@Composable
private fun DiffResultPreview() = PreviewFrame {
    // Same example as the Stitch "done" screen: insertions = mint wash, deletions = struck rose.
    val diff = WordDiff.diff(
        "I wanted to follow up on the proposal sent last Thursday. Please let me know if we have any questions.",
        "I wanted to follow up on the proposal we sent last Thursday. Please let me know if you have any questions.",
    )
    Panel { DiffText(diff) }
    Text("${WordDiff.changeCount(diff)} changes", style = MaterialTheme.typography.bodyMedium)
}

@ThemePreviews
@Composable
private fun ButtonsPreview() = PreviewFrame {
    PrimaryButton("Replace selection", onClick = {}, modifier = Modifier.fillMaxWidth(), iconId = "check")
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SecondaryButton("Copy", onClick = {}, icon = AipbIcons.Copy, modifier = Modifier.weight(1f), accent = AipbAccent.Cyan)
        SecondaryButton("Retry", onClick = {}, icon = AipbIcons.Retry, modifier = Modifier.weight(1f), accent = AipbAccent.Amber)
    }
    TextAction("Stop", onClick = {})
}

@ThemePreviews
@Composable
private fun InputsAndLoadingPreview() = PreviewFrame {
    InstructionField(value = "", onValueChange = {}, placeholder = "Or tell it what to change…", onSend = {})
    Panel { SkeletonLines() }
}

@ThemePreviews
@Composable
private fun ChatModePreview() = PreviewFrame {
    com.aipromptbridge.feature.textedit.CollapsibleSelectionPill(
        "I am looking into that now, will update you soon. Needs executive sign-off before 5 PM."
    )
    com.aipromptbridge.feature.textedit.UserMessageBubble(
        "Can you give me 3 ways to make this sound more decisive and confident?"
    )
    com.aipromptbridge.feature.textedit.AssistantMessageBlock(
        text = "Here are three ways to strengthen your tone while preserving your original intent:\n\n" +
                "• Direct & actionable: \"I've attached the proposal sent last Thursday. Let me know your feedback by Friday.\"\n" +
                "• Ownership focus: \"Following up on our proposal from Thursday—are there specific questions we can resolve together?\"\n" +
                "• Executive brief: \"Our proposal from last Thursday is ready for review. When are you free to discuss next steps?\"",
        canReplace = true,
        onReplace = {},
        onCopy = {},
        onRetry = {},
    )
}

