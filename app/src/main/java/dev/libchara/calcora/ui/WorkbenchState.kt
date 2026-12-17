package dev.libchara.calcora.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.libchara.calcora.data.DataImportSource
import dev.libchara.calcora.data.ExportedVarData
import dev.libchara.calcora.data.SessionRepository
import dev.libchara.calcora.data.WorkspaceSession
import dev.libchara.calcora.data.WorkspaceSessionCodec
import dev.libchara.calcora.data.XcasSessionArchiveCodec
import dev.libchara.calcora.engine.CalcResult
import dev.libchara.calcora.engine.EngineOpResult
import dev.libchara.calcora.engine.EvalMode
import dev.libchara.calcora.engine.GiacEngine
import dev.libchara.calcora.engine.MathAstCodec
import dev.libchara.calcora.engine.MathEditorState
import dev.libchara.calcora.engine.VarInfo
import dev.libchara.calcora.engine.VarKind
import dev.libchara.calcora.engine.buildAssumeCommand
import dev.libchara.calcora.engine.buildFunctionDefinitionExpr
import dev.libchara.calcora.engine.isValidWorkspaceSymbol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface VarEditorRequest {
    data class Variable(val existing: VarInfo? = null) : VarEditorRequest
    data class Function(val existing: VarInfo? = null) : VarEditorRequest
    data class Assume(val initialName: String = "") : VarEditorRequest
}

@Stable
class WorkbenchController(
    private val sessionRepo: SessionRepository,
    private val scope: CoroutineScope,
    initialMode: EvalMode
) {
    private val ioMutex = Mutex()

    var sessions by mutableStateOf<List<WorkspaceSession>>(emptyList())
        private set
    var activeSessionId by mutableStateOf<String?>(null)
        private set
    var activeSessionTitle by mutableStateOf("")
        private set
    var workspaceVars by mutableStateOf<List<VarInfo>>(emptyList())
        private set
    var sessionReady by mutableStateOf(false)
        private set

    var calcState by mutableStateOf(MathEditorState())
    var calcResult by mutableStateOf<CalcResult?>(null)
    var calcMode by mutableStateOf(initialMode)
    val calcHistory = mutableStateListOf<HistoryLine>()

    var sessionSheetOpen by mutableStateOf(false)
    var varSheetOpen by mutableStateOf(false)
    var varEditorRequest by mutableStateOf<VarEditorRequest?>(null)
    var dataImportRequest by mutableStateOf<DataImportSource?>(null)
    var dataExportRequest by mutableStateOf<VarInfo?>(null)
    private val audioSampleRates = mutableMapOf<String, Int>()
    private var sessionsEpoch = 0

    fun audioSampleRateFor(name: String): Int? = audioSampleRates[name.trim()]

    private fun publishSessions(list: List<WorkspaceSession>) {
        sessionsEpoch++
        sessions = list
    }

    fun nowEpochMs(): Long = sessionRepo.nowEpochMs()

    suspend fun initialize(
        initEngine: suspend () -> Unit,
        defaultTitle: String,
        defaultMode: EvalMode,
        languageCode: Int
    ) {
        initEngine()
        ioMutex.withLock {
            val existing = withContext(Dispatchers.Default) { sessionRepo.listSessions() }
            val activeId = withContext(Dispatchers.Default) { sessionRepo.activeSessionId() }
            val loaded = withContext(Dispatchers.Default) {
                activeId?.let { sessionRepo.loadSession(it) }
                    ?: existing.firstOrNull()?.let { sessionRepo.loadSession(it.id) }
            }
            if (loaded != null) {
                withContext(Dispatchers.Default) {
                    GiacEngine.restoreSessionArchive(loaded.giacArchive)
                }
                GiacEngine.setLanguage(languageCode)
                val vars = withContext(Dispatchers.Default) { GiacEngine.inspectVariables() }
                applySessionOnMain(loaded, vars)
            } else {
                GiacEngine.setLanguage(languageCode)
                val fresh = WorkspaceSession(
                    id = sessionRepo.nextSessionId(),
                    title = defaultTitle,
                    updatedAt = sessionRepo.nowEpochMs(),
                    evalMode = defaultMode
                )
                withContext(Dispatchers.Default) {
                    sessionRepo.saveSession(fresh)
                    sessionRepo.setActiveSessionId(fresh.id)
                }
                val vars = withContext(Dispatchers.Default) { GiacEngine.inspectVariables() }
                applySessionOnMain(fresh, vars)
            }
            publishSessions(withContext(Dispatchers.Default) { sessionRepo.listSessions() })
            sessionReady = true
        }
    }

    private fun applySessionOnMain(session: WorkspaceSession, vars: List<VarInfo>) {
        activeSessionId = session.id
        activeSessionTitle = session.title
        calcMode = session.evalMode
        calcState = WorkspaceSessionCodec.decodeEditorState(session.editorAstJson)
        calcHistory.clear()
        calcHistory.addAll(session.history)
        calcResult = session.history.lastOrNull()?.result
        workspaceVars = vars
    }

    fun saveCheckpointAsync() {
        if (!sessionReady) return
        scope.launch {
            ioMutex.withLock {
                persistCurrentLocked()
            }
        }
    }

    fun onEvaluationCompleted() {
        saveCheckpointAsync()
    }

    private suspend fun persistCurrentLocked(
        touchTimestamp: Boolean = true,
        publishList: Boolean = true
    ): WorkspaceSession? {
        if (!sessionReady) return null
        val currentId = activeSessionId ?: return null
        val currentTitle = activeSessionTitle.ifBlank { "Workspace" }
        val modeSnapshot = calcMode
        val stateSnapshot = calcState
        val historySnapshot = calcHistory.toList()
        val prevTimestamp = sessions.firstOrNull { it.id == currentId }?.updatedAt ?: 0L
        val updatedAt = if (touchTimestamp || prevTimestamp <= 0L) sessionRepo.nowEpochMs() else prevTimestamp

        val (session, vars) = withContext(Dispatchers.Default) {
            val archive = GiacEngine.exportSessionArchive()
            val vars = GiacEngine.inspectVariables()
            val editorAst = WorkspaceSessionCodec.encodeEditorState(stateSnapshot)
            val built = WorkspaceSession(
                id = currentId,
                title = currentTitle,
                updatedAt = updatedAt,
                evalMode = modeSnapshot,
                giacArchive = archive,
                editorAstJson = editorAst,
                history = historySnapshot,
                varCount = vars.size
            )
            sessionRepo.saveSession(built)
            sessionRepo.setActiveSessionId(currentId)
            built to vars
        }
        workspaceVars = vars
        if (publishList) {
            publishSessions(withContext(Dispatchers.Default) { sessionRepo.listSessions() })
        }
        return session
    }

    suspend fun saveVariable(name: String, expr: String): EngineOpResult = ioMutex.withLock {
        val op = withContext(Dispatchers.Default) { GiacEngine.setVariable(name, expr) }
        if (op.ok) {
            audioSampleRates.remove(name.trim())
            persistCurrentLocked()
        }
        op
    }

    suspend fun saveVariableData(
        name: String,
        values: DoubleArray,
        rows: Int,
        cols: Int,
        isMatrix: Boolean,
        sampleRateHz: Int? = null
    ): EngineOpResult = ioMutex.withLock {
        val op = withContext(Dispatchers.Default) {
            GiacEngine.setVariableData(name, values, rows, cols, isMatrix)
        }
        if (op.ok) {
            val clean = name.trim()
            if (sampleRateHz != null && sampleRateHz > 0) {
                audioSampleRates[clean] = sampleRateHz
            } else {
                audioSampleRates.remove(clean)
            }
            persistCurrentLocked()
        }
        op
    }

    suspend fun saveFunction(name: String, params: String, bodyExpr: String): EngineOpResult {
        val cleanName = name.trim()
        if (!isValidWorkspaceSymbol(cleanName)) {
            return EngineOpResult(ok = false, error = "Invalid symbol name: $cleanName")
        }
        val paramList = params.trim().removePrefix("(").removeSuffix(")")
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val invalidParam = paramList.firstOrNull { !isValidWorkspaceSymbol(it) }
        if (invalidParam != null) {
            return EngineOpResult(ok = false, error = "Invalid parameter name: $invalidParam")
        }
        if (bodyExpr.isBlank()) {
            return EngineOpResult(ok = false, error = "Function body cannot be empty")
        }
        val defExpr = buildFunctionDefinitionExpr(params, bodyExpr)
        return saveVariable(cleanName, defExpr)
    }

    suspend fun addAssumption(name: String, constraint: String): EngineOpResult = ioMutex.withLock {
        val cleanName = name.trim()
        if (!isValidWorkspaceSymbol(cleanName)) {
            return@withLock EngineOpResult(ok = false, error = "Invalid symbol name: $cleanName")
        }
        val cmd = buildAssumeCommand(cleanName, constraint)
        val res = withContext(Dispatchers.Default) { GiacEngine.evaluateRawXcas(cmd) }
        if (res.error != null) {
            return@withLock EngineOpResult(ok = false, error = res.error)
        }
        persistCurrentLocked()
        EngineOpResult(ok = true)
    }

    fun purgeVariableAsync(name: String) {
        scope.launch {
            ioMutex.withLock {
                audioSampleRates.remove(name.trim())
                withContext(Dispatchers.Default) { GiacEngine.purgeVariable(name) }
                persistCurrentLocked()
            }
        }
    }

    fun clearAllVariablesAsync() {
        scope.launch {
            ioMutex.withLock {
                audioSampleRates.clear()
                withContext(Dispatchers.Default) { GiacEngine.resetSession() }
                persistCurrentLocked()
            }
        }
    }

    fun insertVariableToken(varInfo: VarInfo) {
        val token = if (varInfo.kind == VarKind.Func) "${varInfo.name}(□)" else varInfo.name
        calcState = calcState.insertText(token)
        varSheetOpen = false
    }

    fun openEditorForLastAns(): MathEditorState? {
        val last = calcResult?.takeIf { !it.isError && it.primary.isNotBlank() } ?: return null
        val node = MathAstCodec.fromJson(last.astJson)
        return if (node != null) MathEditorState.fromMathNode(node) else null
    }

    fun createNewSessionAsync(title: String, defaultMode: EvalMode) {
        scope.launch {
            ioMutex.withLock {
                persistCurrentLocked()
                withContext(Dispatchers.Default) { GiacEngine.resetSession() }
                val fresh = WorkspaceSession(
                    id = sessionRepo.nextSessionId(),
                    title = title.trim().ifEmpty { "Workspace" },
                    updatedAt = sessionRepo.nowEpochMs(),
                    evalMode = defaultMode
                )
                withContext(Dispatchers.Default) {
                    sessionRepo.saveSession(fresh)
                    sessionRepo.setActiveSessionId(fresh.id)
                }
                val vars = withContext(Dispatchers.Default) { GiacEngine.inspectVariables() }
                applySessionOnMain(fresh, vars)
                publishSessions(withContext(Dispatchers.Default) { sessionRepo.listSessions() })
                sessionSheetOpen = false
            }
        }
    }

    fun forkActiveSessionAsync(title: String) {
        scope.launch {
            ioMutex.withLock {
                val base = persistCurrentLocked() ?: return@withLock
                val forked = base.copy(
                    id = sessionRepo.nextSessionId(),
                    title = title.trim().ifEmpty { "Fork" },
                    updatedAt = sessionRepo.nowEpochMs()
                )
                withContext(Dispatchers.Default) {
                    sessionRepo.saveSession(forked)
                    sessionRepo.setActiveSessionId(forked.id)
                }
                activeSessionId = forked.id
                activeSessionTitle = forked.title
                publishSessions(withContext(Dispatchers.Default) { sessionRepo.listSessions() })
                sessionSheetOpen = false
            }
        }
    }

    fun switchSessionAsync(targetId: String) {
        if (targetId == activeSessionId) {
            sessionSheetOpen = false
            return
        }
        scope.launch {
            val pendingSort = ioMutex.withLock {
                persistCurrentLocked(touchTimestamp = false, publishList = false)
                val loaded = withContext(Dispatchers.Default) { sessionRepo.loadSession(targetId) }
                    ?: return@withLock null
                val touchedTarget = loaded.copy(updatedAt = sessionRepo.nowEpochMs())
                val updatedSessions = withContext(Dispatchers.Default) {
                    sessionRepo.saveSession(touchedTarget)
                    GiacEngine.restoreSessionArchive(touchedTarget.giacArchive)
                    sessionRepo.setActiveSessionId(touchedTarget.id)
                    sessionRepo.listSessions()
                }
                val vars = withContext(Dispatchers.Default) { GiacEngine.inspectVariables() }
                applySessionOnMain(touchedTarget, vars)
                sessionSheetOpen = false
                val epoch = ++sessionsEpoch
                epoch to updatedSessions
            } ?: return@launch

            // Keep the current row order intact while the sheet slides closed, then reorder off-screen.
            delay(220)
            val (epoch, updatedSessions) = pendingSort
            if (sessionsEpoch == epoch && !sessionSheetOpen) {
                publishSessions(updatedSessions)
            }
        }
    }

    fun renameSessionAsync(sessionId: String, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isEmpty()) return
        scope.launch {
            ioMutex.withLock {
                if (sessionId == activeSessionId) {
                    activeSessionTitle = clean
                    persistCurrentLocked()
                } else {
                    val existing = withContext(Dispatchers.Default) { sessionRepo.loadSession(sessionId) }
                        ?: return@withLock
                    withContext(Dispatchers.Default) {
                        sessionRepo.saveSession(existing.copy(title = clean))
                    }
                    publishSessions(withContext(Dispatchers.Default) { sessionRepo.listSessions() })
                }
            }
        }
    }

    fun deleteSessionAsync(sessionId: String, defaultTitle: String, defaultMode: EvalMode) {
        scope.launch {
            ioMutex.withLock {
                val wasActive = sessionId == activeSessionId
                withContext(Dispatchers.Default) { sessionRepo.deleteSession(sessionId) }
                val remaining = withContext(Dispatchers.Default) { sessionRepo.listSessions() }
                if (wasActive) {
                    val replacement = remaining.firstOrNull()?.let { meta ->
                        withContext(Dispatchers.Default) { sessionRepo.loadSession(meta.id) }
                    }
                    if (replacement != null) {
                        withContext(Dispatchers.Default) {
                            GiacEngine.restoreSessionArchive(replacement.giacArchive)
                            sessionRepo.setActiveSessionId(replacement.id)
                        }
                        val vars = withContext(Dispatchers.Default) { GiacEngine.inspectVariables() }
                        applySessionOnMain(replacement, vars)
                    } else {
                        withContext(Dispatchers.Default) { GiacEngine.resetSession() }
                        val fresh = WorkspaceSession(
                            id = sessionRepo.nextSessionId(),
                            title = defaultTitle,
                            updatedAt = sessionRepo.nowEpochMs(),
                            evalMode = defaultMode
                        )
                        withContext(Dispatchers.Default) {
                            sessionRepo.saveSession(fresh)
                            sessionRepo.setActiveSessionId(fresh.id)
                        }
                        applySessionOnMain(fresh, emptyList())
                    }
                }
                publishSessions(withContext(Dispatchers.Default) { sessionRepo.listSessions() })
            }
        }
    }

    suspend fun loadExportableVarData(name: String): ExportedVarData = ioMutex.withLock {
        withContext(Dispatchers.Default) {
            GiacEngine.exportVariableData(name)
        }
    }

    suspend fun exportSessionBytes(sessionId: String): Pair<String, ByteArray>? = ioMutex.withLock {
        val target = if (sessionId == activeSessionId) {
            persistCurrentLocked(touchTimestamp = false, publishList = false)
        } else {
            withContext(Dispatchers.Default) { sessionRepo.loadSession(sessionId) }
        } ?: return@withLock null

        val archive = target.giacArchive.ifBlank {
            if (target.id == activeSessionId) withContext(Dispatchers.Default) { GiacEngine.exportSessionArchive() }
            else ""
        }
        val bytes = withContext(Dispatchers.Default) {
            XcasSessionArchiveCodec.encodeArchiveBytes(archive)
        }
        if (bytes.isEmpty()) return@withLock null
        XcasSessionArchiveCodec.suggestedExportFileName(target.title) to bytes
    }

    fun importSessionBytesAsync(
        fileName: String?,
        bytes: ByteArray,
        defaultTitle: String,
        defaultMode: EvalMode,
        onComplete: (Boolean, String?) -> Unit
    ) {
        scope.launch {
            val payload = withContext(Dispatchers.Default) {
                XcasSessionArchiveCodec.decodeImportedBytes(bytes, fileName, defaultTitle, defaultMode)
            }
            if (payload == null) {
                onComplete(false, null)
                return@launch
            }
            var errorMessage: String? = null
            var importedTitle: String? = null
            ioMutex.withLock {
                val prev = persistCurrentLocked(touchTimestamp = false, publishList = false)
                val restoreResult = withContext(Dispatchers.Default) {
                    GiacEngine.restoreSessionArchive(payload.giacArchive)
                }
                if (!restoreResult.ok) {
                    if (prev != null) {
                        withContext(Dispatchers.Default) { GiacEngine.restoreSessionArchive(prev.giacArchive) }
                    }
                    errorMessage = restoreResult.error
                    return@withLock
                }
                val vars = withContext(Dispatchers.Default) { GiacEngine.inspectVariables() }
                val imported = WorkspaceSession(
                    id = sessionRepo.nextSessionId(),
                    title = payload.title,
                    updatedAt = sessionRepo.nowEpochMs(),
                    evalMode = payload.evalMode,
                    giacArchive = payload.giacArchive,
                    editorAstJson = payload.editorAstJson,
                    history = payload.history,
                    varCount = vars.size
                )
                withContext(Dispatchers.Default) {
                    sessionRepo.saveSession(imported)
                    sessionRepo.setActiveSessionId(imported.id)
                }
                applySessionOnMain(imported, vars)
                publishSessions(withContext(Dispatchers.Default) { sessionRepo.listSessions() })
                sessionSheetOpen = false
                importedTitle = imported.title
            }
            if (importedTitle != null) {
                onComplete(true, importedTitle)
            } else {
                onComplete(false, errorMessage)
            }
        }
    }
}

@Composable
fun rememberWorkbenchController(
    sessionRepo: SessionRepository,
    initialMode: EvalMode
): WorkbenchController {
    val scope = rememberCoroutineScope()
    return remember(sessionRepo) {
        WorkbenchController(sessionRepo = sessionRepo, scope = scope, initialMode = initialMode)
    }
}
