package com.aipromptbridge.feature.history

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aipromptbridge.AppContainer
import com.aipromptbridge.core.history.HistoryFilter
import com.aipromptbridge.core.history.HistoryKind
import com.aipromptbridge.core.history.HistoryQuery
import com.aipromptbridge.designsystem.Aipb
import com.aipromptbridge.designsystem.AipbAccent
import com.aipromptbridge.designsystem.AipbIcons
import com.aipromptbridge.designsystem.AipbShape
import com.aipromptbridge.designsystem.AipbSurface
import com.aipromptbridge.designsystem.AipbTextField
import com.aipromptbridge.designsystem.AipbTopBar
import com.aipromptbridge.designsystem.ChoiceChip
import com.aipromptbridge.designsystem.ConfirmDialog
import com.aipromptbridge.designsystem.GlassRow
import com.aipromptbridge.designsystem.GlowEmblem
import com.aipromptbridge.designsystem.IconChip
import com.aipromptbridge.designsystem.RowDivider
import com.aipromptbridge.designsystem.SectionHeader
import com.aipromptbridge.designsystem.TextAction

/** Everything the History list can ask for; the screen itself holds no logic (Settings uses the same pattern). */
class HistoryCallbacks(
    val onBack: () -> Unit,
    val onQueryChange: (String) -> Unit,
    val onFilterChange: (HistoryFilter) -> Unit,
    val onFavoritesOnlyChange: (Boolean) -> Unit,
    val onClearFilters: () -> Unit,
    val onOpen: (HistoryRowUi) -> Unit,
    val onToggleFavorite: (HistoryRowUi) -> Unit,
    val onDelete: (String) -> Unit,
    val onClearAll: () -> Unit,
)

/**
 * Stateless History list: search field, filter chips, entries grouped by day, per-row favourite and delete, and a
 * "Clear" action. Previewable; behaviour arrives through [callbacks].
 */
@Composable
fun HistoryContent(
    query: HistoryQuery,
    list: HistoryListUiState,
    historyEnabled: Boolean,
    callbacks: HistoryCallbacks,
) {
    var showClearAll by rememberSaveable { mutableStateOf(false) }
    var pendingDeleteId by rememberSaveable { mutableStateOf<String?>(null) }

    AipbSurface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            AipbTopBar(
                title = "History",
                onBack = callbacks.onBack,
                actions = {
                    if (list.totalCount > 0) TextAction("Clear", onClick = { showClearAll = true }, destructive = true)
                },
            )
            when {
                list.loading -> Unit
                list.totalCount == 0 -> EmptyHistory(historyEnabled)
                else -> {
                    SearchField(value = query.text, onValueChange = callbacks.onQueryChange)
                    FilterRow(query = query, list = list, callbacks = callbacks)
                    if (list.sections.isEmpty()) {
                        NoMatches(onClearFilters = callbacks.onClearFilters)
                    } else {
                        HistoryList(
                            sections = list.sections,
                            callbacks = callbacks,
                            onAskDelete = { pendingDeleteId = it },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }

    if (showClearAll) {
        ConfirmDialog(
            title = CLEAR_HISTORY_TITLE,
            message = CLEAR_HISTORY_MESSAGE,
            confirmLabel = "Clear",
            onConfirm = {
                showClearAll = false
                callbacks.onClearAll()
            },
            onDismiss = { showClearAll = false },
        )
    }
    val deleteId = pendingDeleteId
    if (deleteId != null) {
        ConfirmDialog(
            title = "Delete this entry?",
            message = "It will be removed from History. This cannot be undone.",
            confirmLabel = "Delete",
            onConfirm = {
                pendingDeleteId = null
                callbacks.onDelete(deleteId)
            },
            onDismiss = { pendingDeleteId = null },
        )
    }
}

@Composable
private fun SearchField(value: String, onValueChange: (String) -> Unit) {
    val focus = LocalFocusManager.current
    AipbTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        placeholder = { Text("Search history", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(AipbIcons.Search, contentDescription = null) },
        trailingIcon = {
            if (value.isNotEmpty()) {
                IconButton(onClick = { onValueChange("") }) { Icon(AipbIcons.Close, contentDescription = "Clear search") }
            }
        },
        singleLine = true,
        shape = AipbShape.Pill,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
    )
}

/** All / Text / Snip / Chats (one of them is always chosen) plus an independent Favorites switch. */
@Composable
private fun FilterRow(query: HistoryQuery, list: HistoryListUiState, callbacks: HistoryCallbacks) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (filter in HistoryFilter.entries) {
            ChoiceChip(
                label = "${filterLabel(filter)} ${list.countFor(filter)}",
                selected = query.filter == filter,
                onClick = { callbacks.onFilterChange(filter) },
                accent = filterAccent(filter),
            )
        }
        ChoiceChip(
            label = "Favorites",
            selected = query.favoritesOnly,
            icon = if (query.favoritesOnly) AipbIcons.StarFilled else AipbIcons.Star,
            toggle = true,
            onClick = { callbacks.onFavoritesOnlyChange(!query.favoritesOnly) },
            accent = AipbAccent.Amber,
        )
    }
}

@Composable
private fun HistoryList(
    sections: List<HistorySectionUi>,
    callbacks: HistoryCallbacks,
    onAskDelete: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
        for (section in sections) {
            item(key = "header:${section.bucket}") { SectionHeader(section.label, accent = AipbAccent.Amber) }
            items(section.rows, key = { it.id }) { row ->
                HistoryRow(
                    row = row,
                    onOpen = { callbacks.onOpen(row) },
                    onToggleFavorite = { callbacks.onToggleFavorite(row) },
                    onDelete = { onAskDelete(row.id) },
                )
                RowDivider()
            }
        }
    }
}

@Composable
private fun HistoryRow(row: HistoryRowUi, onOpen: () -> Unit, onToggleFavorite: () -> Unit, onDelete: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = kindAccent(row.kind)
    GlassRow(
        accent = accent,
        onClick = onOpen,
        onClickLabel = "Open",
        contentPadding = PaddingValues(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
    ) {
        IconChip(kindIcon(row.kind), accent)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.title, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (row.preview.isNotEmpty()) {
                Text(
                    row.preview,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(row.meta, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, maxLines = 1)
        }
        // The state is carried by the glyph (outline vs solid) and TalkBack's "checked", not by colour alone.
        IconToggleButton(checked = row.isFavorite, onCheckedChange = { onToggleFavorite() }) {
            Icon(
                imageVector = if (row.isFavorite) AipbIcons.StarFilled else AipbIcons.Star,
                contentDescription = "Favorite",
                tint = if (row.isFavorite) Aipb.extra.amber else colors.onSurfaceVariant,
            )
        }
        IconButton(onClick = onDelete) { Icon(AipbIcons.Delete, contentDescription = "Delete", tint = colors.onSurfaceVariant) }
    }
}

@Composable
private fun EmptyHistory(historyEnabled: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        GlowEmblem(AipbIcons.History, AipbAccent.Amber)
        Text(
            "No history yet. Results from Text Edit and Snip & Ask, and your saved chats, show up here.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (!historyEnabled) {
            Text(
                "Saving is switched off, so new results are not kept. You can turn it on in Settings.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun NoMatches(onClearFilters: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        GlowEmblem(AipbIcons.Search, AipbAccent.Cyan, diameter = 112.dp)
        Text(
            "Nothing matches. Try other words, or remove a filter.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        TextAction("Clear search and filters", onClick = onClearFilters)
    }
}

/** Colour = kind of entry: violet text edits, cyan snips, mint chats (same hues as everywhere else in the app). */
private fun kindAccent(kind: HistoryKind): AipbAccent = when (kind) {
    HistoryKind.TEXT -> AipbAccent.Violet
    HistoryKind.SNIP -> AipbAccent.Cyan
    HistoryKind.CHAT -> AipbAccent.Mint
}

private fun filterAccent(filter: HistoryFilter): AipbAccent? = when (filter) {
    HistoryFilter.ALL -> null
    HistoryFilter.TEXT -> AipbAccent.Violet
    HistoryFilter.SNIP -> AipbAccent.Cyan
    HistoryFilter.CHAT -> AipbAccent.Mint
}

private fun kindIcon(kind: HistoryKind): ImageVector = when (kind) {
    HistoryKind.TEXT -> AipbIcons.TextSelection
    HistoryKind.SNIP -> AipbIcons.Snip
    HistoryKind.CHAT -> AipbIcons.Chat
}

/** Connects [HistoryContent] to its ViewModel and the settings. [onOpen] starts the detail screen (the Activity owns that). */
@Composable
fun HistoryScreen(
    container: AppContainer,
    viewModel: HistoryListViewModel,
    onBack: () -> Unit,
    onOpen: (HistoryRowUi) -> Unit,
) {
    val query by viewModel.query.collectAsStateWithLifecycle()
    val list by viewModel.list.collectAsStateWithLifecycle()
    val settings by container.settingsStore.settings.collectAsStateWithLifecycle()

    HistoryContent(
        query = query,
        list = list,
        historyEnabled = settings.historyEnabled,
        callbacks = HistoryCallbacks(
            onBack = onBack,
            onQueryChange = viewModel::onQueryChange,
            onFilterChange = viewModel::onFilterChange,
            onFavoritesOnlyChange = viewModel::onFavoritesOnlyChange,
            onClearFilters = viewModel::onClearFilters,
            onOpen = onOpen,
            onToggleFavorite = { row -> viewModel.onFavoriteChange(row.id, !row.isFavorite) },
            onDelete = viewModel::onDelete,
            onClearAll = viewModel::onClearAll,
        ),
    )
}
