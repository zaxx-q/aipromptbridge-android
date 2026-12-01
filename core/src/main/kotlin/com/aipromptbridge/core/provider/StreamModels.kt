package com.aipromptbridge.core.provider

import com.aipromptbridge.core.http.SseEvent

/** Why a provider reported an error inside an otherwise healthy (HTTP 200) stream. Decides how [AiProvider] reacts. */
enum class StreamErrorKind {
    /** The provider is busy or failing on its side (Anthropic `overloaded_error`, 5xx-like). Worth retrying with the same key. */
    OVERLOADED,

    /** Rate limit or quota. Worth trying another key. */
    RATE_LIMIT,

    /** The key was refused. Another key may work. */
    AUTH,

    /** The prompt or the answer was refused, or the stream could not be read. Retrying would not help. */
    BLOCKED,

    /** Anything else (a malformed request, an unknown error type). Retrying would not help. */
    OTHER,
}

/** What a [StreamDecoder] makes of one server-sent event. */
sealed interface StreamPiece {
    /** Answer text to append. Never contains reasoning that the non-streaming path also hides. */
    data class Text(val text: String) : StreamPiece

    /** Token counts, when the provider sends them. A later one replaces an earlier one. */
    data class Usage(val usage: UsageData) : StreamPiece

    /**
     * The provider says the answer is complete (a finish reason, `[DONE]`, `message_stop`). This is the evidence that a
     * closed connection means "done" rather than "cut off". [stopReading] = nothing after this event is worth reading,
     * so the connection can be closed right away.
     */
    data class Finished(val stopReading: Boolean = false) : StreamPiece

    /** An error event. Reading stops. */
    data class Error(val message: String, val kind: StreamErrorKind) : StreamPiece
}

/**
 * Provider-specific reading of a stream, one per response (it may keep state: usage so far, text it is holding back).
 * The framing (lines, chunk boundaries) is already dealt with by `SseParser`; a decoder only sees whole events.
 * Unknown event types and fields MUST be ignored: providers add new ones over time.
 */
abstract class StreamDecoder {
    abstract fun decode(event: SseEvent): List<StreamPiece>

    /**
     * Whether a stream that closes WITHOUT a [StreamPiece.Finished] counts as cut off. True for protocols with a documented
     * end marker (OpenAI `[DONE]` / finish_reason, Anthropic `message_stop`). A protocol that documents none returns false,
     * so a missing marker cannot turn every answer into an error; a cut connection is then caught by the transport,
     * which fails with an I/O error when a chunked response ends early.
     */
    open val requiresEndMarker: Boolean get() = true

    /** The stream ended: release text that was held back waiting for more. Default: nothing is held. */
    open fun finish(): List<StreamPiece> = emptyList()
}

/**
 * Maps whatever an error event carries to a [StreamErrorKind]. [type] is the provider's error type or status word
 * (`overloaded_error`, `RESOURCE_EXHAUSTED`, `rate_limit_exceeded`...), [code] an HTTP-like number if there is one.
 */
internal fun classifyStreamError(type: String?, code: Int?): StreamErrorKind {
    val t = type.orEmpty().lowercase()
    return when {
        code == 429 || "rate_limit" in t || "resource_exhausted" in t || "quota" in t -> StreamErrorKind.RATE_LIMIT
        code == 401 || code == 402 || code == 403 || "authentication" in t || "permission" in t ||
            "unauthenticated" in t || "invalid_api_key" in t -> StreamErrorKind.AUTH
        (code != null && code >= 500) || "overloaded" in t || "server_error" in t || "api_error" in t ||
            "unavailable" in t || "internal" in t || "deadline" in t -> StreamErrorKind.OVERLOADED
        else -> StreamErrorKind.OTHER
    }
}
