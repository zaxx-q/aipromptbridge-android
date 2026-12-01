package com.aipromptbridge.core.provider

import com.aipromptbridge.core.http.HttpRequest
import com.aipromptbridge.core.http.HttpResponse
import com.aipromptbridge.core.http.HttpStreamEvent
import com.aipromptbridge.core.http.HttpTransport
import com.aipromptbridge.core.http.NetworkException
import com.aipromptbridge.core.keys.KeyEntry
import com.aipromptbridge.core.keys.KeyPool
import com.aipromptbridge.core.model.ChatMessage
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Scripted fake transport: each call to execute() consumes the next scripted item.
 * Items are HttpResponse (returned) or NetworkException (thrown). All requests are recorded in [requests].
 */
class FakeTransport(vararg script: Any) : HttpTransport {
    private val queue = ArrayDeque(script.toList())
    val requests = mutableListOf<HttpRequest>()

    override suspend fun execute(request: HttpRequest): HttpResponse {
        requests += request
        val next = queue.removeFirstOrNull() ?: error("FakeTransport script exhausted")
        if (next is NetworkException) throw next
        return next as HttpResponse
    }
}

fun ok(body: String) = HttpResponse(200, body)
fun httpStatus(code: Int, body: String = """{"error":{"message":"boom"}}""") = HttpResponse(code, body)
fun keyPoolOf(vararg keys: String) = KeyPool(keys.mapIndexed { i, k -> KeyEntry("Key ${i + 1}", k) })

fun simpleRequest(text: String = "hi", system: String? = null, model: String = "test-model", params: GenerationParams = GenerationParams()) =
    GenerateRequest(
        model,
        buildList {
            if (system != null) add(ChatMessage.system(system))
            add(ChatMessage.user(text))
        },
        params,
    )

fun parseJson(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject
fun JsonObject.obj(key: String): JsonObject = getValue(key).jsonObject
fun JsonObject.arr(key: String): JsonArray = getValue(key).jsonArray
fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content

/** One scripted streamed response for [FakeStreamTransport]. */
class StreamScript(
    /** The body, exactly as the network hands it over: split wherever the test wants, including mid-line. */
    val chunks: List<String>,
    val status: Int = 200,
    /** Thrown after the last chunk: a connection that drops mid-stream. */
    val dropsWith: NetworkException? = null,
    /** After the last chunk the server goes quiet but keeps the connection open, until the collector gives up. */
    val hangs: Boolean = false,
    /** Real milliseconds the server takes between two chunks (for tests of throttling and live updates). */
    val gapMs: Long = 0,
) {
    constructor(body: String, status: Int = 200) : this(listOf(body), status)
}

/**
 * Scripted streaming transport. Each call to [stream] consumes the next item: a [StreamScript] (streamed), a
 * [NetworkException] (thrown when the request is opened) or an [HttpResponse] (served to [execute] only).
 * Counts what happened so tests can prove the connection was closed and that nothing was read after it should have stopped.
 */
class FakeStreamTransport(vararg script: Any) : HttpTransport {
    private val queue = ArrayDeque(script.toList())
    val requests = mutableListOf<HttpRequest>()

    /** Number of streams that were started / that ended (normally, by early stop, by cancellation or by failure). */
    var opened = 0
        private set
    var closed = 0
        private set

    /** Chunks the transport started to deliver. Once the reader stops (end marker, error, cancellation) it offers no more. */
    var chunksOffered = 0
        private set
    var executeCalls = 0
        private set
    var streamCalls = 0
        private set

    override suspend fun execute(request: HttpRequest): HttpResponse {
        executeCalls++
        requests += request
        val next = queue.removeFirstOrNull() ?: error("FakeStreamTransport script exhausted")
        if (next is NetworkException) throw next
        return next as HttpResponse
    }

    override fun stream(request: HttpRequest): Flow<HttpStreamEvent> = flow {
        streamCalls++
        requests += request
        val next = queue.removeFirstOrNull() ?: error("FakeStreamTransport script exhausted")
        if (next is NetworkException) throw next
        next as StreamScript
        opened++
        try {
            emit(HttpStreamEvent.Head(next.status))
            for ((index, chunk) in next.chunks.withIndex()) {
                if (index > 0 && next.gapMs > 0) delay(next.gapMs)
                chunksOffered++
                emit(HttpStreamEvent.Chunk(chunk))
            }
            next.dropsWith?.let { throw it }
            if (next.hangs) awaitCancellation()
        } finally {
            closed++
        }
    }
}

/** The text split into pieces of [size] characters (the last one may be shorter). */
fun String.inPiecesOf(size: Int): List<String> = chunked(size)

/** `data: <json>` followed by the blank line that completes the event. */
fun sseData(json: String) = "data: $json\n\n"

/** An SSE event with a name, as Anthropic sends them. */
fun sseNamed(event: String, json: String) = "event: $event\ndata: $json\n\n"

/** A JSON string literal for [text] (quotes and escapes included), for building bodies in tests. */
fun jsonString(text: String): String = kotlinx.serialization.json.JsonPrimitive(text).toString()
