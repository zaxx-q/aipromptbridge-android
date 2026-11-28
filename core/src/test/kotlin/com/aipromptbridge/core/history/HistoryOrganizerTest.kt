package com.aipromptbridge.core.history

import com.aipromptbridge.core.tool.ToolId
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HistoryOrganizerTest {
    private val jakarta = ZoneId.of("Asia/Jakarta") // UTC+7, no daylight saving
    private val newYork = ZoneId.of("America/New_York")

    /** "Now" is Friday 2026-11-27 17:00 in Jakarta. */
    private val nowJakarta: Instant = Instant.ofEpochMilli(millisAt("2026-11-27T17:00:00", jakarta))

    private fun text(id: Long, createdAt: Long, label: String = "Fix Grammar", output: String = "out $id") =
        HistoryItem.fromRecord(record(id, createdAt = createdAt, label = label, output = output))!!

    private fun snip(id: Long, createdAt: Long) =
        HistoryItem.fromRecord(record(id, createdAt = createdAt, tool = ToolId.SNIP, label = "Quick Extract"))!!

    private fun chat(id: Long, updatedAt: Long) = ChatItem.from(session(id, updatedAt = updatedAt))!!

    private fun ids(items: List<HistoryItem>) = items.map { it.id }

    // ---- filter

    @Test
    fun filterChipsSelectOneKindEach() {
        val items = listOf(text(1, 10), snip(2, 20), chat(3, 30), text(4, 40))

        fun idsFor(filter: HistoryFilter) = ids(HistoryOrganizer.select(items, HistoryQuery(filter = filter)))

        assertEquals(listOf("record:4", "chat:3", "record:2", "record:1"), idsFor(HistoryFilter.ALL))
        assertEquals(listOf("record:4", "record:1"), idsFor(HistoryFilter.TEXT))
        assertEquals(listOf("record:2"), idsFor(HistoryFilter.SNIP))
        assertEquals(listOf("chat:3"), idsFor(HistoryFilter.CHAT))
    }

    @Test
    fun favoritesOnlyKeepsJustTheStarredEntriesAndCombinesWithTheKindFilter() {
        val items = listOf(
            text(1, 10).withFavorite(true),
            text(2, 20),
            snip(3, 30).withFavorite(true),
        )
        assertEquals(listOf("record:3", "record:1"), ids(HistoryOrganizer.select(items, HistoryQuery(favoritesOnly = true))))
        assertEquals(
            listOf("record:1"),
            ids(HistoryOrganizer.select(items, HistoryQuery(filter = HistoryFilter.TEXT, favoritesOnly = true))),
        )
    }

    @Test
    fun searchNarrowsAndCombinesWithTheOtherFilters() {
        val items = listOf(
            text(1, 10, label = "Fix Grammar", output = "Meeting moved to Friday"),
            text(2, 20, label = "Summarize", output = "Friday meeting notes"),
            snip(3, 30),
        )
        assertEquals(listOf("record:2", "record:1"), ids(HistoryOrganizer.select(items, HistoryQuery(text = "friday"))))
        assertEquals(listOf("record:2"), ids(HistoryOrganizer.select(items, HistoryQuery(text = "friday summarize"))))
        assertEquals(emptyList(), ids(HistoryOrganizer.select(items, HistoryQuery(text = "friday", filter = HistoryFilter.SNIP))))
    }

    // ---- ordering

    @Test
    fun resultIsNewestFirstWhateverTheInputOrder() {
        val items = listOf(text(1, 300), chat(2, 100), snip(3, 500), text(4, 200))
        assertEquals(listOf("record:3", "record:1", "record:4", "chat:2"), ids(HistoryOrganizer.select(items, HistoryQuery())))
    }

    @Test
    fun itemsWithTheSameTimestampKeepTheirInputOrder() {
        val items = listOf(text(2, 100), text(1, 100))
        assertEquals(listOf("record:2", "record:1"), ids(HistoryOrganizer.select(items, HistoryQuery())))
    }

    // ---- grouping by day

    @Test
    fun groupsIntoTodayYesterdayAndEarlierInThatOrder() {
        val items = listOf(
            text(1, millisAt("2026-11-27T09:00:00", jakarta)), // today
            text(2, millisAt("2026-11-26T23:30:00", jakarta)), // yesterday
            text(3, millisAt("2026-11-20T12:00:00", jakarta)), // earlier
            text(4, millisAt("2026-11-27T16:59:00", jakarta)), // today
            text(5, millisAt("2026-01-01T00:00:00", jakarta)), // earlier
        )
        val sections = HistoryOrganizer.organize(items, HistoryQuery(), nowJakarta, jakarta)

        assertEquals(listOf(DayBucket.TODAY, DayBucket.YESTERDAY, DayBucket.EARLIER), sections.map { it.bucket })
        assertEquals(listOf("record:4", "record:1"), ids(sections[0].items))
        assertEquals(listOf("record:2"), ids(sections[1].items))
        assertEquals(listOf("record:3", "record:5"), ids(sections[2].items))
    }

    @Test
    fun emptyBucketsAreLeftOut() {
        val onlyEarlier = listOf(text(1, millisAt("2026-10-01T10:00:00", jakarta)))
        assertEquals(listOf(DayBucket.EARLIER), HistoryOrganizer.organize(onlyEarlier, HistoryQuery(), nowJakarta, jakarta).map { it.bucket })
        assertEquals(emptyList(), HistoryOrganizer.organize(emptyList(), HistoryQuery(), nowJakarta, jakarta))
    }

    @Test
    fun theDayBoundaryIsLocalMidnightNotUtcMidnight() {
        // 2026-11-26T20:00Z is 03:00 on the 27th in Jakarta (today there) but still the 26th, i.e. yesterday, in New York.
        val instant = Instant.parse("2026-11-26T20:00:00Z").toEpochMilli()
        val items = listOf(text(1, instant))

        val inJakarta = HistoryOrganizer.groupByDay(items, nowJakarta, jakarta)
        assertEquals(DayBucket.TODAY, inJakarta.single().bucket)

        val inNewYork = HistoryOrganizer.groupByDay(items, nowJakarta, newYork)
        // "now" in New York is 2026-11-27 05:00, so the 26th 15:00 local is yesterday.
        assertEquals(DayBucket.YESTERDAY, inNewYork.single().bucket)
    }

    @Test
    fun justBeforeAndJustAfterLocalMidnight() {
        val items = listOf(
            text(1, millisAt("2026-11-27T00:00:00", jakarta)), // first instant of today
            text(2, millisAt("2026-11-26T23:59:59", jakarta)), // last second of yesterday
            text(3, millisAt("2026-11-25T23:59:59", jakarta)), // last second of the day before yesterday
        )
        val byId = HistoryOrganizer.groupByDay(items, nowJakarta, jakarta)
            .flatMap { section -> section.items.map { it.id to section.bucket } }
            .toMap()
        assertEquals(DayBucket.TODAY, byId["record:1"])
        assertEquals(DayBucket.YESTERDAY, byId["record:2"])
        assertEquals(DayBucket.EARLIER, byId["record:3"])
    }

    @Test
    fun yesterdayStillWorksAcrossADaylightSavingChange() {
        // New York left daylight saving on 2026-11-01 (a 25-hour day). 2026-11-02 12:00 is "now"; Nov 1 10:00 is yesterday.
        val now = Instant.ofEpochMilli(millisAt("2026-11-02T12:00:00", newYork))
        val items = listOf(
            text(1, millisAt("2026-11-01T10:00:00", newYork)),
            text(2, millisAt("2026-10-31T23:30:00", newYork)),
        )
        val byId = HistoryOrganizer.groupByDay(items, now, newYork)
            .flatMap { section -> section.items.map { it.id to section.bucket } }
            .toMap()
        assertEquals(DayBucket.YESTERDAY, byId["record:1"])
        assertEquals(DayBucket.EARLIER, byId["record:2"])
    }

    @Test
    fun aTimestampInTheFutureCountsAsTodayInsteadOfVanishing() {
        val items = listOf(text(1, millisAt("2027-03-01T10:00:00", jakarta)))
        assertEquals(DayBucket.TODAY, HistoryOrganizer.groupByDay(items, nowJakarta, jakarta).single().bucket)
    }

    @Test
    fun organizeAppliesTheQueryBeforeGrouping() {
        val items = listOf(
            text(1, millisAt("2026-11-27T09:00:00", jakarta), output = "keep me"),
            text(2, millisAt("2026-11-20T09:00:00", jakarta), output = "other"),
            snip(3, millisAt("2026-11-26T09:00:00", jakarta)),
        )
        val sections = HistoryOrganizer.organize(items, HistoryQuery(text = "keep"), nowJakarta, jakarta)
        assertEquals(listOf(DayBucket.TODAY), sections.map { it.bucket })
        assertEquals(listOf("record:1"), ids(sections.single().items))
    }

    // ---- counts and query

    @Test
    fun countByKindOmitsKindsWithNoEntries() {
        val counts = HistoryOrganizer.countByKind(listOf(text(1, 1), text(2, 2), chat(3, 3)))
        assertEquals(mapOf(HistoryKind.TEXT to 2, HistoryKind.CHAT to 1), counts)
    }

    @Test
    fun aQueryIsUnfilteredOnlyWhenNothingNarrowsIt() {
        assertTrue(HistoryQuery().isUnfiltered)
        assertTrue(HistoryQuery(text = "  ").isUnfiltered)
        assertFalse(HistoryQuery(text = "x").isUnfiltered)
        assertFalse(HistoryQuery(filter = HistoryFilter.CHAT).isUnfiltered)
        assertFalse(HistoryQuery(favoritesOnly = true).isUnfiltered)
    }
}
