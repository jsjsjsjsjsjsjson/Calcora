package dev.libchara.calcora.data

import dev.libchara.calcora.engine.isValidWorkspaceSymbol
import kotlin.math.abs
import kotlin.math.roundToLong

const val DATA_IMPORT_MAX_ELEMENTS = 1_000_000

enum class DataImportKind { Auto, Table, Json, AudioWav, Binary }

enum class BinarySampleType(val label: String, val byteSize: Int) {
    UInt8("UInt8", 1),
    Int8("Int8", 1),
    Int16LE("Int16 LE", 2),
    Int16BE("Int16 BE", 2),
    Int32LE("Int32 LE", 4),
    Int32BE("Int32 BE", 4),
    Float32LE("Float32 LE", 4),
    Float32BE("Float32 BE", 4),
    Float64LE("Float64 LE", 8)
}

enum class DataOutputShape { Auto, List, Matrix }

data class DataImportSource(
    val fileName: String,
    val bytes: ByteArray
)

data class DataImportOptions(
    val kind: DataImportKind = DataImportKind.Auto,
    val binaryType: BinarySampleType = BinarySampleType.UInt8,
    val normalizeAudio: Boolean = true,
    val skipHeader: Boolean = true,
    val matrixCols: Int = 1,
    val maxItems: Int = 65536,
    val outputShape: DataOutputShape = DataOutputShape.Auto
)

data class DataImportPreview(
    val effectiveKind: DataImportKind,
    val summary: String,
    val dimensionsLabel: String,
    val previewText: String,
    val isMatrix: Boolean,
    val flatValues: DoubleArray,
    val elementCount: Int,
    val rowCount: Int,
    val colCount: Int,
    val columnHeaders: List<String> = emptyList(),
    val sampleRateHz: Int? = null,
    val error: String? = null
) {
    fun formatAsXcas(maxElements: Int = Int.MAX_VALUE): String =
        DataImportParser.formatPreviewXcas(flatValues, isMatrix, rowCount, colCount, maxElements)
}

object DataImportParser {

    fun suggestVariableName(fileName: String, existingNames: Set<String> = emptySet()): String {
        val baseRaw = fileName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .substringBeforeLast('.', missingDelimiterValue = fileName)
        val sanitized = buildString {
            for (ch in baseRaw) {
                if (ch.isLetterOrDigit() && ch.code < 128 || ch == '_') {
                    append(ch)
                } else {
                    append('_')
                }
            }
        }.replace(Regex("_+"), "_").trim('_')

        val prefixed = when {
            sanitized.isEmpty() -> "data"
            sanitized[0].isDigit() -> "d_$sanitized"
            else -> sanitized
        }
        val safeBase = if (isValidWorkspaceSymbol(prefixed)) prefixed else "${prefixed}_data"
        if (safeBase !in existingNames) return safeBase
        var idx = 2
        while ("${safeBase}_$idx" in existingNames) idx++
        return "${safeBase}_$idx"
    }

    fun detectKind(source: DataImportSource): DataImportKind {
        val bytes = source.bytes
        if (isWavBytes(bytes)) return DataImportKind.AudioWav
        val ext = source.fileName.substringAfterLast('.', "").lowercase()
        if (ext == "wav") return DataImportKind.AudioWav

        val hasUtf16Bom = isUtf16Bom(bytes)
        if (!hasUtf16Bom) {
            val seemsBinary = bytes.take(4096).any { b ->
                val u = b.toInt() and 0xFF
                u == 0 || (u < 32 && u != 9 && u != 10 && u != 13)
            }
            if (seemsBinary) return DataImportKind.Binary
        }

        val text = decodeTextStrippingBom(bytes).trim()
        if (text.isEmpty()) return DataImportKind.Binary
        if (ext == "json" || text.startsWith("[") || text.startsWith("{")) {
            if (JsonMiniParser.parse(text) != null) return DataImportKind.Json
        }
        if (ext in setOf("csv", "tsv", "txt", "dat")) return DataImportKind.Table
        return if (looksLikeNumericTable(text)) DataImportKind.Table else DataImportKind.Binary
    }

    fun parse(source: DataImportSource, options: DataImportOptions = DataImportOptions()): DataImportPreview {
        val kind = if (options.kind == DataImportKind.Auto) detectKind(source) else options.kind
        return when (kind) {
            DataImportKind.AudioWav -> parseWav(source, options)
            DataImportKind.Json -> parseJson(source, options)
            DataImportKind.Table -> parseTable(source, options)
            DataImportKind.Binary, DataImportKind.Auto -> parseBinary(source, options)
        }
    }

    // -------------------------------------------------------------------------
    // WAV Audio
    // -------------------------------------------------------------------------

    private fun isWavBytes(bytes: ByteArray): Boolean =
        bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() && bytes[11] == 'E'.code.toByte()

    private fun parseWav(source: DataImportSource, options: DataImportOptions): DataImportPreview {
        val bytes = source.bytes
        if (!isWavBytes(bytes)) {
            return errorPreview(DataImportKind.AudioWav, "Invalid WAV/RIFF header")
        }
        var audioFormat = -1
        var numChannels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var dataStart = -1
        var dataSize = 0

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = fourCC(bytes, pos)
            val chunkSize = readU32LE(bytes, pos + 4).toInt().coerceAtLeast(0)
            val payloadStart = pos + 8
            val available = (bytes.size - payloadStart).coerceAtLeast(0)
            val clampedSize = chunkSize.coerceAtMost(available)

            when (id) {
                "fmt " -> if (clampedSize >= 16) {
                    val fmt = readU16LE(bytes, payloadStart)
                    numChannels = readU16LE(bytes, payloadStart + 2)
                    sampleRate = readU32LE(bytes, payloadStart + 4).toInt()
                    bitsPerSample = readU16LE(bytes, payloadStart + 14)
                    audioFormat = if (fmt == 0xFFFE && clampedSize >= 26) {
                        readU16LE(bytes, payloadStart + 24)
                    } else fmt
                }
                "data" -> {
                    dataStart = payloadStart
                    dataSize = clampedSize
                }
            }
            val padded = chunkSize + (chunkSize and 1)
            val next = payloadStart.toLong() + padded
            if (next <= pos || next > bytes.size) break
            pos = next.toInt()
        }

        if (dataStart < 0 || numChannels <= 0 || bitsPerSample <= 0) {
            return errorPreview(DataImportKind.AudioWav, "Missing WAV fmt or data chunk")
        }
        if (audioFormat != 1 && audioFormat != 3) {
            return errorPreview(DataImportKind.AudioWav, "Unsupported WAV format code $audioFormat (PCM/IEEE float supported)")
        }
        val bytesPerSample = bitsPerSample / 8
        if (bytesPerSample !in setOf(1, 2, 3, 4)) {
            return errorPreview(DataImportKind.AudioWav, "Unsupported bit depth: $bitsPerSample")
        }
        val frameSize = bytesPerSample * numChannels
        val totalFrames = if (frameSize > 0) dataSize / frameSize else 0
        if (totalFrames <= 0) {
            return errorPreview(DataImportKind.AudioWav, "WAV audio contains 0 frames")
        }

        val asMatrix = when (options.outputShape) {
            DataOutputShape.Matrix -> numChannels > 1
            DataOutputShape.List -> false
            DataOutputShape.Auto -> numChannels > 1
        }
        val maxItems = resolveLimit(options.maxItems)
        val outCols = if (asMatrix) numChannels else 1
        val targetFrames = (maxItems / outCols).coerceIn(1, totalFrames)

        fun readSample(offset: Int): Double = when {
            audioFormat == 3 && bitsPerSample == 32 -> {
                val f = Float.fromBits(readI32LE(bytes, offset)).toDouble()
                if (f.isFinite()) f else 0.0
            }
            bitsPerSample == 8 -> {
                val u = bytes[offset].toInt() and 0xFF
                if (options.normalizeAudio) (u - 128) / 128.0 else u.toDouble()
            }
            bitsPerSample == 16 -> {
                val s = readI16LE(bytes, offset)
                if (options.normalizeAudio) s / 32768.0 else s.toDouble()
            }
            bitsPerSample == 24 -> {
                val s = readI24LE(bytes, offset)
                if (options.normalizeAudio) s / 8388608.0 else s.toDouble()
            }
            bitsPerSample == 32 -> {
                val s = readI32LE(bytes, offset)
                if (options.normalizeAudio) s / 2147483648.0 else s.toDouble()
            }
            else -> 0.0
        }

        // Always read consecutive 1:1 frames so pitch and playback speed remain unaltered.
        val flat = DoubleArray(targetFrames * outCols)
        var writeIdx = 0
        for (i in 0 until targetFrames) {
            val frameOffset = dataStart + i * frameSize
            for (ch in 0 until outCols) {
                flat[writeIdx++] = readSample(frameOffset + ch * bytesPerSample)
            }
        }

        val frameLabel = if (targetFrames < totalFrames) "$targetFrames/$totalFrames frames" else "$totalFrames frames"
        val summary = "WAV · ${sampleRate} Hz · ${bitsPerSample}-bit · ${numChannels}ch · $frameLabel"
        return buildFlatOutput(
            kind = DataImportKind.AudioWav,
            summary = summary,
            flatValues = flat,
            isMatrix = asMatrix,
            rowCount = if (asMatrix) targetFrames else 1,
            colCount = if (asMatrix) outCols else targetFrames,
            sampleRateHz = sampleRate.takeIf { it > 0 }
        )
    }

    // -------------------------------------------------------------------------
    // Tabular Text (CSV / TSV / Whitespace)
    // -------------------------------------------------------------------------

    private fun looksLikeNumericTable(text: String): Boolean {
        val sampleLines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.take(8).toList()
        if (sampleLines.isEmpty()) return false
        val delim = detectDelimiter(sampleLines)
        var numericRows = 0
        for (line in sampleLines) {
            val cells = splitDelimitedLine(line, delim)
            if (cells.isNotEmpty() && cells.count { parseNumberOrNull(it) != null } >= (cells.size + 1) / 2) {
                numericRows++
            }
        }
        return numericRows >= 1
    }

    private fun parseTable(source: DataImportSource, options: DataImportOptions): DataImportPreview {
        val text = decodeTextStrippingBom(source.bytes)
        val lines = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .toList()
        if (lines.isEmpty()) return errorPreview(DataImportKind.Table, "No tabular data found")

        val delim = detectDelimiter(lines.take(10))
        val parsedLines = lines.map { splitDelimitedLine(it, delim) }
        val firstCells = parsedLines.first()
        val firstNumericCount = firstCells.count { parseNumberOrNull(it) != null }
        val hasHeader = options.skipHeader && parsedLines.size > 1 && firstNumericCount == 0

        val headers = if (hasHeader) firstCells else emptyList()
        val dataLines = if (hasHeader) parsedLines.drop(1) else parsedLines

        val maxItems = resolveLimit(options.maxItems)
        val numericRows = ArrayList<List<Double>>()
        var totalNums = 0
        for (cells in dataLines) {
            val row = cells.mapNotNull(::parseNumberOrNull)
            if (row.isEmpty()) continue
            if (totalNums + row.size > maxItems && numericRows.isNotEmpty()) break
            val cappedRow = if (row.size > maxItems) row.take(maxItems) else row
            numericRows += cappedRow
            totalNums += cappedRow.size
            if (totalNums >= maxItems) break
        }
        if (numericRows.isEmpty()) {
            return errorPreview(DataImportKind.Table, "No numeric columns found")
        }

        val minCols = numericRows.minOf { it.size }
        val maxCols = numericRows.maxOf { it.size }
        val uniformRows = if (minCols != maxCols && minCols >= 1) {
            numericRows.map { it.take(minCols) }
        } else numericRows

        val forceMatrix = when (options.outputShape) {
            DataOutputShape.Matrix -> minCols > 1 || uniformRows.size > 1
            DataOutputShape.List -> false
            DataOutputShape.Auto -> minCols > 1 && uniformRows.size > 1
        }
        val delimName = when (delim) {
            ',' -> "CSV"
            '\t' -> "TSV"
            ';' -> "DSV(;)"
            else -> "Table"
        }
        val summary = "$delimName · ${uniformRows.size} rows · $minCols cols"
        return buildOutput(
            kind = DataImportKind.Table,
            summary = summary,
            rows = uniformRows,
            forceMatrix = forceMatrix,
            maxItems = maxItems,
            columnHeaders = headers
        )
    }

    private fun detectDelimiter(lines: List<String>): Char? {
        val candidates = listOf(',', '\t', ';')
        var best: Char? = null
        var bestScore = 0
        for (c in candidates) {
            val counts = lines.map { countUnquoted(it, c) }
            val positive = counts.count { it > 0 }
            if (positive > bestScore) {
                bestScore = positive
                best = c
            }
        }
        return best
    }

    private fun countUnquoted(line: String, delimiter: Char): Int {
        var inQuotes = false
        var count = 0
        for (ch in line) {
            if (ch == '"') inQuotes = !inQuotes
            else if (!inQuotes && ch == delimiter) count++
        }
        return count
    }

    private fun splitDelimitedLine(line: String, delimiter: Char?): List<String> {
        if (delimiter == null) {
            return line.split(Regex("\\s+")).filter { it.isNotEmpty() }
        }
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' -> {
                    if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                        buf.append('"')
                        i++
                    } else {
                        inQuotes = !inQuotes
                    }
                }
                ch == delimiter && !inQuotes -> {
                    out += buf.toString().trim()
                    buf.clear()
                }
                else -> buf.append(ch)
            }
            i++
        }
        out += buf.toString().trim()
        return out
    }

    // -------------------------------------------------------------------------
    // JSON Serialized Data
    // -------------------------------------------------------------------------

    private fun parseJson(source: DataImportSource, options: DataImportOptions): DataImportPreview {
        val text = decodeTextStrippingBom(source.bytes)
        val parsed = JsonMiniParser.parse(text)
            ?: return errorPreview(DataImportKind.Json, "Invalid JSON syntax")
        val maxItems = resolveLimit(options.maxItems)
        val extracted = extractNumericDataset(parsed, maxItems)
            ?: return errorPreview(DataImportKind.Json, "No numeric list, matrix, or object records found in JSON")

        val cols = extracted.rows.firstOrNull()?.size ?: 0
        val forceMatrix = when (options.outputShape) {
            DataOutputShape.Matrix -> cols > 1 || extracted.rows.size > 1
            DataOutputShape.List -> false
            DataOutputShape.Auto -> cols > 1 && extracted.rows.size > 1
        }
        val summary = "JSON · ${extracted.rows.size} rows · $cols cols"
        return buildOutput(
            kind = DataImportKind.Json,
            summary = summary,
            rows = extracted.rows,
            forceMatrix = forceMatrix,
            maxItems = maxItems,
            columnHeaders = extracted.headers
        )
    }

    private data class JsonDataset(val rows: List<List<Double>>, val headers: List<String> = emptyList())

    private fun extractNumericDataset(node: JsonVal, maxItems: Int): JsonDataset? {
        return when (node) {
            is JsonVal.Arr -> {
                if (node.items.isEmpty()) return null
                // 1) Flat numeric list
                val flatNums = node.items.take(maxItems).mapNotNull { (it as? JsonVal.Num)?.value }
                if (flatNums.size == minOf(node.items.size, maxItems) && flatNums.isNotEmpty()) {
                    return JsonDataset(flatNums.map { listOf(it) })
                }
                // 2) 2D numeric matrix
                val matrixRows = ArrayList<List<Double>>()
                var count = 0
                for (rowNode in node.items) {
                    val rowArr = rowNode as? JsonVal.Arr ?: break
                    val rowNums = rowArr.items.mapNotNull { (it as? JsonVal.Num)?.value }
                    if (rowNums.size != rowArr.items.size || rowNums.isEmpty()) break
                    if (count + rowNums.size > maxItems && matrixRows.isNotEmpty()) break
                    matrixRows += rowNums.take(maxItems)
                    count += rowNums.size
                    if (count >= maxItems) break
                }
                if (matrixRows.size == minOf(node.items.size, matrixRows.size) && matrixRows.isNotEmpty()) {
                    val minCol = matrixRows.minOf { it.size }
                    return JsonDataset(matrixRows.map { it.take(minCol) })
                }
                // 3) N-D nested numeric arrays (3D+ tensors -> flatten slices into 2D rows)
                if (node.items.all { it is JsonVal.Arr }) {
                    val flatRows = ArrayList<List<Double>>()
                    var total = 0
                    fun collectNestedRows(arr: JsonVal.Arr): Boolean {
                        if (arr.items.isEmpty()) return false
                        if (arr.items.all { it is JsonVal.Num }) {
                            val row = arr.items.take((maxItems - total).coerceAtLeast(0))
                                .mapNotNull { (it as? JsonVal.Num)?.value }
                            if (row.isEmpty()) return false
                            flatRows += row
                            total += row.size
                            return true
                        }
                        if (arr.items.all { it is JsonVal.Arr }) {
                            for (child in arr.items) {
                                if (total >= maxItems) break
                                if (!collectNestedRows(child as JsonVal.Arr)) return false
                            }
                            return flatRows.isNotEmpty()
                        }
                        return false
                    }
                    if (collectNestedRows(node) && flatRows.isNotEmpty()) {
                        val minCol = flatRows.minOf { it.size }
                        if (minCol > 0) return JsonDataset(flatRows.map { it.take(minCol) })
                    }
                }
                // 4) Array of records [{"a": 1, "b": 2}, ...]
                val objList = node.items.mapNotNull { it as? JsonVal.Obj }
                if (objList.isNotEmpty() && objList.size == node.items.size) {
                    val keySet = LinkedHashSet<String>()
                    objList.take(32).forEach { obj ->
                        obj.entries.forEach { e ->
                            if (e.value is JsonVal.Num) keySet += e.key
                        }
                    }
                    val numericKeys = keySet.toList()
                    if (numericKeys.isNotEmpty()) {
                        val rows = ArrayList<List<Double>>()
                        var total = 0
                        for (obj in objList) {
                            val row = numericKeys.map { k ->
                                (obj.entries.firstOrNull { it.key == k }?.value as? JsonVal.Num)?.value ?: 0.0
                            }
                            if (total + row.size > maxItems && rows.isNotEmpty()) break
                            rows += row
                            total += row.size
                            if (total >= maxItems) break
                        }
                        return JsonDataset(rows, numericKeys)
                    }
                }
                // 5) Recurse into children and pick largest dataset
                node.items.asSequence().mapNotNull { extractNumericDataset(it, maxItems) }.firstOrNull()
            }
            is JsonVal.Obj -> {
                val candidates = node.entries.mapNotNull { extractNumericDataset(it.value, maxItems) }
                candidates.maxByOrNull { ds -> ds.rows.sumOf { it.size } }
            }
            else -> null
        }
    }

    // -------------------------------------------------------------------------
    // Raw Binary
    // -------------------------------------------------------------------------

    private fun parseBinary(source: DataImportSource, options: DataImportOptions): DataImportPreview {
        val bytes = source.bytes
        val type = options.binaryType
        val totalAvailable = bytes.size / type.byteSize
        if (totalAvailable <= 0) {
            return errorPreview(DataImportKind.Binary, "File too small for ${type.label} (${bytes.size} bytes)")
        }

        val maxItems = resolveLimit(options.maxItems)
        val count = totalAvailable.coerceAtMost(maxItems)
        val cols = when {
            options.matrixCols > 1 -> options.matrixCols.coerceAtMost(64)
            options.outputShape == DataOutputShape.Matrix -> 2
            else -> 1
        }
        val alignedCount = if (cols > 1) (count / cols) * cols else count
        if (alignedCount <= 0) {
            return errorPreview(DataImportKind.Binary, "Not enough elements for $cols-column matrix")
        }

        val flat = DoubleArray(alignedCount)
        for (i in 0 until alignedCount) {
            val off = i * type.byteSize
            flat[i] = when (type) {
                BinarySampleType.UInt8 -> (bytes[off].toInt() and 0xFF).toDouble()
                BinarySampleType.Int8 -> bytes[off].toInt().toDouble()
                BinarySampleType.Int16LE -> readI16LE(bytes, off).toDouble()
                BinarySampleType.Int16BE -> readI16BE(bytes, off).toDouble()
                BinarySampleType.Int32LE -> readI32LE(bytes, off).toDouble()
                BinarySampleType.Int32BE -> readI32BE(bytes, off).toDouble()
                BinarySampleType.Float32LE -> {
                    val f = Float.fromBits(readI32LE(bytes, off)).toDouble()
                    if (f.isFinite()) f else 0.0
                }
                BinarySampleType.Float32BE -> {
                    val f = Float.fromBits(readI32BE(bytes, off)).toDouble()
                    if (f.isFinite()) f else 0.0
                }
                BinarySampleType.Float64LE -> {
                    val d = Double.fromBits(readI64LE(bytes, off))
                    if (d.isFinite()) d else 0.0
                }
            }
        }

        val asMatrix = cols > 1
        val summary = "Binary ${type.label} · ${bytes.size} bytes · $totalAvailable elements"
        return buildFlatOutput(
            kind = DataImportKind.Binary,
            summary = summary,
            flatValues = flat,
            isMatrix = asMatrix,
            rowCount = if (asMatrix) alignedCount / cols else 1,
            colCount = if (asMatrix) cols else alignedCount
        )
    }

    // -------------------------------------------------------------------------
    // Serialization & Formatting
    // -------------------------------------------------------------------------

    private fun resolveLimit(maxItems: Int): Int =
        if (maxItems <= 0) DATA_IMPORT_MAX_ELEMENTS else maxItems.coerceIn(16, DATA_IMPORT_MAX_ELEMENTS)

    private fun buildOutput(
        kind: DataImportKind,
        summary: String,
        rows: List<List<Double>>,
        forceMatrix: Boolean,
        maxItems: Int,
        columnHeaders: List<String> = emptyList()
    ): DataImportPreview {
        if (rows.isEmpty()) return errorPreview(kind, "No numeric elements parsed")
        val isMatrix = forceMatrix && rows.isNotEmpty()
        if (isMatrix) {
            val cols = rows.first().size.coerceAtLeast(1)
            val maxRows = (maxItems / cols).coerceAtLeast(1)
            val usableRows = rows.filter { it.size == cols }.take(maxRows)
            if (usableRows.isEmpty()) return errorPreview(kind, "No numeric elements parsed")
            val flat = DoubleArray(usableRows.size * cols)
            var idx = 0
            for (r in usableRows) {
                for (c in 0 until cols) flat[idx++] = r[c]
            }
            return buildFlatOutput(
                kind = kind,
                summary = summary,
                flatValues = flat,
                isMatrix = true,
                rowCount = usableRows.size,
                colCount = cols,
                columnHeaders = columnHeaders
            )
        }
        val flatList = ArrayList<Double>(minOf(maxItems, rows.sumOf { it.size }))
        outer@ for (r in rows) {
            for (v in r) {
                flatList += v
                if (flatList.size >= maxItems) break@outer
            }
        }
        if (flatList.isEmpty()) return errorPreview(kind, "No numeric elements parsed")
        val flat = DoubleArray(flatList.size) { flatList[it] }
        return buildFlatOutput(
            kind = kind,
            summary = summary,
            flatValues = flat,
            isMatrix = false,
            rowCount = 1,
            colCount = flat.size,
            columnHeaders = columnHeaders
        )
    }

    private fun buildFlatOutput(
        kind: DataImportKind,
        summary: String,
        flatValues: DoubleArray,
        isMatrix: Boolean,
        rowCount: Int,
        colCount: Int,
        columnHeaders: List<String> = emptyList(),
        sampleRateHz: Int? = null
    ): DataImportPreview {
        if (flatValues.isEmpty()) return errorPreview(kind, "No numeric elements parsed")
        val dimsLabel = if (isMatrix) "Matrix $rowCount×$colCount" else "List · ${flatValues.size} items"
        val previewText = formatPreviewXcas(flatValues, isMatrix, rowCount, colCount, maxElements = 12)
        return DataImportPreview(
            effectiveKind = kind,
            summary = summary,
            dimensionsLabel = dimsLabel,
            previewText = previewText,
            isMatrix = isMatrix,
            flatValues = flatValues,
            elementCount = flatValues.size,
            rowCount = rowCount,
            colCount = colCount,
            columnHeaders = columnHeaders,
            sampleRateHz = sampleRateHz
        )
    }

    internal fun formatPreviewXcas(
        flatValues: DoubleArray,
        isMatrix: Boolean,
        rowCount: Int,
        colCount: Int,
        maxElements: Int = Int.MAX_VALUE
    ): String {
        if (flatValues.isEmpty()) return "[]"
        val cap = maxElements.coerceAtLeast(1)
        val truncated = flatValues.size > cap
        if (!isMatrix) {
            val take = minOf(flatValues.size, cap)
            return buildString {
                append('[')
                for (i in 0 until take) {
                    if (i > 0) append(',')
                    append(formatGiacNumber(flatValues[i]))
                }
                if (truncated) append(",…")
                append(']')
            }
        }
        return buildString {
            append('[')
            var emitted = 0
            for (r in 0 until rowCount) {
                if (emitted >= cap) {
                    append(",…")
                    break
                }
                if (r > 0) append(',')
                append('[')
                val rowBase = r * colCount
                for (c in 0 until colCount) {
                    if (emitted >= cap) {
                        append(",…")
                        break
                    }
                    if (c > 0) append(',')
                    append(formatGiacNumber(flatValues[rowBase + c]))
                    emitted++
                }
                append(']')
            }
            append(']')
        }
    }

    private fun errorPreview(kind: DataImportKind, msg: String) = DataImportPreview(
        effectiveKind = kind,
        summary = msg,
        dimensionsLabel = "",
        previewText = "",
        isMatrix = false,
        flatValues = DoubleArray(0),
        elementCount = 0,
        rowCount = 0,
        colCount = 0,
        error = msg
    )

    private fun formatGiacNumber(value: Double): String {
        if (!value.isFinite()) return "0"
        if (value == 0.0) return "0"
        val roundedLong = value.roundToLong()
        if (abs(value) < 9e15 && abs(value - roundedLong.toDouble()) <= 1e-12) {
            return roundedLong.toString()
        }
        val absVal = abs(value)
        if (absVal in 1e-5..1e9) {
            // Round to 6 significant-like decimals to keep imported lists concise for CAS parsing
            val scale = 1_000_000.0
            val rounded = kotlin.math.round(value * scale) / scale
            val raw = rounded.toString()
            return if ('.' in raw && 'e' !in raw && 'E' !in raw) {
                raw.trimEnd('0').trimEnd('.')
            } else raw
        }
        return value.toString()
    }

    private fun parseNumberOrNull(raw: String): Double? {
        val cleaned = raw.trim().removePrefix("\"").removeSuffix("\"")
        if (cleaned.isEmpty()) return null
        return cleaned.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    private fun isUtf16Bom(bytes: ByteArray): Boolean {
        if (bytes.size < 2) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        return (b0 == 0xFF && b1 == 0xFE) || (b0 == 0xFE && b1 == 0xFF)
    }

    private fun decodeTextStrippingBom(bytes: ByteArray): String {
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) {
                return decodeUtf16(bytes, start = 2, littleEndian = true)
            }
            if (b0 == 0xFE && b1 == 0xFF) {
                return decodeUtf16(bytes, start = 2, littleEndian = false)
            }
        }
        val start = if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) 3 else 0
        return bytes.decodeToString(startIndex = start, throwOnInvalidSequence = false)
    }

    private fun decodeUtf16(bytes: ByteArray, start: Int, littleEndian: Boolean): String {
        val pairs = ((bytes.size - start).coerceAtLeast(0)) / 2
        return buildString(pairs) {
            var pos = start
            while (pos + 1 < bytes.size) {
                val lo = bytes[pos].toInt() and 0xFF
                val hi = bytes[pos + 1].toInt() and 0xFF
                val codeUnit = if (littleEndian) (lo or (hi shl 8)) else ((lo shl 8) or hi)
                append(codeUnit.toChar())
                pos += 2
            }
        }
    }

    private fun fourCC(b: ByteArray, off: Int): String = buildString(4) {
        for (i in 0..3) append((b[off + i].toInt() and 0xFF).toChar())
    }

    private fun readU16LE(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun readI16LE(b: ByteArray, off: Int): Int {
        val u = readU16LE(b, off)
        return if (u and 0x8000 != 0) u or -0x10000 else u
    }

    private fun readI16BE(b: ByteArray, off: Int): Int {
        val u = ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)
        return if (u and 0x8000 != 0) u or -0x10000 else u
    }

    private fun readI24LE(b: ByteArray, off: Int): Int {
        val u = (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16)
        return if (u and 0x800000 != 0) u or -0x1000000 else u
    }

    private fun readU32LE(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or
            ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or
            ((b[off + 3].toLong() and 0xFF) shl 24)

    private fun readI32LE(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or
            ((b[off + 1].toInt() and 0xFF) shl 8) or
            ((b[off + 2].toInt() and 0xFF) shl 16) or
            ((b[off + 3].toInt() and 0xFF) shl 24)

    private fun readI32BE(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or
            ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or
            (b[off + 3].toInt() and 0xFF)

    private fun readI64LE(b: ByteArray, off: Int): Long {
        var r = 0L
        for (i in 0..7) {
            r = r or ((b[off + i].toLong() and 0xFF) shl (i * 8))
        }
        return r
    }
}

internal sealed interface JsonVal {
    data class Num(val value: Double) : JsonVal
    data class Str(val value: String) : JsonVal
    data class Bool(val value: Boolean) : JsonVal
    data object Null : JsonVal
    data class Arr(val items: List<JsonVal>) : JsonVal
    data class Entry(val key: String, val value: JsonVal)
    data class Obj(val entries: List<Entry>) : JsonVal
}

internal class JsonMiniParser(private val s: String) {
    private var i = 0

    companion object {
        fun parse(raw: String): JsonVal? = runCatching {
            val p = JsonMiniParser(raw)
            p.skipWs()
            val v = p.readValue(0) ?: return null
            p.skipWs()
            if (p.i == raw.length) v else null
        }.getOrNull()
    }

    private fun skipWs() {
        while (i < s.length && s[i].isWhitespace()) i++
    }

    private fun readValue(depth: Int): JsonVal? {
        if (depth > 64) return null
        skipWs()
        if (i >= s.length) return null
        return when (s[i]) {
            '[' -> readArray(depth)
            '{' -> readObject(depth)
            '"' -> JsonVal.Str(readString() ?: return null)
            't' -> if (s.startsWith("true", i)) { i += 4; JsonVal.Bool(true) } else null
            'f' -> if (s.startsWith("false", i)) { i += 5; JsonVal.Bool(false) } else null
            'n' -> if (s.startsWith("null", i)) { i += 4; JsonVal.Null } else null
            '-', in '0'..'9' -> readNumber()
            else -> null
        }
    }

    private fun readArray(depth: Int): JsonVal.Arr? {
        i++ // '['
        skipWs()
        val list = ArrayList<JsonVal>()
        if (i < s.length && s[i] == ']') {
            i++
            return JsonVal.Arr(list)
        }
        while (i < s.length) {
            list += readValue(depth + 1) ?: return null
            skipWs()
            if (i < s.length && s[i] == ',') {
                i++
            } else if (i < s.length && s[i] == ']') {
                i++
                return JsonVal.Arr(list)
            } else return null
        }
        return null
    }

    private fun readObject(depth: Int): JsonVal.Obj? {
        i++ // '{'
        skipWs()
        val entries = ArrayList<JsonVal.Entry>()
        if (i < s.length && s[i] == '}') {
            i++
            return JsonVal.Obj(entries)
        }
        while (i < s.length) {
            skipWs()
            if (i >= s.length || s[i] != '"') return null
            val key = readString() ?: return null
            skipWs()
            if (i >= s.length || s[i] != ':') return null
            i++
            val value = readValue(depth + 1) ?: return null
            entries += JsonVal.Entry(key, value)
            skipWs()
            if (i < s.length && s[i] == ',') {
                i++
            } else if (i < s.length && s[i] == '}') {
                i++
                return JsonVal.Obj(entries)
            } else return null
        }
        return null
    }

    private fun readString(): String? {
        i++ // '"'
        val sb = StringBuilder()
        while (i < s.length) {
            val ch = s[i++]
            when (ch) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (i >= s.length) return null
                    val esc = s[i++]
                    when (esc) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 > s.length) return null
                            val code = s.substring(i, i + 4).toIntOrNull(16) ?: return null
                            sb.append(code.toChar())
                            i += 4
                        }
                        else -> sb.append(esc)
                    }
                }
                else -> sb.append(ch)
            }
        }
        return null
    }

    private fun readNumber(): JsonVal.Num? {
        val start = i
        if (s[i] == '-') i++
        while (i < s.length && s[i] in "0123456789.eE+-") i++
        val d = s.substring(start, i).toDoubleOrNull()?.takeIf { it.isFinite() } ?: return null
        return JsonVal.Num(d)
    }
}
