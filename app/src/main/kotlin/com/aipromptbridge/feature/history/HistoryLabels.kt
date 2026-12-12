package com.aipromptbridge.feature.history

import com.aipromptbridge.core.history.ChatItem
import com.aipromptbridge.core.history.DayBucket
import com.aipromptbridge.core.history.HistoryFilter
import com.aipromptbridge.core.history.HistoryItem
import com.aipromptbridge.core.history.HistoryKind
import com.aipromptbridge.core.history.SnipItem
import com.aipromptbridge.core.history.TextEditItem
import com.aipromptbridge.core.tool.ToolId

/*
 * Every user-visible word of the History screens that comes from the data model, plus the confirmations the list and the
 * detail screen share. Kept in plain Kotlin (no Compose, no Android) so the two screens cannot drift apart.
 */

fun kindLabel(kind: HistoryKind): String = when (kind) {
    HistoryKind.TEXT -> "Text Edit"
    HistoryKind.SNIP -> "Snip & Ask"
    HistoryKind.CHAT -> "Chat"
}

fun filterLabel(filter: HistoryFilter): String = when (filter) {
    HistoryFilter.ALL -> "All"
    HistoryFilter.TEXT -> "Text"
    HistoryFilter.SNIP -> "Snip"
    HistoryFilter.CHAT -> "Chats"
}

fun bucketLabel(bucket: DayBucket): String = when (bucket) {
    DayBucket.TODAY -> "Today"
    DayBucket.YESTERDAY -> "Yesterday"
    DayBucket.EARLIER -> "Earlier"
}

private fun toolName(tool: ToolId): String = when (tool) {
    ToolId.TEXT_EDIT -> "Text Edit"
    ToolId.SNIP -> "Snip & Ask"
}

/** Which tool produced [item]: "Text Edit", "Snip & Ask", or for a chat "Chat · Snip & Ask" when its origin is known. */
fun toolLabel(item: HistoryItem): String = when (item) {
    is TextEditItem, is SnipItem -> kindLabel(item.kind)
    is ChatItem -> item.tool?.let { "${kindLabel(HistoryKind.CHAT)} · ${toolName(it)}" } ?: kindLabel(HistoryKind.CHAT)
}

/** The "Clear history" confirmation, shared by Settings and the History screen so they cannot drift apart. */
const val CLEAR_HISTORY_TITLE = "Clear history?"
const val CLEAR_HISTORY_MESSAGE =
    "This deletes every saved result and every saved chat from this device, favorites included. It cannot be undone."

/** The "Delete this entry?" confirmation, shared by the History list and the detail screen. */
const val DELETE_ENTRY_TITLE = "Delete this entry?"
const val DELETE_ENTRY_MESSAGE = "It will be removed from History. This cannot be undone."
