package dev.libchara.calcora.data

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class ExportedVarData(
    val isMatrix: Boolean,
    val rows: List<List<Double>>,
    val error: String? = null
) {
    val rowCount: Int get() = rows.size
    val colCount: Int get() = rows.firstOrNull()?.size ?: 0
    val elementCount: Int get() = rows.sumOf { it.size }
}

enum class DataExportFormat(val extension: String, val mimeType: String) {
    Csv("csv", "text/csv"),
    Tsv("tsv", "text/tab-separated-values"),
    Json("json", "application/json"),
    AudioWav("wav", "audio/wav"),
    Binary("bin", "application/octet-stream")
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
    val wavInputNormalized: Boolean = true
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

    fun parseExportedVarDataJson(raw: String): ExportedVarData {
        val root = JsonMiniParser.parse(raw.trim()) as? JsonVal.Obj
            ?: return ExportedVarData(false, emptyList(), "Failed to parse variable data")
        val err = (root.entries.firstOrNull { it.key == "error" }?.value as? JsonVal.Str)?.value
        if (!err.isNullOrBlank()) {
            return ExportedVarData(false, emptyList(), err)
        }
        val isMatrix = (root.entries.firstOrNull { it.key == "isMatrix" }?.value as? JsonVal.Bool)?.value == true
        val rowsArr = (root.entries.firstOrNull { it.key == "rows" }?.value as? JsonVal.Arr)?.items.orEmpty()
        val rows = rowsArr.mapNotNull { rowVal ->
            val arr = rowVal as? JsonVal.Arr ?: return@mapNotNull null
            arr.items.mapNotNull { (it as? JsonVal.Num)?.value }
        }.filter { it.isNotEmpty() }
        if (rows.isEmpty()) {
            return ExportedVarData(isMatrix, emptyList(), "Variable contains no exportable numeric values")
        }
        return ExportedVarData(isMatrix = isMatrix, rows = rows)
    }

    fun suggestsNormalizedAudio(data: ExportedVarData): Boolean {
        if (data.rows.isEmpty()) return true
        val flat = data.rows.flatten()
        val maxAbs = flat.maxOfOrNull { abs(it) } ?: 0.0
        return maxAbs <= 1.0 + 1e-6
    }

    fun suggestedFileName(varName: String, format: DataExportFormat): String {
        val clean = varName.trim().replace(Regex("[^A-Za-z0-9._\\-]"), "_").ifEmpty { "data" }
        return "$clean.${format.extension}"
    }

    fun encode(varName: String, data: ExportedVarData, options: DataExportOptions): DataExportResult {
        if (data.error != null || data.rows.isEmpty()) {
            val msg = data.error ?: "No numeric data"
            return DataExportResult(
                fileName = suggestedFileName(varName, options.format),
                mimeType = options.format.mimeType,
                bytes = ByteArray(0),
                summary = msg,
                previewText = "",
                error = msg
            )
        }
        val fileName = suggestedFileName(varName, options.format)
        return when (options.format) {
            DataExportFormat.Csv -> encodeDelimited(fileName, options.format, data, ",")
            DataExportFormat.Tsv -> encodeDelimited(fileName, options.format, data, "\t")
            DataExportFormat.Json -> encodeJson(fileName, data)
            DataExportFormat.AudioWav -> encodeWav(fileName, data, options)
            DataExportFormat.Binary -> encodeBinary(fileName, data, options.binaryType)
        }
    }

    private fun encodeDelimited(
        fileName: String,
        format: DataExportFormat,
        data: ExportedVarData,
        delim: String
    ): DataExportResult {
        val text = buildString {
            if (data.isMatrix) {
                data.rows.forEach { row ->
                    append(row.joinToString(delim, transform = ::formatNumber))
                    append('\n')
                }
            } else {
                data.rows.first().forEach { v ->
                    append(formatNumber(v))
                    append('\n')
                }
            }
        }
        val bytes = text.encodeToByteArray()
        val dims = if (data.isMatrix) "Matrix ${data.rowCount}×${data.colCount}" else "List · ${data.colCount} items"
        val preview = text.trimEnd().let { if (it.length <= 160) it else it.take(160) + "…" }
        return DataExportResult(
            fileName = fileName,
            mimeType = format.mimeType,
            bytes = bytes,
            summary = "${format.name.uppercase()} · $dims · ${bytes.size} B",
            previewText = preview
        )
    }

    private fun encodeJson(fileName: String, data: ExportedVarData): DataExportResult {
        val text = if (data.isMatrix) {
            data.rows.joinToString(separator = ",", prefix = "[", postfix = "]") { row ->
                row.joinToString(separator = ",", prefix = "[", postfix = "]", transform = ::formatNumber)
            }
        } else {
            data.rows.first().joinToString(separator = ",", prefix = "[", postfix = "]", transform = ::formatNumber)
        }
        val bytes = text.encodeToByteArray()
        val dims = if (data.isMatrix) "Matrix ${data.rowCount}×${data.colCount}" else "List · ${data.colCount} items"
        val preview = if (text.length <= 160) text else text.take(160) + "…"
        return DataExportResult(
            fileName = fileName,
            mimeType = DataExportFormat.Json.mimeType,
            bytes = bytes,
            summary = "JSON · $dims · ${bytes.size} B",
            previewText = preview
        )
    }

    private fun encodeWav(fileName: String, data: ExportedVarData, options: DataExportOptions): DataExportResult {
        // For list: mono frames (1 channel); for matrix: rows = frames, cols = channels (1..8)
        val channels: Int
        val frames: List<List<Double>>
        if (data.isMatrix) {
            channels = data.colCount.coerceIn(1, 8)
            frames = if (channels == data.colCount) data.rows else data.rows.map { it.take(channels) }
        } else {
            channels = 1
            frames = data.rows.first().map { listOf(it) }
        }
        val enc = options.wavEncoding
        val sampleRate = options.wavSampleRate.coerceIn(4000, 192000)
        val bytesPerSample = enc.bitsPerSample / 8
        val blockAlign = channels * bytesPerSample
        val byteRate = sampleRate * blockAlign
        val dataSize = frames.size * blockAlign
        val totalSize = 44 + dataSize
        val out = ByteArray(totalSize)

        // RIFF header
        writeAscii(out, 0, "RIFF")
        writeLE32(out, 4, 36 + dataSize)
        writeAscii(out, 8, "WAVE")
        // fmt chunk
        writeAscii(out, 12, "fmt ")
        writeLE32(out, 16, 16)
        writeLE16(out, 20, enc.audioFormat)
        writeLE16(out, 22, channels)
        writeLE32(out, 24, sampleRate)
        writeLE32(out, 28, byteRate)
        writeLE16(out, 32, blockAlign)
        writeLE16(out, 34, enc.bitsPerSample)
        // data chunk
        writeAscii(out, 36, "data")
        writeLE32(out, 40, dataSize)

        var pos = 44
        val norm = options.wavInputNormalized
        for (frame in frames) {
            for (ch in 0 until channels) {
                val rawVal = frame[ch]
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
        }

        val durMs = (frames.size * 1000L / sampleRate)
        val previewHex = out.take(16).joinToString(" ") { b ->
            (b.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
        }
        return DataExportResult(
            fileName = fileName,
            mimeType = DataExportFormat.AudioWav.mimeType,
            bytes = out,
            summary = "WAV · ${sampleRate} Hz · ${enc.label} · ${channels}ch · ${frames.size} frames (${durMs}ms)",
            previewText = "$previewHex … (${out.size} B)"
        )
    }

    private fun encodeBinary(
        fileName: String,
        data: ExportedVarData,
        type: BinarySampleType
    ): DataExportResult {
        val flat = if (data.isMatrix) data.rows.flatten() else data.rows.first()
        val out = ByteArray(flat.size * type.byteSize)
        var pos = 0
        for (v in flat) {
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
        val hex = out.take(16).joinToString(" ") { b ->
            (b.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
        }
        return DataExportResult(
            fileName = fileName,
            mimeType = DataExportFormat.Binary.mimeType,
            bytes = out,
            summary = "Binary ${type.label} · ${flat.size} elements · ${out.size} B",
            previewText = if (out.size > 16) "$hex …" else hex
        )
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
