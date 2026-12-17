package dev.libchara.calcora.engine

import dev.libchara.calcora.data.DataExportCodec
import dev.libchara.calcora.data.ExportedVarData
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object GiacEngine {
    @Volatile
    private var loaded = false
    private var appContext: android.content.Context? = null

    fun initialize(context: android.content.Context) {
        appContext = context.applicationContext
        init()
    }

    @Synchronized
    fun init(): Boolean {
        if (loaded) return true
        return runCatching {
            System.loadLibrary("calcora")
            nativeInit()
            appContext?.let { ctx ->
                try {
                    val helpDir = File(ctx.filesDir, "giac_help")
                    helpDir.mkdirs()
                    val zhDir = File(helpDir, "zh")
                    zhDir.mkdirs()
                    for ((assetName, targetDir) in listOf("aide_cas" to helpDir, "zh/aide_cas" to zhDir)) {
                        val outFile = File(targetDir, "aide_cas")
                        if (!outFile.exists()) {
                            ctx.assets.open(assetName).use { input ->
                                outFile.outputStream().use { output -> input.copyTo(output) }
                            }
                        }
                    }
                    nativeSetHelpDir(helpDir.absolutePath + "/")
                    ctx.assets.open("aide_cas").use { HelpParser.loadFromStream(it) }
                } catch (_: Exception) { }
            }
            loaded = true
        }.isSuccess
    }

    fun evaluate(input: String, mode: EvalMode): CalcResult {
        if (!init()) {
            return CalcResult(input = input, error = "Native backend failed to load", mode = mode, backend = "unavailable")
        }
        val normalized = ExpressionFormatter.toEngineInput(input)
        return parseResult(
            input = input,
            mode = mode,
            raw = if (mode == EvalMode.RawXcas) nativeEvaluateRawXcas(normalized) else nativeEvaluate(normalized, mode.name)
        )
    }

    fun evaluateRawXcas(input: String): CalcResult = evaluate(input, EvalMode.RawXcas)

    /**
     * Parses [expr] using Giac's native parser (without evaluation) and returns a
     * structured [MathNode] tree, falling back to the local Xcas parser if needed.
     */
    fun parseAst(expr: String): MathNode {
        if (expr.isBlank()) return MathNode.Text("")
        if (init()) {
            val normalized = ExpressionFormatter.toEngineInput(expr)
            val astRaw = runCatching { nativeParseAst(normalized) }.getOrNull().orEmpty()
            MathAstCodec.fromJson(astRaw)?.let { return it }
        }
        return NaturalMath.parse(expr)
    }

    fun resetSession() {
        if (init()) nativeReset()
    }

    fun interrupt() {
        if (init()) nativeInterrupt()
    }

    fun version(): String = if (init()) nativeVersion() else "native unavailable"

    fun help(command: String): String {
        if (!init()) return ""
        val entry = HelpParser.lookup(command.trim())
        if (entry != null) {
            return buildString {
                appendLine("Description: " + entry.description)
                if (entry.related.isNotEmpty()) {
                    appendLine("Related: " + entry.related.joinToString(", "))
                }
                if (entry.examples.isNotBlank()) {
                    appendLine("Examples:")
                    append(entry.examples)
                }
            }
        }
        val native = nativeHelp(command.trim())
        if (native.contains("See also:")) {
            val see = native.substringAfter("See also:").trim()
            return "NoHelp:" + see
        }
        val suggestions = HelpParser.search(command.trim()).take(9)
        if (suggestions.isNotEmpty()) {
            return "NoHelp:" + suggestions.mapIndexed { i, name -> "${i + 1}/ $name" }.joinToString(" ")
        }
        return ""
    }

    fun helpSearch(query: String): List<String> = HelpParser.search(query)
    fun helpSearchScored(query: String): List<HelpParser.Scored> = HelpParser.searchScored(query)

    fun plotSample(expr: String, varName: String = "x", xmin: Double = -10.0, xmax: Double = 10.0, samples: Int = 500): List<Pair<Double, Double>> =
        plotSampleNullable(expr, varName, xmin, xmax, samples).mapNotNull { (x, y) -> y?.let { x to it } }

    fun inspectVariables(): List<VarInfo> {
        if (!init()) return emptyList()
        return WorkspaceEngineJson.parseVariables(nativeInspectVariables())
    }

    fun setVariable(name: String, expr: String): EngineOpResult {
        if (!init()) return EngineOpResult(ok = false, error = "Native backend failed to load")
        val normalized = ExpressionFormatter.toEngineInput(expr)
        return WorkspaceEngineJson.parseOpResult(nativeSetVariable(name.trim(), normalized))
    }

    fun setVariableData(
        name: String,
        values: DoubleArray,
        rows: Int,
        cols: Int,
        isMatrix: Boolean
    ): EngineOpResult {
        if (!init()) return EngineOpResult(ok = false, error = "Native backend failed to load")
        return WorkspaceEngineJson.parseOpResult(
            nativeSetVarData(name.trim(), values, rows, cols, isMatrix)
        )
    }

    fun purgeVariable(name: String): EngineOpResult {
        if (!init()) return EngineOpResult(ok = false, error = "Native backend failed to load")
        return WorkspaceEngineJson.parseOpResult(nativePurgeVariable(name.trim()))
    }

    fun exportSessionArchive(): String = if (init()) nativeExportSession() else ""

    fun restoreSessionArchive(archive: String): EngineOpResult {
        if (!init()) return EngineOpResult(ok = false, error = "Native backend failed to load")
        return WorkspaceEngineJson.parseOpResult(nativeRestoreSession(archive))
    }

    fun exportVariableData(name: String): ExportedVarData {
        if (!init()) return ExportedVarData(false, emptyList(), "Native backend failed to load")
        val clean = name.trim()
        val meta = DataExportCodec.parseExportVarMetaJson(nativeExportVarMeta(clean))
        if (meta.error != null) {
            return ExportedVarData(false, emptyList(), meta.error)
        }
        if (meta.fastNumeric) {
            val totalLong = meta.rowCount.toLong() * meta.colCount.toLong()
            if (totalLong in 1L..1_000_000L) {
                val flat = nativeExportVarDoubles(clean, totalLong.toInt())
                if (flat != null && flat.size == totalLong.toInt()) {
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
        return DataExportCodec.parseExportedVarDataJson(nativeExportVarData(clean))
    }

    fun plotSampleNullable(
        expr: String,
        varName: String = "x",
        xmin: Double = -10.0,
        xmax: Double = 10.0,
        samples: Int = 500
    ): List<Pair<Double, Double?>> {
        if (!init()) return emptyList()
        val json = nativePlotSample(expr, varName, xmin, xmax, samples)
        return parsePlotPointsNullable(json)
    }

    private fun parseResult(input: String, mode: EvalMode, raw: String): CalcResult = runCatching {
        val json = JSONObject(raw)
        val error = json.optString("error").takeIf { it.isNotBlank() }
        CalcResult(
            input = input,
            symbolic = json.optString("symbolic"),
            numeric = json.optString("numeric"),
            latex = json.optString("latex"),
            numericLatex = json.optString("numericLatex"),
            astJson = json.optString("astJson"),
            numericAstJson = json.optString("numericAstJson"),
            error = error,
            mode = mode,
            backend = json.optString("backend", "native"),
            isPlot = json.optBoolean("isGraphic", false),
            plotData = json.optString("plotData", "")
        )
    }.getOrElse {
        CalcResult(input = input, symbolic = raw, mode = mode, backend = "native")
    }

    private fun parsePlotPointsNullable(json: String): List<Pair<Double, Double?>> = runCatching {
        val arr = JSONArray(json)
        buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val pt = arr.getJSONArray(i)
                val x = pt.getDouble(0)
                val y = if (pt.isNull(1)) null else pt.optDouble(1, Double.NaN).takeIf { it.isFinite() }
                add(x to y)
            }
        }
    }.getOrDefault(emptyList())

    private external fun nativeInit()
    private external fun nativeEvaluate(expr: String, mode: String): String
    private external fun nativeEvaluateRawXcas(expr: String): String
    private external fun nativeParseAst(expr: String): String
    private external fun nativeReset()
    private external fun nativeInterrupt()
    private external fun nativeVersion(): String
    private external fun nativePlotSample(expr: String, varName: String, xmin: Double, xmax: Double, samples: Int): String
    private external fun nativeHelp(command: String): String

    fun setLanguage(code: Int) {
        val lang = if (code == 8) 8 else 2
        HelpParser.reloadForLanguage(lang)
        if (init()) {
            nativeSetLanguage(code)
            appContext?.let { ctx ->
                try { ctx.assets.open("aide_cas").use { HelpParser.loadFromStream(it) } } catch (_: Exception) {}
            }
        }
    }

    private external fun nativeSetLanguage(code: Int)
    private external fun nativeSetHelpDir(path: String)
    private external fun nativeInspectVariables(): String
    private external fun nativeSetVariable(name: String, expr: String): String
    private external fun nativePurgeVariable(name: String): String
    private external fun nativeExportSession(): String
    private external fun nativeRestoreSession(archive: String): String
    private external fun nativeExportVarData(name: String): String
    private external fun nativeExportVarMeta(name: String): String
    private external fun nativeExportVarDoubles(name: String, count: Int): DoubleArray?
    private external fun nativeSetVarData(
        name: String,
        values: DoubleArray,
        rows: Int,
        cols: Int,
        isMatrix: Boolean
    ): String
}
