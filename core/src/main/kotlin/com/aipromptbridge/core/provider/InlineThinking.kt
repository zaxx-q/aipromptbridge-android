package com.aipromptbridge.core.provider

/** Removes inline "thinking" blocks some OpenAI-compatible models emit (e.g. <think>...</think>). */
object InlineThinking {
    private val options = setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    internal val TAG_NAMES = listOf("think", "thinking", "thought", "reasoning")
    private val blocks: List<Regex> = TAG_NAMES.map { Regex("<$it>.*?</$it>", options) }

    fun strip(text: String): String {
        var result = text
        for (block in blocks) {
            result = block.replace(result, "")
        }
        return result.trim()
    }
}

/**
 * The streaming twin of [InlineThinking.strip]: feed it the answer text as it arrives and it returns what may be shown now.
 *
 * A tag can be cut anywhere between two chunks (`"<thi"` + `"nk>..."`), so two things are held back:
 *  - text that could still turn out to be the start of an opening tag (a trailing `<`, `<th`, `<think`...). It is released
 *    as soon as the next characters rule the tag out, and by [finish] if the stream ends first;
 *  - everything inside a block, until its closing tag shows up. Thinking is never displayed, so nothing is lost by
 *    waiting, and holding it makes the result identical to the non-streaming one: a block that is never closed is
 *    plain text there (the regex needs both tags), so [finish] hands such a block back unchanged.
 *
 * Equivalence with [InlineThinking.strip] (apart from the final trim, which the caller applies to the whole answer) is
 * pinned by a test that splits sample answers at every position. It holds for blocks that do not cross each other;
 * `strip` removes the four tag names one after another, this filter in a single pass, so deliberately interleaved
 * `<thought>..<think>..</thought>..</think>` can differ. No real model does that.
 */
class InlineThinkingFilter {
    private val buffer = StringBuilder()
    private var closeTag: String? = null // non-null while inside a block
    private var scanFrom = 0

    /** Returns the text that is safe to show after adding [chunk]. May be empty. */
    fun feed(chunk: String): String {
        buffer.append(chunk)
        val out = StringBuilder()
        while (true) {
            val close = closeTag
            if (close == null) {
                if (!consumeOutside(out)) break
            } else {
                if (!consumeInside(close)) break
            }
        }
        return out.toString()
    }

    /** The stream ended. Returns what was still held back (see the class comment). */
    fun finish(): String {
        val rest = buffer.toString()
        buffer.setLength(0)
        closeTag = null
        scanFrom = 0
        return rest
    }

    /** Outside a block. Returns true when it made progress and there may be more to do. */
    private fun consumeOutside(out: StringBuilder): Boolean {
        val lt = buffer.indexOf("<")
        if (lt < 0) {
            out.append(buffer)
            buffer.setLength(0)
            return false
        }
        out.append(buffer, 0, lt)
        buffer.delete(0, lt)

        // buffer now starts with '<'.
        for (name in InlineThinking.TAG_NAMES) {
            val open = "<$name>"
            if (buffer.startsWith(open, ignoreCase = true)) {
                // Keep the opening tag in the buffer: an unclosed block must come back as it was.
                closeTag = "</$name>"
                scanFrom = open.length
                return true
            }
        }
        val couldBecomeATag = InlineThinking.TAG_NAMES.any { name ->
            val open = "<$name>"
            buffer.length < open.length && open.startsWith(buffer.toString(), ignoreCase = true)
        }
        if (couldBecomeATag) return false // wait for more text

        out.append('<')
        buffer.deleteAt(0)
        return true
    }

    /** Inside a block. Returns true when the block was closed and there may be more to do. */
    private fun consumeInside(close: String): Boolean {
        val at = buffer.indexOf(close, scanFrom, ignoreCase = true)
        if (at < 0) {
            // Next time, only look at the part that could still contain the start of the closing tag.
            scanFrom = maxOf(0, buffer.length - (close.length - 1))
            return false
        }
        buffer.delete(0, at + close.length)
        closeTag = null
        scanFrom = 0
        return true
    }

    private fun StringBuilder.startsWith(prefix: String, ignoreCase: Boolean): Boolean =
        length >= prefix.length && regionMatches(0, prefix, 0, prefix.length, ignoreCase)

    private fun StringBuilder.indexOf(needle: String, from: Int, ignoreCase: Boolean): Int {
        if (needle.isEmpty()) return from
        var i = from
        val last = length - needle.length
        while (i <= last) {
            if (regionMatches(i, needle, 0, needle.length, ignoreCase)) return i
            i++
        }
        return -1
    }

    private fun StringBuilder.regionMatches(thisOffset: Int, other: String, otherOffset: Int, length: Int, ignoreCase: Boolean): Boolean {
        for (k in 0 until length) {
            val a = this[thisOffset + k]
            val b = other[otherOffset + k]
            if (a != b && !(ignoreCase && a.equals(b, ignoreCase = true))) return false
        }
        return true
    }
}
