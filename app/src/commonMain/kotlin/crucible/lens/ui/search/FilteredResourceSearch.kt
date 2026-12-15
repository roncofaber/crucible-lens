package crucible.lens.ui.search

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import crucible.lens.data.api.*
import crucible.lens.data.util.SortField
import crucible.lens.data.util.SortState
import crucible.lens.ui.common.*
import org.koin.compose.viewmodel.koinViewModel

@Composable
internal fun FilteredResourceSearch(kind: ResourceKind, filters: SearchFilters, text: String, graphExplorerUrl: String, onResourceClick: (String, String?) -> Unit) {
    var sort by rememberSaveable(stateSaver = SortStateSaver) { mutableStateOf(SortState(SortField.DATE, false)) }
    val browser: ResourceBrowserViewModel = koinViewModel(key = "filtered-search:${kind.apiValue}")
    val state by browser.state.collectAsStateWithLifecycle()
    val spec = CollectionSpec(kind, samples = filters.toSampleCollectionQuery(), datasets = filters.toDatasetCollectionQuery()).ordered(sort)
    LaunchedEffect(spec) { browser.load(spec, null) }
    Column(Modifier.fillMaxSize()) {
        ResourceControlsBar(searchQuery = "", onSearchChange = {}, searchPlaceholder = "", showSearch = false, groupOptions = emptyList(),
            sortState = sort, onSortStateChange = { sort = it }, sortFields = listOf(SortField.NAME, SortField.DATE, SortField.ACTIVITY))
        ResourceBrowser(state, browser.actions(onResourceClick, text), graphExplorerUrl, text, Modifier.weight(1f))
    }
}
