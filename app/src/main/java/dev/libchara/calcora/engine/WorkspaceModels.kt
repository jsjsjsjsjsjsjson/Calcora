package dev.libchara.calcora.engine

import org.json.JSONArray
import org.json.JSONObject

enum class VarKind(val wireName: String, val sortOrder: Int) {
    Var("var", 0),
    Func("func", 1),
    Assume("assume", 2),
    Plot("plot", 3);

    companion object {
        fun fromWire(value: String): VarKind = entries.firstOrNull { it.wireName == value } ?: Var
    }
}

data class VarInfo(
    val name: String,
    val kind: VarKind,
    val valueText: String,
    val astJson: String = "",
    val approxText: String = "",
    val bodyText: String = "",
    val bodyAstJson: String = "",
    val params: List<String> = emptyList(),
    val exportable: Boolean = false
)

data class EngineOpResult(
    val ok: Boolean,
    val error: String = ""
)

object WorkspaceEngineJson {
    fun parseVariables(raw: String): List<VarInfo> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val name = obj.optString("name").trim()
                    if (name.isEmpty()) continue
                    val paramsArr = obj.optJSONArray("params") ?: JSONArray()
                    val params = buildList(paramsArr.length()) {
                        for (p in 0 until paramsArr.length()) {
                            paramsArr.optString(p).trim().takeIf { it.isNotEmpty() }?.let(::add)
                        }
                    }
                    val kind = VarKind.fromWire(obj.optString("kind", "var"))
                    val valueText = obj.optString("valueText")
                    val exportable = if (obj.has("exportable")) {
                        obj.optBoolean("exportable", false)
                    } else {
                        kind == VarKind.Var && valueText.isNotBlank() && !valueText.equals("undef", ignoreCase = true)
                    }
                    add(
                        VarInfo(
                            name = name,
                            kind = kind,
                            valueText = valueText,
                            astJson = obj.optString("astJson"),
                            approxText = obj.optString("approxText"),
                            bodyText = obj.optString("bodyText"),
                            bodyAstJson = obj.optString("bodyAstJson"),
                            params = params,
                            exportable = exportable
                        )
                    )
                }
            }.sortedWith(compareBy<VarInfo> { it.kind.sortOrder }.thenBy { it.name.lowercase() })
        }.getOrDefault(emptyList())
    }

    fun parseOpResult(raw: String): EngineOpResult = runCatching {
        if (raw.isBlank()) return EngineOpResult(ok = false, error = "Empty engine response")
        val obj = JSONObject(raw)
        EngineOpResult(
            ok = obj.optBoolean("ok", false),
            error = obj.optString("error")
        )
    }.getOrElse { EngineOpResult(ok = false, error = it.message ?: "Invalid engine response") }
}

private val VALID_SYMBOL_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]{0,63}$")
private val RESERVED_SYMBOLS = setOf("pi", "e", "i", "infinity", "oo", "undef", "ans", "true", "false")
private val DOMAIN_ASSUME_WORDS = setOf("real", "integer", "complex", "float", "DOM_INT", "DOM_REAL", "DOM_FLOAT", "DOM_COMPLEX")

fun isValidWorkspaceSymbol(name: String): Boolean {
    val trimmed = name.trim()
    return VALID_SYMBOL_REGEX.matches(trimmed) && trimmed !in RESERVED_SYMBOLS
}

fun buildFunctionDefinitionExpr(paramsRaw: String, bodyRaw: String): String {
    val cleanParams = paramsRaw.trim().removePrefix("(").removeSuffix(")")
        .split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString(",")
    val cleanBody = bodyRaw.trim()
    return "($cleanParams)->($cleanBody)"
}

fun buildAssumeCommand(nameRaw: String, constraintRaw: String): String {
    val name = nameRaw.trim()
    val constraint = constraintRaw.trim()
    if (constraint.startsWith("assume(")) return constraint
    if (constraint.isEmpty()) return "assume($name,real)"
    if (constraint in DOMAIN_ASSUME_WORDS) return "assume($name,$constraint)"
    if (constraint.startsWith(",")) return "assume($name$constraint)"
    val firstChar = constraint.first()
    if (firstChar in setOf('<', '>', '=', '!', '≠', '≤', '≥')) {
        return "assume($name$constraint)"
    }
    return "assume($constraint)"
}
