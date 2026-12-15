package crucible.lens.ui.projects

import crucible.lens.data.api.failureReason

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import crucible.lens.data.api.ApiClient
import crucible.lens.data.api.ApiResult
import crucible.lens.data.model.JoinRequest
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.data.sync.DataSyncManager
import crucible.lens.data.sync.ProjectSyncTarget
import crucible.lens.platform.PlatformContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class ProjectJoinRequestState {
    object Idle : ProjectJoinRequestState()
    object Loading : ProjectJoinRequestState()
    data class Ready(val request: JoinRequest?, val refreshError: String? = null) : ProjectJoinRequestState()
    data class Error(val message: String) : ProjectJoinRequestState()
}

sealed class JoinRequestSubmissionState {
    object Idle : JoinRequestSubmissionState()
    object Submitting : JoinRequestSubmissionState()
    object Submitted : JoinRequestSubmissionState()
    data class Error(val message: String) : JoinRequestSubmissionState()
}

class ProjectDetailViewModel(
    private val repository: CrucibleRepository,
    private val dataSyncManager: DataSyncManager,
    private val apiClient: ApiClient
) : ViewModel() {

    private val _joinRequestState = MutableStateFlow<ProjectJoinRequestState>(ProjectJoinRequestState.Idle)
    val joinRequestState: StateFlow<ProjectJoinRequestState> = _joinRequestState.asStateFlow()

    private val _joinRequestSubmissionState = MutableStateFlow<JoinRequestSubmissionState>(JoinRequestSubmissionState.Idle)
    val joinRequestSubmissionState: StateFlow<JoinRequestSubmissionState> = _joinRequestSubmissionState.asStateFlow()

    private var joinRequestJob: Job? = null

    suspend fun restoreOffline(target: ProjectSyncTarget, context: PlatformContext, accountId: String) {
        if (!repository.hasPersistedProjectData(target.projectMfid)) {
            dataSyncManager.restoreProject(context, accountId, target.projectMfid)
        }
    }

    fun loadJoinRequestStatus(projectId: String, forceRefresh: Boolean = false) {
        joinRequestJob?.cancel()
        joinRequestJob = viewModelScope.launch {
            val cached = repository.getCachedMyJoinRequests()
            if (!forceRefresh && cached != null) {
                _joinRequestState.value = ProjectJoinRequestState.Ready(
                    cached.find { it.belongsToProject(projectId) && it.status == "pending" }
                )
                return@launch
            }
            val previous = _joinRequestState.value as? ProjectJoinRequestState.Ready
            if (previous == null) _joinRequestState.value = ProjectJoinRequestState.Loading
            try {
                when (val result = repository.fetchMyJoinRequests(forceRefresh = forceRefresh)) {
                    is ApiResult.Success -> _joinRequestState.value = ProjectJoinRequestState.Ready(
                        result.data.find { it.belongsToProject(projectId) && it.status == "pending" }
                    )
                    is ApiResult.Error -> _joinRequestState.value = if (previous != null) {
                        previous.copy(refreshError = "Could not refresh request status. ${failureReason(result.code)}")
                    } else {
                        ProjectJoinRequestState.Error("Could not check request status. ${failureReason(result.code)}")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _joinRequestState.value = if (previous != null) {
                    previous.copy(refreshError = "Connection error. Request status may be out of date")
                } else {
                    ProjectJoinRequestState.Error("Connection error. Check your network and try again")
                }
            }
        }
    }

    fun clearJoinRequestStatus() {
        joinRequestJob?.cancel()
        _joinRequestState.value = ProjectJoinRequestState.Idle
    }

    fun submitJoinRequest(projectId: String, reason: String) {
        if (_joinRequestSubmissionState.value is JoinRequestSubmissionState.Submitting) return
        _joinRequestSubmissionState.value = JoinRequestSubmissionState.Submitting
        val writeEpoch = repository.captureCacheEpoch()
        viewModelScope.launch {
            try {
                when (val result = apiClient.service.requestToJoinProject(
                    projectId = projectId,
                    reason = reason.trim().ifBlank { null }
                )) {
                    is ApiResult.Success -> {
                        repository.updateCachedMyJoinRequest(result.data, writeEpoch)
                        _joinRequestState.value = ProjectJoinRequestState.Ready(result.data)
                        _joinRequestSubmissionState.value = JoinRequestSubmissionState.Submitted
                    }
                    is ApiResult.Error -> _joinRequestSubmissionState.value = JoinRequestSubmissionState.Error(
                        if (result.code == 409) {
                            "You already have a pending request, or are already a member"
                        } else {
                            "Could not submit join request. ${failureReason(result.code)}"
                        }
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _joinRequestSubmissionState.value = JoinRequestSubmissionState.Error(
                    "Connection error. Check your network and try again"
                )
            }
        }
    }

    fun clearJoinRequestSubmission() {
        if (_joinRequestSubmissionState.value is JoinRequestSubmissionState.Submitting) return
        _joinRequestSubmissionState.value = JoinRequestSubmissionState.Idle
    }
}
