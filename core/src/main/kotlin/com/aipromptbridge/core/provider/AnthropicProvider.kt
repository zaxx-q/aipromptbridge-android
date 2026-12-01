package com.aipromptbridge.core.provider

import com.aipromptbridge.core.http.HttpRequest
import com.aipromptbridge.core.http.HttpTransport
import com.aipromptbridge.core.http.SseEvent
import com.aipromptbridge.core.keys.KeyPool
import com.aipromptbridge.core.model.ContentPart
import com.aipromptbridge.core.model.Role
import kotlinx.serialization.json.Json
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
 * Anthropic Messages API: POST {base}/messages with `x-api-key` + `anthropic-version` headers.
 * `max_tokens` is REQUIRED by this API, so a default is applied when the profile has none.
 *
 * Checked against the current docs on 2026-11-30 (https://platform.claude.com/docs/en/api/versioning,
 * .../build-with-claude/streaming, .../build-with-claude/working-with-messages): headers `x-api-key`,
 * `anthropic-version`, `content-type`; required `model`, `max_tokens`, `messages`; image blocks
 * `{"type":"image","source":{"type":"base64","media_type":...,"data":...}}`.
 *
 * The version header stays at 2023-06-01 on purpose. That version is still supported and is the one that defines the
 * named-event streaming format read below. The newest version, 2026-10-21, removes `temperature`, `top_p` and `top_k`: any of
 * them in a request is a 400 on every model, and profiles here may set a temperature. Moving up means dropping that
 * parameter first.
 */
class AnthropicProvider(
    baseUrl: String,
    keyPool: KeyPool,
    transport: HttpTransport,
    retryPolicy: RetryPolicy = RetryPolicy(),
) : AiProvider(baseUrl, keyPool, transport, retryPolicy) {

    override fun buildHttpRequest(request: GenerateRequest, apiKey: String): HttpRequest = HttpRequest(
        url = "${baseUrl.trimEnd('/')}/messages",
        headers = jsonHeaders("x-api-key" to apiKey, "anthropic-version" to ANTHROPIC_VERSION),
        body = requestBody(request).toString(),
    )

    override val supportsStreaming: Boolean get() = true

    /** Same body plus `"stream": true`. */
    override fun buildStreamHttpRequest(request: GenerateRequest, apiKey: String): HttpRequest = HttpRequest(
        url = "${baseUrl.trimEnd('/')}/messages",
        headers = jsonHeaders("x-api-key" to apiKey, "anthropic-version" to ANTHROPIC_VERSION),
        body = JsonObject(requestBody(request) + ("stream" to JsonPrimitive(true))).toString(),
    )

    override fun newStreamDecoder(): StreamDecoder = AnthropicStreamDecoder()

    private fun requestBody(request: GenerateRequest): JsonObject {
        val systemText = request.messages
            .filter { it.role == Role.SYSTEM }
            .joinToString("\n\n") { it.text }
            .trim()
        val conversation = request.messages.filter { it.role != Role.SYSTEM }

        val body = buildJsonObject {
            put("model", request.model)
            put("max_tokens", request.params.maxOutputTokens ?: DEFAULT_MAX_TOKENS)
            if (systemText.isNotEmpty()) put("system", systemText)
            request.params.temperature?.let { put("temperature", it) }
            put("messages", buildJsonArray {
                for (message in conversation) {
                    add(buildJsonObject {
                        put("role", if (message.role == Role.ASSISTANT) "assistant" else "user")
                        put("content", buildJsonArray {
                            for (part in message.parts) {
                                when (part) {
                                    is ContentPart.Text -> add(buildJsonObject {
                                        put("type", "text")
                                        put("text", part.text)
                                    })

                                    is ContentPart.Image -> add(buildJsonObject {
                                        put("type", "image")
                                        put("source", buildJsonObject {
                                            put("type", "base64")
                                            put("media_type", part.mimeType)
                                            put("data", part.base64)
                                        })
                                    })
                                }
                            }
                        })
                    })
                }
            })
        }
        return body
    }

    override fun parseResponse(body: String): ParsedResponse {
        val root = parseJsonObject(body)
        val text = root["content"]?.jsonArray.orEmpty().mapNotNull { element ->
            val block = element.jsonObject
            if (block["type"]?.jsonPrimitive?.contentOrNull == "text") block["text"]?.jsonPrimitive?.contentOrNull else null
        }.joinToString("")
        val usage = root["usage"]?.jsonObject?.let {
            val input = it.intOrZero("input_tokens")
            val output = it.intOrZero("output_tokens")
            UsageData(input, output, input + output)
        }
        return ParsedResponse(text, usage)
    }

    private companion object {
        const val ANTHROPIC_VERSION = "2023-06-01"
        const val DEFAULT_MAX_TOKENS = 4096
    }
}

/**
 * Reads the Messages API event stream (named events, anthropic-version 2023-06-01 and later):
 * `message_start`, then per content block `content_block_start`, any number of `content_block_delta`, `content_block_stop`,
 * then `message_delta` (stop reason, cumulative output tokens) and `message_stop`; `ping` events may appear anywhere and
 * an `error` event (`{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}`) can replace the rest
 * of the stream while the HTTP status stays 200. Only `text_delta` carries answer text; `thinking_delta`,
 * `input_json_delta` and anything new are ignored, as the docs ask ("handle unknown event types gracefully").
 * (Verified against https://platform.claude.com/docs/en/build-with-claude/streaming, 2026-11-30.)
 */
internal class AnthropicStreamDecoder : StreamDecoder() {
    private var inputTokens = 0
    private var outputTokens = 0

    override fun decode(event: SseEvent): List<StreamPiece> {
        if (event.data.isBlank()) return emptyList()
        val root = try {
            Json.parseToJsonElement(event.data).jsonObject
        } catch (e: Exception) {
            return listOf(StreamPiece.Error("Could not read part of the response from Anthropic", StreamErrorKind.BLOCKED))
        }

        return when (root["type"]?.jsonPrimitive?.contentOrNull ?: event.event) {
            "content_block_delta" -> {
                val delta = root["delta"] as? JsonObject
                val text = delta?.get("text")?.jsonPrimitive?.contentOrNull
                if (delta?.get("type")?.jsonPrimitive?.contentOrNull == "text_delta" && !text.isNullOrEmpty()) {
                    listOf(StreamPiece.Text(text))
                } else {
                    emptyList()
                }
            }

            "message_start" -> listOfNotNull(
                ((root["message"] as? JsonObject)?.get("usage") as? JsonObject)?.let { readUsage(it) },
            )

            "message_delta" -> {
                val usage = (root["usage"] as? JsonObject)?.let { readUsage(it) }
                val stopReason = (root["delta"] as? JsonObject)?.get("stop_reason")
                listOfNotNull(usage) + if (stopReason is JsonPrimitive && stopReason !is JsonNull) listOf(StreamPiece.Finished()) else emptyList()
            }

            "message_stop" -> listOf(StreamPiece.Finished(stopReading = true))

            "error" -> {
                val error = root["error"] as? JsonObject
                val message = error?.get("message")?.jsonPrimitive?.contentOrNull ?: "Anthropic reported an error"
                listOf(StreamPiece.Error(message, classifyStreamError(error?.get("type")?.jsonPrimitive?.contentOrNull, null)))
            }

            else -> emptyList() // ping, content_block_start / stop, and event types added later
        }
    }

    /** Token counts accumulate across events: `message_start` brings the input count, `message_delta` the running output count. */
    private fun readUsage(usage: JsonObject): StreamPiece.Usage {
        usage["input_tokens"]?.jsonPrimitive?.intOrNull?.let { inputTokens = it }
        usage["output_tokens"]?.jsonPrimitive?.intOrNull?.let { outputTokens = it }
        return StreamPiece.Usage(UsageData(inputTokens, outputTokens, inputTokens + outputTokens))
    }
}
