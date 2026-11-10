package crucible.lens.ui.instruments

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import crucible.lens.data.api.ApiResult
import crucible.lens.data.api.normalizeFacetBuckets
import crucible.lens.data.model.Dataset
import crucible.lens.data.model.DatasetFacetField
import crucible.lens.data.model.Instrument
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.data.util.SortField
import crucible.lens.data.util.SortState
import crucible.lens.ui.common.FacetSuggestions
import crucible.lens.ui.common.LoadState
import crucible.lens.ui.common.SearchFilters
import crucible.lens.ui.common.toDatasetCollectionQuery
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private val DEFAULT_INSTRUMENT_SORT = SortState(SortField.DATE, ascending = false)

data class InstrumentDatasetPaginationState(
    val nextCursor: String? = null,
    val isLoadingMore: Boolean = false,
    val loadMoreError: String? = null
) {
    val canLoadMore: Boolean get() = nextCursor != null && !isLoadingMore
}

class InstrumentDetailViewModel(
    private val repository: CrucibleRepository
) : ViewModel() {

    private val _instrument = MutableStateFlow<Instrument?>(null)
    val instrument: StateFlow<Instrument?> = _instrument.asStateFlow()

    private val _datasetsState = MutableStateFlow<LoadState<List<Dataset>>>(LoadState.Loading)
    val datasetsState: StateFlow<LoadState<List<Dataset>>> = _datasetsState.asStateFlow()

    private val _paginationState = MutableStateFlow(InstrumentDatasetPaginationState())
    val paginationState: StateFlow<InstrumentDatasetPaginationState> = _paginationState.asStateFlow()

    private val _filters = MutableStateFlow(SearchFilters())
    val filters: StateFlow<SearchFilters> = _filters.asStateFlow()

    private val _sortState = MutableStateFlow(DEFAULT_INSTRUMENT_SORT)
    val sortState: StateFlow<SortState> = _sortState.asStateFlow()

    private val _facetSuggestions = MutableStateFlow(FacetSuggestions())
    val facetSuggestions: StateFlow<FacetSuggestions> = _facetSuggestions.asStateFlow()

    private val _facetError = MutableStateFlow<String?>(null)
    val facetError: StateFlow<String?> = _facetError.asStateFlow()

    private var currentInstrumentId: String? = null
    private var loadedFilters: SearchFilters = SearchFilters()
    private var loadedSortState: SortState = DEFAULT_INSTRUMENT_SORT
    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null
    private var facetJob: Job? = null
    private var lastFacetFilters: SearchFilters? = null

    fun setFilters(filters: SearchFilters) {
        if (_filters.value == filters) return
        _filters.value = filters
        currentInstrumentId?.let { load(it, forceRefresh = false) }
    }

    fun setSortState(sortState: SortState) {
        if (_sortState.value == sortState) return
        _sortState.value = sortState
        if (_paginationState.value.nextCursor != null || loadedSortState != DEFAULT_INSTRUMENT_SORT) {
            currentInstrumentId?.let { load(it, forceRefresh = false) }
        }
    }

    fun loadFacetSuggestions(
        filters: SearchFilters = _filters.value,
        forceRefresh: Boolean = false
    ) {
        val instrumentMfid = _instrument.value?.uniqueId ?: currentInstrumentId ?: return
        if (!forceRefresh && filters == lastFacetFilters && _facetSuggestions.value != FacetSuggestions() && _facetError.value == null) {
            return
        }
        lastFacetFilters = filters
        facetJob?.cancel()
        _facetError.value = null
        facetJob = viewModelScope.launch {
            try {
                val query = filters.toDatasetCollectionQuery(instrumentMfid = instrumentMfid)
                coroutineScope {
                    val projects = async { repository.fetchDatasetFacetValues(DatasetFacetField.Project, query) }
                    val owners = async { repository.fetchDatasetFacetValues(DatasetFacetField.Owner, query) }
                    val measurements = async { repository.fetchDatasetFacetValues(DatasetFacetField.Measurement, query) }
                    val formats = async { repository.fetchDatasetFacetValues(DatasetFacetField.DataFormat, query) }
                    val sessions = async { repository.fetchDatasetFacetValues(DatasetFacetField.Session, query) }
                    val responses = listOf(projects.await(), owners.await(), measurements.await(), formats.await(), sessions.await())
                    fun buckets(index: Int) = (responses[index] as? ApiResult.Success)?.data.orEmpty()
                    _facetSuggestions.value = FacetSuggestions(
                        projects = normalizeFacetBuckets(buckets(0)),
                        owners = normalizeFacetBuckets(buckets(1)),
                        measurements = normalizeFacetBuckets(buckets(2)),
                        dataFormats = normalizeFacetBuckets(buckets(3)),
                        sessionNames = normalizeFacetBuckets(buckets(4))
                    )
                    _facetError.value = if (responses.any { it is ApiResult.Error }) {
                        "Some suggestions could not be loaded"
                    } else null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _facetError.value = "Could not load suggestions"
            }
        }
    }

    fun load(instrumentId: String, forceRefresh: Boolean = false) {
        val activeFilters = _filters.value
        val activeSort = _sortState.value
        if (instrumentId == currentInstrumentId && !forceRefresh &&
            activeFilters == loadedFilters &&
            activeSort == loadedSortState &&
            _datasetsState.value is LoadState.Success) {
            val cached = repository.getCachedInstrument(instrumentId)
            if (cached != null && cached.members != null) {
                _instrument.value = cached
                return
            }
        }
        val isSameInstrument = instrumentId == currentInstrumentId
        val previous = if (isSameInstrument && activeFilters == loadedFilters && activeSort == loadedSortState) {
            _datasetsState.value as? LoadState.Success
        } else {
            null
        }
        val previousPagination = if (isSameInstrument && activeFilters == loadedFilters && activeSort == loadedSortState) _paginationState.value else null
        if (!isSameInstrument) {
            _filters.value = SearchFilters()
            _sortState.value = DEFAULT_INSTRUMENT_SORT
            loadedSortState = DEFAULT_INSTRUMENT_SORT
            _facetSuggestions.value = FacetSuggestions()
            _facetError.value = null
            lastFacetFilters = null
        }
        val effectiveFilters = _filters.value
        val effectiveSort = _sortState.value
        val customSort = effectiveSort.takeIf { it != DEFAULT_INSTRUMENT_SORT }
        currentInstrumentId = instrumentId
        loadJob?.cancel()
        loadMoreJob?.cancel()
        loadJob = viewModelScope.launch {
            if (forceRefresh) {
                _datasetsState.value = previous?.copy(isRefreshing = true, refreshError = null)
                    ?: LoadState.Loading
            } else {
                _datasetsState.value = LoadState.Loading
                if (!isSameInstrument) _instrument.value = null
            }
            _paginationState.value = InstrumentDatasetPaginationState()
            try {
                val cachedInstrument = if (forceRefresh) null else {
                    repository.getCachedInstrument(instrumentId)?.takeIf { it.members != null }
                }
                val resolvedInstrument = cachedInstrument ?: when (val result = repository.fetchInstrument(instrumentId, forceRefresh)) {
                    is ApiResult.Success -> result.data
                    is ApiResult.Error -> {
                        _datasetsState.value = instrumentDetailFailureState(previous, instrumentLoadError(result.code))
                        if (previous != null && previousPagination != null) _paginationState.value = previousPagination
                        return@launch
                    }
                }
                _instrument.value = resolvedInstrument
                val instrumentMfid = resolvedInstrument.uniqueId
                if (!forceRefresh && !effectiveFilters.isActive && customSort == null) {
                    val cached = repository.getCachedInstrumentDatasets(instrumentMfid)
                    if (cached != null) {
                        loadedFilters = effectiveFilters
                        loadedSortState = effectiveSort
                        _datasetsState.value = LoadState.Success(cached.datasets, fromCache = true)
                        _paginationState.value = InstrumentDatasetPaginationState(nextCursor = cached.nextCursor)
                        return@launch
                    }
                }
                val resp = if (effectiveFilters.isActive || customSort != null) {
                    repository.fetchFilteredInstrumentDatasetsPage(
                        instrumentMfid = instrumentMfid,
                        query = effectiveFilters.toDatasetCollectionQuery(instrumentMfid, sortState = customSort)
                    )
                } else {
                    repository.fetchInstrumentDatasets(instrumentMfid, forceRefresh = forceRefresh)
                }
                when (resp) {
                    is ApiResult.Success -> {
                        loadedFilters = effectiveFilters
                        loadedSortState = effectiveSort
                        _datasetsState.value = LoadState.Success(resp.data.datasets)
                        _paginationState.value = InstrumentDatasetPaginationState(nextCursor = resp.data.nextCursor)
                    }
                    is ApiResult.Error -> {
                        _datasetsState.value = instrumentDetailFailureState(previous, datasetLoadError(resp.code))
                        if (previous != null && previousPagination != null) _paginationState.value = previousPagination
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _datasetsState.value = instrumentDetailFailureState(
                    previous,
                    "Connection error - check your network"
                )
                if (previous != null && previousPagination != null) _paginationState.value = previousPagination
            }
        }
    }

    fun loadMore() {
        val instrumentMfid = _instrument.value?.uniqueId ?: return
        val cursor = _paginationState.value.nextCursor ?: return
        if (_paginationState.value.isLoadingMore) return
        val activeFilters = _filters.value
        val customSort = _sortState.value.takeIf { it != DEFAULT_INSTRUMENT_SORT }
        val existing = (_datasetsState.value as? LoadState.Success)?.data.orEmpty()
        _paginationState.value = _paginationState.value.copy(isLoadingMore = true, loadMoreError = null)
        loadMoreJob = viewModelScope.launch {
            try {
                val result = if (activeFilters.isActive || customSort != null) {
                    repository.fetchFilteredInstrumentDatasetsPage(
                        instrumentMfid = instrumentMfid,
                        query = activeFilters.toDatasetCollectionQuery(instrumentMfid, sortState = customSort),
                        cursor = cursor,
                        existing = existing
                    )
                } else {
                    repository.fetchInstrumentDatasets(instrumentMfid, cursor = cursor)
                }
                when (result) {
                    is ApiResult.Success -> {
                        _datasetsState.value = LoadState.Success(result.data.datasets)
                        _paginationState.value = InstrumentDatasetPaginationState(nextCursor = result.data.nextCursor)
                    }
                    is ApiResult.Error -> {
                        _paginationState.value = _paginationState.value.copy(
                            isLoadingMore = false,
                            loadMoreError = datasetLoadError(result.code)
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _paginationState.value = _paginationState.value.copy(
                    isLoadingMore = false,
                    loadMoreError = "Connection error - check your network"
                )
            }
        }
    }
}

internal fun instrumentLoadError(code: Int): String = when (code) {
    404 -> "Instrument not found"
    401 -> "Sign in again to view this instrument"
    403 -> "You do not have permission to view this instrument"
    in 500..599 -> "Crucible service error ($code)"
    else -> "Could not load instrument ($code)"
}

internal fun datasetLoadError(code: Int): String = when (code) {
    401 -> "Sign in again to refresh datasets"
    403 -> "You do not have permission to view these datasets"
    in 500..599 -> "Crucible service error ($code)"
    else -> "Could not load datasets ($code)"
}

internal fun <T> instrumentDetailFailureState(
    previous: LoadState.Success<T>?,
    message: String
): LoadState<T> = previous?.copy(isRefreshing = false, refreshError = message)
    ?: LoadState.Error(message)
