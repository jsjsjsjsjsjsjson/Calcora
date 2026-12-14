package dev.libchara.calcora

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.libchara.calcora.engine.EvalMode
import dev.libchara.calcora.engine.GiacEngine
import dev.libchara.calcora.engine.MathAstCodec
import dev.libchara.calcora.engine.MathEditorState
import dev.libchara.calcora.engine.MathNode
import dev.libchara.calcora.ui.PlotItem
import dev.libchara.calcora.ui.parsePlotData
import org.junit.Assert.assertEquals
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
}
