package com.aipromptbridge.core.session

/**
 * A whole conversation as plain text, for Copy and Share on a saved chat (the History screen shows every message, so the
 * text that leaves it has to hold every message too, not only the last answer).
 *
 *     You:
 *     What does this mean?
 *
 *     Assistant:
 *     It means ...
 */
object ChatTranscript {
    fun format(
        messages: List<StoredMessage>,
        userLabel: String = "You",
        assistantLabel: String = "Assistant",
    ): String = messages.joinToString("\n\n") { message ->
        val label = when (message.role) {
            "user" -> userLabel
            "assistant" -> assistantLabel
            else -> message.role.replaceFirstChar { it.uppercase() }
        }
        "$label:\n${message.text}"
    }
}
