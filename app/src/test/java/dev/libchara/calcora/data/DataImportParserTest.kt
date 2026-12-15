package dev.libchara.calcora.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class DataImportParserTest {

    @Test
    fun parsesCsvTableWithHeaderIntoMatrixAndList() {
        val csv = "t, x, y\n0, 1.5, -2\n1, 3.0, 4\n2, 4.5, 6\n"
        val source = DataImportSource("sensor_log.csv", csv.encodeToByteArray())

        val matrix = DataImportParser.parse(source, DataImportOptions())
        assertNull(matrix.error)
        assertEquals(DataImportKind.Table, matrix.effectiveKind)
        assertEquals(3, matrix.rowCount)
        assertEquals(3, matrix.colCount)
        assertEquals(listOf("t", "x", "y"), matrix.columnHeaders)
        assertEquals("[[0,1.5,-2],[1,3,4],[2,4.5,6]]", matrix.formatAsXcas())

        val flat = DataImportParser.parse(
            source,
            DataImportOptions(outputShape = DataOutputShape.List)
        )
        assertEquals("[0,1.5,-2,1,3,4,2,4.5,6]", flat.formatAsXcas())
    }

    @Test
    fun parsesJsonArraysRecordsAndNestedPayloads() {
        val recordsJson = """[{"time":0,"val":10},{"time":1,"val":22.5}]"""
        val recPreview = DataImportParser.parse(DataImportSource("stats.json", recordsJson.encodeToByteArray()))
        assertNull(recPreview.error)
        assertEquals(DataImportKind.Json, recPreview.effectiveKind)
        assertEquals(listOf("time", "val"), recPreview.columnHeaders)
        assertEquals("[[0,10],[1,22.5]]", recPreview.formatAsXcas())

        val nestedJson = """{"meta":"ok","samples":[2,4,6,8]}"""
        val nestedPreview = DataImportParser.parse(DataImportSource("samples.json", nestedJson.encodeToByteArray()))
        assertNull(nestedPreview.error)
        assertEquals("[2,4,6,8]", nestedPreview.formatAsXcas())
    }

    @Test
    fun parsesPcmWavWithExtraChunksAndSupportsNormalizedAndRawModes() {
        val wav = buildTestWav16(
            sampleRate = 16000,
            channels = 1,
            samples = shortArrayOf(0, 16384, -32768, 32767)
        )
        val source = DataImportSource("tone.wav", wav)

        val norm = DataImportParser.parse(source, DataImportOptions(normalizeAudio = true))
        assertNull(norm.error)
        assertEquals(DataImportKind.AudioWav, norm.effectiveKind)
        assertEquals("[0,0.5,-1,0.999969]", norm.formatAsXcas())

        val raw = DataImportParser.parse(source, DataImportOptions(normalizeAudio = false))
        assertNull(raw.error)
        assertEquals("[0,16384,-32768,32767]", raw.formatAsXcas())
    }

    @Test
    fun parsesBinaryPayloadsAsListAndReshapedMatrix() {
        val bytes = byteArrayOf(10, 20, 30, 40, 50, 60, 70)
        val source = DataImportSource("frame.bin", bytes)

        val listPreview = DataImportParser.parse(
            source,
            DataImportOptions(kind = DataImportKind.Binary, binaryType = BinarySampleType.UInt8, matrixCols = 1)
        )
        assertNull(listPreview.error)
        assertEquals("[10,20,30,40,50,60,70]", listPreview.formatAsXcas())

        val matPreview = DataImportParser.parse(
            source,
            DataImportOptions(kind = DataImportKind.Binary, binaryType = BinarySampleType.UInt8, matrixCols = 3)
        )
        assertNull(matPreview.error)
        assertEquals(2, matPreview.rowCount)
        assertEquals(3, matPreview.colCount)
        assertEquals("[[10,20,30],[40,50,60]]", matPreview.formatAsXcas())

        // Float32LE test (1.5f and -2.25f)
        val f1 = java.lang.Float.floatToRawIntBits(1.5f)
        val f2 = java.lang.Float.floatToRawIntBits(-2.25f)
        val floatBytes = byteArrayOf(
            (f1 and 0xFF).toByte(), ((f1 ushr 8) and 0xFF).toByte(),
            ((f1 ushr 16) and 0xFF).toByte(), ((f1 ushr 24) and 0xFF).toByte(),
            (f2 and 0xFF).toByte(), ((f2 ushr 8) and 0xFF).toByte(),
            ((f2 ushr 16) and 0xFF).toByte(), ((f2 ushr 24) and 0xFF).toByte()
        )
        val floatPreview = DataImportParser.parse(
            DataImportSource("floats.bin", floatBytes),
            DataImportOptions(kind = DataImportKind.Binary, binaryType = BinarySampleType.Float32LE)
        )
        assertNull(floatPreview.error)
        assertEquals("[1.5,-2.25]", floatPreview.formatAsXcas())

        // Large payload exceeding old 16384 limit (`maxItems = 0` -> All)
        val largeBytes = ByteArray(50_000) { (it and 0xFF).toByte() }
        val largePreview = DataImportParser.parse(
            DataImportSource("large.bin", largeBytes),
            DataImportOptions(kind = DataImportKind.Binary, binaryType = BinarySampleType.UInt8, maxItems = 0)
        )
        assertNull(largePreview.error)
        assertEquals(50_000, largePreview.elementCount)
        assertEquals(50_000, largePreview.flatValues.size)
    }

    @Test
    fun suggestsSafeUniqueVariableNames() {
        assertEquals("audio_clip_1", DataImportParser.suggestVariableName("audio clip (1).wav"))
        assertEquals("d_2026_data", DataImportParser.suggestVariableName("2026-data.csv"))
        assertEquals("pi_data", DataImportParser.suggestVariableName("pi.csv"))
        assertEquals("data_2", DataImportParser.suggestVariableName("data.bin", setOf("data")))
        assertTrue(DataImportParser.suggestVariableName("weird-name!.json").isNotEmpty())
    }

    private fun buildTestWav16(sampleRate: Int, channels: Int, samples: ShortArray): ByteArray {
        val dataBytes = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val s = samples[i].toInt()
            dataBytes[i * 2] = (s and 0xFF).toByte()
            dataBytes[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
        }
        val byteRate = sampleRate * channels * 2
        val blockAlign = channels * 2
        val body = ByteArrayOutputStream().apply {
            write("WAVE".encodeToByteArray())
            // fmt chunk
            write("fmt ".encodeToByteArray())
            writeLe32(16)
            writeLe16(1) // PCM
            writeLe16(channels)
            writeLe32(sampleRate)
            writeLe32(byteRate)
            writeLe16(blockAlign)
            writeLe16(16)
            // Extra LIST chunk to ensure non-44-byte WAV headers are parsed properly
            write("LIST".encodeToByteArray())
            writeLe32(4)
            write("INFO".encodeToByteArray())
            // data chunk
            write("data".encodeToByteArray())
            writeLe32(dataBytes.size)
            write(dataBytes)
        }.toByteArray()

        return ByteArrayOutputStream().apply {
            write("RIFF".encodeToByteArray())
            writeLe32(body.size)
            write(body)
        }.toByteArray()
    }

    private fun ByteArrayOutputStream.writeLe16(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeLe32(v: Int) {
        write(v and 0xFF)
        write((v ushr 8) and 0xFF)
        write((v ushr 16) and 0xFF)
        write((v ushr 24) and 0xFF)
    }
}
