package dev.libchara.calcora.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlotMathTest {
    @Test
    fun initial2DViewportIgnoresExtremeAsymptoteSpikes() {
        val pts = (-50..50).map { i ->
            val x = i * 0.1
            val y = if (i == 0) 10000.0 else if (i == -1) -10000.0 else x * 0.5
            x to y
        }
        val curve = PlotItem.Curve2D(pts, "x", "1/x", "", -5.0, 5.0)
        val vp = computeInitial2DViewport(listOf(curve), 800f, 600f)
        // Viewport Y span should stay compact rather than fitting 20000 units
        val visibleYHeight = 600f / vp.yScale
        assertTrue("Expected compact Y span, got $visibleYHeight", visibleYHeight < 50.0)
    }

    @Test
    fun initial2DViewportUsesIndependentAspectForScaledCurvesAndEqualForCircles() {
        val tallCurve = PlotItem.Curve2D(
            points = (0..100).map { i ->
                val x = i * 0.1
                x to 100.0 * kotlin.math.sin(x)
            },
            variable = "x",
            expr = "100*sin(x)",
            label = "",
            xminVal = 0.0,
            xmaxVal = 10.0
        )
        val vpTall = computeInitial2DViewport(listOf(tallCurve), 800f, 600f)
        assertFalse(vpTall.lockAspect)

        val circle = PlotItem.Circle2D(0.0, 0.0, 2.0, 0.0, 2.0 * kotlin.math.PI, "")
        val vpCircle = computeInitial2DViewport(listOf(circle), 800f, 600f)
        assertTrue(vpCircle.lockAspect)
        assertEquals(vpCircle.xScale, vpCircle.yScale, 1e-4f)
    }

    @Test
    fun niceGridStepAndTickFormattingProduceCleanLabels() {
        val step = computeNiceGridStep(20.0, 900f)
        assertTrue(step in listOf(1.0, 2.0, 5.0))
        assertEquals("0", formatAxisTick(-1e-12, 1.0))
        assertEquals("2.5", formatAxisTick(2.5, 0.5))
        assertEquals("1e6", formatAxisTick(1_000_000.0, 100_000.0))
    }

    @Test
    fun asymptoteJumpIsBrokenCleanly() {
        assertTrue(shouldBreakCurveSegment(-0.01, -80.0, 0.01, 80.0, yScale = 40f, canvasHeight = 800f, maxDx = 0.5))
        assertFalse(shouldBreakCurveSegment(0.0, 0.0, 0.1, 0.2, yScale = 40f, canvasHeight = 800f, maxDx = 0.5))
        assertTrue(shouldBreakCurveSegment(0.0, 0.0, 0.1, Double.NaN, yScale = 40f, canvasHeight = 800f, maxDx = 0.5))
    }

    @Test
    fun traceFindsNearestCurvePoint() {
        val curve = PlotItem.Curve2D(listOf(0.0 to 0.0, 1.0 to 1.0, 2.0 to 4.0), "x", "x^2", "f", 0.0, 2.0)
        val hit = findNearestTracePoint(listOf(curve), 1.05, 0.9, 50f, 50f)
        assertNotNull(hit)
        assertEquals(1.0, hit!!.x, 1e-6)
        assertEquals(1.0, hit.y, 1e-6)
    }

    @Test
    fun viewSpace3DProjectionDepthOrdersFrontAndBackPointsConsistently() {
        val front = projectPoint3D(0.0, -2.0, 1.0, 0.0, 0.0, 0.0, rx = -0.6f, rz = 0.0f, zScaleFactor = 1.0)
        val back = projectPoint3D(0.0, 2.0, -1.0, 0.0, 0.0, 0.0, rx = -0.6f, rz = 0.0f, zScaleFactor = 1.0)
        assertTrue("Front point should have larger camera depth than back point", front.depth > back.depth)
    }
}
