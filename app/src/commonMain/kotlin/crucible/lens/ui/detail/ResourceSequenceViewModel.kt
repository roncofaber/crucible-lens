package crucible.lens.ui.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import crucible.lens.data.api.*
import crucible.lens.data.model.CrucibleResource
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.data.repository.ResourceSequence
import crucible.lens.data.repository.ResourceSequences
import crucible.lens.data.util.SortState
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

data class ResourceSequenceState(
    val sequence: ResourceSequence? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val focusMfid: String? = null,
    val revision: Int = 0
)

fun anchoredSequence(spec: CollectionSpec, anchor: String, next: ResourcePage, previous: ResourcePage): ResourceSequence {
    require(next.items.firstOrNull()?.uniqueId == anchor && previous.items.firstOrNull()?.uniqueId == anchor)
    return ResourceSequence(spec, ResourcePage(
        (previous.items.drop(1).reversed() + next.items).distinctBy { it.uniqueId }, next.nextCursor, next.total ?: previous.total
    ), previous.nextCursor)
}

fun extendSequence(sequence: ResourceSequence, page: ResourcePage, forward: Boolean): ResourceSequence =
    if (forward) sequence.copy(page = appendResourcePage(sequence.page, page))
    else sequence.copy(page = sequence.page.copy(items = (page.items.reversed() + sequence.page.items).distinctBy { it.uniqueId }), previousCursor = page.nextCursor)

class ResourceSequenceViewModel(
    private val repository: CrucibleRepository,
    private val sequences: ResourceSequences
) : ViewModel() {
    private val _state = MutableStateFlow(ResourceSequenceState())
    val state = _state.asStateFlow()
    private var opened: String? = null
    private var job: Job? = null
    private var retryAction: (() -> Unit)? = null

    init {
        viewModelScope.launch {
            repository.collectionEpoch.drop(1).collect {
                job?.cancel()
                opened = null
                retryAction = null
                _state.value = ResourceSequenceState()
            }
        }
    }

    fun open(resource: CrucibleResource, sessionId: String?, group: String?) {
        if (opened == resource.uniqueId) return
        opened = resource.uniqueId
        val cached = sequences.get(sessionId)?.takeIf { it.page.items.any { row -> row.uniqueId == resource.uniqueId } }
        if (cached != null) _state.value = ResourceSequenceState(cached, focusMfid = resource.uniqueId, revision = _state.value.revision + 1)
        else anchor(defaultSiblingSpec(resource, group), resource)
    }

    fun reorder(sort: SortState, resource: CrucibleResource) {
        anchor((_state.value.sequence?.spec ?: defaultSiblingSpec(resource)).ordered(sort), resource)
    }

    fun regroup(group: String, resource: CrucibleResource) {
        val order = _state.value.sequence?.spec?.sortState ?: SortState(crucible.lens.data.util.SortField.DATE, false)
        anchor(defaultSiblingSpec(resource, group).ordered(order), resource)
    }

    private fun anchor(spec: CollectionSpec, resource: CrucibleResource) {
        job?.cancel()
        retryAction = { anchor(spec, resource) }
        val epoch = repository.captureCacheEpoch()
        _state.value = ResourceSequenceState(ResourceSequence(spec, ResourcePage(listOf(resource))), loading = true,
            focusMfid = resource.uniqueId, revision = _state.value.revision + 1)
        job = viewModelScope.launch {
            val (next, previous) = coroutineScope {
                val n = async { repository.fetchCollectionPage(spec, anchor = resource.uniqueId) }
                val p = async { repository.fetchCollectionPage(spec.copy(direction = spec.direction.opposite()), anchor = resource.uniqueId, includeTotal = false) }
                n.await() to p.await()
            }
            if (!repository.isCacheEpochCurrent(epoch)) return@launch
            val sequence = if (next is ApiResult.Success && previous is ApiResult.Success) {
                runCatching { anchoredSequence(spec, resource.uniqueId, next.data, previous.data) }.getOrNull()
            } else null
            if (sequence != null) {
                _state.value = _state.value.copy(sequence = sequence, loading = false, revision = _state.value.revision + 1)
            } else {
                val transientFailure = listOf(next, previous).filterIsInstance<ApiResult.Error>().any { it.code <= 0 || it.code >= 500 } &&
                    listOf(next, previous).filterIsInstance<ApiResult.Error>().none { it.code in 400..499 }
                val offline = if (transientFailure) repository.offlineCollection(spec)?.let { offlineCollectionPage(it, spec) } else null
                if (offline != null && offline.items.any { it.uniqueId == resource.uniqueId }) {
                    _state.value = _state.value.copy(sequence = ResourceSequence(spec, offline, offline = true), loading = false, revision = _state.value.revision + 1)
                } else _state.value = _state.value.copy(loading = false, error = "Could not load nearby items. Try again.")
            }
        }
    }

    fun loadMore(forward: Boolean, currentMfid: String) {
        val current = _state.value
        val sequence = current.sequence ?: return
        if (current.loading) return
        val cursor = (if (forward) sequence.page.nextCursor else sequence.previousCursor) ?: return
        retryAction = { loadMore(forward, currentMfid) }
        val epoch = repository.captureCacheEpoch()
        _state.value = current.copy(loading = true, error = null)
        val spec = if (forward) sequence.spec else sequence.spec.copy(direction = sequence.spec.direction.opposite())
        job = viewModelScope.launch {
            val result = repository.fetchCollectionPage(spec, cursor)
            if (!repository.isCacheEpochCurrent(epoch)) return@launch
            if (result is ApiResult.Success && result.data.nextCursor != cursor) {
                val extended = extendSequence(sequence, result.data, forward)
                val index = extended.page.items.indexOfFirst { it.uniqueId == currentMfid }
                val target = extended.page.items.getOrNull(index + if (forward) 1 else -1)?.uniqueId ?: currentMfid
                _state.value = current.copy(sequence = extended, focusMfid = target, revision = current.revision + 1)
            } else _state.value = current.copy(error = "Could not load more items. Try again.")
        }
    }

    fun retry() { retryAction?.invoke() }
}

private fun PageDirection.opposite() = if (this == PageDirection.Ascending) PageDirection.Descending else PageDirection.Ascending
