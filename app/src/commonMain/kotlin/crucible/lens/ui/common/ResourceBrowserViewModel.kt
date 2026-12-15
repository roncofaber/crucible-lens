package crucible.lens.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import crucible.lens.data.api.*
import crucible.lens.data.model.FacetBucket
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.data.repository.ResourceSequence
import crucible.lens.data.repository.ResourceSequences
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class ResourceBrowserViewModel(
    private val repository: CrucibleRepository,
    private val sequences: ResourceSequences
) : ViewModel() {
    private val _state = MutableStateFlow(ResourceBrowserState())
    val state = _state.asStateFlow()
    private var generation = 0L
    private val jobs = mutableListOf<Job>()
    private var revision = repository.collectionRevision.value

    init {
        viewModelScope.launch {
            combine(_state.subscriptionCount, repository.collectionRevision) { count, changed -> count to changed }
                .collectLatest { (count, changed) ->
                    if (changed.affects(revision, _state.value.spec?.kind)) {
                        cancelLoads()
                        _state.update { it.invalidate(revision, changed) }
                    }
                    revision = changed
                    if (count > 0 && _state.value.needsRefresh && _state.value.spec != null) {
                        delay(200)
                        if (_state.value.needsRefresh) refresh()
                    }
                }
        }
    }

    private fun cancelLoads() {
        jobs.forEach { it.cancel() }
        jobs.clear()
        generation++
    }

    private fun launchLoad(block: suspend () -> Unit) {
        jobs.removeAll { it.isCompleted }
        jobs += viewModelScope.launch { block() }
    }

    fun load(spec: CollectionSpec, facet: CollectionFacet?) {
        val effectiveFacet = facet.takeIf { spec.supportsFacets }
        if (_state.value.spec == spec && _state.value.facet == effectiveFacet && revision.epoch == repository.collectionRevision.value.epoch) return
        cancelLoads()
        revision = repository.collectionRevision.value
        _state.value = ResourceBrowserState(spec = spec, facet = effectiveFacet)
        if (effectiveFacet == null) loadPage() else loadGroups()
    }

    fun refresh() {
        if (_state.value.spec == null) return
        cancelLoads()
        if (revision.epoch != repository.collectionRevision.value.epoch) {
            _state.update { ResourceBrowserState(spec = it.spec, facet = it.facet) }
        }
        revision = repository.collectionRevision.value
        _state.update { it.cancelLoads().copy(needsRefresh = false) }
        if (_state.value.facet == null) loadPage(refresh = true) else loadGroups(refresh = true)
    }

    fun toggle(bucket: FacetBucket) {
        val key = bucket.collectionKey()
        val opening = key !in _state.value.expanded
        _state.update { it.copy(expanded = if (opening) it.expanded + key else it.expanded - key) }
        if (opening && key !in _state.value.groupPages) loadPage(bucket)
    }

    fun retryPage(bucket: FacetBucket?) {
        val current = bucket?.let { _state.value.groupPages[it.collectionKey()] } ?: _state.value.flat
        loadPage(bucket, more = current.failedOperation == PageLoad.Append, refresh = current.failedOperation == PageLoad.Refresh)
    }

    fun retryGroups() {
        val current = _state.value.directory
        loadGroups(more = current.failedOperation == PageLoad.Append, refresh = current.failedOperation == PageLoad.Refresh)
    }

    fun loadPage(bucket: FacetBucket? = null, more: Boolean = false, refresh: Boolean = false) {
        val initial = _state.value
        val spec = initial.spec ?: return
        val key = bucket?.collectionKey()
        val current = if (key == null) initial.flat else initial.groupPages[key] ?: CursorPageState()
        if (current.loading || (more && current.nextCursor == null)) return
        val cursor = current.nextCursor.takeIf { more }
        val query = if (bucket == null) spec else spec.inBucket(initial.facet ?: return, bucket.value)
        val version = generation
        val epoch = repository.captureCacheEpoch()
        val requestedRevision = repository.collectionRevision.value.forKind(spec.kind)
        fun isCurrent() = version == generation && repository.isCacheEpochCurrent(epoch) &&
            requestedRevision == repository.collectionRevision.value.forKind(spec.kind)
        fun update(page: CollectionPageState) {
            if (!isCurrent()) return
            _state.update { if (key == null) it.copy(flat = page) else it.copy(groupPages = it.groupPages + (key to page)) }
        }
        val pending = current.begin(more)
        update(pending)
        launchLoad {
            val result = if (initial.offline && !refresh) {
                repository.offlineCollection(query)?.let { ApiResult.Success(offlineCollectionPage(it, query)) }
                    ?: ApiResult.Error(0, "Offline snapshot unavailable")
            } else repository.fetchCollectionPage(query, cursor)
            if (!isCurrent()) return@launchLoad
            when (result) {
                is ApiResult.Success -> {
                    update(pending.complete(result.data.items, result.data.nextCursor, result.data.total) { it.uniqueId })
                    if (key == null && refresh) _state.update { it.copy(offline = false) }
                }
                is ApiResult.Error -> {
                    val fallback = if (bucket == null && pending.canUseOfflineSnapshot && (result.code <= 0 || result.code >= 500)) repository.offlineCollection(query) else null
                    if (fallback != null) _state.update { it.offlineSnapshot(offlineCollectionPage(fallback, spec).items) }
                    else update(pending.fail("Could not load resources. ${failureReason(result.code)}"))
                }
            }
        }
    }

    fun loadGroups(more: Boolean = false, refresh: Boolean = false) {
        val initial = _state.value
        val spec = initial.spec ?: return
        val field = initial.facet ?: return
        val current = initial.directory
        if (current.loading || (more && current.nextCursor == null)) return
        val version = generation
        val epoch = repository.captureCacheEpoch()
        val requestedRevision = repository.collectionRevision.value.forKind(spec.kind)
        val pending = current.begin(more)
        _state.update { it.copy(directory = pending) }
        launchLoad {
            var cursor = current.nextCursor.takeIf { more }
            val rows = mutableListOf<FacetBucket>()
            val seen = mutableSetOf<String>()
            var failure: ApiResult.Error? = null
            do {
                val result = repository.fetchCollectionFacets(spec, field, cursor, forceRefresh = refresh)
                when (result) {
                    is ApiResult.Success -> {
                        rows += result.data.buckets
                        val next = result.data.nextCursor
                        if (next != null && (next == cursor || !seen.add(next))) failure = ApiResult.Error(0, "Repeated cursor")
                        cursor = next
                    }
                    is ApiResult.Error -> failure = result
                }
            } while (failure == null && refresh && cursor != null && rows.size < current.items.size)
            if (version != generation || !repository.isCacheEpochCurrent(epoch) ||
                requestedRevision != repository.collectionRevision.value.forKind(spec.kind)) return@launchLoad
            val error = failure
            if (error != null) {
                val fallback = if (pending.canUseOfflineSnapshot && (error.code <= 0 || error.code >= 500)) repository.offlineCollection(spec) else null
                _state.update {
                    if (fallback != null) it.offlineSnapshot(offlineCollectionPage(fallback, spec).items)
                    else it.copy(directory = pending.fail("Could not load groups. ${failureReason(error.code)}"))
                }
            } else {
                _state.update { it.groupsLoaded(pending.complete(rows, cursor) { bucket -> bucket.value }, refresh) }
                if (refresh) {
                    _state.value.groups.filter { it.collectionKey() in _state.value.expanded }.forEach { loadPage(it, refresh = true) }
                }
            }
        }
    }

    fun sequence(bucket: FacetBucket? = null, search: String = ""): String? {
        val state = _state.value
        val spec = state.spec ?: return null
        val grouped = bucket?.takeIf { search.isBlank() }
        val query = grouped?.let { spec.inBucket(state.facet ?: return null, it.value) } ?: spec
        val page = (grouped?.let { state.groupPages[it.collectionKey()] } ?: state.flat).page
        val visible = if (search.isBlank()) page else ResourcePage(page.items.filter { it.name.contains(search, true) || it.uniqueId.contains(search, true) })
        return sequences.start(ResourceSequence(query, visible, offline = state.offline, fixedResults = search.isNotBlank()))
    }
}
