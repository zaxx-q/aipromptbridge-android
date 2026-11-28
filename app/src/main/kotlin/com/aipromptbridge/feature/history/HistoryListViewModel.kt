package com.aipromptbridge.feature.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.aipromptbridge.AppContainer
import com.aipromptbridge.core.history.DayBucket
import com.aipromptbridge.core.history.HistoryFilter
import com.aipromptbridge.core.history.HistoryFormat
import com.aipromptbridge.core.history.HistoryItem
import com.aipromptbridge.core.history.HistoryKind
import com.aipromptbridge.core.history.HistoryOrganizer
import com.aipromptbridge.core.history.HistoryQuery
import com.aipromptbridge.core.history.HistoryService
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One row of the list with every string already formatted, so the composable only draws. */
data class HistoryRowUi(
    val id: String,
    val kind: HistoryKind,
    val title: String,
    /** One-line start of the result (or of the question, when there is no result text). */
    val preview: String,
    /** "Text Edit · 13:05". */
    val meta: String,
    val isFavorite: Boolean,
)

data class HistorySectionUi(val bucket: DayBucket, val label: String, val rows: List<HistoryRowUi>)

data class HistoryListUiState(
    /** True until the first read of the stores finished. */
    val loading: Boolean = true,
    val sections: List<HistorySectionUi> = emptyList(),
    /** Entries that exist at all, before search and filters: tells "no history yet" from "nothing matches". */
    val totalCount: Int = 0,
    val countsByKind: Map<HistoryKind, Int> = emptyMap(),
) {
    /** How many entries a filter chip would show, whatever the current search says. */
    fun countFor(filter: HistoryFilter): Int = countsByKind.filterKeys { filter.accepts(it) }.values.sum()
}

/**
 * State and events of the History list. Reading the stores happens on [io]; searching, filtering and grouping on
 * [cpu]; the main thread only ever sets a query and receives finished state. Writes (favourite, delete, clear) go to
 * [io] too and make [HistoryService.changes] tick, which reloads the list.
 */
class HistoryListViewModel(
    private val history: HistoryService,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val cpu: CoroutineDispatcher = Dispatchers.Default,
    private val locale: () -> Locale = { Locale.getDefault() },
) : ViewModel() {

    private val queryState = MutableStateFlow(HistoryQuery())

    /** The search text and filters. Updated at once (the text field shows it), unlike [list] which follows a moment later. */
    val query: StateFlow<HistoryQuery> = queryState.asStateFlow()

    private val allItems = MutableStateFlow<List<HistoryItem>?>(null)

    val list: StateFlow<HistoryListUiState> =
        combine(allItems, queryState) { items, query -> buildState(items, query) }
            .flowOn(cpu)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), HistoryListUiState())

    init {
        viewModelScope.launch {
            history.changes.collect {
                allItems.value = withContext(io) { history.items() }
            }
        }
    }

    // ---- events ---------------------------------------------------------------------------------------------------

    fun onQueryChange(text: String) = queryState.update { it.copy(text = text) }

    fun onFilterChange(filter: HistoryFilter) = queryState.update { it.copy(filter = filter) }

    fun onFavoritesOnlyChange(favoritesOnly: Boolean) = queryState.update { it.copy(favoritesOnly = favoritesOnly) }

    fun onClearFilters() {
        queryState.value = HistoryQuery()
    }

    fun onFavoriteChange(id: String, favorite: Boolean) {
        viewModelScope.launch(io) { history.setFavorite(id, favorite) }
    }

    fun onDelete(id: String) {
        viewModelScope.launch(io) { history.delete(id) }
    }

    fun onClearAll() {
        viewModelScope.launch(io) { history.clear() }
    }

    /** Re-reads the stores, e.g. when coming back to the screen after a chat was saved elsewhere. Does not block. */
    fun reload() = history.refresh()

    // ---- building the state ---------------------------------------------------------------------------------------

    private fun buildState(items: List<HistoryItem>?, query: HistoryQuery): HistoryListUiState {
        if (items == null) return HistoryListUiState(loading = true)
        val zone = history.currentZone()
        val locale = locale()
        val sections = history.organize(items, query).map { section ->
            HistorySectionUi(
                bucket = section.bucket,
                label = bucketLabel(section.bucket),
                rows = section.items.map { rowOf(it, section.bucket, zone, locale) },
            )
        }
        return HistoryListUiState(
            loading = false,
            sections = sections,
            totalCount = items.size,
            countsByKind = HistoryOrganizer.countByKind(items),
        )
    }

    private fun rowOf(item: HistoryItem, bucket: DayBucket, zone: ZoneId, locale: Locale): HistoryRowUi {
        val time = HistoryFormat.rowTimestamp(item.timestamp, bucket, zone, locale)
        return HistoryRowUi(
            id = item.id,
            kind = item.kind,
            title = item.title,
            preview = HistoryFormat.preview(item.output.ifBlank { item.input }),
            meta = "${toolLabel(item)} · $time",
            isFavorite = item.isFavorite,
        )
    }

    private companion object {
        /** Keeps the state alive across a rotation, then stops reading when the screen has really gone. */
        const val STOP_TIMEOUT_MS = 5_000L
    }
}

class HistoryListViewModelFactory(private val container: AppContainer) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = HistoryListViewModel(container.history) as T
}
