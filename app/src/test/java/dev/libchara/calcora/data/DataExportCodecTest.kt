package dev.libchara.calcora.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DataExportCodecTest {

    @Test
    fun parsesNativeExportVarDataJsonForListMatrixAndError() {
        val listJson = """{"isMatrix":false,"rows":[[1,2.5,-3]]}"""
        val listData = DataExportCodec.parseExportedVarDataJson(listJson)
        assertNull(listData.error)
        assertEquals(false, listData.isMatrix)
        assertEquals(listOf(listOf(1.0, 2.5, -3.0)), listData.rows)

        val matJson = """{"isMatrix":true,"rows":[[1,2],[3,4]]}"""
        val matData = DataExportCodec.parseExportedVarDataJson(matJson)
        assertNull(matData.error)
        assertEquals(true, matData.isMatrix)
        assertEquals(2, matData.rowCount)
        assertEquals(2, matData.colCount)

        val errData = DataExportCodec.parseExportedVarDataJson("""{"error":"Matrix contains non-numeric elements"}""")
        assertEquals("Matrix contains non-numeric elements", errData.error)
    }

    @Test
    fun roundTripsCsvTsvAndJsonForMatricesAndLists() {
        val matrix = ExportedVarData(
            isMatrix = true,
            rows = listOf(listOf(1.0, 2.5, -3.0), listOf(4.0, 0.0, 6.25))
        )
        listOf(DataExportFormat.Csv, DataExportFormat.Tsv, DataExportFormat.Json).forEach { fmt ->
            val exported = DataExportCodec.encode("M", matrix, DataExportOptions(format = fmt))
            assertNull(exported.error)
            val reimported = DataImportParser.parse(DataImportSource(exported.fileName, exported.bytes))
            assertNull(reimported.error)
            assertEquals("[[1,2.5,-3],[4,0,6.25]]", reimported.formatAsXcas())
        }

        val list = ExportedVarData(isMatrix = false, rows = listOf(listOf(10.0, -5.0, 3.5)))
        val csvList = DataExportCodec.encode("L", list, DataExportOptions(format = DataExportFormat.Csv))
        assertEquals("10,-5,3.5\n", csvList.bytes.decodeToString())
        val tsvList = DataExportCodec.encode("L", list, DataExportOptions(format = DataExportFormat.Tsv))
        assertEquals("10\t-5\t3.5\n", tsvList.bytes.decodeToString())
        val colCsvList = DataExportCodec.encode(
            "L",
            list,
            DataExportOptions(format = DataExportFormat.Csv, listOrientation = ExportListOrientation.Column)
        )
        assertEquals("10\n-5\n3.5\n", colCsvList.bytes.decodeToString())

        val reimportedList = DataImportParser.parse(DataImportSource(csvList.fileName, csvList.bytes))
        assertEquals("[10,-5,3.5]", reimportedList.formatAsXcas())
    }

    @Test
    fun exportsMultidimensionalTensorsTextDataAndRaggedWavSafely() {
        val tensorJson = """{"isMatrix":true,"dims":[2,2,2],"rows":[[1,2],[3,4],[5,6],[7,8]]}"""
        val tensor = DataExportCodec.parseExportedVarDataJson(tensorJson)
        assertNull(tensor.error)
        assertEquals(listOf(2, 2, 2), tensor.dims)
        val jsonOut = DataExportCodec.encode("T", tensor, DataExportOptions(format = DataExportFormat.Json))
        assertEquals("[[[1,2],[3,4]],[[5,6],[7,8]]]", jsonOut.bytes.decodeToString())
        assertTrue(jsonOut.summary.contains("Tensor 2×2×2"))

        val textJson = """{"isMatrix":true,"textRows":[["k","note"],["a","hello, \"world\""]]}"""
        val textData = DataExportCodec.parseExportedVarDataJson(textJson)
        assertNull(textData.error)
        assertTrue(textData.isTextOnly)
        val csvText = DataExportCodec.encode("S", textData, DataExportOptions(format = DataExportFormat.Csv))
        assertEquals("k,note\na,\"hello, \"\"world\"\"\"\n", csvText.bytes.decodeToString())
        val jsonText = DataExportCodec.encode("S", textData, DataExportOptions(format = DataExportFormat.Json))
        assertEquals("""[["k","note"],["a","hello, \"world\""]]""", jsonText.bytes.decodeToString())
        val wavTextErr = DataExportCodec.encode("S", textData, DataExportOptions(format = DataExportFormat.AudioWav))
        assertNotNull(wavTextErr.error)

        // Ragged rows must not throw IndexOutOfBoundsException in WAV encoding
        val ragged = ExportedVarData(isMatrix = true, rows = listOf(listOf(0.5, -0.5), listOf(0.25)))
        val wavOut = DataExportCodec.encode("R", ragged, DataExportOptions(format = DataExportFormat.AudioWav))
        assertNull(wavOut.error)

        // Fast preview avoids full buffer allocation on >16384 items
        val large = ExportedVarData(isMatrix = false, rows = listOf(List(20_000) { it.toDouble() }))
        val preview = DataExportCodec.encodePreview("big", large, DataExportOptions(format = DataExportFormat.Csv))
        assertNull(preview.error)
        assertEquals(0, preview.bytes.size)
        assertTrue(preview.previewText.isNotBlank())
    }

    @Test
    fun roundTripsWavMonoAndStereoPcmAndFloatFormats() {
        val mono = ExportedVarData(isMatrix = false, rows = listOf(listOf(0.0, 0.5, -1.0, 0.25)))
        for (enc in listOf(WavEncoding.Pcm8, WavEncoding.Pcm16, WavEncoding.Pcm24, WavEncoding.Pcm32, WavEncoding.Float32)) {
            val exported = DataExportCodec.encode(
                "audio",
                mono,
                DataExportOptions(
                    format = DataExportFormat.AudioWav,
                    wavSampleRate = 16000,
                    wavEncoding = enc,
                    wavInputNormalized = true
                )
            )
            assertNull(exported.error)
            val reimported = DataImportParser.parse(
                DataImportSource(exported.fileName, exported.bytes),
                DataImportOptions(kind = DataImportKind.AudioWav, normalizeAudio = true)
            )
            assertNull("Failed on $enc: ${reimported.error}", reimported.error)
            assertEquals(4, reimported.elementCount)
        }

        val stereo = ExportedVarData(
            isMatrix = true,
            rows = listOf(listOf(-1.0, 1.0), listOf(0.0, 0.5))
        )
        val stereoWav = DataExportCodec.encode(
            "stereo",
            stereo,
            DataExportOptions(format = DataExportFormat.AudioWav, wavEncoding = WavEncoding.Float32, wavInputNormalized = true)
        )
        val reimportedStereo = DataImportParser.parse(
            DataImportSource(stereoWav.fileName, stereoWav.bytes),
            DataImportOptions(outputShape = DataOutputShape.Matrix)
        )
        assertNull(reimportedStereo.error)
        assertEquals(2, reimportedStereo.rowCount)
        assertEquals(2, reimportedStereo.colCount)
        assertEquals("[[-1,1],[0,0.5]]", reimportedStereo.formatAsXcas())
    }

    @Test
    fun roundTripsBinaryFormatsAcrossEndiannessAndTypes() {
        val list = ExportedVarData(isMatrix = false, rows = listOf(listOf(10.0, 200.0, 255.0)))
        val binU8 = DataExportCodec.encode(
            "bytes",
            list,
            DataExportOptions(format = DataExportFormat.Binary, binaryType = BinarySampleType.UInt8)
        )
        val backU8 = DataImportParser.parse(
            DataImportSource(binU8.fileName, binU8.bytes),
            DataImportOptions(kind = DataImportKind.Binary, binaryType = BinarySampleType.UInt8)
        )
        assertEquals("[10,200,255]", backU8.formatAsXcas())

        val mat = ExportedVarData(isMatrix = true, rows = listOf(listOf(1.5, -2.25), listOf(3.0, 0.5)))
        for (binType in listOf(BinarySampleType.Float32LE, BinarySampleType.Float32BE, BinarySampleType.Float64LE)) {
            val binF = DataExportCodec.encode(
                "mat",
                mat,
                DataExportOptions(format = DataExportFormat.Binary, binaryType = binType)
            )
            val backF = DataImportParser.parse(
                DataImportSource(binF.fileName, binF.bytes),
                DataImportOptions(kind = DataImportKind.Binary, binaryType = binType, matrixCols = 2)
            )
            assertEquals("[[1.5,-2.25],[3,0.5]]", backF.formatAsXcas())
        }
    }
}
