package com.aipromptbridge.core.provider

import com.aipromptbridge.core.http.HttpRequest
import com.aipromptbridge.core.http.HttpTransport
import com.aipromptbridge.core.http.NetworkException
import com.aipromptbridge.core.http.NetworkProblem
import com.aipromptbridge.core.keys.KeyPool
import com.aipromptbridge.core.http.HttpStreamEvent
import com.aipromptbridge.core.http.SseParser
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.takeWhile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * TEMPLATE METHOD pattern (ported from the original `providers/base.py`).
 *
 * The base class owns ALL orchestration: key selection, rotation, retry classification and delays.
 * Subclasses only describe how to BUILD the HTTP request and how to PARSE the response body:
 *   - [buildHttpRequest]
 *   - [parseResponse]
 * Adding a new provider never requires touching retry logic.
 *
 * Cancellation: [generate] is a suspend function; cancelling the calling coroutine cancels the request
 * (CancellationException is never swallowed here).
 *
 * Retry table (deliberately close to the original app):
 *   HTTP 429                  -> rotate key immediately (single key: wait [RetryPolicy.singleKeyRateLimitDelayMs])
 *   HTTP 401 / 402 / 403      -> rotate key immediately; with a single key there is nothing to rotate to -> fail fast
 *   HTTP 5xx                  -> wait [RetryPolicy.serverErrorDelayMs], same key
 *   empty / blank content     -> rotate key, wait [RetryPolicy.emptyResponseDelayMs]
 *   network error / timeout   -> wait [RetryPolicy.networkErrorDelayMs], same key
 *   other 4xx, parse errors   -> fail immediately
 *
 * Streaming ([generateStreaming]) uses the same table with one addition: once the first text has been handed to the caller
 * it is on screen, so from then on nothing is retried and no key is rotated; a failure ends the call and reports the text
 * that did arrive ([GenerateResult.Failure.partialText]).
 */
abstract class AiProvider(
    protected val baseUrl: String,
    private val keyPool: KeyPool,
    private val transport: HttpTransport,
    private val retryPolicy: RetryPolicy = RetryPolicy(),
) {
    /** Build the provider-specific HTTP request for [request] using [apiKey]. */
    protected abstract fun buildHttpRequest(request: GenerateRequest, apiKey: String): HttpRequest

    /** Extract text (+ optional usage) from a 2xx body. Throw [ProviderParseException] for blocked/invalid bodies. */
    protected abstract fun parseResponse(body: String): ParsedResponse

    /**
     * True when this provider speaks a streaming protocol. A provider that does not (the default, which keeps every
     * existing subclass working) still answers [generateStreaming], as one piece of text once the whole response is in.
     */
    open val supportsStreaming: Boolean get() = false

    /** Like [buildHttpRequest], but asking the server to stream. Only called when [supportsStreaming]. */
    protected open fun buildStreamHttpRequest(request: GenerateRequest, apiKey: String): HttpRequest =
        throw UnsupportedOperationException("This provider does not stream")

    /** A fresh decoder for one streamed response. Only called when [supportsStreaming]. */
    protected open fun newStreamDecoder(): StreamDecoder =
        throw UnsupportedOperationException("This provider does not stream")

    /** Best-effort extraction of a human-readable error from a non-2xx body. Override for odd providers. */
    protected open fun extractErrorMessage(body: String): String? =
        runCatching {
            Json.parseToJsonElement(body).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
        }.getOrNull()

    protected fun jsonHeaders(vararg extra: Pair<String, String>): Map<String, String> =
        mapOf("Content-Type" to "application/json") + extra

    suspend fun generate(request: GenerateRequest): GenerateResult {
        var lastFailure = GenerateResult.Failure("Request failed", FailureKind.SERVER)
        for (attempt in 0 until retryPolicy.maxAttempts) {
            val isLastAttempt = attempt == retryPolicy.maxAttempts - 1
            val apiKey = keyPool.currentKey()
                ?: return GenerateResult.Failure(NO_KEY_MESSAGE, FailureKind.NO_API_KEY, null, attempt)

            when (val outcome = attemptOnce(request, apiKey)) {
                is Attempt.Done ->
                    return GenerateResult.Success(outcome.parsed.content, outcome.parsed.usage, attempt)

                is Attempt.Fatal ->
                    return outcome.toFailure(attempt)

                is Attempt.RotateKey -> {
                    lastFailure = outcome.toFailure(attempt)
                    keyPool.rotate()
                    if (outcome.delayMs > 0 && !isLastAttempt) delay(outcome.delayMs)
                }

                is Attempt.RetrySameKey -> {
                    lastFailure = outcome.toFailure(attempt)
                    if (outcome.delayMs > 0 && !isLastAttempt) delay(outcome.delayMs)
                }
            }
        }
        return lastFailure.copy(retryCount = retryPolicy.maxAttempts)
    }

    /**
     * [generate], but the answer is handed to [onText] while it is being written: first everything received so far
     * (without leading blank lines, and only once there is something other than whitespace), then each further piece.
     * Joined, the pieces are the returned text before its final trim. Returns the same [GenerateResult] as [generate]
     * (the full text on success), so callers treat both paths alike.
     *
     * Retries and key rotation follow the table in the class comment, but only until the first text has been delivered.
     * After that a failure (the connection drops, an error event arrives, the stream ends before the model says it is
     * done) is returned as a [GenerateResult.Failure] whose [GenerateResult.Failure.partialText] is what was shown.
     *
     * Cancelling the calling coroutine closes the connection and throws `CancellationException`; the text delivered so far
     * is whatever [onText] was given.
     */
    suspend fun generateStreaming(request: GenerateRequest, onText: suspend (String) -> Unit): GenerateResult {
        if (!supportsStreaming) {
            val result = generate(request)
            if (result is GenerateResult.Success) onText(result.content)
            return result
        }

        var lastFailure = GenerateResult.Failure("Request failed", FailureKind.SERVER)
        for (attempt in 0 until retryPolicy.maxAttempts) {
            val isLastAttempt = attempt == retryPolicy.maxAttempts - 1
            val apiKey = keyPool.currentKey()
                ?: return GenerateResult.Failure(NO_KEY_MESSAGE, FailureKind.NO_API_KEY, null, attempt)

            val progress = StreamProgress(onText)
            val outcome = streamOnce(request, apiKey, progress)

            if (progress.delivered && outcome !is Attempt.Done) {
                // The user is already reading this answer: do not start another one behind it.
                return outcome.toFailure(attempt).copy(partialText = progress.text())
            }

            when (outcome) {
                is Attempt.Done ->
                    return GenerateResult.Success(outcome.parsed.content, outcome.parsed.usage, attempt)

                is Attempt.Fatal ->
                    return outcome.toFailure(attempt)

                is Attempt.RotateKey -> {
                    lastFailure = outcome.toFailure(attempt)
                    keyPool.rotate()
                    if (outcome.delayMs > 0 && !isLastAttempt) delay(outcome.delayMs)
                }

                is Attempt.RetrySameKey -> {
                    lastFailure = outcome.toFailure(attempt)
                    if (outcome.delayMs > 0 && !isLastAttempt) delay(outcome.delayMs)
                }
            }
        }
        return lastFailure.copy(retryCount = retryPolicy.maxAttempts)
    }

    /** One streamed HTTP attempt. Text goes to [progress] as it arrives; the return value is classified like [attemptOnce]'s. */
    private suspend fun streamOnce(request: GenerateRequest, apiKey: String, progress: StreamProgress): Attempt {
        val http = buildStreamHttpRequest(request, apiKey).copy(timeoutMs = request.params.timeoutSeconds * 1000)
        val decoder = newStreamDecoder()
        val sse = SseParser()
        val errorBody = StringBuilder()
        val rawHead = StringBuilder() // what a server that ignored "stream" sent: one plain JSON body
        var status = 0
        var finished = false
        var usage: UsageData? = null
        var streamError: StreamPiece.Error? = null

        /** Applies decoded pieces. Returns false when reading should stop. */
        suspend fun applyPieces(pieces: List<StreamPiece>): Boolean {
            var keepReading = true
            for (piece in pieces) {
                when (piece) {
                    is StreamPiece.Text -> progress.push(piece.text)
                    is StreamPiece.Usage -> usage = piece.usage
                    is StreamPiece.Finished -> {
                        finished = true
                        if (piece.stopReading) keepReading = false
                    }
                    is StreamPiece.Error -> {
                        streamError = piece
                        keepReading = false
                    }
                }
            }
            return keepReading
        }

        try {
            transport.stream(http).takeWhile { event ->
                when (event) {
                    is HttpStreamEvent.Head -> {
                        status = event.statusCode
                        true
                    }

                    is HttpStreamEvent.Chunk -> when {
                        status !in 200..299 -> {
                            if (errorBody.length < MAX_ERROR_BODY_CHARS) errorBody.append(event.text)
                            true
                        }

                        else -> {
                            val events = sse.feed(event.text)
                            if (!sse.sawField && rawHead.length < MAX_PLAIN_BODY_CHARS) rawHead.append(event.text)
                            var keepReading = true
                            for (sseEvent in events) {
                                if (!applyPieces(decoder.decode(sseEvent))) {
                                    keepReading = false
                                    break
                                }
                            }
                            keepReading
                        }
                    }
                }
            }.collect()
        } catch (e: NetworkException) {
            // NOTE: CancellationException is intentionally not caught, so cancelling aborts the whole call.
            return Attempt.RetrySameKey("Network error: ${e.message}", null, FailureKind.NETWORK, retryPolicy.networkErrorDelayMs, e.problem)
        }

        if (status !in 200..299) return classifyFailure(status, errorBody.toString())
        streamError?.let { return it.toAttempt() }
        applyPieces(decoder.finish())

        val text = progress.text()
        if (text.isBlank() && !sse.sawField && rawHead.isNotBlank()) {
            // 200 OK but no event stream: a server that did not honour "stream". Read it as an ordinary response.
            return classifySuccess(rawHead.toString()).also { attempt ->
                if (attempt is Attempt.Done) progress.push(attempt.parsed.content)
            }
        }
        if (text.isBlank()) {
            return Attempt.RotateKey("The model returned an empty response", 200, FailureKind.EMPTY, retryPolicy.emptyResponseDelayMs)
        }
        if (!finished && decoder.requiresEndMarker) {
            return Attempt.Fatal(
                "Network error: the connection closed before the model finished its answer",
                null,
                FailureKind.NETWORK,
                NetworkProblem.INTERRUPTED,
            )
        }
        return Attempt.Done(ParsedResponse(text, usage))
    }

    private fun StreamPiece.Error.toAttempt(): Attempt = when (kind) {
        StreamErrorKind.OVERLOADED ->
            Attempt.RetrySameKey(message, null, FailureKind.SERVER, retryPolicy.serverErrorDelayMs)

        StreamErrorKind.RATE_LIMIT -> Attempt.RotateKey(
            message, null, FailureKind.AUTH_OR_QUOTA,
            if (keyPool.hasMultipleKeys) 0L else retryPolicy.singleKeyRateLimitDelayMs,
        )

        StreamErrorKind.AUTH ->
            if (keyPool.hasMultipleKeys) {
                Attempt.RotateKey(message, null, FailureKind.AUTH_OR_QUOTA, 0L)
            } else {
                Attempt.Fatal(message, null, FailureKind.AUTH_OR_QUOTA)
            }

        StreamErrorKind.BLOCKED -> Attempt.Fatal(message, null, FailureKind.PARSE)
        StreamErrorKind.OTHER -> Attempt.Fatal(message, null, FailureKind.REQUEST)
    }

    private fun Attempt.toFailure(attempt: Int): GenerateResult.Failure = when (this) {
        is Attempt.Done -> error("A successful attempt is not a failure")
        is Attempt.RotateKey -> GenerateResult.Failure(message, kind, status, attempt)
        is Attempt.RetrySameKey -> GenerateResult.Failure(message, kind, status, attempt, networkProblem = networkProblem)
        is Attempt.Fatal -> GenerateResult.Failure(message, kind, status, attempt, networkProblem = networkProblem)
    }

    private suspend fun attemptOnce(request: GenerateRequest, apiKey: String): Attempt {
        val http = buildHttpRequest(request, apiKey).copy(timeoutMs = request.params.timeoutSeconds * 1000)
        val response = try {
            transport.execute(http)
        } catch (e: NetworkException) {
            // NOTE: CancellationException is intentionally not caught, so cancelling aborts the whole call.
            return Attempt.RetrySameKey("Network error: ${e.message}", null, FailureKind.NETWORK, retryPolicy.networkErrorDelayMs, e.problem)
        }

        return if (response.isSuccessful) classifySuccess(response.body) else classifyFailure(response.statusCode, response.body)
    }

    /** The table above for a non-2xx response. Shared by [generate] and [generateStreaming]. */
    private fun classifyFailure(status: Int, body: String): Attempt = when {
        status == 429 -> Attempt.RotateKey(
            describeError(status, body), status, FailureKind.AUTH_OR_QUOTA,
            if (keyPool.hasMultipleKeys) 0L else retryPolicy.singleKeyRateLimitDelayMs,
        )

        status == 401 || status == 402 || status == 403 ->
            if (keyPool.hasMultipleKeys) {
                Attempt.RotateKey(describeError(status, body), status, FailureKind.AUTH_OR_QUOTA, 0L)
            } else {
                Attempt.Fatal(describeError(status, body), status, FailureKind.AUTH_OR_QUOTA)
            }

        status >= 500 -> Attempt.RetrySameKey(
            describeError(status, body), status, FailureKind.SERVER, retryPolicy.serverErrorDelayMs,
        )

        else -> Attempt.Fatal(describeError(status, body), status, FailureKind.REQUEST)
    }

    private fun classifySuccess(body: String): Attempt {
        val parsed = try {
            parseResponse(body)
        } catch (e: ProviderParseException) {
            return Attempt.Fatal(e.message ?: "Blocked or unreadable response", null, FailureKind.PARSE)
        } catch (e: Exception) {
            return Attempt.Fatal("Could not parse provider response: ${e.message}", null, FailureKind.PARSE)
        }
        return if (parsed.content.isBlank()) {
            Attempt.RotateKey("The model returned an empty response", 200, FailureKind.EMPTY, retryPolicy.emptyResponseDelayMs)
        } else {
            Attempt.Done(parsed)
        }
    }

    private fun describeError(status: Int, body: String): String =
        "HTTP $status: ${extractErrorMessage(body) ?: body.take(300)}"

    companion object {
        const val NO_KEY_MESSAGE = "No API key configured. Add one in Settings."

        /** An error body is only read for its message; a runaway one must not fill memory. */
        private const val MAX_ERROR_BODY_CHARS = 64 * 1024

        /** Most text kept to read a non-streamed body from a server that ignored the stream request (about 4 MB of text is a very long answer). */
        private const val MAX_PLAIN_BODY_CHARS = 4 * 1024 * 1024
    }
}

/**
 * The answer as it is being received, and what the caller has been told so far.
 * [push] holds text back until it contains something other than whitespace: a model that starts with blank lines has not
 * "started answering" yet, so a failure at that point may still retry silently.
 */
internal class StreamProgress(private val onText: suspend (String) -> Unit) {
    private val received = StringBuilder()

    /** True once [onText] has been called, i.e. once the user may be reading the answer. */
    var delivered = false
        private set

    suspend fun push(piece: String) {
        if (piece.isEmpty()) return
        received.append(piece)
        if (delivered) {
            onText(piece)
        } else if (received.isNotBlank()) {
            delivered = true
            onText(received.toString().trimStart())
        }
    }

    /** Everything received, trimmed like a non-streamed answer. */
    fun text(): String = received.toString().trim()
}

/** Internal result of one HTTP attempt; drives the retry loop in [AiProvider.generate]. */
internal sealed interface Attempt {
    data class Done(val parsed: ParsedResponse) : Attempt
    data class RotateKey(val message: String, val status: Int?, val kind: FailureKind, val delayMs: Long) : Attempt
    data class RetrySameKey(
        val message: String,
        val status: Int?,
        val kind: FailureKind,
        val delayMs: Long,
        val networkProblem: NetworkProblem? = null,
    ) : Attempt

    data class Fatal(val message: String, val status: Int?, val kind: FailureKind, val networkProblem: NetworkProblem? = null) : Attempt
}
