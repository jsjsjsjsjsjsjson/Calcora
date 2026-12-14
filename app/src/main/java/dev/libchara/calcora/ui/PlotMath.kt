package dev.libchara.calcora.ui

import org.json.JSONArray
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

data class SurfaceFace(
    val x0: Double, val y0: Double, val x1: Double, val y1: Double,
    val z00: Double, val z10: Double, val z01: Double, val z11: Double,
    val cz: Double,
    val cx: Double,
    val cy: Double,
    val shade: Float
)

sealed interface PlotItem {
    val label: String

    data class Curve2D(
        val points: List<Pair<Double, Double>>,
        val variable: String,
        val expr: String,
        override val label: String,
        val xminVal: Double,
        val xmaxVal: Double
    ) : PlotItem

    data class Circle2D(
        val cx: Double,
        val cy: Double,
        val r: Double,
        val a1: Double,
        val a2: Double,
        override val label: String
    ) : PlotItem

    data class Segment2D(
        val kind: String,
        val x0: Double,
        val y0: Double,
        val x1: Double,
        val y1: Double,
        override val label: String
    ) : PlotItem

    data class Polygon2D(
        val points: List<Pair<Double, Double>>,
        val filled: Boolean,
        val closed: Boolean,
        override val label: String
    ) : PlotItem

    data class Point2D(
        val x: Double,
        val y: Double,
        override val label: String
    ) : PlotItem

    data class Scatter2D(
        val points: List<Pair<Double, Double>>,
        override val label: String
    ) : PlotItem

    data class Surface3D(
        val var1: String,
        val var2: String,
        val expr: String,
        override val label: String,
        val xminVal: Double,
        val xmaxVal: Double,
        val yminVal: Double,
        val ymaxVal: Double,
        val nx: Int,
        val ny: Int,
        val zGrid: List<List<Double?>>,
        val surfaceFaces: List<SurfaceFace>,
        val zMin: Double,
        val zMax: Double
    ) : PlotItem

    data class Curve3D(
        val points: List<Triple<Double, Double, Double>>,
        override val label: String
    ) : PlotItem

    data class Segment3D(
        val kind: String,
        val p0: Triple<Double, Double, Double>,
        val p1: Triple<Double, Double, Double>,
        override val label: String
    ) : PlotItem

    data class Point3D(
        val x: Double,
        val y: Double,
        val z: Double,
        override val label: String
    ) : PlotItem
}

data class PlotViewport2D(
    val centerX: Double,
    val centerY: Double,
    val xScale: Float,
    val yScale: Float,
    val lockAspect: Boolean
)

data class TraceHit(
    val itemIndex: Int,
    val x: Double,
    val y: Double,
    val label: String
)

fun parsePlotData(json: String): List<PlotItem> {
    if (json.isBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(json)
        buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val type = obj.optString("type", "curve")
                val label = obj.optString("label", "")
                when (type) {
                    "surface3d" -> {
                        val zArr = obj.optJSONArray("z")
                        val zGrid = if (zArr != null) buildList {
                            for (r in 0 until zArr.length()) {
                                val row = zArr.getJSONArray(r)
                                add(buildList {
                                    for (c in 0 until row.length()) {
                                        val v = if (row.isNull(c)) null else row.optDouble(c, Double.NaN).takeIf { it.isFinite() }
                                        add(v)
                                    }
                                })
                            }
                        } else emptyList()
                        val xmin = obj.optDouble("xmin", -5.0)
                        val xmax = obj.optDouble("xmax", 5.0)
                        val ymin = obj.optDouble("ymin", -5.0)
                        val ymax = obj.optDouble("ymax", 5.0)
                        val nx = obj.optInt("nx", 0)
                        val ny = obj.optInt("ny", 0)
                        val zBounds = computeZBounds(zGrid)
                        add(
                            PlotItem.Surface3D(
                                var1 = obj.optString("var1", "x"),
                                var2 = obj.optString("var2", "y"),
                                expr = obj.optString("expr", ""),
                                label = label,
                                xminVal = xmin, xmaxVal = xmax,
                                yminVal = ymin, ymaxVal = ymax,
                                nx = nx, ny = ny, zGrid = zGrid,
                                surfaceFaces = buildSurfaceFaces(xmin, xmax, ymin, ymax, nx, ny, zGrid),
                                zMin = zBounds.first, zMax = zBounds.second
                            )
                        )
                    }
                    "curve3d" -> {
                        val pts = parsePts3D(obj.optJSONArray("pts"))
                        if (pts.isNotEmpty()) add(PlotItem.Curve3D(pts, label))
                    }
                    "segment3d", "vector3d", "line3d", "ray3d" -> {
                        val pts = parsePts3D(obj.optJSONArray("pts"))
                        if (pts.size >= 2) add(PlotItem.Segment3D(type, pts[0], pts[1], label))
                    }
                    "point3d" -> {
                        val x = obj.optDouble("x", Double.NaN)
                        val y = obj.optDouble("y", Double.NaN)
                        val z = obj.optDouble("z", Double.NaN)
                        if (x.isFinite() && y.isFinite() && z.isFinite()) add(PlotItem.Point3D(x, y, z, label))
                    }
                    "circle" -> {
                        val cx = obj.optDouble("cx", Double.NaN)
                        val cy = obj.optDouble("cy", Double.NaN)
                        val r = obj.optDouble("r", Double.NaN)
                        val a1 = obj.optDouble("a1", 0.0)
                        val a2 = obj.optDouble("a2", 2.0 * PI)
                        if (cx.isFinite() && cy.isFinite() && r.isFinite() && r >= 0.0) {
                            add(PlotItem.Circle2D(cx, cy, r, a1, a2, label))
                        }
                    }
                    "segment", "vector", "line", "ray" -> {
                        val pts = parsePts2D(obj.optJSONArray("pts"))
                        if (pts.size >= 2) {
                            add(PlotItem.Segment2D(type, pts[0].first, pts[0].second, pts[1].first, pts[1].second, label))
                        }
                    }
                    "polygon" -> {
                        val pts = parsePts2D(obj.optJSONArray("pts"))
                        if (pts.isNotEmpty()) {
                            add(
                                PlotItem.Polygon2D(
                                    points = pts,
                                    filled = obj.optBoolean("filled", false),
                                    closed = obj.optBoolean("closed", true),
                                    label = label
                                )
                            )
                        }
                    }
                    "point" -> {
                        val x = obj.optDouble("x", Double.NaN)
                        val y = obj.optDouble("y", Double.NaN)
                        if (x.isFinite() && y.isFinite()) add(PlotItem.Point2D(x, y, label))
                    }
                    "scatter" -> {
                        val pts = parsePts2D(obj.optJSONArray("pts"))
                        if (pts.isNotEmpty()) add(PlotItem.Scatter2D(pts, label))
                    }
                    else -> {
                        val pts = parsePts2D(obj.optJSONArray("pts"))
                        add(
                            PlotItem.Curve2D(
                                points = pts,
                                variable = obj.optString("var", "x"),
                                expr = obj.optString("expr", ""),
                                label = label,
                                xminVal = obj.optDouble("xmin", 0.0),
                                xmaxVal = obj.optDouble("xmax", 1.0)
                            )
                        )
                    }
                }
            }
        }
    }.getOrDefault(emptyList())
}

private fun parsePts2D(arr: JSONArray?): List<Pair<Double, Double>> {
    if (arr == null) return emptyList()
    return buildList(arr.length()) {
        for (j in 0 until arr.length()) {
            val pt = arr.getJSONArray(j)
            val x = pt.optDouble(0, Double.NaN)
            val y = pt.optDouble(1, Double.NaN)
            if (x.isFinite() && y.isFinite()) add(x to y)
        }
    }
}

private fun parsePts3D(arr: JSONArray?): List<Triple<Double, Double, Double>> {
    if (arr == null) return emptyList()
    return buildList(arr.length()) {
        for (j in 0 until arr.length()) {
            val pt = arr.getJSONArray(j)
            val x = pt.optDouble(0, Double.NaN)
            val y = pt.optDouble(1, Double.NaN)
            val z = pt.optDouble(2, Double.NaN)
            if (x.isFinite() && y.isFinite() && z.isFinite()) add(Triple(x, y, z))
        }
    }
}

private fun computeZBounds(zGrid: List<List<Double?>>): Pair<Double, Double> {
    var zMin = Double.MAX_VALUE
    var zMax = -Double.MAX_VALUE
    for (row in zGrid) {
        for (z in row) {
            if (z != null && z.isFinite()) {
                if (z < zMin) zMin = z
                if (z > zMax) zMax = z
            }
        }
    }
    return if (zMin == Double.MAX_VALUE) -5.0 to 5.0 else zMin to zMax
}

private fun buildSurfaceFaces(
    xmin: Double,
    xmax: Double,
    ymin: Double,
    ymax: Double,
    nx: Int,
    ny: Int,
    zGrid: List<List<Double?>>
): List<SurfaceFace> {
    if (nx < 2 || ny < 2) return emptyList()
    val xRange = xmax - xmin
    val yRange = ymax - ymin
    if (xRange <= 0 || yRange <= 0) return emptyList()

    fun zAt(ix: Int, iy: Int): Double = zGrid.getOrNull(ix)?.getOrNull(iy) ?: Double.NaN
    val dx = xRange / (nx - 1)
    val dy = yRange / (ny - 1)

    return buildList {
        for (ix in 0 until nx - 1) {
            for (iy in 0 until ny - 1) {
                val z00 = zAt(ix, iy)
                val z10 = zAt(ix + 1, iy)
                val z01 = zAt(ix, iy + 1)
                val z11 = zAt(ix + 1, iy + 1)
                if (!z00.isFinite() || !z10.isFinite() || !z01.isFinite() || !z11.isFinite()) continue
                val x0 = xmin + ix * dx
                val y0 = ymin + iy * dy
                val x1 = xmin + (ix + 1) * dx
                val y1 = ymin + (iy + 1) * dy

                // Approximate surface normal for directional Lambert shading
                val dzx = ((z10 - z00) + (z11 - z01)) * 0.5 / dx
                val dzy = ((z01 - z00) + (z11 - z10)) * 0.5 / dy
                val len = sqrt(dzx * dzx + dzy * dzy + 1.0)
                val nxn = -dzx / len
                val nyn = -dzy / len
                val nzn = 1.0 / len
                // Light vector normalized ~(0.45, 0.35, 0.82)
                val dot = (nxn * 0.45 + nyn * 0.35 + nzn * 0.82).toFloat().coerceIn(0f, 1f)
                val shade = 0.38f + 0.62f * dot

                add(
                    SurfaceFace(
                        x0, y0, x1, y1, z00, z10, z01, z11,
                        cz = (z00 + z10 + z01 + z11) * 0.25,
                        cx = (x0 + x1) * 0.5,
                        cy = (y0 + y1) * 0.5,
                        shade = shade
                    )
                )
            }
        }
    }
}

fun computeInitial2DViewport(items: List<PlotItem>, widthPx: Float, heightPx: Float): PlotViewport2D {
    val safeW = widthPx.coerceAtLeast(120f)
    val safeH = heightPx.coerceAtLeast(120f)
    val xs = mutableListOf<Double>()
    val ys = mutableListOf<Double>()
    var hasGeometry = false

    for (item in items) {
        when (item) {
            is PlotItem.Curve2D -> {
                val finitePts = item.points.filter { it.first.isFinite() && it.second.isFinite() }
                if (finitePts.isNotEmpty()) {
                    xs += finitePts.minOf { it.first }
                    xs += finitePts.maxOf { it.first }
                    val sortedY = finitePts.map { it.second }.sorted()
                    val loIdx = ((sortedY.size - 1) * 0.04).toInt().coerceIn(0, sortedY.lastIndex)
                    val hiIdx = ((sortedY.size - 1) * 0.96).toInt().coerceIn(loIdx, sortedY.lastIndex)
                    val yLo = sortedY[loIdx]
                    val yHi = sortedY[hiIdx]
                    val span = (yHi - yLo).coerceAtLeast(1e-3)
                    val trimmed = sortedY.filter { it >= yLo - span * 0.5 && it <= yHi + span * 0.5 }
                    ys += trimmed.minOrNull() ?: yLo
                    ys += trimmed.maxOrNull() ?: yHi
                }
            }
            is PlotItem.Circle2D -> {
                hasGeometry = true
                xs += item.cx - item.r
                xs += item.cx + item.r
                ys += item.cy - item.r
                ys += item.cy + item.r
            }
            is PlotItem.Segment2D -> {
                hasGeometry = true
                xs += item.x0; xs += item.x1
                ys += item.y0; ys += item.y1
            }
            is PlotItem.Polygon2D -> {
                hasGeometry = true
                item.points.forEach { xs += it.first; ys += it.second }
            }
            is PlotItem.Point2D -> {
                hasGeometry = true
                xs += item.x; ys += item.y
            }
            is PlotItem.Scatter2D -> {
                item.points.forEach { xs += it.first; ys += it.second }
            }
            else -> Unit
        }
    }

    if (xs.isEmpty() || ys.isEmpty()) {
        return PlotViewport2D(0.0, 0.0, safeW / 20f, safeW / 20f, lockAspect = true)
    }

    val xMin = xs.min()
    val xMax = xs.max()
    val yMin = ys.min()
    val yMax = ys.max()

    val xSpan = (xMax - xMin).let { if (it < 1e-6) 4.0 else it * 1.15 }
    val ySpan = (yMax - yMin).let { if (it < 1e-6) 4.0 else it * 1.18 }
    val rawXScale = (safeW / xSpan).toFloat().coerceIn(1e-4f, 5000f)
    val rawYScale = (safeH / ySpan).toFloat().coerceIn(1e-4f, 5000f)

    val aspectRatio = rawXScale / rawYScale
    val useEqual = hasGeometry || (aspectRatio in 0.35f..2.8f)
    return if (useEqual) {
        val unified = min(rawXScale, rawYScale)
        PlotViewport2D((xMin + xMax) * 0.5, (yMin + yMax) * 0.5, unified, unified, lockAspect = true)
    } else {
        PlotViewport2D((xMin + xMax) * 0.5, (yMin + yMax) * 0.5, rawXScale, rawYScale, lockAspect = false)
    }
}

fun computeNiceGridStep(worldSpan: Double, pixelSize: Float, targetSpacingPx: Float = 92f): Double {
    if (!worldSpan.isFinite() || worldSpan <= 0.0 || pixelSize <= 0f) return 1.0
    val desiredCount = (pixelSize / targetSpacingPx).coerceAtLeast(2f)
    val rawStep = worldSpan / desiredCount
    val power = floor(log10(rawStep))
    val base = 10.0.pow(power)
    val fraction = rawStep / base
    val nice = when {
        fraction <= 1.2 -> 1.0
        fraction <= 2.4 -> 2.0
        fraction <= 5.5 -> 5.0
        else -> 10.0
    }
    return nice * base
}

fun formatAxisTick(value: Double, step: Double): String {
    val clean = if (abs(value) < step * 1e-6) 0.0 else value
    if (clean == 0.0) return "0"
    val absVal = abs(clean)
    if (absVal >= 1e5 || (absVal > 0 && absVal < 1e-4)) {
        val exp = floor(log10(absVal)).toInt()
        val mantissa = clean / 10.0.pow(exp)
        val mRounded = round(mantissa * 100.0) / 100.0
        val mStr = if (abs(mRounded - round(mRounded)) < 1e-6) round(mRounded).toInt().toString() else mRounded.toString()
        return "${mStr}e$exp"
    }
    val decimals = (-floor(log10(step)).toInt()).coerceIn(0, 6)
    val factor = 10.0.pow(decimals)
    val rounded = round(clean * factor) / factor
    if (decimals == 0 || abs(rounded - round(rounded)) < 1e-7) {
        return round(rounded).toLong().toString()
    }
    var s = rounded.toString()
    val dot = s.indexOf('.')
    if (dot >= 0) {
        val end = min(s.length, dot + 1 + decimals)
        s = s.substring(0, end).trimEnd('0').trimEnd('.')
    }
    return s
}

fun shouldBreakCurveSegment(
    x0: Double,
    y0: Double,
    x1: Double,
    y1: Double,
    yScale: Float,
    canvasHeight: Float,
    maxDx: Double
): Boolean {
    if (!x0.isFinite() || !y0.isFinite() || !x1.isFinite() || !y1.isFinite()) return true
    if (maxDx > 0 && abs(x1 - x0) > maxDx) return true
    val dyPx = abs(y1 - y0) * yScale
    // Detect vertical asymptote sign flip (e.g. tan(x), 1/x)
    if ((y0 > 0 && y1 < 0 || y0 < 0 && y1 > 0) && dyPx > canvasHeight * 0.72f) return true
    return dyPx > canvasHeight * 2.5f
}

fun findNearestTracePoint(
    items: List<PlotItem>,
    worldX: Double,
    worldY: Double,
    xScale: Float,
    yScale: Float,
    preferredIndex: Int? = null
): TraceHit? {
    var bestHit: TraceHit? = null
    var bestDist = Float.MAX_VALUE

    items.forEachIndexed { idx, item ->
        if (preferredIndex != null && idx != preferredIndex) return@forEachIndexed
        val label = item.label.ifBlank {
            when (item) {
                is PlotItem.Curve2D -> item.expr.ifBlank { "f${idx + 1}(${item.variable})" }
                is PlotItem.Circle2D -> "circle"
                is PlotItem.Point2D -> "point"
                else -> "data ${idx + 1}"
            }
        }
        when (item) {
            is PlotItem.Curve2D -> {
                for ((px, py) in item.points) {
                    val dist = hypot(((px - worldX) * xScale).toFloat(), ((py - worldY) * yScale).toFloat())
                    if (dist < bestDist) {
                        bestDist = dist
                        bestHit = TraceHit(idx, px, py, label)
                    }
                }
            }
            is PlotItem.Scatter2D -> {
                for ((px, py) in item.points) {
                    val dist = hypot(((px - worldX) * xScale).toFloat(), ((py - worldY) * yScale).toFloat())
                    if (dist < bestDist) {
                        bestDist = dist
                        bestHit = TraceHit(idx, px, py, label)
                    }
                }
            }
            is PlotItem.Point2D -> {
                val dist = hypot(((item.x - worldX) * xScale).toFloat(), ((item.y - worldY) * yScale).toFloat())
                if (dist < bestDist) {
                    bestDist = dist
                    bestHit = TraceHit(idx, item.x, item.y, label)
                }
            }
            is PlotItem.Circle2D -> {
                val angle = kotlin.math.atan2(worldY - item.cy, worldX - item.cx)
                val px = item.cx + item.r * cos(angle)
                val py = item.cy + item.r * sin(angle)
                val dist = hypot(((px - worldX) * xScale).toFloat(), ((py - worldY) * yScale).toFloat())
                if (dist < bestDist) {
                    bestDist = dist
                    bestHit = TraceHit(idx, px, py, label)
                }
            }
            else -> Unit
        }
    }
    return bestHit
}

data class Projected3D(val sx: Float, val sy: Float, val depth: Double)

fun projectPoint3D(
    x: Double,
    y: Double,
    z: Double,
    cx: Double,
    cy: Double,
    cz: Double,
    rx: Float,
    rz: Float,
    zScaleFactor: Double
): Projected3D {
    val dx = x - cx
    val dy = y - cy
    val dz = (z - cz) * zScaleFactor
    val cosZ = cos(rz.toDouble())
    val sinZ = sin(rz.toDouble())
    val cosX = cos(rx.toDouble())
    val sinX = sin(rx.toDouble())
    val x1 = dx * cosZ - dy * sinZ
    val y1 = dx * sinZ + dy * cosZ
    val y2 = y1 * cosX - dz * sinX
    val zDepth = y1 * sinX + dz * cosX
    return Projected3D(x1.toFloat(), (-y2).toFloat(), zDepth)
}
