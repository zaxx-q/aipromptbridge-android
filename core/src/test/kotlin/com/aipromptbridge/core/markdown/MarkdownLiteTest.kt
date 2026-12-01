package com.aipromptbridge.core.markdown

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarkdownLiteTest {
    private fun inline(text: String) = MarkdownLite.parseInline(text)
    private fun plain(text: String) = MdSpan(text)
    private fun bold(text: String) = MdSpan(text, bold = true)
    private fun italic(text: String) = MdSpan(text, italic = true)
    private fun code(text: String) = MdSpan(text, code = true)

    // ---- inline

    @Test
    fun textWithoutMarkupIsOneSpan() {
        assertEquals(listOf(plain("Hello, world.")), inline("Hello, world."))
        assertEquals(emptyList(), inline(""))
    }

    @Test
    fun boldItalicAndCode() {
        assertEquals(listOf(plain("a "), bold("b"), plain(" c")), inline("a **b** c"))
        assertEquals(listOf(plain("a "), bold("b"), plain(" c")), inline("a __b__ c"))
        assertEquals(listOf(plain("a "), italic("b"), plain(" c")), inline("a *b* c"))
        assertEquals(listOf(plain("a "), italic("b"), plain(" c")), inline("a _b_ c"))
        assertEquals(listOf(plain("run "), code("ls -la"), plain(" now")), inline("run `ls -la` now"))
        assertEquals(listOf(MdSpan("both", bold = true, italic = true)), inline("***both***"))
    }

    @Test
    fun emphasisNests() {
        assertEquals(
            listOf(bold("a "), MdSpan("b", bold = true, italic = true), bold(" c")),
            inline("**a *b* c**"),
        )
        assertEquals(
            listOf(italic("a "), MdSpan("b", bold = true, italic = true), italic(" c")),
            inline("*a **b** c*"),
        )
    }

    @Test
    fun markersInsideCodeAreNotMarkup() {
        assertEquals(listOf(code("**not bold**")), inline("`**not bold**`"))
        assertEquals(listOf(plain("x "), code("a`b"), plain(" y")), inline("x ``a`b`` y"))
    }

    @Test
    fun markersThatDoNotFormEmphasisStayText() {
        assertEquals(listOf(plain("2 * 3 * 4")), inline("2 * 3 * 4"))
        assertEquals(listOf(plain("snake_case_name and my_var")), inline("snake_case_name and my_var"))
        assertEquals(listOf(plain("a_b_ c")), inline("a_b_ c")) // an underscore that touches a letter on its left never opens emphasis
        assertEquals(listOf(plain("**unclosed")), inline("**unclosed"))
        assertEquals(listOf(plain("a ** b ** c")), inline("a ** b ** c"))
        assertEquals(listOf(plain("****")), inline("****"))
        assertEquals(listOf(plain("`unclosed")), inline("`unclosed"))
    }

    @Test
    fun aBackslashMakesAMarkerLiteral() {
        assertEquals(listOf(plain("*not italic*")), inline("\\*not italic\\*"))
        assertEquals(listOf(plain("a\\b")), inline("a\\b")) // not before a marker: the backslash stays
    }

    @Test
    fun linksNeedAWebOrMailAddress() {
        assertEquals(
            listOf(plain("see "), MdSpan("the docs", link = "https://example.com/a?b=1"), plain(".")),
            inline("see [the docs](https://example.com/a?b=1)."),
        )
        assertEquals(listOf(MdSpan("mail", link = "mailto:a@b.co")), inline("[mail](mailto:a@b.co)"))
        // Anything else is shown as typed: a script address must never become a tappable link.
        assertEquals(listOf(plain("[x](javascript:alert(1))")), inline("[x](javascript:alert(1))"))
        assertEquals(listOf(plain("[x](file:///etc/passwd)")), inline("[x](file:///etc/passwd)"))
        assertEquals(listOf(plain("[x](https://a b)")), inline("[x](https://a b)"))
        assertEquals(listOf(plain("[just brackets] and (parens)")), inline("[just brackets] and (parens)"))
    }

    @Test
    fun aLinkLabelCanBeStyledButLinksDoNotNest() {
        assertEquals(
            listOf(MdSpan("bold", bold = true, link = "https://x.io")),
            inline("[**bold**](https://x.io)"),
        )
        // Brackets inside a label are not supported: the first complete link wins and the rest stays as typed text.
        assertEquals(
            listOf(MdSpan("[b", link = "https://y.io"), plain("](https://x.io)")),
            inline("[[b](https://y.io)](https://x.io)"),
        )
    }

    // ---- blocks

    private fun blocks(text: String) = MarkdownLite.parse(text)

    @Test
    fun paragraphsAreSeparatedByBlankLinesAndKeepTheirLineBreaks() {
        assertEquals(
            listOf(MdBlock.Paragraph(listOf(plain("one\ntwo"))), MdBlock.Paragraph(listOf(plain("three")))),
            blocks("one\ntwo\n\n\nthree\n"),
        )
        assertEquals(emptyList(), blocks("  \n\n"))
    }

    @Test
    fun headings() {
        assertEquals(
            listOf(
                MdBlock.Heading(1, listOf(plain("Title"))),
                MdBlock.Heading(3, listOf(plain("Sub "), bold("bold"))),
                MdBlock.Heading(2, listOf(plain("Closed"))),
            ),
            blocks("# Title\n### Sub **bold**\n## Closed ##"),
        )
        assertEquals(listOf(MdBlock.Paragraph(listOf(plain("#hashtag")))), blocks("#hashtag"))
        assertEquals(listOf(MdBlock.Paragraph(listOf(plain("####### seven")))), blocks("####### seven"))
    }

    @Test
    fun bulletAndNumberedListsWithDepthAndContinuationLines() {
        val parsed = blocks("- one\n  more of one\n* two\n  - nested\n1. first\n2) second")
        assertEquals(
            listOf(
                MdBlock.Item("•", 0, listOf(plain("one\nmore of one"))),
                MdBlock.Item("•", 0, listOf(plain("two"))),
                MdBlock.Item("•", 1, listOf(plain("nested"))),
                MdBlock.Item("1.", 0, listOf(plain("first"))),
                MdBlock.Item("2.", 0, listOf(plain("second"))),
            ),
            parsed,
        )
    }

    @Test
    fun listDepthIsCapped() {
        val deep = blocks(" ".repeat(40) + "- deep").single() as MdBlock.Item
        assertEquals(4, deep.depth)
    }

    @Test
    fun quotesJoinTheirLines() {
        assertEquals(
            listOf(MdBlock.Quote(listOf(plain("a\nb "), bold("c"))), MdBlock.Paragraph(listOf(plain("after")))),
            blocks("> a\n> b **c**\n\nafter"),
        )
    }

    @Test
    fun fencedCodeKeepsEverythingAsTyped() {
        assertEquals(
            listOf(
                MdBlock.Paragraph(listOf(plain("before"))),
                MdBlock.Code("fun main() {\n    println(\"**hi**\")\n}", "kotlin"),
                MdBlock.Paragraph(listOf(plain("after"))),
            ),
            blocks("before\n```kotlin\nfun main() {\n    println(\"**hi**\")\n}\n```\nafter"),
        )
        assertEquals(listOf(MdBlock.Code("no end", null)), blocks("```\nno end"), "an unclosed fence runs to the end")
        assertEquals(listOf(MdBlock.Code("a\nb", null)), blocks("~~~\na\nb\n~~~"))
    }

    @Test
    fun tableRowsAreShownAsTheyAreInMonospace() {
        assertEquals(
            listOf(MdBlock.Code("| a | b |\n|---|---|\n| 1 | 2 |", null)),
            blocks("| a | b |\n|---|---|\n| 1 | 2 |"),
        )
    }

    @Test
    fun horizontalRules() {
        assertEquals(listOf(MdBlock.Rule, MdBlock.Rule, MdBlock.Rule), blocks("---\n***\n_ _ _"))
        assertEquals(
            listOf(MdBlock.Paragraph(listOf(bold("bold")))),
            blocks("**bold**"),
            "bold at the start of a line is not a rule or a list",
        )
    }

    @Test
    fun windowsLineEndingsWork() {
        assertEquals(blocks("# a\n\n- b"), blocks("# a\r\n\r\n- b"))
    }

    @Test
    fun plainTextDropsTheMarkup() {
        assertEquals("Title\nSome bold text\n• item", MarkdownLite.plainText("# Title\nSome **bold** text\n- item"))
    }

    // ---- limits and robustness

    @Test
    fun veryLongTextIsNotParsedAtAll() {
        val long = "**x** ".repeat(MarkdownLite.MAX_CHARS)
        val parsed = blocks(long)
        assertEquals(1, parsed.size)
        assertTrue((parsed.single() as MdBlock.Paragraph).spans.single().text.startsWith("**x**"))
    }

    @Test
    fun hostileInputIsFast() {
        // Openers that never close are the slow case for the scanner.
        val hostile = "**a ".repeat(MarkdownLite.MAX_CHARS / 4)
        val started = System.nanoTime()
        blocks(hostile)
        blocks("*a ".repeat(MarkdownLite.MAX_CHARS / 3))
        blocks("[a](".repeat(MarkdownLite.MAX_CHARS / 4))
        blocks("`a ".repeat(MarkdownLite.MAX_CHARS / 3))
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue(ms < 5_000, "took $ms ms")
    }

    @Test
    fun noInputBreaksTheParserOrLeavesEmptySpans() {
        val random = Random(20260101)
        val alphabet = "ab 12*_`[]()\\#->|.\n\n  ~"
        repeat(6_000) {
            val text = String(CharArray(random.nextInt(0, 60)) { alphabet[random.nextInt(alphabet.length)] })
            val parsed = MarkdownLite.parse(text)
            for (block in parsed) {
                val spans = when (block) {
                    is MdBlock.Paragraph -> block.spans
                    is MdBlock.Heading -> { assertTrue(block.level in 1..6, text); block.spans }
                    is MdBlock.Item -> { assertTrue(block.depth in 0..4, text); block.spans }
                    is MdBlock.Quote -> block.spans
                    is MdBlock.Code, MdBlock.Rule -> emptyList()
                }
                for ((index, span) in spans.withIndex()) {
                    assertTrue(span.text.isNotEmpty(), "empty span in '$text'")
                    if (index > 0) assertTrue(spans[index - 1].copy(text = "") != span.copy(text = ""), "unmerged spans in '$text'")
                }
            }
        }
    }

    @Test
    fun lettersAndDigitsNeverDisappearFromTextWithoutLinksOrFences() {
        val random = Random(7)
        val alphabet = "abc 123*_[]()\\#->.\n  "
        repeat(4_000) {
            val text = String(CharArray(random.nextInt(0, 50)) { alphabet[random.nextInt(alphabet.length)] })
            fun keep(s: String) = s.filter { it.isLetterOrDigit() }
            // A numbered-list marker ("12.") is replaced by itself, so digits survive too.
            assertEquals(keep(text), keep(MarkdownLite.plainText(text)), "'$text'")
        }
    }
}
