package dev.libchara.calcora

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.libchara.calcora.data.FileSessionStorage
import dev.libchara.calcora.data.WorkspaceSession
import dev.libchara.calcora.engine.EvalMode
import dev.libchara.calcora.engine.GiacEngine
import dev.libchara.calcora.engine.MathAstCodec
import dev.libchara.calcora.engine.MathEditorState
import dev.libchara.calcora.engine.MathNode
import dev.libchara.calcora.engine.VarKind
import dev.libchara.calcora.ui.HistoryLine
import dev.libchara.calcora.ui.PlotItem
import dev.libchara.calcora.ui.parsePlotData
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GiacEngineInstrumentedTest {
    @Test
    fun nativeGiacBackendEvaluatesCoreExpressionsAndEmitsAst() {
        assertTrue(GiacEngine.init())
        assertTrue(GiacEngine.version().contains("Giac 2.0.0 native core"))

        val arithmetic = GiacEngine.evaluate("1+2*3", EvalMode.Auto)
        assertNull(arithmetic.error, arithmetic.error)
        assertEquals("7", arithmetic.symbolic)
        assertTrue(arithmetic.backend.contains("giac 2.0.0 native core"))
        val arithAst = MathAstCodec.fromJson(arithmetic.astJson)
        assertTrue(arithAst is MathNode.Text && arithAst.value == "7")

        val matrix = GiacEngine.evaluateRawXcas("[[1,2],[3,4]]")
        assertNull(matrix.error, matrix.error)
        val matrixAst = MathAstCodec.fromJson(matrix.astJson)
        assertTrue(matrixAst is MathNode.Matrix)
        assertEquals(2, (matrixAst as MathNode.Matrix).rows.size)

        val derivative = GiacEngine.evaluateRawXcas("diff(sin(x),x)")
        assertNull(derivative.error, derivative.error)
        assertTrue(derivative.symbolic.contains("cos"))
        assertNotNull(MathAstCodec.fromJson(derivative.astJson))
    }

    @Test
    fun nativeParseAstBuildsStructuredNodesWithoutEvaluation() {
        assertTrue(GiacEngine.init())
        val parsed = GiacEngine.parseAst("integrate(x^2,x,0,1)")
        assertTrue(parsed is MathNode.Integral)

        val makematParsed = GiacEngine.parseAst("makemat((j,k)->j+k,3,2)")
        val restoredGiac = MathEditorState.fromMathNode(makematParsed).toGiac()
        assertEquals("makemat((j,k)->j+k,3,2)", restoredGiac)

        val makematRes = GiacEngine.evaluate("makemat(j,k->j+k,3,2)", EvalMode.Auto)
        assertNull(makematRes.error, makematRes.error)
        assertEquals("[[0,1],[1,2],[2,3]]", makematRes.symbolic)

        val matrixRes = GiacEngine.evaluate("matrix(2,3,j,k->(1/(j+k+1)))", EvalMode.Auto)
        assertNull(matrixRes.error, matrixRes.error)
        assertEquals("[[1,1/2,1/3],[1/2,1/3,1/4]]", matrixRes.symbolic)

        val detAst = GiacEngine.parseAst("det([[1,2],[3,4]])")
        assertEquals("det([[1,2],[3,4]])", MathEditorState.fromMathNode(detAst).toGiac())

        val limitExpr = "limit((n*tan(x)-tan(n*x))/(sin(n*x)-n*sin(x)),x,0)"
        val limitAst = GiacEngine.parseAst(limitExpr)
        val limitRoundTrip = MathEditorState.fromMathNode(limitAst).toGiac()
        assertTrue("Expected n*tan(x) in $limitRoundTrip", "n*tan(x)" in limitRoundTrip)
        assertTrue("Expected n*sin(x) in $limitRoundTrip", "n*sin(x)" in limitRoundTrip)
        val limitRes = GiacEngine.evaluate(limitRoundTrip, EvalMode.Auto)
        assertNull(limitRes.error, limitRes.error)
        assertEquals("2", limitRes.symbolic)

        val unknownCall = GiacEngine.evaluate("f(0)", EvalMode.Auto)
        assertNull(unknownCall.error, unknownCall.error)
        val unknownAst = MathAstCodec.fromJson(unknownCall.astJson)
        assertEquals("f(0)", MathEditorState.fromMathNode(unknownAst!!).toGiac())

        val sumListAst = GiacEngine.parseAst("sum([1,2,3,4])")
        assertEquals("sum([1,2,3,4])", MathEditorState.fromMathNode(sumListAst).toGiac())
        assertEquals("10", GiacEngine.evaluate("sum([1,2,3,4])", EvalMode.Auto).symbolic)

        val indefSumAst = GiacEngine.parseAst("sum(1/(x*(x+1)),x)")
        assertTrue(indefSumAst is MathNode.Summation && indefSumAst.lower == null && indefSumAst.upper == null)
        val indefSumRoundTrip = MathEditorState.fromMathNode(indefSumAst).toGiac()
        assertFalse("Unexpected bounds in $indefSumRoundTrip", ",1,n" in indefSumRoundTrip)
        assertEquals("-1/x", GiacEngine.evaluate(indefSumRoundTrip, EvalMode.Auto).symbolic)

        val modAst = GiacEngine.parseAst("15 mod 6")
        val modRoundTrip = MathEditorState.fromMathNode(modAst).toGiac()
        assertEquals("15 mod 6", modRoundTrip)
        val modRes = GiacEngine.evaluate(modRoundTrip, EvalMode.Auto)
        assertNull(modRes.error, modRes.error)
        assertEquals("3 mod 6", modRes.symbolic)

        val chainedModAst = GiacEngine.parseAst("(72 mod 7) mod 0")
        val chainedModRoundTrip = MathEditorState.fromMathNode(chainedModAst).toGiac()
        val chainedModRes = GiacEngine.evaluate(chainedModRoundTrip, EvalMode.Auto)
        assertNull(chainedModRes.error, chainedModRes.error)
        assertEquals("2", chainedModRes.symbolic)

        val editor = MathEditorState.fromMathNode(indefSumAst)
        val encodedInputAst = MathAstCodec.toJson(editor.toRenderTree().first)
        val decodedInputAst = MathAstCodec.fromJson(encodedInputAst) as MathNode.Summation
        assertTrue(decodedInputAst.expression is MathNode.Fraction)
        assertNull(decodedInputAst.lower)
        assertNull(decodedInputAst.upper)
    }

    @Test
    fun plotCommandsReturnRichGraphicDataWithoutCrashing() {
        assertTrue(GiacEngine.init())

        listOf(
            "plot(sin(x),x=-2..2)",
            "plotfunc(x^2,x=-2..2)",
            "plotparam([cos(t),sin(t)],t=0..2*pi)",
            "listplot([1,4,2,3])",
            "circle(0,2)",
            "segment(0,1+i)",
            "plot3d(x^2-y^2,x=-2..2,y=-2..2)"
        ).forEach { expression ->
            val result = GiacEngine.evaluateRawXcas(expression)
            assertNull("$expression: ${result.error}", result.error)
            assertTrue("$expression was not recognized as a plot", result.isPlot)
            assertTrue("$expression returned no plot data", result.plotData.isNotBlank())
            assertTrue("$expression exposed its sampled points as symbolic text", result.symbolic.isBlank())
            assertTrue("$expression parsed empty plot items", parsePlotData(result.plotData).isNotEmpty())
        }

        val circleItems = parsePlotData(GiacEngine.evaluateRawXcas("circle(0,2)").plotData)
        assertTrue(circleItems.any { it is PlotItem.Circle2D })

        val sinCurve = parsePlotData(GiacEngine.evaluateRawXcas("plot(sin(x),x=-2..2)").plotData)
            .filterIsInstance<PlotItem.Curve2D>()
            .firstOrNull()
        assertNotNull(sinCurve)
        assertEquals("sin(x)", sinCurve!!.expr)
        val resampled = GiacEngine.plotSampleNullable(sinCurve.expr, sinCurve.variable, -4.0, 4.0, 64)
        assertTrue(resampled.count { it.second != null } > 50)

        val approximatePlot = GiacEngine.evaluate("plot(cos(x))", EvalMode.Approx)
        assertNull(approximatePlot.error, approximatePlot.error)
        assertTrue(approximatePlot.isPlot)
        assertTrue(approximatePlot.plotData.isNotBlank())
    }

    @Test
    fun variableManagerSessionArchivesAndAnsWorkEndToEnd() {
        assertTrue(GiacEngine.init())
        GiacEngine.resetSession()

        assertTrue(GiacEngine.setVariable("x", "3/2").ok)
        assertTrue(GiacEngine.setVariable("f", "(t)->(t^2+1)").ok)
        assertNull(GiacEngine.evaluateRawXcas("assume(a>0)").error)

        val vars = GiacEngine.inspectVariables()
        val xVar = vars.firstOrNull { it.name == "x" }
        assertNotNull(xVar)
        assertEquals(VarKind.Var, xVar!!.kind)
        assertEquals("3/2", xVar.valueText)
        assertEquals("1.5", xVar.approxText)

        val fVar = vars.firstOrNull { it.name == "f" }
        assertNotNull(fVar)
        assertEquals(VarKind.Func, fVar!!.kind)
        assertEquals(listOf("t"), fVar.params)
        assertEquals("10", GiacEngine.evaluate("f(3)", EvalMode.Auto).symbolic)

        val aVar = vars.firstOrNull { it.name == "a" }
        assertNotNull(aVar)
        assertEquals(VarKind.Assume, aVar!!.kind)

        assertEquals("7", GiacEngine.evaluate("3+4", EvalMode.Auto).symbolic)
        assertEquals("14", GiacEngine.evaluate("ans()*2", EvalMode.Auto).symbolic)

        val archive = GiacEngine.exportSessionArchive()
        assertTrue(archive.startsWith("GIAC_B64:"))

        GiacEngine.resetSession()
        assertTrue(GiacEngine.inspectVariables().isEmpty())
        assertEquals("x", GiacEngine.evaluate("x", EvalMode.Auto).symbolic)

        val restore = GiacEngine.restoreSessionArchive(archive)
        assertTrue(restore.error, restore.ok)
        assertEquals("3/2", GiacEngine.evaluate("x", EvalMode.Auto).symbolic)
        assertEquals("26", GiacEngine.evaluate("f(5)", EvalMode.Auto).symbolic)
        assertTrue(GiacEngine.inspectVariables().any { it.name == "a" && it.kind == VarKind.Assume })

        assertTrue(GiacEngine.purgeVariable("x").ok)
        assertFalse(GiacEngine.inspectVariables().any { it.name == "x" })

        val tempDir = File(System.getProperty("java.io.tmpdir"), "calcora_session_test_${System.nanoTime()}")
        try {
            val store = FileSessionStorage(tempDir)
            val saved = WorkspaceSession(
                id = "ws_test",
                title = "Research",
                updatedAt = 123456L,
                evalMode = EvalMode.Exact,
                giacArchive = archive,
                history = listOf(HistoryLine(input = "f(3)", result = GiacEngine.evaluate("f(3)", EvalMode.Exact))),
                varCount = 3
            )
            store.saveSession(saved)
            store.setActiveSessionId("ws_test")
            assertEquals("ws_test", store.activeSessionId())
            val reloaded = store.loadSession("ws_test")
            assertNotNull(reloaded)
            assertEquals("Research", reloaded!!.title)
            assertEquals(archive, reloaded.giacArchive)
            assertEquals(1, reloaded.history.size)
            store.deleteSession("ws_test")
            assertTrue(store.listSessions().isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun directNumericDataImportAndExportWorkForLargeListsAndMatrices() {
        assertTrue(GiacEngine.init())
        GiacEngine.resetSession()

        val bigList = DoubleArray(50_000) { i -> (i % 100) * 0.5 }
        val listRes = GiacEngine.setVariableData("big_vec", bigList, rows = 1, cols = 50_000, isMatrix = false)
        assertTrue(listRes.error, listRes.ok)
        assertEquals("50000", GiacEngine.evaluate("size(big_vec)", EvalMode.Exact).symbolic)

        val exportedList = GiacEngine.exportVariableData("big_vec")
        assertNull(exportedList.error)
        assertFalse(exportedList.isMatrix)
        assertEquals(50_000, exportedList.colCount)
        assertEquals(0.0, exportedList.rows.first()[0], 1e-12)
        assertEquals(1.5, exportedList.rows.first()[3], 1e-12)

        val matRes = GiacEngine.setVariableData("m_data", doubleArrayOf(1.0, 2.5, 3.0, -4.0), rows = 2, cols = 2, isMatrix = true)
        assertTrue(matRes.error, matRes.ok)
        assertEquals("-11.5", GiacEngine.evaluate("det(m_data)", EvalMode.Exact).symbolic)
        val exportedMat = GiacEngine.exportVariableData("m_data")
        assertNull(exportedMat.error)
        assertTrue(exportedMat.isMatrix)
        assertEquals(2, exportedMat.rowCount)
        assertEquals(2, exportedMat.colCount)
        assertEquals(listOf(listOf(1.0, 2.5), listOf(3.0, -4.0)), exportedMat.rows)
    }

    @Test
    fun millionElementFftAndVariableInspectionDoNotOom() {
        assertTrue(GiacEngine.init())
        GiacEngine.resetSession()

        val million = DoubleArray(1_000_000) { i -> kotlin.math.sin(i * 0.01) }
        val setRes = GiacEngine.setVariableData("million_vec", million, rows = 1, cols = 1_000_000, isMatrix = false)
        assertTrue(setRes.error, setRes.ok)

        val fftRes = GiacEngine.evaluate("fft(million_vec)", EvalMode.Exact)
        assertFalse(fftRes.error, fftRes.isError)
        assertTrue(fftRes.symbolic.contains("1000000 items"))
        assertTrue(fftRes.symbolic.length < 4096)
        assertTrue(fftRes.astJson.isEmpty())

        val vars = GiacEngine.inspectVariables()
        val entry = vars.firstOrNull { it.name == "million_vec" }
        assertNotNull(entry)
        assertTrue(entry!!.exportable)
        assertTrue(entry.valueText.contains("1000000 items"))
        assertTrue(entry.valueText.length <= 2100)
    }

    @Test
    fun matrixPrefixMultidimensionalAndStringVariablesExportProperly() {
        assertTrue(GiacEngine.init())
        GiacEngine.resetSession()

        // matrix(...) creates a _MATRIX__VECT that prints with a "matrix[...]" prefix
        assertFalse(GiacEngine.evaluate("mp := matrix(2,2,[1,2,3,4])", EvalMode.Exact).isError)
        assertFalse(GiacEngine.evaluate("t3 := [[[1,2],[3,4]],[[5,6],[7,8]]]", EvalMode.Exact).isError)
        assertFalse(GiacEngine.evaluate("sl := [\"alpha\",\"beta,gamma\"]", EvalMode.Exact).isError)
        assertFalse(GiacEngine.evaluate("sm := [[\"k\",\"v\"],[\"pi\",3.14]]", EvalMode.Exact).isError)

        val vars = GiacEngine.inspectVariables().associateBy { it.name }
        assertTrue(vars["mp"]?.exportable == true)
        assertTrue(vars["t3"]?.exportable == true)
        assertTrue(vars["sl"]?.exportable == true)
        assertTrue(vars["sm"]?.exportable == true)

        val mpData = GiacEngine.exportVariableData("mp")
        assertNull(mpData.error)
        assertTrue(mpData.isMatrix)
        assertEquals(listOf(listOf(1.0, 2.0), listOf(3.0, 4.0)), mpData.rows)

        val t3Data = GiacEngine.exportVariableData("t3")
        assertNull(t3Data.error)
        assertTrue(t3Data.isMatrix)
        assertEquals(listOf(2, 2, 2), t3Data.dims)
        val t3Json = dev.libchara.calcora.data.DataExportCodec.encode(
            "t3", t3Data, dev.libchara.calcora.data.DataExportOptions(format = dev.libchara.calcora.data.DataExportFormat.Json)
        )
        assertEquals("[[[1,2],[3,4]],[[5,6],[7,8]]]", t3Json.bytes.decodeToString())

        val slData = GiacEngine.exportVariableData("sl")
        assertNull(slData.error)
        assertTrue(slData.isTextOnly)
        val slCsv = dev.libchara.calcora.data.DataExportCodec.encode(
            "sl", slData, dev.libchara.calcora.data.DataExportOptions(format = dev.libchara.calcora.data.DataExportFormat.Csv)
        )
        assertEquals("alpha,\"beta,gamma\"\n", slCsv.bytes.decodeToString())

        val smData = GiacEngine.exportVariableData("sm")
        assertNull(smData.error)
        assertTrue(smData.isMatrix)
        assertTrue(smData.isTextOnly)
        assertEquals(2, smData.rowCount)
    }
}
