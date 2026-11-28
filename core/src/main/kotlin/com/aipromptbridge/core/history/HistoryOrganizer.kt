package com.aipromptbridge.core.history

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the History screen asks for: the search box, the filter chips and the favourites toggle. */
data class HistoryQuery(
    val text: String = "",
    val filter: HistoryFilter = HistoryFilter.ALL,
    val favoritesOnly: Boolean = false,
) {
    /** True when nothing narrows the list, so an empty result means "no history" rather than "no match". */
    val isUnfiltered: Boolean get() = text.isBlank() && filter == HistoryFilter.ALL && !favoritesOnly
}

/** Calendar-day groups of the list, newest first. Declaration order IS display order. */
enum class DayBucket { TODAY, YESTERDAY, EARLIER }

data class HistorySection(val bucket: DayBucket, val items: List<HistoryItem>)

/**
 * Pure functions that turn the unified item list into what the screen shows. No state, no clock and no time zone of
 * its own: "now" and the zone are parameters, so tests can pin both and a device that changes time zone is still right.
 */
object HistoryOrganizer {

    /** Applies the filter chip, the favourites toggle and the search text, newest first. */
    fun select(items: List<HistoryItem>, query: HistoryQuery): List<HistoryItem> =
        items
            .filter { query.filter.accepts(it.kind) }
            .filter { !query.favoritesOnly || it.isFavorite }
            .filter { it.matches(query.text) }
            .sortedByDescending { it.timestamp }

    /**
     * Groups [items] (already in display order) by calendar day relative to [now] in [zone]. Buckets with no entries are
     * omitted, and the order inside a bucket is kept.
     */
    fun groupByDay(items: List<HistoryItem>, now: Instant, zone: ZoneId): List<HistorySection> {
        val today = now.atZone(zone).toLocalDate()
        return items
            .groupBy { bucketOf(it.timestamp, today, zone) }
            .map { (bucket, inBucket) -> HistorySection(bucket, inBucket) }
            .sortedBy { it.bucket }
    }

    /** [select] followed by [groupByDay]: the whole pipeline behind the History list. */
    fun organize(items: List<HistoryItem>, query: HistoryQuery, now: Instant, zone: ZoneId): List<HistorySection> =
        groupByDay(select(items, query), now, zone)

    /** How many entries of each kind, e.g. for an empty-state hint. Kinds with no entries are absent from the map. */
    fun countByKind(items: List<HistoryItem>): Map<HistoryKind, Int> =
        items.groupingBy { it.kind }.eachCount()

    /** A timestamp in the future (clock change, imported data) counts as today instead of vanishing. */
    internal fun bucketOf(timestamp: Long, today: LocalDate, zone: ZoneId): DayBucket {
        val day = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
        return when {
            !day.isBefore(today) -> DayBucket.TODAY
            day == today.minusDays(1) -> DayBucket.YESTERDAY
            else -> DayBucket.EARLIER
        }
    }
}
