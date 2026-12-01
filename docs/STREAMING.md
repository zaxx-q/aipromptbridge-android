# Streaming responses

Answers appear while the model writes them. This page says how it works, what the three providers send, and what has and has not been checked.

**Status.** The `:core` part (SSE parser, decoders, retry rules, partial text) is covered by JVM tests with scripted streams. The real `UrlConnectionTransport` was exercised against a local HTTP server on a desktop JVM. **Nothing was tested against Android's `HttpURLConnection`, a phone, or a live provider.** Section 6 lists what to check there.

---

## 1. When a request streams

All of these must hold, otherwise the request is the ordinary one (`HttpTransport.execute`), unchanged:

| Condition | Where it is set |
|---|---|
| The caller wants partial text (`onPartial != null`) | Text Edit, Snip and Chat pass it; nothing else does |
| The provider can stream (`AiProvider.supportsStreaming`) | true for Gemini, OpenAI-compatible and Anthropic |
| The connection profile allows it (`ConnectionProfile.streaming`, default **on**) | Profile form, *Advanced* |
| The app allows it (`AppSettings.streamingEnabled`, default **on**) | Settings, *Stream responses* |

`ConnectionProfile.streaming` is stored as `stream`. Older files had a reserved `streaming` key that was always `false`; it is ignored, so existing profiles start streaming. Turn it off per profile (a proxy that buffers, a provider with a broken stream) or for everything in Settings.

## 2. Layers

```
SSE bytes  ->  HttpTransport.stream()      Head(status), Chunk(text) ...        (app: UrlConnectionTransport; core: default wraps execute())
           ->  SseParser                   SseEvent(event, data)                (any chunk boundaries, CR/LF/CRLF, comments, BOM)
           ->  StreamDecoder (per provider) StreamPiece: Text | Usage | Finished | Error
           ->  AiProvider.generateStreaming  text delivered through onText, retry/rotation rules, GenerateResult
           ->  AiEngine.runAction / chat   throttled onPartial(textSoFar) on the caller's thread
           ->  ViewModel state             Streaming(text) -> Result / Done / Incomplete / Error
```

Network and parsing run on `Dispatchers.Default`; `onPartial` is called on the caller's dispatcher (the main thread for the ViewModels). Updates are throttled (`AiEngine.PARTIAL_INTERVAL_MS`, 50 ms) through a `StateFlow` publisher that is cancelled when the request ends.

## 3. What each provider sends (read in the official docs on 2026-11-30)

| Provider | Request | Events | Text | End |
|---|---|---|---|---|
| OpenAI and compatible (OpenRouter, xAI, Mistral, Cohere compat, custom) | same body plus `"stream": true` | `data: {json}` lines | `choices[0].delta.content` | `finish_reason`, then `data: [DONE]` |
| Anthropic | same body plus `"stream": true`; `anthropic-version` stays `2023-06-01` | named events: `message_start`, `content_block_delta`, `message_delta`, `message_stop`, `ping`, `error` | `content_block_delta` with `delta.type = "text_delta"` (other delta types, e.g. thinking, are ignored) | `message_stop` |
| Gemini | `POST ...:streamGenerateContent?alt=sse` | `data: {GenerateContentResponse}` | `candidates[0].content.parts[].text` | **no end marker is documented**; the stream just closes |

Notes:

- `stream_options` (OpenAI usage in streams) is **not** sent: some compatible servers reject unknown fields. Usage is read when it arrives anyway.
- Anthropic's newer version header would reject `temperature` on some models, so the version stays `2023-06-01`.
- `<think>` blocks written inline by some compatible models are removed while streaming (`InlineThinkingFilter`) exactly as the non-streaming path does with `InlineThinking.strip`; a tag cut between two chunks is still recognised.
- Gemini `finishReason = CONTINUATION` is reported as an error (not supported).

## 4. Rules

- **Completion evidence.** OpenAI and Anthropic must send their end marker; a stream that just closes is a failed one (the connection broke off). Gemini has no marker, so for Gemini a clean close **after at least one chunk with text** counts as complete. *This is the main unverified assumption.* If a live Gemini stream proves to end differently, change `GeminiStreamDecoder.requiresEndMarker` / `finish()` only.
- **Retry and key rotation only before the first text.** Once text has been shown, nothing is retried or rotated: the user is reading it. Failures before that behave exactly like the ordinary request (429/401/403 rotate, 5xx and network errors retry).
- **A server that ignores `stream: true`** and answers with one JSON body is handled (it is parsed like the ordinary response).
- **Errors inside a stream** (HTTP 200, then an `error` event) are classified by type: overloaded -> retry the same key, rate limit / auth -> rotate, blocked / other -> fatal.
- **Cancelling** (Stop, closing the sheet, leaving the screen) closes the connection; `UrlConnectionTransport` disconnects the socket so a reader blocked on a silent server is released.
- **Timeout** (`timeoutSeconds`) bounds the silence between two chunks while streaming, not the whole answer.

## 5. What the user sees

| Screen | While writing | Stop / failure after text | Complete |
|---|---|---|---|
| Text Edit, Edit mode | plain text so far + Stop | shown as **Incomplete** (copy and Retry; no Replace; not saved to History) | the usual word diff (computed once, at the end) + Replace |
| Text Edit chat, Snip chat | text so far in the conversation + Stop; the list follows the text unless the user scrolled up | the text stays as the assistant message and is saved with the chat; the error says why; **Retry** drops it and asks again | normal message |
| Snip result | text so far + Stop | **Incomplete** as above | result with Markdown rendering, Copy, Share, Continue in chat |

Text still being written is shown as plain text (no Markdown, no diff) on purpose: half a Markdown construct or half a diff flickers.

## 6. Check on a device (needs a phone and keys)

1. One streamed answer from each provider: Gemini, an OpenAI-compatible one, Anthropic. Does the text grow smoothly? Does Gemini finish as *complete* (not *Incomplete*)?
2. Airplane mode in the middle of an answer: text stays, the message says the connection broke off, Retry works.
3. Stop in the middle: the text stays, no further text arrives, the connection is gone (provider dashboard or a proxy log).
4. Rotation: put a bad key first, a good one second. The answer still streams (rotation happens before the first text).
5. A long answer in Chat: following the text works, scrolling up stops the following, a new message resumes it.
6. A server behind a buffering proxy: the app waits and then shows everything at once (no error).
7. `HttpURLConnection` on Android: reads arrive incrementally (not only at the end), `Accept-Encoding: identity` is respected, `disconnect()` from another thread ends a blocked read.

---

## Sources

- OpenAI, chat completions reference and streaming events: https://developers.openai.com/api/reference/resources/chat/subresources/completions/methods/create
- Anthropic, streaming messages: https://platform.claude.com/docs/en/build-with-claude/streaming
- Anthropic, API versioning: https://platform.claude.com/docs/en/api/versioning
- Gemini, text generation (streaming): https://ai.google.dev/gemini-api/docs/generate-content/text-generation
- Gemini, long decode (`CONTINUATION`): https://ai.google.dev/gemini-api/docs/generate-content/long-decode
- Server-sent events format: WHATWG HTML Standard, "Server-sent events" (the rules `SseParser` implements)
