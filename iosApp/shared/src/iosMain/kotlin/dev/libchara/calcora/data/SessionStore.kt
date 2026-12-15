package dev.libchara.calcora.data

import androidx.compose.ui.platform.IOSContext
import java.io.File
import kotlin.random.Random
import platform.Foundation.NSDate
import platform.Foundation.timeIntervalSince1970

class SessionStore(context: IOSContext) : SessionRepository {
    private val storage = FileSessionStorage(File(context.filesDir, "sessions"))

    override fun listSessions(): List<WorkspaceSession> = storage.listSessions()

    override fun activeSessionId(): String? = storage.activeSessionId()

    override fun setActiveSessionId(id: String) = storage.setActiveSessionId(id)

    override fun loadSession(id: String): WorkspaceSession? = storage.loadSession(id)

    override fun saveSession(session: WorkspaceSession) = storage.saveSession(session)

    override fun deleteSession(id: String) = storage.deleteSession(id)

    override fun nowEpochMs(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

    override fun nextSessionId(): String =
        "ws_${nowEpochMs()}_${Random.nextInt(1000, 9999)}"
}
