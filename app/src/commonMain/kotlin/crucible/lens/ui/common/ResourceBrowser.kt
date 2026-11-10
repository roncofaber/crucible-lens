package crucible.lens.ui.common

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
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
    val retryGroups: () -> Unit
)

fun ResourceBrowserViewModel.actions(onResourceClick: (String, String?) -> Unit, search: String = "") = ResourceBrowserActions(
    open = { id, bucket -> onResourceClick(id, sequence(bucket, search)) },
    toggle = ::toggle, loadPage = { loadPage(it, more = true) }, retryPage = ::retryPage,
    loadGroups = { loadGroups(more = true) }, retryGroups = ::retryGroups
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
    if (!state.spec.supportsFacets) item("grouping_unavailable") {
        Text("Clear keyword and data type filters and select a registered instrument to browse groups.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
    }
    if (state.offline) item("offline") {
        Text("Offline project snapshot. Shared resources may be unavailable.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
    }
    if (search.isNotBlank()) item("search_scope") {
        Text("Finding names and IDs in loaded resources. Expand groups or load more to search further.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
    }
    fun LazyListScope.pageItems(page: CollectionPageState, bucket: FacetBucket? = null) {
        val prefix = bucket?.collectionKey() ?: "flat"
        val rows = page.page.items.filter { search.isBlank() || it.name.contains(search, true) || it.uniqueId.contains(search, true) }
        itemsIndexed(rows, key = { _, row -> "$prefix:${row.uniqueId}" }) { index, row ->
            val projectId = when (row) { is Sample -> row.resolvedProjectId; is Dataset -> row.resolvedProjectId }
            val projectName = when (row) { is Sample -> row.resolvedProjectName; is Dataset -> row.resolvedProjectName }
            ResourceRow(
                title = row.name, subtitle = row.uniqueId, uniqueId = row.uniqueId,
                graphExplorerUrl = graphExplorerUrl, projectId = projectId,
                resourceType = if (row is Sample) "sample" else "dataset",
                snippet = projectName?.let { "Assigned to $it" }, showDivider = index > 0,
                onClick = { actions.open(row.uniqueId, bucket) }
            )
        }
        if (page.loading) item("$prefix:loading") { LoadingItem() }
        if (page.error != null) item("$prefix:error") {
            ErrorCard(title = "Could Not Load Resources", message = page.error, modifier = Modifier.padding(16.dp),
                onRetry = { actions.retryPage(bucket) })
        }
        if (page.page.nextCursor != null && !page.loading && page.error == null) item("$prefix:more") {
            PageButton("Load more resources") { actions.loadPage(bucket) }
        }
        if (page.page.items.isEmpty() && !page.loading && page.error == null) item("$prefix:empty") {
            Text("No matching resources", Modifier.padding(16.dp))
        }
    }
    if (state.facet == null) {
        pageItems(state.flat)
    } else {
        state.groups.forEach { bucket ->
            val key = bucket.collectionKey()
            val expanded = key in state.expanded
            stickyHeader("group:$key") {
                SectionHeader(title = if (bucket.value == null) "Unspecified ${state.facet.label.lowercase()}" else bucket.displayLabel,
                    count = bucket.count, icon = icon, expanded = expanded, onToggle = { actions.toggle(bucket) })
            }
            if (expanded) pageItems(state.groupPages[key] ?: CursorPageState(operation = PageLoad.Initial), bucket)
        }
        if (state.directory.loading) item("groups:loading") { LoadingItem() }
        if (state.directory.error != null) item("groups:error") {
            ErrorCard(title = "Could Not Load Groups", message = state.directory.error, modifier = Modifier.padding(16.dp),
                onRetry = { actions.retryGroups() })
        }
        if (state.directory.nextCursor != null && !state.directory.loading && state.directory.error == null) item("groups:more") {
            PageButton("Load more groups") { actions.loadGroups() }
        }
        if (state.groups.isEmpty() && !state.directory.loading && state.directory.error == null) item("groups:empty") {
            Text("No matching resources", Modifier.padding(16.dp))
        }
    }
}

@Composable
private fun PageButton(label: String, onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        OutlinedButton(onClick = onClick) { Text(label) }
    }
}
