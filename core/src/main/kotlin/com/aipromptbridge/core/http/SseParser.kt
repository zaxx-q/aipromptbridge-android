package com.aipromptbridge.core.http

/** One dispatched server-sent event. [event] is null when the stream did not name it (the SSE default type is "message"). */
data class SseEvent(val event: String?, val data: String, val id: String? = null)

/**
 * Incremental parser for `text/event-stream` (the WHATWG "Server-sent events" format all three providers use).
 *
 * Feed it text in whatever pieces the network delivered; it returns the events that became complete. Nothing about the
 * pieces matters: a line, a `\r\n` pair, a field name or a UTF-16 surrogate pair may be cut anywhere between two calls.
 *
 * Rules implemented (per the spec):
 *  - Lines end with `\n`, `\r` or `\r\n`. A `\r` at the very end of a chunk is a complete terminator; a `\n` that follows
 *    it in the next chunk belongs to it and is skipped.
 *  - A blank line dispatches the event collected so far. Several `data:` lines are joined with `\n`.
 *  - `:` lines are comments (providers use them as keep-alives, e.g. OpenRouter's `: OPENROUTER PROCESSING`): ignored.
 *  - One space after the colon is not part of the value. A line without a colon is a field name with an empty value.
 *  - A blank line with no `data:` collected dispatches nothing (so `event: ping` alone is dropped, as in browsers).
 *  - `id:` and `retry:` are read but `retry` is ignored: reconnecting is not this app's business (a request is not safe to
 *    replay once text was shown), and `id` is only passed along.
 *  - A leading byte-order mark is dropped.
 *  - What is still pending when the stream ends (an event with no closing blank line) is NEVER dispatched: it may be cut
 *    in the middle of its JSON. There is deliberately no flush method.
 *
 * Not thread-safe: one parser per response, driven from one coroutine.
 */
class SseParser {
    private val line = StringBuilder()
    private val data = StringBuilder()
    private var eventName: String? = null
    private var eventId: String? = null
    private var hasData = false
    private var skipLineFeed = false
    private var atStart = true

    /** Whether any field line (comments excluded) was seen. Lets callers tell an SSE body from a plain JSON one. */
    var sawField: Boolean = false
        private set

    fun feed(chunk: String): List<SseEvent> {
        if (chunk.isEmpty()) return emptyList()
        var text = chunk
        if (atStart) {
            atStart = false
            text = text.removePrefix("\uFEFF")
        }
        val events = mutableListOf<SseEvent>()
        for (ch in text) {
            if (skipLineFeed) {
                skipLineFeed = false
                if (ch == '\n') continue
            }
            when (ch) {
                '\n' -> dispatchLine()?.let(events::add)
                '\r' -> {
                    skipLineFeed = true
                    dispatchLine()?.let(events::add)
                }
                else -> line.append(ch)
            }
        }
        return events
    }

    /** Handles one complete line. Returns the event when this line was the blank one that completes it. */
    private fun dispatchLine(): SseEvent? {
        val current = line.toString()
        line.setLength(0)

        if (current.isEmpty()) {
            val finished = if (hasData) SseEvent(eventName, data.toString().removeSuffix("\n"), eventId) else null
            data.setLength(0)
            hasData = false
            eventName = null
            return finished
        }
        if (current[0] == ':') return null

        val colon = current.indexOf(':')
        val field = if (colon < 0) current else current.substring(0, colon)
        var value = if (colon < 0) "" else current.substring(colon + 1)
        if (value.startsWith(" ")) value = value.substring(1)

        when (field) {
            "data" -> {
                sawField = true
                data.append(value).append('\n')
                hasData = true
            }
            "event" -> {
                sawField = true
                eventName = value.ifEmpty { null }
            }
            "id" -> {
                sawField = true
                if ('\u0000' !in value) eventId = value
            }
            "retry" -> sawField = true
        }
        return null
    }
}
