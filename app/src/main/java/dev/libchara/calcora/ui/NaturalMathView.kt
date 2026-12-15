package dev.libchara.calcora.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.libchara.calcora.R
import dev.libchara.calcora.engine.EditCursor
import dev.libchara.calcora.engine.MathAstCodec
import dev.libchara.calcora.engine.MathEditorState
import dev.libchara.calcora.engine.MathNode
import dev.libchara.calcora.engine.MathSource
import dev.libchara.calcora.engine.NaturalMath
import dev.libchara.calcora.engine.applyImeDelta
import dev.libchara.calcora.engine.computeImeTextDelta
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

private const val IME_SENTINEL = "  "
private const val IME_BUFFER_RESET_LIMIT = 48

private class ImeEditorBridge(var current: MathEditorState) {
    var lastDispatched: MathEditorState? = null
}

private const val MAX_CANVAS_PX = 200_000f
private const val MAX_DISPLAY_TEXT_LEN = 1500
private const val MAX_AST_JSON_LEN = 65_536

private data class MathTypefaces(val regular: Typeface, val italic: Typeface)

private object MathFontHolder {
    var cached: MathTypefaces? = null
}

@Composable
private fun rememberMathTypefaces(): MathTypefaces {
    val existing = MathFontHolder.cached
    if (existing != null) return existing
    val context = LocalContext.current
    return remember {
        MathFontHolder.cached ?: MathTypefaces(
            regular = context.resources.getFont(R.font.ibm_plex_mono_regular),
            italic = context.resources.getFont(R.font.ibm_plex_mono_italic)
        ).also {
            MathFontHolder.cached = it
        }
    }
}

/**
 * Genuine 2-D structured math editor (HP Prime / Casio ClassWiz style).
 * Operates directly on [MathEditorState] with explicit slot carets and
 * interactive empty placeholder boxes (`□`).
 */
@Composable
fun NaturalMathEditor(
    state: MathEditorState,
    onStateChange: (MathEditorState) -> Unit,
    modifier: Modifier = Modifier,
    fontSize: Float = 25f,
    syntaxHighlighting: Boolean = true,
    onDone: () -> Unit = {}
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val fontPx = with(density) { fontSize.sp.toPx() }
    val typefaces = rememberMathTypefaces()

    val bridge = remember { ImeEditorBridge(state) }
    var imeValue by remember { mutableStateOf(TextFieldValue(IME_SENTINEL, selection = TextRange(1))) }
    val externalStateChanged = state !== bridge.lastDispatched
    if (externalStateChanged) {
        bridge.current = state
        bridge.lastDispatched = state
    }
    SideEffect {
        if (externalStateChanged && (imeValue.text != IME_SENTINEL || imeValue.selection != TextRange(1) || imeValue.composition != null)) {
            imeValue = TextFieldValue(IME_SENTINEL, selection = TextRange(1))
        }
    }

    fun dispatchState(next: MathEditorState) {
        bridge.current = next
        bridge.lastDispatched = next
        onStateChange(next)
    }

    val (renderTree, slotPaths) = remember(state.root, state.cursor.path) {
        state.toRenderTree()
    }
    val typesetter = remember(colors.onSurface, colors.primary, colors.secondary, syntaxHighlighting, typefaces) {
        MathTypesetter(
            colors.onSurface,
            if (syntaxHighlighting) colors.primary else colors.onSurface,
            if (syntaxHighlighting) colors.secondary else colors.onSurface,
            typefaces.regular,
            typefaces.italic
        )
    }
    val layout = remember(renderTree, fontPx, typesetter) {
        typesetter.layout(renderTree, fontPx)
    }

    val focusRequester = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val horizontalPaddingPx = with(density) { 10.dp.toPx() }
    val contentWidth = with(density) { (layout.width + horizontalPaddingPx * 2).coerceAtMost(MAX_CANVAS_PX).toDp() }.coerceAtLeast(1.dp)
    val contentHeight = with(density) { (layout.height + 14.dp.toPx()).coerceAtMost(MAX_CANVAS_PX).toDp() }.coerceAtLeast(56.dp)

    fun requestKeyboard() {
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    val activeSlotId = remember(slotPaths, state.cursor.path) {
        slotPaths.entries.firstOrNull { it.value == state.cursor.path }?.key ?: 1
    }
    val activeCaret = remember(layout.slotCarets, activeSlotId, state.cursor.index) {
        layout.slotCarets
            .filter { it.slotId == activeSlotId }
            .minByOrNull { abs(it.index - state.cursor.index) }
    }

    var cursorAlpha by remember { mutableFloatStateOf(1f) }
    LaunchedEffect(state.cursor, state.root) {
        cursorAlpha = 1f
        while (true) {
            delay(530)
            cursorAlpha = if (cursorAlpha > 0.5f) 0.15f else 1f
        }
    }

    LaunchedEffect(activeCaret?.x, layout.width) {
        if (activeCaret != null) {
            val target = (activeCaret.x - 160f).coerceAtLeast(0f).toInt()
            if (abs(target - scroll.value) > 120) {
                scroll.animateScrollTo(target)
            } else if (target != scroll.value) {
                scroll.scrollTo(target)
            }
        }
    }

    Box(
        modifier = modifier
            .height(contentHeight)
            .pointerInput(Unit) {
                detectTapGestures { requestKeyboard() }
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> { dispatchState(bridge.current.moveLeft()); true }
                    Key.DirectionRight -> { dispatchState(bridge.current.moveRight()); true }
                    Key.DirectionUp -> { dispatchState(bridge.current.moveUp()); true }
                    Key.DirectionDown -> { dispatchState(bridge.current.moveDown()); true }
                    Key.Backspace -> { dispatchState(bridge.current.backspace()); true }
                    Key.Enter, Key.NumPadEnter -> { onDone(); true }
                    Key.Tab -> {
                        val cur = bridge.current
                        dispatchState(if (event.isShiftPressed) cur.moveLeft() else cur.moveRight())
                        true
                    }
                    else -> false
                }
            },
        contentAlignment = Alignment.CenterEnd
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(contentHeight)
                .horizontalScroll(scroll),
            contentAlignment = Alignment.CenterEnd
        ) {
            Canvas(
                Modifier
                    .width(contentWidth)
                    .height(contentHeight)
                    .pointerInput(layout, slotPaths) {
                        detectTapGestures { point ->
                            val local = Offset(
                                point.x - horizontalPaddingPx,
                                point.y - (size.height - layout.height) / 2f
                            )
                            val nearest = layout.slotCarets.minByOrNull { caret ->
                                val dy = when {
                                    local.y < caret.top -> caret.top - local.y
                                    local.y > caret.bottom -> local.y - caret.bottom
                                    else -> 0f
                                }
                                abs(caret.x - local.x) + dy * 2.5f
                            }
                            if (nearest != null) {
                                val targetPath = slotPaths[nearest.slotId].orEmpty()
                                imeValue = TextFieldValue(IME_SENTINEL, selection = TextRange(1))
                                dispatchState(bridge.current.moveCursorOnly(EditCursor(targetPath, nearest.index)))
                            }
                            requestKeyboard()
                        }
                    }
            ) {
                val originX = horizontalPaddingPx
                val originY = (size.height - layout.height) / 2f

                // Subtle active nested slot tint (never on root empty screen to keep it clean)
                layout.slotBoxes.firstOrNull { it.active && (slotPaths[it.slotId]?.isNotEmpty() == true) }?.let { box ->
                    val pad = 3.dp.toPx()
                    drawRoundRect(
                        color = colors.primary.copy(alpha = 0.08f),
                        topLeft = Offset(originX + box.x - pad, originY + box.y - pad * 0.5f),
                        size = Size(box.width + pad * 2f, box.height + pad),
                        cornerRadius = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                    )
                }

                // Selection highlight inside active slot
                if (state.cursor.hasSelection) {
                    val selStart = state.cursor.selectionMin
                    val selEnd = state.cursor.selectionMax
                    val startCaret = layout.slotCarets.firstOrNull { it.slotId == activeSlotId && it.index == selStart }
                    val endCaret = layout.slotCarets.firstOrNull { it.slotId == activeSlotId && it.index == selEnd }
                    if (startCaret != null && endCaret != null) {
                        drawRect(
                            colors.primary.copy(alpha = 0.22f),
                            topLeft = Offset(originX + minOf(startCaret.x, endCaret.x), originY + minOf(startCaret.top, endCaret.top)),
                            size = Size(max(2f, abs(endCaret.x - startCaret.x)), max(startCaret.bottom, endCaret.bottom) - minOf(startCaret.top, endCaret.top))
                        )
                    }
                }

                // Empty slot placeholder boxes (□)
                val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f), 0f)
                layout.placeholders.forEach { ph ->
                    val inset = 2.dp.toPx()
                    val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                    val topLeft = Offset(originX + ph.x + inset, originY + ph.y + inset)
                    val boxSize = Size(max(4f, ph.width - inset * 2), max(4f, ph.height - inset * 2))
                    if (ph.active) {
                        drawRoundRect(
                            color = colors.primary.copy(alpha = 0.14f),
                            topLeft = topLeft,
                            size = boxSize,
                            cornerRadius = corner
                        )
                        drawRoundRect(
                            color = colors.primary.copy(alpha = 0.85f),
                            topLeft = topLeft,
                            size = boxSize,
                            cornerRadius = corner,
                            style = Stroke(width = 1.6.dp.toPx())
                        )
                    } else {
                        drawRoundRect(
                            color = colors.onSurface.copy(alpha = 0.35f),
                            topLeft = topLeft,
                            size = boxSize,
                            cornerRadius = corner,
                            style = Stroke(width = 1.1.dp.toPx(), pathEffect = dashEffect)
                        )
                    }
                }

                // Math text & structural strokes
                drawIntoCanvas { composeCanvas ->
                    val canvas = composeCanvas.nativeCanvas
                    layout.texts.forEach { item ->
                        item.paint.color = item.argb
                        canvas.drawText(item.text, originX + item.x, originY + item.baseline, item.paint)
                    }
                    layout.lines.forEach { line ->
                        line.paint.color = line.argb
                        canvas.drawLine(originX + line.x1, originY + line.y1, originX + line.x2, originY + line.y2, line.paint)
                    }
                }
            }
            if (!state.cursor.hasSelection && activeCaret != null) {
                Canvas(
                    Modifier
                        .width(contentWidth)
                        .height(contentHeight)
                ) {
                    val originX = horizontalPaddingPx
                    val originY = (size.height - layout.height) / 2f
                    drawLine(
                        colors.primary.copy(alpha = cursorAlpha),
                        Offset(originX + activeCaret.x, originY + activeCaret.top),
                        Offset(originX + activeCaret.x, originY + activeCaret.bottom),
                        strokeWidth = 2.dp.toPx()
                    )
                }
            }
        }

        // Sticky sentinel-padded IME bridge: keeps native composing/batch input intact
        // across keystrokes without resetting TextFieldValue or dropping concurrent edits.
        BasicTextField(
            value = imeValue,
            onValueChange = { proposed ->
                val old = imeValue
                val delta = computeImeTextDelta(
                    oldText = old.text,
                    oldSelStart = old.selection.start,
                    oldSelEnd = old.selection.end,
                    newText = proposed.text,
                    newSelStart = proposed.selection.start,
                    newSelEnd = proposed.selection.end,
                    isComposing = proposed.composition != null
                )
                val touchedSentinelEdge =
                    proposed.selection.min < 1 ||
                    proposed.selection.max > (proposed.text.length - 1).coerceAtLeast(0)
                val bufferTooLarge =
                    proposed.composition == null && proposed.text.length > IME_BUFFER_RESET_LIMIT

                imeValue = if (touchedSentinelEdge || bufferTooLarge ||
                    proposed.text.length < 2 || !proposed.text.startsWith(" ") || !proposed.text.endsWith(" ")
                ) {
                    TextFieldValue(IME_SENTINEL, selection = TextRange(1))
                } else {
                    proposed
                }

                if (delta.arrowMove != 0 || delta.deleted > 0 || delta.inserted.isNotEmpty()) {
                    val next = bridge.current.applyImeDelta(delta)
                    dispatchState(next)
                }
            },
            modifier = Modifier
                .size(1.dp)
                .align(Alignment.BottomEnd)
                .focusRequester(focusRequester),
            textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
            cursorBrush = SolidColor(Color.Transparent),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            singleLine = true
        )
    }
}

@Composable
fun NaturalMathView(
    source: String,
    modifier: Modifier = Modifier,
    sourceKind: MathSource = MathSource.Xcas,
    astJson: String = "",
    fontSize: Float = 20f,
    color: Color = Color.Unspecified,
    minHeight: Dp = 34.dp
) {
    val displaySource = remember(source) {
        if (source.length <= 2048) source else source.take(2048) + "…"
    }
    val resolvedColor = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else color
    val density = LocalDensity.current
    val fontPx = with(density) { fontSize.sp.toPx() }
    val typefaces = rememberMathTypefaces()
    val astNode = remember(astJson, displaySource, sourceKind) {
        val parsedAst = if (astJson.length <= MAX_AST_JSON_LEN) MathAstCodec.fromJson(astJson) else null
        parsedAst ?: NaturalMath.parse(displaySource, sourceKind)
    }
    val typesetter = remember(resolvedColor, typefaces) {
        MathTypesetter(
            resolvedColor,
            resolvedColor,
            resolvedColor,
            typefaces.regular,
            typefaces.italic,
            maxLeafChars = MAX_DISPLAY_TEXT_LEN
        )
    }
    val layout = remember(astNode, fontPx, typesetter) {
        typesetter.layout(astNode, fontPx)
    }
    val width = with(density) { (layout.width + 8.dp.toPx()).coerceAtMost(MAX_CANVAS_PX).toDp() }.coerceAtLeast(1.dp)
    val height = with(density) { (layout.height + 8.dp.toPx()).coerceAtMost(MAX_CANVAS_PX).toDp() }.coerceAtLeast(minHeight)
    val scroll = rememberScrollState()
    Box(modifier.height(height).horizontalScroll(scroll), contentAlignment = Alignment.CenterEnd) {
        Canvas(Modifier.width(width).height(height)) {
            val ox = 4.dp.toPx()
            val oy = (size.height - layout.height) / 2f
            drawIntoCanvas { composeCanvas ->
                val canvas = composeCanvas.nativeCanvas
                layout.texts.forEach { item ->
                    item.paint.color = item.argb
                    canvas.drawText(item.text, ox + item.x, oy + item.baseline, item.paint)
                }
                layout.lines.forEach { line ->
                    line.paint.color = line.argb
                    canvas.drawLine(ox + line.x1, oy + line.y1, ox + line.x2, oy + line.y2, line.paint)
                }
            }
        }
    }
}

private data class MathLayout(
    val width: Float,
    val height: Float,
    val baseline: Float,
    val texts: List<DrawText>,
    val lines: List<DrawLine>,
    val placeholders: List<PlaceholderBox> = emptyList(),
    val slotBoxes: List<SlotBox> = emptyList(),
    val slotCarets: List<SlotCaret> = emptyList()
)

private data class DrawText(
    val text: String,
    val x: Float,
    val baseline: Float,
    val paint: Paint,
    val color: Color,
    val argb: Int = color.toArgbCompat()
)

private data class DrawLine(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val paint: Paint,
    val color: Color,
    val argb: Int = color.toArgbCompat()
)
private data class PlaceholderBox(val slotId: Int, val x: Float, val y: Float, val width: Float, val height: Float, val active: Boolean)
private data class SlotBox(val slotId: Int, val x: Float, val y: Float, val width: Float, val height: Float, val active: Boolean)
private data class SlotCaret(val slotId: Int, val index: Int, val x: Float, val top: Float, val bottom: Float)

private val KNOWN_FUNCTIONS = setOf(
    "sin", "cos", "tan", "asin", "acos", "atan", "sinh", "cosh", "tanh",
    "asinh", "acosh", "atanh", "ln", "log", "log10", "exp", "sqrt", "surd",
    "abs", "floor", "ceil", "round", "sign", "re", "im", "arg", "conj",
    "simplify", "factor", "expand", "normal", "solve", "subst", "diff",
    "integrate", "limit", "sum", "product", "det", "inv", "transpose", "rank",
    "ifactor", "gcd", "lcm", "plot", "plot3d", "plotparam", "plotlist",
    "plotseq", "makelist", "makemat", "fft", "ifft", "help", "piecewise", "comb", "perm"
)

private class MathTypesetter(
    private val textColor: Color,
    private val accentColor: Color,
    private val numberColor: Color,
    private val mathTypeface: Typeface = Typeface.create("sans-serif", Typeface.NORMAL),
    private val italicTypeface: Typeface = mathTypeface,
    private val maxLeafChars: Int = Int.MAX_VALUE
) {
    private val cachedPaints = HashMap<Int, Paint>()

    fun layout(node: MathNode, size: Float): MathLayout = box(node, size)

    private fun box(node: MathNode, size: Float, overrideColor: Color? = null): MathLayout = when (node) {
        is MathNode.Text -> text(node, size, overrideColor)
        is MathNode.Row -> row(node, size)
        is MathNode.Fraction -> fraction(node, size)
        is MathNode.Script -> script(node, size)
        is MathNode.Root -> root(node, size)
        is MathNode.Integral -> integral(node, size)
        is MathNode.Summation -> summation(node, size)
        is MathNode.Derivative -> derivative(node, size)
        is MathNode.Limit -> limit(node, size)
        is MathNode.Delimited -> delimited(node, size)
        is MathNode.Matrix -> matrix(node, size)
        is MathNode.Overline -> overline(node, size)
        is MathNode.Binom -> binom(node, size)
        is MathNode.Piecewise -> piecewise(node, size)
        is MathNode.Placeholder -> placeholder(node, size)
        is MathNode.Slot -> slot(node, size)
    }

    private fun text(
        node: MathNode.Text,
        size: Float,
        overrideColor: Color? = null,
        italic: Boolean = false
    ): MathLayout {
        val renderValue = if (node.value.length <= maxLeafChars) node.value else node.value.take(maxLeafChars) + "…"
        val color = overrideColor ?: when {
            renderValue.any(Char::isDigit) && renderValue.none(Char::isLetter) -> numberColor
            renderValue.firstOrNull()?.isLetter() == true && renderValue.length > 1 -> accentColor
            else -> textColor
        }
        val useItalic = italic || renderValue == "∂"
        val paint = paint(size, italic = useItalic)
        val width = paint.measureText(renderValue).coerceAtLeast(if (renderValue.isEmpty()) size * .18f else 0f)
        val metrics = paint.fontMetrics
        val height = metrics.descent - metrics.ascent
        val baseline = -metrics.ascent
        return MathLayout(width, height, baseline, listOf(DrawText(renderValue, 0f, baseline, paint, color)), emptyList())
    }

    private fun placeholder(node: MathNode.Placeholder, size: Float): MathLayout {
        val paint = paint(size)
        val metrics = paint.fontMetrics
        val height = metrics.descent - metrics.ascent
        val baseline = -metrics.ascent
        val width = size * 0.64f
        val caret = SlotCaret(node.slotId, 0, width / 2f, size * 0.12f, height - size * 0.12f)
        val ph = PlaceholderBox(node.slotId, 0f, 0f, width, height, node.active)
        return MathLayout(
            width = width,
            height = height,
            baseline = baseline,
            texts = emptyList(),
            lines = emptyList(),
            placeholders = listOf(ph),
            slotCarets = listOf(caret)
        )
    }

    private fun slot(node: MathNode.Slot, size: Float): MathLayout {
        val content = node.content
        if (content is MathNode.Placeholder) {
            val ph = placeholder(content, size)
            return ph.copy(slotBoxes = listOf(SlotBox(node.slotId, 0f, 0f, ph.width, ph.height, node.active)))
        }
        if (content is MathNode.Row) {
            val (combined, itemBounds) = rowWithItemBounds(content, size)
            val carets = buildList(content.items.size + 1) {
                if (itemBounds.isNotEmpty()) {
                    add(SlotCaret(node.slotId, 0, itemBounds.first().first, 0f, combined.height))
                    for (i in 1 until itemBounds.size) {
                        val midX = (itemBounds[i - 1].second + itemBounds[i].first) / 2f
                        add(SlotCaret(node.slotId, i, midX, 0f, combined.height))
                    }
                    add(SlotCaret(node.slotId, itemBounds.size, itemBounds.last().second, 0f, combined.height))
                } else {
                    add(SlotCaret(node.slotId, 0, 0f, 0f, combined.height))
                }
            }
            return combined.copy(
                slotBoxes = combined.slotBoxes + SlotBox(node.slotId, 0f, 0f, combined.width, combined.height, node.active),
                slotCarets = combined.slotCarets + carets
            )
        }
        // Single item inside slot
        val singleColor = if (content is MathNode.Text && content.value.all(Char::isDigit)) numberColor else null
        val child = box(content, size, singleColor)
        val carets = listOf(
            SlotCaret(node.slotId, 0, 0f, 0f, child.height),
            SlotCaret(node.slotId, 1, child.width, 0f, child.height)
        )
        return child.copy(
            slotBoxes = child.slotBoxes + SlotBox(node.slotId, 0f, 0f, child.width, child.height, node.active),
            slotCarets = child.slotCarets + carets
        )
    }

    private fun computeItemColors(items: List<MathNode>): List<Color?> {
        val colors = MutableList<Color?>(items.size) { null }
        var i = 0
        while (i < items.size) {
            val node = items[i]
            if (node is MathNode.Text && node.value.length == 1 && node.value[0].isLetter()) {
                var j = i
                val word = StringBuilder()
                while (j < items.size) {
                    val cur = items[j] as? MathNode.Text ?: break
                    if (cur.value.length == 1 && (cur.value[0].isLetterOrDigit() || cur.value[0] == '_')) {
                        word.append(cur.value)
                        j++
                    } else break
                }
                val nextIsParen = items.getOrNull(j) is MathNode.Delimited && (items[j] as MathNode.Delimited).left == "("
                if (word.length > 1 && (nextIsParen || word.toString().lowercase() in KNOWN_FUNCTIONS)) {
                    for (k in i until j) colors[k] = accentColor
                }
                i = j
            } else if (node is MathNode.Text && node.value.all { it.isDigit() || it == '.' }) {
                colors[i] = numberColor
                i++
            } else {
                i++
            }
        }
        return colors
    }

    private fun row(node: MathNode.Row, size: Float): MathLayout = rowWithItemBounds(node, size).first

    private fun rowWithItemBounds(node: MathNode.Row, size: Float): Pair<MathLayout, List<Pair<Float, Float>>> {
        val itemColors = computeItemColors(node.items)
        val boxes = node.items.mapIndexed { index, item ->
            val child = box(item, size, itemColors[index])
            val operator = (item as? MathNode.Text)?.value
            val spacing = when (operator) {
                "+", "−", "-", "=", "≠", "≤", "≥", "<", ">", "≔", "→" -> size * .16f
                "×", "·", "*", "%" -> size * .11f
                else -> 0f
            }
            if (spacing > 0f && index in 1 until node.items.lastIndex) {
                horizontalPadding(child, spacing, spacing)
            } else child
        }
        val bounds = mutableListOf<Pair<Float, Float>>()
        var x = 0f
        boxes.forEach { b ->
            bounds += x to (x + b.width)
            x += b.width
        }
        return combine(boxes, size) to bounds
    }

    private fun horizontalPadding(layout: MathLayout, left: Float, right: Float): MathLayout = layout.copy(
        width = layout.width + left + right,
        texts = layout.texts.map { it.copy(x = it.x + left) },
        lines = layout.lines.map { it.copy(x1 = it.x1 + left, x2 = it.x2 + left) },
        placeholders = layout.placeholders.map { it.copy(x = it.x + left) },
        slotBoxes = layout.slotBoxes.map { it.copy(x = it.x + left) },
        slotCarets = layout.slotCarets.map { it.copy(x = it.x + left) }
    )

    private fun combine(boxes: List<MathLayout>, size: Float): MathLayout {
        val baseline = boxes.maxOfOrNull { it.baseline } ?: size
        val descent = boxes.maxOfOrNull { it.height - it.baseline } ?: size * .25f
        val height = baseline + descent
        var x = 0f
        val texts = mutableListOf<DrawText>()
        val lines = mutableListOf<DrawLine>()
        val placeholders = mutableListOf<PlaceholderBox>()
        val slotBoxes = mutableListOf<SlotBox>()
        val slotCarets = mutableListOf<SlotCaret>()
        boxes.forEach { child ->
            val y = baseline - child.baseline
            texts += child.texts.map { it.copy(x = it.x + x, baseline = it.baseline + y) }
            lines += shiftLines(child.lines, x, y)
            placeholders += shiftPlaceholders(child.placeholders, x, y)
            slotBoxes += shiftSlotBoxes(child.slotBoxes, x, y)
            slotCarets += shiftSlotCarets(child.slotCarets, x, y)
            x += child.width
        }
        return MathLayout(x, height, baseline, texts, lines, placeholders, slotBoxes, slotCarets)
    }

    private fun fraction(node: MathNode.Fraction, size: Float): MathLayout {
        val numerator = box(node.numerator, size * .82f)
        val denominator = box(node.denominator, size * .82f)
        return fractionLayout(numerator, denominator, size)
    }

    private fun fractionLayout(numerator: MathLayout, denominator: MathLayout, size: Float): MathLayout {
        val pad = size * .16f
        val gap = size * .11f
        val width = max(numerator.width, denominator.width) + pad * 2
        val lineY = numerator.height + gap
        val denominatorY = lineY + gap
        val height = denominatorY + denominator.height
        val nx = (width - numerator.width) / 2
        val dx = (width - denominator.width) / 2
        val linePaint = paint(max(1.2f, size * .055f)).apply { strokeWidth = max(1.2f, size * .055f) }
        val texts = numerator.texts.map { it.copy(x = it.x + nx) } +
            denominator.texts.map { it.copy(x = it.x + dx, baseline = it.baseline + denominatorY) }
        val lines = shiftLines(numerator.lines, nx, 0f) +
            shiftLines(denominator.lines, dx, denominatorY) +
            DrawLine(0f, lineY, width, lineY, linePaint, textColor)
        val placeholders = shiftPlaceholders(numerator.placeholders, nx, 0f) +
            shiftPlaceholders(denominator.placeholders, dx, denominatorY)
        val slotBoxes = shiftSlotBoxes(numerator.slotBoxes, nx, 0f) +
            shiftSlotBoxes(denominator.slotBoxes, dx, denominatorY)
        val slotCarets = shiftSlotCarets(numerator.slotCarets, nx, 0f) +
            shiftSlotCarets(denominator.slotCarets, dx, denominatorY)
        val mathAxisFromBaseline = size * .25f
        return MathLayout(width, height, lineY + mathAxisFromBaseline, texts, lines, placeholders, slotBoxes, slotCarets)
    }

    private fun script(node: MathNode.Script, size: Float): MathLayout {
        val base = box(node.base, size)
        val sup = node.superscript?.let { box(it, size * .64f) }
        val sub = node.subscript?.let { box(it, size * .64f) }
        return scriptLayout(base, sup, sub, size)
    }

    private fun scriptLayout(base: MathLayout, sup: MathLayout?, sub: MathLayout?, size: Float): MathLayout {
        val scriptWidth = max(sup?.width ?: 0f, sub?.width ?: 0f)
        val top = sup?.height?.times(.72f) ?: 0f
        val baseY = top
        val supY = 0f
        val subY = baseY + base.baseline + size * .12f
        val height = max(baseY + base.height, subY + (sub?.height ?: 0f))
        val texts = base.texts.map { it.copy(baseline = it.baseline + baseY) } +
            (sup?.texts?.map { it.copy(x = it.x + base.width, baseline = it.baseline + supY) } ?: emptyList()) +
            (sub?.texts?.map { it.copy(x = it.x + base.width, baseline = it.baseline + subY) } ?: emptyList())
        val lines = shiftLines(base.lines, 0f, baseY) +
            shiftLines(sup?.lines.orEmpty(), base.width, supY) +
            shiftLines(sub?.lines.orEmpty(), base.width, subY)
        val placeholders = shiftPlaceholders(base.placeholders, 0f, baseY) +
            shiftPlaceholders(sup?.placeholders.orEmpty(), base.width, supY) +
            shiftPlaceholders(sub?.placeholders.orEmpty(), base.width, subY)
        val slotBoxes = shiftSlotBoxes(base.slotBoxes, 0f, baseY) +
            shiftSlotBoxes(sup?.slotBoxes.orEmpty(), base.width, supY) +
            shiftSlotBoxes(sub?.slotBoxes.orEmpty(), base.width, subY)
        val slotCarets = shiftSlotCarets(base.slotCarets, 0f, baseY) +
            shiftSlotCarets(sup?.slotCarets.orEmpty(), base.width, supY) +
            shiftSlotCarets(sub?.slotCarets.orEmpty(), base.width, subY)
        return MathLayout(base.width + scriptWidth, height, baseY + base.baseline, texts, lines, placeholders, slotBoxes, slotCarets)
    }

    private fun root(node: MathNode.Root, size: Float): MathLayout {
        val radicand = box(node.radicand, size * .88f)
        val index = node.index?.let { box(it, size * .48f) }
        val topGap = size * .14f
        val height = radicand.height + topGap
        val indexWidth = index?.width?.times(.72f) ?: 0f
        val radicalWidth = size * .58f
        val joinX = indexWidth + radicalWidth
        val contentGap = size * .07f
        val radicandX = joinX + contentGap
        val overhang = size * .07f
        val barEnd = radicandX + radicand.width + overhang
        val bottom = height - size * .04f
        val stroke = max(1.35f, size * .055f)
        val radicalPaint = paint(stroke, Paint.Cap.ROUND).apply { strokeWidth = stroke }
        val overbarPaint = paint(stroke, Paint.Cap.BUTT).apply { strokeWidth = stroke }

        val leadX = indexWidth + radicalWidth * .02f
        val notchX = indexWidth + radicalWidth * .24f
        val valleyX = indexWidth + radicalWidth * .43f
        val leadY = height * .58f
        val notchY = height * .55f
        val radicalLines = listOf(
            DrawLine(leadX, leadY, notchX, notchY, radicalPaint, textColor),
            DrawLine(notchX, notchY, valleyX, bottom, radicalPaint, textColor),
            DrawLine(valleyX, bottom, joinX, 0f, radicalPaint, textColor),
            DrawLine(joinX, 0f, barEnd, 0f, overbarPaint, textColor)
        )
        val indexY = index?.let { (height * .43f - it.height).coerceAtLeast(0f) } ?: 0f
        val texts = radicand.texts.map { it.copy(x = it.x + radicandX, baseline = it.baseline + topGap) } +
            (index?.texts?.map { it.copy(baseline = it.baseline + indexY) } ?: emptyList())
        val lines = radicalLines + shiftLines(radicand.lines, radicandX, topGap) +
            (index?.let { shiftLines(it.lines, 0f, indexY) } ?: emptyList())
        val placeholders = shiftPlaceholders(radicand.placeholders, radicandX, topGap) +
            (index?.let { shiftPlaceholders(it.placeholders, 0f, indexY) } ?: emptyList())
        val slotBoxes = shiftSlotBoxes(radicand.slotBoxes, radicandX, topGap) +
            (index?.let { shiftSlotBoxes(it.slotBoxes, 0f, indexY) } ?: emptyList())
        val slotCarets = shiftSlotCarets(radicand.slotCarets, radicandX, topGap) +
            (index?.let { shiftSlotCarets(it.slotCarets, 0f, indexY) } ?: emptyList())
        return MathLayout(barEnd, height, topGap + radicand.baseline, texts, lines, placeholders, slotBoxes, slotCarets)
    }

    private fun integral(node: MathNode.Integral, size: Float): MathLayout {
        val operator = largeOperator("∫", node.lower?.let { box(it, size * .58f) }, node.upper?.let { box(it, size * .58f) }, size * 1.52f)
        if (node.integrand == null) return operator

        val integrand = horizontalPadding(box(node.integrand, size), size * .18f, size * .13f)
        val differential = node.variable?.let { variable ->
            combine(
                listOf(
                    text(MathNode.Text("d", variable.start, variable.start), size * .84f, italic = true),
                    box(variable, size * .84f)
                ),
                size
            )
        }
        return combine(listOfNotNull(operator, integrand, differential), size)
    }

    private fun summation(node: MathNode.Summation, size: Float): MathLayout {
        val lower = when {
            node.index != null && node.lower != null -> combine(
                listOf(
                    box(node.index, size * .58f),
                    text(MathNode.Text("="), size * .58f),
                    box(node.lower, size * .58f)
                ),
                size * .58f
            )
            node.index != null -> box(node.index, size * .58f)
            else -> node.lower?.let { box(it, size * .58f) }
        }
        val glyph = if (node.isProduct) "∏" else "∑"
        val operator = largeOperator(glyph, lower, node.upper?.let { box(it, size * .58f) }, size * 1.34f)
        if (node.expression == null) return operator
        val expression = horizontalPadding(box(node.expression, size), size * .20f, 0f)
        return combine(listOf(operator, expression), size)
    }

    private fun derivative(node: MathNode.Derivative, size: Float): MathLayout {
        val fracSize = size * .92f
        val dSize = fracSize * .82f
        val dNum = text(MathNode.Text("d"), dSize, italic = true)
        val supLayout = node.order?.let { box(it, dSize * .64f) }
        val numerator = if (supLayout != null) scriptLayout(dNum, supLayout, null, dSize) else dNum
        val dDen = text(MathNode.Text("d"), dSize, italic = true)
        val varLayout = node.variable?.let { box(it, dSize) }
        val denominatorBase = if (varLayout != null) combine(listOf(dDen, varLayout), dSize) else dDen
        val denominator = if (supLayout != null) scriptLayout(denominatorBase, supLayout, null, dSize) else denominatorBase
        val operator = fractionLayout(numerator, denominator, fracSize)
        val expression = horizontalPadding(box(node.expression, size), size * .18f, 0f)
        return combine(listOf(operator, expression), size)
    }

    private fun limit(node: MathNode.Limit, size: Float): MathLayout {
        val directionText = node.direction?.let(::plainText)?.replace("−", "-")
        val directionSign = when (directionText) {
            "1", "+1" -> "+"
            "-1" -> "−"
            else -> null
        }
        val target = node.point?.let { point ->
            if (directionSign == null || node.direction == null) point
            else MathNode.Script(base = point, superscript = MathNode.Text(directionSign))
        }
        val approach = when {
            node.variable != null && target != null -> combine(
                listOf(
                    box(node.variable, size * .56f),
                    text(MathNode.Text("→"), size * .56f),
                    box(target, size * .56f)
                ) + if (node.direction != null && directionSign == null) {
                    listOf(text(MathNode.Text(","), size * .56f), box(node.direction, size * .56f))
                } else emptyList(),
                size * .56f
            )
            node.variable != null -> box(node.variable, size * .56f)
            target != null -> box(target, size * .56f)
            else -> null
        }
        val operator = largeOperator("lim", approach, null, size * .90f)
        val expression = horizontalPadding(box(node.expression, size), size * .18f, 0f)
        return combine(listOf(operator, expression), size)
    }

    private fun overline(node: MathNode.Overline, size: Float): MathLayout {
        val content = box(node.content, size)
        val gap = size * 0.12f
        val stroke = max(1.2f, size * 0.055f)
        val linePaint = paint(stroke).apply { strokeWidth = stroke }
        val height = content.height + gap
        return MathLayout(
            width = content.width,
            height = height,
            baseline = content.baseline + gap,
            texts = content.texts.map { it.copy(baseline = it.baseline + gap) },
            lines = shiftLines(content.lines, 0f, gap) +
                DrawLine(0f, stroke * 0.6f, content.width, stroke * 0.6f, linePaint, textColor),
            placeholders = shiftPlaceholders(content.placeholders, 0f, gap),
            slotBoxes = shiftSlotBoxes(content.slotBoxes, 0f, gap),
            slotCarets = shiftSlotCarets(content.slotCarets, 0f, gap)
        )
    }

    private fun binom(node: MathNode.Binom, size: Float): MathLayout {
        val top = box(node.top, size * .80f)
        val bottom = box(node.bottom, size * .80f)
        val vGap = size * .14f
        val innerWidth = max(top.width, bottom.width)
        val innerHeight = top.height + vGap + bottom.height
        val tx = (innerWidth - top.width) / 2f
        val bx = (innerWidth - bottom.width) / 2f
        val by = top.height + vGap
        val inner = MathLayout(
            width = innerWidth,
            height = innerHeight,
            baseline = top.height + vGap * 0.5f + size * 0.25f,
            texts = top.texts.map { it.copy(x = it.x + tx) } + bottom.texts.map { it.copy(x = it.x + bx, baseline = it.baseline + by) },
            lines = shiftLines(top.lines, tx, 0f) + shiftLines(bottom.lines, bx, by),
            placeholders = shiftPlaceholders(top.placeholders, tx, 0f) + shiftPlaceholders(bottom.placeholders, bx, by),
            slotBoxes = shiftSlotBoxes(top.slotBoxes, tx, 0f) + shiftSlotBoxes(bottom.slotBoxes, bx, by),
            slotCarets = shiftSlotCarets(top.slotCarets, tx, 0f) + shiftSlotCarets(bottom.slotCarets, bx, by)
        )
        return wrapWithDelimiters("(", inner, ")", size)
    }

    private fun piecewise(node: MathNode.Piecewise, size: Float): MathLayout {
        if (node.cases.isEmpty()) return text(MathNode.Text("{}"), size)
        val rowLayouts = node.cases.map { c ->
            val v = box(c.value, size * .85f)
            if (c.condition == null) {
                combine(listOf(v, horizontalPadding(text(MathNode.Text("otherwise"), size * .75f, accentColor), size * .28f, 0f)), size * .85f)
            } else {
                val ifText = horizontalPadding(text(MathNode.Text("if"), size * .75f, accentColor), size * .28f, size * .18f)
                val cond = box(c.condition, size * .85f)
                combine(listOf(v, ifText, cond), size * .85f)
            }
        }
        val vGap = size * .18f
        val width = rowLayouts.maxOf { it.width }
        val totalHeight = rowLayouts.sumOf { it.height.toDouble() }.toFloat() + vGap * (rowLayouts.size - 1).coerceAtLeast(0)
        val texts = mutableListOf<DrawText>()
        val lines = mutableListOf<DrawLine>()
        val placeholders = mutableListOf<PlaceholderBox>()
        val slotBoxes = mutableListOf<SlotBox>()
        val slotCarets = mutableListOf<SlotCaret>()
        var y = 0f
        rowLayouts.forEach { rowLayout ->
            texts += rowLayout.texts.map { it.copy(baseline = it.baseline + y) }
            lines += shiftLines(rowLayout.lines, 0f, y)
            placeholders += shiftPlaceholders(rowLayout.placeholders, 0f, y)
            slotBoxes += shiftSlotBoxes(rowLayout.slotBoxes, 0f, y)
            slotCarets += shiftSlotCarets(rowLayout.slotCarets, 0f, y)
            y += rowLayout.height + vGap
        }
        val content = MathLayout(width, totalHeight, totalHeight / 2f + size * .25f, texts, lines, placeholders, slotBoxes, slotCarets)
        return wrapWithDelimiters("{", content, "", size)
    }

    private fun plainText(node: MathNode): String? = when (node) {
        is MathNode.Text -> node.value
        is MathNode.Row -> node.items.map { plainText(it) ?: return null }.joinToString("")
        is MathNode.Slot -> plainText(node.content)
        else -> null
    }

    private fun largeOperator(
        symbol: String,
        lower: MathLayout?,
        upper: MathLayout?,
        glyphSize: Float
    ): MathLayout {
        val glyph = text(MathNode.Text(symbol), glyphSize)
        val gap = glyphSize * .045f
        val width = max(glyph.width, max(lower?.width ?: 0f, upper?.width ?: 0f))
        val upperY = 0f
        val glyphY = (upper?.height ?: 0f) + if (upper != null) gap else 0f
        val lowerY = glyphY + glyph.height + if (lower != null) gap else 0f
        val height = lowerY + (lower?.height ?: 0f)
        val glyphX = (width - glyph.width) / 2f
        val upperX = (width - (upper?.width ?: 0f)) / 2f
        val lowerX = (width - (lower?.width ?: 0f)) / 2f
        val texts = glyph.texts.map { it.copy(x = it.x + glyphX, baseline = it.baseline + glyphY) } +
            (upper?.texts?.map { it.copy(x = it.x + upperX, baseline = it.baseline + upperY) } ?: emptyList()) +
            (lower?.texts?.map { it.copy(x = it.x + lowerX, baseline = it.baseline + lowerY) } ?: emptyList())
        val lines = shiftLines(glyph.lines, glyphX, glyphY) +
            shiftLines(upper?.lines.orEmpty(), upperX, upperY) +
            shiftLines(lower?.lines.orEmpty(), lowerX, lowerY)
        val placeholders = shiftPlaceholders(upper?.placeholders.orEmpty(), upperX, upperY) +
            shiftPlaceholders(lower?.placeholders.orEmpty(), lowerX, lowerY)
        val slotBoxes = shiftSlotBoxes(upper?.slotBoxes.orEmpty(), upperX, upperY) +
            shiftSlotBoxes(lower?.slotBoxes.orEmpty(), lowerX, lowerY)
        val slotCarets = shiftSlotCarets(upper?.slotCarets.orEmpty(), upperX, upperY) +
            shiftSlotCarets(lower?.slotCarets.orEmpty(), lowerX, lowerY)
        return MathLayout(width, height, glyphY + glyph.baseline, texts, lines, placeholders, slotBoxes, slotCarets)
    }

    private fun delimited(node: MathNode.Delimited, size: Float): MathLayout {
        val content = box(node.content, size)
        return wrapWithDelimiters(node.left, content, node.right, size)
    }

    private fun wrapWithDelimiters(left: String, content: MathLayout, right: String, size: Float): MathLayout {
        val verticalPadding = if (content.height > size * 1.25f) size * .10f else 0f
        val height = max(content.height + verticalPadding * 2f, size * 1.05f)
        val contentY = (height - content.height) / 2f
        val leftWidth = delimiterWidth(left, size)
        val rightWidth = delimiterWidth(right, size)
        val leftGap = if (left.isEmpty()) 0f else size * .14f
        val rightGap = if (right.isEmpty()) 0f else size * .14f
        val contentX = leftWidth + leftGap
        val rightX = contentX + content.width + rightGap
        val totalWidth = rightX + rightWidth
        val stroke = max(1.35f, size * .055f)
        val linePaint = paint(stroke, Paint.Cap.ROUND).apply { strokeWidth = stroke }
        val lines = mutableListOf<DrawLine>()
        lines += delimiterLines(left, left = true, x = 0f, width = leftWidth, height = height, paint = linePaint)
        lines += shiftLines(content.lines, contentX, contentY)
        lines += delimiterLines(right, left = false, x = rightX, width = rightWidth, height = height, paint = linePaint)
        val texts = content.texts.map { it.copy(x = it.x + contentX, baseline = it.baseline + contentY) }
        val placeholders = shiftPlaceholders(content.placeholders, contentX, contentY)
        val slotBoxes = shiftSlotBoxes(content.slotBoxes, contentX, contentY)
        val slotCarets = shiftSlotCarets(content.slotCarets, contentX, contentY)
        return MathLayout(totalWidth, height, contentY + content.baseline, texts, lines, placeholders, slotBoxes, slotCarets)
    }

    private fun delimiterWidth(symbol: String, size: Float): Float = when (symbol) {
        "" -> 0f
        "|", "∣" -> size * .12f
        "[", "]", "{", "}", "⌊", "⌋", "⌈", "⌉" -> size * .25f
        else -> size * .38f
    }

    private fun delimiterLines(
        symbol: String,
        left: Boolean,
        x: Float,
        width: Float,
        height: Float,
        paint: Paint
    ): List<DrawLine> {
        if (symbol.isEmpty()) return emptyList()
        if (symbol in setOf("|", "∣")) {
            val px = x + width / 2f
            return listOf(DrawLine(px, 0f, px, height, paint, textColor))
        }
        if (symbol == "[" || symbol == "]") {
            val spine = if (left) x else x + width
            val tip = if (left) x + width else x
            return listOf(
                DrawLine(tip, 0f, spine, 0f, paint, textColor),
                DrawLine(spine, 0f, spine, height, paint, textColor),
                DrawLine(spine, height, tip, height, paint, textColor)
            )
        }
        if (symbol == "⌊" || symbol == "⌋") {
            val spine = if (left) x else x + width
            val tip = if (left) x + width else x
            return listOf(
                DrawLine(spine, 0f, spine, height, paint, textColor),
                DrawLine(spine, height, tip, height, paint, textColor)
            )
        }
        if (symbol == "⌈" || symbol == "⌉") {
            val spine = if (left) x else x + width
            val tip = if (left) x + width else x
            return listOf(
                DrawLine(tip, 0f, spine, 0f, paint, textColor),
                DrawLine(spine, 0f, spine, height, paint, textColor)
            )
        }
        if (symbol == "{" || symbol == "}") {
            val points = (0..12).map { index ->
                val t = index / 12f
                val wave = if (t <= .5f) sin(t * 2f * PI).toFloat() else -sin((t - .5f) * 2f * PI).toFloat()
                val px = if (left) x + width * (.72f - .55f * wave) else x + width * (.28f + .55f * wave)
                px to height * t
            }
            return points.zipWithNext { a, b -> DrawLine(a.first, a.second, b.first, b.second, paint, textColor) }
        }
        val top = width * .88f to 0f
        val middle = width * .08f to height * .5f
        val bottom = width * .88f to height
        val upper = cubicPoints(top, width * .42f to height * .08f, width * .08f to height * .30f, middle)
        val lower = cubicPoints(middle, width * .08f to height * .70f, width * .42f to height * .92f, bottom).drop(1)
        val points = (upper + lower).map { (localX, localY) ->
            (if (left) x + localX else x + width - localX) to localY
        }
        return points.zipWithNext { a, b -> DrawLine(a.first, a.second, b.first, b.second, paint, textColor) }
    }

    private fun cubicPoints(
        p0: Pair<Float, Float>,
        p1: Pair<Float, Float>,
        p2: Pair<Float, Float>,
        p3: Pair<Float, Float>
    ): List<Pair<Float, Float>> = (0..12).map { step ->
        val t = step / 12f
        val u = 1f - t
        val a = u * u * u
        val b = 3f * u * u * t
        val c = 3f * u * t * t
        val d = t * t * t
        (a * p0.first + b * p1.first + c * p2.first + d * p3.first) to
            (a * p0.second + b * p1.second + c * p2.second + d * p3.second)
    }

    private fun matrix(node: MathNode.Matrix, size: Float): MathLayout {
        if (node.rows.isEmpty()) return text(MathNode.Text("[]"), size)
        val boxes = node.rows.map { row -> row.map { box(it, size * .78f) } }
        val columns = boxes.maxOfOrNull { it.size } ?: 0
        val columnWidths = (0 until columns).map { column ->
            boxes.maxOfOrNull { it.getOrNull(column)?.width ?: 0f } ?: 0f
        }
        val rowHeights = boxes.map { row -> row.maxOfOrNull { it.height } ?: size }
        val hGap = size * .45f
        val vGap = size * .20f
        val bracketWidth = size * .28f
        val innerWidth = columnWidths.sum() + hGap * (columns - 1).coerceAtLeast(0)
        val height = rowHeights.sum() + vGap * (boxes.size - 1).coerceAtLeast(0)
        val texts = mutableListOf<DrawText>()
        val lines = mutableListOf<DrawLine>()
        val placeholders = mutableListOf<PlaceholderBox>()
        val slotBoxes = mutableListOf<SlotBox>()
        val slotCarets = mutableListOf<SlotCaret>()
        var y = 0f
        boxes.forEachIndexed { rowIndex, row ->
            var x = bracketWidth + hGap * .45f
            row.forEachIndexed { columnIndex, cell ->
                val cellX = x + (columnWidths[columnIndex] - cell.width) / 2f
                val cellY = y + (rowHeights[rowIndex] - cell.height) / 2f
                texts += cell.texts.map { it.copy(x = it.x + cellX, baseline = it.baseline + cellY) }
                lines += shiftLines(cell.lines, cellX, cellY)
                placeholders += shiftPlaceholders(cell.placeholders, cellX, cellY)
                slotBoxes += shiftSlotBoxes(cell.slotBoxes, cellX, cellY)
                slotCarets += shiftSlotCarets(cell.slotCarets, cellX, cellY)
                x += columnWidths[columnIndex] + hGap
            }
            y += rowHeights[rowIndex] + vGap
        }
        val totalWidth = innerWidth + bracketWidth * 2 + hGap * .9f
        val bracketPaint = paint(max(1.2f, size * .055f)).apply { strokeWidth = max(1.2f, size * .055f) }
        lines += listOf(
            DrawLine(bracketWidth, 0f, 0f, 0f, bracketPaint, textColor),
            DrawLine(0f, 0f, 0f, height, bracketPaint, textColor),
            DrawLine(0f, height, bracketWidth, height, bracketPaint, textColor),
            DrawLine(totalWidth - bracketWidth, 0f, totalWidth, 0f, bracketPaint, textColor),
            DrawLine(totalWidth, 0f, totalWidth, height, bracketPaint, textColor),
            DrawLine(totalWidth, height, totalWidth - bracketWidth, height, bracketPaint, textColor)
        )
        return MathLayout(totalWidth, height, height / 2f + size * .25f, texts, lines, placeholders, slotBoxes, slotCarets)
    }

    private fun paint(size: Float, cap: Paint.Cap = Paint.Cap.SQUARE, italic: Boolean = false): Paint {
        val key = (size * 10f).toInt() * 16 + cap.ordinal * 2 + (if (italic) 1 else 0)
        return cachedPaints.getOrPut(key) {
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                typeface = if (italic) italicTypeface else mathTypeface
                strokeCap = cap
            }
        }
    }

    private fun shiftLines(lines: List<DrawLine>, x: Float, y: Float) =
        lines.map { it.copy(x1 = it.x1 + x, x2 = it.x2 + x, y1 = it.y1 + y, y2 = it.y2 + y) }

    private fun shiftPlaceholders(boxes: List<PlaceholderBox>, x: Float, y: Float) =
        boxes.map { it.copy(x = it.x + x, y = it.y + y) }

    private fun shiftSlotBoxes(boxes: List<SlotBox>, x: Float, y: Float) =
        boxes.map { it.copy(x = it.x + x, y = it.y + y) }

    private fun shiftSlotCarets(carets: List<SlotCaret>, x: Float, y: Float) =
        carets.map { it.copy(x = it.x + x, top = it.top + y, bottom = it.bottom + y) }
}

private fun Color.toArgbCompat(): Int = android.graphics.Color.argb(
    (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt()
)
