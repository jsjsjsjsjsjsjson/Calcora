package dev.libchara.calcora.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.libchara.calcora.R
import dev.libchara.calcora.engine.GiacEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

private val curveColors = listOf(
    Color(0xFF58A6FF), Color(0xFF3FB950), Color(0xFFF0883E),
    Color(0xFFD2A8FF), Color(0xFFFF7B72), Color(0xFF79C0FF),
    Color(0xFFA5D6FF), Color(0xFF56D364)
)

@Composable
fun PlotOverlay(plotData: String, visible: Boolean, onDismiss: () -> Unit) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 }
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures(onTap = {}) }
            )
            PlotContent(plotData = plotData, onDismiss = onDismiss)
        }
    }
}

@Composable
fun PlotPreviewCard(
    plotData: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val items = remember(plotData) { parsePlotData(plotData) }
    val is3D = items.any { it is PlotItem.Surface3D || it is PlotItem.Curve3D || it is PlotItem.Segment3D || it is PlotItem.Point3D }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(118.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceVariant.copy(alpha = 0.55f),
        tonalElevation = 2.dp
    ) {
        Column {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .background(colors.surfaceVariant.copy(alpha = 0.35f))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                if (items.isEmpty()) return@Canvas
                val axisColor = colors.onSurfaceVariant.copy(alpha = 0.55f)
                if (is3D) {
                    draw3DScene(
                        items = items,
                        origin = Offset(size.width / 2f, size.height / 2f),
                        zoom = 1f,
                        canvasMinDim = min(size.width, size.height),
                        rx = -0.58f,
                        rz = 0.78f,
                        showGrid = false,
                        axisColor = axisColor,
                        labelPaint = null
                    )
                } else {
                    val vp = computeInitial2DViewport(items, size.width, size.height)
                    val origin = Offset(
                        size.width / 2f - (vp.centerX * vp.xScale).toFloat(),
                        size.height / 2f + (vp.centerY * vp.yScale).toFloat()
                    )
                    val viewXMin = -origin.x / vp.xScale
                    val viewXMax = (size.width - origin.x) / vp.xScale
                    val viewYMin = (origin.y - size.height) / vp.yScale
                    val viewYMax = origin.y / vp.yScale
                    if (0.0 in viewYMin..viewYMax) {
                        drawLine(axisColor, Offset(0f, origin.y), Offset(size.width, origin.y), strokeWidth = 1f)
                    }
                    if (0.0 in viewXMin..viewXMax) {
                        drawLine(axisColor, Offset(origin.x, 0f), Offset(origin.x, size.height), strokeWidth = 1f)
                    }
                    items.forEachIndexed { index, item ->
                        val color = curveColors[index % curveColors.size]
                        draw2DItem(item, origin, vp.xScale, vp.yScale, color, labelPaint = null, strokeWidth = 2.6f)
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.plot_preview),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurface
                )
                Text(
                    text = stringResource(R.string.btn_view_plot) + "  ›",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.primary
                )
            }
        }
    }
}

@Composable
private fun PlotContent(plotData: String, onDismiss: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val baseItems = remember(plotData) { parsePlotData(plotData) }
    var resampledCurves by remember(plotData) { mutableStateOf<Map<Int, List<Pair<Double, Double>>>>(emptyMap()) }
    val items = remember(baseItems, resampledCurves) {
        baseItems.mapIndexed { idx, item ->
            val updated = resampledCurves[idx]
            if (item is PlotItem.Curve2D && updated != null && updated.isNotEmpty()) {
                item.copy(points = updated)
            } else item
        }
    }

    val is3D = remember(baseItems) {
        baseItems.any { it is PlotItem.Surface3D || it is PlotItem.Curve3D || it is PlotItem.Segment3D || it is PlotItem.Point3D }
    }

    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var fittedOnce by remember(plotData) { mutableStateOf(false) }

    // 2D viewport state
    var centerX by remember { mutableStateOf(0.0) }
    var centerY by remember { mutableStateOf(0.0) }
    var xScale by remember { mutableFloatStateOf(42f) }
    var yScale by remember { mutableFloatStateOf(42f) }
    var lockAspect by remember { mutableStateOf(true) }

    // Interactive trace state
    var traceMode by remember { mutableStateOf(false) }
    var traceHit by remember { mutableStateOf<TraceHit?>(null) }
    var traceCurveFilter by remember { mutableIntStateOf(-1) }

    // 3D camera state
    var zoom3D by remember { mutableFloatStateOf(1f) }
    var pan3DX by remember { mutableFloatStateOf(0f) }
    var pan3DY by remember { mutableFloatStateOf(0f) }
    var rotX by remember { mutableFloatStateOf(-0.58f) }
    var rotZ by remember { mutableFloatStateOf(0.78f) }
    var showGrid by remember { mutableStateOf(true) }

    fun fitToData() {
        if (is3D) {
            zoom3D = 1f
            pan3DX = 0f
            pan3DY = 0f
            rotX = -0.58f
            rotZ = 0.78f
        } else if (canvasSize.width > 0 && canvasSize.height > 0) {
            val vp = computeInitial2DViewport(baseItems, canvasSize.width.toFloat(), canvasSize.height.toFloat())
            centerX = vp.centerX
            centerY = vp.centerY
            xScale = vp.xScale
            yScale = vp.yScale
            lockAspect = vp.lockAspect
            traceHit = null
        }
    }

    fun zoomBy(factor: Float) {
        if (is3D) {
            zoom3D = (zoom3D * factor).coerceIn(0.25f, 8f)
        } else {
            xScale = (xScale * factor).coerceIn(1e-3f, 20000f)
            yScale = if (lockAspect) xScale else (yScale * factor).coerceIn(1e-3f, 20000f)
        }
    }

    LaunchedEffect(canvasSize, baseItems) {
        if (!fittedOnce && canvasSize.width > 0 && canvasSize.height > 0 && !is3D) {
            fitToData()
            fittedOnce = true
        }
    }

    // Adaptive background resampling when panning or zooming explicit 2D curves
    LaunchedEffect(baseItems, centerX, xScale, canvasSize.width) {
        if (is3D || canvasSize.width <= 0) return@LaunchedEffect
        val halfSpan = (canvasSize.width * 0.5f / xScale).toDouble()
        val viewMin = centerX - halfSpan * 1.15
        val viewMax = centerX + halfSpan * 1.15
        val viewSpan = viewMax - viewMin
        if (!viewMin.isFinite() || !viewMax.isFinite() || viewSpan <= 0.0) return@LaunchedEffect

        val resampleTargets = baseItems.mapIndexedNotNull { idx, item ->
            if (item is PlotItem.Curve2D && item.expr.isNotBlank()) {
                val origSpan = (item.xmaxVal - item.xminVal).coerceAtLeast(1e-6)
                val needsResample = viewMin < item.xminVal - origSpan * 0.02 ||
                    viewMax > item.xmaxVal + origSpan * 0.02 ||
                    viewSpan < origSpan * 0.65
                if (needsResample) idx to item else null
            } else null
        }
        if (resampleTargets.isEmpty()) return@LaunchedEffect
        delay(120)

        val sampled = withContext(Dispatchers.Default) {
            buildMap {
                resampleTargets.forEach { (idx, curve) ->
                    val pts = GiacEngine.plotSampleNullable(curve.expr, curve.variable, viewMin, viewMax, 420)
                    if (pts.count { it.second != null } >= 2) {
                        put(idx, pts.map { (x, y) -> x to (y ?: Double.NaN) })
                    }
                }
            }
        }
        if (sampled.isNotEmpty()) {
            resampledCurves = resampledCurves + sampled
        }
    }

    val summaryLabel = when {
        items.isEmpty() -> stringResource(R.string.plot_empty)
        is3D -> {
            val surf = items.filterIsInstance<PlotItem.Surface3D>().firstOrNull()
            if (surf != null) "3D · ${surf.nx}×${surf.ny}" else "3D · ${items.size}"
        }
        items.size == 1 && items[0] is PlotItem.Scatter2D ->
            "scatter · ${(items[0] as PlotItem.Scatter2D).points.size} pts"
        else -> {
            val total = items.sumOf {
                when (it) {
                    is PlotItem.Curve2D -> it.points.size
                    is PlotItem.Scatter2D -> it.points.size
                    is PlotItem.Polygon2D -> it.points.size
                    else -> 1
                }
            }
            "${items.size} · $total pts"
        }
    }

    val tickTextPx = with(density) { 10.5.sp.toPx() }
    val tickPaint = remember(tickTextPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = tickTextPx
            typeface = Typeface.create("monospace", Typeface.NORMAL)
        }
    }
    val tickMetrics = remember(tickPaint) { tickPaint.fontMetrics }
    val labelTextPx = with(density) { 12.sp.toPx() }
    val pointLabelPaint = remember(labelTextPx) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = labelTextPx
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        // Clean, balanced header bar (trace toggle + close; canvas tools live in floating dock)
        Surface(
            color = colors.surface.copy(alpha = 0.85f),
            tonalElevation = 2.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                    Text(
                        text = summaryLabel,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (is3D) stringResource(R.string.plot_hint_3d) else stringResource(R.string.plot_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!is3D && items.isNotEmpty()) {
                        FilterChip(
                            selected = traceMode,
                            onClick = {
                                traceMode = !traceMode
                                if (!traceMode) traceHit = null
                            },
                            label = { Text(stringResource(R.string.btn_trace), fontSize = 12.sp, maxLines = 1) },
                            shape = RoundedCornerShape(10.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colors.primary,
                                selectedLabelColor = colors.onPrimary
                            )
                        )
                    }
                    FilledIconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(34.dp),
                        shape = CircleShape
                    ) {
                        Text("✕", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }

        // Primary graph canvas area
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.surfaceVariant.copy(alpha = 0.24f))
                    .onSizeChanged { canvasSize = it }
                    .pointerInput(is3D, traceMode, lockAspect, items) {
                        if (!is3D && traceMode) {
                            detectDragGestures(
                                onDragStart = { pos ->
                                    val originX = size.width / 2f - (centerX * xScale).toFloat()
                                    val originY = size.height / 2f + (centerY * yScale).toFloat()
                                    val wx = ((pos.x - originX) / xScale).toDouble()
                                    val wy = ((originY - pos.y) / yScale).toDouble()
                                    val filter = traceCurveFilter.takeIf { it in items.indices }
                                    traceHit = findNearestTracePoint(items, wx, wy, xScale, yScale, filter)
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    val pos = change.position
                                    val originX = size.width / 2f - (centerX * xScale).toFloat()
                                    val originY = size.height / 2f + (centerY * yScale).toFloat()
                                    val wx = ((pos.x - originX) / xScale).toDouble()
                                    val wy = ((originY - pos.y) / yScale).toDouble()
                                    val filter = traceCurveFilter.takeIf { it in items.indices }
                                    traceHit = findNearestTracePoint(items, wx, wy, xScale, yScale, filter)
                                }
                            )
                        } else {
                            detectTransformGestures { centroid, pan, zoom, _ ->
                                if (is3D) {
                                    val oldZoom = zoom3D
                                    zoom3D = (zoom3D * zoom).coerceIn(0.25f, 8f)
                                    if (zoom != 1f) {
                                        val hw = size.width / 2f
                                        val hh = size.height / 2f
                                        pan3DX = centroid.x - hw - (centroid.x - hw - pan3DX) * zoom3D / oldZoom + pan.x
                                        pan3DY = centroid.y - hh - (centroid.y - hh - pan3DY) * zoom3D / oldZoom + pan.y
                                    } else {
                                        rotZ += pan.x * 0.01f
                                        rotX = (rotX + pan.y * 0.01f).coerceIn(-PI.toFloat() * 0.95f, PI.toFloat() * 0.95f)
                                    }
                                } else {
                                    val oldX = xScale
                                    val oldY = yScale
                                    val newX = (xScale * zoom).coerceIn(1e-3f, 20000f)
                                    val newY = (yScale * zoom).coerceIn(1e-3f, 20000f)
                                    val hw = size.width / 2f
                                    val hh = size.height / 2f
                                    val wxBefore = centerX + (centroid.x - hw) / oldX
                                    val wyBefore = centerY - (centroid.y - hh) / oldY
                                    xScale = newX
                                    yScale = if (lockAspect) newX else newY
                                    centerX = wxBefore - (centroid.x + pan.x - hw) / xScale
                                    centerY = wyBefore + (centroid.y + pan.y - hh) / yScale
                                }
                            }
                        }
                    }
                    .pointerInput(is3D, traceMode, items) {
                        if (!is3D && traceMode) {
                            detectTapGestures { pos ->
                                val originX = size.width / 2f - (centerX * xScale).toFloat()
                                val originY = size.height / 2f + (centerY * yScale).toFloat()
                                val wx = ((pos.x - originX) / xScale).toDouble()
                                val wy = ((originY - pos.y) / yScale).toDouble()
                                val filter = traceCurveFilter.takeIf { it in items.indices }
                                traceHit = findNearestTracePoint(items, wx, wy, xScale, yScale, filter)
                            }
                        }
                    }
            ) {
                val axisColor = colors.onSurfaceVariant
                val gridColor = colors.outline.copy(alpha = 0.24f)
                val minorGridColor = colors.outline.copy(alpha = 0.10f)
                val labelColor = colors.onSurfaceVariant.copy(alpha = 0.92f)
                val haloBgColor = colors.background.copy(alpha = 0.80f)
                tickPaint.color = labelColor.toArgbCompat()
                pointLabelPaint.color = colors.onSurface.toArgbCompat()

                if (is3D) {
                    draw3DScene(
                        items = items,
                        origin = Offset(size.width / 2f + pan3DX, size.height / 2f + pan3DY),
                        zoom = zoom3D,
                        canvasMinDim = min(size.width, size.height),
                        rx = rotX,
                        rz = rotZ,
                        showGrid = showGrid,
                        axisColor = axisColor,
                        labelPaint = tickPaint
                    )
                } else {
                    val origin = Offset(
                        size.width / 2f - (centerX * xScale).toFloat(),
                        size.height / 2f + (centerY * yScale).toFloat()
                    )
                    val viewXMin = (-origin.x / xScale).toDouble()
                    val viewXMax = ((size.width - origin.x) / xScale).toDouble()
                    val viewYMin = ((origin.y - size.height) / yScale).toDouble()
                    val viewYMax = (origin.y / yScale).toDouble()

                    val xStep = computeNiceGridStep(viewXMax - viewXMin, size.width)
                    val yStep = computeNiceGridStep(viewYMax - viewYMin, size.height)

                    if (showGrid) {
                        val xMinor = xStep / 4.0
                        val yMinor = yStep / 4.0
                        var xm = floor(viewXMin / xMinor) * xMinor
                        while (xm <= viewXMax) {
                            val px = origin.x + (xm * xScale).toFloat()
                            drawLine(minorGridColor, Offset(px, 0f), Offset(px, size.height), strokeWidth = 0.6f)
                            xm += xMinor
                        }
                        var ym = floor(viewYMin / yMinor) * yMinor
                        while (ym <= viewYMax) {
                            val py = origin.y - (ym * yScale).toFloat()
                            drawLine(minorGridColor, Offset(0f, py), Offset(size.width, py), strokeWidth = 0.6f)
                            ym += yMinor
                        }

                        var xg = floor(viewXMin / xStep) * xStep
                        while (xg <= viewXMax) {
                            val px = origin.x + (xg * xScale).toFloat()
                            drawLine(gridColor, Offset(px, 0f), Offset(px, size.height), strokeWidth = 1.0f)
                            xg += xStep
                        }
                        var yg = floor(viewYMin / yStep) * yStep
                        while (yg <= viewYMax) {
                            val py = origin.y - (yg * yScale).toFloat()
                            drawLine(gridColor, Offset(0f, py), Offset(size.width, py), strokeWidth = 1.0f)
                            yg += yStep
                        }
                    }

                    // Axes + perpendicular tick marks
                    val tickLen = 3.5.dp.toPx()
                    val xAxisVisible = origin.y in 0f..size.height
                    val yAxisVisible = origin.x in 0f..size.width
                    if (xAxisVisible) {
                        drawLine(axisColor, Offset(0f, origin.y), Offset(size.width, origin.y), strokeWidth = 1.8f)
                    }
                    if (yAxisVisible) {
                        drawLine(axisColor, Offset(origin.x, 0f), Offset(origin.x, size.height), strokeWidth = 1.8f)
                    }

                    // Geometry & Curves
                    items.forEachIndexed { idx, item ->
                        draw2DItem(
                            item = item,
                            origin = origin,
                            xScale = xScale,
                            yScale = yScale,
                            color = curveColors[idx % curveColors.size],
                            labelPaint = pointLabelPaint,
                            strokeWidth = 3.5f
                        )
                    }

                    // Density-aware axis tick labels with clearance & background halos (never overlap axes)
                    val fm = tickMetrics
                    val ascentPx = -fm.ascent
                    val descentPx = fm.descent
                    val textH = (ascentPx + descentPx).coerceAtLeast(10f)
                    val labelPad = 4.dp.toPx()
                    val haloPadH = 3.dp.toPx()
                    val haloPadV = 1.dp.toPx()
                    val edgePad = 4.dp.toPx()
                    val haloRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())

                    val placeXBelow = if (xAxisVisible) {
                        origin.y + tickLen + labelPad + textH <= size.height - edgePad
                    } else {
                        origin.y < 0f
                    }
                    val xAxisRefY = when {
                        xAxisVisible -> origin.y
                        origin.y < 0f -> 0f
                        else -> size.height
                    }
                    val xBaselineY = if (placeXBelow) {
                        xAxisRefY + tickLen + labelPad + ascentPx
                    } else {
                        xAxisRefY - tickLen - labelPad - descentPx
                    }

                    data class PendingTickLabel(
                        val text: String,
                        val drawX: Float,
                        val baselineY: Float,
                        val width: Float
                    )
                    val pendingLabels = mutableListOf<PendingTickLabel>()

                    var xg = ceil(viewXMin / xStep) * xStep
                    var lastXRight = Float.NEGATIVE_INFINITY
                    while (xg <= viewXMax) {
                        if (abs(xg) > xStep * 1e-4) {
                            val px = origin.x + (xg * xScale).toFloat()
                            if (xAxisVisible && px in edgePad..(size.width - edgePad)) {
                                drawLine(
                                    axisColor,
                                    Offset(px, origin.y - tickLen),
                                    Offset(px, origin.y + tickLen),
                                    strokeWidth = 1.4f
                                )
                            }
                            val text = formatAxisTick(xg, xStep)
                            val w = tickPaint.measureText(text)
                            val drawX = px - w * 0.5f
                            val avoidOriginOverlap = !yAxisVisible || abs(px - origin.x) > w * 0.65f + 10.dp.toPx()
                            if (avoidOriginOverlap &&
                                drawX >= edgePad &&
                                drawX + w <= size.width - edgePad &&
                                drawX > lastXRight + 8.dp.toPx()
                            ) {
                                pendingLabels += PendingTickLabel(text, drawX, xBaselineY, w)
                                lastXRight = drawX + w
                            }
                        }
                        xg += xStep
                    }

                    val yAxisRefX = when {
                        yAxisVisible -> origin.x
                        origin.x < 0f -> 0f
                        else -> size.width
                    }
                    var yg = ceil(viewYMin / yStep) * yStep
                    while (yg <= viewYMax) {
                        if (abs(yg) > yStep * 1e-4) {
                            val py = origin.y - (yg * yScale).toFloat()
                            if (yAxisVisible && py in edgePad..(size.height - edgePad)) {
                                drawLine(
                                    axisColor,
                                    Offset(origin.x - tickLen, py),
                                    Offset(origin.x + tickLen, py),
                                    strokeWidth = 1.4f
                                )
                            }
                            val text = formatAxisTick(yg, yStep)
                            val w = tickPaint.measureText(text)
                            val placeYLeft = if (yAxisVisible) {
                                origin.x - tickLen - labelPad - w >= edgePad
                            } else {
                                origin.x > size.width
                            }
                            val drawX = if (placeYLeft) {
                                yAxisRefX - tickLen - labelPad - w
                            } else {
                                yAxisRefX + tickLen + labelPad
                            }
                            val baselineY = py + (ascentPx - descentPx) * 0.5f
                            val topY = baselineY - ascentPx
                            val avoidOriginOverlap = !xAxisVisible || abs(py - origin.y) > textH + 6.dp.toPx()
                            if (avoidOriginOverlap &&
                                topY >= edgePad &&
                                topY + textH <= size.height - edgePad &&
                                drawX >= edgePad &&
                                drawX + w <= size.width - edgePad
                            ) {
                                pendingLabels += PendingTickLabel(text, drawX, baselineY, w)
                            }
                        }
                        yg += yStep
                    }

                    if (xAxisVisible && yAxisVisible) {
                        val zeroW = tickPaint.measureText("0")
                        val zeroX = if (origin.x - tickLen - labelPad - zeroW >= edgePad) {
                            origin.x - tickLen - labelPad - zeroW
                        } else {
                            origin.x + tickLen + labelPad
                        }
                        val zeroBaselineY = if (origin.y + tickLen + labelPad + textH <= size.height - edgePad) {
                            origin.y + tickLen + labelPad + ascentPx
                        } else {
                            origin.y - tickLen - labelPad - descentPx
                        }
                        if (zeroX >= edgePad && zeroX + zeroW <= size.width - edgePad) {
                            pendingLabels += PendingTickLabel("0", zeroX, zeroBaselineY, zeroW)
                        }
                    }

                    pendingLabels.forEach { lbl ->
                        drawRoundRect(
                            color = haloBgColor,
                            topLeft = Offset(lbl.drawX - haloPadH, lbl.baselineY - ascentPx - haloPadV),
                            size = Size(lbl.width + haloPadH * 2f, textH + haloPadV * 2f),
                            cornerRadius = haloRadius
                        )
                    }
                    drawIntoCanvas { composeCanvas ->
                        val canvas = composeCanvas.nativeCanvas
                        pendingLabels.forEach { lbl ->
                            canvas.drawText(lbl.text, lbl.drawX, lbl.baselineY, tickPaint)
                        }
                    }

                    // Trace crosshair
                    traceHit?.let { hit ->
                        val hx = origin.x + (hit.x * xScale).toFloat()
                        val hy = origin.y - (hit.y * yScale).toFloat()
                        val hitColor = curveColors[hit.itemIndex % curveColors.size]
                        drawLine(hitColor.copy(alpha = 0.55f), Offset(hx, 0f), Offset(hx, size.height), strokeWidth = 1.2f)
                        drawLine(hitColor.copy(alpha = 0.55f), Offset(0f, hy), Offset(size.width, hy), strokeWidth = 1.2f)
                        drawCircle(Color.White, 7f, Offset(hx, hy))
                        drawCircle(hitColor, 5f, Offset(hx, hy))
                    }
                }
            }

            // Trace readout HUD
            traceHit?.let { hit ->
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp)
                        .clickable {
                            if (items.size > 1) {
                                traceCurveFilter = if (traceCurveFilter < 0) 0 else (traceCurveFilter + 1) % items.size
                                traceHit = findNearestTracePoint(
                                    items,
                                    hit.x,
                                    hit.y,
                                    xScale,
                                    yScale,
                                    traceCurveFilter
                                )
                            }
                        },
                    shape = RoundedCornerShape(12.dp),
                    color = colors.surface.copy(alpha = 0.92f),
                    tonalElevation = 4.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            Modifier
                                .size(9.dp)
                                .background(curveColors[hit.itemIndex % curveColors.size], CircleShape)
                        )
                        Text(
                            text = "${hit.label}  (${formatAxisTick(hit.x, 0.001)}, ${formatAxisTick(hit.y, 0.001)})",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurface
                        )
                    }
                }
            }

            // Floating canvas control dock (bottom-end)
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp),
                shape = RoundedCornerShape(16.dp),
                color = colors.surface.copy(alpha = 0.92f),
                tonalElevation = 4.dp,
                border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    CanvasDockButton("+") { zoomBy(1.3f) }
                    CanvasDockButton("−") { zoomBy(1f / 1.3f) }
                    CanvasDockButton(stringResource(R.string.btn_fit)) { fitToData() }
                    if (!is3D) {
                        CanvasDockButton(
                            text = if (lockAspect) stringResource(R.string.btn_aspect_equal) else stringResource(R.string.btn_aspect_auto),
                            active = lockAspect
                        ) {
                            lockAspect = !lockAspect
                            if (lockAspect) {
                                val avg = (xScale + yScale) * 0.5f
                                xScale = avg
                                yScale = avg
                            }
                        }
                    }
                    CanvasDockButton(
                        text = if (showGrid) stringResource(R.string.btn_grid) else stringResource(R.string.btn_no_grid),
                        active = showGrid
                    ) {
                        showGrid = !showGrid
                    }
                }
            }

            // Legend strip at bottom-start (lifted clear of floating control dock)
            val legendItems = remember(items) {
                items.mapIndexedNotNull { idx, item ->
                    val name = item.label.ifBlank {
                        when (item) {
                            is PlotItem.Curve2D -> item.expr.ifBlank { "f${idx + 1}(${item.variable})" }
                            is PlotItem.Surface3D -> item.expr.ifBlank { "z(${item.var1},${item.var2})" }
                            else -> ""
                        }
                    }
                    if (name.isBlank()) null else idx to name
                }.take(5)
            }
            if (legendItems.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 10.dp, bottom = 58.dp, end = 10.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    legendItems.forEach { (idx, name) ->
                        val c = curveColors[idx % curveColors.size]
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.surface.copy(alpha = 0.88f),
                            tonalElevation = 2.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(Modifier.size(8.dp).background(c, CircleShape))
                                Text(name, fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = colors.onSurface)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CanvasDockButton(
    text: String,
    active: Boolean = false,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (active) colors.primaryContainer.copy(alpha = 0.85f) else Color.Transparent
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            color = if (active) colors.onPrimaryContainer else colors.onSurface,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
        )
    }
}

private fun DrawScope.draw2DItem(
    item: PlotItem,
    origin: Offset,
    xScale: Float,
    yScale: Float,
    color: Color,
    labelPaint: Paint?,
    strokeWidth: Float
) {
    fun toPx(x: Double, y: Double) = Offset(
        origin.x + (x * xScale).toFloat(),
        origin.y - (y * yScale).toFloat()
    )

    when (item) {
        is PlotItem.Curve2D -> {
            if (item.points.isEmpty()) return
            val path = Path()
            var started = false
            var prevX = Double.NaN
            var prevY = Double.NaN
            val spanX = if (item.xmaxVal > item.xminVal) item.xmaxVal - item.xminVal else 20.0
            val maxDx = (spanX / item.points.size.coerceAtLeast(1)) * 4.5
            for ((x, y) in item.points) {
                if (!x.isFinite() || !y.isFinite()) {
                    started = false
                    prevX = Double.NaN
                    prevY = Double.NaN
                    continue
                }
                val p = toPx(x, y)
                val inBounds = p.y in -size.height * 2f..size.height * 3f
                val shouldBreak = !inBounds || (started && shouldBreakCurveSegment(prevX, prevY, x, y, yScale, size.height, maxDx))
                if (shouldBreak) {
                    started = false
                } else if (!started) {
                    path.moveTo(p.x, p.y)
                    started = true
                } else {
                    path.lineTo(p.x, p.y)
                }
                if (inBounds) {
                    prevX = x
                    prevY = y
                } else {
                    started = false
                }
            }
            drawPath(path, color, style = Stroke(width = strokeWidth))
        }
        is PlotItem.Circle2D -> {
            val steps = 120
            val aSpan = item.a2 - item.a1
            val path = Path()
            for (i in 0..steps) {
                val theta = item.a1 + aSpan * i / steps
                val p = toPx(item.cx + item.r * cos(theta), item.cy + item.r * sin(theta))
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            drawPath(path, color, style = Stroke(width = strokeWidth))
        }
        is PlotItem.Segment2D -> {
            val p0 = toPx(item.x0, item.y0)
            val p1 = toPx(item.x1, item.y1)
            val dx = p1.x - p0.x
            val dy = p1.y - p0.y
            val len = hypot(dx, dy)
            if (len < 1e-3f) return
            when (item.kind) {
                "line" -> {
                    val scale = max(size.width, size.height) * 2f / len
                    drawLine(
                        color,
                        Offset(p0.x - dx * scale, p0.y - dy * scale),
                        Offset(p0.x + dx * scale, p0.y + dy * scale),
                        strokeWidth = strokeWidth * 0.85f
                    )
                }
                "ray" -> {
                    val scale = max(size.width, size.height) * 2f / len
                    drawLine(color, p0, Offset(p0.x + dx * scale, p0.y + dy * scale), strokeWidth = strokeWidth * 0.85f)
                }
                "vector" -> {
                    drawLine(color, p0, p1, strokeWidth = strokeWidth)
                    val angle = atan2(dy, dx)
                    val headLen = 14f
                    val a1 = angle + PI * 0.82
                    val a2 = angle - PI * 0.82
                    drawLine(color, p1, Offset(p1.x + headLen * cos(a1).toFloat(), p1.y + headLen * sin(a1).toFloat()), strokeWidth = strokeWidth)
                    drawLine(color, p1, Offset(p1.x + headLen * cos(a2).toFloat(), p1.y + headLen * sin(a2).toFloat()), strokeWidth = strokeWidth)
                }
                else -> drawLine(color, p0, p1, strokeWidth = strokeWidth)
            }
        }
        is PlotItem.Polygon2D -> {
            if (item.points.isEmpty()) return
            val path = Path()
            item.points.forEachIndexed { idx, (x, y) ->
                val p = toPx(x, y)
                if (idx == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            if (item.closed && item.points.size >= 3) path.close()
            if (item.filled) {
                drawPath(path, color.copy(alpha = 0.28f))
            }
            drawPath(path, color, style = Stroke(width = strokeWidth * 0.85f))
        }
        is PlotItem.Point2D -> {
            val p = toPx(item.x, item.y)
            drawCircle(color, strokeWidth * 1.8f, p)
            if (labelPaint != null && item.label.isNotBlank()) {
                drawIntoCanvas { it.nativeCanvas.drawText(item.label, p.x + 8f, p.y - 8f, labelPaint) }
            }
        }
        is PlotItem.Scatter2D -> {
            if (item.points.isEmpty()) return
            for ((x, y) in item.points) {
                val p = toPx(x, y)
                if (p.y in -size.height * 2f..size.height * 3f) {
                    drawCircle(color, 5f, p)
                }
            }
            if (item.points.size > 1) {
                val path = Path()
                var started = false
                for ((x, y) in item.points) {
                    val p = toPx(x, y)
                    if (p.y !in -size.height * 2f..size.height * 3f) started = false
                    else if (!started) { path.moveTo(p.x, p.y); started = true }
                    else path.lineTo(p.x, p.y)
                }
                drawPath(path, color.copy(alpha = 0.42f), style = Stroke(width = 1.6f))
            }
        }
        else -> Unit
    }
}

private sealed interface Drawable3D {
    val depth: Double
    data class Quad(
        override val depth: Double,
        val p00: Offset, val p10: Offset, val p11: Offset, val p01: Offset,
        val fill: Color, val stroke: Color?
    ) : Drawable3D
    data class Segment(
        override val depth: Double,
        val a: Offset, val b: Offset, val color: Color, val width: Float
    ) : Drawable3D
    data class Dot(
        override val depth: Double,
        val p: Offset, val color: Color, val radius: Float, val label: String
    ) : Drawable3D
}

private fun DrawScope.draw3DScene(
    items: List<PlotItem>,
    origin: Offset,
    zoom: Float,
    canvasMinDim: Float,
    rx: Float,
    rz: Float,
    showGrid: Boolean,
    axisColor: Color,
    labelPaint: Paint?
) {
    // Compute unified 3D bounding box across all 3D items
    var xMin = Double.MAX_VALUE; var xMax = -Double.MAX_VALUE
    var yMin = Double.MAX_VALUE; var yMax = -Double.MAX_VALUE
    var zMin = Double.MAX_VALUE; var zMax = -Double.MAX_VALUE

    fun include(x: Double, y: Double, z: Double) {
        if (x < xMin) xMin = x; if (x > xMax) xMax = x
        if (y < yMin) yMin = y; if (y > yMax) yMax = y
        if (z < zMin) zMin = z; if (z > zMax) zMax = z
    }

    items.forEach { item ->
        when (item) {
            is PlotItem.Surface3D -> {
                include(item.xminVal, item.yminVal, item.zMin)
                include(item.xmaxVal, item.ymaxVal, item.zMax)
            }
            is PlotItem.Curve3D -> item.points.forEach { include(it.first, it.second, it.third) }
            is PlotItem.Segment3D -> {
                include(item.p0.first, item.p0.second, item.p0.third)
                include(item.p1.first, item.p1.second, item.p1.third)
            }
            is PlotItem.Point3D -> include(item.x, item.y, item.z)
            else -> Unit
        }
    }
    if (xMin == Double.MAX_VALUE) return

    val xSpan = (xMax - xMin).coerceAtLeast(1e-4)
    val ySpan = (yMax - yMin).coerceAtLeast(1e-4)
    val zSpan = (zMax - zMin).coerceAtLeast(1e-4)
    val xySpan = max(xSpan, ySpan)
    // Normalize vertical Z exaggeration if Z range is much larger/smaller than XY
    val zScaleFactor = (xySpan / zSpan).coerceIn(0.15, 2.5)
    val cx = (xMin + xMax) * 0.5
    val cy = (yMin + yMax) * 0.5
    val cz = (zMin + zMax) * 0.5
    val effectiveSpan = max(xySpan, zSpan * zScaleFactor)
    val baseScale = (canvasMinDim / effectiveSpan * 0.58).toFloat() * zoom

    fun proj(x: Double, y: Double, z: Double): Projected3D {
        val p = projectPoint3D(x, y, z, cx, cy, cz, rx, rz, zScaleFactor)
        return Projected3D(origin.x + p.sx * baseScale, origin.y + p.sy * baseScale, p.depth)
    }

    // Base grid on Z = zMin plane
    if (showGrid) {
        val gridAlpha = 0.16f
        val nDivs = 6
        for (i in 0..nDivs) {
            val t = i.toDouble() / nDivs
            val gx = xMin + t * xSpan
            val gy = yMin + t * ySpan
            val a1 = proj(gx, yMin, zMin); val b1 = proj(gx, yMax, zMin)
            val a2 = proj(xMin, gy, zMin); val b2 = proj(xMax, gy, zMin)
            drawLine(axisColor.copy(alpha = gridAlpha), Offset(a1.sx, a1.sy), Offset(b1.sx, b1.sy), strokeWidth = 0.8f)
            drawLine(axisColor.copy(alpha = gridAlpha), Offset(a2.sx, a2.sy), Offset(b2.sx, b2.sy), strokeWidth = 0.8f)
        }
    }

    // Collect all depth-sortable 3D primitives (true view-space Painter's algorithm)
    val drawables = mutableListOf<Drawable3D>()

    items.forEachIndexed { idx, item ->
        val itemColor = curveColors[idx % curveColors.size]
        when (item) {
            is PlotItem.Surface3D -> {
                val zS = (item.zMax - item.zMin).coerceAtLeast(1e-6)
                for (face in item.surfaceFaces) {
                    val t = ((face.cz - item.zMin) / zS).toFloat().coerceIn(0f, 1f)
                    val p00 = proj(face.x0, face.y0, face.z00)
                    val p10 = proj(face.x1, face.y0, face.z10)
                    val p01 = proj(face.x0, face.y1, face.z01)
                    val p11 = proj(face.x1, face.y1, face.z11)
                    val avgDepth = (p00.depth + p10.depth + p01.depth + p11.depth) * 0.25
                    val s = face.shade
                    // Smooth cool-to-warm height colormap with Lambert shading
                    val r = ((0.18f + t * 0.72f) * s).coerceIn(0f, 1f)
                    val g = ((0.38f + (1f - abs(t - 0.5f) * 1.6f) * 0.42f) * s).coerceIn(0f, 1f)
                    val b = ((0.88f - t * 0.65f) * s).coerceIn(0f, 1f)
                    drawables += Drawable3D.Quad(
                        depth = avgDepth,
                        p00 = Offset(p00.sx, p00.sy),
                        p10 = Offset(p10.sx, p10.sy),
                        p11 = Offset(p11.sx, p11.sy),
                        p01 = Offset(p01.sx, p01.sy),
                        fill = Color(r, g, b, 0.86f),
                        stroke = if (showGrid) Color.White.copy(alpha = 0.22f) else null
                    )
                }
            }
            is PlotItem.Curve3D -> {
                item.points.zipWithNext { a, b ->
                    val pa = proj(a.first, a.second, a.third)
                    val pb = proj(b.first, b.second, b.third)
                    drawables += Drawable3D.Segment(
                        depth = (pa.depth + pb.depth) * 0.5,
                        a = Offset(pa.sx, pa.sy),
                        b = Offset(pb.sx, pb.sy),
                        color = itemColor,
                        width = 3.2f
                    )
                }
            }
            is PlotItem.Segment3D -> {
                val pa = proj(item.p0.first, item.p0.second, item.p0.third)
                val pb = proj(item.p1.first, item.p1.second, item.p1.third)
                drawables += Drawable3D.Segment(
                    depth = (pa.depth + pb.depth) * 0.5,
                    a = Offset(pa.sx, pa.sy),
                    b = Offset(pb.sx, pb.sy),
                    color = itemColor,
                    width = 3.0f
                )
            }
            is PlotItem.Point3D -> {
                val p = proj(item.x, item.y, item.z)
                drawables += Drawable3D.Dot(p.depth, Offset(p.sx, p.sy), itemColor, 6f, item.label)
            }
            else -> Unit
        }
    }

    // Back-to-front rendering in view space (smaller depth = farther back in our right-handed projection)
    drawables.sortBy { it.depth }
    for (d in drawables) {
        when (d) {
            is Drawable3D.Quad -> {
                val path = Path().apply {
                    moveTo(d.p00.x, d.p00.y)
                    lineTo(d.p10.x, d.p10.y)
                    lineTo(d.p11.x, d.p11.y)
                    lineTo(d.p01.x, d.p01.y)
                    close()
                }
                drawPath(path, d.fill)
                d.stroke?.let { drawPath(path, it, style = Stroke(width = 0.8f)) }
            }
            is Drawable3D.Segment -> drawLine(d.color, d.a, d.b, strokeWidth = d.width)
            is Drawable3D.Dot -> {
                drawCircle(d.color, d.radius, d.p)
                if (labelPaint != null && d.label.isNotBlank()) {
                    drawIntoCanvas { it.nativeCanvas.drawText(d.label, d.p.x + 8f, d.p.y - 6f, labelPaint) }
                }
            }
        }
    }

    // 3D Axes & labels
    val axO = proj(0.0, 0.0, 0.0)
    val xEnd = proj(xMax * 1.12, 0.0, 0.0)
    val yEnd = proj(0.0, yMax * 1.12, 0.0)
    val zEnd = proj(0.0, 0.0, zMax * 1.12)
    val xCol = Color(0xFFFF7B72)
    val yCol = Color(0xFF3FB950)
    val zCol = Color(0xFF79C0FF)
    drawLine(xCol.copy(alpha = 0.85f), Offset(axO.sx, axO.sy), Offset(xEnd.sx, xEnd.sy), strokeWidth = 2.1f)
    drawLine(yCol.copy(alpha = 0.85f), Offset(axO.sx, axO.sy), Offset(yEnd.sx, yEnd.sy), strokeWidth = 2.1f)
    drawLine(zCol.copy(alpha = 0.85f), Offset(axO.sx, axO.sy), Offset(zEnd.sx, zEnd.sy), strokeWidth = 2.1f)

    if (labelPaint != null) {
        drawIntoCanvas { composeCanvas ->
            val canvas = composeCanvas.nativeCanvas
            canvas.drawText("X", xEnd.sx + 4f, xEnd.sy, labelPaint)
            canvas.drawText("Y", yEnd.sx + 4f, yEnd.sy, labelPaint)
            canvas.drawText("Z", zEnd.sx + 4f, zEnd.sy - 4f, labelPaint)
        }
    }
}

private fun Color.toArgbCompat(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt()
)
