package dev.libchara.calcora.data

import dev.libchara.calcora.engine.CalcResult
import dev.libchara.calcora.engine.EvalMode
import dev.libchara.calcora.engine.MathAstCodec
import dev.libchara.calcora.engine.MathEditorState
import dev.libchara.calcora.ui.HistoryLine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class WorkspaceSession(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val evalMode: EvalMode = EvalMode.Auto,
    val giacArchive: String = "",
    val editorAstJson: String = "",
    val history: List<HistoryLine> = emptyList(),
    val varCount: Int = 0
)

sealed interface RelativeTimeInfo {
    data object JustNow : RelativeTimeInfo
    data class MinutesAgo(val minutes: Int) : RelativeTimeInfo
    data class HoursAgo(val hours: Int) : RelativeTimeInfo
    data class DaysAgo(val days: Int) : RelativeTimeInfo
}

fun computeRelativeTime(updatedAtMs: Long, nowMs: Long): RelativeTimeInfo {
    val diffSec = ((nowMs - updatedAtMs) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> RelativeTimeInfo.JustNow
        diffSec < 3600L -> RelativeTimeInfo.MinutesAgo((diffSec / 60L).toInt().coerceAtLeast(1))
        diffSec < 86_400L -> RelativeTimeInfo.HoursAgo((diffSec / 3600L).toInt().coerceAtLeast(1))
        else -> RelativeTimeInfo.DaysAgo((diffSec / 86_400L).toInt().coerceAtLeast(1))
    }
}

interface SessionRepository {
    fun listSessions(): List<WorkspaceSession>
    fun activeSessionId(): String?
    fun setActiveSessionId(id: String)
    fun loadSession(id: String): WorkspaceSession?
    fun saveSession(session: WorkspaceSession)
    fun deleteSession(id: String)
    fun nowEpochMs(): Long
    fun nextSessionId(): String
}

object WorkspaceSessionCodec {
    private const val MAX_INLINE_HISTORY = 80

    fun encodeEditorState(state: MathEditorState): String {
        if (state.isEmpty) return ""
        return MathAstCodec.toJson(state.toRenderTree().first)
    }

    fun decodeEditorState(astJson: String): MathEditorState {
        if (astJson.isBlank()) return MathEditorState()
        return MathAstCodec.fromJson(astJson)?.let { MathEditorState.fromMathNode(it) } ?: MathEditorState()
    }

    fun encodeIndex(sessions: List<WorkspaceSession>): String {
        val arr = JSONArray()
        sessions.forEach { s ->
            arr.put(
                JSONObject()
                    .put("id", s.id)
                    .put("title", s.title)
                    .put("updatedAt", s.updatedAt)
                    .put("evalMode", s.evalMode.name)
                    .put("varCount", s.varCount)
            )
        }
        return arr.toString()
    }

    fun decodeIndex(raw: String): List<WorkspaceSession> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").trim()
                    if (id.isEmpty()) continue
                    add(
                        WorkspaceSession(
                            id = id,
                            title = obj.optString("title").ifBlank { "Workspace" },
                            updatedAt = obj.optLong("updatedAt", 0L),
                            evalMode = parseEvalMode(obj.optString("evalMode", EvalMode.Auto.name)),
                            varCount = obj.optInt("varCount", 0)
                        )
                    )
                }
            }.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    fun encodeSession(session: WorkspaceSession): String {
        val histArr = JSONArray()
        session.history.takeLast(MAX_INLINE_HISTORY).forEach { line ->
            val r = line.result
            histArr.put(
                JSONObject()
                    .put("id", line.id)
                    .put("input", line.input)
                    .put("inputAstJson", line.inputAstJson)
                    .put(
                        "result",
                        JSONObject()
                            .put("input", r.input)
                            .put("symbolic", r.symbolic)
                            .put("numeric", r.numeric)
                            .put("latex", r.latex)
                            .put("numericLatex", r.numericLatex)
                            .put("astJson", r.astJson)
                            .put("numericAstJson", r.numericAstJson)
                            .put("inputAstJson", r.inputAstJson)
                            .put("error", r.error ?: "")
                            .put("mode", r.mode.name)
                            .put("backend", r.backend)
                            .put("isPlot", r.isPlot)
                            .put("plotData", r.plotData)
                    )
            )
        }
        return JSONObject()
            .put("id", session.id)
            .put("title", session.title)
            .put("updatedAt", session.updatedAt)
            .put("evalMode", session.evalMode.name)
            .put("giacArchive", session.giacArchive)
            .put("editorAstJson", session.editorAstJson)
            .put("varCount", session.varCount)
            .put("history", histArr)
            .toString()
    }

    fun decodeSession(raw: String): WorkspaceSession? {
        if (raw.isBlank()) return null
        return runCatching {
            val obj = JSONObject(raw)
            val id = obj.optString("id").trim()
            if (id.isEmpty()) return null
            val histArr = obj.optJSONArray("history") ?: JSONArray()
            val history = buildList(histArr.length()) {
                for (i in 0 until histArr.length()) {
                    val hObj = histArr.optJSONObject(i) ?: continue
                    val rObj = hObj.optJSONObject("result") ?: JSONObject()
                    val expr = hObj.optString("input").ifEmpty { hObj.optString("expression") }
                    val inAst = hObj.optString("inputAstJson")
                    val mode = parseEvalMode(rObj.optString("mode", EvalMode.Auto.name))
                    val result = CalcResult(
                        input = rObj.optString("input", expr),
                        symbolic = rObj.optString("symbolic"),
                        numeric = rObj.optString("numeric"),
                        latex = rObj.optString("latex"),
                        numericLatex = rObj.optString("numericLatex"),
                        astJson = rObj.optString("astJson"),
                        numericAstJson = rObj.optString("numericAstJson"),
                        inputAstJson = rObj.optString("inputAstJson", inAst),
                        error = rObj.optString("error").takeIf { it.isNotBlank() },
                        mode = mode,
                        backend = rObj.optString("backend", "native"),
                        isPlot = rObj.optBoolean("isPlot", false),
                        plotData = rObj.optString("plotData")
                    )
                    add(
                        HistoryLine(
                            input = expr,
                            result = result,
                            inputAstJson = inAst,
                            id = hObj.optLong("id", i.toLong())
                        )
                    )
                }
            }
            WorkspaceSession(
                id = id,
                title = obj.optString("title").ifBlank { "Workspace" },
                updatedAt = obj.optLong("updatedAt", 0L),
                evalMode = parseEvalMode(obj.optString("evalMode", EvalMode.Auto.name)),
                giacArchive = obj.optString("giacArchive"),
                editorAstJson = obj.optString("editorAstJson"),
                history = history,
                varCount = obj.optInt("varCount", 0)
            )
        }.getOrNull()
    }

    private fun parseEvalMode(raw: String): EvalMode =
        EvalMode.entries.firstOrNull { it.name == raw } ?: EvalMode.Auto
}

data class ImportedSessionPayload(
    val title: String,
    val evalMode: EvalMode,
    val giacArchive: String,
    val editorAstJson: String = "",
    val history: List<HistoryLine> = emptyList()
)

object XcasSessionArchiveCodec {
    private const val B64_PREFIX = "GIAC_B64:"
    private const val ARCHIVE_HEADER = "giac archive\n"
    private const val B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun suggestedExportFileName(title: String): String {
        val base = title.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .trim('_', '.')
            .ifEmpty { "calcora_session" }
        return "$base.cas"
    }

    fun encodeArchiveBytes(giacArchive: String): ByteArray {
        val trimmed = giacArchive.trim()
        if (trimmed.isEmpty()) return ByteArray(0)
        if (trimmed.startsWith(B64_PREFIX)) {
            return decodeBase64(trimmed.substring(B64_PREFIX.length)) ?: ByteArray(0)
        }
        return giacArchive.encodeToByteArray()
    }

    fun decodeImportedBytes(
        bytes: ByteArray,
        fileName: String?,
        fallbackTitle: String,
        defaultMode: EvalMode
    ): ImportedSessionPayload? {
        if (bytes.isEmpty()) return null
        val derivedTitle = deriveTitle(fileName, fallbackTitle)
        val rawBytes = if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) {
            bytes.copyOfRange(3, bytes.size)
        } else bytes
        val headerLf = ARCHIVE_HEADER.encodeToByteArray()
        val headerCrLf = "giac archive\r\n".encodeToByteArray()
        if (rawBytes.size >= headerLf.size && headerLf.indices.all { rawBytes[it] == headerLf[it] }) {
            return ImportedSessionPayload(
                title = derivedTitle,
                evalMode = defaultMode,
                giacArchive = B64_PREFIX + encodeBase64(rawBytes)
            )
        }
        if (rawBytes.size >= headerCrLf.size && headerCrLf.indices.all { rawBytes[it] == headerCrLf[it] }) {
            val normalized = headerLf + rawBytes.copyOfRange(headerCrLf.size, rawBytes.size)
            return ImportedSessionPayload(
                title = derivedTitle,
                evalMode = defaultMode,
                giacArchive = B64_PREFIX + encodeBase64(normalized)
            )
        }

        val text = runCatching { rawBytes.decodeToString() }.getOrNull()?.trim() ?: return null
        if (text.startsWith(B64_PREFIX)) {
            return ImportedSessionPayload(
                title = derivedTitle,
                evalMode = defaultMode,
                giacArchive = text
            )
        }
        if (text.startsWith("{")) {
            val session = WorkspaceSessionCodec.decodeSession(text) ?: return null
            return ImportedSessionPayload(
                title = session.title.ifBlank { derivedTitle },
                evalMode = session.evalMode,
                giacArchive = session.giacArchive,
                editorAstJson = session.editorAstJson,
                history = session.history
            )
        }
        return null
    }

    private fun deriveTitle(fileName: String?, fallbackTitle: String): String {
        val clean = fileName.orEmpty().trim()
        if (clean.isEmpty()) return fallbackTitle
        val stripped = clean.replace(Regex("\\.(cas|xws|xcas|giac|json)$", RegexOption.IGNORE_CASE), "").trim()
        return stripped.ifEmpty { fallbackTitle }
    }

    internal fun encodeBase64(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val out = StringBuilder(((bytes.size + 2) / 3) * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val hasB1 = i + 1 < bytes.size
            val hasB2 = i + 2 < bytes.size
            val b1 = if (hasB1) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) bytes[i + 2].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            out.append(B64_ALPHABET[(triple ushr 18) and 0x3F])
            out.append(B64_ALPHABET[(triple ushr 12) and 0x3F])
            out.append(if (hasB1) B64_ALPHABET[(triple ushr 6) and 0x3F] else '=')
            out.append(if (hasB2) B64_ALPHABET[triple and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    internal fun decodeBase64(encoded: String): ByteArray? {
        val out = ArrayList<Byte>((encoded.length * 3) / 4)
        var acc = 0
        var bits = -8
        for (ch in encoded) {
            if (ch.isWhitespace()) continue
            if (ch == '=') break
            val d = when (ch) {
                in 'A'..'Z' -> ch.code - 'A'.code
                in 'a'..'z' -> ch.code - 'a'.code + 26
                in '0'..'9' -> ch.code - '0'.code + 52
                '+' -> 62
                '/' -> 63
                else -> return null
            }
            acc = (acc shl 6) or d
            bits += 6
            if (bits >= 0) {
                out.add(((acc ushr bits) and 0xFF).toByte())
                bits -= 8
            }
        }
        return out.toByteArray()
    }
}

class FileSessionStorage(private val rootDir: File) {
    private val indexFile: File get() = File(rootDir, "index.json")
    private val activeFile: File get() = File(rootDir, "active_id.txt")

    private fun ensureDir() {
        if (!rootDir.exists()) rootDir.mkdirs()
    }

    private fun safeSessionFile(id: String): File {
        val clean = id.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return File(rootDir, "session_$clean.json")
    }

    fun listSessions(): List<WorkspaceSession> {
        ensureDir()
        if (!indexFile.exists()) return emptyList()
        return WorkspaceSessionCodec.decodeIndex(indexFile.readText())
    }

    fun activeSessionId(): String? {
        ensureDir()
        if (!activeFile.exists()) return null
        return activeFile.readText().trim().takeIf { it.isNotEmpty() }
    }

    fun setActiveSessionId(id: String) {
        ensureDir()
        activeFile.writeText(id.trim())
    }

    fun loadSession(id: String): WorkspaceSession? {
        ensureDir()
        val f = safeSessionFile(id)
        if (!f.exists()) return null
        return WorkspaceSessionCodec.decodeSession(f.readText())
    }

    fun saveSession(session: WorkspaceSession) {
        ensureDir()
        safeSessionFile(session.id).writeText(WorkspaceSessionCodec.encodeSession(session))
        val existing = listSessions().filterNot { it.id == session.id }
        val updated = (listOf(session.copy(giacArchive = "", editorAstJson = "", history = emptyList())) + existing)
            .sortedByDescending { it.updatedAt }
        indexFile.writeText(WorkspaceSessionCodec.encodeIndex(updated))
    }

    fun deleteSession(id: String) {
        ensureDir()
        safeSessionFile(id).delete()
        val remaining = listSessions().filterNot { it.id == id }
        indexFile.writeText(WorkspaceSessionCodec.encodeIndex(remaining))
        if (activeSessionId() == id) {
            val nextId = remaining.firstOrNull()?.id.orEmpty()
            activeFile.writeText(nextId)
        }
    }
}
