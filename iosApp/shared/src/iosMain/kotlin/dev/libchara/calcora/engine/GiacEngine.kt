@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package dev.libchara.calcora.engine

import dev.libchara.calcora.data.DataExportCodec
import dev.libchara.calcora.data.ExportedVarData
import dev.libchara.calcora.generated.resources.Res
import dev.libchara.calcora.native.calcora_engine_evaluate
import dev.libchara.calcora.native.calcora_engine_export_session
import dev.libchara.calcora.native.calcora_engine_export_var_data
import dev.libchara.calcora.native.calcora_engine_export_var_doubles
import dev.libchara.calcora.native.calcora_engine_export_var_meta
import dev.libchara.calcora.native.calcora_engine_help
import dev.libchara.calcora.native.calcora_engine_init
import dev.libchara.calcora.native.calcora_engine_inspect_variables
import dev.libchara.calcora.native.calcora_engine_interrupt
import dev.libchara.calcora.native.calcora_engine_parse_ast
import dev.libchara.calcora.native.calcora_engine_plot_sample
import dev.libchara.calcora.native.calcora_engine_purge_variable
import dev.libchara.calcora.native.calcora_engine_reset
import dev.libchara.calcora.native.calcora_engine_restore_session
import dev.libchara.calcora.native.calcora_engine_set_language
import dev.libchara.calcora.native.calcora_engine_set_var_data
import dev.libchara.calcora.native.calcora_engine_set_variable
import dev.libchara.calcora.native.calcora_engine_version
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import org.json.JSONArray
import org.json.JSONObject

object GiacEngine {
    private var loaded = false
    private var helpSource = ""

    suspend fun initialize(@Suppress("UNUSED_PARAMETER") context: Any? = null) {
        init()
        runCatching {
            helpSource = Res.readBytes("files/aide_cas").decodeToString()
            HelpParser.loadFromString(helpSource)
        }
    }

    fun init(): Boolean {
        if (!loaded) runCatching { calcora_engine_init(); loaded = true }
        return loaded
    }

    fun evaluate(input: String, mode: EvalMode): CalcResult {
        if (!init()) return CalcResult(input = input, error = "Native backend failed to load", mode = mode, backend = "unavailable")
        val normalized = ExpressionFormatter.toEngineInput(input)
        val raw = calcora_engine_evaluate(normalized, mode.name)?.toKString().orEmpty()
        return parseResult(input, mode, raw)
    }

    fun evaluateRawXcas(input: String): CalcResult = evaluate(input, EvalMode.RawXcas)

    fun parseAst(expr: String): MathNode {
        if (expr.isBlank()) return MathNode.Text("")
        if (init()) {
            val normalized = ExpressionFormatter.toEngineInput(expr)
            val astRaw = calcora_engine_parse_ast(normalized)?.toKString().orEmpty()
            MathAstCodec.fromJson(astRaw)?.let { return it }
        }
        return NaturalMath.parse(expr)
    }

    fun resetSession() { if (init()) calcora_engine_reset() }
    fun interrupt() { if (init()) calcora_engine_interrupt() }
    fun version(): String = if (init()) calcora_engine_version()?.toKString().orEmpty() else "native unavailable"

    fun inspectVariables(): List<VarInfo> {
        if (!init()) return emptyList()
        return WorkspaceEngineJson.parseVariables(calcora_engine_inspect_variables()?.toKString().orEmpty())
    }

    fun setVariable(name: String, expr: String): EngineOpResult {
        if (!init()) return EngineOpResult(ok = false, error = "Native backend failed to load")
        val normalized = ExpressionFormatter.toEngineInput(expr)
        val raw = calcora_engine_set_variable(name.trim(), normalized)?.toKString().orEmpty()
        return WorkspaceEngineJson.parseOpResult(raw)
    }

    fun setVariableData(
        name: String,
        values: DoubleArray,
        rows: Int,
        cols: Int,
        isMatrix: Boolean
    ): EngineOpResult {
        if (!init()) return EngineOpResult(ok = false, error = "Native backend failed to load")
        if (values.isEmpty()) return EngineOpResult(ok = false, error = "Empty data array")
        val raw = values.usePinned { pinned ->
            calcora_engine_set_var_data(
                name.trim(),
                pinned.addressOf(0),
                rows,
                cols,
                if (isMatrix) 1 else 0
            )?.toKString().orEmpty()
        }
        return WorkspaceEngineJson.parseOpResult(raw)
    }

    fun purgeVariable(name: String): EngineOpResult {
        if (!init()) return EngineOpResult(ok = false, error = "Native backend failed to load")
        val raw = calcora_engine_purge_variable(name.trim())?.toKString().orEmpty()
        return WorkspaceEngineJson.parseOpResult(raw)
    }

    fun exportSessionArchive(): String = if (init()) calcora_engine_export_session()?.toKString().orEmpty() else ""

    fun restoreSessionArchive(archive: String): EngineOpResult {
        if (!init()) return EngineOpResult(ok = false, error = "Native backend failed to load")
        val raw = calcora_engine_restore_session(archive)?.toKString().orEmpty()
        return WorkspaceEngineJson.parseOpResult(raw)
    }

    fun exportVariableData(name: String): ExportedVarData {
        if (!init()) return ExportedVarData(false, emptyList(), "Native backend failed to load")
        val clean = name.trim()
        val metaRaw = calcora_engine_export_var_meta(clean)?.toKString().orEmpty()
        val meta = DataExportCodec.parseExportVarMetaJson(metaRaw)
        if (meta.error != null) {
            return ExportedVarData(false, emptyList(), meta.error)
        }
        if (meta.fastNumeric) {
            val totalLong = meta.rowCount.toLong() * meta.colCount.toLong()
            if (totalLong in 1L..1_000_000L) {
                val flat = DoubleArray(totalLong.toInt())
                val written = flat.usePinned { pinned ->
                    calcora_engine_export_var_doubles(clean, pinned.addressOf(0), totalLong.toInt())
                }
                if (written == totalLong.toInt()) {
                    return ExportedVarData(
                        isMatrix = meta.isMatrix,
                        dims = meta.dims,
                        flatValues = flat,
                        flatRowCount = meta.rowCount,
                        flatColCount = meta.colCount
                    )
                }
            }
        }
        val raw = calcora_engine_export_var_data(clean)?.toKString().orEmpty()
        return DataExportCodec.parseExportedVarDataJson(raw)
    }

    fun help(command: String): String {
        if (!init()) return ""
        HelpParser.lookup(command.trim())?.let { entry ->
            return buildString {
                appendLine("Description: ${entry.description}")
                if (entry.related.isNotEmpty()) appendLine("Related: ${entry.related.joinToString(", ")}")
                if (entry.examples.isNotBlank()) { appendLine("Examples:"); append(entry.examples) }
            }
        }
        val native = calcora_engine_help(command.trim())?.toKString().orEmpty()
        if (native.contains("See also:")) return "NoHelp:" + native.substringAfter("See also:").trim()
        val suggestions = HelpParser.search(command).take(9)
        return if (suggestions.isEmpty()) "" else "NoHelp:" + suggestions.mapIndexed { i, name -> "${i + 1}/ $name" }.joinToString(" ")
    }

    fun helpSearch(query: String) = HelpParser.search(query)
    fun helpSearchScored(query: String) = HelpParser.searchScored(query)

    fun plotSample(
        expr: String, varName: String = "x", xmin: Double = -10.0,
        xmax: Double = 10.0, samples: Int = 500
    ): List<Pair<Double, Double>> =
        plotSampleNullable(expr, varName, xmin, xmax, samples).mapNotNull { (x, y) -> y?.let { x to it } }

    fun plotSampleNullable(
        expr: String, varName: String = "x", xmin: Double = -10.0,
        xmax: Double = 10.0, samples: Int = 500
    ): List<Pair<Double, Double?>> {
        if (!init()) return emptyList()
        val raw = calcora_engine_plot_sample(expr, varName, xmin, xmax, samples)
            ?.toKString().orEmpty()
        return runCatching {
            val array = JSONArray(raw)
            List(array.length()) { index ->
                val pt = array.getJSONArray(index)
                val x = pt.getDouble(0)
                val y = if (pt.isNull(1)) null else pt.optDouble(1, Double.NaN).takeIf { it.isFinite() }
                x to y
            }
        }.getOrDefault(emptyList())
    }

    fun setLanguage(code: Int) {
        HelpParser.reloadForLanguage(if (code == 8) 8 else 2)
        if (init()) calcora_engine_set_language(code)
    }

    private fun parseResult(input: String, mode: EvalMode, raw: String): CalcResult = runCatching {
        val json = JSONObject(raw)
        CalcResult(
            input = input, symbolic = json.optString("symbolic"), numeric = json.optString("numeric"),
            latex = json.optString("latex"), numericLatex = json.optString("numericLatex"),
            astJson = json.optString("astJson"), numericAstJson = json.optString("numericAstJson"),
            error = json.optString("error").takeIf(String::isNotBlank), mode = mode,
            backend = json.optString("backend", "native"), isPlot = json.optBoolean("isGraphic"),
            plotData = json.optString("plotData")
        )
    }.getOrElse { CalcResult(input = input, symbolic = raw, mode = mode, backend = "native") }
}
