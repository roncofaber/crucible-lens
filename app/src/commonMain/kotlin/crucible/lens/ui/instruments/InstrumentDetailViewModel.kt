package crucible.lens.ui.instruments

import crucible.lens.data.api.failureReason

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import crucible.lens.data.api.ApiResult
import crucible.lens.data.model.Instrument
import crucible.lens.data.repository.CrucibleRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class InstrumentDetailViewModel(private val repository: CrucibleRepository) : ViewModel() {
    private val _instrument = MutableStateFlow<Instrument?>(null)
    val instrument = _instrument.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private var job: Job? = null

    fun load(instrumentId: String, forceRefresh: Boolean = false) {
        job?.cancel()
        val epoch = repository.captureCacheEpoch()
        job = viewModelScope.launch {
            when (val result = repository.fetchInstrument(instrumentId, forceRefresh)) {
                is ApiResult.Success -> if (repository.isCacheEpochCurrent(epoch)) {
                    _instrument.value = result.data
                    _error.value = null
                }
                is ApiResult.Error -> if (repository.isCacheEpochCurrent(epoch)) {
                    _error.value = instrumentLoadError(result.code)
                }
            }
        }
    }
}

internal fun instrumentLoadError(code: Int): String = when (code) {
    404 -> "Instrument not found"
    401 -> "Sign in again to view this instrument"
    403 -> "You do not have permission to view this instrument"
    in 500..599 -> failureReason(code)
    else -> "Could not load instrument. ${failureReason(code)}"
}
