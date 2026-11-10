package crucible.lens.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import crucible.lens.data.api.*
import crucible.lens.data.model.FacetBucket
import crucible.lens.data.repository.CrucibleRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

data class FacetSuggestionsState(
    val suggestions: FacetSuggestions = FacetSuggestions(),
    val loading: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null
)

class FacetSuggestionsViewModel(private val repository: CrucibleRepository) : ViewModel() {
    private data class Key(val spec: CollectionSpec, val field: CollectionFacet)
    private val _state = MutableStateFlow(FacetSuggestionsState())
    val state = _state.asStateFlow()
    private var specs = emptyList<CollectionSpec>()
    private val buckets = mutableMapOf<Key, List<FacetBucket>>()
    private val cursors = mutableMapOf<Key, String?>()
    private var failed = emptySet<Key>()
    private var job: Job? = null

    init {
        viewModelScope.launch {
            repository.collectionRevision.drop(1).collect {
                load(specs, force = true)
            }
        }
    }

    fun load(specs: List<CollectionSpec>, force: Boolean = false) {
        if (this.specs == specs && !force) return
        job?.cancel()
        this.specs = specs
        buckets.clear()
        cursors.clear()
        failed = emptySet()
        _state.value = FacetSuggestionsState()
        if (specs.any { !it.supportsFacets }) {
            _state.value = FacetSuggestionsState(error = "Filter suggestions are unavailable with keyword, data type, or unresolved instrument-name filters.")
            return
        }
        fetch(specs.flatMap { spec ->
            val fields = if (spec.kind == ResourceKind.Sample) listOf(CollectionFacet.Type, CollectionFacet.Owner, CollectionFacet.Project)
            else CollectionFacet.entries.filter { it != CollectionFacet.Type }
            fields.filter { (it != CollectionFacet.Project || spec.scope.projectMfid == null) && (it != CollectionFacet.Instrument || spec.scope.instrumentMfid == null) }
                .map { Key(spec, it) }
        })
    }

    fun loadMore() { if (!_state.value.loading) fetch(cursors.filterValues { it != null }.keys.toList()) }
    fun retry() { if (!_state.value.loading) fetch(failed.toList()) }

    private fun fetch(keys: List<Key>) {
        val epoch = repository.captureCacheEpoch()
        _state.value = _state.value.copy(loading = true, error = null)
        job = viewModelScope.launch {
            val results = coroutineScope {
                keys.map { key -> async { key to repository.fetchCollectionFacets(key.spec, key.field, cursors[key], excludeSelection = true) } }.map { it.await() }
            }
            if (!repository.isCacheEpochCurrent(epoch)) return@launch
            failed = results.mapNotNull { (key, result) ->
                when (result) {
                    is ApiResult.Success -> {
                        if (result.data.nextCursor != null && result.data.nextCursor == cursors[key]) return@mapNotNull key
                        buckets[key] = (buckets[key].orEmpty() + result.data.buckets).distinctBy { it.value }
                        cursors[key] = result.data.nextCursor
                        null
                    }
                    is ApiResult.Error -> key
                }
            }.toSet()
            fun values(field: CollectionFacet) = normalizeFacetBuckets(buckets.filterKeys { it.field == field }.values.flatten())
            _state.value = FacetSuggestionsState(
                suggestions = FacetSuggestions(projects = values(CollectionFacet.Project), owners = values(CollectionFacet.Owner),
                    instruments = values(CollectionFacet.Instrument), measurements = values(CollectionFacet.Measurement),
                    dataFormats = values(CollectionFacet.Format), sessionNames = values(CollectionFacet.Session), sampleTypes = values(CollectionFacet.Type)),
                hasMore = cursors.values.any { it != null }, error = "Some filter values could not be loaded".takeIf { failed.isNotEmpty() }
            )
        }
    }
}
