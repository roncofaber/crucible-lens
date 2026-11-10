@file:OptIn(ExperimentalMaterial3Api::class)

package crucible.lens.ui.instruments

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import crucible.lens.data.preferences.AppPreferences
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.data.util.SortField
import crucible.lens.data.util.SortState
import crucible.lens.data.util.displayLabel
import crucible.lens.data.util.formatDateTime
import crucible.lens.platform.copyToClipboard
import crucible.lens.platform.getPlatformContext
import crucible.lens.platform.shareText
import crucible.lens.platform.showToast
import crucible.lens.ui.common.AppIcon
import crucible.lens.ui.common.AppIcons
import crucible.lens.ui.common.AppScaffold
import crucible.lens.ui.common.CollapsingAppTopBar
import crucible.lens.ui.common.CopyIdMenuItem
import crucible.lens.ui.common.CollectionFilterSheet
import crucible.lens.ui.common.SearchFiltersSaver
import crucible.lens.ui.common.SortStateSaver
import crucible.lens.ui.common.enumStateSaver
import crucible.lens.ui.common.actions
import crucible.lens.ui.common.GroupByOption
import crucible.lens.ui.common.LazyColumnScrollbar
import crucible.lens.ui.common.RefreshMenuItem
import crucible.lens.ui.common.ResourceControlsBar
import crucible.lens.ui.common.ScrollToTopButton
import crucible.lens.ui.common.SectionHeader
import crucible.lens.ui.common.ShareMenuItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import crucible.lens.data.api.*
import crucible.lens.ui.common.toDatasetCollectionQuery
import crucible.lens.ui.common.ResourceBrowserViewModel
import crucible.lens.ui.common.SearchFilters
import crucible.lens.ui.common.ErrorCard
import crucible.lens.ui.common.FacetSuggestionsViewModel
import crucible.lens.ui.common.resourceBrowserItems
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

private enum class InstrumentDatasetGroupBy(val label: String) {
    NONE("None"), MEASUREMENT("Measurement"), PROJECT("Project"), DATE("Date"),
    SESSION("Session"), FORMAT("Format"), OWNER("Owner")
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun InstrumentDetailScreen(
    instrumentId: String,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onDatasetClick: (String, String?) -> Unit,
    modifier: Modifier = Modifier,
    isPinned: Boolean = false,
    onTogglePin: () -> Unit = {},
    onManageInstrument: () -> Unit = {},
    graphExplorerUrl: String = ""
) {
    val viewModel: InstrumentDetailViewModel = koinViewModel()
    val repository = koinInject<CrucibleRepository>()
    val prefs = koinInject<AppPreferences>()
    val vmInstrument by viewModel.instrument.collectAsStateWithLifecycle()
    val instrumentError by viewModel.error.collectAsStateWithLifecycle()
    val observedInstrument by repository.observeInstrument(instrumentId).collectAsStateWithLifecycle(
        initialValue = repository.getCachedInstrument(instrumentId)
    )
    val instrument = observedInstrument ?: vmInstrument
    val browser: ResourceBrowserViewModel = koinViewModel(key = "instrument-datasets:$instrumentId")
    val browseState by browser.state.collectAsStateWithLifecycle()
    val facets: FacetSuggestionsViewModel = koinViewModel(key = "instrument-facets:$instrumentId")
    var activeFilters by rememberSaveable(stateSaver = SearchFiltersSaver) { mutableStateOf(SearchFilters()) }
    var sortState by rememberSaveable(stateSaver = SortStateSaver) { mutableStateOf(SortState(SortField.DATE, ascending = false)) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var groupBy by rememberSaveable(stateSaver = enumStateSaver<InstrumentDatasetGroupBy>()) { mutableStateOf(InstrumentDatasetGroupBy.MEASUREMENT) }
    var showFilterSheet by rememberSaveable { mutableStateOf(false) }

    var overflowMenuExpanded by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showScrollToTop by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    val platformCtx = getPlatformContext()

    fun spec(filters: SearchFilters) = CollectionSpec(ResourceKind.Dataset, datasets = filters.toDatasetCollectionQuery(),
        scope = CollectionScope(instrumentMfid = instrument?.uniqueId ?: instrumentId)).ordered(sortState)
    val query = spec(activeFilters)
    val facet = when (groupBy) {
        InstrumentDatasetGroupBy.MEASUREMENT -> CollectionFacet.Measurement
        InstrumentDatasetGroupBy.PROJECT -> CollectionFacet.Project
        InstrumentDatasetGroupBy.SESSION -> CollectionFacet.Session
        InstrumentDatasetGroupBy.FORMAT -> CollectionFacet.Format
        InstrumentDatasetGroupBy.OWNER -> CollectionFacet.Owner
        else -> null
    }
    LaunchedEffect(query, facet) { browser.load(query, facet) }

    // Restore the persisted grouping on first composition, mirroring ProjectDetailScreen. valueOf
    // is guarded because a stored name can outlive its enum entry across an app update.
    var groupingRestored by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (groupingRestored) return@LaunchedEffect
        groupBy = runCatching { InstrumentDatasetGroupBy.valueOf(prefs.instrumentGroupBy.first()) }
            .getOrDefault(InstrumentDatasetGroupBy.MEASUREMENT).let { if (it == InstrumentDatasetGroupBy.DATE) InstrumentDatasetGroupBy.MEASUREMENT else it }
        groupingRestored = true
    }

    LaunchedEffect(instrumentId) { viewModel.load(instrumentId) }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    AppScaffold(
        modifier = modifier,
        topBar = {
            CollapsingAppTopBar(
                name = instrument?.instrumentName ?: instrumentId,
                icon = AppIcons.Instrument,
                scrollBehavior = scrollBehavior,
                onBack = onBack,
                onTitleClick = onManageInstrument,
                expandedContent = {
                    val type = instrument?.instrumentType?.takeIf { it.isNotBlank() }
                    val location = instrument?.location?.takeIf { it.isNotBlank() }
                    if (type != null || location != null) {
                        // Type and location share one onSecondaryContainer foreground - hierarchy
                        // with the name above is carried by type scale (bodySmall vs the header's
                        // emphasizedTitleLarge), not a second colour, matching ProjectDetailScreen
                        // and SectionHeader's convention. onSurfaceVariant only pairs safely with
                        // the `surface` family, not this header's secondaryContainer.
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (type != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    AppIcon(AppIcons.Instrument, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                    Text(type, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                }
                            }
                            if (type != null && location != null) {
                                Text("·", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                            if (location != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    AppIcon(AppIcons.LocationAlt, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                    Text(location, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                }
                            }
                        }
                    }
                    val memberCount = instrument?.members?.size
                    val roleLabel = instrument?.role?.displayLabel()
                    val lastActivity = instrument?.lastActivityAt?.takeIf { it.isNotBlank() }
                    if (memberCount != null || roleLabel != null || lastActivity != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (memberCount != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    AppIcon(AppIcons.Team, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                    Text(
                                        if (memberCount == 1) "1 member" else "$memberCount members",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                            if (memberCount != null && roleLabel != null) {
                                Text("·", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                            if (roleLabel != null) {
                                Text(roleLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                            if ((memberCount != null || roleLabel != null) && lastActivity != null) {
                                Text("·", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            }
                            if (lastActivity != null) {
                                Text(
                                    "Active ${formatDateTime(lastActivity).substringBefore(" · ")}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onTogglePin) {
                        AppIcon(AppIcons.Pinned, filled = isPinned, tint = if (isPinned) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                    }
                    IconButton(onClick = onHome) { AppIcon(AppIcons.Home) }
                    Box {
                        IconButton(onClick = { overflowMenuExpanded = true }) { AppIcon(AppIcons.MoreVert) }
                        DropdownMenu(expanded = overflowMenuExpanded, onDismissRequest = { overflowMenuExpanded = false }) {
                            instrument?.let { instr ->
                                CopyIdMenuItem {
                                    overflowMenuExpanded = false
                                    copyToClipboard(platformCtx, instr.uniqueId)
                                }
                                ShareMenuItem {
                                    overflowMenuExpanded = false
                                    val text = "${instr.instrumentName ?: instr.uniqueId}\nID: ${instr.uniqueId}"
                                    shareText(platformCtx, text, instr.instrumentName ?: instr.uniqueId)
                                }
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("Manage instrument") },
                                    leadingIcon = { AppIcon(AppIcons.Settings) },
                                    onClick = { overflowMenuExpanded = false; onManageInstrument() }
                                )
                                HorizontalDivider()
                            }
                            RefreshMenuItem {
                                overflowMenuExpanded = false
                                repository.invalidateInstruments()
                                viewModel.load(instrumentId, forceRefresh = true); browser.refresh()
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = browseState.isRefreshing,
            onRefresh = { viewModel.load(instrumentId, forceRefresh = true); browser.refresh() },
            modifier = Modifier.fillMaxSize().padding(padding)
        ) {
            // Name, pin, and type/location live in the collapsing top bar (see CollapsingAppTopBar
            // above) — nothing left to show above the list itself.
            // nestedScroll attached here, inside PullToRefreshBox's content rather than on its own
            // modifier, so it's closer to the list than PullToRefreshBox's own connection and gets
            // first refusal on a downward drag before that connection starts a refresh gesture.
            Box(modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection)) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    stickyHeader(key = "instrument_controls") {
                        ResourceControlsBar(
                            searchQuery = searchQuery,
                            onSearchChange = { searchQuery = it },
                            searchPlaceholder = "Find loaded resources…",
                            groupOptions = InstrumentDatasetGroupBy.entries.filter { it != InstrumentDatasetGroupBy.DATE }.map { opt ->
                                GroupByOption(opt.label, opt == groupBy) {
                                    groupBy = opt
                                    scope.launch { prefs.saveInstrumentGroupBy(opt.name) }
                                    showToast(platformCtx, "Grouped by ${opt.label}")
                                }
                            },
                            sortState = sortState,
                            sortFields = listOf(SortField.NAME, SortField.DATE, SortField.ACTIVITY),
                            onSortStateChange = {
                                sortState = it
                                showToast(platformCtx, "Sorted by ${it.field.label} ${if (it.ascending) "↑" else "↓"}")
                            },
                            filterCount = activeFilters.activeCount,
                            onFilterClick = {
                                showFilterSheet = true
                            }
                        )
                    }

                    instrumentError?.let { message ->
                        item("instrument_error") {
                            ErrorCard(title = "Could Not Load Instrument", message = message, modifier = Modifier.padding(16.dp), onRetry = { viewModel.load(instrumentId, forceRefresh = true) })
                        }
                    }
                    resourceBrowserItems(browseState, browser.actions(onDatasetClick, searchQuery), graphExplorerUrl, searchQuery)
                }
                LazyColumnScrollbar(listState = listState, modifier = Modifier.fillMaxHeight().align(Alignment.CenterEnd))
                ScrollToTopButton(
                    visible = showScrollToTop,
                    onClick = { scope.launch { listState.animateScrollToItem(0) } },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                )
            }
        }
    }

    if (showFilterSheet) {
        CollectionFilterSheet(
            filters = activeFilters,
            viewModel = facets,
            specs = { listOf(spec(it)) },
            datasetOnly = true,
            hideInstrumentFilter = true,
            onApply = { activeFilters = it },
            onDismiss = { showFilterSheet = false }
        )
    }
}
