package com.aipromptbridge.core.provider

import com.aipromptbridge.core.http.HttpRequest
import com.aipromptbridge.core.http.NetworkException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

/**
 * Streaming through the three providers with a scripted transport: the wire formats, text arriving in pieces cut at
 * arbitrary places, end markers, errors in the middle of a stream, retries only before the first text, and cancellation.
 */
class StreamingProviderTest {

    // ---- bodies --------------------------------------------------------------------------------------------------

    private fun gemini(text: String, finish: String? = null, extra: String = "") = sseData(
        """{"candidates":[{"content":{"role":"model","parts":[{"text":${jsonString(text)}$extra}]}${finish?.let { ""","finishReason":"$it"""" }.orEmpty()},"index":0}]}""",
    )

    private fun openAi(text: String?, finish: String? = null) = sseData(
        """{"id":"c1","object":"chat.completion.chunk","choices":[{"index":0,"delta":{${text?.let { """"content":${jsonString(it)}""" }.orEmpty()}},"finish_reason":${finish?.let { "\"$it\"" } ?: "null"}}]}""",
    )

    private val openAiDone = "data: [DONE]\n\n"

    private fun claudeText(text: String) = sseNamed(
        "content_block_delta",
        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":${jsonString(text)}}}""",
    )

    private val claudeStart = sseNamed(
        "message_start",
        """{"type":"message_start","message":{"id":"m","type":"message","role":"assistant","content":[],"usage":{"input_tokens":11,"output_tokens":1}}}""",
    ) + sseNamed("content_block_start", """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""") +
        sseNamed("ping", """{"type":"ping"}""")

    private val claudeEnd = sseNamed("content_block_stop", """{"type":"content_block_stop","index":0}""") +
        sseNamed("message_delta", """{"type":"message_delta","delta":{"stop_reason":"end_turn","stop_sequence":null},"usage":{"output_tokens":15}}""") +
        sseNamed("message_stop", """{"type":"message_stop"}""")

    private fun claudeError(type: String, message: String) =
        sseNamed("error", """{"type":"error","error":{"type":"$type","message":"$message"}}""")

    private fun gemini(transport: FakeStreamTransport, vararg keys: String = arrayOf("k1")) =
        GeminiProvider("https://g/v1beta", keyPoolOf(*keys), transport)

    private fun openAi(transport: FakeStreamTransport, vararg keys: String = arrayOf("k1")) =
        OpenAiCompatibleProvider("https://o/v1", keyPoolOf(*keys), transport)

    private fun claude(transport: FakeStreamTransport, vararg keys: String = arrayOf("k1")) =
        AnthropicProvider("https://a/v1", keyPoolOf(*keys), transport)

    private class Collected {
        val pieces = mutableListOf<String>()
        val onText: suspend (String) -> Unit = { pieces += it }
        val joined get() = pieces.joinToString("")
    }

    // ---- requests ------------------------------------------------------------------------------------------------

    @Test
    fun geminiAsksForAnEventStreamAndKeepsTheSameBody() = runTest {
        val streamed = FakeStreamTransport(StreamScript(gemini("hi", "STOP")))
        gemini(streamed).generateStreaming(simpleRequest("hello", system = "be brief")) {}
        val plain = FakeTransport(ok("""{"candidates":[{"content":{"parts":[{"text":"hi"}]}}]}"""))
        GeminiProvider("https://g/v1beta", keyPoolOf("k1"), plain).generate(simpleRequest("hello", system = "be brief"))

        val request = streamed.requests.single()
        assertEquals("https://g/v1beta/models/test-model:streamGenerateContent?alt=sse", request.url)
        assertEquals("k1", request.headers["x-goog-api-key"])
        assertEquals(plain.requests.single().body, request.body) // identical body, only the endpoint differs
    }

    @Test
    fun openAiAddsStreamTrueAndNothingElse() = runTest {
        val streamed = FakeStreamTransport(StreamScript(openAi("hi", "stop") + openAiDone))
        openAi(streamed).generateStreaming(simpleRequest("hello", params = GenerationParams(temperature = 0.5, maxOutputTokens = 50))) {}
        val plain = FakeTransport(ok("""{"choices":[{"message":{"content":"hi"}}]}"""))
        OpenAiCompatibleProvider("https://o/v1", keyPoolOf("k1"), plain)
            .generate(simpleRequest("hello", params = GenerationParams(temperature = 0.5, maxOutputTokens = 50)))

        val request = streamed.requests.single()
        assertEquals("https://o/v1/chat/completions", request.url)
        assertEquals("Bearer k1", request.headers["Authorization"])
        val body = parseJson(request.body!!)
        assertEquals("true", body.getValue("stream").toString())
        assertFalse("stream_options" in body, "unknown fields can make compatible servers reject the request")
        assertEquals(parseJson(plain.requests.single().body!!), kotlinx.serialization.json.JsonObject(body - "stream"))
    }

    @Test
    fun anthropicAddsStreamTrueAndKeepsTheVersionHeader() = runTest {
        val streamed = FakeStreamTransport(StreamScript(claudeStart + claudeText("hi") + claudeEnd))
        claude(streamed).generateStreaming(simpleRequest("hello", system = "be brief")) {}

        val request = streamed.requests.single()
        assertEquals("https://a/v1/messages", request.url)
        assertEquals("k1", request.headers["x-api-key"])
        assertEquals("2023-06-01", request.headers["anthropic-version"])
        val body = parseJson(request.body!!)
        assertEquals("true", body.getValue("stream").toString())
        assertEquals("be brief", body.str("system"))
        assertEquals(4096, body.getValue("max_tokens").toString().toInt())
    }

    // ---- reading each format ---------------------------------------------------------------------------------------

    @Test
    fun geminiTextArrivesPieceByPieceAndThoughtsAreSkipped() = runTest {
        val body = gemini("Hel") + gemini("lo", extra = "") +
            sseData("""{"candidates":[{"content":{"parts":[{"text":"private reasoning","thought":true}]}}]}""") +
            gemini(" there", "STOP").replace("]}", """],"usageMetadata":{"promptTokenCount":4,"candidatesTokenCount":3,"totalTokenCount":7}}""".removePrefix("]}"), ignoreCase = false)
        val got = Collected()
        val result = gemini(FakeStreamTransport(StreamScript(body))).generateStreaming(simpleRequest(), got.onText)

        assertIs<GenerateResult.Success>(result)
        assertEquals("Hello there", result.content)
        assertEquals(listOf("Hel", "lo", " there"), got.pieces)
    }

    @Test
    fun geminiUsageIsReadFromTheLastEvent() = runTest {
        val body = gemini("a") + sseData(
            """{"candidates":[{"content":{"parts":[{"text":"b"}]},"finishReason":"STOP"}],"usageMetadata":{"promptTokenCount":4,"candidatesTokenCount":2,"totalTokenCount":6}}""",
        )
        val result = gemini(FakeStreamTransport(StreamScript(body))).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Success>(result)
        assertEquals("ab", result.content)
        assertEquals(6, result.usage?.totalTokens)
    }

    @Test
    fun openAiDeltasEndMarkerAndTheRoleOnlyFirstChunk() = runTest {
        val body = sseData("""{"choices":[{"index":0,"delta":{"role":"assistant","content":""},"finish_reason":null}]}""") +
            openAi("Hel") + openAi("lo") + openAi(null, "stop") + openAiDone
        val got = Collected()
        val result = openAi(FakeStreamTransport(StreamScript(body))).generateStreaming(simpleRequest(), got.onText)

        assertIs<GenerateResult.Success>(result)
        assertEquals("Hello", result.content)
        assertEquals(listOf("Hel", "lo"), got.pieces)
    }

    @Test
    fun openAiKeepAliveCommentsAndUsageChunksAreHarmless() = runTest {
        val body = ": OPENROUTER PROCESSING\n\n" + openAi("ok") + openAi(null, "stop") +
            sseData("""{"choices":[],"usage":{"prompt_tokens":3,"completion_tokens":1,"total_tokens":4}}""") + openAiDone
        val result = openAi(FakeStreamTransport(StreamScript(body))).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Success>(result)
        assertEquals("ok", result.content)
        assertEquals(4, result.usage?.totalTokens)
    }

    @Test
    fun openAiInlineThinkingIsRemovedEvenWhenTheTagIsCutBetweenChunks() = runTest {
        val body = openAi("<thi") + openAi("nk>plan the ") + openAi("answer</th") + openAi("ink>\n\nFinal") + openAi(" answer") +
            openAi(null, "stop") + openAiDone
        val got = Collected()
        val result = openAi(FakeStreamTransport(StreamScript(body))).generateStreaming(simpleRequest(), got.onText)

        assertIs<GenerateResult.Success>(result)
        assertEquals("Final answer", result.content)
        assertFalse("think" in got.joined, "no part of the tag or the plan may reach the screen")
        assertEquals(InlineThinking.strip("<think>plan the answer</think>\n\nFinal answer"), result.content)
    }

    @Test
    fun anthropicReadsTextDeltasIgnoresEverythingElseAndSumsTheUsage() = runTest {
        val body = claudeStart +
            sseNamed("content_block_delta", """{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"hmm"}}""") +
            claudeText("Hel") + claudeText("lo") +
            sseNamed("brand_new_event", """{"type":"brand_new_event","x":1}""") +
            claudeEnd
        val got = Collected()
        val result = claude(FakeStreamTransport(StreamScript(body))).generateStreaming(simpleRequest(), got.onText)

        assertIs<GenerateResult.Success>(result)
        assertEquals("Hello", result.content)
        assertEquals(listOf("Hel", "lo"), got.pieces)
        assertEquals(11, result.usage?.promptTokens)
        assertEquals(15, result.usage?.completionTokens)
    }

    // ---- pieces cut anywhere ---------------------------------------------------------------------------------------

    @Test
    fun theAnswerIsTheSameHoweverTheNetworkCutTheStream() = runTest {
        val cases = listOf(
            "gemini" to (gemini("Grüße, ") + gemini("wörld 😀", "STOP")),
            "openai" to (openAi("Grüße, ") + openAi("wörld 😀") + openAi(null, "stop") + openAiDone),
            "anthropic" to (claudeStart + claudeText("Grüße, ") + claudeText("wörld 😀") + claudeEnd),
        )
        for ((name, body) in cases) {
            fun provider(t: FakeStreamTransport) = when (name) {
                "gemini" -> gemini(t)
                "openai" -> openAi(t)
                else -> claude(t)
            }
            for (size in listOf(1, 2, 3, 5, 8, 13, 100_000)) {
                val result = provider(FakeStreamTransport(StreamScript(body.inPiecesOf(size)))).generateStreaming(simpleRequest()) {}
                assertIs<GenerateResult.Success>(result, "$name in pieces of $size")
                assertEquals("Grüße, wörld 😀", result.content, "$name in pieces of $size")
            }
        }
    }

    @Test
    fun crLfLineEndingsWorkLikeLf() = runTest {
        val body = openAi("a") + openAi("b") + openAi(null, "stop") + openAiDone
        val result = openAi(FakeStreamTransport(StreamScript(body.replace("\n", "\r\n").inPiecesOf(1)))).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Success>(result)
        assertEquals("ab", result.content)
    }

    // ---- end of stream ---------------------------------------------------------------------------------------------

    @Test
    fun openAiAcceptsAFinishReasonWithoutDone() = runTest {
        val result = openAi(FakeStreamTransport(StreamScript(openAi("ok") + openAi(null, "stop")))).generateStreaming(simpleRequest()) {}
        assertIs<GenerateResult.Success>(result)
        assertEquals("ok", result.content)
    }

    @Test
    fun openAiStreamThatEndsWithoutAnyEndMarkerWasCutOffButKeepsWhatArrived() = runTest {
        val transport = FakeStreamTransport(StreamScript(openAi("Half an ans") + openAi("wer")))
        val result = openAi(transport).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Failure>(result)
        assertEquals(FailureKind.NETWORK, result.kind)
        assertEquals("Half an answer", result.partialText)
        assertEquals(1, transport.requests.size, "text was already shown: no second attempt")
    }

    @Test
    fun anthropicStreamWithoutMessageStopWasCutOff() = runTest {
        val result = claude(FakeStreamTransport(StreamScript(claudeStart + claudeText("Half")))).generateStreaming(simpleRequest()) {}
        assertIs<GenerateResult.Failure>(result)
        assertEquals("Half", result.partialText)
    }

    @Test
    fun geminiHasNoDocumentedEndMarkerSoACleanCloseIsAnAnswer() = runTest {
        val result = gemini(FakeStreamTransport(StreamScript(gemini("one") + gemini(" two")))).generateStreaming(simpleRequest()) {}
        assertIs<GenerateResult.Success>(result)
        assertEquals("one two", result.content)
    }

    @Test
    fun geminiContinuationIsAnUnfinishedAnswerAndIsReportedAsSuch() = runTest {
        val result = gemini(FakeStreamTransport(StreamScript(gemini("long long", "CONTINUATION")))).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Failure>(result)
        assertEquals("long long", result.partialText)
        assertTrue("length" in result.message)
    }

    @Test
    fun readingStopsAtTheEndMarkerAndTheConnectionIsClosed() = runTest {
        val transport = FakeStreamTransport(
            StreamScript(listOf(claudeStart + claudeText("done") + claudeEnd, claudeText("never read"), claudeText("never read"))),
        )
        val got = Collected()
        val result = claude(transport).generateStreaming(simpleRequest(), got.onText)

        assertIs<GenerateResult.Success>(result)
        assertEquals("done", result.content)
        assertEquals(1, transport.chunksOffered, "the two chunks after message_stop are never read")
        assertEquals(transport.opened, transport.closed)
    }

    // ---- errors inside the stream -------------------------------------------------------------------------------------

    @Test
    fun anErrorEventAfterTextEndsTheCallWithThePartialTextAndNoRetry() = runTest {
        val transport = FakeStreamTransport(StreamScript(claudeStart + claudeText("Part") + claudeText("ial") + claudeError("overloaded_error", "Overloaded")))
        val got = Collected()
        val result = claude(transport, "k1", "k2").generateStreaming(simpleRequest(), got.onText)

        assertIs<GenerateResult.Failure>(result)
        assertEquals("Partial", result.partialText)
        assertEquals("Overloaded", result.message)
        assertEquals(FailureKind.SERVER, result.kind)
        assertEquals(1, transport.requests.size, "text is on screen: no retry, no key rotation, even with a spare key")
        assertEquals("Partial", got.joined)
        assertEquals(0L, currentTime)
    }

    @Test
    fun anErrorEventBeforeAnyTextIsRetriedWithTheSameKeyAfterTheServerErrorDelay() = runTest {
        val transport = FakeStreamTransport(
            StreamScript(claudeStart + claudeError("overloaded_error", "Overloaded")),
            StreamScript(claudeStart + claudeText("ok") + claudeEnd),
        )
        val result = claude(transport).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Success>(result)
        assertEquals("ok", result.content)
        assertEquals(listOf("k1", "k1"), transport.requests.map { it.headers["x-api-key"] })
        assertEquals(RetryPolicy().serverErrorDelayMs, currentTime)
    }

    @Test
    fun aRateLimitEventBeforeAnyTextRotatesTheKey() = runTest {
        val transport = FakeStreamTransport(
            StreamScript(gemini("x").let { sseData("""{"error":{"code":429,"message":"quota","status":"RESOURCE_EXHAUSTED"}}""") }),
            StreamScript(gemini("fine", "STOP")),
        )
        val result = gemini(transport, "k1", "k2").generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Success>(result)
        assertEquals(listOf("k1", "k2"), transport.requests.map { it.headers["x-goog-api-key"] })
        assertEquals(0L, currentTime)
    }

    @Test
    fun openAiErrorObjectInsteadOfAChunkIsAnError() = runTest {
        val transport = FakeStreamTransport(
            StreamScript(openAi("Some") + sseData("""{"error":{"message":"The server had an error","type":"server_error"}}""")),
        )
        val result = openAi(transport).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Failure>(result)
        assertEquals("Some", result.partialText)
        assertEquals("The server had an error", result.message)
        assertEquals(FailureKind.SERVER, result.kind)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun aBlockedPromptInTheStreamIsFatalAndNotRetried() = runTest {
        val transport = FakeStreamTransport(StreamScript(sseData("""{"promptFeedback":{"blockReason":"SAFETY"}}""")))
        val result = gemini(transport, "k1", "k2").generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Failure>(result)
        assertEquals(FailureKind.PARSE, result.kind)
        assertTrue("SAFETY" in result.message)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun aGarbledEventIsAnErrorRatherThanSilentlyMissingWords() = runTest {
        val result = openAi(FakeStreamTransport(StreamScript(openAi("ab") + "data: {\"choices\":[{\"del\n\n"))).generateStreaming(simpleRequest()) {}
        assertIs<GenerateResult.Failure>(result)
        assertEquals("ab", result.partialText)
    }

    // ---- errors before the stream (the HTTP status), same table as the non-streaming path --------------------------------

    @Test
    fun rateLimitStatusRotatesTheKey() = runTest {
        val transport = FakeStreamTransport(StreamScript(listOf("""{"error":{"message":"slow down"}}"""), status = 429), StreamScript(openAi("ok", "stop") + openAiDone))
        val result = openAi(transport, "k1", "k2").generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Success>(result)
        assertEquals(listOf("Bearer k1", "Bearer k2"), transport.requests.map { it.headers["Authorization"] })
    }

    @Test
    fun badKeyWithASingleKeyFailsFastWithTheServersMessage() = runTest {
        val transport = FakeStreamTransport(StreamScript("""{"error":{"message":"Incorrect API key"}}""", status = 401))
        val result = openAi(transport).generateStreaming(simpleRequest())  {}

        assertIs<GenerateResult.Failure>(result)
        assertEquals(FailureKind.AUTH_OR_QUOTA, result.kind)
        assertEquals(401, result.statusCode)
        assertTrue("Incorrect API key" in result.message)
        assertEquals("", result.partialText)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun serverErrorStatusIsRetriedAfterTheDelay() = runTest {
        val transport = FakeStreamTransport(StreamScript("oops", status = 503), StreamScript(openAi("ok", "stop") + openAiDone))
        val result = openAi(transport).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Success>(result)
        assertEquals(RetryPolicy().serverErrorDelayMs, currentTime)
    }

    @Test
    fun connectionFailureBeforeTheStreamIsRetried() = runTest {
        val transport = FakeStreamTransport(NetworkException("no route"), StreamScript(openAi("ok", "stop") + openAiDone))
        val result = openAi(transport).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Success>(result)
        assertEquals(RetryPolicy().networkErrorDelayMs, currentTime)
    }

    @Test
    fun connectionDroppedAfterTextEndsTheCallWithThePartialTextAndNoRetry() = runTest {
        val transport = FakeStreamTransport(StreamScript(listOf(openAi("Some text")), dropsWith = NetworkException("connection reset")))
        val result = openAi(transport).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Failure>(result)
        assertEquals(FailureKind.NETWORK, result.kind)
        assertEquals("Some text", result.partialText)
        assertEquals(1, transport.requests.size)
    }

    @Test
    fun connectionDroppedBeforeAnyTextIsRetried() = runTest {
        val transport = FakeStreamTransport(
            StreamScript(emptyList(), dropsWith = NetworkException("connection reset")),
            StreamScript(openAi("ok", "stop") + openAiDone),
        )
        val result = openAi(transport).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Success>(result)
        assertEquals(2, transport.requests.size)
    }

    @Test
    fun anEmptyAnswerIsRetriedWithTheNextKeyLikeTheNonStreamingPath() = runTest {
        val transport = FakeStreamTransport(StreamScript(openAi(null, "stop") + openAiDone), StreamScript(openAi("ok", "stop") + openAiDone))
        val result = openAi(transport, "k1", "k2").generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Success>(result)
        assertEquals(listOf("Bearer k1", "Bearer k2"), transport.requests.map { it.headers["Authorization"] })
        assertEquals(RetryPolicy().emptyResponseDelayMs, currentTime)
    }

    @Test
    fun noKeyIsReportedWithoutAnyRequest() = runTest {
        val transport = FakeStreamTransport()
        val result = OpenAiCompatibleProvider("https://o/v1", keyPoolOf(), transport).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Failure>(result)
        assertEquals(FailureKind.NO_API_KEY, result.kind)
        assertEquals(0, transport.requests.size)
    }

    // ---- what the caller is shown ------------------------------------------------------------------------------------

    @Test
    fun blankLinesBeforeTheFirstWordAreNotAnAnswerYet() = runTest {
        val got = Collected()
        val body = openAi("\n") + openAi("\n  ") + openAi("Hel") + openAi("lo ") + openAi("\n") + openAi(null, "stop") + openAiDone
        val result = openAi(FakeStreamTransport(StreamScript(body))).generateStreaming(simpleRequest(), got.onText)

        assertIs<GenerateResult.Success>(result)
        assertEquals("Hello", result.content, "trimmed like a non-streamed answer")
        assertEquals("Hel", got.pieces.first(), "the first piece has no leading blank lines")
        assertEquals("Hello \n", got.joined)
    }

    @Test
    fun aFailureAfterOnlyBlankTextStillRetries() = runTest {
        val transport = FakeStreamTransport(
            StreamScript(listOf(openAi("\n\n")), dropsWith = NetworkException("reset")),
            StreamScript(openAi("ok", "stop") + openAiDone),
        )
        val got = Collected()
        val result = openAi(transport).generateStreaming(simpleRequest(), got.onText)

        assertIs<GenerateResult.Success>(result)
        assertEquals("ok", got.joined, "nothing from the failed attempt was shown")
    }

    // ---- compatibility fallbacks ---------------------------------------------------------------------------------------

    @Test
    fun aServerThatIgnoredTheStreamRequestIsReadAsAnOrdinaryResponse() = runTest {
        val plainJson = """{"choices":[{"message":{"content":"plain answer"}}],"usage":{"prompt_tokens":1,"completion_tokens":2,"total_tokens":3}}"""
        val got = Collected()
        val result = openAi(FakeStreamTransport(StreamScript(plainJson.inPiecesOf(9)))).generateStreaming(simpleRequest(), got.onText)

        assertIs<GenerateResult.Success>(result)
        assertEquals("plain answer", result.content)
        assertEquals(3, result.usage?.totalTokens)
        assertEquals(listOf("plain answer"), got.pieces)
    }

    @Test
    fun aTransportWithoutRealStreamingStillWorksThroughTheDefaultStreamMethod() = runTest {
        // FakeTransport only implements execute(): HttpTransport.stream() falls back to one chunk.
        val transport = FakeTransport(ok("""{"candidates":[{"content":{"parts":[{"text":"one shot"}]}}]}"""))
        val got = Collected()
        val result = GeminiProvider("https://g/v1beta", keyPoolOf("k"), transport).generateStreaming(simpleRequest(), got.onText)

        assertIs<GenerateResult.Success>(result)
        assertEquals("one shot", result.content)
        assertEquals(listOf("one shot"), got.pieces)
    }

    @Test
    fun aProviderThatDoesNotStreamStillAnswersAsOnePiece() = runTest {
        val transport = FakeTransport(ok("whatever"))
        val provider = object : AiProvider("https://x", keyPoolOf("k"), transport) {
            override fun buildHttpRequest(request: GenerateRequest, apiKey: String) = HttpRequest("https://x/y", body = "{}")
            override fun parseResponse(body: String) = ParsedResponse(body)
        }
        assertFalse(provider.supportsStreaming)
        val got = Collected()
        val result = provider.generateStreaming(simpleRequest(), got.onText)

        assertIs<GenerateResult.Success>(result)
        assertEquals(listOf("whatever"), got.pieces)
        assertNull((result as GenerateResult.Success).usage)
    }

    // ---- cancellation ----------------------------------------------------------------------------------------------------

    @Test
    fun cancellingTheCallerClosesTheConnectionAndStopsReading() = runBlocking {
        val transport = FakeStreamTransport(StreamScript(listOf(openAi("one "), openAi("two "), openAi("three ")), hangs = true))
        val got = Collected()
        val job = launch { openAi(transport).generateStreaming(simpleRequest(), got.onText) }

        while (got.pieces.size < 3) yield() // the server then goes quiet, connection still open
        assertEquals(1, transport.opened)
        assertEquals(0, transport.closed)

        job.cancelAndJoin()

        assertEquals(1, transport.closed, "cancelling must close the connection, not just stop listening")
        assertEquals("one two three ", got.joined)
        assertEquals(1, transport.requests.size, "and must not start another attempt")
    }

    @Test
    fun cancellingBetweenTwoRetriesDoesNotRetry() = runBlocking {
        val transport = FakeStreamTransport(StreamScript("oops", status = 503), StreamScript(openAi("ok", "stop") + openAiDone))
        val job = launch { openAi(transport).generateStreaming(simpleRequest()) {} } // waits 5 s before the retry
        yield()
        job.cancelAndJoin()

        assertEquals(1, transport.requests.size)
    }
}
