package com.aipromptbridge.core.session

import com.aipromptbridge.core.model.ChatMessage
import com.aipromptbridge.core.model.Role
import com.aipromptbridge.core.tool.ToolId
import kotlinx.serialization.Serializable

/** Text-only persisted message (images are intentionally not stored). */
@Serializable
data class StoredMessage(val role: String, val text: String)

/**
 * What a chat needs besides its visible messages to be carried on LATER (History's "Continue chat"). The messages alone are
 * not enough: the model was told the first message was something longer than what the chat shows (the task marker and the
 * text selection), and that has to be repeated on every request or the model forgets what the chat is about.
 */
@Serializable
data class ChatContext(
    /** What the model is told the first user message was: task marker, selected text, and what the user typed. */
    val firstUserText: String,
    /** The text selection the chat is about. Empty for a Snip chat: its screenshot is never stored. */
    val selectedText: String = "",
)

/**
 * A chat conversation started from an action result (Chat mode / follow-ups).
 * Like the original app, a session NEVER stores provider details: only an optional profile NAME override.
 */
@Serializable
data class ChatSession(
    val id: Long,
    /** e.g. "textedit:proofread" or "snip:describe" (see PromptComposer.ComposedPrompt.sessionOrigin). */
    val origin: String,
    val title: String,
    val profileOverride: String? = null,
    val messages: List<StoredMessage> = emptyList(),
    val createdAt: Long,
    val updatedAt: Long,
    /** Null for a chat saved before this was stored (such a chat can still be read, and continued without its context). */
    val context: ChatContext? = null,
) {
    /** The tool the chat was started from ("textedit:chat" -> Text Edit), or null for an origin this build does not know. */
    val tool: ToolId? get() = ToolId.entries.firstOrNull { origin.startsWith("${it.originPrefix}:") }

    fun toChatMessages(): List<ChatMessage> = messages.map {
        val role = when (it.role) {
            "assistant" -> Role.ASSISTANT
            "system" -> Role.SYSTEM
            else -> Role.USER
        }
        ChatMessage(role, listOf(com.aipromptbridge.core.model.ContentPart.Text(it.text)))
    }

    fun withMessage(role: Role, text: String, now: Long): ChatSession =
        copy(messages = messages + StoredMessage(role.name.lowercase(), text), updatedAt = now)

    /** Removes the newest message (used to regenerate the last answer). No-op for an empty session. */
    fun withoutLastMessage(now: Long): ChatSession =
        if (messages.isEmpty()) this else copy(messages = messages.dropLast(1), updatedAt = now)
}

object ContextMarker {
    /** Prepended to the first user message of a follow-up chat so the model knows what task produced the result. */
    fun forAction(label: String): String = "[Task: $label]"
}
