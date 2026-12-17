package dev.libchara.calcora.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.libchara.calcora.R
import dev.libchara.calcora.data.BinarySampleType
import dev.libchara.calcora.data.DataExportCodec
import dev.libchara.calcora.data.DataExportFormat
import dev.libchara.calcora.data.DataExportOptions
import dev.libchara.calcora.data.DataExportResult
import dev.libchara.calcora.data.DataImportKind
import dev.libchara.calcora.data.DataImportOptions
import dev.libchara.calcora.data.DataImportParser
import dev.libchara.calcora.data.DataImportPreview
import dev.libchara.calcora.data.DataImportSource
import dev.libchara.calcora.data.DataOutputShape
import dev.libchara.calcora.data.ExportListOrientation
import dev.libchara.calcora.data.ExportedVarData
import dev.libchara.calcora.data.RelativeTimeInfo
import dev.libchara.calcora.data.WavEncoding
import dev.libchara.calcora.data.WorkspaceSession
import dev.libchara.calcora.data.computeRelativeTime
import dev.libchara.calcora.engine.EvalMode
import dev.libchara.calcora.engine.MathAstCodec
import dev.libchara.calcora.engine.MathEditorState
import dev.libchara.calcora.engine.MathTemplate
import dev.libchara.calcora.engine.VarInfo
import dev.libchara.calcora.engine.VarKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class VarFilter { All, Var, Func, Assume }

@Composable
private fun WorkbenchSheetContainer(
    visible: Boolean,
    title: String,
    onDismiss: () -> Unit,
    headerActions: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    val visibleState = remember { MutableTransitionState(false) }
    visibleState.targetState = visible
    if (!visibleState.currentState && !visibleState.targetState && visibleState.isIdle) return

    val colors = MaterialTheme.colorScheme
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.BottomCenter
        ) {
            AnimatedVisibility(
                visibleState = visibleState,
                enter = fadeIn(tween(180)),
                exit = fadeOut(tween(160))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.42f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onDismiss
                        )
                )
            }
            AnimatedVisibility(
                visibleState = visibleState,
                enter = slideInVertically(
                    animationSpec = tween(220, easing = FastOutSlowInEasing),
                    initialOffsetY = { it }
                ) + fadeIn(tween(180)),
                exit = slideOutVertically(
                    animationSpec = tween(180, easing = FastOutSlowInEasing),
                    targetOffsetY = { it }
                ) + fadeOut(tween(140))
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 640.dp)
                        .fillMaxHeight(0.84f)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        ),
                    shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                    color = colors.surface,
                    tonalElevation = 4.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .navigationBarsPadding()
                            .imePadding()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .padding(bottom = 10.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(colors.outlineVariant)
                                .height(4.dp)
                                .widthIn(min = 36.dp)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            headerActions()
                            TextButton(onClick = onDismiss) {
                                Text("\u2715", fontSize = 16.sp, color = colors.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        content()
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactSheetButton(
    label: String,
    accent: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val container = when {
        destructive -> colors.errorContainer.copy(alpha = 0.7f)
        accent -> colors.primaryContainer
        else -> colors.surfaceVariant.copy(alpha = 0.65f)
    }
    val textColor = when {
        !enabled -> colors.onSurface.copy(alpha = 0.35f)
        destructive -> colors.onErrorContainer
        accent -> colors.onPrimaryContainer
        else -> colors.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(container)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = textColor,
            maxLines = 1
        )
    }
}

@Composable
private fun formatRelativeTimeLabel(updatedAtMs: Long, nowMs: Long): String {
    return when (val info = computeRelativeTime(updatedAtMs, nowMs)) {
        RelativeTimeInfo.JustNow -> stringResource(R.string.session_time_just_now)
        is RelativeTimeInfo.MinutesAgo -> stringResource(R.string.session_time_minutes, info.minutes)
        is RelativeTimeInfo.HoursAgo -> stringResource(R.string.session_time_hours, info.hours)
        is RelativeTimeInfo.DaysAgo -> stringResource(R.string.session_time_days, info.days)
    }
}

@Composable
fun SessionManagerSheet(
    visible: Boolean,
    workbench: WorkbenchController,
    defaultMode: EvalMode,
    onDismiss: () -> Unit,
    onExportSession: ((WorkspaceSession) -> Unit)? = null,
    onImportSession: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val nowMs = remember(workbench.sessions, visible) { workbench.nowEpochMs() }
    val defaultBaseName = stringResource(R.string.session_default_name)

    var showCreateDialog by remember { mutableStateOf(false) }
    var showForkDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<WorkspaceSession?>(null) }

    WorkbenchSheetContainer(
        visible = visible,
        title = stringResource(R.string.session_title),
        onDismiss = onDismiss,
        headerActions = {
            if (onImportSession != null) {
                CompactSheetButton(
                    label = stringResource(R.string.session_import),
                    onClick = onImportSession
                )
            }
            CompactSheetButton(
                label = stringResource(R.string.session_fork),
                onClick = { showForkDialog = true }
            )
            CompactSheetButton(
                label = stringResource(R.string.session_new),
                accent = true,
                onClick = { showCreateDialog = true }
            )
        }
    ) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(workbench.sessions, key = { it.id }) { session ->
                val isActive = session.id == workbench.activeSessionId
                val cardShape = remember { RoundedCornerShape(14.dp) }
                val cardModifier = Modifier
                    .fillMaxWidth()
                    .animateItem(
                        fadeInSpec = tween(180),
                        placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                        fadeOutSpec = tween(150)
                    )
                    .clip(cardShape)
                    .then(
                        if (isActive) Modifier.border(1.5.dp, colors.primary, cardShape)
                        else Modifier
                    )
                    .background(
                        if (isActive) colors.primaryContainer.copy(alpha = 0.30f)
                        else colors.surfaceVariant.copy(alpha = 0.40f)
                    )
                    .clickable { workbench.switchSessionAsync(session.id) }
                Box(modifier = cardModifier) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = session.title,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isActive) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(colors.primary)
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = stringResource(R.string.session_active),
                                            color = colors.onPrimary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                            val varsLabel = stringResource(R.string.session_vars_count, session.varCount)
                            val timeLabel = formatRelativeTimeLabel(session.updatedAt, nowMs)
                            Text(
                                text = "$varsLabel · ${session.evalMode.label} · $timeLabel",
                                fontSize = 12.sp,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (onExportSession != null) {
                                CompactSheetButton(
                                    label = stringResource(R.string.session_export),
                                    onClick = { onExportSession(session) }
                                )
                            }
                            CompactSheetButton(
                                label = stringResource(R.string.session_rename),
                                onClick = { renameTarget = session }
                            )
                            CompactSheetButton(
                                label = stringResource(R.string.session_delete),
                                destructive = true,
                                onClick = { workbench.deleteSessionAsync(session.id, defaultBaseName, defaultMode) }
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        val suggested = "$defaultBaseName ${workbench.sessions.size + 1}"
        SessionNameDialog(
            title = stringResource(R.string.session_new),
            subtitle = stringResource(R.string.session_new_prompt),
            initialName = suggested,
            confirmLabel = stringResource(R.string.btn_create),
            onDismiss = { showCreateDialog = false },
            onConfirm = { name ->
                showCreateDialog = false
                workbench.createNewSessionAsync(name, defaultMode)
            }
        )
    }

    if (showForkDialog) {
        val suggested = stringResource(
            R.string.session_fork_prefix,
            workbench.activeSessionTitle.ifBlank { defaultBaseName }
        )
        SessionNameDialog(
            title = stringResource(R.string.session_fork),
            subtitle = null,
            initialName = suggested,
            confirmLabel = stringResource(R.string.btn_create),
            onDismiss = { showForkDialog = false },
            onConfirm = { name ->
                showForkDialog = false
                workbench.forkActiveSessionAsync(name)
            }
        )
    }

    renameTarget?.let { target ->
        SessionNameDialog(
            title = stringResource(R.string.session_rename),
            subtitle = null,
            initialName = target.title,
            confirmLabel = stringResource(R.string.btn_save),
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                renameTarget = null
                workbench.renameSessionAsync(target.id, name)
            }
        )
    }
}

@Composable
private fun SessionNameDialog(
    title: String,
    subtitle: String?,
    initialName: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                subtitle?.let {
                    Text(it, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    placeholder = { Text(stringResource(R.string.session_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.trim().isNotEmpty(),
                onClick = { onConfirm(name) }
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VariableManagerSheet(
    visible: Boolean,
    workbench: WorkbenchController,
    onDismiss: () -> Unit,
    onImportData: (() -> Unit)? = null,
    exportSupported: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    var filter by remember { mutableStateOf(VarFilter.All) }
    val allVars = workbench.workspaceVars
    val filtered = remember(allVars, filter) {
        when (filter) {
            VarFilter.All -> allVars
            VarFilter.Var -> allVars.filter { it.kind == VarKind.Var || it.kind == VarKind.Plot }
            VarFilter.Func -> allVars.filter { it.kind == VarKind.Func }
            VarFilter.Assume -> allVars.filter { it.kind == VarKind.Assume }
        }
    }

    WorkbenchSheetContainer(
        visible = visible,
        title = stringResource(R.string.vars_title),
        onDismiss = onDismiss
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CompactSheetButton(
                label = stringResource(R.string.vars_add_var),
                accent = true,
                onClick = { workbench.varEditorRequest = VarEditorRequest.Variable(null) }
            )
            CompactSheetButton(
                label = stringResource(R.string.vars_add_func),
                accent = true,
                onClick = { workbench.varEditorRequest = VarEditorRequest.Function(null) }
            )
            CompactSheetButton(
                label = stringResource(R.string.vars_add_assume),
                accent = true,
                onClick = { workbench.varEditorRequest = VarEditorRequest.Assume("") }
            )
            if (onImportData != null) {
                CompactSheetButton(
                    label = stringResource(R.string.vars_import_data),
                    accent = true,
                    onClick = onImportData
                )
            }
            CompactSheetButton(
                label = stringResource(R.string.vars_clear_all),
                destructive = true,
                enabled = allVars.isNotEmpty(),
                onClick = { workbench.clearAllVariablesAsync() }
            )
        }

        Spacer(Modifier.height(10.dp))

        val allLabel = stringResource(R.string.vars_filter_all)
        val varLabel = stringResource(R.string.vars_filter_var)
        val funcLabel = stringResource(R.string.vars_filter_func)
        val assumeLabel = stringResource(R.string.vars_filter_assume)
        val counts = remember(allVars) {
            val varCount = allVars.count { it.kind == VarKind.Var || it.kind == VarKind.Plot }
            val funcCount = allVars.count { it.kind == VarKind.Func }
            val assumeCount = allVars.count { it.kind == VarKind.Assume }
            mapOf(
                VarFilter.All to allVars.size,
                VarFilter.Var to varCount,
                VarFilter.Func to funcCount,
                VarFilter.Assume to assumeCount
            )
        }
        SegmentedSlidingBar(
            items = VarFilter.entries,
            selectedItem = filter,
            labelFor = { tab ->
                val base = when (tab) {
                    VarFilter.All -> allLabel
                    VarFilter.Var -> varLabel
                    VarFilter.Func -> funcLabel
                    VarFilter.Assume -> assumeLabel
                }
                "$base (${counts[tab] ?: 0})"
            },
            onSelect = { filter = it },
            height = 32.dp,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(10.dp))

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(24.dp)
                ) {
                    Text(
                        text = stringResource(R.string.vars_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = stringResource(R.string.vars_empty_desc),
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(filtered, key = { "${it.kind.wireName}:${it.name}" }) { item ->
                    VariableCard(
                        info = item,
                        modifier = Modifier.animateItem(
                            fadeInSpec = tween(160),
                            placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                            fadeOutSpec = tween(140)
                        ),
                        onInsert = { workbench.insertVariableToken(item) },
                        onEdit = {
                            workbench.varEditorRequest = when (item.kind) {
                                VarKind.Func -> VarEditorRequest.Function(item)
                                VarKind.Assume -> VarEditorRequest.Assume(item.name)
                                VarKind.Var -> VarEditorRequest.Variable(item)
                                VarKind.Plot -> null
                            }
                        },
                        onPurge = { workbench.purgeVariableAsync(item.name) },
                        onExport = if (exportSupported && item.kind == VarKind.Var && item.exportable) {
                            { workbench.dataExportRequest = item }
                        } else null
                    )
                }
            }
        }
    }
}

@Composable
private fun VariableCard(
    info: VarInfo,
    modifier: Modifier = Modifier,
    onInsert: () -> Unit,
    onEdit: () -> Unit,
    onPurge: () -> Unit,
    onExport: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val (badgeLabel, badgeContainer, badgeContent) = when (info.kind) {
        VarKind.Var -> Triple(
            stringResource(R.string.vars_badge_var),
            colors.primaryContainer,
            colors.onPrimaryContainer
        )
        VarKind.Func -> Triple(
            stringResource(R.string.vars_badge_func),
            colors.secondaryContainer,
            colors.onSecondaryContainer
        )
        VarKind.Assume -> Triple(
            stringResource(R.string.vars_badge_assume),
            colors.tertiaryContainer,
            colors.onTertiaryContainer
        )
        VarKind.Plot -> Triple(
            stringResource(R.string.vars_badge_plot),
            colors.surfaceVariant,
            colors.onSurfaceVariant
        )
    }

    val signature = if (info.kind == VarKind.Func) {
        "${info.name}(${info.params.joinToString(", ")})"
    } else {
        info.name
    }

    ElevatedCard(
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(shape = RoundedCornerShape(6.dp), color = badgeContainer) {
                    Text(
                        text = badgeLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeContent,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                Text(
                    text = signature,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))

            if (info.astJson.isNotBlank()) {
                NaturalMathView(
                    source = info.valueText,
                    astJson = info.astJson,
                    fontSize = 18f,
                    color = colors.onSurface,
                    modifier = Modifier.fillMaxWidth(),
                    minHeight = 32.dp
                )
            } else {
                Text(
                    text = info.valueText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (info.approxText.isNotBlank()) {
                Text(
                    text = "\u2248 ${info.approxText}",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = colors.primary
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactSheetButton(
                    label = stringResource(R.string.btn_insert),
                    accent = true,
                    onClick = onInsert
                )
                if (info.kind != VarKind.Plot) {
                    CompactSheetButton(
                        label = stringResource(R.string.btn_edit),
                        onClick = onEdit
                    )
                }
                if (onExport != null) {
                    CompactSheetButton(
                        label = stringResource(R.string.vars_export_data),
                        onClick = onExport
                    )
                }
                CompactSheetButton(
                    label = stringResource(R.string.btn_purge),
                    destructive = true,
                    onClick = onPurge
                )
            }
        }
    }
}

@Composable
fun VariableEditorDialog(
    request: VarEditorRequest,
    workbench: WorkbenchController,
    syntaxHighlighting: Boolean,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    val existingVar = (request as? VarEditorRequest.Variable)?.existing
    val existingFunc = (request as? VarEditorRequest.Function)?.existing
    val isEditing = existingVar != null || existingFunc != null

    var name by remember(request) {
        mutableStateOf(
            when (request) {
                is VarEditorRequest.Variable -> request.existing?.name.orEmpty()
                is VarEditorRequest.Function -> request.existing?.name.orEmpty()
                is VarEditorRequest.Assume -> request.initialName
            }
        )
    }
    var params by remember(request) {
        mutableStateOf(
            existingFunc?.params?.joinToString(", ")?.ifBlank { "x" } ?: "x"
        )
    }
    var editorState by remember(request) {
        mutableStateOf(
            when (request) {
                is VarEditorRequest.Variable -> request.existing?.let {
                    MathEditorState.fromXcas(it.valueText, MathAstCodec.fromJson(it.astJson))
                } ?: MathEditorState()
                is VarEditorRequest.Function -> request.existing?.let {
                    val expr = it.bodyText.ifBlank { it.valueText }
                    MathEditorState.fromXcas(expr, MathAstCodec.fromJson(it.bodyAstJson))
                } ?: MathEditorState()
                is VarEditorRequest.Assume -> MathEditorState()
            }
        )
    }
    var constraint by remember(request) { mutableStateOf("> 0") }
    var errorMessage by remember(request) { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }

    val title = when (request) {
        is VarEditorRequest.Variable ->
            stringResource(if (existingVar != null) R.string.vars_edit_var_title else R.string.vars_new_var_title)
        is VarEditorRequest.Function ->
            stringResource(if (existingFunc != null) R.string.vars_edit_func_title else R.string.vars_new_func_title)
        is VarEditorRequest.Assume ->
            stringResource(R.string.vars_new_assume_title)
    }

    fun submit() {
        if (saving) return
        saving = true
        errorMessage = ""
        scope.launch {
            val result = when (request) {
                is VarEditorRequest.Variable -> workbench.saveVariable(name, editorState.toGiac())
                is VarEditorRequest.Function -> workbench.saveFunction(name, params, editorState.toGiac())
                is VarEditorRequest.Assume -> workbench.addAssumption(name, constraint)
            }
            saving = false
            if (result.ok) onDismiss() else errorMessage = result.error.ifBlank { "Failed to save" }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .widthIn(max = 520.dp),
            shape = RoundedCornerShape(18.dp),
            color = colors.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; errorMessage = "" },
                    label = { Text(stringResource(R.string.vars_name_label)) },
                    placeholder = { Text(stringResource(R.string.vars_name_hint)) },
                    enabled = !isEditing,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (request is VarEditorRequest.Function) {
                    OutlinedTextField(
                        value = params,
                        onValueChange = { params = it; errorMessage = "" },
                        label = { Text(stringResource(R.string.vars_params_label)) },
                        placeholder = { Text(stringResource(R.string.vars_params_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (request is VarEditorRequest.Assume) {
                    OutlinedTextField(
                        value = constraint,
                        onValueChange = { constraint = it; errorMessage = "" },
                        label = { Text(stringResource(R.string.vars_constraint_label)) },
                        placeholder = { Text(stringResource(R.string.vars_constraint_hint)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            stringResource(R.string.vars_quick_pos) to "> 0",
                            stringResource(R.string.vars_quick_nonneg) to ">= 0",
                            stringResource(R.string.vars_quick_nonzero) to "!= 0",
                            stringResource(R.string.vars_quick_real) to "real",
                            stringResource(R.string.vars_quick_integer) to "integer"
                        ).forEach { (label, value) ->
                            CompactSheetButton(label = label, onClick = { constraint = value })
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.vars_expr_label),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        val ansEditor = workbench.openEditorForLastAns()
                        if (ansEditor != null) {
                            CompactSheetButton(
                                label = stringResource(R.string.vars_use_ans),
                                accent = true,
                                onClick = { editorState = ansEditor }
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.surfaceVariant.copy(alpha = 0.35f),
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 66.dp)
                    ) {
                        NaturalMathEditor(
                            state = editorState,
                            onStateChange = { editorState = it; errorMessage = "" },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            fontSize = 22f,
                            syntaxHighlighting = syntaxHighlighting,
                            onDone = ::submit
                        )
                    }

                    val paramPills = if (request is VarEditorRequest.Function) {
                        params.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                    } else {
                        emptyList()
                    }
                    MiniEditorToolbar(
                        paramTokens = paramPills,
                        onUpdate = { editorState = it; errorMessage = "" },
                        state = editorState
                    )
                }

                if (errorMessage.isNotEmpty()) {
                    Text(
                        text = errorMessage,
                        color = colors.error,
                        fontSize = 12.sp
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (saving) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.padding(end = 12.dp).size(18.dp)
                        )
                    }
                    OutlinedButton(onClick = onDismiss) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                    Spacer(Modifier.widthIn(min = 8.dp))
                    Button(onClick = ::submit, enabled = !saving) {
                        Text(stringResource(R.string.btn_save))
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniEditorToolbar(
    paramTokens: List<String>,
    state: MathEditorState,
    onUpdate: (MathEditorState) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompactSheetButton(label = "a/b", onClick = { onUpdate(state.insertTemplate(MathTemplate.Fraction)) })
        CompactSheetButton(label = "x\u25A1", onClick = { onUpdate(state.insertTemplate(MathTemplate.Power)) })
        CompactSheetButton(label = "\u221A", onClick = { onUpdate(state.insertTemplate(MathTemplate.Sqrt)) })
        CompactSheetButton(label = "\u03C0", onClick = { onUpdate(state.insertText("\u03C0")) })
        CompactSheetButton(label = "e", onClick = { onUpdate(state.insertText("e")) })
        CompactSheetButton(label = "i", onClick = { onUpdate(state.insertText("i")) })
        paramTokens.forEach { p ->
            CompactSheetButton(label = p, accent = true, onClick = { onUpdate(state.insertText(p)) })
        }
        CompactSheetButton(label = "\u25C0", onClick = { onUpdate(state.moveLeft()) })
        CompactSheetButton(label = "\u25B6", onClick = { onUpdate(state.moveRight()) })
        CompactSheetButton(label = "\u232B", destructive = true, onClick = { onUpdate(state.backspace()) })
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DataImportDialog(
    source: DataImportSource,
    workbench: WorkbenchController,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val existingNames = remember(workbench.workspaceVars) {
        workbench.workspaceVars.map { it.name }.toSet()
    }
    var varName by remember(source) {
        mutableStateOf(DataImportParser.suggestVariableName(source.fileName, existingNames))
    }
    val initialKind = remember(source) { DataImportParser.detectKind(source) }
    var options by remember(source) {
        mutableStateOf(
            if (initialKind == DataImportKind.AudioWav) DataImportOptions(maxItems = 0)
            else DataImportOptions()
        )
    }
    var preview by remember(source) { mutableStateOf<DataImportPreview?>(null) }
    var parsing by remember(source) { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf("") }

    LaunchedEffect(source, options) {
        parsing = true
        preview = withContext(Dispatchers.Default) {
            DataImportParser.parse(source, options)
        }
        parsing = false
    }

    val effectiveKind = preview?.effectiveKind
        ?: if (options.kind == DataImportKind.Auto) DataImportParser.detectKind(source) else options.kind

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .widthIn(max = 540.dp),
            shape = RoundedCornerShape(18.dp),
            color = colors.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.data_import_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${source.fileName} (${source.bytes.size} B)",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedTextField(
                    value = varName,
                    onValueChange = { varName = it; saveError = "" },
                    label = { Text(stringResource(R.string.vars_name_label)) },
                    placeholder = { Text(stringResource(R.string.vars_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = stringResource(R.string.data_import_format),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant
                )
                SegmentedSlidingBar(
                    items = DataImportKind.entries,
                    selectedItem = options.kind,
                    labelFor = { k ->
                        stringResource(
                            when (k) {
                                DataImportKind.Auto -> R.string.data_import_kind_auto
                                DataImportKind.Table -> R.string.data_import_kind_table
                                DataImportKind.Json -> R.string.data_import_kind_json
                                DataImportKind.AudioWav -> R.string.data_import_kind_wav
                                DataImportKind.Binary -> R.string.data_import_kind_binary
                            }
                        )
                    },
                    onSelect = { options = options.copy(kind = it) },
                    height = 32.dp,
                    modifier = Modifier.fillMaxWidth()
                )

                when (effectiveKind) {
                    DataImportKind.Binary -> {
                        Text(
                            text = stringResource(R.string.data_import_binary_type),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BinarySampleType.entries.forEach { sampleType ->
                                CompactSheetButton(
                                    label = sampleType.label,
                                    accent = options.binaryType == sampleType,
                                    onClick = { options = options.copy(binaryType = sampleType) }
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.data_import_matrix_cols),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(1, 2, 3, 4, 8, 16).forEach { cols ->
                                CompactSheetButton(
                                    label = if (cols == 1) "1 (${stringResource(R.string.data_import_shape_list)})" else cols.toString(),
                                    accent = options.matrixCols == cols,
                                    onClick = { options = options.copy(matrixCols = cols) }
                                )
                            }
                        }
                    }
                    DataImportKind.AudioWav -> {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CompactSheetButton(
                                label = stringResource(R.string.data_import_normalize_audio),
                                accent = options.normalizeAudio,
                                onClick = { options = options.copy(normalizeAudio = !options.normalizeAudio) }
                            )
                            DataOutputShape.entries.forEach { shape ->
                                val label = stringResource(
                                    when (shape) {
                                        DataOutputShape.Auto -> R.string.data_import_shape_auto
                                        DataOutputShape.List -> R.string.data_import_shape_list
                                        DataOutputShape.Matrix -> R.string.data_import_shape_matrix
                                    }
                                )
                                CompactSheetButton(
                                    label = label,
                                    accent = options.outputShape == shape,
                                    onClick = { options = options.copy(outputShape = shape) }
                                )
                            }
                        }
                    }
                    else -> {
                        Text(
                            text = stringResource(R.string.data_import_shape),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            SegmentedSlidingBar(
                                items = DataOutputShape.entries,
                                selectedItem = options.outputShape,
                                labelFor = { shape ->
                                    stringResource(
                                        when (shape) {
                                            DataOutputShape.Auto -> R.string.data_import_shape_auto
                                            DataOutputShape.List -> R.string.data_import_shape_list
                                            DataOutputShape.Matrix -> R.string.data_import_shape_matrix
                                        }
                                    )
                                },
                                onSelect = { options = options.copy(outputShape = it) },
                                height = 32.dp,
                                modifier = Modifier.weight(1f)
                            )
                            if (effectiveKind == DataImportKind.Table) {
                                CompactSheetButton(
                                    label = stringResource(R.string.data_import_skip_header),
                                    accent = options.skipHeader,
                                    onClick = { options = options.copy(skipHeader = !options.skipHeader) }
                                )
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.data_import_max_items),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(4096, 16384, 65536, 262144, 0).forEach { limit ->
                        CompactSheetButton(
                            label = if (limit == 0) stringResource(R.string.data_import_limit_all) else limit.toString(),
                            accent = options.maxItems == limit,
                            onClick = { options = options.copy(maxItems = limit) }
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceVariant.copy(alpha = 0.40f))
                        .padding(12.dp)
                ) {
                    val p = preview
                    when {
                        parsing || p == null -> Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.data_import_preview), fontSize = 12.sp, color = colors.onSurfaceVariant)
                        }
                        p.error != null -> Text(
                            text = p.error,
                            fontSize = 12.sp,
                            color = colors.error
                        )
                        else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = p.summary,
                                    fontSize = 12.sp,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = p.dimensionsLabel,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.primary
                                )
                            }
                            if (p.columnHeaders.isNotEmpty()) {
                                Text(
                                    text = p.columnHeaders.joinToString(", "),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = colors.secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = p.previewText,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                color = colors.onSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (saveError.isNotBlank()) {
                    Text(
                        text = saveError,
                        color = colors.error,
                        fontSize = 12.sp
                    )
                }

                val readyPreview = preview?.takeIf { !parsing && it.error == null && it.flatValues.isNotEmpty() }
                val canSave = !saving && readyPreview != null && varName.trim().isNotEmpty()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                    Button(
                        onClick = {
                            val p = readyPreview ?: return@Button
                            if (!canSave) return@Button
                            saving = true
                            saveError = ""
                            scope.launch {
                                val res = workbench.saveVariableData(
                                    name = varName.trim(),
                                    values = p.flatValues,
                                    rows = p.rowCount,
                                    cols = p.colCount,
                                    isMatrix = p.isMatrix,
                                    sampleRateHz = p.sampleRateHz
                                )
                                saving = false
                                if (res.ok) onDismiss()
                                else saveError = res.error.ifBlank { "Failed to import variable" }
                            }
                        },
                        enabled = canSave,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (saving) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = colors.onPrimary
                            )
                        } else {
                            Text(stringResource(R.string.data_import_action))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DataExportDialog(
    varInfo: VarInfo,
    workbench: WorkbenchController,
    onExportFile: (fileName: String, mimeType: String, bytes: ByteArray) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    var varData by remember(varInfo.name) { mutableStateOf<ExportedVarData?>(null) }
    var loading by remember(varInfo.name) { mutableStateOf(true) }
    val rememberedSampleRate = remember(varInfo.name) { workbench.audioSampleRateFor(varInfo.name) }
    var options by remember(varInfo.name) {
        mutableStateOf(
            if (rememberedSampleRate != null) DataExportOptions(wavSampleRate = rememberedSampleRate)
            else DataExportOptions()
        )
    }
    var encoded by remember(varInfo.name) { mutableStateOf<DataExportResult?>(null) }
    var encoding by remember(varInfo.name) { mutableStateOf(false) }
    var exporting by remember(varInfo.name) { mutableStateOf(false) }
    var exportError by remember(varInfo.name) { mutableStateOf("") }

    LaunchedEffect(varInfo.name) {
        loading = true
        exportError = ""
        val loaded = workbench.loadExportableVarData(varInfo.name)
        varData = loaded
        options = options.copy(wavInputNormalized = DataExportCodec.suggestsNormalizedAudio(loaded))
        loading = false
    }

    LaunchedEffect(varData, options) {
        val data = varData ?: return@LaunchedEffect
        encoding = true
        exportError = ""
        encoded = withContext(Dispatchers.Default) {
            DataExportCodec.encodePreview(varInfo.name, data, options)
        }
        encoding = false
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .widthIn(max = 540.dp),
            shape = RoundedCornerShape(18.dp),
            color = colors.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.data_export_title),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = varInfo.name,
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                        color = colors.primary
                    )
                }

                Text(
                    text = stringResource(R.string.data_export_format),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant
                )
                SegmentedSlidingBar(
                    items = DataExportFormat.entries,
                    selectedItem = options.format,
                    labelFor = { fmt ->
                        when (fmt) {
                            DataExportFormat.Csv -> "CSV"
                            DataExportFormat.Tsv -> "TSV"
                            DataExportFormat.Json -> "JSON"
                            DataExportFormat.AudioWav -> stringResource(R.string.data_import_kind_wav)
                            DataExportFormat.Binary -> stringResource(R.string.data_import_kind_binary)
                        }
                    },
                    onSelect = { options = options.copy(format = it) },
                    height = 32.dp,
                    modifier = Modifier.fillMaxWidth()
                )

                val loadedData = varData
                if ((options.format == DataExportFormat.Csv || options.format == DataExportFormat.Tsv) &&
                    loadedData != null && loadedData.error == null && !loadedData.isMatrix && loadedData.colCount > 1
                ) {
                    Text(
                        text = stringResource(R.string.data_export_list_layout),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurfaceVariant
                    )
                    SegmentedSlidingBar(
                        items = ExportListOrientation.entries,
                        selectedItem = options.listOrientation,
                        labelFor = { orient ->
                            stringResource(
                                when (orient) {
                                    ExportListOrientation.Row -> R.string.data_export_list_row
                                    ExportListOrientation.Column -> R.string.data_export_list_column
                                }
                            )
                        },
                        onSelect = { options = options.copy(listOrientation = it) },
                        height = 32.dp,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                when (options.format) {
                    DataExportFormat.Binary -> {
                        Text(
                            text = stringResource(R.string.data_import_binary_type),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            BinarySampleType.entries.forEach { sampleType ->
                                CompactSheetButton(
                                    label = sampleType.label,
                                    accent = options.binaryType == sampleType,
                                    onClick = { options = options.copy(binaryType = sampleType) }
                                )
                            }
                        }
                    }
                    DataExportFormat.AudioWav -> {
                        Text(
                            text = stringResource(R.string.data_export_wav_rate),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val rateChoices = buildList {
                                addAll(listOf(8000, 16000, 22050, 44100, 48000))
                                if (rememberedSampleRate != null && rememberedSampleRate !in this) {
                                    add(rememberedSampleRate)
                                }
                            }.distinct().sorted()
                            rateChoices.forEach { rate ->
                                val label = when {
                                    rate == 22050 -> "22.05k"
                                    rate == 44100 -> "44.1k"
                                    rate % 1000 == 0 -> "${rate / 1000}k"
                                    else -> "${rate}Hz"
                                }
                                CompactSheetButton(
                                    label = label,
                                    accent = options.wavSampleRate == rate,
                                    onClick = { options = options.copy(wavSampleRate = rate) }
                                )
                            }
                        }
                        Text(
                            text = stringResource(R.string.data_export_wav_encoding),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            WavEncoding.entries.forEach { enc ->
                                CompactSheetButton(
                                    label = enc.label,
                                    accent = options.wavEncoding == enc,
                                    onClick = { options = options.copy(wavEncoding = enc) }
                                )
                            }
                        }
                        CompactSheetButton(
                            label = stringResource(R.string.data_export_wav_normalized),
                            accent = options.wavInputNormalized,
                            onClick = { options = options.copy(wavInputNormalized = !options.wavInputNormalized) }
                        )
                    }
                    else -> Unit
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surfaceVariant.copy(alpha = 0.40f))
                        .padding(12.dp)
                ) {
                    val out = encoded
                    when {
                        loading || encoding || out == null -> Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text(stringResource(R.string.data_export_preview), fontSize = 12.sp, color = colors.onSurfaceVariant)
                        }
                        out.error != null -> Text(
                            text = out.error,
                            fontSize = 12.sp,
                            color = colors.error
                        )
                        else -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = out.summary,
                                fontSize = 12.sp,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = out.previewText,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                color = colors.onSurface,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                if (exportError.isNotBlank()) {
                    Text(
                        text = exportError,
                        color = colors.error,
                        fontSize = 12.sp
                    )
                }

                val readyPreview = encoded?.takeIf { !loading && !encoding && !exporting && it.error == null }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.btn_cancel))
                    }
                    Button(
                        onClick = {
                            val data = loadedData ?: return@Button
                            val previewOut = readyPreview ?: return@Button
                            if (previewOut.bytes.isNotEmpty()) {
                                onDismiss()
                                onExportFile(previewOut.fileName, previewOut.mimeType, previewOut.bytes)
                            } else {
                                exporting = true
                                exportError = ""
                                scope.launch {
                                    val full = withContext(Dispatchers.Default) {
                                        DataExportCodec.encode(varInfo.name, data, options)
                                    }
                                    exporting = false
                                    if (full.error != null || full.bytes.isEmpty()) {
                                        exportError = full.error ?: "Failed to encode data"
                                    } else {
                                        onDismiss()
                                        onExportFile(full.fileName, full.mimeType, full.bytes)
                                    }
                                }
                            }
                        },
                        enabled = readyPreview != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (exporting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = colors.onPrimary
                            )
                        } else {
                            Text(stringResource(R.string.data_export_action))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WorkbenchOverlays(
    workbench: WorkbenchController,
    defaultMode: EvalMode,
    syntaxHighlighting: Boolean,
    onExportSession: ((WorkspaceSession) -> Unit)? = null,
    onImportSession: (() -> Unit)? = null,
    onImportData: (() -> Unit)? = null,
    onExportData: ((String, String, ByteArray) -> Unit)? = null
) {
    LaunchedEffect(workbench) {
        snapshotFlow {
            Triple(
                workbench.sessionReady,
                workbench.calcState,
                Triple(workbench.calcMode, workbench.calcHistory.size, workbench.activeSessionId)
            )
        }.collectLatest { (ready, _, _) ->
            if (ready) {
                delay(600)
                workbench.saveCheckpointAsync()
            }
        }
    }

    SessionManagerSheet(
        visible = workbench.sessionSheetOpen,
        workbench = workbench,
        defaultMode = defaultMode,
        onDismiss = { workbench.sessionSheetOpen = false },
        onExportSession = onExportSession,
        onImportSession = onImportSession
    )
    VariableManagerSheet(
        visible = workbench.varSheetOpen,
        workbench = workbench,
        onDismiss = { workbench.varSheetOpen = false },
        onImportData = onImportData,
        exportSupported = onExportData != null
    )
    workbench.varEditorRequest?.let { req ->
        VariableEditorDialog(
            request = req,
            workbench = workbench,
            syntaxHighlighting = syntaxHighlighting,
            onDismiss = { workbench.varEditorRequest = null }
        )
    }
    workbench.dataImportRequest?.let { source ->
        DataImportDialog(
            source = source,
            workbench = workbench,
            onDismiss = { workbench.dataImportRequest = null }
        )
    }
    val exportCallback = onExportData
    workbench.dataExportRequest?.let { varInfo ->
        if (exportCallback != null) {
            DataExportDialog(
                varInfo = varInfo,
                workbench = workbench,
                onExportFile = exportCallback,
                onDismiss = { workbench.dataExportRequest = null }
            )
        }
    }
}
