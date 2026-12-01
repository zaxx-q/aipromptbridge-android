package com.aipromptbridge.core.session

interface SessionRepository {
    fun all(): List<ChatSession>
    fun get(id: Long): ChatSession?
    /**
     * Creates a new session with a fresh id. [messages] lets a caller that already knows the first exchange (a Snip result
     * continued in chat) create the session with it in ONE write instead of create-then-save.
     */
    fun create(
        origin: String,
        title: String,
        profileOverride: String? = null,
        now: Long = System.currentTimeMillis(),
        messages: List<StoredMessage> = emptyList(),
    ): ChatSession
    fun save(session: ChatSession)
    fun delete(id: Long)

    /** Removes every session (History's "Clear"). Implementations should override this with a single write. */
    fun deleteAll() {
        all().forEach { delete(it.id) }
    }
}

class InMemorySessionRepository : SessionRepository {
    private val sessions = LinkedHashMap<Long, ChatSession>()
    private var nextId = 1L

    @Synchronized override fun all(): List<ChatSession> = sessions.values.sortedByDescending { it.updatedAt }
    @Synchronized override fun get(id: Long): ChatSession? = sessions[id]

    @Synchronized
    override fun create(origin: String, title: String, profileOverride: String?, now: Long, messages: List<StoredMessage>): ChatSession {
        val session = ChatSession(nextId++, origin, title, profileOverride, messages, now, now)
        sessions[session.id] = session
        return session
    }

    @Synchronized override fun save(session: ChatSession) { sessions[session.id] = session }
    @Synchronized override fun delete(id: Long) { sessions.remove(id) }
    @Synchronized override fun deleteAll() { sessions.clear() }
}
