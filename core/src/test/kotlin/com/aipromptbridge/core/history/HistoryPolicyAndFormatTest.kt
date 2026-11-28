package com.aipromptbridge.core.history

import java.time.ZoneId
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class HistoryPolicyAndFormatTest {

    // ---- policy

    @Test
    fun invalidCapsCannotBeConstructed() {
        assertFailsWith<IllegalArgumentException> { HistoryPolicy(maxEntries = 0) }
        assertFailsWith<IllegalArgumentException> { HistoryPolicy(maxEntries = -5) }
        assertFailsWith<IllegalArgumentException> { HistoryPolicy(maxTextLength = 1) }
    }

    @Test
    fun textWithinTheCapIsReturnedUntouched() {
        val policy = HistoryPolicy(maxTextLength = 10)
        val text = "0123456789"
        assertSame(text, policy.clip(text))
        assertEquals("", policy.clip(""))
    }

    @Test
    fun longTextIsCutToExactlyTheCapIncludingTheEllipsis() {
        val policy = HistoryPolicy(maxTextLength = 10)
        val clipped = policy.clip("abcdefghijklmnopqrstuvwxyz")
        assertEquals(10, clipped.length)
        assertEquals("abcdefghi…", clipped)
    }

    @Test
    fun trailingWhitespaceBeforeTheCutIsNotKept() {
        assertEquals("one two…", HistoryPolicy(maxTextLength = 10).clip("one two    three"))
    }

    @Test
    fun aSurrogatePairIsNeverSplitAtTheCut() {
        // "😀" is two UTF-16 chars. Cap 5 -> 4 chars of text + "…"; the 4th char would be a lone high surrogate.
        val clipped = HistoryPolicy(maxTextLength = 5).clip("abc😀😀😀")
        assertEquals("abc…", clipped)
        assertTrue(clipped.none { Character.isSurrogate(it) })
    }

    @Test
    fun clippingADraftClipsEveryTextFieldAndNothingElse() {
        val policy = HistoryPolicy(maxTextLength = 8)
        val long = "x".repeat(100)
        val clipped = policy.clip(draft(label = "Fix Grammar", input = long, output = long, instruction = long))
        assertEquals("xxxxxxx…", clipped.input)
        assertEquals("xxxxxxx…", clipped.output)
        assertEquals("xxxxxxx…", clipped.instruction)
        assertEquals("Fix Grammar", clipped.actionLabel)

        assertEquals(null, policy.clip(draft(instruction = null)).instruction)
    }

    // ---- format

    @Test
    fun previewCollapsesWhitespaceAndLineBreaks() {
        assertEquals("one two three", HistoryFormat.preview("  one\n\ntwo \t three \n"))
        assertEquals("", HistoryFormat.preview("   \n "))
    }

    @Test
    fun previewCutsLongTextAndMarksTheCut() {
        val preview = HistoryFormat.preview("word ".repeat(100), maxChars = 20)
        assertEquals(20, preview.length)
        assertTrue(preview.endsWith("…"))
        assertEquals("short", HistoryFormat.preview("short", maxChars = 20))
        assertEquals("exactly twenty chars", HistoryFormat.preview("exactly twenty chars", maxChars = 20))
    }

    @Test
    fun previewDoesNotSplitASurrogatePair() {
        val preview = HistoryFormat.preview("ab😀😀😀", maxChars = 4)
        assertTrue(preview.none { Character.isSurrogate(it) })
        assertTrue(preview.endsWith("…"))
    }

    @Test
    fun rowTimestampShowsTheClockForRecentDaysAndTheDateForOlderOnes() {
        val zone = ZoneId.of("Asia/Jakarta")
        val timestamp = millisAt("2026-11-27T13:05:00", zone)

        val today = HistoryFormat.rowTimestamp(timestamp, DayBucket.TODAY, zone, Locale.GERMANY)
        assertEquals("13:05", today)

        val earlier = HistoryFormat.rowTimestamp(timestamp, DayBucket.EARLIER, zone, Locale.GERMANY)
        assertTrue("2026" in earlier, earlier)
        assertFalse(":" in earlier, earlier)
    }

    @Test
    fun dateTimeUsesTheGivenZoneNotTheMachineZone() {
        val timestamp = millisAt("2026-11-27T13:05:00", ZoneId.of("Asia/Jakarta"))
        val inJakarta = HistoryFormat.dateTime(timestamp, ZoneId.of("Asia/Jakarta"), Locale.GERMANY)
        val inUtc = HistoryFormat.dateTime(timestamp, ZoneId.of("UTC"), Locale.GERMANY)
        assertTrue("13:05" in inJakarta, inJakarta)
        assertTrue("06:05" in inUtc, inUtc)
        assertTrue("2026" in inJakarta)
    }
}
