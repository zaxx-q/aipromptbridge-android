package com.aipromptbridge.core.engine

import com.aipromptbridge.core.http.HttpResponse
import com.aipromptbridge.core.http.NetworkException
import com.aipromptbridge.core.keys.InMemoryKeyRepository
import com.aipromptbridge.core.keys.KeyEntry
import com.aipromptbridge.core.keys.KeyPoolRegistry
import com.aipromptbridge.core.model.ChatMessage
import com.aipromptbridge.core.profile.ConnectionProfile
import com.aipromptbridge.core.profile.InMemoryProfileRepository
import com.aipromptbridge.core.prompt.InMemoryPromptsRepository
import com.aipromptbridge.core.prompt.PromptCatalog
import com.aipromptbridge.core.prompt.PromptInput
import com.aipromptbridge.core.prompt.PromptRequest
import com.aipromptbridge.core.provider.FailureKind
import com.aipromptbridge.core.provider.FakeStreamTransport
import com.aipromptbridge.core.provider.GenerateResult
import com.aipromptbridge.core.provider.StreamScript
import com.aipromptbridge.core.provider.jsonString
import com.aipromptbridge.core.provider.sseData
import com.aipromptbridge.core.tool.ToolId
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield

/**
 * The engine's streaming mode: when it streams, what it reports and how often, and what happens on failure and cancel.
 * Real time on purpose (the engine reads the network on Dispatchers.Default): intervals here are a few milliseconds.
 */
class AiEngineStreamingTest {
    /** A call that never returns (a publisher nobody stopped, say) must fail the test, not hang the build. */
    private fun runTimed(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(10_000) { block() } }

    private val catalog = PromptCatalog(InMemoryPromptsRepository())
    private val proofread get() = catalog.tool(ToolId.TEXT_EDIT).actions.getValue("proofread")
    private fun request() = PromptRequest(proofread, PromptInput.Text("teh cat"))

    private fun chunk(text: String) = sseData(
        """{"choices":[{"index":0,"delta":{"content":${jsonString(text)}},"finish_reason":null}]}""",
    )
    private val finish = sseData("""{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}""") + "data: [DONE]\n\n"

    private fun engine(
        transport: FakeStreamTransport,
        profiles: List<ConnectionProfile> = listOf(ConnectionProfile("P", "openai", "m", streaming = true)),
        globalSwitch: () -> Boolean = { true },
        intervalMs: Long = 5,
    ) = AiEngine(
        InMemoryProfileRepository(profiles, profiles.first().name),
        KeyPoolRegistry(InMemoryKeyRepository(mapOf("openai" to listOf(KeyEntry("k", "secret"))))),
        catalog,
        transport,
        streamingEnabled = globalSwitch,
        partialIntervalMs = intervalMs,
    )

    private val plainBody = """{"choices":[{"message":{"content":"the cat"}}]}"""

    @Test
    fun streamsWhenTheCallerListensAndBothSwitchesAreOn() = runTimed {
        val pieces = listOf("the ", "cat ", "sat")
        val transport = FakeStreamTransport(StreamScript(pieces.map { chunk(it) } + finish, gapMs = 25))
        val partials = Collections.synchronizedList(mutableListOf<String>())

        val outcome = engine(transport).runAction(ToolId.TEXT_EDIT, request()) { partials += it }

        val result = outcome.result
        assertIs<GenerateResult.Success>(result)
        assertEquals("the cat sat", result.content)
        assertEquals(1, transport.streamCalls)
        assertEquals(0, transport.executeCalls)
        assertTrue(partials.size >= 2, "text must show up while the answer is still being written: $partials")
        assertEquals(partials.sortedBy { it.length }, partials, "each update extends the previous one")
        assertTrue(partials.all { "the cat sat".startsWith(it) }, "every update is the start of the final answer: $partials")
    }

    @Test
    fun withoutACallbackTheOldRequestAndWaitPathIsUsed() = runTimed {
        val transport = FakeStreamTransport(HttpResponse(200, plainBody))

        val outcome = engine(transport).runAction(ToolId.TEXT_EDIT, request())

        assertEquals("the cat", (outcome.result as GenerateResult.Success).content)
        assertEquals(0, transport.streamCalls)
        assertEquals(1, transport.executeCalls)
    }

    @Test
    fun theGlobalSwitchTurnsStreamingOffEvenForAStreamingProfile() = runTimed {
        val transport = FakeStreamTransport(HttpResponse(200, plainBody))
        var partials = 0

        val outcome = engine(transport, globalSwitch = { false }).runAction(ToolId.TEXT_EDIT, request()) { partials++ }

        assertIs<GenerateResult.Success>(outcome.result)
        assertEquals(0, transport.streamCalls)
        assertEquals(0, partials)
    }

    @Test
    fun theProfileSwitchTurnsStreamingOffEvenWhenTheGlobalOneIsOn() = runTimed {
        val transport = FakeStreamTransport(HttpResponse(200, plainBody))
        val off = ConnectionProfile("P", "openai", "m", streaming = false)

        val outcome = engine(transport, listOf(off)).runAction(ToolId.TEXT_EDIT, request()) { }

        assertIs<GenerateResult.Success>(outcome.result)
        assertEquals(0, transport.streamCalls)
    }

    @Test
    fun theSwitchOfTheProfileThatIsReallyUsedDecides() = runTimed {
        // The popup's override beats the active profile, so its switch is the one that counts.
        val streaming = ConnectionProfile("Streams", "openai", "m", streaming = true)
        val plain = ConnectionProfile("Plain", "openai", "m", streaming = false)
        val transport = FakeStreamTransport(HttpResponse(200, plainBody))

        engine(transport, listOf(streaming, plain)).runAction(ToolId.TEXT_EDIT, request(), sessionProfile = "Plain") { }

        assertEquals(0, transport.streamCalls)
    }

    @Test
    fun theGlobalSwitchIsReadAgainForEveryRequest() = runTimed {
        var on = true
        val transport = FakeStreamTransport(StreamScript(chunk("a") + finish), HttpResponse(200, plainBody))
        val engine = engine(transport, globalSwitch = { on })

        engine.runAction(ToolId.TEXT_EDIT, request()) { }
        on = false
        engine.runAction(ToolId.TEXT_EDIT, request()) { }

        assertEquals(1, transport.streamCalls)
        assertEquals(1, transport.executeCalls)
    }

    @Test
    fun aBurstOfPiecesCostsFarFewerUpdatesAndNeverRepeatsOne() = runTimed {
        val pieces = (1..400).map { "w$it " }
        val transport = FakeStreamTransport(StreamScript(pieces.map { chunk(it) } + finish))
        val partials = Collections.synchronizedList(mutableListOf<String>())

        val outcome = engine(transport, intervalMs = 20).runAction(ToolId.TEXT_EDIT, request()) { partials += it }

        val result = outcome.result
        assertIs<GenerateResult.Success>(result)
        assertEquals(pieces.joinToString("").trim(), result.content)
        assertTrue(partials.size < 40, "400 pieces arrived at once; ${partials.size} updates is too many")
        assertEquals(partials.distinct(), partials)
        assertTrue(partials.all { result.content.startsWith(it.trim()) })
    }

    @Test
    fun leadingBlankLinesNeverReachTheCallback() = runTimed {
        val transport = FakeStreamTransport(StreamScript(listOf(chunk("\n\n"), chunk("Hi"), chunk(" there")) + finish, gapMs = 20))
        val partials = Collections.synchronizedList(mutableListOf<String>())

        engine(transport).runAction(ToolId.TEXT_EDIT, request()) { partials += it }

        assertTrue(partials.isNotEmpty() && partials.none { it.startsWith("\n") || it.isBlank() }, partials.toString())
    }

    @Test
    fun aFailureAfterTextHandsBackWhatWasShown() = runTimed {
        val transport = FakeStreamTransport(
            StreamScript(listOf(chunk("The cat "), chunk("sa")), dropsWith = NetworkException("connection reset"), gapMs = 25),
        )
        val partials = Collections.synchronizedList(mutableListOf<String>())

        val outcome = engine(transport).runAction(ToolId.TEXT_EDIT, request()) { partials += it }

        val result = outcome.result
        assertIs<GenerateResult.Failure>(result)
        assertEquals(FailureKind.NETWORK, result.kind)
        assertEquals("The cat sa", result.partialText)
        assertTrue(partials.isNotEmpty() && partials.last().length <= result.partialText.length)
    }

    @Test
    fun aFailureBeforeAnyTextHasNoPartialText() = runTimed {
        val transport = FakeStreamTransport(StreamScript("""{"error":{"message":"Incorrect API key"}}""", status = 401))

        val outcome = engine(transport).runAction(ToolId.TEXT_EDIT, request()) { }

        val result = outcome.result
        assertIs<GenerateResult.Failure>(result)
        assertEquals("", result.partialText)
    }

    @Test
    fun cancellingClosesTheConnectionAndStopsTheUpdates() = runTimed {
        val transport = FakeStreamTransport(StreamScript(listOf(chunk("one "), chunk("two ")), hangs = true))
        val partials = Collections.synchronizedList(mutableListOf<String>())
        val job = launch { engine(transport).runAction(ToolId.TEXT_EDIT, request()) { partials += it } }

        while (partials.isEmpty() || !partials.last().contains("two")) {
            yield()
            delay(2)
        }
        job.cancelAndJoin()
        val seen = partials.toList()
        delay(40) // far longer than the update interval: a stray publisher would add something here

        assertEquals(1, transport.closed, "the connection is closed, not left open")
        assertEquals(seen, partials.toList(), "no update after the cancel")
        assertEquals("one two", seen.last().trim())
    }

    @Test
    fun chatStreamsTooAndReturnsTheSameResultType() = runTimed {
        val transport = FakeStreamTransport(StreamScript(listOf(chunk("Hel"), chunk("lo")) + finish, gapMs = 25))
        val partials = Collections.synchronizedList(mutableListOf<String>())

        val result = engine(transport).chat(listOf(ChatMessage.user("hi"))) { partials += it }

        assertIs<GenerateResult.Success>(result)
        assertEquals("Hello", result.content)
        assertTrue(partials.isNotEmpty())
    }
}
