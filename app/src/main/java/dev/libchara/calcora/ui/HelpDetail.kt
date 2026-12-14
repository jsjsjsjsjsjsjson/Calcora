package dev.libchara.calcora.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.libchara.calcora.R
import dev.libchara.calcora.engine.HelpEntry
import dev.libchara.calcora.engine.HelpParser

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HelpDetail(
    requestedName: String,
    onBack: () -> Unit,
    onOpenEntry: (String) -> Unit,
    onInsert: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val entry = remember(requestedName, HelpParser.isReady.value) { HelpParser.lookup(requestedName) }
    val suggestions = remember(requestedName, HelpParser.isReady.value) {
        if (entry == null) HelpParser.searchScored(requestedName).take(8) else emptyList()
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) { Text("‹  " + stringResource(R.string.btn_back)) }
            Text(
                text = stringResource(R.string.help_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.onSurfaceVariant
            )
        }

        if (entry == null) {
            MissingHelpDetail(requestedName, suggestions, onOpenEntry)
            return@Column
        }

        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { HelpDetailHeader(entry) }
            if (entry.description.isNotBlank()) {
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.help_desc), style = MaterialTheme.typography.titleMedium)
                            Text(
                                entry.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                                lineHeight = 22.sp
                            )
                        }
                    }
                }
            }
            if (entry.exampleLines.isNotEmpty()) {
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.help_examples), style = MaterialTheme.typography.titleMedium)
                            Text(
                                stringResource(R.string.help_example_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant
                            )
                            entry.exampleLines.forEach { example ->
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onInsert(example) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = colors.surfaceVariant.copy(alpha = 0.50f)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = example,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 13.sp,
                                            color = colors.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = stringResource(R.string.help_use_example) + "  →",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.primary,
                                            modifier = Modifier.padding(start = 12.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (entry.related.isNotEmpty()) {
                item {
                    ElevatedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp)) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.help_related), style = MaterialTheme.typography.titleMedium)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                entry.related.distinct().forEach { related ->
                                    Surface(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(9.dp))
                                            .clickable { onOpenEntry(related) },
                                        shape = RoundedCornerShape(9.dp),
                                        color = colors.surfaceVariant.copy(alpha = 0.55f)
                                    ) {
                                        Text(
                                            text = related,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp,
                                            color = colors.onSurface,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(6.dp)) }
        }

        HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.5f))
        Surface(tonalElevation = 2.dp) {
            Button(
                onClick = { onInsert(entry.name + "(") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(vertical = 12.dp)
            ) {
                Text(stringResource(R.string.help_insert_function, entry.name))
            }
        }
    }
}

@Composable
private fun HelpDetailHeader(entry: HelpEntry) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.primaryContainer.copy(alpha = 0.72f)
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
            Text(
                entry.name,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 26.sp,
                color = colors.onPrimaryContainer
            )
            Text(
                stringResource(R.string.help_syntax),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onPrimaryContainer.copy(alpha = 0.7f),
                modifier = Modifier.padding(top = 12.dp)
            )
            Text(
                entry.syntax,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onPrimaryContainer,
                modifier = Modifier.padding(top = 3.dp)
            )
        }
    }
}

@Composable
private fun MissingHelpDetail(
    requestedName: String,
    suggestions: List<HelpParser.Scored>,
    onOpenEntry: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(R.string.help_no_result) + ": " + requestedName,
            style = MaterialTheme.typography.titleMedium
        )
        if (suggestions.isNotEmpty()) {
            Text(stringResource(R.string.help_see_also), color = colors.onSurfaceVariant)
            suggestions.forEach { suggestion ->
                ElevatedCard(
                    modifier = Modifier.fillMaxWidth().clickable { onOpenEntry(suggestion.name) },
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(suggestion.name, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                        Text("›", color = colors.primary)
                    }
                }
            }
        }
    }
}
