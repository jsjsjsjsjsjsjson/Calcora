package dev.libchara.calcora.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import dev.libchara.calcora.engine.VarInfo
import dev.libchara.calcora.engine.VarKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class InputDrawerTab { Vars, Fx, Functions }

@Composable
fun CalculatorTabRoute(
    contentPadding: PaddingValues,
    workbench: WorkbenchController,
    restoreExpression: String?,
    restoreAstJson: String?,
    onRestoreConsumed: () -> Unit,
    onResult: (CalcResult) -> Unit,
    onPlotRequest: (String) -> Unit,
    onNavigateHelp: (String?) -> Unit,
    autocompleteEnabled: Boolean,
    syntaxHighlighting: Boolean
) {
    MainCalculatorScreen(
        contentPadding = contentPadding,
        calcState = workbench.calcState,
        calcResult = workbench.calcResult,
        calcMode = workbench.calcMode,
        calcHistory = workbench.calcHistory,
        onStateChange = { workbench.calcState = it },
        onResultChange = { workbench.calcResult = it },
        onModeChange = { workbench.calcMode = it },
        restoreExpression = restoreExpression,
        restoreAstJson = restoreAstJson,
        onRestoreConsumed = onRestoreConsumed,
        onResult = onResult,
        onPlotRequest = onPlotRequest,
        sessionTitle = workbench.activeSessionTitle,
        workspaceVars = workbench.workspaceVars,
        onOpenSessions = { workbench.sessionSheetOpen = true },
        onOpenVariables = { workbench.varSheetOpen = true },
        onNavigateHelp = onNavigateHelp,
        autocompleteEnabled = autocompleteEnabled,
        syntaxHighlighting = syntaxHighlighting
    )
}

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
    restoreAstJson: String? = null,
    onRestoreConsumed: () -> Unit,
    onResult: (CalcResult) -> Unit,
    onPlotRequest: (String) -> Unit,
    sessionTitle: String = "",
    workspaceVars: List<VarInfo> = emptyList(),
    onOpenSessions: () -> Unit = {},
    onOpenVariables: () -> Unit = {},
    onNavigateHelp: (String?) -> Unit,
    autocompleteEnabled: Boolean = true,
    syntaxHighlighting: Boolean = true,
) {
    var editorState by remember { mutableStateOf(calcState) }
    var result by remember { mutableStateOf(calcResult) }
    var mode by remember { mutableStateOf(calcMode) }

    LaunchedEffect(calcState) {
        if (editorState !== calcState) editorState = calcState
    }
    LaunchedEffect(calcResult) {
        if (result != calcResult) result = calcResult
    }
    LaunchedEffect(calcMode) {
        if (mode != calcMode) mode = calcMode
    }
    var activeDrawer by remember { mutableStateOf<InputDrawerTab?>(null) }
    var lastDrawerTab by remember { mutableStateOf(InputDrawerTab.Vars) }
    var giacDebugEnabled by rememberSaveable { mutableStateOf(false) }
    var previewPlotData by remember { mutableStateOf(calcResult?.plotData.orEmpty()) }

    var evaluating by remember { mutableStateOf(false) }
    var showSpinner by remember { mutableStateOf(false) }

    val currentWordInfo = remember(editorState.root, editorState.cursor) {
        editorState.currentWordWithRange()
    }
    var autocompleteVisible by remember { mutableStateOf(false) }

    var resultDialog by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val darkTheme = isSystemInDarkTheme()
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val view = LocalView.current
    val tapHaptic = remember(view) {
        { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); Unit }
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

    LaunchedEffect(restoreExpression, restoreAstJson) {
        val expression = restoreExpression
        if (!expression.isNullOrBlank()) {
            val restored = if ('□' in expression || expression.endsWith("()")) {
                MathEditorState().insertTemplateString(expression)
            } else {
                val cachedNode = restoreAstJson?.takeIf { it.isNotBlank() }?.let(MathAstCodec::fromJson)
                val node = cachedNode ?: withContext(Dispatchers.Default) { GiacEngine.parseAst(expression) }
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
        val inputAstJson = MathAstCodec.toJson(editorState.toRenderTree().first)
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
            }.copy(inputAstJson = inputAstJson)
            spinnerJob.cancel()
            calcHistory.add(HistoryLine(text, evaluated, inputAstJson = inputAstJson))
            if (calcHistory.size > 8) calcHistory.removeAt(0)
            listState.animateScrollToItem(maxOf(0, calcHistory.size - 1))
            result = evaluated
            onResult(evaluated)
            onResultChange(evaluated)
            evaluating = false
            showSpinner = false
        }
    }

    val latestEditor by rememberUpdatedState(editorState)
    val latestUpdateEditor by rememberUpdatedState(::updateEditor)
    val latestInsert by rememberUpdatedState(::insert)
    val latestInsertTemplate by rememberUpdatedState(::insertTemplate)
    val latestEvaluate by rememberUpdatedState(::evaluate)

    val onMoveLeft = remember { { latestUpdateEditor(latestEditor.moveLeft()) } }
    val onMoveUp = remember { { latestUpdateEditor(latestEditor.moveUp()) } }
    val onMoveDown = remember { { latestUpdateEditor(latestEditor.moveDown()) } }
    val onMoveRight = remember { { latestUpdateEditor(latestEditor.moveRight()) } }
    val onUndo = remember { { latestUpdateEditor(latestEditor.undo()) } }
    val onInsertHelp = remember { { latestInsert("help(□)") } }
    val onInsertToken = remember { { token: String -> latestInsert(token) } }
    val onInsertTpl = remember { { tpl: MathTemplate -> latestInsertTemplate(tpl) } }
    val onMatrixEditAction = remember {
        { addRow: Boolean, addCol: Boolean, rmRow: Boolean, rmCol: Boolean ->
            latestUpdateEditor(
                latestEditor.matrixEdit(
                    addRow = addRow,
                    addCol = addCol,
                    removeRow = rmRow,
                    removeCol = rmCol
                )
            )
        }
    }
    val onKeyClick = remember {
        { label: String ->
            when (label) {
                "AC" -> {
                    latestUpdateEditor(latestEditor.clear())
                    calcHistory.clear()
                }
                "⌫" -> latestUpdateEditor(latestEditor.backspace())
                "EXE" -> latestEvaluate()
                "\u00F7" -> latestInsertTemplate(MathTemplate.Fraction)
                "\u00D7" -> latestInsert("\u00D7")
                "\u2212" -> latestInsert("\u2212")
                else -> latestInsert(label)
            }
        }
    }
    val onBackspaceLongClick = remember { { latestUpdateEditor(latestEditor.clear()) } }
    val onToggleDebug = remember { { giacDebugEnabled = !giacDebugEnabled } }
    val onModeSelect = remember {
        { item: EvalMode ->
            mode = item
            onModeChange(item)
        }
    }
    val onToggleDrawer = remember {
        { tab: InputDrawerTab ->
            if (activeDrawer == tab) {
                activeDrawer = null
            } else {
                lastDrawerTab = tab
                activeDrawer = tab
            }
        }
    }

    val onRestoreAstNode = remember {
        { astJson: String, fallbackExpr: String ->
            val cached = MathAstCodec.fromJson(astJson)
            if (cached != null) {
                latestUpdateEditor(MathEditorState.fromMathNode(cached))
            } else {
                scope.launch {
                    val parsed = withContext(Dispatchers.Default) { GiacEngine.parseAst(fallbackExpr) }
                    latestUpdateEditor(MathEditorState.fromMathNode(parsed))
                }
            }
            Unit
        }
    }
    val onShowResultDetail = remember { { if (result?.primary?.isNotBlank() == true) resultDialog = true } }
    val onClearInput = remember { { latestUpdateEditor(latestEditor.clear()) } }

    val displayArea: @Composable (Modifier, Dp) -> Unit = { modifier, horizontalPadding ->
        Column(modifier = modifier.fillMaxWidth()) {
            InlineHistorySection(
                calcHistory = calcHistory,
                listState = listState,
                onRestoreAst = onRestoreAstNode,
                onPlotRequest = onPlotRequest,
                modifier = Modifier.weight(1f)
            )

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
                    ResultPlotPreviewSection(
                        visible = result?.isPlot == true,
                        displayedPlotData = result?.plotData?.takeIf { result?.isPlot == true } ?: previewPlotData,
                        onPlotRequest = onPlotRequest
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        if (!editorState.isEmpty) {
                            Text(
                                "×",
                                fontSize = 16.sp,
                                color = colors.onSurface.copy(alpha = 0.35f),
                                modifier = Modifier
                                    .clickable(onClick = onClearInput)
                                    .padding(end = 8.dp, bottom = 2.dp)
                            )
                        }
                        NaturalMathEditor(
                            state = editorState,
                            onStateChange = latestUpdateEditor,
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                            fontSize = 25f,
                            syntaxHighlighting = syntaxHighlighting,
                            onDone = latestEvaluate
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    ResultDisplaySection(
                        result = result,
                        onShowDetail = onShowResultDetail
                    )
                }

                val word = currentWordInfo?.first.orEmpty()
                val helpReady = HelpParser.isReady.value
                var autocompleteHints by remember { mutableStateOf<List<HelpParser.Scored>>(emptyList()) }
                LaunchedEffect(word, helpReady, autocompleteEnabled) {
                    if (!autocompleteEnabled || word.isEmpty()) {
                        autocompleteHints = emptyList()
                        autocompleteVisible = false
                    } else {
                        val scored = withContext(Dispatchers.Default) {
                            GiacEngine.helpSearchScored(word).take(8)
                        }
                        autocompleteHints = scored
                        autocompleteVisible = scored.isNotEmpty()
                    }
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

    val canUndo = editorState.canUndo
    val inMatrix = editorState.isInsideMatrix()

    BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(contentPadding)) {
        val landscape = maxWidth > maxHeight

        if (landscape) {
            Row(modifier = Modifier.fillMaxSize().background(colors.background)) {
                Column(modifier = Modifier.weight(1.08f).fillMaxHeight()) {
                    CalculatorActionBar(
                        mode = mode,
                        onModeChange = onModeSelect,
                        giacDebugEnabled = giacDebugEnabled,
                        onToggleDebug = onToggleDebug,
                        sessionTitle = sessionTitle,
                        varCount = workspaceVars.size,
                        onOpenSessions = onOpenSessions
                    )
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
                    CalculatorControlDock(
                        compact = true,
                        canUndo = canUndo,
                        inMatrix = inMatrix,
                        activeDrawer = activeDrawer,
                        tapHaptic = tapHaptic,
                        onMoveLeft = onMoveLeft,
                        onMoveUp = onMoveUp,
                        onMoveDown = onMoveDown,
                        onMoveRight = onMoveRight,
                        onUndo = onUndo,
                        onInsertHelp = onInsertHelp,
                        onToggleDrawer = onToggleDrawer,
                        onMatrixEdit = onMatrixEditAction,
                        onInsertTemplate = onInsertTpl
                    )
                    CalculatorDrawerPanel(
                        activeDrawer = activeDrawer,
                        lastDrawerTab = lastDrawerTab,
                        maxHeight = 76.dp,
                        workspaceVars = workspaceVars,
                        onInsertToken = onInsertToken,
                        onOpenVariables = onOpenVariables
                    )
                    CalculatorKeypad(
                        compact = true,
                        darkTheme = darkTheme,
                        onKeyClick = onKeyClick,
                        onBackspaceLongClick = onBackspaceLongClick,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize().background(colors.background)) {
                CalculatorActionBar(
                    mode = mode,
                    onModeChange = onModeSelect,
                    giacDebugEnabled = giacDebugEnabled,
                    onToggleDebug = onToggleDebug,
                    sessionTitle = sessionTitle,
                    varCount = workspaceVars.size,
                    onOpenSessions = onOpenSessions
                )
                displayArea(Modifier.weight(0.42f), 20.dp)
                CalculatorControlDock(
                    compact = false,
                    canUndo = canUndo,
                    inMatrix = inMatrix,
                    activeDrawer = activeDrawer,
                    tapHaptic = tapHaptic,
                    onMoveLeft = onMoveLeft,
                    onMoveUp = onMoveUp,
                    onMoveDown = onMoveDown,
                    onMoveRight = onMoveRight,
                    onUndo = onUndo,
                    onInsertHelp = onInsertHelp,
                    onToggleDrawer = onToggleDrawer,
                    onMatrixEdit = onMatrixEditAction,
                    onInsertTemplate = onInsertTpl
                )
                CalculatorDrawerPanel(
                    activeDrawer = activeDrawer,
                    lastDrawerTab = lastDrawerTab,
                    maxHeight = 116.dp,
                    workspaceVars = workspaceVars,
                    onInsertToken = onInsertToken,
                    onOpenVariables = onOpenVariables
                )
                CalculatorKeypad(
                    compact = false,
                    darkTheme = darkTheme,
                    onKeyClick = onKeyClick,
                    onBackspaceLongClick = onBackspaceLongClick,
                    modifier = Modifier.weight(0.58f)
                )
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

private fun resolveDisplayArgs(calcResult: CalcResult): Triple<String, MathSource, String> =
    if (!calcResult.isError && calcResult.astJson.isNotBlank()) {
        Triple(calcResult.primary, MathSource.Xcas, calcResult.astJson)
    } else if (!calcResult.isError && calcResult.latex.isNotBlank()) {
        Triple(calcResult.latex, MathSource.Latex, "")
    } else {
        Triple(calcResult.primary, MathSource.Xcas, "")
    }

@Composable
private fun InlineHistorySection(
    calcHistory: SnapshotStateList<HistoryLine>,
    listState: LazyListState,
    onRestoreAst: (String, String) -> Unit,
    onPlotRequest: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    if (calcHistory.isEmpty()) {
        Spacer(modifier)
        return
    }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.End
    ) {
        items(calcHistory, key = { it.id }) { line ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = tween(160),
                        placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                        fadeOutSpec = tween(140)
                    )
                    .padding(vertical = 3.dp),
                horizontalAlignment = Alignment.End
            ) {
                NaturalMathView(
                    source = line.input,
                    astJson = line.inputAstJson,
                    fontSize = 13f,
                    color = colors.onSurface.copy(alpha = 0.5f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onRestoreAst(line.inputAstJson, line.input) }
                )
                if (line.result.isPlot) {
                    Text(
                        text = stringResource(R.string.btn_view_plot) + "  ›",
                        fontSize = 13.sp,
                        color = colors.primary.copy(alpha = 0.75f),
                        modifier = Modifier
                            .clickable { onPlotRequest(line.result.plotData) }
                            .padding(vertical = 3.dp)
                    )
                } else {
                    val (historySource, historyKind, historyAst) = resolveDisplayArgs(line.result)
                    NaturalMathView(
                        source = historySource,
                        sourceKind = historyKind,
                        astJson = historyAst,
                        fontSize = 15f,
                        color = if (line.result.isError) colors.error.copy(alpha = 0.65f) else colors.primary.copy(alpha = 0.75f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onRestoreAst(line.result.astJson, line.result.primary) }
                    )
                }
                Spacer(Modifier.height(1.dp))
                Box(modifier = Modifier.fillMaxWidth().height(0.5.dp).background(colors.onSurface.copy(alpha = 0.08f)))
            }
        }
    }
}

@Composable
private fun ResultPlotPreviewSection(
    visible: Boolean,
    displayedPlotData: String,
    onPlotRequest: (String) -> Unit
) {
    AnimatedVisibility(
        visible = visible,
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
        PlotPreviewCard(
            plotData = displayedPlotData,
            onClick = { onPlotRequest(displayedPlotData) },
            modifier = Modifier.padding(bottom = 6.dp)
        )
    }
}

@Composable
private fun ResultDisplaySection(
    result: CalcResult?,
    onShowDetail: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    if (result?.isPlot == true) return

    AnimatedContent(
        targetState = result?.let(::resolveDisplayArgs) ?: Triple("", MathSource.Xcas, ""),
        transitionSpec = { (fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 8 }).togetherWith(fadeOut(tween(130))) },
        label = "result",
        modifier = Modifier.fillMaxWidth().clickable(onClick = onShowDetail)
    ) { (text, sourceKind, astJson) ->
        val resultSize = when {
            text.length > 40 -> 18f
            text.length > 20 -> 22f
            else -> 26f
        }
        NaturalMathView(
            source = text,
            sourceKind = sourceKind,
            astJson = astJson,
            fontSize = resultSize,
            color = if (result?.isError == true) colors.error else colors.primary,
            modifier = Modifier.fillMaxWidth(),
            minHeight = 42.dp
        )
    }
    val num = result?.numeric?.takeIf { it.isNotBlank() && it != result.primary && result.isError != true }
    if (num != null) {
        val hasAst = result.numericAstJson.isNotBlank()
        val tn = if (hasAst) num else result.numericLatex.takeIf { it.isNotBlank() }
            ?: if (num.length > 200) num.take(200) + "…" else num
        val numericKind = if (result.numericLatex.isBlank()) MathSource.Xcas else MathSource.Latex
        NaturalMathView(
            source = tn,
            sourceKind = numericKind,
            astJson = result.numericAstJson,
            fontSize = 14f,
            color = colors.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun CalculatorActionBar(
    mode: EvalMode,
    onModeChange: (EvalMode) -> Unit,
    giacDebugEnabled: Boolean,
    onToggleDebug: () -> Unit,
    sessionTitle: String,
    varCount: Int,
    onOpenSessions: () -> Unit,
    modifier: Modifier = Modifier
) {
    val autoLabel = stringResource(R.string.eval_auto)
    val exactLabel = stringResource(R.string.eval_exact)
    val approxLabel = stringResource(R.string.eval_approx)
    val rawLabel = stringResource(R.string.eval_raw)
    val defaultSessionName = stringResource(R.string.session_default_name)
    val shownTitle = remember(sessionTitle, defaultSessionName) {
        sessionTitle.ifBlank { defaultSessionName }.let {
            if (it.length > 10) it.take(9) + "\u2026" else it
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SegmentedSlidingBar(
            items = EvalMode.entries,
            selectedItem = mode,
            labelFor = { item ->
                when (item) {
                    EvalMode.Auto -> autoLabel
                    EvalMode.Exact -> exactLabel
                    EvalMode.Approx -> approxLabel
                    EvalMode.RawXcas -> rawLabel
                }
            },
            onSelect = onModeChange,
            height = 32.dp,
            modifier = Modifier.weight(1f)
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ActionPillButton(
                text = "DBG",
                active = giacDebugEnabled,
                onClick = onToggleDebug
            )
            ActionPillButton(
                text = "$shownTitle \u00B7 $varCount",
                active = false,
                accentText = true,
                onClick = onOpenSessions
            )
        }
    }
}

@Composable
private fun CalculatorControlDock(
    compact: Boolean,
    canUndo: Boolean,
    inMatrix: Boolean,
    activeDrawer: InputDrawerTab?,
    tapHaptic: () -> Unit,
    onMoveLeft: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onMoveRight: () -> Unit,
    onUndo: () -> Unit,
    onInsertHelp: () -> Unit,
    onToggleDrawer: (InputDrawerTab) -> Unit,
    onMatrixEdit: (Boolean, Boolean, Boolean, Boolean) -> Unit,
    onInsertTemplate: (MathTemplate) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val dockShape = remember { RoundedCornerShape(14.dp) }
    val clusterShape = remember { RoundedCornerShape(10.dp) }
    val tabShape = remember { RoundedCornerShape(8.dp) }
    val clusterBg = colors.surface.copy(alpha = 0.72f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = if (compact) 2.dp else 4.dp)
            .clip(dockShape)
            .background(colors.surfaceVariant.copy(alpha = 0.36f))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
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
                    Row(
                        modifier = Modifier
                            .clip(clusterShape)
                            .background(clusterBg)
                            .padding(horizontal = 2.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DockIconButton("◀", fontSize = 14f, minWidth = arrowMinW, minHeight = arrowMinH) {
                            tapHaptic(); onMoveLeft()
                        }
                        DockIconButton("▲", fontSize = 12f, minWidth = arrowMinW, minHeight = arrowMinH) {
                            tapHaptic(); onMoveUp()
                        }
                        DockIconButton("▼", fontSize = 12f, minWidth = arrowMinW, minHeight = arrowMinH) {
                            tapHaptic(); onMoveDown()
                        }
                        DockIconButton("▶", fontSize = 14f, minWidth = arrowMinW, minHeight = arrowMinH) {
                            tapHaptic(); onMoveRight()
                        }
                    }
                    Row(
                        modifier = Modifier
                            .clip(clusterShape)
                            .background(clusterBg)
                            .padding(horizontal = 2.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        DockIconButton("↶", enabled = canUndo, fontSize = 15f, minWidth = 34f, minHeight = arrowMinH) {
                            tapHaptic(); onUndo()
                        }
                        DockIconButton("?", fontSize = 14f, minWidth = 34f, minHeight = arrowMinH) {
                            tapHaptic(); onInsertHelp()
                        }
                    }
                }

                Spacer(Modifier.width(6.dp))

                Row(
                    modifier = Modifier
                        .clip(clusterShape)
                        .background(colors.surface.copy(alpha = 0.6f))
                        .padding(2.dp),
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
                            animationSpec = tween(150),
                            label = "drawerTabBg"
                        )
                        val tabFg by animateColorAsState(
                            targetValue = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                            animationSpec = tween(150),
                            label = "drawerTabFg"
                        )
                        Box(
                            modifier = Modifier
                                .defaultMinSize(minHeight = 32.dp)
                                .clip(tabShape)
                                .background(tabBg)
                                .clickable {
                                    tapHaptic()
                                    onToggleDrawer(tab)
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

            HorizontalDivider(
                thickness = 0.5.dp,
                color = colors.outlineVariant.copy(alpha = 0.35f)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 6.dp, vertical = if (compact) 3.dp else 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (inMatrix) {
                    TemplatePill("+R", accent = true) { tapHaptic(); onMatrixEdit(true, false, false, false) }
                    TemplatePill("+C", accent = true) { tapHaptic(); onMatrixEdit(false, true, false, false) }
                    TemplatePill("−R", accent = true) { tapHaptic(); onMatrixEdit(false, false, true, false) }
                    TemplatePill("−C", accent = true) { tapHaptic(); onMatrixEdit(false, false, false, true) }
                }
                TEMPLATE_SHORTCUTS.forEach { (label, template) ->
                    TemplatePill(label) {
                        tapHaptic()
                        onInsertTemplate(template)
                    }
                }
            }
        }
    }
}

@Composable
private fun CalculatorDrawerPanel(
    activeDrawer: InputDrawerTab?,
    lastDrawerTab: InputDrawerTab,
    maxHeight: Dp,
    workspaceVars: List<VarInfo>,
    onInsertToken: (String) -> Unit,
    onOpenVariables: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    AnimatedVisibility(
        visible = activeDrawer != null,
        enter = expandVertically(
            animationSpec = tween(170, easing = FastOutSlowInEasing),
            expandFrom = Alignment.Top
        ) + fadeIn(tween(130)),
        exit = shrinkVertically(
            animationSpec = tween(150, easing = FastOutSlowInEasing),
            shrinkTowards = Alignment.Top
        ) + fadeOut(tween(110))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .padding(horizontal = 10.dp)
                .padding(bottom = 4.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surfaceVariant.copy(alpha = 0.40f))
        ) {
            val renderedTab = activeDrawer ?: lastDrawerTab
            AnimatedContent(
                targetState = renderedTab,
                transitionSpec = { fadeIn(tween(120)).togetherWith(fadeOut(tween(100))) },
                label = "drawerContent"
            ) { tab ->
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp)
                ) {
                    when (tab) {
                        InputDrawerTab.Vars -> VarPanel(
                            workspaceVars = workspaceVars,
                            onInsert = onInsertToken,
                            onManage = onOpenVariables
                        )
                        InputDrawerTab.Fx -> FxPanel(onInsert = onInsertToken)
                        InputDrawerTab.Functions -> FunctionsPanel(onInsert = onInsertToken)
                    }
                }
            }
        }
    }
}

@Composable
private fun CalculatorKeypad(
    compact: Boolean,
    darkTheme: Boolean,
    onKeyClick: (String) -> Unit,
    onBackspaceLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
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
                        darkTheme = darkTheme,
                        onClick = { onKeyClick(key.label) },
                        modifier = Modifier.weight(if (isWide) 2.1f else 1f),
                        compact = compact,
                        onLongClick = if (key.label == "⌫") onBackspaceLongClick else null
                    )
                }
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
    Box(
        modifier = Modifier
            .height(32.dp)
            .widthIn(max = 128.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) colors.primaryContainer else colors.surfaceVariant.copy(alpha = 0.45f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = when {
                active -> colors.onPrimaryContainer
                accentText -> colors.primary
                else -> colors.onSurfaceVariant
            }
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
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (accent) colors.primaryContainer else colors.surface.copy(alpha = 0.80f))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (accent) colors.onPrimaryContainer else colors.onSurface
        )
    }
}

@Composable
private fun DrawerTokenPill(
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (highlighted) colors.primaryContainer else colors.surface.copy(alpha = 0.85f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = FontFamily.Monospace,
            fontSize = 12.sp,
            fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
            color = if (highlighted) colors.onPrimaryContainer else colors.onSurface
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
    val inputAstJson: String = "",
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
    darkTheme: Boolean,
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
        KeyRole.Clear -> if (darkTheme) colors.errorContainer.copy(alpha = 0.45f) else colors.errorContainer
        KeyRole.Backspace -> colors.surfaceVariant
    }
    val fg = when (role) {
        KeyRole.Equals -> colors.onPrimary
        KeyRole.Operator -> colors.onPrimaryContainer
        KeyRole.Clear -> colors.onErrorContainer
        else -> colors.onSurface
    }
    val shape = remember(compact) { RoundedCornerShape(if (compact) 10.dp else 12.dp) }
    Box(
        modifier = modifier
            .then(if (compact) Modifier.fillMaxSize() else Modifier.height(74.dp))
            .clip(shape)
            .background(bg)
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
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = fg,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VarPanel(
    workspaceVars: List<VarInfo>,
    onInsert: (String) -> Unit,
    onManage: () -> Unit
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        DrawerTokenPill(
            label = stringResource(R.string.vars_manage),
            highlighted = true,
            onClick = onManage
        )
        DrawerTokenPill(label = "ans()", highlighted = true) { onInsert("ans()") }
        workspaceVars.forEach { v ->
            val label = if (v.kind == VarKind.Func) "${v.name}(\u2026)" else v.name
            val insertToken = if (v.kind == VarKind.Func) "${v.name}(\u25A1)" else v.name
            DrawerTokenPill(label = label, highlighted = true) { onInsert(insertToken) }
        }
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
