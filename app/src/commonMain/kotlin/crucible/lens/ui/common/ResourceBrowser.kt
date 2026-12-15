package crucible.lens.ui.common

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import crucible.lens.data.api.ResourceKind
import crucible.lens.data.model.*

data class ResourceBrowserActions(
    val open: (String, FacetBucket?) -> Unit,
    val toggle: (FacetBucket) -> Unit,
    val loadPage: (FacetBucket?) -> Unit,
    val retryPage: (FacetBucket?) -> Unit,
    val loadGroups: () -> Unit,
    val retryGroups: () -> Unit,
    val startFlat: () -> Unit
)

fun ResourceBrowserViewModel.actions(onResourceClick: (String, String?) -> Unit, search: String = "") = ResourceBrowserActions(
    open = { id, bucket -> onResourceClick(id, sequence(bucket, search)) },
    toggle = ::toggle, loadPage = { loadPage(it, more = true) }, retryPage = ::retryPage,
    loadGroups = { loadGroups(more = true) }, retryGroups = ::retryGroups,
    startFlat = { loadPage() }
)

@Composable
fun ResourceBrowser(
    state: ResourceBrowserState,
    actions: ResourceBrowserActions,
    graphExplorerUrl: String,
    search: String = "",
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    Box(modifier.fillMaxSize()) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            resourceBrowserItems(state, actions, graphExplorerUrl, search)
        }
        LazyColumnScrollbar(listState, Modifier.fillMaxHeight().align(Alignment.CenterEnd))
    }
}

@OptIn(ExperimentalFoundationApi::class)
fun LazyListScope.resourceBrowserItems(
    state: ResourceBrowserState,
    actions: ResourceBrowserActions,
    graphExplorerUrl: String,
    search: String = ""
) {
    if (state.spec == null) {
        item("initial_loading") { LoadingItem() }
        return
    }
    val icon = if (state.spec.kind == ResourceKind.Sample) AppIcons.Sample else AppIcons.Dataset
    if (state.offline) item("offline") {
        Text("Showing offline copy. Shared items may be missing.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
    }
    fun LazyListScope.pageItems(page: CollectionPageState, bucket: FacetBucket? = null) {
        val prefix = bucket?.collectionKey() ?: "flat"
        val rows = page.page.items.filter { search.isBlank() || it.name.contains(search, true) || it.uniqueId.contains(search, true) }
        itemsIndexed(rows, key = { _, row -> "$prefix:${row.uniqueId}" }) { index, row ->
            val projectId = when (row) { is Sample -> row.resolvedProjectId; is Dataset -> row.resolvedProjectId }
            val projectName = when (row) { is Sample -> row.resolvedProjectName; is Dataset -> row.resolvedProjectName }
            val projectMfid = when (row) { is Sample -> row.resolvedProjectReference; is Dataset -> row.resolvedProjectReference }
            ResourceRow(
                title = row.name, subtitle = row.uniqueId, uniqueId = row.uniqueId,
                graphExplorerUrl = graphExplorerUrl, projectId = projectId,
                resourceType = if (row is Sample) "sample" else "dataset",
                snippet = projectName?.takeIf { projectMfid != state.spec.scope.projectMfid }?.let { "Assigned to $it" }, showDivider = index > 0,
                onClick = { actions.open(row.uniqueId, bucket) }
            )
        }
        if (page.loading) item("$prefix:loading") { LoadingItem() }
        if (page.page.nextCursor != null && !page.loading && page.error == null) item("$prefix:more:${page.page.nextCursor}") {
            LaunchedEffect(Unit) { actions.loadPage(bucket) }
            LoadingItem()
        }
        if (page.error != null) item("$prefix:error") {
            ErrorCard(title = "Could not load resources", message = page.error, modifier = Modifier.padding(16.dp),
                onRetry = { actions.retryPage(bucket) })
        }
        if (rows.isEmpty() && page.initialized && page.page.nextCursor == null && !page.loading && page.error == null) item("$prefix:empty") {
            Text("No matching resources", Modifier.padding(16.dp))
        }
    }
    if (search.isNotBlank() && !state.offline && !state.flat.initialized && !state.flat.loading && state.flat.error == null) item("search:start") {
        LaunchedEffect(Unit) { actions.startFlat() }
        LoadingItem()
    }
    if (state.facet == null || search.isNotBlank()) {
        pageItems(state.flat)
    } else {
        state.groups.forEach { bucket ->
            val key = bucket.collectionKey()
            val expanded = key in state.expanded
            stickyHeader("group:$key") {
                SectionHeader(title = if (bucket.value == null) "No ${state.facet.label.lowercase()}" else bucket.displayLabel,
                    count = bucket.count, icon = icon, expanded = expanded, onToggle = { actions.toggle(bucket) })
            }
            if (expanded) pageItems(state.groupPages[key] ?: CursorPageState(operation = PageLoad.Initial), bucket)
        }
        if (state.directory.loading) item("groups:loading") { LoadingItem() }
        if (state.directory.error != null) item("groups:error") {
            ErrorCard(title = "Could not load groups", message = state.directory.error, modifier = Modifier.padding(16.dp),
                onRetry = { actions.retryGroups() })
        }
        if (state.directory.nextCursor != null && !state.directory.loading && state.directory.error == null) item("groups:more:${state.directory.nextCursor}") {
            LaunchedEffect(Unit) { actions.loadGroups() }
            LoadingItem()
        }
        if (state.groups.isEmpty() && !state.directory.loading && state.directory.error == null) item("groups:empty") {
            Text("No matching resources", Modifier.padding(16.dp))
        }
    }
}

