package dev.libchara.calcora.data

import android.content.Context
import java.io.File
import java.util.UUID

class SessionStore(context: Context) : SessionRepository {
    private val storage = FileSessionStorage(File(context.filesDir, "sessions"))

    override fun listSessions(): List<WorkspaceSession> = storage.listSessions()

    override fun activeSessionId(): String? = storage.activeSessionId()

    override fun setActiveSessionId(id: String) = storage.setActiveSessionId(id)

    override fun loadSession(id: String): WorkspaceSession? = storage.loadSession(id)

    override fun saveSession(session: WorkspaceSession) = storage.saveSession(session)

    override fun deleteSession(id: String) = storage.deleteSession(id)

    override fun nowEpochMs(): Long = System.currentTimeMillis()

    override fun nextSessionId(): String = "ws_${UUID.randomUUID().toString().take(8)}"
}
