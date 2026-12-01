package com.aipromptbridge.core.http

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SseParserTest {
    private fun parse(vararg chunks: String): List<SseEvent> {
        val parser = SseParser()
        return chunks.flatMap { parser.feed(it) }
    }

    private val stream = "event: a\ndata: one\n\n: keep-alive\ndata: two\ndata: lines\n\nid: 7\ndata: {\"k\":\"v: w\"}\n\n"
    private val expected = listOf(
        SseEvent("a", "one"),
        SseEvent(null, "two\nlines"),
        SseEvent(null, "{\"k\":\"v: w\"}", "7"),
    )

    @Test
    fun readsEventsAndJoinsMultipleDataLines() {
        assertEquals(expected, parse(stream))
    }

    @Test
    fun theResultDoesNotDependOnWhereTheNetworkCutTheText() {
        // Every single cut position, then one character at a time, then every size from 1 to 9.
        for (cut in 0..stream.length) {
            assertEquals(expected, parse(stream.substring(0, cut), stream.substring(cut)), "cut at $cut")
        }
        assertEquals(expected, parse(*stream.map { it.toString() }.toTypedArray()))
        for (size in 1..9) assertEquals(expected, parse(*stream.chunked(size).toTypedArray()), "pieces of $size")
    }

    @Test
    fun acceptsCrLfAndLoneCrLineEndings() {
        assertEquals(listOf(SseEvent(null, "x")), parse("data: x\r\n\r\n"))
        assertEquals(listOf(SseEvent(null, "x")), parse("data: x\r\r"))
        assertEquals(listOf(SseEvent("e", "x")), parse("event: e\rdata: x\r\r"))
    }

    @Test
    fun aCrLfPairSplitBetweenTwoChunksIsOneLineEnd() {
        // If the LF were taken as a second line end, it would be an extra blank line: a phantom dispatch.
        assertEquals(listOf(SseEvent(null, "a"), SseEvent(null, "b")), parse("data: a\r", "\n\r", "\ndata: b\r\n\r\n"))
        assertEquals(listOf(SseEvent(null, "a")), parse("data: a\r\n\r", "\n"))
    }

    @Test
    fun aCrLfPairCutInTheMiddleOfAnEventDoesNotSplitTheEvent() {
        // The phantom blank line a mis-read LF would add shows up only INSIDE an event: two data lines must stay one event.
        assertEquals(listOf(SseEvent(null, "x\ny")), parse("data: x\r", "\ndata: y\r\n\r\n"))
        assertEquals(listOf(SseEvent("e", "x\ny")), parse("event: e\r", "\ndata: x\r", "\ndata: y\r", "\n\r", "\n"))
    }

    @Test
    fun commentsAreIgnored() {
        assertEquals(emptyList(), parse(": OPENROUTER PROCESSING\n\n"))
        assertEquals(listOf(SseEvent(null, "x")), parse(": hello\ndata: x\n: again\n\n"))
    }

    @Test
    fun onlyOneSpaceAfterTheColonIsDropped() {
        assertEquals(listOf(SseEvent(null, " x")), parse("data:  x\n\n"))
        assertEquals(listOf(SseEvent(null, "x")), parse("data:x\n\n"))
        assertEquals(listOf(SseEvent(null, "a:b")), parse("data: a:b\n\n"))
    }

    @Test
    fun aFieldWithoutAColonIsAFieldWithAnEmptyValue() {
        assertEquals(listOf(SseEvent(null, "")), parse("data\n\n"))
    }

    @Test
    fun aBlankLineWithoutDataDispatchesNothingAndForgetsTheEventName() {
        assertEquals(emptyList(), parse("event: ping\n\n"))
        // The name of the dropped event must not leak into the next one.
        assertEquals(listOf(SseEvent(null, "x")), parse("event: ping\n\ndata: x\n\n"))
    }

    @Test
    fun anEventThatIsNotClosedByABlankLineIsNeverDispatched() {
        // The connection ended in the middle of it: it may be half a JSON document.
        assertEquals(listOf(SseEvent(null, "done")), parse("data: done\n\ndata: {\"cut\":"))
        assertEquals(emptyList(), parse("data: no-blank-line\n"))
    }

    @Test
    fun aLeadingByteOrderMarkIsDropped() {
        assertEquals(listOf(SseEvent(null, "x")), parse("﻿data: x\n\n"))
        assertEquals(listOf(SseEvent(null, "x")), parse("﻿", "data: x\n\n"))
    }

    @Test
    fun aSurrogatePairCutBetweenChunksComesOutWhole() {
        val smile = "😀"
        val events = parse("data: hi \uD83D", "\uDE00!\n\n")
        assertEquals(listOf(SseEvent(null, "hi $smile!")), events)
    }

    @Test
    fun saysWhetherTheBodyLooksLikeAnEventStream() {
        val sse = SseParser().also { it.feed("data: x\n\n") }
        assertTrue(sse.sawField)
        // A plain JSON body (a server that ignored the stream request) has no SSE field lines.
        val json = SseParser().also { it.feed("{\n  \"choices\": []\n}\n") }
        assertFalse(json.sawField)
        // Comments alone are not fields.
        val comment = SseParser().also { it.feed(": hi\n\n") }
        assertFalse(comment.sawField)
    }
}
