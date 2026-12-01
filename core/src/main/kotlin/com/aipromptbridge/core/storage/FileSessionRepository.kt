package com.aipromptbridge.core.storage

import com.aipromptbridge.core.session.ChatSession
import com.aipromptbridge.core.session.SessionRepository
import com.aipromptbridge.core.session.StoredMessage
import java.io.File
import kotlinx.serialization.Serializable

@Serializable
internal data class SessionsFile(val nextId: Long = 1, val sessions: List<ChatSession> = emptyList())

/** JSON-file session store (simple and fine for a personal tool; swap for Room if history grows large). */
class FileSessionRepository(private val file: File) : SessionRepository {
    private fun read(): SessionsFile = file.readJsonOrNull(SessionsFile.serializer()) ?: SessionsFile()

    private fun write(data: SessionsFile) {
        file.writeTextAtomically(CoreJson.json.encodeToString(SessionsFile.serializer(), data))
    }

    @Synchronized override fun all(): List<ChatSession> = read().sessions.sortedByDescending { it.updatedAt }
    @Synchronized override fun get(id: Long): ChatSession? = read().sessions.firstOrNull { it.id == id }

    @Synchronized
    override fun create(origin: String, title: String, profileOverride: String?, now: Long, messages: List<StoredMessage>): ChatSession {
        val data = read()
        val session = ChatSession(data.nextId, origin, title, profileOverride, messages, now, now)
        write(SessionsFile(data.nextId + 1, data.sessions + session))
        return session
    }

    @Synchronized
    override fun save(session: ChatSession) {
        val data = read()
        if (session in data.sessions) return // identical copy already stored: nothing to write
        write(data.copy(sessions = data.sessions.filter { it.id != session.id } + session))
    }

    @Synchronized
    override fun delete(id: Long) {
        val data = read()
        if (data.sessions.none { it.id == id }) return
        write(data.copy(sessions = data.sessions.filter { it.id != id }))
    }

    /** Keeps `nextId`, so a session id is never handed out twice. */
    @Synchronized
    override fun deleteAll() {
        val data = read()
        if (data.sessions.isEmpty()) return
        write(data.copy(sessions = emptyList()))
    }
}
