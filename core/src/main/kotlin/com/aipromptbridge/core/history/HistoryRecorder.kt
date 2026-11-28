package com.aipromptbridge.core.history

import com.aipromptbridge.core.tool.ToolId
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * What the Text Edit and Snip flows call when a result is ready: one line each, nothing else changes in those flows.
 *
 *  - NEVER blocks the caller: the write runs on [dispatcher] (IO by default) inside [scope]. The app passes its
 *    process-wide scope, so a result recorded just before the user closes the sheet is still saved.
 *  - Respects the Settings switch: [isEnabled] is asked at the moment of recording, so flipping it applies at once.
 *  - Best effort: a failed write must never break the flow that produced the result. The error goes to [onError]
 *    (which must not log the entry's text).
 */
class HistoryRecorder(
    private val service: HistoryService,
    private val isEnabled: () -> Boolean,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onError: (Throwable) -> Unit = {},
) {
    fun recordTextEdit(actionId: String, actionLabel: String, instruction: String?, input: String, output: String) {
        record(
            HistoryDraft(
                tool = ToolId.TEXT_EDIT,
                actionId = actionId,
                actionLabel = actionLabel,
                input = input,
                output = output,
                instruction = instruction?.trim()?.takeIf { it.isNotEmpty() },
            ),
        )
    }

    /** [request] is what was asked about the image. The screenshot itself is never passed here, so it cannot be stored. */
    fun recordSnip(actionId: String, actionLabel: String, request: String, output: String) {
        record(HistoryDraft(ToolId.SNIP, actionId, actionLabel, input = request, output = output))
    }

    private fun record(draft: HistoryDraft) {
        if (draft.output.isBlank() || !isEnabled()) return
        scope.launch(dispatcher) {
            try {
                service.record(draft)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError(e)
            }
        }
    }
}
