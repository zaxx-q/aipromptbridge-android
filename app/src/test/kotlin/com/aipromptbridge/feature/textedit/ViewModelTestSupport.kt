package com.aipromptbridge.feature.textedit

import com.aipromptbridge.core.engine.AiEngine
import com.aipromptbridge.core.history.HistoryRecorder
import com.aipromptbridge.core.history.HistoryService
import com.aipromptbridge.core.history.InMemoryHistoryRepository
import com.aipromptbridge.core.http.HttpRequest
import com.aipromptbridge.core.http.HttpResponse
import com.aipromptbridge.core.http.HttpStreamEvent
import com.aipromptbridge.core.http.HttpTransport
import com.aipromptbridge.core.http.NetworkException
import com.aipromptbridge.core.keys.InMemoryKeyRepository
import com.aipromptbridge.core.keys.KeyEntry
import com.aipromptbridge.core.keys.KeyPoolRegistry
import com.aipromptbridge.core.profile.ConnectionProfile
import com.aipromptbridge.core.profile.InMemoryProfileRepository
import com.aipromptbridge.core.prompt.InMemoryPromptsRepository
import com.aipromptbridge.core.prompt.PromptAction
import com.aipromptbridge.core.prompt.PromptCatalog
import com.aipromptbridge.core.session.InMemorySessionRepository
import com.aipromptbridge.core.tool.ToolId
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/*
 * Shared by the ViewModel tests. They run the REAL ViewModels with the REAL AiEngine and providers; only the network is
 * replaced (by [ScriptedStreamTransport]) and the files by the in-memory repositories :core already has.
 *
 * Timing: the engine reads the network on Dispatchers.Default, so these tests run in real time (scripts use gaps of a few
 * milliseconds) and wait for outcomes with [waitFor] instead of assuming an order. Every wait has a generous timeout, so a
 * slow machine makes a test slower, not flaky; a real bug makes it fail with the name of what it was waiting for.
 */

/** `viewModelScope` runs on Dispatchers.Main. JVM tests have none, so this installs an eager one for each test. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(UnconfinedTestDispatcher())
    override fun finished(description: Description) = Dispatchers.resetMain()
}

/** Polls [probe] until it returns something other than null (or false), up to [timeoutMs]. */
fun <T : Any> waitFor(what: String, timeoutMs: Long = 5_000, probe: () -> T?): T {
    val end = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < end) {
        probe()?.let { return it }
        Thread.sleep(5)
    }
    throw AssertionError("Timed out after ${timeoutMs} ms waiting for: $what")
}

/** Gives work that must NOT happen a moment in which to (wrongly) happen. */
fun settle(ms: Long = 150) = Thread.sleep(ms)

/** One scripted streamed response: the body split exactly where the test wants, and how the connection ends. */
class StreamScript(
    val chunks: List<String>,
    val status: Int = 200,
    /** Thrown after the last chunk: a connection that drops mid-stream. */
    val dropsWith: NetworkException? = null,
    /** After the last chunk the server goes quiet but keeps the connection open, until the reader gives up. */
    val hangs: Boolean = false,
    /** Real milliseconds between two chunks. */
    val gapMs: Long = 0,
) {
    constructor(body: String, status: Int = 200) : this(listOf(body), status)
}

/**
 * Scripted transport. Each call consumes the next item: a [StreamScript] (streamed), a [NetworkException] (thrown when
 * the request is opened) or an [HttpResponse] (served to [execute] only). Counts what happened so a test can prove that
 * the connection was closed, or that the non-streaming path was the one used.
 */
class ScriptedStreamTransport(vararg script: Any) : HttpTransport {
    private val queue = ArrayDeque(script.toList())
    val requests = CopyOnWriteArrayList<HttpRequest>()

    @Volatile var opened = 0
        private set
    @Volatile var closed = 0
        private set
    @Volatile var executeCalls = 0
        private set
    @Volatile var streamCalls = 0
        private set

    @Synchronized
    private fun next(): Any = queue.removeFirstOrNull() ?: error("ScriptedStreamTransport script exhausted")

    override suspend fun execute(request: HttpRequest): HttpResponse {
        executeCalls++
        requests += request
        val item = next()
        if (item is NetworkException) throw item
        return item as HttpResponse
    }

    override fun stream(request: HttpRequest): Flow<HttpStreamEvent> = flow {
        streamCalls++
        requests += request
        val item = next()
        if (item is NetworkException) throw item
        item as StreamScript
        opened++
        try {
            emit(HttpStreamEvent.Head(item.status))
            for ((index, chunk) in item.chunks.withIndex()) {
                if (index > 0 && item.gapMs > 0) delay(item.gapMs)
                emit(HttpStreamEvent.Chunk(chunk))
            }
            item.dropsWith?.let { throw it }
            if (item.hangs) awaitCancellation()
        } finally {
            closed++
        }
    }
}

// ---- OpenAI-style bodies (the profile in [Rig] uses the "openai" provider)

private fun sse(json: String) = "data: $json\n\n"
private fun jsonString(text: String) = JsonPrimitive(text).toString()

fun textChunk(text: String) = sse("""{"choices":[{"index":0,"delta":{"content":${jsonString(text)}},"finish_reason":null}]}""")
private val endOfStream = sse("""{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""") + "data: [DONE]\n\n"

/** A complete answer in pieces, then the end marker. */
fun completeAnswer(vararg pieces: String, gapMs: Long = 25) =
    StreamScript(pieces.map(::textChunk) + endOfStream, gapMs = gapMs)

/** The pieces, then a server that stays silent with the connection open (the user presses Stop). */
fun silentAfter(vararg pieces: String) = StreamScript(pieces.map(::textChunk), hangs = true)

/** The pieces, then a connection reset. */
fun brokenAfter(vararg pieces: String, gapMs: Long = 25) =
    StreamScript(pieces.map(::textChunk), dropsWith = NetworkException("connection reset"), gapMs = gapMs)

/** A non-streamed answer, for a profile with streaming turned off. */
fun plainAnswer(text: String) = HttpResponse(200, """{"choices":[{"message":{"content":${jsonString(text)}}}]}""")

/**
 * Everything a ViewModel needs, around one scripted transport. The active profile is "P" (model "m"); with
 * [withSecondProfile] there is also "Q" (model "q-model") for tests of the per-popup profile choice.
 */
class Rig(vararg script: Any, streaming: Boolean = true, withSecondProfile: Boolean = false) {
    val transport = ScriptedStreamTransport(*script)
    val catalog = PromptCatalog(InMemoryPromptsRepository())
    private val profiles = InMemoryProfileRepository(
        listOf(ConnectionProfile("P", "openai", "m", streaming = streaming)) +
            if (withSecondProfile) listOf(ConnectionProfile("Q", "openai", "q-model", streaming = streaming)) else emptyList(),
        "P",
    )
    val engine = AiEngine(
        profiles,
        KeyPoolRegistry(InMemoryKeyRepository(mapOf("openai" to listOf(KeyEntry("k", "not-a-real-key"))))),
        catalog,
        transport,
        partialIntervalMs = 0,
    )
    val sessions = InMemorySessionRepository()
    private val service = HistoryService(InMemoryHistoryRepository(), sessions)
    val recorder = HistoryRecorder(service, isEnabled = { true }, scope = CoroutineScope(SupervisorJob() + Dispatchers.Default), onError = { })

    /** Entries in History so far. */
    val historyCount: Int get() = service.items().size

    fun textAction(id: String): PromptAction = catalog.tool(ToolId.TEXT_EDIT).actions.getValue(id)
}
