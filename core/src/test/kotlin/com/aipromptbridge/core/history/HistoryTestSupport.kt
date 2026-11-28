package com.aipromptbridge.core.history

import com.aipromptbridge.core.session.ChatSession
import com.aipromptbridge.core.session.StoredMessage
import com.aipromptbridge.core.tool.ToolId
import java.time.LocalDateTime
import java.time.ZoneId

/** Builders shared by the history tests. Plain functions, so each test reads as a table of facts. */

internal fun record(
    id: Long,
    createdAt: Long = id * 1_000,
    tool: ToolId = ToolId.TEXT_EDIT,
    label: String = "Fix Grammar",
    input: String = "input $id",
    output: String = "output $id",
    instruction: String? = null,
) = HistoryRecord(
    id = id,
    tool = tool.key,
    actionId = label.lowercase().replace(' ', '_'),
    actionLabel = label,
    input = input,
    output = output,
    createdAt = createdAt,
    instruction = instruction,
)

internal fun draft(
    tool: ToolId = ToolId.TEXT_EDIT,
    label: String = "Fix Grammar",
    input: String = "some input",
    output: String = "some output",
    instruction: String? = null,
) = HistoryDraft(tool, label.lowercase().replace(' ', '_'), label, input, output, instruction)

/** [messages] are (role, text) pairs, e.g. "user" to "hi". The default is one finished question and answer. */
internal fun session(
    id: Long,
    origin: String = "textedit:chat",
    title: String = "Chat $id",
    updatedAt: Long = id * 1_000,
    messages: List<Pair<String, String>> = listOf("user" to "question $id", "assistant" to "answer $id"),
) = ChatSession(
    id = id,
    origin = origin,
    title = title,
    messages = messages.map { (role, text) -> StoredMessage(role, text) },
    createdAt = updatedAt,
    updatedAt = updatedAt,
)

/** Epoch millis of a local wall-clock time in [zone]. */
internal fun millisAt(local: String, zone: ZoneId): Long =
    LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()
