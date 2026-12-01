package com.aipromptbridge.core.http

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** A transport-agnostic HTTP request. The app supplies a real implementation; tests supply a fake. */
data class HttpRequest(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val method: String = "POST",
    val timeoutMs: Int = 60_000,
)

data class HttpResponse(val statusCode: Int, val body: String) {
    val isSuccessful: Boolean get() = statusCode in 200..299
}

/** Thrown for connectivity failures and timeouts. Non-2xx statuses are NOT exceptions; they come back as HttpResponse. */
class NetworkException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** What most likely went wrong, read from the cause chain (see [NetworkProblem.of]). */
    val problem: NetworkProblem get() = NetworkProblem.of(this)
}

/** Why a request never got (all of) an answer, in terms a person can act on. */
enum class NetworkProblem {
    /** No route to the server: offline, airplane mode, DNS failure, refused connection. */
    NO_CONNECTION,

    /** The server did not answer in time. */
    TIMEOUT,

    /** The TLS handshake or certificate check failed (captive portal, wrong date, intercepting proxy, bad Base URL). */
    SECURE_CONNECTION,

    /** The connection was established but broke off (reset, closed early). */
    INTERRUPTED,

    /** Anything else. */
    OTHER;

    companion object {
        // Matched by class NAME (the class and its superclasses) so that :core needs no Android types and a platform's own
        // subclasses (Android's HttpURLConnection throws its own variants) still match.
        private val noConnection = setOf("UnknownHostException", "NoRouteToHostException", "ConnectException", "PortUnreachableException", "UnresolvedAddressException")
        private val timeout = setOf("SocketTimeoutException", "ConnectTimeoutException", "TimeoutException")
        private val secure = setOf("SSLException", "SSLHandshakeException", "SSLPeerUnverifiedException", "SSLProtocolException", "CertificateException")
        private val interrupted = setOf("SocketException", "EOFException", "ClosedChannelException", "StreamResetException")

        /** The first throwable in the cause chain that matches a known class decides; the most specific kinds are tried first at each level. */
        fun of(error: Throwable): NetworkProblem {
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth < MAX_CHAIN) {
                val names = generateSequence<Class<*>>(current.javaClass) { it.superclass }.map { it.simpleName }.toSet()
                when {
                    names.any { it in timeout } -> return TIMEOUT
                    names.any { it in secure } -> return SECURE_CONNECTION
                    names.any { it in noConnection } -> return NO_CONNECTION
                    names.any { it in interrupted } -> return INTERRUPTED
                }
                current = current.cause?.takeIf { it !== current }
                depth++
            }
            // Some platforms report a timeout as a plain IOException with only the text to go by.
            val text = error.message.orEmpty()
            return if (text.contains("timed out", ignoreCase = true) || text.contains("timeout", ignoreCase = true)) TIMEOUT else OTHER
        }

        private const val MAX_CHAIN = 8
    }
}

/** What [HttpTransport.stream] reports. */
sealed interface HttpStreamEvent {
    /** Always the first event: the status line arrived. Non-2xx statuses are NOT exceptions here either. */
    data class Head(val statusCode: Int) : HttpStreamEvent

    /**
     * Body text as it was read, already decoded from UTF-8. The split points are arbitrary: a chunk may end in the middle
     * of a line or of a JSON value, so readers must buffer (see `SseParser`). UTF-8 sequences are never split (the transport
     * decodes the bytes); a UTF-16 surrogate pair can be. For a non-2xx status the (usually small) error body arrives the same way.
     */
    data class Chunk(val text: String) : HttpStreamEvent
}

interface HttpTransport {
    /**
     * Executes the request. Must be cancellable: when the calling coroutine is cancelled the in-flight
     * connection should be aborted (this replaces the original Python app's `abort_event`).
     */
    suspend fun execute(request: HttpRequest): HttpResponse

    /**
     * Executes the request and reports the response as it arrives: one [HttpStreamEvent.Head], then the body as
     * [HttpStreamEvent.Chunk]s until the server closes the connection.
     *
     * Contract for implementations:
     *  - Connectivity failures and timeouts (before or during the body) fail the flow with [NetworkException].
     *  - Cancelling the collector, or stopping collection early, must close the connection promptly.
     *  - `request.timeoutMs` bounds the wait for each read, i.e. the silence between two chunks, not the whole response.
     *
     * The default exists so that a transport without real streaming still works: it behaves as a server that sent the
     * whole body as a single chunk. Nothing is shown earlier than with [execute], but nothing breaks either.
     */
    fun stream(request: HttpRequest): Flow<HttpStreamEvent> = flow {
        val response = execute(request)
        emit(HttpStreamEvent.Head(response.statusCode))
        if (response.body.isNotEmpty()) emit(HttpStreamEvent.Chunk(response.body))
    }
}
