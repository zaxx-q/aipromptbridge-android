package com.aipromptbridge.feature.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aipromptbridge.designsystem.AipbAccent
import com.aipromptbridge.designsystem.AipbIcons
import com.aipromptbridge.designsystem.Panel
import com.aipromptbridge.designsystem.PrimaryButton
import com.aipromptbridge.designsystem.SecondaryButton
import com.aipromptbridge.designsystem.TextAction

/**
 * Error panel shared by TextEdit and Snip. When the cause is a missing key, offers a direct route to setup
 * (a real, actionable error instead of a generic failure).
 */
@Composable
fun ErrorPanel(
    message: String,
    missingApiKey: Boolean,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    /** The provider's own text (status code and error), shown smaller below [message]. */
    detail: String? = null,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel(accent = AipbAccent.Rose) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    AipbIcons.Info,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(message, style = MaterialTheme.typography.bodyLarge)
                    if (detail != null) {
                        SelectionContainer {
                            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (missingApiKey) {
            PrimaryButton("Open setup", onClick = onOpenSettings, modifier = Modifier.fillMaxWidth())
        } else {
            SecondaryButton("Retry", onClick = onRetry, icon = AipbIcons.Retry, modifier = Modifier.fillMaxWidth(), accent = AipbAccent.Amber)
        }
    }
}

/** The answer panels grow to this height and then scroll, as the finished result does. */
private val ANSWER_MAX_HEIGHT = 280.dp

/**
 * The answer while it is being written (Text Edit, Snip): plain text in a panel that follows the newest line, with Stop
 * below. Plain on purpose: a diff or Markdown over text that is still changing would re-flow on every update, and the
 * finished result replaces this anyway. The text is not selectable yet, because each update would drop the selection.
 *
 * Following stops the moment the user scrolls (a drag in progress is never overridden), and the panel keeps its place.
 */
@Composable
fun StreamingBlock(text: String, onStop: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Panel {
            val scroll = rememberScrollState()
            LaunchedEffect(scroll) {
                // maxValue grows when a layout pass has made room for new text; follow it unless a finger is on the panel.
                snapshotFlow { scroll.maxValue }.collect { end -> if (!scroll.isScrollInProgress) scroll.scrollTo(end) }
            }
            Column(Modifier.heightIn(max = ANSWER_MAX_HEIGHT).verticalScroll(scroll)) {
                Text(text, style = MaterialTheme.typography.bodyLarge)
            }
        }
        TextAction("Stop", onClick = onStop)
    }
}

/**
 * Text that was already shown when the answer broke off: [failure] = null when the user pressed Stop, else why the request
 * failed. The text can be read, selected and copied; there is deliberately no way to apply it as the final answer.
 */
@Composable
fun PartialAnswerBlock(
    text: String,
    failure: String?,
    onCopy: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel {
            Column(Modifier.heightIn(max = ANSWER_MAX_HEIGHT).verticalScroll(rememberScrollState())) {
                SelectionContainer { Text(text, style = MaterialTheme.typography.bodyLarge) }
            }
            val tint = if (failure != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(AipbIcons.Info, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                Text(
                    failure ?: "Stopped. This is only the first part of the answer.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tint,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SecondaryButton("Copy", onClick = onCopy, icon = AipbIcons.Copy, modifier = Modifier.weight(1f))
            SecondaryButton("Retry", onClick = onRetry, icon = AipbIcons.Retry, modifier = Modifier.weight(1f))
        }
    }
}
