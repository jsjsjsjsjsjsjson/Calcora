package dev.libchara.calcora.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.libchara.calcora.BuildConfig
import dev.libchara.calcora.R
import dev.libchara.calcora.data.AngleUnit
import dev.libchara.calcora.data.AppLanguage
import dev.libchara.calcora.data.AppSettings
import dev.libchara.calcora.data.ThemeMode
import dev.libchara.calcora.data.UpdateCheckResult
import dev.libchara.calcora.engine.EvalMode
import kotlin.math.roundToInt

private enum class PendingConfirmAction { ResetSession, ClearHistory }

@Composable
fun SettingsScreen(
    contentPadding: PaddingValues,
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    onClearHistory: () -> Unit,
    onResetSession: () -> Unit,
    updateResult: UpdateCheckResult?,
    checkingUpdate: Boolean,
    onCheckUpdate: () -> Unit
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val latestSettings by rememberUpdatedState(settings)
    val latestOnChange by rememberUpdatedState(onSettingsChange)
    var pendingConfirm by remember { mutableStateOf<PendingConfirmAction?>(null) }

    val openReleasePage = remember(context, updateResult) {
        {
            val pageUrl = when (updateResult) {
                is UpdateCheckResult.UpdateAvailable -> updateResult.release.pageUrl
                is UpdateCheckResult.UpToDate -> updateResult.release.pageUrl
                else -> "https://github.com/${BuildConfig.GITHUB_REPO}/releases"
            }
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(pageUrl)))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 1
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "general") {
                SettingsSection(title = stringResource(R.string.settings_section_general)) {
                    SettingsSegmentedBlock(
                        label = stringResource(R.string.settings_lang),
                        items = AppLanguage.entries,
                        selectedItem = settings.language,
                        labelFor = { item ->
                            when (item) {
                                AppLanguage.System -> stringResource(R.string.lang_system)
                                AppLanguage.English -> stringResource(R.string.lang_english)
                                AppLanguage.Chinese -> stringResource(R.string.lang_chinese)
                            }
                        },
                        onSelect = { item ->
                            if (latestSettings.language != item) {
                                latestOnChange(latestSettings.copy(language = item))
                            }
                        }
                    )
                    SettingsRowDivider()
                    SettingsSegmentedBlock(
                        label = stringResource(R.string.settings_theme),
                        items = ThemeMode.entries,
                        selectedItem = settings.themeMode,
                        labelFor = { mode ->
                            stringResource(
                                when (mode) {
                                    ThemeMode.System -> R.string.theme_system
                                    ThemeMode.Light -> R.string.theme_light
                                    ThemeMode.Dark -> R.string.theme_dark
                                }
                            )
                        },
                        onSelect = { mode ->
                            if (latestSettings.themeMode != mode) {
                                latestOnChange(latestSettings.copy(themeMode = mode))
                            }
                        }
                    )
                }
            }

            item(key = "engine") {
                SettingsSection(title = stringResource(R.string.settings_section_engine)) {
                    SettingsSegmentedBlock(
                        label = stringResource(R.string.settings_mode),
                        items = EvalMode.entries,
                        selectedItem = settings.defaultEvalMode,
                        labelFor = { mode ->
                            stringResource(
                                when (mode) {
                                    EvalMode.Auto -> R.string.eval_auto
                                    EvalMode.Exact -> R.string.eval_exact
                                    EvalMode.Approx -> R.string.eval_approx
                                    EvalMode.RawXcas -> R.string.eval_raw
                                }
                            )
                        },
                        onSelect = { mode ->
                            if (latestSettings.defaultEvalMode != mode) {
                                latestOnChange(latestSettings.copy(defaultEvalMode = mode))
                            }
                        }
                    )
                    SettingsRowDivider()
                    SettingsInlineSegmentedRow(
                        label = stringResource(R.string.settings_angle),
                        items = AngleUnit.entries,
                        selectedItem = settings.angleUnit,
                        labelFor = { unit ->
                            stringResource(
                                if (unit == AngleUnit.Rad) R.string.angle_rad else R.string.angle_deg
                            )
                        },
                        onSelect = { unit ->
                            if (latestSettings.angleUnit != unit) {
                                latestOnChange(latestSettings.copy(angleUnit = unit))
                            }
                        }
                    )
                    SettingsRowDivider()
                    SettingsSliderRow(
                        title = stringResource(R.string.settings_precision),
                        description = stringResource(R.string.settings_precision_desc),
                        value = settings.precision,
                        valueRange = 4f..20f,
                        steps = 15,
                        badgeText = { digits -> stringResource(R.string.settings_digits, digits) },
                        onCommit = { digits ->
                            val clamped = digits.coerceIn(4, 20)
                            if (latestSettings.precision != clamped) {
                                latestOnChange(latestSettings.copy(precision = clamped))
                            }
                        }
                    )
                }
            }

            item(key = "editor") {
                SettingsSection(title = stringResource(R.string.settings_section_editor)) {
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_syntax_hl),
                        description = stringResource(R.string.settings_syntax_hl_desc),
                        checked = settings.syntaxHighlighting,
                        onCheckedChange = { enabled ->
                            latestOnChange(latestSettings.copy(syntaxHighlighting = enabled))
                        }
                    )
                    SettingsRowDivider()
                    SettingsSwitchRow(
                        title = stringResource(R.string.settings_autocomplete),
                        description = stringResource(R.string.settings_autocomplete_desc),
                        checked = settings.autocompleteEnabled,
                        onCheckedChange = { enabled ->
                            latestOnChange(latestSettings.copy(autocompleteEnabled = enabled))
                        }
                    )
                    SettingsRowDivider()
                    SettingsSliderRow(
                        title = stringResource(R.string.settings_history_limit),
                        description = stringResource(R.string.settings_history_limit_desc),
                        value = settings.historyLimit,
                        valueRange = 20f..200f,
                        steps = 17,
                        badgeText = { limit -> limit.toString() },
                        onCommit = { limit ->
                            val clamped = limit.coerceIn(20, 200)
                            if (latestSettings.historyLimit != clamped) {
                                latestOnChange(latestSettings.copy(historyLimit = clamped))
                            }
                        }
                    )
                }
            }

            item(key = "maintenance") {
                SettingsSection(title = stringResource(R.string.settings_actions)) {
                    SettingsActionRow(
                        title = stringResource(R.string.settings_reset_session),
                        description = stringResource(R.string.settings_reset_session_desc),
                        actionLabel = stringResource(R.string.btn_reset),
                        destructive = true,
                        onClick = { pendingConfirm = PendingConfirmAction.ResetSession }
                    )
                    SettingsRowDivider()
                    SettingsActionRow(
                        title = stringResource(R.string.settings_clear_history),
                        description = stringResource(R.string.settings_clear_history_desc),
                        actionLabel = stringResource(R.string.btn_clear),
                        destructive = true,
                        onClick = { pendingConfirm = PendingConfirmAction.ClearHistory }
                    )
                }
            }

            item(key = "about") {
                SettingsAboutSection(
                    updateResult = updateResult,
                    checkingUpdate = checkingUpdate,
                    onCheckUpdate = onCheckUpdate,
                    onOpenRelease = openReleasePage
                )
            }
        }
    }

    pendingConfirm?.let { action ->
        val isReset = action == PendingConfirmAction.ResetSession
        AlertDialog(
            onDismissRequest = { pendingConfirm = null },
            title = {
                Text(
                    stringResource(
                        if (isReset) R.string.settings_confirm_reset_title
                        else R.string.settings_confirm_clear_title
                    )
                )
            },
            text = {
                Text(
                    stringResource(
                        if (isReset) R.string.settings_reset_session_desc
                        else R.string.settings_clear_history_desc
                    ),
                    color = colors.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingConfirm = null
                        if (isReset) onResetSession() else onClearHistory()
                    }
                ) {
                    Text(
                        stringResource(if (isReset) R.string.btn_reset else R.string.btn_clear),
                        color = colors.error,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirm = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        )
    }
}

@Composable
private fun SettingsSection(
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = colors.primary,
                fontWeight = FontWeight.SemiBold
            )
            trailing?.invoke()
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(colors.surfaceVariant.copy(alpha = 0.34f))
        ) {
            content()
        }
    }
}

@Composable
private fun SettingsRowDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 14.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.38f)
    )
}

@Composable
private fun <T> SettingsSegmentedBlock(
    label: String,
    items: List<T>,
    selectedItem: T,
    labelFor: @Composable (T) -> String,
    onSelect: (T) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        SegmentedSlidingBar(
            items = items,
            selectedItem = selectedItem,
            labelFor = labelFor,
            onSelect = onSelect,
            modifier = Modifier.fillMaxWidth(),
            height = 34.dp
        )
    }
}

@Composable
private fun <T> SettingsInlineSegmentedRow(
    label: String,
    items: List<T>,
    selectedItem: T,
    labelFor: @Composable (T) -> String,
    onSelect: (T) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        SegmentedSlidingBar(
            items = items,
            selectedItem = selectedItem,
            labelFor = labelFor,
            onSelect = onSelect,
            modifier = Modifier.width(156.dp),
            height = 34.dp
        )
    }
}

@Composable
private fun SettingsSliderRow(
    title: String,
    description: String,
    value: Int,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    badgeText: @Composable (Int) -> String,
    onCommit: (Int) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    // Keep slider thumb at native frame rate without rewriting preferences on every pixel dragged.
    var sliderPos by remember { mutableFloatStateOf(value.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(value) {
        if (!dragging) sliderPos = value.toFloat()
    }
    val displayInt = sliderPos.roundToInt()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.primaryContainer.copy(alpha = 0.55f))
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Text(
                    text = badgeText(displayInt),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = colors.primary
                )
            }
        }
        Slider(
            value = sliderPos,
            onValueChange = {
                dragging = true
                sliderPos = it
            },
            onValueChangeFinished = {
                dragging = false
                onCommit(sliderPos.roundToInt())
            },
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = colors.primary,
                activeTrackColor = colors.primary,
                inactiveTrackColor = colors.surfaceVariant
            )
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    description: String,
    actionLabel: String,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSurface
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(9.dp))
                .background(
                    if (destructive) colors.errorContainer.copy(alpha = 0.65f)
                    else colors.surfaceVariant.copy(alpha = 0.7f)
                )
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (destructive) colors.error else colors.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SettingsAboutSection(
    updateResult: UpdateCheckResult?,
    checkingUpdate: Boolean,
    onCheckUpdate: () -> Unit,
    onOpenRelease: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    SettingsSection(
        title = stringResource(R.string.settings_about),
        trailing = {
            Text(
                text = "v${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = colors.onSurfaceVariant
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.about_text),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
                lineHeight = 19.sp
            )

            UpdateStatusBanner(updateResult = updateResult, checkingUpdate = checkingUpdate)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsPillButton(
                    label = stringResource(R.string.settings_check_update),
                    enabled = !checkingUpdate,
                    accent = true,
                    onClick = onCheckUpdate,
                    modifier = Modifier.weight(1f)
                )
                SettingsPillButton(
                    label = stringResource(R.string.settings_open_release),
                    enabled = true,
                    accent = false,
                    onClick = onOpenRelease,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun UpdateStatusBanner(
    updateResult: UpdateCheckResult?,
    checkingUpdate: Boolean
) {
    val colors = MaterialTheme.colorScheme
    val (bgColor, fgColor, message) = when {
        checkingUpdate -> Triple(
            colors.surfaceVariant.copy(alpha = 0.65f),
            colors.onSurfaceVariant,
            stringResource(R.string.settings_update_checking)
        )
        updateResult is UpdateCheckResult.UpdateAvailable -> Triple(
            colors.primaryContainer.copy(alpha = 0.55f),
            colors.primary,
            stringResource(R.string.settings_update_available, updateResult.release.version)
        )
        updateResult is UpdateCheckResult.UpToDate -> Triple(
            colors.surfaceVariant.copy(alpha = 0.55f),
            colors.onSurfaceVariant,
            "${stringResource(R.string.settings_update_latest, updateResult.release.version)} · ${stringResource(R.string.settings_update_current)}"
        )
        updateResult is UpdateCheckResult.Failed -> Triple(
            colors.errorContainer.copy(alpha = 0.55f),
            colors.error,
            stringResource(R.string.settings_update_failed, updateResult.message)
        )
        else -> return
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (checkingUpdate) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = colors.primary
            )
        }
        Text(
            text = message,
            style = MaterialTheme.typography.labelMedium,
            color = fgColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SettingsPillButton(
    label: String,
    enabled: Boolean,
    accent: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val bg: Color
    val fg: Color
    if (accent) {
        bg = if (enabled) colors.primary else colors.primary.copy(alpha = 0.45f)
        fg = colors.onPrimary
    } else {
        bg = colors.surfaceVariant.copy(alpha = 0.72f)
        fg = colors.onSurfaceVariant
    }
    Box(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
