package crucible.lens.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import crucible.lens.data.api.*
import crucible.lens.data.model.FacetBucket
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.data.repository.ResourceSequence
import crucible.lens.data.repository.ResourceSequences
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

data class CollectionPageState(
    val page: ResourcePage = ResourcePage(emptyList()),
    val loading: Boolean = false,
    val error: String? = null
)

data class ResourceBrowserState(
    val spec: CollectionSpec? = null,
    val facet: CollectionFacet? = null,
    val flat: CollectionPageState = CollectionPageState(),
    val groups: List<FacetBucket> = emptyList(),
    val groupPages: Map<String, CollectionPageState> = emptyMap(),
    val expanded: Set<String> = emptySet(),
    val nextFacetCursor: String? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val offline: Boolean = false
)

fun FacetBucket.collectionKey(): String = value?.let { "value:$it" } ?: "missing"

class ResourceBrowserViewModel(
    private val repository: CrucibleRepository,
    private val sequences: ResourceSequences
) : ViewModel() {
    private val _state = MutableStateFlow(ResourceBrowserState())
    val state = _state.asStateFlow()
    private var generation = 0L
    private val jobs = mutableListOf<Job>()

    init {
        viewModelScope.launch {
            repository.collectionRevision.drop(1).collect {
                val previous = _state.value
                jobs.forEach { it.cancel() }
                generation++
                _state.value = ResourceBrowserState(loading = false)
                previous.spec?.let { load(it, previous.facet, force = true) }
            }
        }
    }

    fun load(spec: CollectionSpec, facet: CollectionFacet?, force: Boolean = false) {
        val effectiveFacet = facet.takeIf { spec.supportsFacets }
        if (!force && _state.value.spec == spec && _state.value.facet == effectiveFacet) return
        jobs.forEach { it.cancel() }
        jobs.clear()
        generation++
        _state.value = ResourceBrowserState(spec = spec, facet = effectiveFacet)
        if (effectiveFacet == null) loadPage() else loadGroups()
    }

    fun refresh() { _state.value.spec?.let { load(it, _state.value.facet, force = true) } }

    fun toggle(bucket: FacetBucket) {
        val key = bucket.collectionKey()
        val opening = key !in _state.value.expanded
        _state.update { it.copy(expanded = if (opening) it.expanded + key else it.expanded - key) }
        if (opening && key !in _state.value.groupPages) loadPage(bucket)
    }

    fun loadPage(bucket: FacetBucket? = null, more: Boolean = false) {
        val initial = _state.value
        val spec = initial.spec ?: return
        val key = bucket?.collectionKey()
        val current = if (key == null) initial.flat else initial.groupPages[key] ?: CollectionPageState()
        if (current.loading) return
        val cursor = current.page.nextCursor.takeIf { more }
        if (more && cursor == null) return
        val query = if (bucket == null) spec else spec.inBucket(initial.facet ?: return, bucket.value)
        val version = generation
        val epoch = repository.captureCacheEpoch()
        fun update(page: CollectionPageState) {
            if (version != generation || !repository.isCacheEpochCurrent(epoch)) return
            _state.update {
                if (key == null) it.copy(flat = page, loading = false)
                else it.copy(groupPages = it.groupPages + (key to page))
            }
        }
        update(current.copy(loading = true, error = null))
        jobs += viewModelScope.launch {
            val result = if (initial.offline) {
                repository.offlineCollection(query)?.let { ApiResult.Success(offlineCollectionPage(it, query)) }
                    ?: ApiResult.Error(0, "Offline snapshot unavailable")
            } else repository.fetchCollectionPage(query, cursor)
            when (result) {
                is ApiResult.Success -> {
                    if (cursor != null && result.data.nextCursor == cursor) {
                        update(current.copy(error = "The server repeated a page. Refresh to continue."))
                    } else update(CollectionPageState(if (more) appendResourcePage(current.page, result.data) else result.data))
                }
                is ApiResult.Error -> {
                    val fallback = if (bucket == null && (result.code <= 0 || result.code >= 500)) repository.offlineCollection(query) else null
                    if (fallback != null && version == generation && repository.isCacheEpochCurrent(epoch)) {
                        _state.update { it.copy(offline = true) }
                        update(CollectionPageState(offlineCollectionPage(fallback, query)))
                    } else update(current.copy(error = "Could not load resources (${result.code}). Try again."))
                }
            }
        }
    }

    fun loadGroups(more: Boolean = false) {
        val initial = _state.value
        val spec = initial.spec ?: return
        val field = initial.facet ?: return
        val cursor = initial.nextFacetCursor.takeIf { more }
        if (more && (cursor == null || initial.loading)) return
        val version = generation
        val epoch = repository.captureCacheEpoch()
        _state.update { it.copy(loading = true, error = null) }
        jobs += viewModelScope.launch {
            val result = repository.fetchCollectionFacets(spec, field, cursor)
            if (version != generation || !repository.isCacheEpochCurrent(epoch)) return@launch
            when (result) {
                is ApiResult.Success -> _state.update {
                    if (cursor != null && result.data.nextCursor == cursor) it.copy(loading = false, error = "The server repeated a page. Refresh to continue.")
                    else it.copy(
                        groups = ((if (more) it.groups else emptyList()) + result.data.buckets).distinctBy { bucket -> bucket.value },
                        nextFacetCursor = result.data.nextCursor, loading = false
                    )
                }
                is ApiResult.Error -> {
                    val fallback = if (result.code <= 0 || result.code >= 500) repository.offlineCollection(spec) else null
                    _state.update {
                        if (fallback == null) it.copy(loading = false, error = "Could not load groups (${result.code}). Try again.")
                        else it.copy(loading = false, offline = true, groups = offlineFacetBuckets(offlineCollectionPage(fallback, spec).items, field), nextFacetCursor = null)
                    }
                }
            }
        }
    }

    fun sequence(bucket: FacetBucket? = null, search: String = ""): String? {
        val state = _state.value
        val spec = state.spec ?: return null
        val query = bucket?.let { spec.inBucket(state.facet ?: return null, it.value) } ?: spec
        val page = bucket?.let { state.groupPages[it.collectionKey()]?.page } ?: state.flat.page
        val visible = if (search.isBlank()) page else ResourcePage(page.items.filter { it.name.contains(search, true) || it.uniqueId.contains(search, true) })
        return sequences.start(ResourceSequence(query, visible, offline = state.offline, fixedResults = search.isNotBlank()))
    }
}
