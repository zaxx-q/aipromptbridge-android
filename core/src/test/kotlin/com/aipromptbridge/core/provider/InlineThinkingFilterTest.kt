package com.aipromptbridge.core.provider

import kotlin.test.Test
import kotlin.test.assertEquals

class InlineThinkingFilterTest {
    private fun run(vararg chunks: String): String {
        val filter = InlineThinkingFilter()
        return chunks.joinToString("") { filter.feed(it) } + filter.finish()
    }

    private val samples = listOf(
        "Hello world",
        "<think>plan the answer</think>The answer.",
        "<think>plan</think>\n\nThe answer, with a < b and 3 > 2.",
        "Before <thinking>a\nb\nc</thinking> after",
        "<thought>x</thought><reasoning>y</reasoning>Z",
        "<THINK>shouting</THINK>ok",
        "<b>bold</b> and <i>italic</i> stay",
        "two <think>a</think> blocks <think>b</think> here",
        "unclosed <think>never ends",
        "<think>nested <think>inner</think> tail</think>x",
        "just a lone < at the end <",
        "<thi not a tag <thinkin neither",
    )

    @Test
    fun plainTextPassesThroughUnchanged() {
        assertEquals("Hello <b>world</b>", run("Hello <b>wor", "ld</b>"))
    }

    @Test
    fun aBlockInOnePieceIsRemoved() {
        assertEquals("The answer.", run("<think>plan</think>The answer."))
    }

    @Test
    fun aTagCutBetweenPiecesIsStillRecognised() {
        assertEquals("ab", run("a<thi", "nk>hidden</thi", "nk>b"))
        assertEquals("ab", run("a<", "think>hidden</think>b"))
        assertEquals("ab", run("a<think>hidden<", "/think>b"))
    }

    @Test
    fun textThatOnlyLooksLikeTheStartOfATagIsNotHeldBackForever() {
        val filter = InlineThinkingFilter()
        assertEquals("a", filter.feed("a<th"))       // could still become <think>
        assertEquals("<thx", filter.feed("x"))       // now it cannot
        assertEquals("", filter.feed("<"))           // a lone < might start a tag, so it waits...
        assertEquals("<", filter.finish())           // ...and the end of the stream releases it as the plain text it was
    }

    @Test
    fun whatWasHeldBackIsReleasedWhenTheStreamEnds() {
        assertEquals("x <", run("x <"))
        assertEquals("x <thi", run("x <thi"))
    }

    @Test
    fun anUnclosedBlockComesBackAsPlainTextLikeTheNonStreamingPath() {
        assertEquals("unclosed <think>never ends", run("unclosed <think>never ", "ends"))
        assertEquals(InlineThinking.strip("unclosed <think>never ends"), run("unclosed <think>never ends").trim())
    }

    @Test
    fun thinkingIsNotShownWhileItIsWritten() {
        val filter = InlineThinkingFilter()
        assertEquals("", filter.feed("<think>"))
        assertEquals("", filter.feed("a long plan"))
        assertEquals("", filter.feed(" that goes on"))
        assertEquals("Answer", filter.feed("</think>Answer"))
    }

    @Test
    fun streamingGivesTheSameAnswerAsStrippingTheWholeTextWhereverItIsCut() {
        for (sample in samples) {
            val expected = InlineThinking.strip(sample)
            for (cut in 0..sample.length) {
                assertEquals(expected, run(sample.substring(0, cut), sample.substring(cut)).trim(), "'$sample' cut at $cut")
            }
            assertEquals(expected, run(*sample.map { it.toString() }.toTypedArray()).trim(), "'$sample' one char at a time")
            for (size in 2..7) assertEquals(expected, run(*sample.chunked(size).toTypedArray()).trim(), "'$sample' pieces of $size")
        }
    }
}
