package com.aipromptbridge.core.provider

import com.aipromptbridge.core.http.HttpRequest
import com.aipromptbridge.core.http.HttpTransport
import com.aipromptbridge.core.http.SseEvent
import com.aipromptbridge.core.keys.KeyPool
import com.aipromptbridge.core.model.ChatMessage
import com.aipromptbridge.core.model.ContentPart
import com.aipromptbridge.core.model.Role
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * OpenAI "chat completions" wire format: POST {base}/chat/completions with `Authorization: Bearer`.
 * Used for OpenAI, OpenRouter, xAI, Mistral, Cohere (compat endpoint) and any custom OpenAI-compatible server.
 *
 * TODO(openai-params): newer OpenAI models reject `max_tokens` and want `max_completion_tokens`
 *  (and may reject a custom temperature). Params are only sent when set on the ConnectionProfile, so the
 *  defaults are safe; add a per-provider switch if you need token limits on OpenAI proper.
 */
class OpenAiCompatibleProvider(
    baseUrl: String,
    keyPool: KeyPool,
    transport: HttpTransport,
    retryPolicy: RetryPolicy = RetryPolicy(),
) : AiProvider(baseUrl, keyPool, transport, retryPolicy) {

    override fun buildHttpRequest(request: GenerateRequest, apiKey: String): HttpRequest = HttpRequest(
        url = "${baseUrl.trimEnd('/')}/chat/completions",
        headers = jsonHeaders("Authorization" to "Bearer $apiKey"),
        body = requestBody(request).toString(),
    )

    override val supportsStreaming: Boolean get() = true

    /**
     * Same body plus `"stream": true`. `stream_options.include_usage` is deliberately NOT sent: OpenAI accepts it, but
     * the "compatible" servers behind the custom provider do not all tolerate unknown fields, and token counts are not
     * shown anywhere. A server that sends usage anyway is read normally.
     */
    override fun buildStreamHttpRequest(request: GenerateRequest, apiKey: String): HttpRequest = HttpRequest(
        url = "${baseUrl.trimEnd('/')}/chat/completions",
        headers = jsonHeaders("Authorization" to "Bearer $apiKey"),
        body = JsonObject(requestBody(request) + ("stream" to JsonPrimitive(true))).toString(),
    )

    override fun newStreamDecoder(): StreamDecoder = OpenAiStreamDecoder()

    private fun requestBody(request: GenerateRequest): JsonObject {
        val body = buildJsonObject {
            put("model", request.model)
            put("messages", buildJsonArray {
                for (message in request.messages) {
                    add(buildJsonObject {
                        put("role", roleName(message.role))
                        put("content", contentFor(message))
                    })
                }
            })
            request.params.temperature?.let { put("temperature", it) }
            request.params.maxOutputTokens?.let { put("max_tokens", it) }
        }
        return body
    }

    override fun parseResponse(body: String): ParsedResponse {
        val root = parseJsonObject(body)
        val message = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
        val rawContent = when (val content = message?.get("content")) {
            null, is JsonNull -> ""
            is JsonPrimitive -> content.content
            is JsonArray -> content.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty() }
            else -> ""
        }
        val usage = root["usage"]?.jsonObject?.let {
            UsageData(it.intOrZero("prompt_tokens"), it.intOrZero("completion_tokens"), it.intOrZero("total_tokens"))
        }
        return ParsedResponse(InlineThinking.strip(rawContent), usage)
    }

    private fun roleName(role: Role): String = when (role) {
        Role.SYSTEM -> "system"
        Role.USER -> "user"
        Role.ASSISTANT -> "assistant"
    }

    /** Plain string for text-only messages; typed content array when an image is present. */
    private fun contentFor(message: ChatMessage): JsonElement {
        if (!message.hasImage) return JsonPrimitive(message.text)
        return buildJsonArray {
            for (part in message.parts) {
                when (part) {
                    is ContentPart.Text -> add(buildJsonObject {
                        put("type", "text")
                        put("text", part.text)
                    })

                    is ContentPart.Image -> add(buildJsonObject {
                        put("type", "image_url")
                        put("image_url", buildJsonObject {
                            put("url", "data:${part.mimeType};base64,${part.base64}")
                        })
                    })
                }
            }
        }
    }
}

/**
 * Reads chat completions streamed with `"stream": true`: `data: {chat.completion.chunk}` events, each carrying
 * `choices[0].delta.content` (null or absent on the first and last chunk), then a chunk with `finish_reason` set, then the
 * literal `data: [DONE]`. A server may also send an `{"error": {...}}` object in place of a chunk (OpenRouter does when a
 * request fails after it started); comment lines such as `: OPENROUTER PROCESSING` never reach a decoder.
 * (Verified against https://developers.openai.com/api/reference/resources/chat/subresources/completions/methods/create
 * and .../streaming-events, 2026-11-30.)
 *
 * `<think>` blocks are removed as in the non-streaming path, see [InlineThinkingFilter].
 */
internal class OpenAiStreamDecoder : StreamDecoder() {
    private val thinking = InlineThinkingFilter()

    override fun decode(event: SseEvent): List<StreamPiece> {
        val data = event.data.trim()
        if (data.isEmpty()) return emptyList()
        if (data == DONE) {
            return listOfNotNull(thinking.finish().takeIf { it.isNotEmpty() }?.let { StreamPiece.Text(it) }) +
                StreamPiece.Finished(stopReading = true)
        }

        val root = try {
            Json.parseToJsonElement(data).jsonObject
        } catch (e: Exception) {
            return listOf(StreamPiece.Error("Could not read part of the response from the server", StreamErrorKind.BLOCKED))
        }

        (root["error"] as? JsonObject)?.let { error ->
            val code = error["code"]?.jsonPrimitive
            val message = error["message"]?.jsonPrimitive?.contentOrNull ?: "The server reported an error"
            val kind = classifyStreamError(error["type"]?.jsonPrimitive?.contentOrNull ?: code?.contentOrNull, code?.intOrNull)
            return listOf(StreamPiece.Error(message, kind))
        }

        val pieces = mutableListOf<StreamPiece>()
        val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
        val content = choice?.get("delta")?.jsonObject?.get("content")
        if (content is JsonPrimitive && content !is JsonNull) {
            val shown = thinking.feed(content.content)
            if (shown.isNotEmpty()) pieces += StreamPiece.Text(shown)
        }
        (root["usage"] as? JsonObject)?.let {
            pieces += StreamPiece.Usage(UsageData(it.intOrZero("prompt_tokens"), it.intOrZero("completion_tokens"), it.intOrZero("total_tokens")))
        }
        val finishReason = choice?.get("finish_reason")
        if (finishReason is JsonPrimitive && finishReason !is JsonNull) pieces += StreamPiece.Finished()
        return pieces
    }

    override fun finish(): List<StreamPiece> =
        listOfNotNull(thinking.finish().takeIf { it.isNotEmpty() }?.let { StreamPiece.Text(it) })

    private companion object {
        const val DONE = "[DONE]"
    }
}
