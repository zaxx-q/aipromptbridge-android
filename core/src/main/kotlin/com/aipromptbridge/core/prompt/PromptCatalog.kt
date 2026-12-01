package com.aipromptbridge.core.prompt

import com.aipromptbridge.core.tool.ToolId

/** Persistence for the user's prompts.json. */
interface PromptsRepository {
    fun load(): PromptsConfig?
    fun save(config: PromptsConfig)
}

class InMemoryPromptsRepository(private var stored: PromptsConfig? = null) : PromptsRepository {
    override fun load(): PromptsConfig? = stored
    override fun save(config: PromptsConfig) {
        stored = config
    }
}

/**
 * Single access point for prompt configuration: defaults merged with user edits, cached in memory.
 * Methods may touch the disk (first load / save) so call them off the main thread (the engine does).
 *
 * Disk writes happen only when the stored content really changes: on the first run, when an app update ships different
 * defaults, and when the user edits something. A normal cold start reads the file and writes nothing.
 */
class PromptCatalog(
    private val repository: PromptsRepository,
    private val defaults: PromptsConfig = DefaultPrompts.build(),
) {
    private var cached: PromptsConfig? = null

    /** What the file is known to contain right now (null = unknown, or nothing stored). Decides whether a save is needed. */
    private var onDisk: PromptsConfig? = null

    @Synchronized
    fun config(): PromptsConfig {
        cached?.let { return it }
        val stored = repository.load()
        val merged = PromptMerge.mergeAll(stored, defaults)
        cached = merged
        onDisk = stored
        if (merged != stored) {
            // First run (nothing stored) or an update changed the defaults. If the disk refuses, keep working from memory:
            // the defaults are rebuilt from code on every start, and the next real edit saves again.
            try {
                repository.save(merged)
                onDisk = merged
            } catch (e: java.io.IOException) {
                // intentionally ignored, see above
            }
        }
        return merged
    }

    fun tool(tool: ToolId): ToolPromptConfig = config().tool(tool)

    fun action(tool: ToolId, actionId: String): PromptAction? = tool(tool).actions[actionId]

    @Synchronized
    fun update(config: PromptsConfig) {
        if (config != onDisk) {
            // Save first: if it throws, the in-memory copy must not claim a state the disk does not have.
            repository.save(config)
            onDisk = config
        } // else: nothing changed (e.g. "Save" pressed without edits), so no write
        cached = config
    }

    /** Convenience for the prompt editor: transform one tool's config and persist. */
    @Synchronized
    fun updateTool(tool: ToolId, transform: (ToolPromptConfig) -> ToolPromptConfig) {
        val current = config()
        val updated = current.copy(tools = current.tools + (tool.key to transform(current.tool(tool))))
        update(updated)
    }

    /** Atomically transforms the global modifier list (read-modify-write under one lock) and persists it. */
    @Synchronized
    fun updateModifiers(transform: (List<PromptModifier>) -> List<PromptModifier>) {
        val current = config()
        update(current.copy(modifiers = transform(current.modifiers)))
    }

    /** "Reset to defaults" for the settings screen. */
    @Synchronized
    fun resetToDefaults() = update(defaults)
}
