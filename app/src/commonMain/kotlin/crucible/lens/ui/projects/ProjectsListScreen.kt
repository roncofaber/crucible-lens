@file:OptIn(ExperimentalMaterial3Api::class)
package crucible.lens.ui.projects
import androidx.compose.material3.ExperimentalMaterial3Api
import crucible.lens.platform.*

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import crucible.lens.ui.common.AppIcon
import crucible.lens.ui.common.AppIconToken
import crucible.lens.ui.common.AppIcons
import crucible.lens.ui.common.AppTopBar
import crucible.lens.ui.common.IdText
import crucible.lens.ui.common.ResourceListDividerInset
import crucible.lens.ui.common.SectionHeader
import crucible.lens.ui.common.SkeletonRow
import crucible.lens.ui.common.SwipeAction
import crucible.lens.ui.common.SwipeToHideItem
import crucible.lens.ui.common.hideWithUndo
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import crucible.lens.ui.common.SearchBar

import crucible.lens.data.model.Dataset
import crucible.lens.data.model.Project
import crucible.lens.data.model.Sample
import crucible.lens.data.util.SortField
import crucible.lens.data.util.SortState
import crucible.lens.data.util.applySortState
import crucible.lens.data.util.formatDateTime
import crucible.lens.data.util.matchesSearch
import crucible.lens.ui.common.ErrorCard
import crucible.lens.ui.common.RefreshMenuItem
import crucible.lens.ui.common.ManageSyncedProjectsMenuItem
import crucible.lens.ui.common.ManageProjectMenuItem
import crucible.lens.ui.common.ToggleSyncMenuItem
import crucible.lens.ui.common.CopyIdMenuItem
import crucible.lens.ui.common.LongPressMenuBox
import crucible.lens.platform.showToast
import crucible.lens.ui.common.LazyColumnScrollbar
import crucible.lens.ui.common.NotificationDot
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.data.sync.DataSyncManager
import crucible.lens.data.sync.toSyncTarget
import crucible.lens.ui.common.AppScaffold
import crucible.lens.ui.common.LoadState
import crucible.lens.ui.common.ScrollToTopButton
import crucible.lens.ui.common.ScrollToTopButtonClearance
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProjectsListScreen(
    modifier: Modifier = Modifier,
    onBack: () -> Unit,
    onHome: () -> Unit,
    onProjectClick: (String) -> Unit,
    pinnedProjects: Set<String> = emptySet(),
    onTogglePin: (String) -> Unit = {},
    archivedProjects: Set<String> = emptySet(),
    onToggleArchive: (String) -> Unit = {},
    syncedProjects: Set<String> = emptySet(),
    onToggleSync: (String) -> Unit = {},
    onManageSyncedProjects: () -> Unit = {},
    onCreateProject: () -> Unit = {},
    canCreateProject: Boolean = true,
    onManageProject: (String) -> Unit = {},
    currentUserOrcid: String? = null,
    accountId: String? = null,
) {
    val platformContext = getPlatformContext()
    val viewModel: ProjectsListViewModel = koinViewModel()
    val repository = koinInject<CrucibleRepository>()
    val dataSyncManager = koinInject<DataSyncManager>()
    val loadState by viewModel.loadState.collectAsStateWithLifecycle()
    val refreshScope = rememberCoroutineScope()
    // Pending-request counts are cheap enough to refresh alongside the project list itself
    // (see fetchPendingJoinRequestCounts) — one extra call per refresh, not per project.
    fun refreshProjects() {
        viewModel.load(forceRefresh = true)
        val ledProjectIds = (loadState as? LoadState.Success)?.data
            ?.filter { it.projectLeadOrcid == currentUserOrcid }
            ?.map { it.projectId }
            ?: emptyList()
        if (currentUserOrcid != null && ledProjectIds.isNotEmpty()) {
            refreshScope.launch {
                try { repository.fetchPendingJoinRequestCounts(ledProjectIds) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { }
            }
        }
    }
    val projectCounts by viewModel.projectCounts.collectAsStateWithLifecycle()
    // Persistent cache summaries - loaded immediately for instant display
    // Saveable so a group's collapsed/expanded state survives opening a project and coming back.
    var syncedExpanded by rememberSaveable { mutableStateOf(true) }
    var unsyncedExpanded by rememberSaveable { mutableStateOf(false) }
    var archivedExpanded by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var filterLedByMe by rememberSaveable { mutableStateOf(false) }
    var filterActiveOnly by rememberSaveable { mutableStateOf(false) }
    var sortMenuExpanded by remember { mutableStateOf(false) }
    var sortState by remember { mutableStateOf(SortState(SortField.NAME, true)) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val showScrollToTop by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 } }
    // Projects pending unsync — excluded from syncedProjectsList so LazyColumn animates the removal
    // cleanly. onToggleSync is only called after the snackbar window closes without undo.
    val pendingUnsync = remember { mutableStateMapOf<String, Boolean>() }
    // Generation counter per project — bumped on undo so the re-shown item's items() key changes,
    // giving it a fresh SwipeToDismissBoxState (there's no supported way to reset a committed
    // SwipeToDismissBoxState back to Settled without fighting an in-progress drag).
    val undoGenerations = remember { mutableStateMapOf<String, Int>() }

    LaunchedEffect(Unit) { /* ViewModel loads on init */ }

    // Preload and cache samples/datasets per project in background (also populates counts).
    // Priority: pinned projects first. Only synced projects are preloaded; everything else
    // fetches on demand when opened (this effect re-runs on the next syncedProjects change and
    // naturally picks up newly-synced projects).
    // This automatically cancels when the user navigates away from this screen.
    // Re-triggers when projects change, syncedProjects changes, OR reloadTrigger increments.
    LaunchedEffect(loadState, syncedProjects) {
        val projectList = (loadState as? LoadState.Success)?.data ?: return@LaunchedEffect
        val prioritizedProjects = projectList
            .filter { it.uniqueId in syncedProjects }
            .sortedByDescending { it.uniqueId in pinnedProjects }

        var consecutiveFailures = 0
        val maxConsecutiveFailures = 5

        // Process in small batches to avoid overwhelming the device
        prioritizedProjects.chunked(5).forEach { batch ->
            // Stop if we've had too many consecutive failures (likely network issue)
            if (consecutiveFailures >= maxConsecutiveFailures) {
                return@LaunchedEffect
            }
            batch.forEach { project ->
                launch {
                    try {
                        val (samples, datasets) = if (accountId != null) {
                            dataSyncManager.syncProject(platformContext, accountId, project.toSyncTarget()).let {
                                it.samples to it.datasets
                            }
                        } else {
                            repository.fetchProjectData(project.uniqueId, project.projectId)
                        }
                        viewModel.updateCount(project.projectId, samples.size, datasets.size)
                        consecutiveFailures = 0
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        consecutiveFailures++
                    }
                }
            }
            // Small delay between batches to avoid overwhelming the device
            kotlinx.coroutines.delay(150)
        }

    }

    // Use real projects if available, otherwise convert persistent summaries
    val allProjects = (loadState as? LoadState.Success)?.data ?: emptyList()

    // Search does per-project cache lookups and scans dataset metadata - expensive for many
    // synced projects, so memoize it instead of re-scanning on every recomposition (e.g. every
    // keystroke). Computed here rather than inline inside the LazyColumn below because that
    // builder's content lambda (`LazyListScope.() -> Unit`) isn't itself a composable scope, so
    // `remember` can't be called from inside it - only from `item {}`/`stickyHeader {}` blocks.
    // `projectCounts` doubles as a "the cache this reads from just got new project data" signal -
    // it's updated the same moment fetchProjectData populates the sample/dataset cache in the
    // preload effect above, so results still improve as background preload completes rather than
    // going stale until searchQuery changes again.
    val filteredProjects = remember(allProjects, searchQuery, projectCounts, filterLedByMe, filterActiveOnly, currentUserOrcid) {
        val textFiltered = if (searchQuery.isBlank()) {
            allProjects
        } else {
            allProjects.filter { project ->
                // Search in project properties
                val matchesProject = project.title?.contains(searchQuery, ignoreCase = true) == true ||
                    project.projectId.contains(searchQuery, ignoreCase = true) ||
                    project.organization?.contains(searchQuery, ignoreCase = true) == true ||
                    project.lead?.email?.contains(searchQuery, ignoreCase = true) == true

                // Search in cached samples
                val matchesSamples = repository.getCachedProjectSamples(project.projectId)
                    ?.any { it.matchesSearch(searchQuery) } == true

                // Search in cached datasets (including metadata)
                val matchesDatasets = repository.getCachedProjectDatasets(project.projectId)
                    ?.any { it.matchesSearch(searchQuery) } == true

                matchesProject || matchesSamples || matchesDatasets
            }
        }
        textFiltered.filter { project ->
            (!filterLedByMe || currentUserOrcid == null || project.projectLeadOrcid == currentUserOrcid) &&
                (!filterActiveOnly || project.status == null || project.status.equals("active", ignoreCase = true))
        }
    }
    // Cheap bookkeeping (sort/pin/pending-unsync), unlike the search above - recomputed on every
    // recomposition is fine since it's just comparisons over the already-filtered project list.
    val syncedProjectsList = filteredProjects
        .filter { it.uniqueId in syncedProjects && it.uniqueId !in archivedProjects && pendingUnsync[it.uniqueId] != true }
        .applySortState(
            sortState,
            name = { title?.lowercase() ?: projectId.lowercase() },
            mfid = { projectId.lowercase() },
            date = { createdAt ?: "" },
            activity = { lastActivityAt ?: modifiedAt ?: createdAt ?: "" }
        )
        // Pinned always float to top regardless of sort
        .sortedByDescending { it.uniqueId in pinnedProjects }
    val unsyncedProjectsList = filteredProjects
        .filter { it.uniqueId !in syncedProjects && it.uniqueId !in archivedProjects }
        .applySortState(
            sortState,
            name = { title?.lowercase() ?: projectId.lowercase() },
            mfid = { projectId.lowercase() },
            date = { createdAt ?: "" },
            activity = { lastActivityAt ?: modifiedAt ?: createdAt ?: "" }
        )
    val archivedProjectsList = filteredProjects
        .filter { it.uniqueId in archivedProjects }
        .applySortState(
            sortState,
            name = { title?.lowercase() ?: projectId.lowercase() },
            mfid = { projectId.lowercase() },
            date = { createdAt ?: "" },
            activity = { lastActivityAt ?: modifiedAt ?: createdAt ?: "" }
        )

    AppScaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            AppTopBar(
                title = "Projects",
                onBack = onBack,
                actions = {
                    IconButton(onClick = onHome) {
                        AppIcon(AppIcons.Home)
                    }
                    var listMenuExpanded by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { listMenuExpanded = true }) {
                            AppIcon(AppIcons.MoreVert)
                        }
                        DropdownMenu(expanded = listMenuExpanded, onDismissRequest = { listMenuExpanded = false }) {
                            if (canCreateProject) {
                                DropdownMenuItem(
                                    text = { Text("New project") },
                                    leadingIcon = { AppIcon(AppIcons.Add) },
                                    onClick = { listMenuExpanded = false; onCreateProject() }
                                )
                            }
                            ManageSyncedProjectsMenuItem { listMenuExpanded = false; onManageSyncedProjects() }
                            RefreshMenuItem { listMenuExpanded = false; refreshProjects() }
                        }
                    }
                }
            )
        }
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = loadState.isRefreshingNow,
            onRefresh = { refreshProjects() },
            modifier = modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Search bar sits outside LazyColumn so group headers can stick
                    // without pushing the search bar off-screen
                    Surface(color = MaterialTheme.colorScheme.background) {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                SearchBar(
                                    query = searchQuery,
                                    onQueryChange = { searchQuery = it },
                                    placeholder = "Search by name, ID, or project lead…",
                                    modifier = Modifier.weight(1f)
                                )
                                Box {
                                    IconButton(onClick = { sortMenuExpanded = true }) {
                                        AppIcon(AppIcons.Sort,
                                            modifier = Modifier.size(20.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    DropdownMenu(expanded = sortMenuExpanded, onDismissRequest = { sortMenuExpanded = false }) {
                                        listOf(
                                            SortField.NAME to "Name",
                                            SortField.MFID to "Project ID",
                                            SortField.DATE to "Date created",
                                            SortField.ACTIVITY to "Last activity"
                                        ).forEach { (field, label) ->
                                            DropdownMenuItem(
                                                text = { Text(label) },
                                                leadingIcon = {
                                                    if (sortState.field == field)
                                                        AppIcon(if (sortState.ascending) AppIcons.ParentResource else AppIcons.ChildResource,
                                                            modifier = Modifier.size(14.dp),
                                                            tint = MaterialTheme.colorScheme.primary
                                                        )
                                                    else Spacer(Modifier.size(14.dp))
                                                },
                                                onClick = {
                                                    sortState = if (sortState.field == field)
                                                        sortState.copy(ascending = !sortState.ascending)
                                                    else SortState(field, field != SortField.DATE && field != SortField.ACTIVITY)
                                                    sortMenuExpanded = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                            val hasNonActiveProjects = allProjects.any { it.status != null && !it.status.equals("active", ignoreCase = true) }
                            if (currentUserOrcid != null || hasNonActiveProjects || filterActiveOnly) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 2.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (currentUserOrcid != null) {
                                        FilterChip(
                                            selected = filterLedByMe,
                                            onClick = { filterLedByMe = !filterLedByMe },
                                            label = { Text("Led by me") },
                                            leadingIcon = if (filterLedByMe) {{ AppIcon(AppIcons.Check, modifier = Modifier.size(18.dp)) }} else null
                                        )
                                    }
                                    if (hasNonActiveProjects || filterActiveOnly) {
                                        FilterChip(
                                            selected = filterActiveOnly,
                                            onClick = { filterActiveOnly = !filterActiveOnly },
                                            label = { Text("Active only") },
                                            leadingIcon = if (filterActiveOnly) {{ AppIcon(AppIcons.Check, modifier = Modifier.size(18.dp)) }} else null
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // Scrollbar is scoped to this Box, not the outer one: the outer Box now
                    // also contains the search bar, and a scrollbar spanning it would be taller
                    // than the list it represents.
                    Box(modifier = Modifier.weight(1f)) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        // Clears the ScrollToTopButton FAB so the last item — including the Hidden
                        // section header/rows — is never obscured.
                        contentPadding = PaddingValues(bottom = ScrollToTopButtonClearance)
                    ) {

                    when {
                        loadState is LoadState.Loading -> items(count = 6, key = { "__skeleton_${it}__" }) {
                            SkeletonRow(hasSupportingLine = true, hasTrailing = true)
                        }
                        loadState is LoadState.Error -> item(key = "__error__") {
                            Box(modifier = Modifier.fillParentMaxWidth(), contentAlignment = Alignment.Center) {
                                ErrorCard(
                                    title = "Error Loading Projects",
                                    message = (loadState as LoadState.Error).message,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    onRetry = { refreshProjects() }
                                )
                            }
                        }
                        (loadState as? LoadState.Success)?.data?.isEmpty() == true -> item(key = "__empty__") {
                            Box(
                                modifier = Modifier.fillParentMaxWidth().fillParentMaxHeight(0.7f),
                                contentAlignment = Alignment.Center
                            ) {
                                Card(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                                ) {
                                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            AppIcon(AppIcons.FolderOpen,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Text(
                                                text = "No Projects Found",
                                                style = MaterialTheme.typography.titleMedium
                                            )
                                        }
                                        Text(
                                            text = "There are no projects available.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                        else -> {
                            val hasActiveFilter = searchQuery.isNotBlank() || filterLedByMe || filterActiveOnly
                            // Show message when search or filter returns no results
                            if (hasActiveFilter && filteredProjects.isEmpty()) {
                                item(key = "__no_search_results__") {
                                    Box(modifier = Modifier.fillParentMaxWidth(), contentAlignment = Alignment.Center) {
                                        Card(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                                        ) {
                                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    AppIcon(AppIcons.SearchOff,
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    Text(
                                                        text = "No Results Found",
                                                        style = MaterialTheme.typography.titleMedium
                                                    )
                                                }
                                                Text(
                                                    text = if (searchQuery.isNotBlank()) "No projects match \"$searchQuery\"" else "No projects match the selected filters.",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                if (syncedProjectsList.isNotEmpty()) {
                                    stickyHeader(key = "__synced_header__") {
                                        SectionHeader(
                                            title = "Syncing",
                                            count = syncedProjectsList.size,
                                            icon = AppIcons.Syncing,
                                            expanded = syncedExpanded,
                                            onToggle = { syncedExpanded = !syncedExpanded }
                                        )
                                    }
                                }

                                if (syncedExpanded) {
                                    itemsIndexed(syncedProjectsList, key = { _, it -> "${it.uniqueId}:${undoGenerations[it.uniqueId] ?: 0}" }) { index, project ->
                                    if (index > 0) {
                                        HorizontalDivider(modifier = Modifier.padding(start = ResourceListDividerInset))
                                    }
                                    SwipeToHideItem(
                                        direction = SwipeToDismissBoxValue.EndToStart,
                                        action = SwipeAction(
                                            icon = AppIcons.SyncPaused,
                                            label = "Stop syncing",
                                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                        ),
                                        onDismiss = {
                                            hideWithUndo(
                                                scope = scope,
                                                snackbarHostState = snackbarHostState,
                                                itemLabel = project.title ?: project.projectId,
                                                message = "\"${project.title ?: project.projectId}\" will stop syncing",
                                                onPending = { pending ->
                                                    if (pending) pendingUnsync[project.uniqueId] = true
                                                    else pendingUnsync.remove(project.uniqueId)
                                                },
                                                onConfirmedHide = { onToggleSync(project.uniqueId) },
                                                onUndone = {
                                                    onToggleSync(project.uniqueId)
                                                    undoGenerations[project.uniqueId] = (undoGenerations[project.uniqueId] ?: 0) + 1
                                                }
                                            )
                                        }
                                    ) {
                                        ProjectCard(
                                            project = project,
                                            counts = projectCounts[project.projectId],
                                            onClick = { onProjectClick(project.uniqueId) },
                                            isPinned = project.uniqueId in pinnedProjects,
                                            onTogglePin = {
                                                showToast(platformContext, if (project.uniqueId in pinnedProjects) "Project unpinned" else "Project pinned")
                                                onTogglePin(project.uniqueId)
                                            },
                                            onManage = { onManageProject(project.uniqueId) },
                                            onToggleSyncAction = { onToggleSync(project.uniqueId) },
                                            onToggleArchive = {
                                                showToast(platformContext, "Archived ${project.title ?: project.projectId}")
                                                onToggleArchive(project.uniqueId)
                                            }
                                        )
                                    }
                                    }
                                }

                                if (unsyncedProjectsList.isNotEmpty()) {
                                    stickyHeader(key = "__unsynced_header__") {
                                        SectionHeader(
                                            title = "Not syncing",
                                            count = unsyncedProjectsList.size,
                                            icon = AppIcons.SyncPaused,
                                            expanded = unsyncedExpanded,
                                            onToggle = { unsyncedExpanded = !unsyncedExpanded }
                                        )
                                    }

                                    if (unsyncedExpanded) {
                                        itemsIndexed(unsyncedProjectsList, key = { _, it -> "unsynced_${it.uniqueId}" }) { index, project ->
                                            if (index > 0) {
                                                HorizontalDivider(modifier = Modifier.padding(start = ResourceListDividerInset))
                                            }
                                            SwipeToHideItem(
                                                direction = SwipeToDismissBoxValue.StartToEnd,
                                                action = SwipeAction(
                                                    icon = AppIcons.Syncing,
                                                    label = "Start syncing",
                                                    containerColor = MaterialTheme.colorScheme.primary,
                                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                                ),
                                                onDismiss = {
                                                    showToast(platformContext, "Syncing ${project.title ?: project.projectId}")
                                                    onToggleSync(project.uniqueId)
                                                }
                                            ) {
                                                ProjectCard(
                                                    project = project,
                                                    counts = projectCounts[project.projectId],
                                                    onClick = { onProjectClick(project.uniqueId) },
                                                    isPinned = false,
                                                    onTogglePin = {},
                                                    isSynced = false,
                                                    onManage = { onManageProject(project.uniqueId) },
                                                    onToggleSyncAction = { onToggleSync(project.uniqueId) },
                                                    onToggleArchive = {
                                                        showToast(platformContext, "Archived ${project.title ?: project.projectId}")
                                                        onToggleArchive(project.uniqueId)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }

                                if (archivedProjectsList.isNotEmpty()) {
                                    stickyHeader(key = "__archived_header__") {
                                        SectionHeader(
                                            title = "Archived",
                                            count = archivedProjectsList.size,
                                            icon = AppIcons.HideContent,
                                            expanded = archivedExpanded,
                                            onToggle = { archivedExpanded = !archivedExpanded }
                                        )
                                    }

                                    if (archivedExpanded) {
                                        itemsIndexed(archivedProjectsList, key = { _, it -> "archived_${it.uniqueId}" }) { index, project ->
                                            if (index > 0) {
                                                HorizontalDivider(modifier = Modifier.padding(start = ResourceListDividerInset))
                                            }
                                            SwipeToHideItem(
                                                direction = SwipeToDismissBoxValue.StartToEnd,
                                                action = SwipeAction(
                                                    icon = AppIcons.ShowContent,
                                                    label = "Unarchive",
                                                    containerColor = MaterialTheme.colorScheme.primary,
                                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                                ),
                                                onDismiss = {
                                                    showToast(platformContext, "Unarchived ${project.title ?: project.projectId}")
                                                    onToggleArchive(project.uniqueId)
                                                }
                                            ) {
                                                ProjectCard(
                                                    project = project,
                                                    counts = projectCounts[project.projectId],
                                                    onClick = { onProjectClick(project.uniqueId) },
                                                    isPinned = false,
                                                    onTogglePin = {},
                                                    isSynced = project.uniqueId in syncedProjects,
                                                    isArchived = true,
                                                    onManage = { onManageProject(project.uniqueId) },
                                                    onToggleSyncAction = { onToggleSync(project.uniqueId) },
                                                    onToggleArchive = {
                                                        showToast(platformContext, "Unarchived ${project.title ?: project.projectId}")
                                                        onToggleArchive(project.uniqueId)
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }

                                // A proper call-to-action button, not a compact tappable row like
                                // "Add member" — this is the one primary action on the whole
                                // screen (create a brand new project), so it earns the same
                                // treatment as Home's "New Sample"/"New Dataset" buttons rather
                                // than blending in as just another list row.
                                if (canCreateProject) item(key = "__create_project__") {
                                    Box(modifier = Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                        OutlinedButton(
                                            onClick = onCreateProject,
                                            shape = MaterialTheme.shapes.medium,
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                        ) {
                                            AppIcon(AppIcons.Add, modifier = Modifier.size(18.dp))
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text("Create Project")
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }
                    LazyColumnScrollbar(
                        listState = listState,
                        modifier = Modifier.fillMaxHeight().align(Alignment.CenterEnd).padding(end = 4.dp)
                    )
                    }
                }
                ScrollToTopButton(
                    visible = showScrollToTop,
                    onClick = { scope.launch { listState.animateScrollToItem(0) } },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectCard(
    project: Project,
    counts: Pair<Int?, Int?>?,
    onClick: () -> Unit,
    isPinned: Boolean = false,
    onTogglePin: () -> Unit = {},
    isSynced: Boolean = true,
    isArchived: Boolean = false,
    onManage: () -> Unit = {},
    onToggleSyncAction: () -> Unit = {},
    onToggleArchive: () -> Unit = {}
) {
    // Only show ID when it differs from the display name
    val showId = project.title != null && project.title != project.projectId
    val activityDate = project.lastActivityAt?.let { crucible.lens.data.util.formatDateTime(it).substringBefore(" · ") }
    // Only ever non-null/non-zero for projects the caller leads — DataSyncManager's preload
    // scopes this fetch to led projects, so a non-lead's cache entry for this id is just absent.
    val repository = koinInject<CrucibleRepository>()
    val platformCtx = getPlatformContext()
    val pendingRequestCount by repository.observePendingJoinRequestCount(project.projectId)
        .collectAsStateWithLifecycle(initialValue = repository.getCachedPendingJoinRequestCount(project.projectId))
    LongPressMenuBox(
        menu = { dismiss ->
            ManageProjectMenuItem { dismiss(); onManage() }
            ToggleSyncMenuItem(isSynced) { dismiss(); onToggleSyncAction() }
            DropdownMenuItem(
                text = { Text(if (isArchived) "Unarchive project" else "Archive project") },
                leadingIcon = { AppIcon(if (isArchived) AppIcons.ShowContent else AppIcons.HideContent) },
                onClick = { dismiss(); onToggleArchive() }
            )
            CopyIdMenuItem { dismiss(); copyToClipboard(platformCtx, project.projectId) }
        }
    ) { onLongClick ->
        ListItem(
            headlineContent = {
                Text(
                    text = project.title ?: project.projectId,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            supportingContent = if (showId || activityDate != null) {
                {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (showId) {
                            IdText(project.projectId, modifier = Modifier.padding(start = 4.dp))
                        }
                        if (showId && activityDate != null) {
                            Text("·", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (activityDate != null) {
                            Text(
                                text = "Active $activityDate",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            } else null,
            leadingContent = {
                NotificationDot(count = pendingRequestCount) {
                    AppIcon(AppIcons.Project,
                        tint = if (isSynced && !isArchived) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (isSynced && !isArchived) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.End) {
                            CountChip(icon = AppIcons.Sample, count = counts?.first, loading = counts?.first == null)
                            CountChip(icon = AppIcons.Dataset, count = counts?.second, loading = counts?.second == null)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                        if (!isArchived) {
                            IconButton(onClick = onTogglePin, modifier = Modifier.size(40.dp)) {
                                AppIcon(AppIcons.Pinned, filled = isPinned,
                                    modifier = Modifier.size(20.dp),
                                    tint = if (isPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        AppIcon(AppIcons.NavigateNext, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                    }
                }
            },
            modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLongClick)
        )
    }
}

@Composable
private fun CountChip(
    icon: AppIconToken,
    count: Int?,
    loading: Boolean
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.small
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            AppIcon(
                icon,
                modifier = Modifier.size(11.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer
            )
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(10.dp),
                    strokeWidth = 1.5.dp,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            } else {
                Text(
                    text = count?.toString() ?: "?",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
            }
        }
    }
}
