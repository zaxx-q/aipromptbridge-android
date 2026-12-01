package com.aipromptbridge.core.provider

import com.aipromptbridge.core.http.HttpRequest
import com.aipromptbridge.core.http.HttpTransport
import com.aipromptbridge.core.http.SseEvent
import com.aipromptbridge.core.keys.KeyPool
import com.aipromptbridge.core.model.ContentPart
import com.aipromptbridge.core.model.Role
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Google Gemini native REST API: POST {base}/models/{model}:generateContent with the `x-goog-api-key` header.
 * Verified against the current Gemini API docs (contents[].parts[], inlineData{mimeType,data}, systemInstruction).
 *
 * Mapping decisions (carried over from the original gemini_native.py):
 *  - Role.SYSTEM messages -> top-level `systemInstruction`; ASSISTANT -> role "model".
 *  - Legacy Gemma 1/2/3 models do not support systemInstruction: the system text is prepended to the first user turn.
 *  - Response parts flagged `thought: true` are internal reasoning and are skipped.
 */
class GeminiProvider(
    baseUrl: String,
    keyPool: KeyPool,
    transport: HttpTransport,
    retryPolicy: RetryPolicy = RetryPolicy(),
) : AiProvider(baseUrl, keyPool, transport, retryPolicy) {

    override fun buildHttpRequest(request: GenerateRequest, apiKey: String): HttpRequest = HttpRequest(
        url = "${baseUrl.trimEnd('/')}/models/${modelId(request)}:generateContent",
        headers = jsonHeaders("x-goog-api-key" to apiKey),
        body = requestBody(request).toString(),
    )

    override val supportsStreaming: Boolean get() = true

    /** `streamGenerateContent` takes the exact same body; `alt=sse` makes the response Server-Sent Events (see [GeminiStreamDecoder]). */
    override fun buildStreamHttpRequest(request: GenerateRequest, apiKey: String): HttpRequest = HttpRequest(
        url = "${baseUrl.trimEnd('/')}/models/${modelId(request)}:streamGenerateContent?alt=sse",
        headers = jsonHeaders("x-goog-api-key" to apiKey),
        body = requestBody(request).toString(),
    )

    override fun newStreamDecoder(): StreamDecoder = GeminiStreamDecoder()

    private fun modelId(request: GenerateRequest): String = request.model.removePrefix("models/")

    private fun requestBody(request: GenerateRequest): JsonObject {
        val modelId = modelId(request)

        val systemText = request.messages
            .filter { it.role == Role.SYSTEM }
            .joinToString("\n\n") { it.text }
            .trim()
        val conversation = request.messages.filter { it.role != Role.SYSTEM }
        val systemGoesInUserTurn = isLegacyGemma(modelId) && systemText.isNotEmpty()
        var pendingPrefix = if (systemGoesInUserTurn) "$systemText\n\n" else ""

        val body = buildJsonObject {
            put("contents", buildJsonArray {
                for (message in conversation) {
                    add(buildJsonObject {
                        put("role", if (message.role == Role.ASSISTANT) "model" else "user")
                        put("parts", buildJsonArray {
                            for (part in message.parts) {
                                when (part) {
                                    is ContentPart.Text -> {
                                        val text = if (pendingPrefix.isNotEmpty() && message.role == Role.USER) {
                                            val prefixed = pendingPrefix + part.text
                                            pendingPrefix = ""
                                            prefixed
                                        } else {
                                            part.text
                                        }
                                        add(textPart(text))
                                    }

                                    is ContentPart.Image -> add(
                                        buildJsonObject {
                                            put("inlineData", buildJsonObject {
                                                put("mimeType", part.mimeType)
                                                put("data", part.base64)
                                            })
                                        },
                                    )
                                }
                            }
                        })
                    })
                }
            })

            if (systemText.isNotEmpty() && !systemGoesInUserTurn) {
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray { add(textPart(systemText)) })
                })
            }

            val generationConfig = buildJsonObject {
                request.params.temperature?.let { put("temperature", it) }
                request.params.maxOutputTokens?.let { put("maxOutputTokens", it) }
                // TODO(thinking): map ConnectionProfile.thinking to generationConfig.thinkingConfig once the
                //  exact field names for the chosen model family are confirmed in the Gemini docs.
            }
            if (generationConfig.isNotEmpty()) put("generationConfig", generationConfig)
        }
        return body
    }

    override fun parseResponse(body: String): ParsedResponse = parseGeminiResponse(parseJsonObject(body))

    private fun textPart(text: String): JsonObject = buildJsonObject { put("text", text) }

    private fun isLegacyGemma(modelId: String): Boolean = LEGACY_GEMMA.containsMatchIn(modelId.lowercase())

    private companion object {
        val LEGACY_GEMMA = Regex("^gemma-?[123]")
    }
}

/** One `GenerateContentResponse`: the whole body when not streaming, one event's data when streaming. */
internal fun parseGeminiResponse(root: JsonObject): ParsedResponse {
    val blockReason = root["promptFeedback"]?.jsonObject?.get("blockReason")?.jsonPrimitive?.contentOrNull
    if (blockReason != null) throw ProviderParseException("Prompt was blocked by Gemini ($blockReason)")

    val parts = root["candidates"]?.jsonArray?.firstOrNull()
        ?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray

    val text = parts.orEmpty().mapNotNull { element ->
        val part = element.jsonObject
        val isThought = part["thought"]?.jsonPrimitive?.booleanOrNull == true
        if (isThought) null else part["text"]?.jsonPrimitive?.contentOrNull
    }.joinToString("")

    val usage = root["usageMetadata"]?.jsonObject?.let {
        UsageData(it.intOrZero("promptTokenCount"), it.intOrZero("candidatesTokenCount"), it.intOrZero("totalTokenCount"))
    }
    return ParsedResponse(text, usage)
}

/**
 * Reads `streamGenerateContent?alt=sse`: every event's data is one `GenerateContentResponse`, the same shape the
 * non-streaming call returns in one piece, so [parseGeminiResponse] does the extracting (text parts that are not thoughts,
 * usage, a blocked prompt).
 *
 * The docs (https://ai.google.dev/gemini-api/docs/generate-content/text-generation, read 2026-11-30) describe the stream as
 * "a stream of GenerateContentResponse instances" and define no end marker. A chunk's `finishReason` is read as the end
 * when present, but its absence is NOT treated as a cut-off ([requiresEndMarker] is false): that part is unverified against
 * a live stream here, and guessing wrong would turn every Gemini answer into an error.
 *
 * `CONTINUATION` (a long answer that hit the per-request cap and expects a follow-up request carrying a continuation
 * token, per https://ai.google.dev/gemini-api/docs/generate-content/long-decode) is an unfinished answer, which this app does
 * not continue, so it is reported instead of passed off as complete.
 */
internal class GeminiStreamDecoder : StreamDecoder() {
    override val requiresEndMarker: Boolean get() = false

    override fun decode(event: SseEvent): List<StreamPiece> {
        if (event.data.isBlank()) return emptyList()
        val root = try {
            Json.parseToJsonElement(event.data).jsonObject
        } catch (e: Exception) {
            return listOf(StreamPiece.Error("Could not read part of the response from Gemini", StreamErrorKind.BLOCKED))
        }

        root["error"]?.let { error ->
            val details = (error as? JsonObject)
            val message = details?.get("message")?.jsonPrimitive?.contentOrNull ?: "Gemini reported an error"
            val status = details?.get("status")?.jsonPrimitive?.contentOrNull
            val code = details?.get("code")?.jsonPrimitive?.intOrNull
            return listOf(StreamPiece.Error(message, classifyStreamError(status, code)))
        }

        val parsed = try {
            parseGeminiResponse(root)
        } catch (e: ProviderParseException) {
            return listOf(StreamPiece.Error(e.message ?: "Blocked by Gemini", StreamErrorKind.BLOCKED))
        }

        val pieces = mutableListOf<StreamPiece>()
        if (parsed.content.isNotEmpty()) pieces += StreamPiece.Text(parsed.content)
        parsed.usage?.let { pieces += StreamPiece.Usage(it) }
        val finishReason = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("finishReason")?.jsonPrimitive?.contentOrNull
        when (finishReason) {
            null, "FINISH_REASON_UNSPECIFIED" -> Unit
            "CONTINUATION" -> pieces += StreamPiece.Error(
                "The answer reached the length Gemini returns in one request. Ask for something shorter, or lower the answer length.",
                StreamErrorKind.OTHER,
            )
            else -> pieces += StreamPiece.Finished()
        }
        return pieces
    }
}
