package com.aipromptbridge.feature.snip

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aipromptbridge.AipbApp
import com.aipromptbridge.core.prompt.ResponseMode
import com.aipromptbridge.core.prompt.ResultDestination
import com.aipromptbridge.designsystem.ActionChip
import com.aipromptbridge.designsystem.Aipb
import com.aipromptbridge.designsystem.AipbAccent
import com.aipromptbridge.designsystem.AipbBottomSheet
import com.aipromptbridge.designsystem.AipbIcons
import com.aipromptbridge.designsystem.AipbMono
import com.aipromptbridge.designsystem.AipbShape
import com.aipromptbridge.designsystem.GlassIconButton
import com.aipromptbridge.designsystem.InstructionField
import com.aipromptbridge.designsystem.Panel
import com.aipromptbridge.designsystem.ProfilePickerChip
import com.aipromptbridge.designsystem.ReportToDismissGuard
import com.aipromptbridge.designsystem.SecondaryButton
import com.aipromptbridge.designsystem.SegmentedToggle
import com.aipromptbridge.designsystem.SkeletonLines
import com.aipromptbridge.designsystem.TextAction
import com.aipromptbridge.designsystem.ToggleOption
import com.aipromptbridge.feature.common.ErrorPanel
import com.aipromptbridge.feature.common.MarkdownText
import com.aipromptbridge.feature.common.PartialAnswerBlock
import com.aipromptbridge.feature.common.StreamingBlock
import com.aipromptbridge.feature.common.copyToClipboard
import com.aipromptbridge.feature.common.shareText
import com.aipromptbridge.feature.textedit.ChatMode
import com.aipromptbridge.feature.textedit.ChatViewModel
import com.aipromptbridge.feature.textedit.isBusy

private val RESPONSE_MODES = listOf(ResponseMode.SHOW, ResponseMode.COPY, ResponseMode.SHARE)

/**
 * Bottom sheet shown after a region was selected (Stitch: "Snip action bottom sheet").
 *
 * Two views share one header: the RESULT view (actions, response mode, result) and, after "Continue in chat", the CHAT
 * view. The chat is never placed inside the scrolling result column: it contains its own LazyColumn, and a lazy list in
 * a vertically scrolling parent crashes ("infinite maximum height"). It sits directly in the sheet column, bounded.
 */
@Composable
fun SnipActionSheet(
    viewModel: SnipViewModel,
    acting: SnipStage.Acting,
    onClose: () -> Unit,
    onOpenSetup: () -> Unit,
    onEditActions: () -> Unit,
) {
    val context = LocalContext.current
    val result by viewModel.result.collectAsStateWithLifecycle()
    val bar by viewModel.bar.collectAsStateWithLifecycle()
    val mode by viewModel.responseMode.collectAsStateWithLifecycle()
    val picker by viewModel.profilePicker.collectAsStateWithLifecycle()
    var instruction by rememberSaveable { mutableStateOf("") }
    // The field keeps its text after sending, so only a change since the last send counts as unsent.
    var sentInstruction by rememberSaveable { mutableStateOf("") }
    /** [SnipResult.Done.runId] of the exchange being discussed, or -1 while the result view is shown. */
    var chatRunId by rememberSaveable { mutableIntStateOf(-1) }
    val thumbnail = remember(acting.preview) { acting.preview.asImageBitmap() }
    val busy = result is SnipResult.Loading || result is SnipResult.Streaming
    val runningActionLabel = (result as? SnipResult.Loading)?.actionLabel ?: (result as? SnipResult.Streaming)?.actionLabel

    // COPY and SHARE act automatically when the result arrives; SHOW just displays it.
    LaunchedEffect(result) {
        val done = result
        if (done is SnipResult.Done) {
            when (done.destination) {
                ResultDestination.COPY -> context.copyToClipboard(done.text)
                ResultDestination.SHARE -> context.shareText(done.text)
                else -> Unit
            }
        }
    }

    // The chat only exists for the result it was started from. Running another action, or retaking, shows the result view.
    val done = result as? SnipResult.Done
    val chatting = done != null && done.runId == chatRunId

    // The chat's ViewModel is created here, not inside SnipChat, so the profile chip can be locked while a chat answer is
    // coming (changing the profile then would mislabel that answer). One per result, keyed by the run: leaving to the result
    // view and coming back resumes the same conversation, and rotation keeps it (the VM is scoped to the activity).
    val chat: ChatViewModel? = if (chatting && done != null) {
        val container = remember(context) { (context.applicationContext as AipbApp).container }
        viewModel<ChatViewModel>(
            key = "snip-chat-${done.runId}",
            factory = SnipChatViewModelFactory(container, done, acting.payload, picker.selected),
        )
    } else {
        null
    }
    val chatBusy = chat?.assistantState?.collectAsStateWithLifecycle()?.value?.isBusy == true
    // The chat is a second view-model: hand it the choice, now and whenever it changes.
    LaunchedEffect(chat, picker.selected) { chat?.setProfileOverride(picker.selected) }

    AipbBottomSheet(onDismiss = onClose) {
        // A running request or an unsent instruction makes swipe / scrim / back ask before closing (see AipbBottomSheet).
        ReportToDismissGuard(
            "snip",
            requestInFlight = result is SnipResult.Loading || result is SnipResult.Streaming,
            draft = instruction.takeUnless { it == sentInstruction }.orEmpty(),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ---- header: measurement readout (mono), retake / back, close
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(AipbIcons.Crop, contentDescription = null, modifier = Modifier.size(20.dp), tint = Aipb.extra.cyan)
                Text(
                    // What actually goes out: its size and format, and the selected size when it was shrunk.
                    acting.payload.info.label(),
                    style = AipbMono,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 8.dp, end = 4.dp),
                )
                if (chatting) {
                    TextAction("Back to result", onClick = { chatRunId = -1 })
                } else {
                    TextAction("Retake", onClick = viewModel::retake)
                }
                GlassIconButton(AipbIcons.Close, contentDescription = "Close", onClick = onClose)
            }

            // Tap to use another profile for this snip only (the same picker as in the Text Edit sheet). Shown once the
            // profiles are loaded, so an empty capsule never flashes; locked while a request is running.
            if (picker.label.isNotEmpty()) {
                ProfilePickerChip(
                    state = picker,
                    onSelect = viewModel::selectProfile,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !busy && !chatBusy,
                )
            }

            if (chat != null) {
                SnipChat(
                    chat = chat,
                    thumbnail = thumbnail,
                    onOpenSetup = onOpenSetup,
                    onEditActions = onEditActions,
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // ---- the REAL cropped region (not a placeholder)
                    Image(
                        bitmap = thumbnail,
                        contentDescription = "Selected region",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .clip(AipbShape.Tile)
                            .border(1.dp, Aipb.extra.cyan.copy(alpha = 0.5f), AipbShape.Tile),
                    )

                    // ---- where the result goes
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Send result to", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SegmentedToggle(
                            options = listOf(
                                ToggleOption("Show", "chat"),
                                ToggleOption("Copy", null),
                                ToggleOption("Share", null),
                            ),
                            selectedIndex = RESPONSE_MODES.indexOf(mode).coerceAtLeast(0),
                            onSelect = { viewModel.setResponseMode(RESPONSE_MODES[it]) },
                        )
                    }

                    // ---- one-tap actions
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(bar, key = { it.id }) { action ->
                            ActionChip(
                                label = action.label,
                                iconId = action.icon,
                                selected = runningActionLabel == action.label,
                                onClick = { viewModel.run(action) },
                            )
                        }
                    }

                    // ---- result area
                    when (val current = result) {
                        SnipResult.Idle -> Unit
                        is SnipResult.Loading -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Panel(accent = AipbAccent.Cyan) { SkeletonLines() }
                            TextAction("Stop", onClick = viewModel::stop)
                        }

                        is SnipResult.Streaming -> StreamingBlock(current.text, onStop = viewModel::stop)

                        is SnipResult.Incomplete -> PartialAnswerBlock(
                            text = current.text,
                            failure = current.failure,
                            onCopy = { context.copyToClipboard(current.text) },
                            onRetry = viewModel::retry,
                        )

                        is SnipResult.Done -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Panel(accent = AipbAccent.Cyan) {
                                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                                    // Shown with its Markdown; Copy, Share and the chat seed all use the original text.
                                    SelectionContainer { MarkdownText(current.text) }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                SecondaryButton("Copy", onClick = { context.copyToClipboard(current.text) }, icon = AipbIcons.Copy, modifier = Modifier.weight(1f), accent = AipbAccent.Cyan)
                                SecondaryButton("Share", onClick = { context.shareText(current.text) }, icon = AipbIcons.Share, modifier = Modifier.weight(1f), accent = AipbAccent.Mint)
                            }
                            SecondaryButton(
                                "Continue in chat",
                                onClick = { chatRunId = current.runId },
                                icon = AipbIcons.byId("chat"),
                                modifier = Modifier.fillMaxWidth(),
                                accent = AipbAccent.Violet,
                            )
                        }

                        is SnipResult.Error -> ErrorPanel(
                            message = current.message,
                            detail = current.detail,
                            missingApiKey = current.missingApiKey,
                            onRetry = viewModel::retry,
                            onOpenSettings = onOpenSetup,
                        )
                    }

                    InstructionField(
                        value = instruction,
                        onValueChange = { instruction = it },
                        placeholder = "Ask about this image…",
                        onSend = {
                            viewModel.runCustom(instruction)
                            sentInstruction = instruction
                        },
                        enabled = !busy,
                    )
                }
            }
        }
    }
}

/** Chat about the captured region. The [chat] ViewModel (one per result) is created by [SnipActionSheet]. */
@Composable
private fun SnipChat(
    chat: ChatViewModel,
    thumbnail: ImageBitmap,
    onOpenSetup: () -> Unit,
    onEditActions: () -> Unit,
) {
    val context = LocalContext.current
    ChatMode(
        viewModel = chat,
        onReplace = {}, // read-only chat: there is no selection to replace, so the Replace button is never shown
        onCopy = { context.copyToClipboard(it) },
        onOpenSetup = onOpenSetup,
        onEditActions = onEditActions,
        header = { SnipChatHeader(thumbnail) },
        renderMarkdown = true,
    )
}

@Composable
private fun SnipChatHeader(thumbnail: ImageBitmap) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Image(
            bitmap = thumbnail,
            contentDescription = "Selected region",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .heightIn(max = 56.dp)
                .widthIn(max = 96.dp)
                .clip(AipbShape.Chip)
                .border(1.dp, Aipb.extra.cyan.copy(alpha = 0.5f), AipbShape.Chip),
        )
        Text(
            "The image is sent with every message.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}
