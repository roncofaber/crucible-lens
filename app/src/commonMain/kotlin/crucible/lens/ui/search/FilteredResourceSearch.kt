package crucible.lens.ui.search

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import crucible.lens.data.api.*
import crucible.lens.data.util.SortField
import crucible.lens.data.util.SortState
import crucible.lens.ui.common.*
import org.koin.compose.viewmodel.koinViewModel

@Composable
internal fun FilteredResourceSearch(filters: SearchFilters, text: String, graphExplorerUrl: String, onResourceClick: (String, String?) -> Unit) {
    var kind by remember { mutableStateOf(ResourceKind.Dataset) }
    var sort by remember { mutableStateOf(SortState(SortField.DATE, false)) }
    var facet by remember(kind) { mutableStateOf<CollectionFacet?>(null) }
    val browser: ResourceBrowserViewModel = koinViewModel(key = "filtered-search:${kind.apiValue}")
    val state by browser.state.collectAsStateWithLifecycle()
    val spec = CollectionSpec(kind, samples = filters.toSampleCollectionQuery(), datasets = filters.toDatasetCollectionQuery()).ordered(sort)
    LaunchedEffect(spec, facet) { browser.load(spec, facet) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ResourceKind.entries.forEach { value ->
                FilterChip(selected = kind == value, onClick = { kind = value }, label = { Text(if (value == ResourceKind.Sample) "Samples" else "Datasets") })
            }
        }
        ResourceControlsBar(searchQuery = "", onSearchChange = {}, searchPlaceholder = "Use the search field above",
            showSearch = false,
            groupOptions = (listOf<CollectionFacet?>(null) + if (kind == ResourceKind.Sample) listOf(CollectionFacet.Type, CollectionFacet.Owner, CollectionFacet.Project) else CollectionFacet.entries.filter { it != CollectionFacet.Type }).map { value ->
                GroupByOption(value?.label ?: "None", facet == value) { facet = value }
            }, sortState = sort, onSortStateChange = { sort = it }, sortFields = listOf(SortField.NAME, SortField.DATE, SortField.ACTIVITY))
        ResourceBrowser(state, browser, graphExplorerUrl, onResourceClick, text, Modifier.weight(1f))
    }
}
