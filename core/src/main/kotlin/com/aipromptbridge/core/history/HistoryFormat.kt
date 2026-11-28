package com.aipromptbridge.core.history

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Text helpers for showing history. Pure, with the zone and locale passed in so results do not depend on the machine. */
object HistoryFormat {

    /**
     * A one-line preview: all whitespace (including line breaks) collapsed to single spaces and the text cut to at most
     * [maxChars] characters, ending in "…" when something was cut.
     */
    fun preview(text: String, maxChars: Int = 140): String {
        require(maxChars > 1) { "maxChars must be at least 2" }
        val oneLine = text.trim().replace(Regex("\\s+"), " ")
        if (oneLine.length <= maxChars) return oneLine
        var end = maxChars - 1
        if (end > 0 && Character.isHighSurrogate(oneLine[end - 1])) end--
        return oneLine.substring(0, end).trimEnd() + "…"
    }

    /** Short clock time for rows under "Today" / "Yesterday" ("13:05"), a short date for older ones. */
    fun rowTimestamp(timestamp: Long, bucket: DayBucket, zone: ZoneId, locale: Locale): String {
        val style = if (bucket == DayBucket.EARLIER) FormatStyle.MEDIUM else FormatStyle.SHORT
        val formatter = if (bucket == DayBucket.EARLIER) {
            DateTimeFormatter.ofLocalizedDate(style)
        } else {
            DateTimeFormatter.ofLocalizedTime(style)
        }
        return formatter.withLocale(locale).withZone(zone).format(Instant.ofEpochMilli(timestamp))
    }

    /** Full date and time for the detail screen. */
    fun dateTime(timestamp: Long, zone: ZoneId, locale: Locale): String =
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
            .withLocale(locale)
            .withZone(zone)
            .format(Instant.ofEpochMilli(timestamp))
}
