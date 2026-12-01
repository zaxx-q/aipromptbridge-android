package com.aipromptbridge.core.provider

import com.aipromptbridge.core.http.NetworkException
import com.aipromptbridge.core.http.NetworkProblem
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class FailureMessagesTest {
    private fun failure(kind: FailureKind, status: Int? = null, message: String = "boom", problem: NetworkProblem? = null) =
        GenerateResult.Failure(message, kind, status, networkProblem = problem)

    private fun text(f: GenerateResult.Failure) = FailureMessages.describe(f).message

    @Test
    fun aBadKeyTellsThePersonWhereToFixIt() {
        val described = FailureMessages.describe(failure(FailureKind.AUTH_OR_QUOTA, 401, "HTTP 401: Incorrect API key provided"))
        assertTrue("API key" in described.message && "Settings" in described.message, described.message)
        assertEquals("HTTP 401: Incorrect API key provided", described.detail, "the provider's own words stay available")
    }

    @Test
    fun aRateLimitSaysToWaitAndAQuotaSaysToCheckBilling() {
        val rate = text(failure(FailureKind.AUTH_OR_QUOTA, 429, "HTTP 429: Too many requests"))
        assertTrue("rate limit" in rate && "Wait" in rate, rate)
        val quota = text(failure(FailureKind.AUTH_OR_QUOTA, 429, "HTTP 429: You exceeded your current quota, please check your plan and billing details"))
        assertTrue("quota" in quota && "billing" in quota, quota)
        val gemini = text(failure(FailureKind.AUTH_OR_QUOTA, 429, "HTTP 429: Quota exceeded for metric generate_content_free_tier_requests"))
        assertEquals(quota, gemini)
    }

    @Test
    fun streamErrorsWithoutAStatusAreReadByKindAndText() {
        assertTrue("rate limit" in text(failure(FailureKind.AUTH_OR_QUOTA, null, "rate_limit_error: slow down")))
        assertTrue("API key" in text(failure(FailureKind.AUTH_OR_QUOTA, null, "authentication_error: invalid x-api-key")))
    }

    @Test
    fun otherStatusesGetTheirOwnAdvice() {
        assertTrue("Access was refused" in text(failure(FailureKind.AUTH_OR_QUOTA, 403)))
        assertTrue("credit" in text(failure(FailureKind.AUTH_OR_QUOTA, 402)))
        assertTrue("model name" in text(failure(FailureKind.REQUEST, 404)))
        assertTrue("overloaded" in text(failure(FailureKind.SERVER, 529)))
        assertTrue("overloaded" in text(failure(FailureKind.SERVER, 503)))
        assertTrue("HTTP 500" in text(failure(FailureKind.SERVER, 500)))
        assertTrue("too large" in text(failure(FailureKind.REQUEST, 413)))
        assertTrue("HTTP 400" in text(failure(FailureKind.REQUEST, 400)))
    }

    @Test
    fun everyNetworkProblemHasItsOwnWords() {
        val texts = NetworkProblem.entries.map { text(failure(FailureKind.NETWORK, problem = it)) }
        assertEquals(texts.size, texts.toSet().size, "each problem reads differently: $texts")
        assertTrue("internet connection" in text(failure(FailureKind.NETWORK, problem = NetworkProblem.NO_CONNECTION)))
        assertTrue("in time" in text(failure(FailureKind.NETWORK, problem = NetworkProblem.TIMEOUT)))
        assertEquals(text(failure(FailureKind.NETWORK, problem = NetworkProblem.OTHER)), text(failure(FailureKind.NETWORK, problem = null)))
    }

    @Test
    fun aMissingKeyKeepsItsOwnTextAndHasNoDetail() {
        val described = FailureMessages.describe(GenerateResult.Failure(AiProvider.NO_KEY_MESSAGE, FailureKind.NO_API_KEY))
        assertEquals(AiProvider.NO_KEY_MESSAGE, described.message)
        assertNull(described.detail)
    }

    @Test
    fun noFailureKindEverComesOutBlankOrAsTheRawText() {
        for (kind in FailureKind.entries) {
            for (status in listOf(null, 200, 400, 401, 404, 429, 500, 503)) {
                val raw = "RAW-${kind.name}-$status"
                val described = FailureMessages.describe(failure(kind, status, raw))
                assertTrue(described.message.isNotBlank(), "$kind/$status")
                if (kind == FailureKind.NO_API_KEY) continue // its own text is already plain words (tested above)
                assertNotEquals(raw, described.message, "$kind/$status explains instead of repeating")
                assertTrue(raw !in described.message, "the raw text is the detail, not part of the explanation: $kind/$status")
            }
        }
    }

    @Test
    fun fullJoinsExplanationAndDetail() {
        assertEquals("a\nb", UserFacingError("a", "b").full)
        assertEquals("a", UserFacingError("a").full)
    }

    // ---- reading the exception

    @Test
    fun theJdkExceptionsAreRecognised() {
        fun problem(e: Throwable) = NetworkException("x", e).problem
        assertEquals(NetworkProblem.NO_CONNECTION, problem(UnknownHostException("api.example.com")))
        assertEquals(NetworkProblem.NO_CONNECTION, problem(ConnectException("Connection refused")))
        assertEquals(NetworkProblem.TIMEOUT, problem(SocketTimeoutException("Read timed out")))
        assertEquals(NetworkProblem.SECURE_CONNECTION, problem(SSLHandshakeException("PKIX path building failed")))
        assertEquals(NetworkProblem.INTERRUPTED, problem(SocketException("Connection reset")))
        assertEquals(NetworkProblem.INTERRUPTED, problem(EOFException()))
        assertEquals(NetworkProblem.OTHER, problem(IOException("something else")))
    }

    @Test
    fun theCauseChainIsFollowedAndSubclassesCount() {
        class MyTimeout : SocketTimeoutException("slow")
        assertEquals(NetworkProblem.TIMEOUT, NetworkException("x", MyTimeout()).problem)
        assertEquals(NetworkProblem.NO_CONNECTION, NetworkException("x", RuntimeException("wrapper", IOException("io", UnknownHostException("h")))).problem)
    }

    @Test
    fun aTimeoutThatOnlyHasTextIsStillATimeout() {
        assertEquals(NetworkProblem.TIMEOUT, NetworkException("The request timed out").problem)
        assertEquals(NetworkProblem.OTHER, NetworkException("Unexpected error").problem)
    }

    @Test
    fun aCauseThatPointsAtItselfDoesNotLoop() {
        val loop = object : Exception("loop") {
            override val cause: Throwable get() = this
        }
        assertEquals(NetworkProblem.OTHER, NetworkProblem.of(loop))
    }

    // ---- the problem reaches the failure through the retry loops

    private val attempts = RetryPolicy().maxAttempts
    private fun openAiProvider(transport: com.aipromptbridge.core.http.HttpTransport) =
        OpenAiCompatibleProvider("https://x/v1", keyPoolOf("k1"), transport)

    @Test
    fun theProblemSurvivesTheRetriesOfAPlainRequest() = runTest {
        val transport = FakeTransport(*Array(attempts) { NetworkException("x", UnknownHostException("h")) })
        val result = openAiProvider(transport).generate(simpleRequest())

        assertIs<GenerateResult.Failure>(result)
        assertEquals(NetworkProblem.NO_CONNECTION, result.networkProblem)
        assertTrue("internet connection" in FailureMessages.describe(result).message)
    }

    @Test
    fun theProblemSurvivesTheRetriesOfAStreamedRequest() = runTest {
        val transport = FakeStreamTransport(*Array(attempts) { NetworkException("x", SocketTimeoutException("Read timed out")) })
        val result = openAiProvider(transport).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Failure>(result)
        assertEquals(NetworkProblem.TIMEOUT, result.networkProblem)
    }

    @Test
    fun aStreamThatBreaksOffAfterTextIsAnInterruptionAndKeepsItsText() = runTest {
        val chunk = sseData("""{"choices":[{"index":0,"delta":{"content":"Some text"},"finish_reason":null}]}""")
        val transport = FakeStreamTransport(StreamScript(listOf(chunk), dropsWith = NetworkException("x", SocketException("Connection reset"))))
        val result = openAiProvider(transport).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Failure>(result)
        assertEquals(NetworkProblem.INTERRUPTED, result.networkProblem)
        assertEquals("Some text", result.partialText)
    }

    @Test
    fun aStreamThatClosesWithoutItsEndMarkerIsAnInterruption() = runTest {
        val chunk = sseData("""{"choices":[{"index":0,"delta":{"content":"Some text"},"finish_reason":null}]}""")
        val result = openAiProvider(FakeStreamTransport(StreamScript(listOf(chunk)))).generateStreaming(simpleRequest()) {}

        assertIs<GenerateResult.Failure>(result)
        assertEquals(FailureKind.NETWORK, result.kind)
        assertEquals(NetworkProblem.INTERRUPTED, result.networkProblem)
    }

    @Test
    fun otherFailuresCarryNoNetworkProblem() = runTest {
        val result = openAiProvider(FakeTransport(httpStatus(400))).generate(simpleRequest())
        assertIs<GenerateResult.Failure>(result)
        assertNull(result.networkProblem)
    }
}
