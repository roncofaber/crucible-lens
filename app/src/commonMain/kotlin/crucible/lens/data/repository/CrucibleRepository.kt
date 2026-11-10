package crucible.lens.data.repository

import crucible.lens.data.api.ApiClient
import crucible.lens.data.api.ApiResult
import crucible.lens.data.api.DatasetCollectionQuery
import crucible.lens.data.api.DatasetSiblingQuery
import crucible.lens.data.api.PageDirection
import crucible.lens.data.api.ResourceCollectionQuery
import crucible.lens.data.api.SampleCollectionQuery
import crucible.lens.data.api.SampleSiblingQuery
import crucible.lens.data.cache.CachedProjectContent
import crucible.lens.data.cache.CacheEpoch
import crucible.lens.data.cache.ObservableCache
import crucible.lens.data.cache.ProjectCacheOwner
import crucible.lens.data.model.AccessGrant
import crucible.lens.data.model.AccessPrincipalKind
import crucible.lens.data.model.AccessPrincipalType
import crucible.lens.data.model.AccountPreferencesEnvelope
import crucible.lens.data.model.AssociatedFile
import crucible.lens.data.model.CrucibleResource
import crucible.lens.data.model.Dataset
import crucible.lens.data.model.DatasetFacetField
import crucible.lens.data.model.DeletionRequestRead
import crucible.lens.data.model.DeletionRequestScope
import crucible.lens.data.model.DeletionReviewDecision
import crucible.lens.data.model.FacetBucket
import crucible.lens.data.model.GraphDirection
import crucible.lens.data.model.Instrument
import crucible.lens.data.model.InstrumentAffiliation
import crucible.lens.data.model.InstrumentCreateRequest
import crucible.lens.data.model.InstrumentStatus
import crucible.lens.data.model.JoinRequest
import crucible.lens.data.model.Project
import crucible.lens.data.model.RecentResourceRead
import crucible.lens.data.model.ResourceGrantRole
import crucible.lens.data.model.ResourceGraphResponse
import crucible.lens.data.model.Sample
import crucible.lens.data.model.Thumbnail
import crucible.lens.data.model.User
import crucible.lens.data.model.creationTimeOrEmpty
import crucible.lens.data.model.resolvedInstrumentId
import crucible.lens.data.model.resolvedInstrumentName
import crucible.lens.data.model.resolvedInstrumentReference
import crucible.lens.data.model.resolvedProjectId
import crucible.lens.data.preferences.AppPreferences
import crucible.lens.data.preferences.buildArchivedProjectsPatch
import crucible.lens.data.preferences.buildLensInstrumentsPatch
import crucible.lens.data.preferences.buildPinnedProjectsPatch
import crucible.lens.data.preferences.buildRecordRecentResourcesPatch
import crucible.lens.data.preferences.parseSyncedAccountPreferences
import crucible.lens.data.preferences.toHistoryItem
import crucible.lens.data.sync.SingleFlight
import crucible.lens.data.util.SortState
import crucible.lens.data.util.accessGrantComparator
import crucible.lens.data.util.accessGrantMutationTarget
import crucible.lens.data.util.applySortState
import crucible.lens.data.util.isMfidReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

sealed class ResourceResult {
    data class Success(val resource: CrucibleResource) : ResourceResult()
    data class Error(val message: String) : ResourceResult()
    object Loading : ResourceResult()
}

data class InstrumentListKey(
    val status: InstrumentStatus? = InstrumentStatus.Active,
    val affiliation: InstrumentAffiliation? = null
)

data class InstrumentDatasetPage(
    val datasets: List<Dataset>,
    val nextCursor: String?
)

internal const val INSTRUMENT_DATASET_PAGE_SIZE = 100

internal fun mergeInstrumentDatasetPage(
    current: InstrumentDatasetPage?,
    incoming: List<Dataset>,
    nextCursor: String?,
    append: Boolean
): InstrumentDatasetPage {
    val datasets = if (append) current?.datasets.orEmpty() + incoming else incoming
    return InstrumentDatasetPage(
        datasets = datasets.distinctBy { it.uniqueId },
        nextCursor = nextCursor
    )
}

private fun httpError(code: Int): ResourceResult.Error = when (code) {
    401, 403 -> ResourceResult.Error("Access denied (HTTP $code) - check your API key")
    404      -> ResourceResult.Error("Resource not found")
    in 500..599 -> ResourceResult.Error("Server error (HTTP $code) - try again later")
    else        -> ResourceResult.Error("Request failed (HTTP $code)")
}

/**
 * Single point of contact between ViewModels and the network/cache layers.
 * Every ViewModel that fetches Crucible data goes through here — see
 * dev/architecture.md's "Leaf-composable exception" for the three leaf-composable
 * exceptions that call [ApiClient] directly instead.
 */
class CrucibleRepository(
    private val apiClient: ApiClient
) {
    private val api get() = apiClient.service
    private val cacheEpoch = CacheEpoch()
    private val activeCacheScope = MutableStateFlow<RepositoryCacheScope?>(null)

    private val projectFetchMutexes = mutableMapOf<String, Mutex>()
    private val projectFetchMutexesGuard = Mutex()
    private val preferencesSyncMutex = Mutex()

    fun activateCacheScope(accountId: String?) {
        val scope = RepositoryCacheScope(accountId, apiClient.getBaseUrl(), apiClient.getAuthenticationId())
        if (activeCacheScope.value == scope) return
        activeCacheScope.value = scope
        invalidateAll()
    }

    internal fun captureCacheEpoch(): Long = cacheEpoch.capture()

    internal fun isCacheEpochCurrent(epoch: Long): Boolean = cacheEpoch.isCurrent(epoch)

    internal fun projectCacheOwner(accountId: String): ProjectCacheOwner =
        ProjectCacheOwner(accountId, apiClient.getBaseUrl())

    private suspend fun projectFetchMutex(projectId: String): Mutex =
        projectFetchMutexesGuard.withLock { projectFetchMutexes.getOrPut(projectId) { Mutex() } }

    private val resourceObservableCache = ObservableCache<String, CrucibleResource>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 50
    )

    private val resourceAccessObservableCache = ObservableCache<String, List<AccessGrant>>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 30
    )

    private val resourceGraphObservableCache = ObservableCache<String, ResourceGraphResponse>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 30
    )

    /**
     * Fetches any resource by UUID using the unified /resources/{uuid} endpoint.
     * Single call — no type lookup needed, links and metadata included.
     *
     * [forceRefresh] skips the cache short-circuit and always hits the network, but — unlike
     * calling [invalidateResource] first — never evicts the existing cache entry beforehand.
     * Every [observeResource] collector keeps rendering the old value until [put] overwrites
     * it with the fresh result, so a pull-to-refresh never has a window where the resource is
     * momentarily absent (which previously collapsed every links/metadata-gated card and then
     * popped them back in once the new fetch landed).
     */
    suspend fun fetchResourceByUuid(uuid: String, forceRefresh: Boolean = false): ResourceResult = withContext(Dispatchers.Default) {
        val epoch = cacheEpoch.capture()
        val service = api
        try {
            val cached = resourceObservableCache.get(uuid)
            // Check if we have a fully-loaded cached version (with links)
            if (!forceRefresh && cached != null && hasLinks(cached)) {
                return@withContext ResourceResult.Success(cached)
            }

            when (val result = service.getResource(uuid)) {
                is ApiResult.Success -> {
                    val resource = result.data
                    if (cacheEpoch.isCurrent(epoch)) resourceObservableCache.put(uuid, resource)
                    ResourceResult.Success(resource)
                }
                is ApiResult.Error -> httpError(result.code)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ResourceResult.Error("Network error: ${e.message ?: "check your connection"}")
        }
    }

    fun observeResource(uuid: String): Flow<CrucibleResource?> = combine(
        resourceObservableCache.observe(uuid),
        persistedProjectData
    ) { detail, persisted -> detail ?: persisted.findResource(uuid) }

    fun getCachedResource(uuid: String): CrucibleResource? =
        resourceObservableCache.peek(uuid) ?: persistedProjectData.value.findResource(uuid)

    fun cacheResource(uuid: String, resource: CrucibleResource, epoch: Long = cacheEpoch.capture()) {
        if (!cacheEpoch.isCurrent(epoch)) return
        resourceObservableCache.put(uuid, preserveResourceDetailFields(resourceObservableCache.peek(uuid), resource))
    }

    /** Evicts a single resource, forcing the next fetch to hit the network. */
    fun invalidateResource(uuid: String) {
        resourceObservableCache.invalidate(uuid)
        resourceGraphObservableCache.invalidate(uuid)
    }

    suspend fun fetchResourceGraph(
        resourceMfid: String,
        depth: Int = 2,
        direction: GraphDirection = GraphDirection.Both,
        forceRefresh: Boolean = false
    ): ApiResult<ResourceGraphResponse> {
        val epoch = cacheEpoch.capture()
        if (!forceRefresh && depth == 2 && direction == GraphDirection.Both) {
            resourceGraphObservableCache.get(resourceMfid)?.let { return ApiResult.Success(it) }
        }
        return api.getResourceGraph(resourceMfid = resourceMfid, depth = depth, direction = direction).also { result ->
            if (result is ApiResult.Success && depth == 2 && direction == GraphDirection.Both && cacheEpoch.isCurrent(epoch)) {
                resourceGraphObservableCache.put(resourceMfid, result.data)
            }
        }
    }

    fun observeResourceGraph(resourceMfid: String): Flow<ResourceGraphResponse?> =
        resourceGraphObservableCache.observe(resourceMfid)

    fun getCachedResourceGraph(resourceMfid: String): ResourceGraphResponse? =
        resourceGraphObservableCache.get(resourceMfid)

    fun invalidateResourceGraph(resourceMfid: String) =
        resourceGraphObservableCache.invalidate(resourceMfid)

    suspend fun fetchResourceAccess(resourceMfid: String, forceRefresh: Boolean = false): ApiResult<List<AccessGrant>> {
        val epoch = cacheEpoch.capture()
        if (!forceRefresh) {
            resourceAccessObservableCache.get(resourceMfid)?.let { return ApiResult.Success(it) }
        }
        return api.getResourceAccess(resourceMfid).also { result ->
            if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) {
                resourceAccessObservableCache.put(resourceMfid, result.data)
            }
        }
    }

    fun getCachedResourceAccess(resourceMfid: String): List<AccessGrant>? =
        resourceAccessObservableCache.get(resourceMfid)

    suspend fun setResourceAccess(
        resourceMfid: String,
        kind: AccessPrincipalKind,
        principal: String,
        permission: ResourceGrantRole
    ): ApiResult<AccessGrant> {
        val epoch = cacheEpoch.capture()
        return api.setResourceAccess(resourceMfid, kind, principal, permission).also { result ->
            if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) {
                val current = resourceAccessObservableCache.peek(resourceMfid).orEmpty()
                resourceAccessObservableCache.put(
                    resourceMfid,
                    (current.filterNot { it.principalId == result.data.principalId } + result.data)
                        .sortedWith(accessGrantComparator)
                )
                instrumentObservableCache.peek(resourceMfid)?.let { inst ->
                    val currentMembers = inst.members.orEmpty()
                    instrumentObservableCache.put(
                        resourceMfid,
                        inst.copy(
                            members = (currentMembers.filterNot { it.principalId == result.data.principalId } + result.data)
                                .sortedWith(accessGrantComparator)
                        )
                    )
                    instrumentsObservableCache.invalidateAll()
                }
            }
        }
    }

    suspend fun revokeResourceAccess(resourceMfid: String, grant: AccessGrant): ApiResult<Boolean> {
        val target = accessGrantMutationTarget(grant)
            ?: return ApiResult.Error(422, "This grant cannot be revoked through the client")
        val epoch = cacheEpoch.capture()
        return api.revokeResourceAccess(resourceMfid, target.kind, target.principal).also { result ->
            if (result is ApiResult.Success && result.data && cacheEpoch.isCurrent(epoch)) {
                val current = resourceAccessObservableCache.peek(resourceMfid).orEmpty()
                resourceAccessObservableCache.put(resourceMfid, current.filterNot { it.principalId == grant.principalId })
                instrumentObservableCache.peek(resourceMfid)?.let { inst ->
                    val currentMembers = inst.members.orEmpty()
                    instrumentObservableCache.put(
                        resourceMfid,
                        inst.copy(members = currentMembers.filterNot { it.principalId == grant.principalId })
                    )
                    instrumentsObservableCache.invalidateAll()
                }
            }
        }
    }

    suspend fun setResourcePublic(resourceMfid: String, isPublic: Boolean): ApiResult<AccessGrant?> {
        val epoch = cacheEpoch.capture()
        return if (isPublic) {
            when (val result = api.publishResource(resourceMfid)) {
                is ApiResult.Success -> {
                    if (cacheEpoch.isCurrent(epoch)) {
                        val current = resourceAccessObservableCache.peek(resourceMfid).orEmpty()
                        resourceAccessObservableCache.put(
                            resourceMfid,
                            (current.filterNot { it.principalType == AccessPrincipalType.Public } + result.data)
                                .sortedWith(accessGrantComparator)
                        )
                        updateCachedResourceVisibility(resourceMfid, true)
                    }
                    ApiResult.Success(result.data)
                }
                is ApiResult.Error -> result
            }
        } else {
            when (val result = api.unpublishResource(resourceMfid)) {
                is ApiResult.Success -> {
                    if (cacheEpoch.isCurrent(epoch)) {
                        val current = resourceAccessObservableCache.peek(resourceMfid).orEmpty()
                        resourceAccessObservableCache.put(resourceMfid, current.filterNot { it.principalType == AccessPrincipalType.Public })
                        updateCachedResourceVisibility(resourceMfid, false)
                    }
                    ApiResult.Success(null)
                }
                is ApiResult.Error -> result
            }
        }
    }

    private fun updateCachedResourceVisibility(resourceMfid: String, isPublic: Boolean) {
        val updated = when (val resource = resourceObservableCache.peek(resourceMfid)) {
            is Sample -> resource.copy(isPublic = isPublic)
            is Dataset -> resource.copy(isPublic = isPublic)
            null -> null
        }
        if (updated != null) resourceObservableCache.put(resourceMfid, updated)
    }

    /** Age of the cached entry in milliseconds, or null if absent/expired. */
    fun resourceAgeMillis(uuid: String): Long? = resourceObservableCache.ageMillis(uuid)

    // uuid -> "sample"/"dataset", so screens that only have a UUID (e.g. History) can avoid a
    // type-check API call. Populated by fetchProjectData's list fetches.
    private val resourceTypeObservableCache = ObservableCache<String, String>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 50
    )

    fun cacheResourceType(uuid: String, type: String) = resourceTypeObservableCache.put(uuid, type)

    fun getCachedResourceType(uuid: String): String? = resourceTypeObservableCache.get(uuid)

    /** Returns true if the resource was loaded with links (i.e. from a detail fetch, not a list fetch). */
    private fun hasLinks(resource: CrucibleResource): Boolean = when (resource) {
        is Sample -> resource.links != null
        is Dataset -> resource.links != null
    }

    private val thumbnailObservableCache = ObservableCache<String, List<Thumbnail>>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 20
    )

    suspend fun fetchThumbnails(datasetUuid: String, forceRefresh: Boolean = false): List<Thumbnail> = withContext(Dispatchers.Default) {
        val epoch = cacheEpoch.capture()
        val service = api
        if (!forceRefresh) {
            thumbnailObservableCache.get(datasetUuid)?.let { return@withContext it }
        }
        try {
            when (val result = service.getThumbnails(datasetUuid)) {
                is ApiResult.Success -> result.data.also {
                    if (cacheEpoch.isCurrent(epoch)) thumbnailObservableCache.put(datasetUuid, it)
                }
                is ApiResult.Error -> emptyList()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun observeThumbnails(uuid: String): Flow<List<Thumbnail>?> = thumbnailObservableCache.observe(uuid)

    fun getCachedThumbnails(uuid: String): List<Thumbnail>? = thumbnailObservableCache.get(uuid)

    fun invalidateThumbnails(uuid: String) = thumbnailObservableCache.invalidate(uuid)

    private val projectsObservableCache = ObservableCache<Unit, List<Project>>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 1
    )
    private val projectsFetchFlight = SingleFlight<Long, ApiResult<List<Project>>>()
    private val projectObservableCache = ObservableCache<String, Project>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 50
    )
    private val persistedProjects = MutableStateFlow<List<Project>>(emptyList())
    private val instrumentsObservableCache = ObservableCache<InstrumentListKey, List<Instrument>>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 12
    )
    private val instrumentObservableCache = ObservableCache<String, Instrument>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 30
    )
    private val instrumentsFetchFlight = SingleFlight<Pair<Long, InstrumentListKey>, ApiResult<List<Instrument>>>()
    private val allInstrumentListKeys: List<InstrumentListKey> = buildList {
        val statuses = listOf<InstrumentStatus?>(null) + InstrumentStatus.entries
        val affiliations = listOf<InstrumentAffiliation?>(null) + InstrumentAffiliation.entries
        for (status in statuses) {
            for (affiliation in affiliations) {
                add(InstrumentListKey(status, affiliation))
            }
        }
    }

    /** Cache-first project list fetch. Caches on success. */
    suspend fun fetchProjects(forceRefresh: Boolean = false): ApiResult<List<Project>> {
        val epoch = cacheEpoch.capture()
        val service = api
        if (!forceRefresh) {
            projectsObservableCache.get(Unit)?.let { return ApiResult.Success(it) }
        }
        return projectsFetchFlight.run(epoch) {
            service.getProjects().also { result ->
                if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) seedProjects(result.data)
            }
        }
    }

    fun observeProjects(): Flow<List<Project>?> = combine(
        projectsObservableCache.observe(Unit),
        persistedProjects
    ) { live, persisted -> live ?: persisted.takeIf { it.isNotEmpty() } }

    fun getCachedProjects(): List<Project>? =
        projectsObservableCache.peek(Unit) ?: persistedProjects.value.takeIf { it.isNotEmpty() }

    fun observeLiveProjects(): Flow<List<Project>?> = projectsObservableCache.observe(Unit)

    fun getCachedLiveProjects(): List<Project>? = projectsObservableCache.peek(Unit)

    fun seedProjects(projects: List<Project>) {
        projectsObservableCache.put(Unit, projects)
    }

    fun seedPersistedProjects(projects: List<Project>) {
        persistedProjects.value = projects
    }

    internal fun seedPersistedProjects(projects: List<Project>, epoch: Long) {
        if (cacheEpoch.isCurrent(epoch)) seedPersistedProjects(projects)
    }

    fun invalidateProjects() = projectsObservableCache.invalidate(Unit)

    /** Age of the cached project list, in minutes — null if absent or expired. */
    fun projectsAgeMinutes(): Long? = projectsObservableCache.ageMillis(Unit)?.let { it / 60000 }

    /**
     * Fetches a single project by ID. Used both for a member project's detail screen (usually
     * already warm from [fetchProjects]) and for a non-member project found via discover-search
     * (never in the list cache, since the list endpoint only returns the caller's projects).
     *
     * [forceRefresh] behaves like [fetchResourceByUuid]'s — always hits the network but never
     * evicts the existing entry first, so observers keep the old value until the new one lands.
     */
    suspend fun fetchProject(projectReference: String, forceRefresh: Boolean = false): ApiResult<Project> {
        val epoch = cacheEpoch.capture()
        val service = api
        if (!forceRefresh && isMfidReference(projectReference)) {
            projectObservableCache.get(projectReference)?.let { return ApiResult.Success(it) }
        }
        return service.getProject(projectReference).also { result ->
            if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) {
                projectObservableCache.put(result.data.uniqueId, result.data)
            }
        }
    }

    fun observeProject(projectMfid: String): Flow<Project?> = combine(
        projectObservableCache.observe(projectMfid),
        projectsObservableCache.observe(Unit),
        persistedProjects
    ) { detail, liveProjects, persisted ->
        detail
            ?: liveProjects?.find { it.uniqueId == projectMfid }
            ?: persisted.find { it.uniqueId == projectMfid }
    }

    fun getCachedProject(projectMfid: String): Project? =
        projectObservableCache.peek(projectMfid)
            ?: projectsObservableCache.peek(Unit)?.find { it.uniqueId == projectMfid }
            ?: persistedProjects.value.find { it.uniqueId == projectMfid }

    fun invalidateProject(projectId: String) = projectObservableCache.invalidate(projectId)

    // Per-project member list — fetched alongside the project itself (see ProjectDetailScreen's
    // load effect) so both the collapsing header's member count and owner-groupby name resolution
    // (rememberOwnerNames) share one cached fetch instead of hitting GET /projects/{id}/users twice.
    private val projectMembersObservableCache = ObservableCache<String, List<User>>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 50
    )

    private fun canonicalProjectMemberKey(projectReference: String): String {
        if (isMfidReference(projectReference)) return projectReference
        return getCachedProjects()?.firstOrNull { it.projectId == projectReference }?.uniqueId
            ?: persistedProjectContent(projectReference)?.projectMfid
            ?: projectReference
    }

    suspend fun fetchProjectMembers(projectId: String, forceRefresh: Boolean = false): ApiResult<List<User>> {
        val epoch = cacheEpoch.capture()
        val key = canonicalProjectMemberKey(projectId)
        val service = api
        if (!forceRefresh) {
            (projectMembersObservableCache.get(key) ?: projectMembersObservableCache.get(projectId))
                ?.let { return ApiResult.Success(it) }
        }
        return service.getProjectUsers(key).also { result ->
            if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) {
                projectMembersObservableCache.put(key, result.data)
                if (key != projectId) projectMembersObservableCache.put(projectId, result.data)
            }
        }
    }

    fun observeProjectMembers(projectId: String): Flow<List<User>?> =
        projectMembersObservableCache.observe(canonicalProjectMemberKey(projectId))

    fun getCachedProjectMembers(projectId: String): List<User>? =
        projectMembersObservableCache.get(canonicalProjectMemberKey(projectId))
            ?: projectMembersObservableCache.get(projectId)

    fun invalidateProjectMembers(projectId: String) {
        val key = canonicalProjectMemberKey(projectId)
        projectMembersObservableCache.invalidate(key)
        projectMembersObservableCache.invalidate(projectId)
        getCachedProject(key)?.projectId?.let { projectMembersObservableCache.invalidate(it) }
    }

    private val myJoinRequestsObservableCache = ObservableCache<Unit, List<JoinRequest>>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 1
    )

    suspend fun fetchMyJoinRequests(forceRefresh: Boolean = false): ApiResult<List<JoinRequest>> {
        val epoch = cacheEpoch.capture()
        val service = api
        if (!forceRefresh) {
            myJoinRequestsObservableCache.get(Unit)?.let { return ApiResult.Success(it) }
        }
        return service.getMyJoinRequests().also { result ->
            if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) myJoinRequestsObservableCache.put(Unit, result.data)
        }
    }

    fun observeMyJoinRequests(): Flow<List<JoinRequest>?> = myJoinRequestsObservableCache.observe(Unit)

    fun getCachedMyJoinRequests(): List<JoinRequest>? = myJoinRequestsObservableCache.get(Unit)

    internal fun cacheMyJoinRequests(requests: List<JoinRequest>) = myJoinRequestsObservableCache.put(Unit, requests)

    fun updateCachedMyJoinRequest(request: JoinRequest, epoch: Long = cacheEpoch.capture()) {
        if (!cacheEpoch.isCurrent(epoch)) return
        val cached = myJoinRequestsObservableCache.get(Unit) ?: return
        myJoinRequestsObservableCache.put(Unit, cached.filterNot { it.id == request.id } + request)
    }

    fun invalidateMyJoinRequests() = myJoinRequestsObservableCache.invalidate(Unit)

    private val pendingJoinRequestCountObservableCache = ObservableCache<String, Int>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 50
    )

    /**
     * Fetches pending join-request counts for every project in [ledProjectIds] in a single
     * request. Projects with zero pending requests are written as 0 (not left absent), so a
     * resolved request clears its badge on the next sync instead of staying stuck.
     */
    suspend fun fetchPendingJoinRequestCounts(ledProjectIds: Collection<String>): ApiResult<Map<String, Int>> {
        val epoch = cacheEpoch.capture()
        val service = api
        return when (val result = service.getJoinRequests(status = "pending")) {
            is ApiResult.Success -> {
                val counts = ledProjectIds.associateWith { projectId ->
                    result.data.count { it.belongsToProject(projectId) }
                }
                if (cacheEpoch.isCurrent(epoch)) {
                    ledProjectIds.forEach { projectId ->
                        pendingJoinRequestCountObservableCache.put(projectId, counts[projectId] ?: 0)
                    }
                }
                ApiResult.Success(counts)
            }
            is ApiResult.Error -> result
        }
    }

    fun observePendingJoinRequestCount(projectId: String): Flow<Int?> = pendingJoinRequestCountObservableCache.observe(projectId)

    fun getCachedPendingJoinRequestCount(projectId: String): Int? = pendingJoinRequestCountObservableCache.get(projectId)

    fun setPendingJoinRequestCount(projectId: String, count: Int, epoch: Long = cacheEpoch.capture()) {
        if (!cacheEpoch.isCurrent(epoch)) return
        pendingJoinRequestCountObservableCache.put(projectId, count.coerceAtLeast(0))
    }

    fun invalidatePendingJoinRequestCount(projectId: String) = pendingJoinRequestCountObservableCache.invalidate(projectId)

    private val submittedDeletionRequestsObservableCache = ObservableCache<Unit, List<DeletionRequestRead>>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 1
    )

    private val reviewableDeletionRequestsObservableCache = ObservableCache<Unit, List<DeletionRequestRead>>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 1
    )

    suspend fun requestDeletion(
        resourceId: String,
        reason: String? = null
    ): ApiResult<DeletionRequestRead> {
        val epoch = cacheEpoch.capture()
        return api.requestDeletion(resourceId, reason).also { result ->
            if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) {
                updateCachedResourceDeletionRequest(resourceId, result.data)
                submittedDeletionRequestsObservableCache.invalidate(Unit)
                reviewableDeletionRequestsObservableCache.invalidate(Unit)
            }
        }
    }

    suspend fun reviewDeletionRequest(
        requestId: Int,
        status: DeletionReviewDecision,
        reviewerNotes: String? = null
    ): ApiResult<DeletionRequestRead> {
        val epoch = cacheEpoch.capture()
        return api.reviewDeletionRequest(requestId, status, reviewerNotes).also { result ->
            if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) {
                val updated = result.data
                if (status == DeletionReviewDecision.Approved || updated.status == "approved") {
                    invalidateResource(updated.resourceMfid)
                    updated.projectId?.let { projRef ->
                        invalidateProjectData(projRef, epoch)
                        getCachedProjects()?.firstOrNull { it.uniqueId == projRef || it.projectId == projRef }?.let { proj ->
                            invalidateProjectData(proj.uniqueId, epoch)
                            invalidateProjectData(proj.projectId, epoch)
                        }
                    }
                } else {
                    updateCachedResourceDeletionRequest(updated.resourceMfid, updated)
                }
                submittedDeletionRequestsObservableCache.peek(Unit)?.let { list ->
                    submittedDeletionRequestsObservableCache.put(Unit, list.map { if (it.id == updated.id) updated else it })
                }
                reviewableDeletionRequestsObservableCache.peek(Unit)?.let { list ->
                    reviewableDeletionRequestsObservableCache.put(Unit, list.filterNot { it.id == updated.id })
                }
            }
        }
    }

    private fun updateCachedResourceDeletionRequest(resourceMfid: String, deletionRequest: DeletionRequestRead) {
        val updated = when (val resource = resourceObservableCache.peek(resourceMfid)) {
            is Sample -> resource.copy(deletionRequest = deletionRequest)
            is Dataset -> resource.copy(deletionRequest = deletionRequest)
            null -> null
        }
        if (updated != null) resourceObservableCache.put(resourceMfid, updated)
    }

    suspend fun fetchSubmittedDeletionRequests(forceRefresh: Boolean = false): ApiResult<List<DeletionRequestRead>> {
        val epoch = cacheEpoch.capture()
        if (!forceRefresh) {
            submittedDeletionRequestsObservableCache.get(Unit)?.let { return ApiResult.Success(it) }
        }
        return api.getDeletionRequests(scope = DeletionRequestScope.Submitted).also { result ->
            if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) {
                submittedDeletionRequestsObservableCache.put(Unit, result.data)
            }
        }
    }

    fun observeSubmittedDeletionRequests(): Flow<List<DeletionRequestRead>?> =
        submittedDeletionRequestsObservableCache.observe(Unit)

    fun getCachedSubmittedDeletionRequests(): List<DeletionRequestRead>? =
        submittedDeletionRequestsObservableCache.get(Unit)

    suspend fun fetchReviewableDeletionRequests(forceRefresh: Boolean = false): ApiResult<List<DeletionRequestRead>> {
        val epoch = cacheEpoch.capture()
        if (!forceRefresh) {
            reviewableDeletionRequestsObservableCache.get(Unit)?.let { return ApiResult.Success(it) }
        }
        return api.getDeletionRequests(scope = DeletionRequestScope.Reviewable, status = "pending").also { result ->
            if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) {
                reviewableDeletionRequestsObservableCache.put(Unit, result.data)
            }
        }
    }

    fun observeReviewableDeletionRequests(): Flow<List<DeletionRequestRead>?> =
        reviewableDeletionRequestsObservableCache.observe(Unit)

    fun getCachedReviewableDeletionRequests(): List<DeletionRequestRead>? =
        reviewableDeletionRequestsObservableCache.get(Unit)

    fun invalidateDeletionRequests() {
        submittedDeletionRequestsObservableCache.invalidate(Unit)
        reviewableDeletionRequestsObservableCache.invalidate(Unit)
    }

    suspend fun fetchProjectDeletionRequests(projectMfid: String): ApiResult<List<DeletionRequestRead>> =
        api.getDeletionRequests(
            scope = DeletionRequestScope.Reviewable,
            status = "pending",
            projectMfid = projectMfid
        )

    /** Cache-first instrument list fetch. Caches on success. */
    suspend fun fetchInstruments(
        forceRefresh: Boolean = false,
        status: InstrumentStatus? = InstrumentStatus.Active,
        affiliation: InstrumentAffiliation? = null
    ): ApiResult<List<Instrument>> {
        val epoch = cacheEpoch.capture()
        val key = InstrumentListKey(status, affiliation)
        val service = api
        if (!forceRefresh) {
            instrumentsObservableCache.get(key)?.let { return ApiResult.Success(it) }
        }
        return instrumentsFetchFlight.run(epoch to key) {
            service.getInstruments(status = status, affiliation = affiliation).also { result ->
                if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) instrumentsObservableCache.put(key, result.data)
            }
        }
    }

    fun observeInstruments(
        status: InstrumentStatus? = InstrumentStatus.Active,
        affiliation: InstrumentAffiliation? = null
    ): Flow<List<Instrument>?> = instrumentsObservableCache.observe(InstrumentListKey(status, affiliation))

    /** One-shot synchronous read — null if absent or expired. */
    fun getCachedInstruments(
        status: InstrumentStatus? = InstrumentStatus.Active,
        affiliation: InstrumentAffiliation? = null
    ): List<Instrument>? = instrumentsObservableCache.get(InstrumentListKey(status, affiliation))

    suspend fun fetchInstrument(instrumentReference: String, forceRefresh: Boolean = false): ApiResult<Instrument> {
        val epoch = cacheEpoch.capture()
        val service = api
        if (!forceRefresh && isMfidReference(instrumentReference)) {
            instrumentObservableCache.get(instrumentReference)?.takeIf { it.members != null }?.let { return ApiResult.Success(it) }
        }
        return service.getInstrument(instrumentReference, includeMembers = true).also { result ->
            if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) {
                cacheInstrumentDetail(result.data)
            }
        }
    }

    fun observeInstrument(instrumentMfid: String): Flow<Instrument?> = combine(
        instrumentObservableCache.observe(instrumentMfid),
        instrumentsObservableCache.observe(InstrumentListKey(InstrumentStatus.Active, null))
    ) { detail, activeList ->
        detail ?: activeList?.firstOrNull { it.uniqueId == instrumentMfid }
    }

    fun getCachedInstrument(instrumentMfid: String): Instrument? =
        instrumentObservableCache.peek(instrumentMfid)
            ?: allInstrumentListKeys.firstNotNullOfOrNull { key ->
                instrumentsObservableCache.peek(key)?.firstOrNull { it.uniqueId == instrumentMfid }
            }

    fun hasCachedInstrumentDetail(instrumentMfid: String): Boolean =
        instrumentObservableCache.get(instrumentMfid) != null

    fun cacheInstrumentDetail(instrument: Instrument) {
        val existing = instrumentObservableCache.peek(instrument.uniqueId)
        val merged = instrument.copy(
            role = instrument.role ?: existing?.role,
            members = instrument.members ?: existing?.members
        )
        instrumentObservableCache.put(instrument.uniqueId, merged)
    }

    fun invalidateInstruments() = instrumentsObservableCache.invalidateAll()

    fun invalidateInstrument(instrumentMfid: String) = instrumentObservableCache.invalidate(instrumentMfid)

    suspend fun createInstrument(request: InstrumentCreateRequest): ApiResult<Instrument> {
        val epoch = cacheEpoch.capture()
        return api.createInstrument(request).also { result ->
            if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) {
                cacheInstrumentDetail(result.data)
                instrumentsObservableCache.invalidateAll()
            }
        }
    }

    /**
     * Fetches samples and datasets for a project in parallel, using the cache when available.
     * A per-project mutex prevents duplicate concurrent fetches: if two callers request the same
     * project simultaneously, the second waits for the first to finish and then reads from cache.
     * Throws on network failure so callers can handle errors appropriately.
     *
     * [onCountsAvailable] fires as soon as both the sample total and dataset total are known
     * (from the first page of each paginated response), before full data is loaded.
     */
    private val projectSamplesObservableCache = ObservableCache<String, List<Sample>>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 30
    )
    private val projectDatasetsObservableCache = ObservableCache<String, List<Dataset>>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 30
    )
    private val persistedProjectData = MutableStateFlow<Map<String, CachedProjectContent>>(emptyMap())

    private fun persistedProjectContent(projectReference: String): CachedProjectContent? =
        persistedProjectData.value[projectReference]
            ?: persistedProjectData.value.values.firstOrNull { it.projectSlug == projectReference }

    fun seedPersistedProjectData(content: CachedProjectContent) {
        val previousSlug = persistedProjectData.value[content.projectMfid]?.projectSlug
        if (previousSlug != null && previousSlug != content.projectSlug) {
            projectSamplesObservableCache.invalidate(previousSlug)
            projectDatasetsObservableCache.invalidate(previousSlug)
        }
        persistedProjectData.update { it + (content.projectMfid to content) }
        projectSamplesObservableCache.put(content.projectSlug, content.samples)
        projectDatasetsObservableCache.put(content.projectSlug, content.datasets)
        content.samples.forEach {
            cacheResourceType(it.uniqueId, "sample")
        }
        content.datasets.forEach {
            cacheResourceType(it.uniqueId, "dataset")
        }
    }

    internal fun seedPersistedProjectData(content: CachedProjectContent, epoch: Long) {
        if (cacheEpoch.isCurrent(epoch)) seedPersistedProjectData(content)
    }

    fun hasPersistedProjectData(projectMfid: String): Boolean = projectMfid in persistedProjectData.value

    fun removePersistedProjectData(projectMfid: String) {
        val slug = persistedProjectData.value[projectMfid]?.projectSlug
        persistedProjectData.update { it - projectMfid }
        if (slug != null) {
            projectSamplesObservableCache.invalidate(slug)
            projectDatasetsObservableCache.invalidate(slug)
        }
    }

    fun retainPersistedProjectData(projectMfids: Set<String>) {
        val removed = persistedProjectData.value.filterKeys { it !in projectMfids }.values
        persistedProjectData.update { data -> data.filterKeys { it in projectMfids } }
        removed.forEach {
            projectSamplesObservableCache.invalidate(it.projectSlug)
            projectDatasetsObservableCache.invalidate(it.projectSlug)
        }
    }

    suspend fun fetchProjectData(
        projectMfid: String,
        projectSlug: String,
        forceRefresh: Boolean = false,
        onCountsAvailable: (suspend (Int, Int) -> Unit)? = null
    ): Pair<List<Sample>, List<Dataset>> {
        val epoch = cacheEpoch.capture()
        val service = api
        val mutex = projectFetchMutex(projectMfid)
        return mutex.withLock {
            val cachedSamples = if (!forceRefresh) projectSamplesObservableCache.get(projectSlug) else null
            val cachedDatasets = if (!forceRefresh) projectDatasetsObservableCache.get(projectSlug) else null
            if (cachedSamples != null && cachedDatasets != null) {
                onCountsAvailable?.invoke(cachedSamples.size, cachedDatasets.size)
                return@withLock cachedSamples to cachedDatasets
            }
            coroutineScope {
                // Coordinate fire-once callback: fires when both totals are known
                var sampleTotal: Int? = null
                var datasetTotal: Int? = null
                val coordMutex = if (onCountsAvailable != null) Mutex() else null
                var countFired = false

                val sOnTotal: (suspend (Int) -> Unit)? = if (onCountsAvailable != null) { total ->
                    coordMutex!!.withLock {
                        sampleTotal = total
                        val d = datasetTotal
                        if (d != null && !countFired) { countFired = true; onCountsAvailable(total, d) }
                    }
                } else null

                val dOnTotal: (suspend (Int) -> Unit)? = if (onCountsAvailable != null) { total ->
                    coordMutex!!.withLock {
                        datasetTotal = total
                        val s = sampleTotal
                        if (s != null && !countFired) { countFired = true; onCountsAvailable(s, total) }
                    }
                } else null

                val s = async {
                    if (cachedSamples != null) {
                        sOnTotal?.invoke(cachedSamples.size)
                        cachedSamples
                    } else {
                        when (val result = service.getSamplesByProject(projectMfid, onTotalKnown = sOnTotal)) {
                            is ApiResult.Success -> result.data.map { it.copy(projectRelation = null) }
                            // Thrown (not swallowed to emptyList()) so a genuinely empty project
                            // is never confused with a failed fetch — callers already catch and
                            // handle generic exceptions (error card / retry, or best-effort
                            // preload failure counting).
                            is ApiResult.Error -> error("Failed to load samples: ${result.message}")
                        }
                    }
                }
                val d = async {
                    if (cachedDatasets != null) {
                        dOnTotal?.invoke(cachedDatasets.size)
                        cachedDatasets
                    } else {
                        when (val result = service.getDatasetsByProject(projectMfid, onTotalKnown = dOnTotal)) {
                            is ApiResult.Success -> result.data.map { it.copy(projectRelation = null) }
                            is ApiResult.Error -> error("Failed to load datasets: ${result.message}")
                        }
                    }
                }
                val samples = s.await()
                val datasets = d.await()
                if (cacheEpoch.isCurrent(epoch)) {
                    projectSamplesObservableCache.put(projectSlug, samples)
                    projectDatasetsObservableCache.put(projectSlug, datasets)
                    samples.forEach { cacheResourceType(it.uniqueId, "sample") }
                    datasets.forEach { cacheResourceType(it.uniqueId, "dataset") }
                }
                samples to datasets
            }
        }
    }

    fun observeProjectSamples(projectId: String): Flow<List<Sample>?> =
        projectSamplesObservableCache.observe(projectId)

    fun observeProjectDatasets(projectId: String): Flow<List<Dataset>?> =
        projectDatasetsObservableCache.observe(projectId)

    /** One-shot synchronous reads — null if absent or expired. Used for cache-first renders. */
    fun getCachedProjectSamples(projectId: String): List<Sample>? =
        projectSamplesObservableCache.get(projectId) ?: persistedProjectContent(projectId)?.samples

    fun getCachedProjectDatasets(projectId: String): List<Dataset>? =
        projectDatasetsObservableCache.get(projectId) ?: persistedProjectContent(projectId)?.datasets

    /** Age of the cached sample list for [projectId], in minutes — null if absent or expired. */
    fun projectDataAgeMinutes(projectId: String): Long? = persistedProjectContent(projectId)
        ?.let { (kotlin.time.Clock.System.now().toEpochMilliseconds() - it.cachedAt).coerceAtLeast(0L) / 60000 }
        ?: projectSamplesObservableCache.ageMillis(projectId)?.let { it / 60000 }

    fun invalidateProjectData(projectId: String, epoch: Long = cacheEpoch.capture()) {
        if (!cacheEpoch.isCurrent(epoch)) return
        projectSamplesObservableCache.invalidate(projectId)
        projectDatasetsObservableCache.invalidate(projectId)
        persistedProjectData.update { data ->
            data.filterValues { it.projectMfid != projectId && it.projectSlug != projectId }
        }
    }

    private val instrumentDatasetsObservableCache = ObservableCache<String, InstrumentDatasetPage>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 15
    )

    suspend fun fetchInstrumentDatasets(
        instrumentMfid: String,
        cursor: String? = null,
        forceRefresh: Boolean = false
    ): ApiResult<InstrumentDatasetPage> {
        val epoch = cacheEpoch.capture()
        val service = api
        if (cursor == null && !forceRefresh) {
            instrumentDatasetsObservableCache.get(instrumentMfid)?.let { return ApiResult.Success(it) }
        }
        return when (val result = service.getInstrumentDatasetsPage(instrumentMfid, INSTRUMENT_DATASET_PAGE_SIZE, cursor)) {
            is ApiResult.Success -> {
                val page = mergeInstrumentDatasetPage(
                    current = instrumentDatasetsObservableCache.peek(instrumentMfid),
                    incoming = result.data.items,
                    nextCursor = result.data.nextCursor,
                    append = cursor != null
                )
                if (cacheEpoch.isCurrent(epoch)) instrumentDatasetsObservableCache.put(instrumentMfid, page)
                ApiResult.Success(page)
            }
            is ApiResult.Error -> result
        }
    }

    fun observeInstrumentDatasets(instrumentMfid: String): Flow<InstrumentDatasetPage?> =
        instrumentDatasetsObservableCache.observe(instrumentMfid)

    fun getCachedInstrumentDatasets(instrumentMfid: String): InstrumentDatasetPage? =
        instrumentDatasetsObservableCache.get(instrumentMfid)

    fun invalidateInstrumentDatasets(instrumentMfid: String) =
        instrumentDatasetsObservableCache.invalidate(instrumentMfid)

    suspend fun fetchFilteredInstrumentDatasetsPage(
        instrumentMfid: String,
        query: DatasetCollectionQuery,
        cursor: String? = null,
        existing: List<Dataset> = emptyList()
    ): ApiResult<InstrumentDatasetPage> {
        val service = api
        return when (val result = service.getInstrumentDatasetsPage(instrumentMfid, INSTRUMENT_DATASET_PAGE_SIZE, cursor, query)) {
            is ApiResult.Success -> {
                val page = mergeInstrumentDatasetPage(
                    current = InstrumentDatasetPage(existing, null).takeIf { existing.isNotEmpty() },
                    incoming = result.data.items,
                    nextCursor = result.data.nextCursor,
                    append = cursor != null
                )
                ApiResult.Success(page)
            }
            is ApiResult.Error -> result
        }
    }

    suspend fun fetchDatasetFacetValues(
        field: DatasetFacetField,
        query: DatasetCollectionQuery = DatasetCollectionQuery()
    ): ApiResult<List<FacetBucket>> = api.getDatasetFacetValues(field, query)

    /**
     * Resolves the sibling list for [resource] within its project, applying [groupBy]
     * filtering. Cache-first via the project sample/dataset list cache; falls back to a
     * filtered API call scoped to the group when no cached project list is available.
     * Always returns a list containing at least [resource] itself.
     */
    suspend fun fetchSiblings(resource: CrucibleResource, groupBy: String?, sortState: SortState = SortState()): List<CrucibleResource> {
        return when (resource) {
            is Sample -> {
                val projectId = resource.resolvedProjectId ?: return listOf(resource)
                val cached = projectSamplesObservableCache.get(projectId)
                if (cached != null) {
                    cached.filterSiblings(groupBy, resource).ensureContains(resource, sortState)
                } else {
                    val sampleType = if (groupBy == null || groupBy == "TYPE") resource.sampleType else null
                    val ownerId = if (groupBy == "OWNER") resource.ownerOrcid else null
                    if (groupBy == "DATE") {
                        when (val resp = api.getFilteredSamples(SampleCollectionQuery(
                            resource = ResourceCollectionQuery(projectId = projectId)
                        ))) {
                            is ApiResult.Success -> resp.data.filterSiblings(groupBy, resource).ensureContains(resource, sortState)
                            is ApiResult.Error -> listOf(resource)
                        }
                    } else coroutineScope {
                        val ascending = async {
                            api.getSampleSiblingPage(SampleSiblingQuery(
                                anchorMfid = resource.uniqueId,
                                projectId = projectId,
                                direction = PageDirection.Ascending,
                                sampleType = sampleType,
                                ownerId = ownerId
                            ))
                        }
                        val descending = async {
                            api.getSampleSiblingPage(SampleSiblingQuery(
                                anchorMfid = resource.uniqueId,
                                projectId = projectId,
                                direction = PageDirection.Descending,
                                sampleType = sampleType,
                                ownerId = ownerId
                            ))
                        }
                        mergeSiblingPages(ascending.await(), descending.await(), resource, groupBy, sortState)
                    }
                }
            }
            is Dataset -> {
                val projectId = resource.resolvedProjectId ?: return listOf(resource)
                val cached = projectDatasetsObservableCache.get(projectId)
                if (cached != null) {
                    cached.filterSiblings(groupBy, resource).ensureContains(resource, sortState)
                } else {
                    val measurement = if (groupBy == null || groupBy == "MEASUREMENT") resource.measurement else null
                    val instrumentMfid = if (groupBy == "INSTRUMENT") resource.resolvedInstrumentReference?.takeIf(::isMfidReference) else null
                    val instrumentName = if (groupBy == "INSTRUMENT" && resource.resolvedInstrumentReference?.let(::isMfidReference) != true) resource.resolvedInstrumentName else null
                    val dataFormat = if (groupBy == "FORMAT") resource.dataFormat else null
                    val sessionName = if (groupBy == "SESSION") resource.sessionName else null
                    val ownerId = if (groupBy == "OWNER") resource.ownerOrcid else null
                    if (groupBy == "DATE") {
                        when (val resp = api.getFilteredDatasets(DatasetCollectionQuery(
                            resource = ResourceCollectionQuery(projectId = projectId)
                        ))) {
                            is ApiResult.Success -> resp.data.filterSiblings(groupBy, resource).ensureContains(resource, sortState)
                            is ApiResult.Error -> listOf(resource)
                        }
                    } else coroutineScope {
                        val ascending = async {
                            api.getDatasetSiblingPage(DatasetSiblingQuery(
                                anchorMfid = resource.uniqueId,
                                projectId = projectId,
                                direction = PageDirection.Ascending,
                                measurement = measurement,
                                instrumentMfid = instrumentMfid,
                                instrumentName = instrumentName,
                                dataFormat = dataFormat,
                                sessionName = sessionName,
                                ownerId = ownerId
                            ))
                        }
                        val descending = async {
                            api.getDatasetSiblingPage(DatasetSiblingQuery(
                                anchorMfid = resource.uniqueId,
                                projectId = projectId,
                                direction = PageDirection.Descending,
                                measurement = measurement,
                                instrumentMfid = instrumentMfid,
                                instrumentName = instrumentName,
                                dataFormat = dataFormat,
                                sessionName = sessionName,
                                ownerId = ownerId
                            ))
                        }
                        mergeSiblingPages(ascending.await(), descending.await(), resource, groupBy, sortState)
                    }
                }
            }
        }
    }

    private val datasetFilesObservableCache = ObservableCache<String, List<AssociatedFile>>(
        ttlMillis = 10 * 60 * 1000L,
        maxSize = 50
    )

    /** Cache-first associated-files list fetch for a dataset. Caches on success. */
    suspend fun fetchDatasetFiles(datasetUuid: String, forceRefresh: Boolean = false): ApiResult<List<AssociatedFile>> {
        val epoch = cacheEpoch.capture()
        val service = api
        if (!forceRefresh) {
            datasetFilesObservableCache.get(datasetUuid)?.let { return ApiResult.Success(it) }
        }
        return service.getDatasetFiles(datasetUuid).also { result ->
            if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) datasetFilesObservableCache.put(datasetUuid, result.data)
        }
    }

    fun observeDatasetFiles(datasetUuid: String): Flow<List<AssociatedFile>?> = datasetFilesObservableCache.observe(datasetUuid)

    fun getCachedDatasetFiles(datasetUuid: String): List<AssociatedFile>? = datasetFilesObservableCache.get(datasetUuid)

    fun invalidateDatasetFiles(datasetUuid: String) = datasetFilesObservableCache.invalidate(datasetUuid)

    /**
     * Always fetches a fresh signed download URL — never cached. This is only ever called
     * on-demand (user taps share/download), not from a background preload, and reusing a
     * stale-but-not-yet-expired signed URL has no real upside over just asking again.
     */
    suspend fun fetchFileUrl(mfid: String): ApiResult<String> = when (val result = api.getFileDownloadLink(mfid)) {
        is ApiResult.Success -> ApiResult.Success(result.data.url)
        is ApiResult.Error -> result
    }

    suspend fun syncRecentResources(prefs: AppPreferences, limit: Int = 50): ApiResult<List<RecentResourceRead>> {
        if (apiClient.getAuthenticationId().isBlank()) return ApiResult.Success(emptyList())
        val epoch = cacheEpoch.capture()
        return api.getRecentResources(limit).also { result ->
            if (result is ApiResult.Success && cacheEpoch.isCurrent(epoch)) {
                val items = result.data.map { entry ->
                    if (entry.resourceType == "sample" || entry.resourceType == "dataset") {
                        resourceTypeObservableCache.put(entry.resourceMfid, entry.resourceType)
                    }
                    entry.toHistoryItem()
                }
                prefs.mergeHistoryIfCurrent(items) { cacheEpoch.isCurrent(epoch) }
            }
        }
    }

    suspend fun recordRecentResourceVisit(
        prefs: AppPreferences,
        uuid: String,
        name: String,
        resourceType: String? = null,
        projectId: String? = null
    ) {
        if (!prefs.recordRecentResources.first()) return
        val epoch = cacheEpoch.capture()
        if (resourceType == "sample" || resourceType == "dataset") {
            resourceTypeObservableCache.put(uuid, resourceType)
        }
        prefs.addToHistory(uuid = uuid, name = name, resourceType = resourceType, projectId = projectId)
        if (apiClient.getAuthenticationId().isNotBlank() && cacheEpoch.isCurrent(epoch)) {
            api.recordRecentResource(uuid)
        }
    }

    suspend fun deleteRecentResourceItem(prefs: AppPreferences, uuid: String): ApiResult<Boolean> {
        prefs.removeFromHistory(uuid)
        if (apiClient.getAuthenticationId().isBlank()) return ApiResult.Success(true)
        return api.deleteRecentResource(uuid)
    }

    suspend fun clearAllRecentResources(prefs: AppPreferences): ApiResult<Boolean> {
        prefs.clearHistory()
        if (apiClient.getAuthenticationId().isBlank()) return ApiResult.Success(true)
        return api.clearRecentResources()
    }

    suspend fun syncAccountPreferences(prefs: AppPreferences): ApiResult<AccountPreferencesEnvelope> =
        preferencesSyncMutex.withLock {
            if (apiClient.getAuthenticationId().isBlank()) {
                return@withLock ApiResult.Error(401, "Sign in to continue")
            }
            val epoch = cacheEpoch.capture()
            when (val result = api.getAccountPreferences()) {
                is ApiResult.Success -> {
                    if (cacheEpoch.isCurrent(epoch)) {
                        applySyncedEnvelopeToPreferences(prefs, result.data, epoch)
                    }
                    result
                }
                is ApiResult.Error -> result
            }
        }

    suspend fun pushAccountPreferencesPatch(
        prefs: AppPreferences,
        patch: JsonObject
    ): ApiResult<AccountPreferencesEnvelope> = preferencesSyncMutex.withLock {
        if (apiClient.getAuthenticationId().isBlank()) {
            return@withLock ApiResult.Error(401, "Sign in to continue")
        }
        val epoch = cacheEpoch.capture()
        val currentEtag = prefs.preferencesEtag.first()
        when (val firstAttempt = api.patchAccountPreferences(patch = patch, ifMatch = currentEtag)) {
            is ApiResult.Success -> {
                if (cacheEpoch.isCurrent(epoch)) {
                    applySyncedEnvelopeToPreferences(prefs, firstAttempt.data, epoch)
                }
                firstAttempt
            }
            is ApiResult.Error -> {
                if (firstAttempt.code != 412) return@withLock firstAttempt
                when (val latest = api.getAccountPreferences()) {
                    is ApiResult.Success -> {
                        val freshEtag = latest.data.etag ?: "\"${latest.data.preferencesRead.revision}\""
                        if (!cacheEpoch.isCurrent(epoch)) return@withLock firstAttempt
                        val retryAttempt = api.patchAccountPreferences(patch = patch, ifMatch = freshEtag)
                        if (cacheEpoch.isCurrent(epoch)) {
                            when (retryAttempt) {
                                is ApiResult.Success -> applySyncedEnvelopeToPreferences(prefs, retryAttempt.data, epoch)
                                is ApiResult.Error -> applySyncedEnvelopeToPreferences(prefs, latest.data, epoch)
                            }
                        }
                        retryAttempt
                    }
                    is ApiResult.Error -> firstAttempt
                }
            }
        }
    }

    suspend fun syncPinnedProjectsToServer(prefs: AppPreferences): ApiResult<AccountPreferencesEnvelope> {
        val pinned = prefs.pinnedProjects.first()
        return pushAccountPreferencesPatch(prefs, buildPinnedProjectsPatch(pinned))
    }

    suspend fun syncArchivedProjectsToServer(prefs: AppPreferences): ApiResult<AccountPreferencesEnvelope> {
        val archived = prefs.archivedProjects.first()
        return pushAccountPreferencesPatch(prefs, buildArchivedProjectsPatch(archived))
    }

    suspend fun syncRecordRecentResourcesToServer(
        prefs: AppPreferences,
        enabled: Boolean
    ): ApiResult<AccountPreferencesEnvelope> {
        prefs.saveRecordRecentResources(enabled)
        return pushAccountPreferencesPatch(prefs, buildRecordRecentResourcesPatch(enabled))
    }

    suspend fun syncLensInstrumentsToServer(prefs: AppPreferences): ApiResult<AccountPreferencesEnvelope> {
        val pinned = prefs.pinnedInstruments.first()
        val hidden = prefs.hiddenInstruments.first()
        return pushAccountPreferencesPatch(prefs, buildLensInstrumentsPatch(pinned, hidden))
    }

    private suspend fun applySyncedEnvelopeToPreferences(
        prefs: AppPreferences,
        envelope: AccountPreferencesEnvelope,
        epoch: Long
    ) {
        val parsed = parseSyncedAccountPreferences(envelope.preferencesRead.preferences)
        prefs.applySyncedPreferences(parsed, envelope.etag ?: "\"${envelope.preferencesRead.revision}\"") {
            cacheEpoch.isCurrent(epoch)
        }
    }

    data class CacheStats(
        val projectCount: Int,
        val instrumentCount: Int,
        val resourceCount: Int,
        val cachedSampleCount: Int,
        val cachedDatasetCount: Int,
        val datasetFileCount: Int
    )

    /** Snapshot of what's currently cached, for the Cache settings screen. */
    fun getCacheStats(): CacheStats = CacheStats(
        projectCount = getCachedProjects()?.size ?: 0,
        instrumentCount = getCachedInstruments()?.size ?: 0,
        resourceCount = resourceObservableCache.size,
        cachedSampleCount = projectSamplesObservableCache.size,
        cachedDatasetCount = projectDatasetsObservableCache.size,
        datasetFileCount = datasetFilesObservableCache.size
    )

    /** Evicts every cache this repository owns — for logout, API key change, or a manual "clear cache" action. */
    fun invalidateAll() {
        cacheEpoch.advance()
        resourceObservableCache.invalidateAll()
        resourceAccessObservableCache.invalidateAll()
        resourceGraphObservableCache.invalidateAll()
        resourceTypeObservableCache.invalidateAll()
        thumbnailObservableCache.invalidateAll()
        projectsObservableCache.invalidateAll()
        projectObservableCache.invalidateAll()
        persistedProjects.value = emptyList()
        projectMembersObservableCache.invalidateAll()
        myJoinRequestsObservableCache.invalidateAll()
        submittedDeletionRequestsObservableCache.invalidateAll()
        reviewableDeletionRequestsObservableCache.invalidateAll()
        instrumentsObservableCache.invalidateAll()
        instrumentObservableCache.invalidateAll()
        instrumentDatasetsObservableCache.invalidateAll()
        projectSamplesObservableCache.invalidateAll()
        projectDatasetsObservableCache.invalidateAll()
        persistedProjectData.value = emptyMap()
        pendingJoinRequestCountObservableCache.invalidateAll()
        datasetFilesObservableCache.invalidateAll()
    }
}

private fun <T : CrucibleResource> mergeSiblingPages(
    first: ApiResult<List<T>>,
    second: ApiResult<List<T>>,
    resource: T,
    groupBy: String?,
    sortState: SortState
): List<T> {
    val merged = ((first as? ApiResult.Success)?.data.orEmpty() + (second as? ApiResult.Success)?.data.orEmpty())
        .distinctBy { it.uniqueId }
    if (merged.isEmpty()) return listOf(resource)
    @Suppress("UNCHECKED_CAST")
    val filtered = when (resource) {
        is Sample -> (merged as List<Sample>).filterSiblings(groupBy, resource) as List<T>
        is Dataset -> (merged as List<Dataset>).filterSiblings(groupBy, resource) as List<T>
    }
    return filtered.ensureContains(resource, sortState)
}

private data class RepositoryCacheScope(
    val accountId: String?,
    val serverUrl: String,
    val apiKey: String
)

private fun <T : CrucibleResource> List<T>.ensureContains(resource: T, sortState: SortState): List<T> =
    (if (any { it.uniqueId == resource.uniqueId }) this else this + resource)
        .applySortState(sortState, name = { name }, mfid = { uniqueId }, date = { creationTimeOrEmpty() })

private fun Map<String, CachedProjectContent>.findResource(uuid: String): CrucibleResource? {
    values.forEach { content ->
        content.samples.find { it.uniqueId == uuid }?.let { return it }
        content.datasets.find { it.uniqueId == uuid }?.let { return it }
    }
    return null
}

private fun preserveResourceDetailFields(existing: CrucibleResource?, incoming: CrucibleResource): CrucibleResource = when {
    existing is Sample && incoming is Sample -> incoming.copy(
        scientificMetadata = incoming.scientificMetadata ?: existing.scientificMetadata,
        datasets = incoming.datasets ?: existing.datasets,
        links = incoming.links ?: existing.links,
        deletionRequest = incoming.deletionRequest ?: existing.deletionRequest,
        owner = incoming.owner ?: existing.owner?.takeIf {
            incoming.ownerOrcid != null && (incoming.ownerOrcid == existing.ownerOrcid || incoming.ownerOrcid == it.uniqueId)
        },
        project = incoming.project ?: existing.project?.takeIf {
            incoming.projectId != null && (incoming.projectId == existing.projectId || incoming.projectId == it.projectId || incoming.projectId == it.uniqueId)
        }
    )
    existing is Dataset && incoming is Dataset -> incoming.copy(
        scientificMetadata = incoming.scientificMetadata ?: existing.scientificMetadata,
        links = incoming.links ?: existing.links,
        deletionRequest = incoming.deletionRequest ?: existing.deletionRequest,
        owner = incoming.owner ?: existing.owner?.takeIf {
            incoming.ownerOrcid != null && (incoming.ownerOrcid == existing.ownerOrcid || incoming.ownerOrcid == it.uniqueId)
        },
        instrument = incoming.instrument ?: existing.instrument?.takeIf {
            (incoming.instrumentId != null && (incoming.instrumentId == existing.instrumentId || incoming.instrumentId == it.instrumentId || incoming.instrumentId == it.uniqueId)) ||
                (incoming.instrumentId == null && incoming.instrumentName != null && incoming.instrumentName == it.instrumentName)
        },
        project = incoming.project ?: existing.project?.takeIf {
            incoming.projectId != null && (incoming.projectId == existing.projectId || incoming.projectId == it.projectId || incoming.projectId == it.uniqueId)
        }
    )
    else -> incoming
}

private fun List<Sample>.filterSiblings(groupBy: String?, resource: Sample) =
    filter { s -> when (groupBy) {
        "DATE"  -> crucible.lens.data.util.dateGroupKey(s.timestamp) == crucible.lens.data.util.dateGroupKey(resource.timestamp)
        "OWNER" -> s.ownerOrcid == resource.ownerOrcid
        else    -> s.sampleType == resource.sampleType
    } }

private fun List<Dataset>.filterSiblings(groupBy: String?, resource: Dataset) =
    filter { d -> when (groupBy) {
        "INSTRUMENT" -> when {
            d.instrument != null && resource.instrument != null -> d.instrument.uniqueId == resource.instrument.uniqueId
            d.resolvedInstrumentId != null && resource.resolvedInstrumentId != null -> d.resolvedInstrumentId == resource.resolvedInstrumentId
            else -> d.resolvedInstrumentName == resource.resolvedInstrumentName
        }
        "DATE"       -> crucible.lens.data.util.dateGroupKey(d.timestamp) == crucible.lens.data.util.dateGroupKey(resource.timestamp)
        "FORMAT"     -> d.dataFormat == resource.dataFormat
        "SESSION"    -> d.sessionName == resource.sessionName
        "OWNER"      -> d.ownerOrcid == resource.ownerOrcid
        else         -> d.measurement == resource.measurement
    } }
