package com.aipromptbridge.feature.textedit

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FindReplace
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aipromptbridge.core.diff.WordDiff
import com.aipromptbridge.core.prompt.PromptAction
import com.aipromptbridge.core.prompt.PromptModifier
import com.aipromptbridge.designsystem.ActionChip
import com.aipromptbridge.designsystem.Aipb
import com.aipromptbridge.designsystem.AipbAccent
import com.aipromptbridge.designsystem.AipbBottomSheet
import com.aipromptbridge.designsystem.AipbIcons
import com.aipromptbridge.designsystem.AipbMono
import com.aipromptbridge.designsystem.AipbShape
import com.aipromptbridge.designsystem.DiffText
import com.aipromptbridge.designsystem.GlassIconButton
import com.aipromptbridge.designsystem.InstructionField
import com.aipromptbridge.designsystem.Panel
import com.aipromptbridge.designsystem.PrimaryButton
import com.aipromptbridge.designsystem.ProfilePickerChip
import com.aipromptbridge.designsystem.ReportToDismissGuard
import com.aipromptbridge.designsystem.SecondaryButton
import com.aipromptbridge.designsystem.SegmentedToggle
import com.aipromptbridge.designsystem.SkeletonLines
import com.aipromptbridge.designsystem.TextAction
import com.aipromptbridge.designsystem.ToggleIconButton
import com.aipromptbridge.designsystem.ToggleOption
import com.aipromptbridge.designsystem.glassSurface
import com.aipromptbridge.feature.common.ErrorPanel
import com.aipromptbridge.feature.common.MarkdownText
import com.aipromptbridge.feature.common.PartialAnswerBlock
import com.aipromptbridge.feature.common.StreamingBlock

/**
 * The TextEdit bottom sheet (Stitch screens: idle / loading / result / chat).
 * Layout: header (mode toggle, profile chip, close) -> content (EditMode or ChatMode).
 */
@Composable
fun TextEditSheet(
    viewModel: TextEditViewModel,
    /** Creates the chat's ViewModel. Called only once the Chat tab is opened, so a sheet that is never used for chat costs nothing. */
    chatViewModel: (() -> ChatViewModel)? = null,
    onDismiss: () -> Unit,
    onReplace: (String) -> Unit,
    onCopy: (String) -> Unit,
    onOpenSetup: () -> Unit,
    onEditActions: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val bar by viewModel.bar.collectAsStateWithLifecycle()
    val picker by viewModel.profilePicker.collectAsStateWithLifecycle()
    var modeIndex by rememberSaveable { mutableIntStateOf(0) } // 0 = Edit, 1 = Chat
    var instruction by rememberSaveable { mutableStateOf("") }
    // The field keeps its text after sending, so only a change since the last send counts as unsent.
    var sentInstruction by rememberSaveable { mutableStateOf("") }
    val chat = if (modeIndex == 1 && chatViewModel != null) remember { chatViewModel() } else null
    val chatBusy = chat?.assistantState?.collectAsStateWithLifecycle()?.value?.isBusy == true

    AipbBottomSheet(onDismiss = onDismiss) {
        // A running request or an unsent instruction makes swipe / scrim / back ask before closing (see AipbBottomSheet).
        ReportToDismissGuard("edit", requestInFlight = state.isRunning, draft = instruction.takeUnless { it == sentInstruction }.orEmpty())
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ---- header
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SegmentedToggle(
                    options = listOf(ToggleOption("Edit", "edit_note"), ToggleOption("Chat", "chat")),
                    selectedIndex = modeIndex,
                    onSelect = { modeIndex = it },
                )
                // Tap to use another profile for this popup only (the original app's profile override dropdown).
                ProfilePickerChip(
                    state = picker,
                    onSelect = viewModel::selectProfile,
                    modifier = Modifier.weight(1f),
                    enabled = !state.isRunning && !chatBusy,
                )
                GlassIconButton(Icons.Outlined.Close, contentDescription = "Close", onClick = onDismiss)
            }

            if (modeIndex == 1) {
                if (chat != null) {
                    // The chat is a second view-model: hand it the choice, now and whenever it changes.
                    LaunchedEffect(chat, picker.selected) { chat.setProfileOverride(picker.selected) }
                    ChatMode(
                        viewModel = chat,
                        onReplace = onReplace,
                        onCopy = onCopy,
                        onOpenSetup = onOpenSetup,
                        onEditActions = onEditActions,
                    )
                } else {
                    SelectionPreview(viewModel.selectedText, viewModel.isReadOnly)
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    EditMode(
                        viewModel = viewModel,
                        state = state,
                        bar = bar,
                        instruction = instruction,
                        onInstructionChange = { instruction = it },
                        onInstructionSent = { sentInstruction = instruction },
                        onReplace = onReplace,
                        onCopy = onCopy,
                        onOpenSetup = onOpenSetup,
                        onEditActions = onEditActions,
                    )
                }
            }
        }
    }
}

@Composable
private fun EditMode(
    viewModel: TextEditViewModel,
    state: EditUiState,
    bar: List<PromptAction>,
    instruction: String,
    onInstructionChange: (String) -> Unit,
    onInstructionSent: () -> Unit,
    onReplace: (String) -> Unit,
    onCopy: (String) -> Unit,
    onOpenSetup: () -> Unit,
    onEditActions: () -> Unit,
) {
    val busy = state.isRunning
    val activeActionId = when (state) {
        is EditUiState.Loading -> state.actionId
        is EditUiState.Streaming -> state.actionId
        is EditUiState.Result -> state.actionId
        is EditUiState.Incomplete -> state.actionId
        else -> null
    }
    val modifiers by viewModel.modifiers.collectAsStateWithLifecycle()
    val activeModifiers by viewModel.activeModifiers.collectAsStateWithLifecycle()
    var showModifiers by rememberSaveable { mutableStateOf(false) }

    // Idle: show the selected text first. Any other state: chips first, then the result area.
    if (state is EditUiState.Idle) SelectionPreview(viewModel.selectedText, viewModel.isReadOnly)

    ActionBar(
        actions = bar,
        activeActionId = activeActionId,
        onRun = { viewModel.run(it) },
        onEditActions = onEditActions,
        modifierBar = if (modifiers.isEmpty()) null else ModifierBarState(
            expanded = showModifiers,
            activeCount = activeModifiers.size,
            onToggle = { showModifiers = !showModifiers },
        ),
    )
    // Plain `if` (not AnimatedVisibility): a hidden AnimatedVisibility still gets spacing in a spacedBy Column.
    if (showModifiers && modifiers.isNotEmpty()) {
        ModifierRow(modifiers = modifiers, active = activeModifiers, onToggle = viewModel::toggleModifier)
    }

    when (state) {
        is EditUiState.Idle -> Unit
        is EditUiState.Loading -> LoadingBlock(onStop = viewModel::stop)
        is EditUiState.Streaming -> StreamingBlock(state.text, onStop = viewModel::stop)
        is EditUiState.Incomplete -> PartialAnswerBlock(
            text = state.text,
            failure = state.failure,
            onCopy = { onCopy(state.text) },
            onRetry = viewModel::retry,
        )
        is EditUiState.Result -> ResultBlock(
            result = state,
            canReplace = state.diff != null && !viewModel.isReadOnly,
            // An edit result that COULD replace the selection but may not, because the other app said it is read-only.
            replaceBlockedByApp = state.diff != null && viewModel.isReadOnly,
            onReplace = { onReplace(state.text) },
            onCopy = { onCopy(state.text) },
            onRetry = viewModel::retry,
        )
        is EditUiState.Error -> ErrorPanel(
            message = state.message,
            detail = state.detail,
            missingApiKey = state.missingApiKey,
            onRetry = viewModel::retry,
            onOpenSettings = onOpenSetup,
        )
    }

    InstructionField(
        value = instruction,
        onValueChange = onInstructionChange,
        placeholder = "Or tell it what to change…",
        onSend = {
            viewModel.runCustom(instruction)
            onInstructionSent()
        },
        enabled = !busy,
    )
}

@Composable
fun ChatMode(
    viewModel: ChatViewModel,
    onReplace: (String) -> Unit,
    onCopy: (String) -> Unit,
    onOpenSetup: () -> Unit,
    onEditActions: () -> Unit,
    /** What sits above the messages. Text Edit shows the selected text; Snip shows the captured image. */
    header: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            CollapsibleSelectionPill(viewModel.selectedText)
            if (viewModel.isReadOnly) ReadOnlyNote()
        }
    },
    /**
     * Show answers with their Markdown. On for Snip (answers are only read); off for Text Edit, where "Replace" pastes the
     * text into another app and what is shown must be what is inserted.
     */
    renderMarkdown: Boolean = false,
) {
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val assistantState by viewModel.assistantState.collectAsStateWithLifecycle()
    val bar by viewModel.bar.collectAsStateWithLifecycle()
    var composerText by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()
    // Shared by Text Edit and Snip: a running answer or an unsent message makes the sheet ask before closing.
    ReportToDismissGuard("chat", requestInFlight = assistantState.isBusy, draft = composerText)

    var followStream by remember { mutableStateOf(true) }

    // Keyed on the KIND of state, not the state: the streaming text changes about 20 times a second and an animated scroll
    // restarted that often would stutter.
    LaunchedEffect(messages.size, assistantState::class) {
        if (assistantState is ChatAssistantState.Streaming) {
            followStream = true
            listState.scrollToItem(messages.size) // the live answer is the item after the last message
        } else if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }
    // Stop following if the user drags away from the end; resume once they scroll back to the bottom.
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }
            .collect { (scrolling, canScrollForward) ->
                if (scrolling && canScrollForward) followStream = false
                else if (!canScrollForward) followStream = true
            }
    }
    // Follow the growing live answer AFTER layout has measured its new height so scrollBy sees the actual overflow.
    LaunchedEffect(listState, assistantState is ChatAssistantState.Streaming) {
        if (assistantState !is ChatAssistantState.Streaming) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@snapshotFlow 0
            if (last.index != info.totalItemsCount - 1) return@snapshotFlow 0
            (last.offset + last.size - info.viewportEndOffset).coerceAtLeast(0)
        }.collect { overflow ->
            if (overflow > 0 && followStream && !listState.isScrollInProgress) {
                listState.scrollBy(overflow.toFloat())
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        header()

        // Scrollable Messages List
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .heightIn(max = 340.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(messages) { msg ->
                if (msg.role == "user") {
                    UserMessageBubble(msg.text)
                } else {
                    AssistantMessageBlock(
                        text = msg.text,
                        renderMarkdown = renderMarkdown,
                        canReplace = !viewModel.isReadOnly,
                        onReplace = { onReplace(msg.text) },
                        onCopy = { onCopy(msg.text) },
                        onRetry = viewModel::retry,
                    )
                }
            }

            if (assistantState is ChatAssistantState.Generating) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Panel { SkeletonLines() }
                        TextAction("Stop", onClick = viewModel::stop)
                    }
                }
            }

            (assistantState as? ChatAssistantState.Streaming)?.let { live ->
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(live.text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        TextAction("Stop", onClick = viewModel::stop)
                    }
                }
            }

            if (assistantState is ChatAssistantState.Error) {
                val error = assistantState as ChatAssistantState.Error
                item {
                    ErrorPanel(
                        message = error.message,
                        detail = error.detail,
                        missingApiKey = error.missingApiKey,
                        onRetry = viewModel::retry,
                        onOpenSettings = onOpenSetup,
                    )
                }
            }
        }

        // Quick Action Chips Row
        if (bar.isNotEmpty()) {
            ActionBar(
                actions = bar,
                activeActionId = null,
                onRun = { viewModel.runAction(it) },
                onEditActions = onEditActions,
            )
        }

        // Composer Input Bar
        InstructionField(
            value = composerText,
            onValueChange = { composerText = it },
            placeholder = "Ask a question or request changes…",
            onSend = {
                viewModel.send(composerText)
                composerText = ""
            },
            enabled = !assistantState.isBusy,
        )
    }
}

/**
 * Why there is no Replace button: Android tells Text Edit when the app the text was selected in cannot take a replacement
 * (EXTRA_PROCESS_TEXT_READONLY), and then Replace is never offered. Without this line the button just seems to be missing.
 */
@Composable
private fun ReadOnlyNote() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(
            Icons.Outlined.Info,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "The app you selected this in marked the text read-only, so it can't be replaced. Copy the result instead.",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Whether a request is running for this sheet (so closing it would cancel the request). */
private val EditUiState.isRunning: Boolean get() = this is EditUiState.Loading || this is EditUiState.Streaming

@Composable
fun CollapsibleSelectionPill(selectedText: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val x = Aipb.extra

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(AipbShape.Chip)
                .glassSurface(AipbShape.Chip, tint = x.violet)
                .clickable(
                    onClickLabel = if (expanded) "Collapse selected text" else "Expand selected text",
                    role = Role.Button,
                ) { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Outlined.FormatQuote,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = x.violet,
            )
            Text(
                text = "${selectedText.length} characters selected",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "\"${selectedText.replace("\n", " ").take(28)}...\"",
                style = AipbMono.copy(fontSize = 12.sp),
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = if (expanded) "Collapse" else "Expand",
                tint = MaterialTheme.colorScheme.secondary,
            )
        }

        AnimatedVisibility(visible = expanded) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(AipbShape.Chip)
                    .background(x.glassFill, AipbShape.Chip),
            ) {
                SelectionContainer {
                    Text(
                        text = selectedText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }
    }
}

/** Your message: a violet-to-blue tinted bubble, flat corner towards the sender. */
@Composable
fun UserMessageBubble(text: String) {
    val x = Aipb.extra
    val bubble = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp)
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.85f)
                .clip(bubble)
                .background(Brush.linearGradient(listOf(x.violet.copy(alpha = 0.24f), x.blue.copy(alpha = 0.14f))), bubble)
                .border(1.dp, x.violet.copy(alpha = 0.38f), bubble),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}

/** The model's answer: plain text with a fading mint rule on the left, and tinted Copy / Replace / Retry actions. */
@Composable
fun AssistantMessageBlock(
    text: String,
    canReplace: Boolean,
    onReplace: () -> Unit,
    onCopy: () -> Unit,
    onRetry: () -> Unit,
    renderMarkdown: Boolean = false,
) {
    val x = Aipb.extra
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                val line = 1.dp.toPx()
                drawLine(
                    brush = Brush.verticalGradient(listOf(x.mint.copy(alpha = 0.85f), x.mint.copy(alpha = 0f))),
                    start = Offset(line, 0f),
                    end = Offset(line, size.height),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            .padding(start = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SelectionContainer {
            if (renderMarkdown) {
                MarkdownText(text)
            } else {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        // Actions row (Copy / Replace / Retry)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(onClick = onCopy) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp), tint = x.cyan)
                Box(Modifier.size(6.dp))
                Text("Copy", style = MaterialTheme.typography.labelMedium, color = x.cyan)
            }

            if (canReplace) {
                TextButton(onClick = onReplace) {
                    Icon(
                        Icons.Outlined.FindReplace,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Box(Modifier.size(6.dp))
                    Text(
                        "Replace",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            TextButton(onClick = onRetry) {
                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp), tint = x.amber)
                Box(Modifier.size(6.dp))
                Text("Retry", style = MaterialTheme.typography.labelMedium, color = x.amber)
            }
        }
    }
}

@Composable
private fun SelectionPreview(text: String, readOnly: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Panel(accent = AipbAccent.Violet) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Outlined.FormatQuote, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(text, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(
            text = if (readOnly) "${text.length} characters · read-only field, results can be copied" else "${text.length} characters",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** State of the Tune button that shows/hides the modifier row (null = this bar has no modifiers, e.g. chat mode). */
private class ModifierBarState(val expanded: Boolean, val activeCount: Int, val onToggle: () -> Unit)

@Composable
private fun ActionBar(
    actions: List<PromptAction>,
    activeActionId: String?,
    onRun: (PromptAction) -> Unit,
    onEditActions: () -> Unit,
    modifierBar: ModifierBarState? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(actions, key = { it.id }) { action ->
                ActionChip(
                    label = action.label,
                    iconId = action.icon,
                    selected = action.id == activeActionId,
                    onClick = { onRun(action) },
                )
            }
            item(key = "edit-actions") { TextAction("Edit actions", onClick = onEditActions) }
        }
        if (modifierBar != null) {
            ToggleIconButton(
                icon = Icons.Outlined.Tune,
                label = "Modifiers",
                checked = modifierBar.expanded || modifierBar.activeCount > 0,
                onClick = modifierBar.onToggle,
                stateText = if (modifierBar.activeCount > 0) "${modifierBar.activeCount} on" else null,
            )
        }
    }
}

/** One toggle chip per modifier. They change the NEXT run (and every run after it) until switched off. */
@Composable
private fun ModifierRow(modifiers: List<PromptModifier>, active: Set<String>, onToggle: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            "Modifiers adjust every action you run next, including your own instruction.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(modifiers, key = { it.key }) { modifier ->
                ActionChip(
                    label = modifier.label,
                    iconId = modifier.icon,
                    selected = modifier.key in active,
                    onClick = { onToggle(modifier.key) },
                    toggle = true,
                )
            }
        }
    }
}

@Composable
private fun LoadingBlock(onStop: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Panel { SkeletonLines() }
        TextAction("Stop", onClick = onStop)
    }
}

@Composable
private fun ResultBlock(
    result: EditUiState.Result,
    canReplace: Boolean,
    /** Tell the person why there is no Replace button (the app the text came from marked it read-only). */
    replaceBlockedByApp: Boolean,
    onReplace: () -> Unit,
    onCopy: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel(accent = AipbAccent.Violet) {
            Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                val diff = result.diff
                if (diff != null) {
                    DiffText(diff)
                } else {
                    SelectionContainer {
                        Text(result.text, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            val status = if (result.diff != null) {
                val changes = WordDiff.changeCount(result.diff)
                (if (changes == 1) "1 change" else "$changes changes") + " · ${result.text.length} chars"
            } else {
                "${result.text.length} chars"
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Check, contentDescription = null, tint = Aipb.extra.success, modifier = Modifier.size(18.dp))
                Text(status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        if (canReplace) {
            PrimaryButton("Replace selection", onClick = onReplace, modifier = Modifier.fillMaxWidth(), iconId = "check")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SecondaryButton("Copy", onClick = onCopy, icon = AipbIcons.Copy, modifier = Modifier.weight(1f), accent = AipbAccent.Cyan)
                SecondaryButton("Retry", onClick = onRetry, icon = AipbIcons.Retry, modifier = Modifier.weight(1f), accent = AipbAccent.Amber)
            }
        } else {
            if (replaceBlockedByApp) ReadOnlyNote()
            PrimaryButton("Copy", onClick = onCopy, modifier = Modifier.fillMaxWidth(), iconId = null)
            SecondaryButton("Retry", onClick = onRetry, icon = AipbIcons.Retry, modifier = Modifier.fillMaxWidth(), accent = AipbAccent.Amber)
        }
    }
}
