package dev.libchara.calcora.data

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

class ExportedVarData(
    val isMatrix: Boolean,
    rows: List<List<Double>> = emptyList(),
    val error: String? = null,
    val textRows: List<List<String>> = emptyList(),
    val dims: List<Int> = emptyList(),
    internal val flatValues: DoubleArray? = null,
    internal val flatRowCount: Int = 0,
    internal val flatColCount: Int = 0
) {
    private val _rows: List<List<Double>> = rows

    val rows: List<List<Double>> by lazy(LazyThreadSafetyMode.NONE) {
        if (_rows.isNotEmpty() || flatValues == null || flatValues.isEmpty() || flatRowCount <= 0 || flatColCount <= 0) {
            _rows
        } else {
            List(flatRowCount) { r ->
                val base = r * flatColCount
                List(flatColCount) { c -> flatValues[base + c] }
            }
        }
    }

    internal val hasFlatNumeric: Boolean get() = flatValues != null && flatValues.isNotEmpty() && flatRowCount > 0 && flatColCount > 0
    internal val hasNumericData: Boolean get() = _rows.isNotEmpty() || hasFlatNumeric

    val isTextOnly: Boolean get() = !hasNumericData && textRows.isNotEmpty()
    val rowCount: Int
        get() = when {
            hasFlatNumeric -> flatRowCount
            _rows.isNotEmpty() -> _rows.size
            else -> textRows.size
        }
    val colCount: Int
        get() = when {
            hasFlatNumeric -> flatColCount
            _rows.isNotEmpty() -> _rows.firstOrNull()?.size ?: 0
            else -> textRows.firstOrNull()?.size ?: 0
        }
    val elementCount: Int
        get() = when {
            hasFlatNumeric -> flatValues!!.size
            _rows.isNotEmpty() -> _rows.sumOf { it.size }
            else -> textRows.sumOf { it.size }
        }

    fun dimensionsLabel(): String = when {
        dims.size > 2 -> "Tensor ${dims.joinToString("×")}"
        isMatrix -> "Matrix $rowCount×$colCount"
        else -> "List · $colCount items"
    }
}

enum class DataExportFormat(val extension: String, val mimeType: String) {
    Csv("csv", "text/csv"),
    Tsv("tsv", "text/tab-separated-values"),
    Json("json", "application/json"),
    AudioWav("wav", "audio/wav"),
    Binary("bin", "application/octet-stream")
}

enum class ExportListOrientation {
    Row,
    Column
}

enum class WavEncoding(val label: String, val audioFormat: Int, val bitsPerSample: Int) {
    Pcm8("PCM 8", 1, 8),
    Pcm16("PCM 16", 1, 16),
    Pcm24("PCM 24", 1, 24),
    Pcm32("PCM 32", 1, 32),
    Float32("Float 32", 3, 32)
}

data class DataExportOptions(
    val format: DataExportFormat = DataExportFormat.Csv,
    val binaryType: BinarySampleType = BinarySampleType.Float32LE,
    val wavSampleRate: Int = 16000,
    val wavEncoding: WavEncoding = WavEncoding.Pcm16,
    val wavInputNormalized: Boolean = true,
    val listOrientation: ExportListOrientation = ExportListOrientation.Row
)

data class DataExportResult(
    val fileName: String,
    val mimeType: String,
    val bytes: ByteArray,
    val summary: String,
    val previewText: String,
    val error: String? = null
)

object DataExportCodec {

    private const val FAST_PREVIEW_THRESHOLD = 16_384

    fun parseExportedVarDataJson(raw: String): ExportedVarData {
        val root = JsonMiniParser.parse(raw.trim()) as? JsonVal.Obj
            ?: return ExportedVarData(false, emptyList(), "Failed to parse variable data")
        val err = (root.entries.firstOrNull { it.key == "error" }?.value as? JsonVal.Str)?.value
        if (!err.isNullOrBlank()) {
            return ExportedVarData(false, emptyList(), err)
        }
        val isMatrix = (root.entries.firstOrNull { it.key == "isMatrix" }?.value as? JsonVal.Bool)?.value == true
        val dims = (root.entries.firstOrNull { it.key == "dims" }?.value as? JsonVal.Arr)?.items
            ?.mapNotNull { (it as? JsonVal.Num)?.value?.roundToInt()?.takeIf { d -> d > 0 } }
            .orEmpty()

        val rowsArr = (root.entries.firstOrNull { it.key == "rows" }?.value as? JsonVal.Arr)?.items.orEmpty()
        val rows = rowsArr.mapNotNull { rowVal ->
            val arr = rowVal as? JsonVal.Arr ?: return@mapNotNull null
            arr.items.mapNotNull { (it as? JsonVal.Num)?.value }
        }.filter { it.isNotEmpty() }
        if (rows.isNotEmpty()) {
            return ExportedVarData(isMatrix = isMatrix, rows = rows, dims = dims)
        }

        val textRowsArr = (root.entries.firstOrNull { it.key == "textRows" }?.value as? JsonVal.Arr)?.items.orEmpty()
        val textRows = textRowsArr.mapNotNull { rowVal ->
            val arr = rowVal as? JsonVal.Arr ?: return@mapNotNull null
            arr.items.mapNotNull { item ->
                when (item) {
                    is JsonVal.Str -> item.value
                    is JsonVal.Num -> formatNumber(item.value)
                    else -> null
                }
            }
        }.filter { it.isNotEmpty() }
        if (textRows.isEmpty()) {
            return ExportedVarData(isMatrix, emptyList(), "Variable contains no exportable values")
        }
        return ExportedVarData(isMatrix = isMatrix, rows = emptyList(), textRows = textRows, dims = dims)
    }

    data class NativeExportMeta(
        val fastNumeric: Boolean,
        val isMatrix: Boolean = false,
        val rowCount: Int = 0,
        val colCount: Int = 0,
        val dims: List<Int> = emptyList(),
        val error: String? = null
    )

    fun parseExportVarMetaJson(raw: String): NativeExportMeta {
        val root = JsonMiniParser.parse(raw.trim()) as? JsonVal.Obj
            ?: return NativeExportMeta(fastNumeric = false)
        val err = (root.entries.firstOrNull { it.key == "error" }?.value as? JsonVal.Str)?.value
        if (!err.isNullOrBlank()) {
            return NativeExportMeta(fastNumeric = false, error = err)
        }
        val fast = (root.entries.firstOrNull { it.key == "fastNumeric" }?.value as? JsonVal.Bool)?.value == true
        if (!fast) return NativeExportMeta(fastNumeric = false)
        val isMatrix = (root.entries.firstOrNull { it.key == "isMatrix" }?.value as? JsonVal.Bool)?.value == true
        val rowCount = (root.entries.firstOrNull { it.key == "rowCount" }?.value as? JsonVal.Num)?.value?.roundToInt() ?: 0
        val colCount = (root.entries.firstOrNull { it.key == "colCount" }?.value as? JsonVal.Num)?.value?.roundToInt() ?: 0
        val dims = (root.entries.firstOrNull { it.key == "dims" }?.value as? JsonVal.Arr)?.items
            ?.mapNotNull { (it as? JsonVal.Num)?.value?.roundToInt()?.takeIf { d -> d > 0 } }
            .orEmpty()
        return NativeExportMeta(
            fastNumeric = rowCount > 0 && colCount > 0,
            isMatrix = isMatrix,
            rowCount = rowCount,
            colCount = colCount,
            dims = dims
        )
    }

    fun suggestsNormalizedAudio(data: ExportedVarData): Boolean {
        if (!data.hasNumericData) return true
        val flat = data.flatValues
        if (flat != null) {
            for (v in flat) {
                if (abs(v) > 1.0 + 1e-6) return false
            }
            return true
        }
        for (row in data.rows) {
            for (v in row) {
                if (abs(v) > 1.0 + 1e-6) return false
            }
        }
        return true
    }

    fun suggestedFileName(varName: String, format: DataExportFormat): String {
        val clean = varName.trim()
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .trim('_', '.')
            .ifEmpty { "data" }
        return "$clean.${format.extension}"
    }

    /**
     * Fast O(1) preview for massive datasets so toggling export options remains instant without
     * allocating multi-megabyte output buffers until Export is confirmed.
     */
    fun encodePreview(varName: String, data: ExportedVarData, options: DataExportOptions): DataExportResult {
        if (data.error != null || (!data.hasNumericData && data.textRows.isEmpty())) {
            val msg = data.error ?: "No exportable data"
            return errorResult(suggestedFileName(varName, options.format), options.format.mimeType, msg)
        }
        if (data.elementCount <= FAST_PREVIEW_THRESHOLD) {
            return encode(varName, data, options)
        }
        val fileName = suggestedFileName(varName, options.format)
        if (data.isTextOnly && (options.format == DataExportFormat.AudioWav || options.format == DataExportFormat.Binary)) {
            return errorResult(fileName, options.format.mimeType, "Audio/Binary export requires numeric values")
        }
        val sampleData = sliceSampleData(data, maxItems = 32)
        val sampleEncoded = encode(varName, sampleData, options)
        if (sampleEncoded.error != null) return sampleEncoded
        val dimsLabel = data.dimensionsLabel()
        val total = data.elementCount
        val summary = when (options.format) {
            DataExportFormat.AudioWav -> {
                val channels = if (data.isMatrix) data.colCount.coerceIn(1, 8) else 1
                val frames = if (data.isMatrix) data.rowCount else total
                val rate = options.wavSampleRate.coerceIn(4000, 192000)
                val estBytes = 44L + frames.toLong() * channels * (options.wavEncoding.bitsPerSample / 8)
                val durMs = frames.toLong() * 1000L / rate
                "WAV · $rate Hz · ${options.wavEncoding.label} · ${channels}ch · $frames frames (${durMs}ms · ~${formatByteCount(estBytes)})"
            }
            DataExportFormat.Binary -> {
                val estBytes = total.toLong() * options.binaryType.byteSize
                "Binary ${options.binaryType.label} · $total elements · ${formatByteCount(estBytes)}"
            }
            else -> "${options.format.name.uppercase()} · $dimsLabel · $total elements"
        }
        val preview = sampleEncoded.previewText.let {
            if (options.format == DataExportFormat.AudioWav || options.format == DataExportFormat.Binary) {
                it.replace(Regex("\\(\\d+ B\\)$"), "").trimEnd()
            } else {
                if (it.endsWith("…")) it else "$it…"
            }
        }
        return DataExportResult(
            fileName = fileName,
            mimeType = options.format.mimeType,
            bytes = ByteArray(0),
            summary = summary,
            previewText = preview
        )
    }

    fun encode(varName: String, data: ExportedVarData, options: DataExportOptions): DataExportResult {
        if (data.error != null || (!data.hasNumericData && data.textRows.isEmpty())) {
            val msg = data.error ?: "No exportable data"
            return errorResult(suggestedFileName(varName, options.format), options.format.mimeType, msg)
        }
        val fileName = suggestedFileName(varName, options.format)
        if (data.isTextOnly) {
            return when (options.format) {
                DataExportFormat.Csv -> encodeDelimitedText(fileName, options.format, data, ",", options.listOrientation)
                DataExportFormat.Tsv -> encodeDelimitedText(fileName, options.format, data, "\t", options.listOrientation)
                DataExportFormat.Json -> encodeJsonText(fileName, data)
                DataExportFormat.AudioWav, DataExportFormat.Binary ->
                    errorResult(fileName, options.format.mimeType, "Audio/Binary export requires numeric values")
            }
        }
        return when (options.format) {
            DataExportFormat.Csv -> encodeDelimited(fileName, options.format, data, ",", options.listOrientation)
            DataExportFormat.Tsv -> encodeDelimited(fileName, options.format, data, "\t", options.listOrientation)
            DataExportFormat.Json -> encodeJson(fileName, data)
            DataExportFormat.AudioWav -> encodeWav(fileName, data, options)
            DataExportFormat.Binary -> encodeBinary(fileName, data, options.binaryType)
        }
    }

    private fun sliceSampleData(data: ExportedVarData, maxItems: Int): ExportedVarData {
        if (data.isTextOnly) {
            val sampled = ArrayList<List<String>>()
            var taken = 0
            for (r in data.textRows) {
                val rowTake = r.take((maxItems - taken).coerceAtLeast(1))
                sampled += rowTake
                taken += rowTake.size
                if (taken >= maxItems) break
            }
            return ExportedVarData(isMatrix = data.isMatrix, textRows = sampled)
        }
        val flat = data.flatValues
        if (flat != null && data.flatRowCount > 0 && data.flatColCount > 0) {
            val sampled = ArrayList<List<Double>>()
            var taken = 0
            for (r in 0 until data.flatRowCount) {
                val base = r * data.flatColCount
                val takeCols = minOf(data.flatColCount, (maxItems - taken).coerceAtLeast(1))
                val row = List(takeCols) { c -> flat[base + c] }
                sampled += row
                taken += takeCols
                if (taken >= maxItems) break
            }
            return ExportedVarData(isMatrix = data.isMatrix, rows = sampled)
        }
        val sampled = ArrayList<List<Double>>()
        var taken = 0
        for (r in data.rows) {
            val rowTake = r.take((maxItems - taken).coerceAtLeast(1))
            sampled += rowTake
            taken += rowTake.size
            if (taken >= maxItems) break
        }
        return ExportedVarData(isMatrix = data.isMatrix, rows = sampled)
    }

    private fun errorResult(fileName: String, mimeType: String, message: String) = DataExportResult(
        fileName = fileName,
        mimeType = mimeType,
        bytes = ByteArray(0),
        summary = message,
        previewText = "",
        error = message
    )

    private fun escapeCsvCell(cell: String, delim: String): String {
        val needsQuote = delim in cell || '"' in cell || '\n' in cell || '\r' in cell
        if (!needsQuote) return cell
        return "\"" + cell.replace("\"", "\"\"") + "\""
    }

    private fun escapeJsonString(s: String): String = buildString(s.length + 4) {
        append('"')
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
        append('"')
    }

    private fun encodeDelimitedText(
        fileName: String,
        format: DataExportFormat,
        data: ExportedVarData,
        delim: String,
        listOrientation: ExportListOrientation
    ): DataExportResult {
        val text = buildString(maxOf(64, data.elementCount * 8)) {
            if (!data.isMatrix && listOrientation == ExportListOrientation.Column) {
                data.textRows.first().forEach { v ->
                    append(escapeCsvCell(v, delim))
                    append('\n')
                }
            } else {
                data.textRows.forEach { row ->
                    for (c in row.indices) {
                        if (c > 0) append(delim)
                        append(escapeCsvCell(row[c], delim))
                    }
                    append('\n')
                }
            }
        }
        val bytes = text.encodeToByteArray()
        val dims = data.dimensionsLabel()
        val preview = text.trimEnd().let { if (it.length <= 160) it else it.take(160) + "…" }
        return DataExportResult(
            fileName = fileName,
            mimeType = format.mimeType,
            bytes = bytes,
            summary = "${format.name.uppercase()} · $dims · ${formatByteCount(bytes.size.toLong())}",
            previewText = preview
        )
    }

    private fun encodeJsonText(fileName: String, data: ExportedVarData): DataExportResult {
        val text = if (data.dims.size > 2) {
            val flat = data.textRows.flatten()
            val expected = data.dims.fold(1L) { acc, d -> acc * d }
            if (expected == flat.size.toLong()) {
                buildNestedJson(flat, data.dims, ::escapeJsonString)
            } else {
                encode2dJsonText(data)
            }
        } else {
            encode2dJsonText(data)
        }
        val bytes = text.encodeToByteArray()
        val dims = data.dimensionsLabel()
        val preview = if (text.length <= 160) text else text.take(160) + "…"
        return DataExportResult(
            fileName = fileName,
            mimeType = DataExportFormat.Json.mimeType,
            bytes = bytes,
            summary = "JSON · $dims · ${formatByteCount(bytes.size.toLong())}",
            previewText = preview
        )
    }

    private fun encode2dJsonText(data: ExportedVarData): String =
        if (data.isMatrix || data.textRows.size > 1) {
            data.textRows.joinToString(separator = ",", prefix = "[", postfix = "]") { row ->
                row.joinToString(separator = ",", prefix = "[", postfix = "]", transform = ::escapeJsonString)
            }
        } else {
            data.textRows.first().joinToString(separator = ",", prefix = "[", postfix = "]", transform = ::escapeJsonString)
        }

    private fun encodeDelimited(
        fileName: String,
        format: DataExportFormat,
        data: ExportedVarData,
        delim: String,
        listOrientation: ExportListOrientation
    ): DataExportResult {
        val text = buildString(maxOf(64, data.elementCount * 8)) {
            val flat = data.flatValues
            if (flat != null && data.flatRowCount > 0 && data.flatColCount > 0) {
                if (!data.isMatrix && listOrientation == ExportListOrientation.Column) {
                    for (v in flat) {
                        append(formatNumber(v))
                        append('\n')
                    }
                } else {
                    for (r in 0 until data.flatRowCount) {
                        val base = r * data.flatColCount
                        for (c in 0 until data.flatColCount) {
                            if (c > 0) append(delim)
                            append(formatNumber(flat[base + c]))
                        }
                        append('\n')
                    }
                }
            } else if (!data.isMatrix && listOrientation == ExportListOrientation.Column) {
                data.rows.first().forEach { v ->
                    append(formatNumber(v))
                    append('\n')
                }
            } else {
                data.rows.forEach { row ->
                    for (c in row.indices) {
                        if (c > 0) append(delim)
                        append(formatNumber(row[c]))
                    }
                    append('\n')
                }
            }
        }
        val bytes = text.encodeToByteArray()
        val dims = data.dimensionsLabel()
        val preview = text.trimEnd().let { if (it.length <= 160) it else it.take(160) + "…" }
        return DataExportResult(
            fileName = fileName,
            mimeType = format.mimeType,
            bytes = bytes,
            summary = "${format.name.uppercase()} · $dims · ${formatByteCount(bytes.size.toLong())}",
            previewText = preview
        )
    }

    private fun encodeJson(fileName: String, data: ExportedVarData): DataExportResult {
        val text = if (data.dims.size > 2) {
            val total = data.elementCount.toLong()
            val expected = data.dims.fold(1L) { acc, d -> acc * d }
            if (expected == total) {
                val flatArr = data.flatValues
                if (flatArr != null) {
                    buildNestedDoubleJson(flatArr, data.dims)
                } else {
                    val flat = ArrayList<Double>(data.elementCount).apply {
                        for (r in data.rows) addAll(r)
                    }
                    buildNestedJson(flat, data.dims, ::formatNumber)
                }
            } else {
                encode2dJsonNumeric(data)
            }
        } else {
            encode2dJsonNumeric(data)
        }
        val bytes = text.encodeToByteArray()
        val dims = data.dimensionsLabel()
        val preview = if (text.length <= 160) text else text.take(160) + "…"
        return DataExportResult(
            fileName = fileName,
            mimeType = DataExportFormat.Json.mimeType,
            bytes = bytes,
            summary = "JSON · $dims · ${formatByteCount(bytes.size.toLong())}",
            previewText = preview
        )
    }

    private fun encode2dJsonNumeric(data: ExportedVarData): String =
        buildString(maxOf(32, data.elementCount * 8)) {
            val flat = data.flatValues
            if (flat != null && data.flatRowCount > 0 && data.flatColCount > 0) {
                if (data.isMatrix || data.flatRowCount > 1) {
                    append('[')
                    for (r in 0 until data.flatRowCount) {
                        if (r > 0) append(',')
                        append('[')
                        val base = r * data.flatColCount
                        for (c in 0 until data.flatColCount) {
                            if (c > 0) append(',')
                            append(formatNumber(flat[base + c]))
                        }
                        append(']')
                    }
                    append(']')
                } else {
                    append('[')
                    for (c in flat.indices) {
                        if (c > 0) append(',')
                        append(formatNumber(flat[c]))
                    }
                    append(']')
                }
            } else if (data.isMatrix || data.rows.size > 1) {
                append('[')
                for (r in data.rows.indices) {
                    if (r > 0) append(',')
                    append('[')
                    val row = data.rows[r]
                    for (c in row.indices) {
                        if (c > 0) append(',')
                        append(formatNumber(row[c]))
                    }
                    append(']')
                }
                append(']')
            } else {
                append('[')
                val row = data.rows.first()
                for (c in row.indices) {
                    if (c > 0) append(',')
                    append(formatNumber(row[c]))
                }
                append(']')
            }
        }

    private fun buildNestedDoubleJson(flat: DoubleArray, dims: List<Int>): String {
        val out = StringBuilder(maxOf(32, flat.size * 8))
        var cursor = 0
        fun emit(dimIdx: Int) {
            val size = dims[dimIdx]
            out.append('[')
            if (dimIdx == dims.lastIndex) {
                for (i in 0 until size) {
                    if (i > 0) out.append(',')
                    out.append(formatNumber(flat[cursor++]))
                }
            } else {
                for (i in 0 until size) {
                    if (i > 0) out.append(',')
                    emit(dimIdx + 1)
                }
            }
            out.append(']')
        }
        emit(0)
        return out.toString()
    }

    private fun <T> buildNestedJson(
        flat: List<T>,
        dims: List<Int>,
        formatter: (T) -> String
    ): String {
        val out = StringBuilder(maxOf(32, flat.size * 8))
        var cursor = 0
        fun emit(dimIdx: Int) {
            val size = dims[dimIdx]
            out.append('[')
            if (dimIdx == dims.lastIndex) {
                for (i in 0 until size) {
                    if (i > 0) out.append(',')
                    out.append(formatter(flat[cursor++]))
                }
            } else {
                for (i in 0 until size) {
                    if (i > 0) out.append(',')
                    emit(dimIdx + 1)
                }
            }
            out.append(']')
        }
        emit(0)
        return out.toString()
    }

    private fun encodeWav(fileName: String, data: ExportedVarData, options: DataExportOptions): DataExportResult {
        val flat = data.flatValues
        val isFlat = flat != null && data.flatRowCount > 0 && data.flatColCount > 0
        val isMonoList = if (isFlat) (!data.isMatrix && data.flatRowCount == 1) else (!data.isMatrix && data.rows.size == 1)
        val channels = when {
            isMonoList -> 1
            isFlat -> data.flatColCount.coerceIn(1, 8)
            else -> data.rows.maxOfOrNull { it.size }?.coerceIn(1, 8) ?: 1
        }
        val frameCount = when {
            isFlat && isMonoList -> flat!!.size
            isFlat -> data.flatRowCount
            isMonoList -> data.rows.first().size
            else -> data.rows.size
        }
        val enc = options.wavEncoding
        val sampleRate = options.wavSampleRate.coerceIn(4000, 192000)
        val bytesPerSample = enc.bitsPerSample / 8
        val blockAlign = channels * bytesPerSample
        val byteRate = sampleRate * blockAlign
        val dataSizeLong = frameCount.toLong() * blockAlign
        if (dataSizeLong > 64L * 1024 * 1024) {
            return errorResult(fileName, DataExportFormat.AudioWav.mimeType, "WAV payload exceeds 64 MB export limit")
        }
        val dataSize = dataSizeLong.toInt()
        val totalSize = 44 + dataSize
        val out = ByteArray(totalSize)

        writeAscii(out, 0, "RIFF")
        writeLE32(out, 4, 36 + dataSize)
        writeAscii(out, 8, "WAVE")
        writeAscii(out, 12, "fmt ")
        writeLE32(out, 16, 16)
        writeLE16(out, 20, enc.audioFormat)
        writeLE16(out, 22, channels)
        writeLE32(out, 24, sampleRate)
        writeLE32(out, 28, byteRate)
        writeLE16(out, 32, blockAlign)
        writeLE16(out, 34, enc.bitsPerSample)
        writeAscii(out, 36, "data")
        writeLE32(out, 40, dataSize)

        var pos = 44
        val norm = options.wavInputNormalized
        fun writeSample(rawVal: Double) {
            when (enc) {
                WavEncoding.Pcm8 -> {
                    val u = if (norm) {
                        (rawVal.coerceIn(-1.0, 1.0) * 127.0 + 128.0).roundToInt().coerceIn(0, 255)
                    } else {
                        rawVal.roundToInt().coerceIn(0, 255)
                    }
                    out[pos] = u.toByte()
                }
                WavEncoding.Pcm16 -> {
                    val s = if (norm) {
                        (rawVal.coerceIn(-1.0, 1.0) * 32767.0).roundToInt().coerceIn(-32768, 32767)
                    } else {
                        rawVal.roundToInt().coerceIn(-32768, 32767)
                    }
                    writeLE16(out, pos, s)
                }
                WavEncoding.Pcm24 -> {
                    val s = if (norm) {
                        (rawVal.coerceIn(-1.0, 1.0) * 8388607.0).roundToInt().coerceIn(-8388608, 8388607)
                    } else {
                        rawVal.roundToInt().coerceIn(-8388608, 8388607)
                    }
                    writeLE24(out, pos, s)
                }
                WavEncoding.Pcm32 -> {
                    val s = if (norm) {
                        (rawVal.coerceIn(-1.0, 1.0) * 2147483647.0).roundToLong()
                            .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
                    } else {
                        rawVal.roundToLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
                    }
                    writeLE32(out, pos, s)
                }
                WavEncoding.Float32 -> {
                    val f = if (norm) rawVal.toFloat().coerceIn(-1f, 1f) else rawVal.toFloat()
                    writeLE32(out, pos, f.toRawBits())
                }
            }
            pos += bytesPerSample
        }

        if (isFlat && flat != null) {
            if (isMonoList) {
                for (v in flat) writeSample(v)
            } else {
                for (r in 0 until frameCount) {
                    val base = r * data.flatColCount
                    for (ch in 0 until channels) {
                        writeSample(if (ch < data.flatColCount) flat[base + ch] else 0.0)
                    }
                }
            }
        } else if (isMonoList) {
            for (v in data.rows.first()) {
                writeSample(v)
            }
        } else {
            for (frame in data.rows) {
                for (ch in 0 until channels) {
                    writeSample(frame.getOrElse(ch) { 0.0 })
                }
            }
        }

        val durMs = frameCount.toLong() * 1000L / sampleRate
        val previewHex = out.take(16).joinToString(" ") { b ->
            (b.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
        }
        return DataExportResult(
            fileName = fileName,
            mimeType = DataExportFormat.AudioWav.mimeType,
            bytes = out,
            summary = "WAV · $sampleRate Hz · ${enc.label} · ${channels}ch · $frameCount frames (${durMs}ms)",
            previewText = "$previewHex … (${formatByteCount(out.size.toLong())})"
        )
    }

    private fun encodeBinary(
        fileName: String,
        data: ExportedVarData,
        type: BinarySampleType
    ): DataExportResult {
        val total = data.elementCount
        val byteCountLong = total.toLong() * type.byteSize
        if (byteCountLong > 64L * 1024 * 1024) {
            return errorResult(fileName, DataExportFormat.Binary.mimeType, "Binary payload exceeds 64 MB export limit")
        }
        val out = ByteArray(byteCountLong.toInt())
        var pos = 0
        fun writeBinSample(v: Double) {
            when (type) {
                BinarySampleType.UInt8 -> out[pos] = v.roundToInt().coerceIn(0, 255).toByte()
                BinarySampleType.Int8 -> out[pos] = v.roundToInt().coerceIn(-128, 127).toByte()
                BinarySampleType.Int16LE -> writeLE16(out, pos, v.roundToInt().coerceIn(-32768, 32767))
                BinarySampleType.Int16BE -> writeBE16(out, pos, v.roundToInt().coerceIn(-32768, 32767))
                BinarySampleType.Int32LE -> writeLE32(out, pos, v.roundToLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt())
                BinarySampleType.Int32BE -> writeBE32(out, pos, v.roundToLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt())
                BinarySampleType.Float32LE -> writeLE32(out, pos, v.toFloat().toRawBits())
                BinarySampleType.Float32BE -> writeBE32(out, pos, v.toFloat().toRawBits())
                BinarySampleType.Float64LE -> writeLE64(out, pos, v.toRawBits())
            }
            pos += type.byteSize
        }
        val flat = data.flatValues
        if (flat != null) {
            for (v in flat) writeBinSample(v)
        } else {
            for (row in data.rows) {
                for (v in row) writeBinSample(v)
            }
        }
        val hex = out.take(16).joinToString(" ") { b ->
            (b.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
        }
        return DataExportResult(
            fileName = fileName,
            mimeType = DataExportFormat.Binary.mimeType,
            bytes = out,
            summary = "Binary ${type.label} · $total elements · ${formatByteCount(out.size.toLong())}",
            previewText = if (out.size > 16) "$hex …" else hex
        )
    }

    private fun formatByteCount(bytes: Long): String = when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${((bytes * 10L) / 1024L) / 10.0} KB"
        else -> "${((bytes * 10L) / (1024L * 1024L)) / 10.0} MB"
    }

    private fun formatNumber(value: Double): String {
        if (!value.isFinite() || value == 0.0) return "0"
        val roundedLong = value.roundToLong()
        if (abs(value) < 9e15 && abs(value - roundedLong.toDouble()) <= 1e-12) {
            return roundedLong.toString()
        }
        val raw = value.toString()
        return if ('.' in raw && 'e' !in raw && 'E' !in raw) {
            raw.trimEnd('0').trimEnd('.')
        } else raw
    }

    private fun writeAscii(buf: ByteArray, off: Int, text: String) {
        for (i in text.indices) buf[off + i] = text[i].code.toByte()
    }

    private fun writeLE16(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v and 0xFF).toByte()
        buf[off + 1] = ((v ushr 8) and 0xFF).toByte()
    }

    private fun writeBE16(buf: ByteArray, off: Int, v: Int) {
        buf[off] = ((v ushr 8) and 0xFF).toByte()
        buf[off + 1] = (v and 0xFF).toByte()
    }

    private fun writeLE24(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v and 0xFF).toByte()
        buf[off + 1] = ((v ushr 8) and 0xFF).toByte()
        buf[off + 2] = ((v ushr 16) and 0xFF).toByte()
    }

    private fun writeLE32(buf: ByteArray, off: Int, v: Int) {
        buf[off] = (v and 0xFF).toByte()
        buf[off + 1] = ((v ushr 8) and 0xFF).toByte()
        buf[off + 2] = ((v ushr 16) and 0xFF).toByte()
        buf[off + 3] = ((v ushr 24) and 0xFF).toByte()
    }

    private fun writeBE32(buf: ByteArray, off: Int, v: Int) {
        buf[off] = ((v ushr 24) and 0xFF).toByte()
        buf[off + 1] = ((v ushr 16) and 0xFF).toByte()
        buf[off + 2] = ((v ushr 8) and 0xFF).toByte()
        buf[off + 3] = (v and 0xFF).toByte()
    }

    private fun writeLE64(buf: ByteArray, off: Int, v: Long) {
        for (i in 0..7) {
            buf[off + i] = ((v ushr (i * 8)) and 0xFFL).toByte()
        }
    }
}
