package com.aipromptbridge.core.markdown

/** A run of text with one style. Adjacent runs always differ in style. */
data class MdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    /** Target of a link, always http(s) or mailto. */
    val link: String? = null,
)

sealed interface MdBlock {
    data class Paragraph(val spans: List<MdSpan>) : MdBlock
    data class Heading(val level: Int, val spans: List<MdSpan>) : MdBlock

    /** One list item. [marker] is the bullet "•" or the number as "3."; [depth] is 0 for a top-level item. */
    data class Item(val marker: String, val depth: Int, val spans: List<MdSpan>) : MdBlock
    data class Quote(val spans: List<MdSpan>) : MdBlock

    /** A fenced block, or table rows (shown as they are, in monospace). */
    data class Code(val text: String, val language: String?) : MdBlock
    data object Rule : MdBlock
}

/**
 * A small Markdown reader for what models actually write in answers: paragraphs, headings, bullet and numbered lists,
 * block quotes, fenced code, horizontal rules, and inline **bold**, *italic*, `code` and [links](https://...).
 *
 * It exists so the app can show answers readably WITHOUT a Markdown library (no dependency, no HTML, no images, nothing
 * that fetches anything). What it deliberately does not do: nested block structure (a list inside a quote), tables
 * (their rows are shown as they are, in monospace), HTML, images, reference links, setext headings (`===` underlines).
 * Anything it does not understand stays as plain text, so no input can make text disappear.
 *
 * The result is a plain data tree; turning it into styled text is the UI's job. Pure Kotlin, no Android.
 */
object MarkdownLite {
    /**
     * Longer text is not parsed at all (one plain paragraph): the inline scanner can be quadratic on hostile input,
     * and a 20,000-character answer is already about ten pages.
     */
    const val MAX_CHARS = 20_000

    private const val MAX_LIST_DEPTH = 4
    private const val MAX_INLINE_NESTING = 6
    private const val ESCAPABLE = "\\`*_{}[]()#+-.!|>~<"

    private val heading = Regex("""^ {0,3}(#{1,6})[ \t]+(.*?)(?:[ \t]+#+)?[ \t]*$""")
    private val rule = Regex("""^ {0,3}([-*_])(?:[ \t]*\1){2,}[ \t]*$""")
    private val listItem = Regex("""^([ \t]*)([-*+]|\d{1,9}[.)])[ \t]+(.*)$""")
    private val quote = Regex("""^ {0,3}>[ \t]?(.*)$""")

    fun parse(source: String): List<MdBlock> {
        val text = source.replace("\r\n", "\n").replace('\r', '\n')
        if (text.isBlank()) return emptyList()
        if (text.length > MAX_CHARS) return listOf(MdBlock.Paragraph(listOf(MdSpan(text.trim()))))

        val lines = text.split('\n')
        val blocks = mutableListOf<MdBlock>()

        // At most one block is being collected at a time: paragraph lines, one list item with its continuation lines, or quote lines.
        var pending: Pending? = null
        fun flush() {
            val p = pending ?: return
            val content = p.text.toString()
            blocks += when (p.kind) {
                Kind.PARAGRAPH -> MdBlock.Paragraph(parseInline(content))
                Kind.ITEM -> MdBlock.Item(p.marker, p.depth, parseInline(content))
                Kind.QUOTE -> MdBlock.Quote(parseInline(content))
            }
            pending = null
        }

        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trimStart()
            when {
                trimmed.startsWith("```") || trimmed.startsWith("~~~") -> {
                    flush()
                    val fence = trimmed.take(3)
                    val language = trimmed.drop(3).trim().takeIf { it.isNotEmpty() }
                    val body = mutableListOf<String>()
                    i++
                    while (i < lines.size && !lines[i].trimStart().startsWith(fence)) {
                        body += lines[i]
                        i++
                    }
                    // An unclosed fence runs to the end of the text (which is what a half-written answer looks like).
                    blocks += MdBlock.Code(body.joinToString("\n"), language)
                }

                line.isBlank() -> flush()

                heading.matches(line) -> {
                    flush()
                    val match = heading.matchEntire(line)!!
                    blocks += MdBlock.Heading(match.groupValues[1].length, parseInline(match.groupValues[2]))
                }

                rule.matches(line) -> {
                    flush()
                    blocks += MdBlock.Rule
                }

                trimmed.startsWith("|") -> {
                    flush()
                    val rows = mutableListOf<String>()
                    while (i < lines.size && lines[i].trimStart().startsWith("|")) {
                        rows += lines[i].trim()
                        i++
                    }
                    i-- // the loop below advances once more
                    blocks += MdBlock.Code(rows.joinToString("\n"), null)
                }

                quote.matches(line) -> {
                    val content = quote.matchEntire(line)!!.groupValues[1]
                    val p = pending
                    if (p != null && p.kind == Kind.QUOTE) {
                        p.text.append('\n').append(content.trim())
                    } else {
                        flush()
                        pending = Pending(Kind.QUOTE).also { it.text.append(content.trim()) }
                    }
                }

                listItem.matches(line) -> {
                    flush()
                    val match = listItem.matchEntire(line)!!
                    val indent = match.groupValues[1].replace("\t", "    ").length
                    val rawMarker = match.groupValues[2]
                    val marker = if (rawMarker[0].isDigit()) rawMarker.dropLast(1) + "." else "•"
                    pending = Pending(Kind.ITEM, marker, (indent / 2).coerceAtMost(MAX_LIST_DEPTH))
                        .also { it.text.append(match.groupValues[3].trim()) }
                }

                else -> {
                    val p = pending
                    when {
                        // An indented line right under a list item continues that item.
                        p != null && p.kind == Kind.ITEM && (line.startsWith("  ") || line.startsWith("\t")) ->
                            p.text.append('\n').append(trimmed.trimEnd())

                        p != null && p.kind == Kind.PARAGRAPH -> p.text.append('\n').append(trimmed.trimEnd())

                        else -> {
                            flush()
                            pending = Pending(Kind.PARAGRAPH).also { it.text.append(trimmed.trimEnd()) }
                        }
                    }
                }
            }
            i++
        }
        flush()
        return blocks
    }

    /** The inline rules on their own (a heading, a list item). Text that has no markup comes back as one unstyled span. */
    fun parseInline(text: String): List<MdSpan> {
        if (text.isEmpty()) return emptyList()
        val out = mutableListOf<MdSpan>()
        scan(text, Style(), out, 0)
        return merge(out)
    }

    /** The text without any markup, for a place that cannot style it (a notification, a content description). */
    fun plainText(source: String): String = parse(source).joinToString("\n") { block ->
        when (block) {
            is MdBlock.Paragraph -> block.spans.joinToString("") { it.text }
            is MdBlock.Heading -> block.spans.joinToString("") { it.text }
            is MdBlock.Item -> block.marker + " " + block.spans.joinToString("") { it.text }
            is MdBlock.Quote -> block.spans.joinToString("") { it.text }
            is MdBlock.Code -> block.text
            MdBlock.Rule -> ""
        }
    }

    // ------------------------------------------------------------------------------------------------ inline

    private enum class Kind { PARAGRAPH, ITEM, QUOTE }

    private class Pending(val kind: Kind, val marker: String = "", val depth: Int = 0) {
        val text = StringBuilder()
    }

    private data class Style(val bold: Boolean = false, val italic: Boolean = false, val link: String? = null)

    private fun scan(s: String, style: Style, out: MutableList<MdSpan>, nesting: Int) {
        val plain = StringBuilder()
        fun flush() {
            if (plain.isNotEmpty()) {
                out += MdSpan(plain.toString(), style.bold, style.italic, false, style.link)
                plain.setLength(0)
            }
        }

        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' && i + 1 < s.length && s[i + 1] in ESCAPABLE -> {
                    plain.append(s[i + 1])
                    i += 2
                }

                c == '`' -> {
                    val ticks = runLength(s, i, '`')
                    val close = findCodeEnd(s, i + ticks, ticks)
                    if (close > 0) {
                        flush()
                        out += MdSpan(s.substring(i + ticks, close).trim(' '), style.bold, style.italic, true, style.link)
                        i = close + ticks
                    } else {
                        plain.append(s, i, i + ticks)
                        i += ticks
                    }
                }

                (c == '*' || c == '_') && nesting < MAX_INLINE_NESTING -> {
                    val run = minOf(runLength(s, i, c), 3)
                    val close = findEmphasisEnd(s, i, run, c)
                    if (close > 0) {
                        flush()
                        val inner = Style(
                            bold = style.bold || run >= 2,
                            italic = style.italic || run == 1 || run == 3,
                            link = style.link,
                        )
                        scan(s.substring(i + run, close), inner, out, nesting + 1)
                        i = close + run
                    } else {
                        // Not an emphasis: the whole run of markers is ordinary text.
                        val all = runLength(s, i, c)
                        plain.append(s, i, i + all)
                        i += all
                    }
                }

                c == '[' && style.link == null && nesting < MAX_INLINE_NESTING -> {
                    val link = readLink(s, i)
                    if (link != null) {
                        flush()
                        scan(link.label, style.copy(link = link.url), out, nesting + 1)
                        i = link.end
                    } else {
                        plain.append(c)
                        i++
                    }
                }

                else -> {
                    plain.append(c)
                    i++
                }
            }
        }
        flush()
    }

    private fun runLength(s: String, from: Int, c: Char): Int {
        var n = 0
        while (from + n < s.length && s[from + n] == c) n++
        return n
    }

    /** Index of the closing run of exactly [ticks] backticks, or -1. */
    private fun findCodeEnd(s: String, from: Int, ticks: Int): Int {
        var j = from
        while (j < s.length) {
            if (s[j] == '`') {
                val n = runLength(s, j, '`')
                if (n == ticks && j > from) return j
                j += n
            } else {
                j++
            }
        }
        return -1
    }

    /**
     * Index of the run that closes the emphasis opened at [open] with [run] markers [c], or -1.
     * Opening needs a non-space after it (and, for `_`, no letter or digit before it, so snake_case stays text);
     * closing needs a non-space before it (and, for `_`, no letter or digit after it).
     */
    private fun findEmphasisEnd(s: String, open: Int, run: Int, c: Char): Int {
        val first = open + run
        if (first >= s.length || s[first].isWhitespace()) return -1
        if (c == '_' && open > 0 && s[open - 1].isLetterOrDigit()) return -1
        // A longer run than we take (4+ markers) is plain text.
        if (runLength(s, open, c) > 3) return -1

        var j = first
        while (j < s.length) {
            val ch = s[j]
            when {
                ch == '\\' -> j += 2
                ch == '`' -> {
                    val ticks = runLength(s, j, '`')
                    val end = findCodeEnd(s, j + ticks, ticks)
                    j = if (end > 0) end + ticks else j + ticks
                }

                ch == c -> {
                    val n = runLength(s, j, c)
                    val before = s[j - 1]
                    val afterOk = c == '*' || j + n >= s.length || !s[j + n].isLetterOrDigit()
                    if (n == run && j > first && !before.isWhitespace() && afterOk) return j
                    j += n
                }

                else -> j++
            }
        }
        return -1
    }

    private class Link(val label: String, val url: String, val end: Int)

    /** `[label](url)` starting at [open], or null. Only http, https and mailto targets are links; anything else stays text. */
    private fun readLink(s: String, open: Int): Link? {
        val closeLabel = s.indexOf(']', open + 1)
        if (closeLabel < 0 || closeLabel == open + 1) return null
        if (closeLabel + 1 >= s.length || s[closeLabel + 1] != '(') return null
        val closeUrl = s.indexOf(')', closeLabel + 2)
        if (closeUrl < 0) return null
        val url = s.substring(closeLabel + 2, closeUrl).trim()
        val allowed = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("mailto:", ignoreCase = true)
        if (!allowed || url.any { it.isWhitespace() }) return null
        return Link(s.substring(open + 1, closeLabel), url, closeUrl + 1)
    }

    private fun merge(spans: List<MdSpan>): List<MdSpan> {
        val merged = mutableListOf<MdSpan>()
        for (span in spans) {
            val last = merged.lastOrNull()
            if (last != null && last.bold == span.bold && last.italic == span.italic && last.code == span.code && last.link == span.link) {
                merged[merged.size - 1] = last.copy(text = last.text + span.text)
            } else if (span.text.isNotEmpty()) {
                merged += span
            }
        }
        return merged
    }
}
