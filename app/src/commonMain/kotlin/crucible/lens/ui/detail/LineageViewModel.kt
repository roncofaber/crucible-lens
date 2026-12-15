package crucible.lens.ui.detail

import crucible.lens.data.api.failureReason

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import crucible.lens.data.api.ApiResult
import crucible.lens.data.model.ResourceGraphResponse
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.ui.common.LoadState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class LineageViewModel(private val repository: CrucibleRepository) : ViewModel() {
    private val _state = MutableStateFlow<LoadState<ResourceGraphResponse>>(LoadState.Loading)
    val state = _state.asStateFlow()
    private var job: Job? = null

    fun load(mfid: String, depth: Int, refresh: Boolean) {
        job?.cancel()
        val cached = (state.value as? LoadState.Success)?.data?.takeIf { it.rootMfid == mfid && it.depth == depth }
        _state.value = cached?.let { LoadState.Success(it, isRefreshing = true) } ?: LoadState.Loading
        job = viewModelScope.launch {
            _state.value = when (val result = repository.fetchResourceGraph(mfid, depth = depth, forceRefresh = refresh)) {
                is ApiResult.Success -> LoadState.Success(result.data)
                is ApiResult.Error -> {
                    val message = "Could not load lineage. ${failureReason(result.code)}"
                    cached?.let { LoadState.Success(it, refreshError = message) } ?: LoadState.Error(message)
                }
            }
        }
    }
}
