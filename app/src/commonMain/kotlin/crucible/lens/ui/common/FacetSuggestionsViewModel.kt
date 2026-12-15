package crucible.lens.ui.common

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import crucible.lens.data.api.*
import crucible.lens.data.repository.CrucibleRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class FacetSuggestionsViewModel(private val repository: CrucibleRepository) : ViewModel() {
    private val _state = MutableStateFlow(FacetSuggestionsState())
    val state = _state.asStateFlow()
    private val jobs = mutableMapOf<FacetQuery, Job>()
    private var pending: Job? = null
    private var revision = repository.collectionRevision.value

    init {
        viewModelScope.launch {
            combine(_state.subscriptionCount, repository.collectionRevision) { count, changed -> count to changed }
                .collect { (count, changed) ->
                    val affected = _state.value.pages.keys.filter {
                        changed.affects(revision, it.spec.kind)
                    }.toSet()
                    affected.forEach { jobs.remove(it)?.cancel() }
                    _state.update { it.invalidate(revision, changed) }
                    revision = changed
                    if (count == 0) stopLoading() else scheduleMissing()
                }
        }
    }

    fun load(specs: List<CollectionSpec>) {
        val next = _state.value.select(specs)
        if (next == _state.value) return
        jobs.keys.filter { it !in next.pages }.toList().forEach { jobs.remove(it)?.cancel() }
        _state.value = next
        scheduleMissing()
    }

    private fun stopLoading() {
        pending?.cancel()
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        _state.update { it.cancelLoads() }
    }

    private fun scheduleMissing() {
        pending?.cancel()
        if (_state.subscriptionCount.value == 0) return
        pending = viewModelScope.launch {
            delay(300)
            _state.value.pages.filterValues { !it.initialized && !it.loading && it.error == null }.keys.forEach { fetch(it) }
        }
    }

    fun loadMore() {
        _state.value.pages.filterValues { it.canAppend }.keys.forEach { fetch(it, append = true) }
    }

    fun retry() {
        _state.value.pages.filterValues { it.error != null && !it.loading }.forEach { (key, page) ->
            fetch(key, append = page.failedOperation == PageLoad.Append)
        }
    }

    private fun fetch(key: FacetQuery, append: Boolean = false) {
        if (_state.subscriptionCount.value == 0 || jobs[key]?.isActive == true) return
        val current = _state.value.pages[key] ?: return
        val epoch = repository.captureCacheEpoch()
        val requestedRevision = repository.collectionRevision.value.forKind(key.spec.kind)
        val page = current.begin(append)
        _state.update { it.copy(pages = it.pages + (key to page)) }
        jobs[key] = viewModelScope.launch {
            val result = repository.fetchCollectionFacets(key.spec, key.field, current.nextCursor.takeIf { append }, excludeSelection = true)
            if (!repository.isCacheEpochCurrent(epoch) || requestedRevision != repository.collectionRevision.value.forKind(key.spec.kind)) return@launch
            _state.update { state ->
                if (key !in state.pages) state else {
                    val updated = when (result) {
                        is ApiResult.Success -> page.complete(result.data.buckets, result.data.nextCursor) { it.value }
                        is ApiResult.Error -> page.fail("Could not load filter values. ${failureReason(result.code)}")
                    }
                    state.copy(pages = state.pages + (key to updated))
                }
            }
        }
    }
}
