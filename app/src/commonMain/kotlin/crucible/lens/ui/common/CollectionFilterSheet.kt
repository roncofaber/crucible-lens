package crucible.lens.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import crucible.lens.data.api.CollectionSpec

@Composable
fun CollectionFilterSheet(
    filters: SearchFilters,
    viewModel: FacetSuggestionsViewModel,
    specs: (SearchFilters) -> List<CollectionSpec>,
    datasetOnly: Boolean = false,
    hideProjectFilter: Boolean = false,
    hideInstrumentFilter: Boolean = false,
    onApply: (SearchFilters) -> Unit,
    onDismiss: () -> Unit
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    FilterSheet(
        filters = filters, suggestions = state.suggestions, suggestionsError = state.error,
        suggestionsLoading = state.loading, hasMoreSuggestions = state.hasMore,
        onMoreSuggestions = viewModel::loadMore, onRetrySuggestions = viewModel::retry,
        onFiltersChanged = { viewModel.load(specs(it)) }, datasetOnly = datasetOnly,
        hideProjectFilter = hideProjectFilter, hideInstrumentFilter = hideInstrumentFilter,
        onApply = onApply, onDismiss = onDismiss
    )
}
