package com.aipromptbridge.core.engine

import com.aipromptbridge.core.http.HttpTransport
import com.aipromptbridge.core.keys.KeyPoolRegistry
import com.aipromptbridge.core.model.ChatMessage
import com.aipromptbridge.core.profile.ConnectionProfile
import com.aipromptbridge.core.profile.ProfileRepository
import com.aipromptbridge.core.profile.ProfileResolver
import com.aipromptbridge.core.prompt.PromptCatalog
import com.aipromptbridge.core.prompt.PromptComposer
import com.aipromptbridge.core.prompt.PromptRequest
import com.aipromptbridge.core.prompt.ResultDestination
import com.aipromptbridge.core.provider.FailureKind
import com.aipromptbridge.core.provider.GenerateRequest
import com.aipromptbridge.core.provider.GenerateResult
import com.aipromptbridge.core.provider.AiProvider
import com.aipromptbridge.core.provider.GenerationParams
import com.aipromptbridge.core.provider.ProviderRegistry
import com.aipromptbridge.core.provider.RetryPolicy
import com.aipromptbridge.core.tool.ToolId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class EngineOutcome(
    val result: GenerateResult,
    val destination: ResultDestination,
    val profile: ConnectionProfile,
    val sessionOrigin: String,
)

/**
 * The single facade features talk to (replaces the original `request_pipeline.py`):
 *   action + input  ->  compose prompt  ->  resolve profile  ->  build provider  ->  generate.
 *
 * Features (TextEdit, Snip, future tools) never touch providers, keys or HTTP directly.
 * Cancelling the calling coroutine cancels the in-flight request.
 *
 * STREAMING is opt-in per call: pass `onPartial` and, if both the global switch ([streamingEnabled]) and the resolved
 * profile's own `streaming` switch are on, the answer is requested as a stream and `onPartial` receives the text so far
 * (a snapshot, not a delta) while it is written. Without `onPartial` the call is exactly the old request-and-wait one, so
 * a caller that cannot show partial text never streams. Either way the call returns the same result type, whose text is
 * the complete answer. A failure after text had arrived carries it in `GenerateResult.Failure.partialText`.
 */
class AiEngine(
    private val profiles: ProfileRepository,
    private val keyPools: KeyPoolRegistry,
    private val prompts: PromptCatalog,
    private val transport: HttpTransport,
    private val retryPolicy: RetryPolicy = RetryPolicy(),
    /** The Settings > "Stream responses" switch, read at the start of every request. */
    private val streamingEnabled: () -> Boolean = { true },
    /** Shortest time between two `onPartial` calls. Parameter so tests need not wait. */
    private val partialIntervalMs: Long = PARTIAL_INTERVAL_MS,
) {
    /** Every saved profile, in the user's order (for pickers). Blocking (reads a file): call from a background dispatcher. */
    fun listProfiles(): List<ConnectionProfile> = profiles.profiles()

    /** Blocking (reads a file). Call from a background dispatcher. */
    fun resolveProfile(sessionProfile: String? = null, actionProfile: String? = null): ConnectionProfile =
        ProfileResolver.resolve(profiles, sessionProfile, actionProfile)

    suspend fun runAction(
        tool: ToolId,
        request: PromptRequest,
        sessionProfile: String? = null,
        onPartial: ((String) -> Unit)? = null,
    ): EngineOutcome {
        // Prompt + profile loading touch the disk, so do it on the IO dispatcher.
        val (composed, profile) = withContext(Dispatchers.IO) {
            val config = prompts.config()
            val composed = PromptComposer.compose(tool, config.tool(tool), config.modifiers, request)
            composed to ProfileResolver.resolve(profiles, sessionProfile, request.action.connectionProfile)
        }
        val result = generate(profile, composed.messages, onPartial)
        return EngineOutcome(result, composed.destination, profile, composed.sessionOrigin)
    }

    /** Plain multi-turn chat (follow-ups). `messages` should already include any system message. */
    suspend fun chat(
        messages: List<ChatMessage>,
        sessionProfile: String? = null,
        onPartial: ((String) -> Unit)? = null,
    ): GenerateResult {
        val profile = withContext(Dispatchers.IO) { ProfileResolver.resolve(profiles, sessionProfile, null) }
        return generate(profile, messages, onPartial)
    }

    private suspend fun generate(
        profile: ConnectionProfile,
        messages: List<ChatMessage>,
        onPartial: ((String) -> Unit)?,
    ): GenerateResult {
        val definition = ProviderRegistry.find(profile.provider)
            ?: return GenerateResult.Failure(
                "Unknown provider '${profile.provider}' in profile '${profile.name}'.",
                FailureKind.REQUEST,
            )
        val pool = withContext(Dispatchers.IO) { keyPools.poolFor(profile.apiKeyPool.ifBlank { definition.keyPool }) }
        val provider = ProviderRegistry.create(definition, profile.baseUrl, pool, transport, retryPolicy)
        val request = GenerateRequest(
            model = profile.model,
            messages = messages,
            params = GenerationParams(profile.temperature, profile.maxOutputTokens, profile.requestTimeoutSeconds),
        )
        val streams = onPartial != null && provider.supportsStreaming && profile.streaming && streamingEnabled()
        return if (streams) streamWithPartials(provider, request, onPartial!!) else provider.generate(request)
    }

    /**
     * Runs the streaming call and reports the text so far, at most once per [partialIntervalMs].
     *
     * Network reads and JSON parsing happen on Dispatchers.Default; `onPartial` is called on the CALLER's dispatcher (the
     * main thread for a ViewModel), by a coroutine that always picks up the newest text and then sleeps one interval. So a
     * burst of small pieces costs one UI update, the last piece is never lost to throttling (it is published after the
     * pause), and nothing is queued. The publisher is stopped when the call ends: the returned result already holds the
     * final text, and a caller that was cancelled wants no further updates.
     */
    private suspend fun streamWithPartials(provider: AiProvider, request: GenerateRequest, onPartial: (String) -> Unit): GenerateResult =
        coroutineScope {
            val latest = MutableStateFlow<String?>(null)
            val publisher = launch {
                latest.filterNotNull().collect { text ->
                    onPartial(text)
                    if (partialIntervalMs > 0) delay(partialIntervalMs)
                }
            }
            try {
                val shown = StringBuilder()
                withContext(Dispatchers.Default) {
                    provider.generateStreaming(request) { piece ->
                        shown.append(piece)
                        latest.value = shown.toString()
                    }
                }
            } finally {
                publisher.cancel()
            }
        }

    companion object {
        /**
         * About 20 updates a second: smoother than anyone reads, and at typical model speeds (tens of tokens a second) a few
         * tokens per update, so redrawing a long answer stays cheap.
         */
        const val PARTIAL_INTERVAL_MS = 50L
    }
}
