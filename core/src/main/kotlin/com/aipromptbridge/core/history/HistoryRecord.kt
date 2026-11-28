package com.aipromptbridge.core.history

import com.aipromptbridge.core.tool.ToolId
import kotlinx.serialization.Serializable

/**
 * What a flow hands over when a single action finishes (Text Edit or Snip). Text only: a Snip's screenshot is never part
 * of history. The tool is a typed [ToolId] here and becomes its stable string key only when stored.
 */
data class HistoryDraft(
    val tool: ToolId,
    val actionId: String,
    val actionLabel: String,
    /** The text the action ran on: the selection (Text Edit) or the question asked about the image (Snip). */
    val input: String,
    val output: String,
    /** The free-text instruction typed by the user, if any (Text Edit's "tell it what to change" field). */
    val instruction: String? = null,
)

/** One stored action result (history.json). Everything has a stable, forward-compatible JSON shape. */
@Serializable
data class HistoryRecord(
    val id: Long,
    /** [ToolId.key] of the tool that produced it. A string so a file written by a newer build still loads. */
    val tool: String,
    val actionId: String,
    val actionLabel: String,
    val input: String,
    val output: String,
    val createdAt: Long,
    val instruction: String? = null,
) {
    /** Null for a tool this build does not know (the entry is then skipped instead of crashing the screen). */
    val toolId: ToolId? get() = ToolId.entries.firstOrNull { it.key == tool }
}

/** The stored form of a draft. The draft is expected to be clipped already (see [HistoryPolicy.clip]). */
internal fun HistoryDraft.toRecord(id: Long, createdAt: Long): HistoryRecord = HistoryRecord(
    id = id,
    tool = tool.key,
    actionId = actionId,
    actionLabel = actionLabel,
    input = input,
    output = output,
    createdAt = createdAt,
    instruction = instruction,
)
