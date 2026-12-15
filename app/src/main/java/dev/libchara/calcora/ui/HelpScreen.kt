package dev.libchara.calcora.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.libchara.calcora.R
import dev.libchara.calcora.engine.HelpParser

private data class HelpCategory(
    val symbol: String,
    @param:StringRes val title: Int,
    @param:StringRes val description: Int,
    val commands: List<String>
)

private val HELP_CATEGORIES = listOf(
    HelpCategory(
        "x²", R.string.help_category_algebra, R.string.help_category_algebra_desc,
        listOf(
            "solve", "fsolve", "csolve", "linsolve", "factor", "cfactor",
            "expand", "simplify", "normal", "ratnormal", "partfrac", "subst",
            "collect", "tcollect", "trigexpand", "trigsimplify", "lin", "proot"
        )
    ),
    HelpCategory(
        "∫", R.string.help_category_calculus, R.string.help_category_calculus_desc,
        listOf(
            "diff", "integrate", "limit", "sum", "product", "series", "taylor",
            "desolve", "odeplot", "grad", "hessian", "curl", "divergence",
            "laplace", "ilaplace", "ztrans", "invztrans", "fourier"
        )
    ),
    HelpCategory(
        "⌁", R.string.help_category_plotting, R.string.help_category_plotting_desc,
        listOf(
            "plot", "plotfunc", "plotparam", "plotpolar", "plotimplicit",
            "plotcontour", "plotfield", "plotode", "plot3d", "listplot",
            "histogram", "barplot", "circle", "line", "segment", "vector",
            "polygon", "point"
        )
    ),
    HelpCategory(
        "▦", R.string.help_category_linear_algebra, R.string.help_category_linear_algebra_desc,
        listOf(
            "matrix", "makemat", "idn", "tran", "transpose", "det", "inv",
            "rank", "rref", "ker", "image", "eigenvals", "eigenvects",
            "jordan", "svd", "lu", "qr", "cholesky", "cross", "dot", "norm"
        )
    ),
    HelpCategory(
        "Σ", R.string.help_category_statistics, R.string.help_category_statistics_desc,
        listOf(
            "mean", "median", "stddev", "variance", "quartile1", "quartile3",
            "quantile", "linear_regression", "binomial", "normald", "normald_cdf",
            "poisson", "rand", "comb", "perm", "factorial"
        )
    ),
    HelpCategory(
        "{ }", R.string.help_category_lists, R.string.help_category_lists_desc,
        listOf("makelist", "seq", "map", "select", "sort", "size", "concat", "zip", "fft", "ifft")
    ),
    HelpCategory(
        "ℤ", R.string.help_category_number_theory, R.string.help_category_number_theory_desc,
        listOf("ifactor", "isprime", "nextprime", "gcd", "lcm", "iegcd", "mod", "iquo", "irem")
    ),
    HelpCategory(
        "ℂ", R.string.help_category_complex, R.string.help_category_complex_desc,
        listOf("re", "im", "abs", "arg", "conj", "exp2trig", "trig2exp", "erf", "floor", "ceil", "round")
    )
)

@Composable
fun HelpScreen(
    contentPadding: PaddingValues,
    initialFunc: String?,
    onInsert: (String) -> Unit
) {
    val helpReady = HelpParser.isReady.value
    var query by rememberSaveable { mutableStateOf("") }
    var selectedName by rememberSaveable { mutableStateOf<String?>(null) }
    var showAll by rememberSaveable { mutableStateOf(false) }

    fun openEntry(name: String) {
        selectedName = name
        showAll = false
    }

    fun navigateBack() {
        if (selectedName != null) selectedName = null else showAll = false
    }

    LaunchedEffect(initialFunc) {
        if (!initialFunc.isNullOrBlank()) {
            query = ""
            showAll = false
            selectedName = initialFunc
        }
    }

    BackHandler(enabled = selectedName != null || showAll, onBack = ::navigateBack)

    var results by remember { mutableStateOf<List<HelpParser.Scored>>(emptyList()) }
    LaunchedEffect(query, showAll, helpReady) {
        if (!helpReady || (query.isBlank() && !showAll)) {
            results = emptyList()
        } else {
            val trimmed = query.trim()
            results = withContext(Dispatchers.Default) { HelpParser.searchScored(trimmed) }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding)
    ) {
        AnimatedContent(
            targetState = selectedName,
            transitionSpec = {
                if (targetState != null) {
                    (slideInHorizontally { it / 5 } + fadeIn())
                        .togetherWith(slideOutHorizontally { -it / 8 } + fadeOut())
                } else {
                    (slideInHorizontally { -it / 8 } + fadeIn())
                        .togetherWith(slideOutHorizontally { it / 5 } + fadeOut())
                }
            },
            label = "help-navigation",
            modifier = Modifier.weight(1f)
        ) { detailName ->
            if (detailName == null) {
                HelpBrowser(
                    query = query,
                    onQueryChange = {
                        query = it
                        showAll = false
                    },
                    showAll = showAll,
                    results = results,
                    helpReady = helpReady,
                    onShowAll = { showAll = true },
                    onBackFromAll = { showAll = false },
                    onOpenEntry = ::openEntry
                )
            } else {
                HelpDetail(
                    requestedName = detailName,
                    onBack = ::navigateBack,
                    onOpenEntry = ::openEntry,
                    onInsert = onInsert
                )
            }
        }
    }
}

@Composable
private fun HelpBrowser(
    query: String,
    onQueryChange: (String) -> Unit,
    showAll: Boolean,
    results: List<HelpParser.Scored>,
    helpReady: Boolean,
    onShowAll: () -> Unit,
    onBackFromAll: () -> Unit,
    onOpenEntry: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val commandCount = remember(helpReady) { HelpParser.getAllNames().size }

    Column(modifier = Modifier.fillMaxSize()) {
        // Unified header matching HistoryScreen & SettingsScreen
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.help_title),
                    style = MaterialTheme.typography.headlineSmall,
                    maxLines = 1
                )
                if (helpReady && query.isBlank() && !showAll) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable(onClick = onShowAll),
                        shape = RoundedCornerShape(10.dp),
                        color = colors.surfaceVariant.copy(alpha = 0.55f)
                    ) {
                        Text(
                            text = "${stringResource(R.string.help_all_commands)} ($commandCount)",
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            HelpSearchField(
                query = query,
                onQueryChange = onQueryChange,
                onSearch = { results.firstOrNull()?.let { onOpenEntry(it.name) } },
                modifier = Modifier.fillMaxWidth()
            )
        }

        when {
            !helpReady -> HelpLoadingState()
            query.isNotBlank() || showAll -> HelpResults(
                results = results,
                showAll = showAll,
                onBackFromAll = onBackFromAll,
                onOpenEntry = onOpenEntry
            )
            else -> HelpHome(onOpenEntry = onOpenEntry)
        }
    }
}

@Composable
private fun HelpSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = colors.surfaceVariant.copy(alpha = 0.50f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("⌕", fontSize = 18.sp, color = colors.primary)
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(R.string.help_search_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant.copy(alpha = 0.65f)
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        color = colors.onSurface
                    ),
                    cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() })
                )
            }
            if (query.isNotEmpty()) {
                Text(
                    text = "×",
                    fontSize = 18.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onQueryChange("") }
                        .padding(horizontal = 4.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HelpHome(onOpenEntry: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val availableCategories = remember(HelpParser.isReady.value) {
        HELP_CATEGORIES.map { category ->
            category.copy(commands = category.commands.filter { HelpParser.lookup(it) != null })
        }.filter { it.commands.isNotEmpty() }
    }
    val expandedMap = remember { mutableStateMapOf<Int, Boolean>() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Text(
                text = stringResource(R.string.help_explore),
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp, bottom = 2.dp)
            )
        }
        items(availableCategories, key = { it.title }) { category ->
            val isExpanded = expandedMap[category.title] == true
            val limit = 9
            val visibleCommands = if (isExpanded || category.commands.size <= limit) {
                category.commands
            } else {
                category.commands.take(limit)
            }

            ElevatedCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = category.symbol,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = colors.onPrimaryContainer
                            )
                        }
                        Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(stringResource(category.title), style = MaterialTheme.typography.titleMedium)
                            Text(
                                stringResource(category.description),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "${category.commands.size}",
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.onSurfaceVariant
                        )
                    }
                    FlowRow(
                        modifier = Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val chipShape = remember { RoundedCornerShape(9.dp) }
                        val chipBg = colors.surfaceVariant.copy(alpha = 0.55f)
                        visibleCommands.forEach { command ->
                            Box(
                                modifier = Modifier
                                    .clip(chipShape)
                                    .background(chipBg)
                                    .clickable { onOpenEntry(command) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = command,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = colors.onSurface
                                )
                            }
                        }
                        if (category.commands.size > limit) {
                            Box(
                                modifier = Modifier
                                    .clip(chipShape)
                                    .background(colors.primaryContainer.copy(alpha = 0.65f))
                                    .clickable { expandedMap[category.title] = !isExpanded }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = if (isExpanded) "−" else "+${category.commands.size - limit}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onPrimaryContainer
                                )
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
private fun HelpResults(
    results: List<HelpParser.Scored>,
    showAll: Boolean,
    onBackFromAll: () -> Unit,
    onOpenEntry: (String) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    if (results.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                Text("⌕", fontSize = 36.sp, color = colors.outline)
                Text(
                    stringResource(R.string.help_no_matches_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp)
                )
                Text(
                    stringResource(R.string.help_no_matches_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showAll) {
                    TextButton(onClick = onBackFromAll, contentPadding = PaddingValues(end = 10.dp)) {
                        Text("‹  " + stringResource(R.string.btn_back))
                    }
                }
                Text(
                    stringResource(R.string.help_result_count, results.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant
                )
            }
        }
        items(results, key = { it.name }) { scored ->
            val entry = remember(scored.name) { HelpParser.lookup(scored.name) }
            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenEntry(scored.name) },
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = scored.name,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primary
                        )
                        entry?.signature?.takeIf(String::isNotBlank)?.let { signature ->
                            Text(
                                text = "${scored.name}($signature)",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = colors.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                        entry?.description?.takeIf(String::isNotBlank)?.let { description ->
                            Text(
                                text = description,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                    Text("›", fontSize = 22.sp, color = colors.outline)
                }
            }
        }
    }
}

@Composable
private fun HelpLoadingState() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
            Text(
                stringResource(R.string.help_loading),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 12.dp)
            )
        }
    }
}
