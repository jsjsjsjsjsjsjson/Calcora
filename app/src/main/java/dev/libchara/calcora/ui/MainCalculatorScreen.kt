package dev.libchara.calcora.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.libchara.calcora.R
import dev.libchara.calcora.engine.CalcResult
import dev.libchara.calcora.engine.EditCursor
import dev.libchara.calcora.engine.EvalMode
import dev.libchara.calcora.engine.GiacEngine
import dev.libchara.calcora.engine.HelpParser
import dev.libchara.calcora.engine.MathAstCodec
import dev.libchara.calcora.engine.MathEditorState
import dev.libchara.calcora.engine.MathSource
import dev.libchara.calcora.engine.MathTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class InputDrawerTab { Vars, Fx, Functions }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainCalculatorScreen(
    contentPadding: PaddingValues,
    calcState: MathEditorState = MathEditorState(),
    calcResult: CalcResult? = null,
    calcMode: EvalMode = EvalMode.Auto,
    calcHistory: SnapshotStateList<HistoryLine> = mutableStateListOf(),
    onStateChange: (MathEditorState) -> Unit = {},
    onResultChange: (CalcResult?) -> Unit = {},
    onModeChange: (EvalMode) -> Unit = {},
    restoreExpression: String?,
    onRestoreConsumed: () -> Unit,
    onResult: (CalcResult) -> Unit,
    onPlotRequest: (String) -> Unit,
    onNavigateTerminal: () -> Unit,
    onNavigateScript: () -> Unit = {},
    onNavigateHelp: (String?) -> Unit,
    autocompleteEnabled: Boolean = true,
    syntaxHighlighting: Boolean = true,
) {
    var editorState by remember { mutableStateOf(calcState) }
    var result by remember { mutableStateOf(calcResult) }
    var mode by remember { mutableStateOf(calcMode) }
    var activeDrawer by remember { mutableStateOf<InputDrawerTab?>(null) }
    var lastDrawerTab by remember { mutableStateOf(InputDrawerTab.Vars) }
    var giacDebugEnabled by rememberSaveable { mutableStateOf(false) }
    var previewPlotData by remember { mutableStateOf(calcResult?.plotData.orEmpty()) }

    var evaluating by remember { mutableStateOf(false) }
    var showSpinner by remember { mutableStateOf(false) }
    fun trunc(s: String) = if (s.length > 200) s.take(200) + "…" else s

    val currentWordInfo = remember(editorState.root, editorState.cursor) {
        editorState.currentWordWithRange()
    }
    var autocompleteVisible by remember { mutableStateOf(false) }

    var resultDialog by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    fun resultDisplayArgs(calcResult: CalcResult): Triple<String, MathSource, String> =
        if (!calcResult.isError && calcResult.astJson.isNotBlank()) {
            Triple(calcResult.primary, MathSource.Xcas, calcResult.astJson)
        } else if (!calcResult.isError && calcResult.latex.isNotBlank()) {
            Triple(calcResult.latex, MathSource.Latex, "")
        } else {
            Triple(calcResult.primary, MathSource.Xcas, "")
        }

    fun updateEditor(next: MathEditorState) {
        editorState = next
        onStateChange(next)
        if (next.isEmpty && result != null) {
            result = null
            resultDialog = false
            onResultChange(null)
        }
    }

    LaunchedEffect(result?.isPlot, result?.plotData) {
        if (result?.isPlot == true) previewPlotData = result?.plotData.orEmpty()
    }

    LaunchedEffect(restoreExpression) {
        val expression = restoreExpression
        if (!expression.isNullOrBlank()) {
            val restored = if ('□' in expression || expression.endsWith("()")) {
                MathEditorState().insertTemplateString(expression)
            } else {
                val node = withContext(Dispatchers.Default) { GiacEngine.parseAst(expression) }
                MathEditorState.fromMathNode(node)
            }
            updateEditor(restored)
            result = null
            onResultChange(null)
            onRestoreConsumed()
        }
    }

    fun insert(text: String) {
        updateEditor(editorState.insertText(text))
    }

    fun insertTemplate(template: MathTemplate) {
        updateEditor(editorState.insertTemplate(template))
    }

    fun extractHelpArg(input: String): String {
        val idx = input.indexOf('(')
        if (idx < 0) return ""
        var inner = input.substring(idx + 1)
        val end = inner.lastIndexOf(')')
        if (end < 0) return inner.trim()
        inner = inner.substring(0, end).trim().trim('"')
        while (inner.endsWith("()")) inner = inner.removeSuffix("()")
        return inner
    }

    fun evaluate() {
        if (editorState.isEmpty || evaluating) return
        val missingPath = editorState.firstEmptyRequiredSlot()
        if (missingPath != null) {
            updateEditor(editorState.moveCursorOnly(EditCursor(missingPath, 0)))
            return
        }
        val text = editorState.toGiac().trim()
        if (text.isEmpty()) return
        if (text.startsWith("help(", ignoreCase = true)) {
            val arg = extractHelpArg(text)
            if (arg.isNotBlank() && arg.all { it.isLetterOrDigit() || it == '_' }) {
                onNavigateHelp(arg)
                return
            }
        }
        evaluating = true
        showSpinner = false
        scope.launch {
            val spinnerJob = launch {
                delay(2000)
                showSpinner = true
            }
            val evaluated = withContext(Dispatchers.Default) {
                GiacEngine.evaluate(text, mode)
            }
            spinnerJob.cancel()
            calcHistory.add(HistoryLine(text, evaluated))
            if (calcHistory.size > 8) calcHistory.removeAt(0)
            listState.animateScrollToItem(maxOf(0, calcHistory.size - 1))
            result = evaluated
            onResult(evaluated)
            onResultChange(evaluated)
            evaluating = false
            showSpinner = false
        }
    }

    val segmentedModeBar: @Composable (Modifier) -> Unit = { modifier ->
        BoxWithConstraints(
            modifier = modifier
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surfaceVariant.copy(alpha = 0.45f))
                .padding(2.dp)
        ) {
            val entries = EvalMode.entries
            val segmentWidth = maxWidth / entries.size
            val selectedIndex = entries.indexOf(mode).coerceAtLeast(0)
            val indicatorOffset by animateDpAsState(
                targetValue = segmentWidth * selectedIndex,
                animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium),
                label = "modeIndicatorOffset"
            )
            Box(
                modifier = Modifier
                    .offset(x = indicatorOffset)
                    .width(segmentWidth)
                    .height(28.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.primary)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                entries.forEach { item ->
                    val selected = mode == item
                    val label = when (item) {
                        EvalMode.Auto -> stringResource(R.string.eval_auto)
                        EvalMode.Exact -> stringResource(R.string.eval_exact)
                        EvalMode.Approx -> stringResource(R.string.eval_approx)
                        EvalMode.RawXcas -> stringResource(R.string.eval_raw)
                    }
                    val textColor by animateColorAsState(
                        targetValue = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                        animationSpec = tween(180),
                        label = "modeTextColor"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { mode = item; onModeChange(item) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = textColor,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }

    val actionBar: @Composable (Modifier) -> Unit = { modifier ->
        Row(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            segmentedModeBar(Modifier.weight(1f))
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ActionPillButton(
                    text = "DBG",
                    active = giacDebugEnabled,
                    onClick = { giacDebugEnabled = !giacDebugEnabled }
                )
                ActionPillButton(
                    text = "</>",
                    active = false,
                    accentText = true,
                    onClick = onNavigateScript
                )
                ActionPillButton(
                    text = ">_",
                    active = false,
                    accentText = true,
                    onClick = onNavigateTerminal
                )
            }
        }
    }

    val displayArea: @Composable (Modifier, androidx.compose.ui.unit.Dp) -> Unit = { modifier, horizontalPadding ->
        Column(modifier = modifier.fillMaxWidth()) {
            if (calcHistory.isNotEmpty()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    items(calcHistory, key = { it.id }) { line ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp),
                            horizontalAlignment = Alignment.End
                        ) {
                            NaturalMathView(
                                source = line.input,
                                fontSize = 13f,
                                color = colors.onSurface.copy(alpha = 0.5f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        scope.launch {
                                            val node = withContext(Dispatchers.Default) { GiacEngine.parseAst(line.input) }
                                            updateEditor(MathEditorState.fromMathNode(node))
                                        }
                                    }
                            )
                            if (line.result.isPlot) {
                                Text(
                                    text = stringResource(R.string.btn_view_plot) + "  ›",
                                    fontSize = 13.sp,
                                    color = colors.primary.copy(alpha = 0.75f),
                                    modifier = Modifier.clickable { onPlotRequest(line.result.plotData) }.padding(vertical = 3.dp)
                                )
                            } else {
                                val (historySource, historyKind, historyAst) = resultDisplayArgs(line.result)
                                NaturalMathView(
                                    source = historySource,
                                    sourceKind = historyKind,
                                    astJson = historyAst,
                                    fontSize = 15f,
                                    color = if (line.result.isError) colors.error.copy(alpha = 0.65f) else colors.primary.copy(alpha = 0.75f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            val node = MathAstCodec.fromJson(line.result.astJson)
                                            if (node != null) {
                                                updateEditor(MathEditorState.fromMathNode(node))
                                            } else {
                                                scope.launch {
                                                    val parsed = withContext(Dispatchers.Default) { GiacEngine.parseAst(line.result.primary) }
                                                    updateEditor(MathEditorState.fromMathNode(parsed))
                                                }
                                            }
                                        }
                                )
                            }
                            Spacer(Modifier.height(1.dp))
                            Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.onSurface.copy(alpha = 0.08f)))
                        }
                    }
                }
            } else {
                Spacer(Modifier.weight(1f))
            }

            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = horizontalPadding)) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.End
                ) {
                    if (autocompleteVisible) Spacer(Modifier.height(44.dp))
                    AnimatedVisibility(
                        visible = giacDebugEnabled,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val engineCommand = editorState.toGiac()
                        GiacCommandDebugPanel(
                            command = engineCommand,
                            onCopy = { clipboard.setText(AnnotatedString(engineCommand)) }
                        )
                    }
                    AnimatedVisibility(
                        visible = result?.isPlot == true,
                        enter = expandVertically(
                            animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
                            expandFrom = Alignment.Bottom
                        ) + fadeIn(tween(180)) + scaleIn(
                            animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow),
                            initialScale = 0.96f,
                            transformOrigin = TransformOrigin(0.5f, 1f)
                        ),
                        exit = shrinkVertically(
                            animationSpec = tween(210, easing = FastOutSlowInEasing),
                            shrinkTowards = Alignment.Bottom
                        ) + fadeOut(tween(150)) + scaleOut(
                            animationSpec = tween(190, easing = FastOutSlowInEasing),
                            targetScale = 0.97f,
                            transformOrigin = TransformOrigin(0.5f, 1f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val displayedPlotData = result?.plotData
                            ?.takeIf { result?.isPlot == true }
                            ?: previewPlotData
                        PlotPreviewCard(
                            plotData = displayedPlotData,
                            onClick = { onPlotRequest(displayedPlotData) },
                            modifier = Modifier.padding(bottom = 6.dp)
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        if (!editorState.isEmpty) {
                            Text(
                                "×",
                                fontSize = 16.sp,
                                color = colors.onSurface.copy(alpha = 0.35f),
                                modifier = Modifier
                                    .clickable { updateEditor(editorState.clear()) }
                                    .padding(end = 8.dp, bottom = 2.dp)
                            )
                        }
                        NaturalMathEditor(
                            state = editorState,
                            onStateChange = ::updateEditor,
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                            fontSize = 25f,
                            syntaxHighlighting = syntaxHighlighting,
                            onDone = { evaluate() }
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    if (result?.isPlot != true) {
                        AnimatedContent(
                            targetState = result?.let { resultDisplayArgs(it) } ?: Triple("", MathSource.Xcas, ""),
                            transitionSpec = { (fadeIn(tween(200)) + slideInVertically(tween(200)) { it / 8 }).togetherWith(fadeOut(tween(150))) },
                            label = "result",
                            modifier = Modifier.fillMaxWidth().clickable { if (result?.primary?.isNotBlank() == true) resultDialog = true }
                        ) { (text, sourceKind, astJson) ->
                            val resultSize = when { text.length > 40 -> 18.sp; text.length > 20 -> 22.sp; else -> 26.sp }
                            NaturalMathView(
                                source = text,
                                sourceKind = sourceKind,
                                astJson = astJson,
                                fontSize = resultSize.value,
                                color = if (result?.isError == true) colors.error else colors.primary,
                                modifier = Modifier.fillMaxWidth(),
                                minHeight = 42.dp
                            )
                        }
                        result?.numeric?.takeIf { it.isNotBlank() && it != result?.primary && result?.isError != true }?.let { num ->
                            val hasAst = !result?.numericAstJson.isNullOrBlank()
                            val tn = if (hasAst) num else result?.numericLatex?.takeIf { it.isNotBlank() } ?: trunc(num)
                            val numericKind = if (result?.numericLatex.isNullOrBlank()) MathSource.Xcas else MathSource.Latex
                            androidx.compose.animation.AnimatedVisibility(
                                visible = true,
                                enter = fadeIn(tween(250)) + slideInVertically(tween(250)) { it / 8 },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                NaturalMathView(
                                    source = tn,
                                    sourceKind = numericKind,
                                    astJson = result?.numericAstJson.orEmpty(),
                                    fontSize = 14f,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                val word = currentWordInfo?.first.orEmpty()
                val helpReady = HelpParser.isReady.value
                val autocompleteHints = remember(word, helpReady) {
                    if (autocompleteEnabled && word.isNotEmpty()) GiacEngine.helpSearchScored(word).take(8) else emptyList()
                }
                LaunchedEffect(word) {
                    if (autocompleteEnabled) autocompleteVisible = word.isNotEmpty() && autocompleteHints.isNotEmpty()
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = autocompleteVisible,
                    modifier = Modifier.align(Alignment.TopEnd),
                    enter = fadeIn(tween(200, easing = FastOutSlowInEasing)),
                    exit = androidx.compose.animation.ExitTransition.None
                ) {
                    Row(
                        modifier = Modifier.height(44.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        autocompleteHints.forEach { hint ->
                            AssistChip(
                                onClick = {
                                    val info = currentWordInfo
                                    if (info != null) {
                                        updateEditor(editorState.replaceWordWithCall(info.second, info.third, hint.name))
                                    }
                                    autocompleteVisible = false
                                },
                                label = { Text(hint.name, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 1) },
                                shape = RoundedCornerShape(12.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    // Unified HP Prime / ClassWiz style Control Dock
    val controlDock: @Composable (Modifier, Boolean) -> Unit = { modifier, compact ->
        val view = LocalView.current
        fun tapHaptic() = view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)

        Surface(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = if (compact) 2.dp else 4.dp),
            shape = RoundedCornerShape(14.dp),
            color = colors.surfaceVariant.copy(alpha = 0.36f)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Row 1: D-Pad cluster + Undo/Help | Segmented Drawer Tabs
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = if (compact) 3.dp else 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val arrowMinW = if (compact) 34f else 38f
                    val arrowMinH = if (compact) 32f else 36f
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Tactile D-Pad cluster pill
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.surface.copy(alpha = 0.72f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                DockIconButton("◀", fontSize = 14f, minWidth = arrowMinW, minHeight = arrowMinH) {
                                    tapHaptic(); updateEditor(editorState.moveLeft())
                                }
                                DockIconButton("▲", fontSize = 12f, minWidth = arrowMinW, minHeight = arrowMinH) {
                                    tapHaptic(); updateEditor(editorState.moveUp())
                                }
                                DockIconButton("▼", fontSize = 12f, minWidth = arrowMinW, minHeight = arrowMinH) {
                                    tapHaptic(); updateEditor(editorState.moveDown())
                                }
                                DockIconButton("▶", fontSize = 14f, minWidth = arrowMinW, minHeight = arrowMinH) {
                                    tapHaptic(); updateEditor(editorState.moveRight())
                                }
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = colors.surface.copy(alpha = 0.72f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                DockIconButton("↶", enabled = editorState.canUndo, fontSize = 15f, minWidth = 34f, minHeight = arrowMinH) {
                                    tapHaptic(); updateEditor(editorState.undo())
                                }
                                DockIconButton("?", fontSize = 14f, minWidth = 34f, minHeight = arrowMinH) {
                                    tapHaptic(); insert("help(□)")
                                }
                            }
                        }
                    }

                    Spacer(Modifier.width(6.dp))

                    // Segmented Drawer Tabs
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.surface.copy(alpha = 0.6f)
                    ) {
                        Row(
                            modifier = Modifier.padding(2.dp),
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(
                                InputDrawerTab.Vars to stringResource(R.string.panel_vars),
                                InputDrawerTab.Fx to stringResource(R.string.panel_fx),
                                InputDrawerTab.Functions to stringResource(R.string.panel_funcs)
                            ).forEach { (tab, label) ->
                                val selected = activeDrawer == tab
                                val tabBg by animateColorAsState(
                                    targetValue = if (selected) colors.primary else Color.Transparent,
                                    animationSpec = tween(180),
                                    label = "drawerTabBg"
                                )
                                val tabFg by animateColorAsState(
                                    targetValue = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                                    animationSpec = tween(180),
                                    label = "drawerTabFg"
                                )
                                Box(
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 32.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(tabBg)
                                        .clickable {
                                            tapHaptic()
                                            if (selected) {
                                                activeDrawer = null
                                            } else {
                                                lastDrawerTab = tab
                                                activeDrawer = tab
                                            }
                                        }
                                        .padding(horizontal = 9.dp, vertical = 5.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = tabFg,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = colors.outlineVariant.copy(alpha = 0.35f)
                )

                // Row 2: Natural 2-D Template Strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 6.dp, vertical = if (compact) 3.dp else 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (editorState.isInsideMatrix()) {
                        TemplatePill("+R", accent = true) { tapHaptic(); updateEditor(editorState.matrixEdit(addRow = true)) }
                        TemplatePill("+C", accent = true) { tapHaptic(); updateEditor(editorState.matrixEdit(addCol = true)) }
                        TemplatePill("−R", accent = true) { tapHaptic(); updateEditor(editorState.matrixEdit(removeRow = true)) }
                        TemplatePill("−C", accent = true) { tapHaptic(); updateEditor(editorState.matrixEdit(removeCol = true)) }
                    }
                    TEMPLATE_SHORTCUTS.forEach { (label, template) ->
                        TemplatePill(label) {
                            tapHaptic()
                            insertTemplate(template)
                        }
                    }
                }
            }
        }
    }

    val expandedInputPanel: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { maxHeight ->
        AnimatedVisibility(
            visible = activeDrawer != null,
            enter = expandVertically(
                animationSpec = tween(220, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Top
            ) + fadeIn(tween(180)),
            exit = shrinkVertically(
                animationSpec = tween(200, easing = FastOutSlowInEasing),
                shrinkTowards = Alignment.Top
            ) + fadeOut(tween(150))
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .padding(horizontal = 10.dp)
                    .padding(bottom = 4.dp),
                shape = RoundedCornerShape(14.dp),
                color = colors.surfaceVariant.copy(alpha = 0.40f)
            ) {
                val renderedTab = activeDrawer ?: lastDrawerTab
                AnimatedContent(
                    targetState = renderedTab,
                    transitionSpec = { fadeIn(tween(150)).togetherWith(fadeOut(tween(120))) },
                    label = "drawerContent"
                ) { tab ->
                    Column(
                        modifier = Modifier
                            .verticalScroll(rememberScrollState())
                            .padding(8.dp)
                    ) {
                        when (tab) {
                            InputDrawerTab.Vars -> VarPanel(onInsert = ::insert)
                            InputDrawerTab.Fx -> FxPanel(onInsert = ::insert)
                            InputDrawerTab.Functions -> FunctionsPanel(onInsert = ::insert)
                        }
                    }
                }
            }
        }
    }

    val keypad: @Composable (Modifier, Boolean) -> Unit = { modifier, compact ->
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp)
                .padding(bottom = if (compact) 2.dp else 6.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 5.dp)
        ) {
            CALCULATOR_KEY_ROWS.forEach { row ->
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    row.forEach { key ->
                        val isWide = key.label == "0"
                        CalculatorKey(
                            label = key.label,
                            role = key.role,
                            onClick = {
                                when (key.label) {
                                    "AC" -> { updateEditor(editorState.clear()); calcHistory.clear() }
                                    "⌫" -> updateEditor(editorState.backspace())
                                    "EXE" -> evaluate()
                                    "\u00F7" -> insertTemplate(MathTemplate.Fraction)
                                    "\u00D7" -> insert("\u00D7")
                                    "\u2212" -> insert("\u2212")
                                    "," -> insert(",")
                                    else -> insert(key.label)
                                }
                            },
                            modifier = Modifier.weight(if (isWide) 2.1f else 1f),
                            compact = compact,
                            onLongClick = if (key.label == "⌫") {
                                { updateEditor(editorState.clear()) }
                            } else null
                        )
                    }
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(contentPadding)) {
        val landscape = maxWidth > maxHeight

        if (landscape) {
            Row(modifier = Modifier.fillMaxSize().background(colors.background)) {
                Column(modifier = Modifier.weight(1.08f).fillMaxHeight()) {
                    actionBar(Modifier)
                    displayArea(Modifier.weight(1f), 16.dp)
                }
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .padding(vertical = 8.dp)
                        .width(1.dp)
                        .background(colors.outlineVariant.copy(alpha = 0.55f))
                )
                Column(modifier = Modifier.weight(0.92f).fillMaxHeight().padding(top = 2.dp)) {
                    controlDock(Modifier, true)
                    expandedInputPanel(76.dp)
                    keypad(Modifier.weight(1f), true)
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize().background(colors.background)) {
                actionBar(Modifier)
                displayArea(Modifier.weight(0.42f), 20.dp)
                controlDock(Modifier, false)
                expandedInputPanel(116.dp)
                keypad(Modifier.weight(0.58f), false)
            }
        }

        if (resultDialog && result != null) {
            ResultDetailDialog(
                title = "Result",
                content = result!!.symbolic,
                secondary = result!!.numeric.takeIf { it.isNotBlank() && it != result!!.symbolic } ?: "",
                onDismiss = { resultDialog = false }
            )
        }

        AnimatedVisibility(
            visible = showSpinner,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(150))
        ) {
            Box(
                modifier = Modifier.fillMaxSize().background(colors.background.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = colors.primary, strokeWidth = 3.dp)
            }
        }
    }
}

@Composable
private fun ActionPillButton(
    text: String,
    active: Boolean,
    accentText: Boolean = false,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (active) colors.primaryContainer else colors.surfaceVariant.copy(alpha = 0.45f)
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = when {
                active -> colors.onPrimaryContainer
                accentText -> colors.primary
                else -> colors.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun DockIconButton(
    label: String,
    enabled: Boolean = true,
    fontSize: Float = 13f,
    minWidth: Float = 38f,
    minHeight: Float = 36f,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = minWidth.dp, minHeight = minHeight.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.Medium,
            color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.28f)
        )
    }
}

@Composable
private fun TemplatePill(label: String, accent: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(9.dp),
        color = if (accent) colors.primaryContainer else colors.surface.copy(alpha = 0.80f)
    ) {
        Text(
            text = label,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (accent) colors.onPrimaryContainer else colors.onSurface,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun DrawerTokenPill(label: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(9.dp),
        color = colors.surface.copy(alpha = 0.85f)
    ) {
        Text(
            text = label,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = colors.onSurface,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun GiacCommandDebugPanel(command: String, onCopy: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().padding(bottom = 5.dp),
        shape = RoundedCornerShape(10.dp),
        color = colors.surfaceVariant.copy(alpha = .58f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(
                text = "GIAC",
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = colors.primary
            )
            SelectionContainer(modifier = Modifier.weight(1f)) {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    Text(
                        text = command.ifEmpty { "—" },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        maxLines = 1,
                        color = colors.onSurface
                    )
                }
            }
            IconButton(
                onClick = onCopy,
                enabled = command.isNotEmpty(),
                modifier = Modifier.size(34.dp)
            ) {
                Text(
                    text = stringResource(R.string.btn_copy_short),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

data class HistoryLine(
    val input: String,
    val result: CalcResult,
    val id: Long = System.nanoTime()
)

private enum class KeyRole { Number, Operator, Equals, Clear, Backspace }
private data class KeySpec(val label: String, val role: KeyRole)

private val CALCULATOR_KEY_ROWS = listOf(
    listOf(KeySpec("AC", KeyRole.Clear), KeySpec("\u232B", KeyRole.Backspace), KeySpec("%", KeyRole.Operator), KeySpec("\u00F7", KeyRole.Operator)),
    listOf(KeySpec("7", KeyRole.Number), KeySpec("8", KeyRole.Number), KeySpec("9", KeyRole.Number), KeySpec("\u00D7", KeyRole.Operator)),
    listOf(KeySpec("4", KeyRole.Number), KeySpec("5", KeyRole.Number), KeySpec("6", KeyRole.Number), KeySpec("\u2212", KeyRole.Operator)),
    listOf(KeySpec("1", KeyRole.Number), KeySpec("2", KeyRole.Number), KeySpec("3", KeyRole.Number), KeySpec("+", KeyRole.Operator)),
    listOf(KeySpec("0", KeyRole.Number), KeySpec(".", KeyRole.Number), KeySpec(",", KeyRole.Number), KeySpec("EXE", KeyRole.Equals))
)

private val TEMPLATE_SHORTCUTS = listOf(
    "a/b" to MathTemplate.Fraction,
    "x²" to MathTemplate.Square,
    "xⁿ" to MathTemplate.Power,
    "√□" to MathTemplate.Sqrt,
    "ⁿ√" to MathTemplate.NthRoot,
    "( )" to MathTemplate.Parens,
    "|x|" to MathTemplate.Abs,
    "∫dx" to MathTemplate.IntegralIndef,
    "∫ₐᵇ" to MathTemplate.IntegralDef,
    "∑" to MathTemplate.Summation,
    "d/dx" to MathTemplate.Derivative,
    "lim" to MathTemplate.Limit,
    "[⋮]" to MathTemplate.Matrix2x2,
    "xₙ" to MathTemplate.Subscript,
    "Cₙᵏ" to MathTemplate.Binom
)

private val VAR_PANEL_ITEMS = listOf("x", "y", "z", "a", "b", "c", "n", "t", "k", "m", "pi", "e", ":=", ";", "(", ")", "[", "]", "{", "}", "->")

private val FX_PANEL_ITEMS = listOf(
    "sin(\u25A1)" to "sin", "cos(\u25A1)" to "cos", "tan(\u25A1)" to "tan",
    "asin(\u25A1)" to "asin", "acos(\u25A1)" to "acos", "atan(\u25A1)" to "atan",
    "ln(\u25A1)" to "ln", "log(\u25A1)" to "log", "sqrt(\u25A1)" to "sqrt",
    "abs(\u25A1)" to "abs", "exp(\u25A1)" to "exp", "^(\u25A1)" to "^"
)

private val FUNCTIONS_PANEL_ITEMS = listOf(
    "simplify(\u25A1)", "factor(\u25A1)", "expand(\u25A1)", "normal(\u25A1)", "solve(\u25A1=0,x)", "subst(\u25A1,x=\u25A1)",
    "diff(\u25A1,x)", "diff(\u25A1,x,2)", "integrate(\u25A1,x)", "integrate(\u25A1,x,0,1)", "limit(\u25A1,x=0)", "sum(\u25A1,k,1,n)",
    "det(\u25A1)", "inv(\u25A1)", "transpose(\u25A1)", "rank(\u25A1)",
    "ifactor(\u25A1)", "gcd(\u25A1,\u25A1)", "lcm(\u25A1,\u25A1)",
    "plot(\u25A1)", "plot3d(\u25A1)", "plotparam(\u25A1)", "plotlist(\u25A1)", "plotseq(\u25A1)", "plot(\u25A1,x=-5..5)",
    "makelist(\u25A1)", "makemat(\u25A1)", "fft(\u25A1)", "ifft(\u25A1)"
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CalculatorKey(
    label: String,
    role: KeyRole,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onLongClick: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    val bg = when (role) {
        KeyRole.Number -> colors.surfaceVariant.copy(alpha = 0.55f)
        KeyRole.Operator -> colors.primaryContainer
        KeyRole.Equals -> colors.primary
        KeyRole.Clear -> if (isSystemInDarkTheme()) colors.errorContainer.copy(alpha = 0.45f) else colors.errorContainer
        KeyRole.Backspace -> colors.surfaceVariant
    }
    val fg = when (role) {
        KeyRole.Equals -> colors.onPrimary
        KeyRole.Operator -> colors.onPrimaryContainer
        KeyRole.Clear -> colors.onErrorContainer
        else -> colors.onSurface
    }
    Surface(
        modifier = modifier
            .then(if (compact) Modifier.fillMaxSize() else Modifier.height(74.dp))
            .combinedClickable(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onClick()
                },
                onLongClick = onLongClick?.let { action ->
                    {
                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        action()
                    }
                }
            ),
        shape = RoundedCornerShape(if (compact) 10.dp else 12.dp),
        color = bg,
        contentColor = fg
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = when {
                        compact && label.length > 2 -> 13.sp
                        compact && (role == KeyRole.Number || label == ",") -> 20.sp
                        compact -> 17.sp
                        label.length > 2 -> 16.sp
                        role == KeyRole.Number || label == "," -> 24.sp
                        else -> 21.sp
                    },
                    fontWeight = if (role == KeyRole.Equals || role == KeyRole.Number || label == ",") FontWeight.Medium else FontWeight.Normal,
                    letterSpacing = 0.sp,
                    textAlign = TextAlign.Center
                )
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VarPanel(onInsert: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        VAR_PANEL_ITEMS.forEach { v ->
            DrawerTokenPill(v) { onInsert(v) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FxPanel(onInsert: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        FX_PANEL_ITEMS.forEach { (template, _) ->
            val short = template.replace("\u25A1", "")
            DrawerTokenPill(short) { onInsert(template) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FunctionsPanel(onInsert: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        FUNCTIONS_PANEL_ITEMS.forEach { template ->
            val short = template.replace("\u25A1", "").take(18)
            DrawerTokenPill(short) { onInsert(template) }
        }
    }
}
