package crucible.lens.data.api

import crucible.lens.data.model.AccountPreferencesEnvelope
import crucible.lens.data.model.AccountResponse
import crucible.lens.data.model.AccessGrant
import crucible.lens.data.model.AccessGrantWrite
import crucible.lens.data.model.AccessPrincipalKind
import crucible.lens.data.model.CrucibleResource
import crucible.lens.data.model.Dataset
import crucible.lens.data.model.DatasetCreateRequest
import crucible.lens.data.model.DatasetFacetField
import crucible.lens.data.model.DatasetInstrumentAssignRequest
import crucible.lens.data.model.DatasetInstrumentAssignment
import crucible.lens.data.model.DatasetUpdateRequest
import crucible.lens.data.model.DeletionRequestRead
import crucible.lens.data.model.DeletionRequestScope
import crucible.lens.data.model.DeletionReviewDecision
import crucible.lens.data.model.FacetBucket
import crucible.lens.data.model.FacetResponse
import crucible.lens.data.model.GraphDirection
import crucible.lens.data.model.Instrument
import crucible.lens.data.model.InstrumentAffiliation
import crucible.lens.data.model.InstrumentCreateRequest
import crucible.lens.data.model.InstrumentStatus
import crucible.lens.data.model.JoinRequest
import crucible.lens.data.model.JoinRequestCreate
import crucible.lens.data.model.JoinRequestReview
import crucible.lens.data.model.PreferencesRead
import crucible.lens.data.model.RecentResourceRead
import crucible.lens.data.model.RecentResourceRecord
import crucible.lens.data.model.RelationshipKind
import crucible.lens.data.model.ResourceGraphResponse
import crucible.lens.data.model.ResourceSearchResult
import crucible.lens.data.model.Project
import crucible.lens.data.model.ProjectScope
import crucible.lens.data.model.Sample
import crucible.lens.data.model.SampleCreateRequest
import crucible.lens.data.model.SampleFacetField
import crucible.lens.data.model.SampleUpdateRequest
import crucible.lens.data.model.MultipartCompleteRequest
import crucible.lens.data.model.MultipartInitiateRequest
import crucible.lens.data.model.MultipartPartRequest
import crucible.lens.data.model.MultipartPartsRequest
import crucible.lens.data.model.MultipartReplaceRequest
import crucible.lens.data.model.MultipartStatus
import crucible.lens.data.model.SignedPartsResponse
import crucible.lens.data.model.AssociatedFile
import crucible.lens.data.model.Thumbnail
import crucible.lens.data.model.ThumbnailCreateRequest
import crucible.lens.data.model.ThumbnailUpdateRequest
import crucible.lens.data.model.ServiceAccountCreateRequest
import crucible.lens.data.model.ServiceAccountCredential
import crucible.lens.data.model.ServiceAccountDetail
import crucible.lens.data.model.ServiceAccountRoleUpdateRequest
import crucible.lens.data.model.ServiceAccountSummary
import crucible.lens.data.model.TransferOwnershipRequest
import crucible.lens.data.model.TransferOwnershipResponse
import crucible.lens.data.model.HealthStatus
import crucible.lens.data.model.PaginatedResponse
import crucible.lens.data.model.PrivilegeMode
import crucible.lens.data.model.User
import crucible.lens.data.model.UserSearchResult
import crucible.lens.data.model.ProfileUpdateRequest
import crucible.lens.data.model.ReassignProjectRequest
import crucible.lens.data.model.ReassignProjectResponse
import crucible.lens.data.util.isMfidReference
import io.ktor.client.HttpClient
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.timeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlin.math.ceil
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.ParametersBuilder
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

class CrucibleApiService(
    private val client: HttpClient,
    private val gcsClient: HttpClient,
    private val baseUrl: String,
    private val apiKey: String,
    @kotlin.concurrent.Volatile
    var privilegeMode: PrivilegeMode = PrivilegeMode.Normal
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun HttpRequestBuilder.authHeaders() {
        if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey")
        header("Crucible-Privilege-Mode", privilegeMode.apiValue)
    }

    private suspend inline fun <reified T> get(endpoint: String): T =
        client.get("$baseUrl$endpoint") {
            authHeaders()
        }.body()

    private suspend inline fun <reified T> post(
        endpoint: String,
        body: Any? = null
    ): T = client.post("$baseUrl$endpoint") {
        authHeaders()
        if (body != null) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
    }.body()

    private suspend inline fun <reified T> patch(
        endpoint: String,
        body: Any? = null
    ): T = client.patch("$baseUrl$endpoint") {
        authHeaders()
        if (body != null) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
    }.body()

    private suspend inline fun <reified T> put(
        endpoint: String,
        body: Any? = null
    ): T = client.put("$baseUrl$endpoint") {
        authHeaders()
        if (body != null) {
            contentType(ContentType.Application.Json)
            setBody(body)
        }
    }.body()

    private suspend fun delete(endpoint: String): Boolean =
        client.delete("$baseUrl$endpoint") {
            authHeaders()
        }.status.value in 200..299

    // ── Read ─────────────────────────────────────────────────────────────────

    suspend fun getAccount(): ApiResult<AccountResponse> = safeCall {
        get("account")
    }

    suspend fun getProfile(): ApiResult<User> = safeCall {
        get("account/profile")
    }

    suspend fun updateProfile(
        firstName: String? = null,
        lastName: String? = null,
        email: String? = null,
        username: String? = null
    ): ApiResult<User> = safeCall {
        patch("account/profile", ProfileUpdateRequest(
            firstName = firstName?.ifBlank { null },
            lastName = lastName?.ifBlank { null },
            email = email?.ifBlank { null },
            username = username?.ifBlank { null }
        ))
    }

    suspend fun getRecentResources(limit: Int = 50): ApiResult<List<RecentResourceRead>> = safeCall {
        client.get("${baseUrl}account/recent-resources") {
            authHeaders()
            url.parameters.append("limit", limit.coerceIn(1, 50).toString())
        }.body()
    }

    suspend fun recordRecentResource(resourceMfid: String): ApiResult<Unit> = safeCall {
        client.post("${baseUrl}account/recent-resources") {
            authHeaders()
            contentType(ContentType.Application.Json)
            setBody(RecentResourceRecord(resourceMfid = resourceMfid))
        }
    }

    suspend fun clearRecentResources(): ApiResult<Boolean> = safeCall {
        delete("account/recent-resources")
    }

    suspend fun deleteRecentResource(resourceMfid: String): ApiResult<Boolean> = safeCall {
        delete("account/recent-resources/${resourceMfid.encodeURLPathPart()}")
    }

    suspend fun getAccountPreferences(): ApiResult<AccountPreferencesEnvelope> = safeCall {
        val response = client.get("${baseUrl}account/preferences") {
            authHeaders()
        }
        val body: PreferencesRead = response.body()
        val etag = response.headers[HttpHeaders.ETag]?.takeIf { it.isNotBlank() } ?: "\"${body.revision}\""
        AccountPreferencesEnvelope(preferencesRead = body, etag = etag)
    }

    suspend fun patchAccountPreferences(
        patch: JsonObject,
        ifMatch: String? = null
    ): ApiResult<AccountPreferencesEnvelope> = safeCall {
        val response = client.patch("${baseUrl}account/preferences") {
            authHeaders()
            if (!ifMatch.isNullOrBlank()) {
                header(HttpHeaders.IfMatch, ifMatch)
            }
            contentType(ContentType.Application.Json)
            setBody(patch)
        }
        val body: PreferencesRead = response.body()
        val etag = response.headers[HttpHeaders.ETag]?.takeIf { it.isNotBlank() } ?: "\"${body.revision}\""
        AccountPreferencesEnvelope(preferencesRead = body, etag = etag)
    }

    suspend fun getResourceGraph(
        resourceMfid: String,
        depth: Int = 2,
        direction: GraphDirection = GraphDirection.Both,
        relationshipKind: List<RelationshipKind>? = null,
        relationshipType: List<String>? = null
    ): ApiResult<ResourceGraphResponse> = safeCall {
        client.get("${baseUrl}resources/${resourceMfid.encodeURLPathPart()}/graph") {
            authHeaders()
            url.parameters.append("depth", depth.coerceIn(0, 3).toString())
            url.parameters.append("direction", direction.wireValue)
            relationshipKind?.forEach { kind ->
                url.parameters.append("relationship_kind", kind.wireValue)
            }
            relationshipType?.filter { it.isNotBlank() }?.forEach { type ->
                url.parameters.append("relationship_type", type)
            }
        }.body()
    }


    suspend fun getUserByUsername(username: String): ApiResult<User> {
        val result: ApiResult<PaginatedResponse<User>> = safeCall {
            client.get("${baseUrl}users") {
                authHeaders()
                url.parameters.append("username", username)
                url.parameters.append("limit", "2")
                url.parameters.append("offset", "0")
            }.body()
        }
        return when (result) {
            is ApiResult.Success -> exactLookupResult(result.data, "User")
            is ApiResult.Error -> result
        }
    }

    private fun <T> exactLookupResult(page: PaginatedResponse<T>, entityName: String): ApiResult<T> {
        val total = page.total ?: page.items.size
        return when {
            total == 0 && page.items.isEmpty() -> ApiResult.Error(404, "$entityName not found")
            total == 1 && page.items.size == 1 -> ApiResult.Success(page.items.single())
            else -> ApiResult.Error(500, "Expected exactly one $entityName but received total=$total and items=${page.items.size}")
        }
    }

    suspend fun resolveUsers(
        orcids: List<String>? = null,
        usernames: List<String>? = null
    ): ApiResult<Map<String, User?>> = safeCall {
        val found = mutableListOf<User>()
        suspend fun lookUp(name: String, values: List<String>) {
            values.distinct().chunked(100).forEach { chunk ->
                found += client.get("${baseUrl}users") {
                    authHeaders()
                    chunk.forEach { url.parameters.append(name, it) }
                    url.parameters.append("limit", chunk.size.toString())
                }.body<PaginatedResponse<User>>().items
            }
        }
        orcids?.let { lookUp("unique_id", it) }
        usernames?.let { lookUp("username", it) }
        orcids.orEmpty().associateWith { id -> found.firstOrNull { it.uniqueId == id } } +
            usernames.orEmpty().associateWith { name -> found.firstOrNull { it.username.equals(name, ignoreCase = true) } }
    }

    suspend fun searchUsers(
        q: String,
        limit: Int = 20,
        isServiceAccount: Boolean? = null
    ): ApiResult<List<User>> = safeCall {
        client.get("${baseUrl}users/search") {
            authHeaders()
            url.parameters.append("q", q)
            url.parameters.append("limit", limit.toString())
            if (isServiceAccount != null) url.parameters.append("is_service_account", isServiceAccount.toString())
        }.body<PaginatedResponse<User>>().items
    }

    suspend fun getServiceAccounts(q: String? = null): ApiResult<List<ServiceAccountSummary>> = fetchAllPages { limit, offset ->
        client.get("${baseUrl}service_accounts") {
            authHeaders()
            if (!q.isNullOrBlank()) url.parameters.append("q", q)
            url.parameters.append("limit", limit.toString())
            url.parameters.append("offset", offset.toString())
        }.body<PaginatedResponse<ServiceAccountSummary>>()
    }

    suspend fun getServiceAccountDetail(uniqueId: String): ApiResult<ServiceAccountDetail> = safeCall {
        get("service_accounts/${uniqueId.encodeURLPathPart()}")
    }

    suspend fun createServiceAccount(username: String): ApiResult<ServiceAccountCredential> = safeCall {
        post("service_accounts", ServiceAccountCreateRequest(username))
    }

    suspend fun updateServiceAccountRole(
        uniqueId: String,
        request: ServiceAccountRoleUpdateRequest
    ): ApiResult<ServiceAccountDetail> = safeCall {
        patch("service_accounts/${uniqueId.encodeURLPathPart()}", request)
    }

    suspend fun rotateServiceAccountKey(uniqueId: String): ApiResult<ServiceAccountCredential> = safeCall {
        post("service_accounts/${uniqueId.encodeURLPathPart()}/rotate_key")
    }

    suspend fun checkUsernameAvailability(username: String, currentUniqueId: String): ApiResult<Boolean> = safeCall {
        val results = client.get("${baseUrl}users/search") {
            authHeaders()
            url.parameters.append("q", username.lowercase())
            url.parameters.append("limit", "5")
        }.body<PaginatedResponse<UserSearchResult>>().items
        val taken = results.any {
            it.username?.lowercase() == username.lowercase() && it.uniqueId != currentUniqueId
        }
        !taken
    }

    /**
     * Fetches any resource by UUID in a single call — the API resolves the type
     * and returns the full record with links and metadata included.
     * Replaces the previous two-step /idtype + typed fetch.
     */
    suspend fun getResource(
        uuid: String,
        includeLinks: Boolean = true,
        includeMetadata: Boolean = true,
        includeOwner: Boolean = true
    ): ApiResult<CrucibleResource> = safeCall {
        val obj: JsonObject = client.get("${baseUrl}resources/${uuid.encodeURLPathPart()}") {
            authHeaders()
            if (includeLinks) url.parameters.append("include_links", "true")
            if (includeMetadata) url.parameters.append("include_metadata", "true")
            if (includeOwner) url.parameters.append("include_owner", "true")
        }.body()
        val type = obj["resource_type"]?.jsonPrimitive?.content?.lowercase()
        when (type) {
            "sample"     -> json.decodeFromJsonElement<Sample>(obj) as CrucibleResource
            "dataset"    -> json.decodeFromJsonElement<Dataset>(obj) as CrucibleResource
            else         -> throw IllegalStateException("Unknown resource_type: $type")
        }
    }

    suspend fun getSample(
        uuid: String,
        includeLinks: Boolean = true,
        includeOwner: Boolean = true
    ): ApiResult<Sample> = safeCall {
        client.get("${baseUrl}samples/${uuid.encodeURLPathPart()}") {
            authHeaders()
            url.parameters.append("include_links", includeLinks.toString())
            if (includeOwner) url.parameters.append("include_owner", "true")
        }.body()
    }

    suspend fun getDataset(
        uuid: String,
        includeLinks: Boolean = true,
        includeMetadata: Boolean? = null,
        includeOwner: Boolean = true
    ): ApiResult<Dataset> = safeCall {
        client.get("${baseUrl}datasets/${uuid.encodeURLPathPart()}") {
            authHeaders()
            url.parameters.append("include_links", includeLinks.toString())
            if (includeMetadata != null) url.parameters.append("include_metadata", includeMetadata.toString())
            if (includeOwner) url.parameters.append("include_owner", "true")
        }.body()
    }

    suspend fun getResourceMetadata(uuid: String): ApiResult<JsonObject> = safeCall {
        // Returns { unique_id, scientific_metadata: {...} } — extract the inner field
        val wrapper: JsonObject = get("resources/${uuid.encodeURLPathPart()}/metadata")
        wrapper["scientific_metadata"] as? JsonObject ?: kotlinx.serialization.json.JsonObject(emptyMap())
    }

    // POST /resources/{uuid}/metadata — creates or replaces all metadata (use overwrite=true to
    // replace existing; without it, 409s if non-empty metadata already exists — now that
    // expectSuccess=true is set on the client, that 409 actually surfaces as ApiResult.Error
    // instead of being silently swallowed). Returns { unique_id, scientific_metadata: {...} } —
    // extract the inner field, same as getResourceMetadata, instead of discarding the response.
    suspend fun postResourceMetadata(uuid: String, metadata: JsonObject, overwrite: Boolean = false): ApiResult<JsonObject> = safeCall {
        val wrapper: JsonObject = client.post("${baseUrl}resources/${uuid.encodeURLPathPart()}/metadata${if (overwrite) "?overwrite=true" else ""}") {
            authHeaders()
            contentType(io.ktor.http.ContentType.Application.Json)
            setBody(metadata)
        }.body()
        wrapper["scientific_metadata"] as? JsonObject ?: kotlinx.serialization.json.JsonObject(emptyMap())
    }

    // PATCH /resources/{uuid}/metadata — shallow-merges `updates` on top of whatever's already
    // stored server-side ({**existing, **updates}); safe even if no metadata exists yet. Nested
    // dict values are replaced wholesale, not deep-merged. Returns the merged result the same
    // shape as postResourceMetadata.
    suspend fun patchResourceMetadata(uuid: String, updates: JsonObject): ApiResult<JsonObject> = safeCall {
        val wrapper: JsonObject = client.patch("${baseUrl}resources/${uuid.encodeURLPathPart()}/metadata") {
            authHeaders()
            contentType(io.ktor.http.ContentType.Application.Json)
            setBody(updates)
        }.body()
        wrapper["scientific_metadata"] as? JsonObject ?: kotlinx.serialization.json.JsonObject(emptyMap())
    }

    suspend fun getThumbnails(uuid: String): ApiResult<List<Thumbnail>> = safeCall {
        get("datasets/${uuid.encodeURLPathPart()}/thumbnails")
    }

    suspend fun getInstruments(
        status: InstrumentStatus? = InstrumentStatus.Active,
        affiliation: InstrumentAffiliation? = null
    ): ApiResult<List<Instrument>> = fetchAllPagesCursor { limit, cursor ->
        client.get("${baseUrl}instruments") {
            authHeaders()
            url.parameters.append("include_owner", "true")
            url.parameters.append("include_total", "false")
            if (status != null) url.parameters.append("status", status.apiValue)
            if (affiliation != null) url.parameters.append("affiliation", affiliation.apiValue)
            url.parameters.append("limit", limit.toString())
            if (cursor != null) url.parameters.append("cursor", cursor)
        }.body<PaginatedResponse<Instrument>>()
    }

    suspend fun getInstrument(
        instrumentReference: String,
        includeMembers: Boolean = false
    ): ApiResult<Instrument> {
        if (isMfidReference(instrumentReference)) {
            return safeCall {
                client.get("${baseUrl}instruments/${instrumentReference.encodeURLPathPart()}") {
                    authHeaders()
                    url.parameters.append("include_owner", "true")
                    if (includeMembers) url.parameters.append("include_members", "true")
                }.body()
            }
        }
        val result: ApiResult<PaginatedResponse<Instrument>> = safeCall {
            client.get("${baseUrl}instruments") {
                authHeaders()
                url.parameters.append("instrument_id", instrumentReference)
                url.parameters.append("include_owner", "true")
                if (includeMembers) url.parameters.append("include_members", "true")
                url.parameters.append("limit", "2")
                url.parameters.append("offset", "0")
            }.body()
        }
        return when (result) {
            is ApiResult.Success -> exactLookupResult(result.data, "Instrument")
            is ApiResult.Error -> result
        }
    }

    suspend fun updateInstrument(id: String, request: crucible.lens.data.model.InstrumentUpdateRequest): ApiResult<Instrument> = safeCall {
        patch("instruments/${id.encodeURLPathPart()}", request)
    }

    suspend fun createInstrument(request: InstrumentCreateRequest): ApiResult<Instrument> = safeCall {
        post("instruments", request)
    }

    suspend fun updateInstrumentStatus(instrumentMfid: String, status: InstrumentStatus): ApiResult<Instrument> = safeCall {
        client.post("${baseUrl}instruments/${instrumentMfid.encodeURLPathPart()}/status") {
            authHeaders()
            url.parameters.append("status", status.apiValue)
        }.body()
    }

    suspend fun getInstrumentServiceAccounts(instrumentMfid: String): ApiResult<List<User>> = safeCall {
        get("instruments/${instrumentMfid.encodeURLPathPart()}/service_accounts")
    }

    suspend fun getServiceAccount(reference: String): ApiResult<User> {
        val result: ApiResult<PaginatedResponse<User>> = safeCall {
            client.get("${baseUrl}users") {
                authHeaders()
                val parameter = if (isMfidReference(reference)) "unique_id" else "username"
                url.parameters.append(parameter, reference)
                url.parameters.append("is_service_account", "true")
                url.parameters.append("limit", "2")
                url.parameters.append("offset", "0")
            }.body()
        }
        return when (result) {
            is ApiResult.Success -> when (val exact = exactLookupResult(result.data, "Service account")) {
                is ApiResult.Success -> ApiResult.Success(exact.data.copy(isServiceAccount = true))
                is ApiResult.Error -> exact
            }
            is ApiResult.Error -> result
        }
    }

    suspend fun addInstrumentServiceAccount(instrumentMfid: String, serviceAccountMfid: String): ApiResult<List<User>> = safeCall {
        post("instruments/${instrumentMfid.encodeURLPathPart()}/service_accounts/${serviceAccountMfid.encodeURLPathPart()}")
    }

    suspend fun removeInstrumentServiceAccount(instrumentMfid: String, serviceAccountMfid: String): ApiResult<List<User>> = safeCall {
        client.delete("${baseUrl}instruments/${instrumentMfid.encodeURLPathPart()}/service_accounts/${serviceAccountMfid.encodeURLPathPart()}") {
            authHeaders()
        }.body()
    }

    suspend fun getInstrumentDatasetsPage(
        instrumentMfid: String,
        limit: Int,
        cursor: String? = null,
        query: DatasetCollectionQuery = DatasetCollectionQuery()
    ): ApiResult<PaginatedResponse<Dataset>> = safeCall {
        client.get("${baseUrl}datasets") {
            authHeaders()
            url.parameters.appendDatasetCollectionQuery(
                query.copy(
                    instrumentMfid = instrumentMfid,
                    instrumentMfidIsNull = null
                )
            )
            url.parameters.append("include_owner", "true")
            url.parameters.append("include_total", "false")
            url.parameters.append("limit", limit.toString())
            if (cursor != null) url.parameters.append("cursor", cursor)
        }.body()
    }

    suspend fun getProjects(): ApiResult<List<Project>> = fetchAllPagesCursor { limit, cursor ->
        client.get("${baseUrl}projects") {
            authHeaders()
            url.parameters.append("include_total", "false")
            url.parameters.append("limit", limit.toString())
            if (cursor != null) url.parameters.append("cursor", cursor)
        }.body<PaginatedResponse<Project>>()
    }

    suspend fun getProject(
        projectReference: String,
        includeMembers: Boolean = false
    ): ApiResult<Project> {
        if (isMfidReference(projectReference)) {
            return safeCall {
                client.get("${baseUrl}projects/${projectReference.encodeURLPathPart()}") {
                    authHeaders()
                    if (includeMembers) url.parameters.append("include_members", "true")
                }.body()
            }
        }
        val result: ApiResult<PaginatedResponse<Project>> = safeCall {
            client.get("${baseUrl}projects") {
                authHeaders()
                url.parameters.append("project_id", projectReference)
                if (includeMembers) url.parameters.append("include_members", "true")
                url.parameters.append("limit", "2")
                url.parameters.append("offset", "0")
            }.body()
        }
        return when (result) {
            is ApiResult.Success -> exactLookupResult(result.data, "Project")
            is ApiResult.Error -> result
        }
    }

    suspend fun getSamplesByProject(
        projectMfid: String,
        projectScope: ProjectScope = ProjectScope.Assigned,
        onTotalKnown: (suspend (Int) -> Unit)? = null
    ): ApiResult<List<Sample>> = fetchAllPagesCursor(onTotalKnown = onTotalKnown) { limit, cursor ->
        client.get("${baseUrl}samples") {
            authHeaders()
            url.parameters.append("project_mfid", projectMfid)
            url.parameters.append("project_scope", projectScope.apiValue)
            url.parameters.append("include_owner", "true")
            url.parameters.append("limit", limit.toString())
            if (cursor != null) url.parameters.append("cursor", cursor)
        }.body<PaginatedResponse<Sample>>()
    }

    suspend fun getDatasetsByProject(
        projectMfid: String,
        projectScope: ProjectScope = ProjectScope.Assigned,
        onTotalKnown: (suspend (Int) -> Unit)? = null
    ): ApiResult<List<Dataset>> = fetchAllPagesCursor(onTotalKnown = onTotalKnown) { limit, cursor ->
        client.get("${baseUrl}datasets") {
            authHeaders()
            url.parameters.append("project_mfid", projectMfid)
            url.parameters.append("project_scope", projectScope.apiValue)
            url.parameters.append("include_owner", "true")
            url.parameters.append("limit", limit.toString())
            if (cursor != null) url.parameters.append("cursor", cursor)
        }.body<PaginatedResponse<Dataset>>()
    }

    private fun ParametersBuilder.appendResourceCollectionQuery(query: ResourceCollectionQuery) {
        query.projectId?.let { append("project_id", it) }
        query.projectMfid?.let { append("project_mfid", it) }
        query.projectScope?.let { append("project_scope", it.apiValue) }
        query.ownerId?.let { append("owner_ref", it) }
        query.creationTimeGte?.let { append("creation_time_gte", it) }
        query.creationTimeLte?.let { append("creation_time_lte", it) }
        query.modificationTimeGte?.let { append("modification_time_gte", it) }
        query.modificationTimeLte?.let { append("modification_time_lte", it) }
        query.ownerIdIsNull?.let { append("owner_is_null", it.toString()) }
        query.visibility?.let { append("visibility", it.apiValue) }
        query.affiliation?.let { append("affiliation", it.apiValue) }
        query.projectMfidIsNull?.let { append("project_mfid_is_null", it.toString()) }
        query.sort?.let { sort ->
            append("sort", sort.apiValue)
            query.direction?.let { append("direction", it.apiValue) }
        }
    }

    private fun ParametersBuilder.appendDatasetCollectionQuery(query: DatasetCollectionQuery) {
        appendResourceCollectionQuery(query.resource)
        query.measurement?.let { append("measurement", it) }
        query.instrumentMfid?.let { append("instrument_mfid", it) }
        query.dataFormat?.let { append("data_format", it) }
        query.sessionName?.let { append("session_name", it) }
        query.keyword?.let { append("keyword", it) }
        query.dataType?.let { append("data_type", it) }
        query.measurementIsNull?.let { append("measurement_is_null", it.toString()) }
        query.instrumentMfidIsNull?.let { append("instrument_mfid_is_null", it.toString()) }
        query.dataFormatIsNull?.let { append("data_format_is_null", it.toString()) }
        query.sessionNameIsNull?.let { append("session_name_is_null", it.toString()) }
    }

    private fun ParametersBuilder.appendSampleCollectionQuery(query: SampleCollectionQuery) {
        appendResourceCollectionQuery(query.resource)
        query.sampleType?.let { append("sample_type", it) }
        query.sampleTypeIsNull?.let { append("sample_type_is_null", it.toString()) }
    }

    suspend fun getCollectionPage(
        spec: CollectionSpec,
        cursor: String? = null,
        anchorMfid: String? = null,
        limit: Int = 50,
        includeTotal: Boolean = cursor == null
    ): ApiResult<ResourcePage> = safeCall {
        require(cursor == null || anchorMfid == null)
        val response = client.get("$baseUrl${spec.kind.apiValue}s") {
            authHeaders()
            if (spec.kind == ResourceKind.Sample) url.parameters.appendSampleCollectionQuery(spec.sampleQuery())
            else url.parameters.appendDatasetCollectionQuery(spec.datasetQuery())
            url.parameters.append("include_owner", "true")
            url.parameters.append("include_total", includeTotal.toString())
            url.parameters.append("limit", limit.toString())
            cursor?.let { url.parameters.append("cursor", it) }
            anchorMfid?.let { url.parameters.append("anchor_mfid", it) }
        }
        if (spec.kind == ResourceKind.Sample) {
            response.body<PaginatedResponse<Sample>>().let { ResourcePage(it.items, it.nextCursor, it.total) }
        } else {
            response.body<PaginatedResponse<Dataset>>().let { ResourcePage(it.items, it.nextCursor, it.total) }
        }
    }

    suspend fun getCollectionFacets(
        spec: CollectionSpec,
        field: CollectionFacet,
        cursor: String? = null,
        excludeSelection: Boolean = false,
        byCount: Boolean = false
    ): ApiResult<FacetResponse> = safeCall {
        require(spec.supportsFacets)
        client.get("$baseUrl${spec.kind.apiValue}s/facets") {
            authHeaders()
            if (spec.kind == ResourceKind.Sample) url.parameters.appendSampleCollectionQuery(spec.sampleQuery(field, excludeSelection))
            else url.parameters.appendDatasetCollectionQuery(spec.datasetQuery(field, excludeSelection))
            url.parameters.append("field", field.apiValue)
            url.parameters.append("sort", if (byCount) "count" else "label")
            url.parameters.append("direction", if (byCount) "desc" else "asc")
            url.parameters.append("limit", "50")
            cursor?.let { url.parameters.append("cursor", it) }
        }.body()
    }

    suspend fun getFilteredDatasets(
        query: DatasetCollectionQuery = DatasetCollectionQuery()
    ): ApiResult<List<Dataset>> = fetchAllPagesCursor { limit, cursor ->
        client.get("${baseUrl}datasets") {
            authHeaders()
            url.parameters.appendDatasetCollectionQuery(query)
            url.parameters.append("include_owner", "true")
            url.parameters.append("include_total", "false")
            url.parameters.append("limit", limit.toString())
            if (cursor != null) url.parameters.append("cursor", cursor)
        }.body<PaginatedResponse<Dataset>>()
    }

    suspend fun getFilteredSamples(
        query: SampleCollectionQuery = SampleCollectionQuery()
    ): ApiResult<List<Sample>> = fetchAllPagesCursor { limit, cursor ->
        client.get("${baseUrl}samples") {
            authHeaders()
            url.parameters.appendSampleCollectionQuery(query)
            url.parameters.append("include_owner", "true")
            url.parameters.append("include_total", "false")
            url.parameters.append("limit", limit.toString())
            if (cursor != null) url.parameters.append("cursor", cursor)
        }.body<PaginatedResponse<Sample>>()
    }

    // ── Write ────────────────────────────────────────────────────────────────

    suspend fun createSample(request: SampleCreateRequest): ApiResult<Sample> = safeCall {
        post("samples", request)
    }

    suspend fun createDataset(request: DatasetCreateRequest): ApiResult<Dataset> = safeCall {
        post("datasets", request)
    }

    suspend fun assignDatasetInstrument(
        datasetMfid: String,
        instrumentMfid: String
    ): ApiResult<DatasetInstrumentAssignment> = safeCall {
        put("datasets/${datasetMfid.encodeURLPathPart()}/instrument", DatasetInstrumentAssignRequest(instrumentMfid))
    }

    suspend fun getDatasetFacetValues(
        field: DatasetFacetField,
        query: DatasetCollectionQuery = DatasetCollectionQuery()
    ): ApiResult<List<FacetBucket>> =
        fetchFacetValues("datasets/facets", field.apiValue) {
            appendDatasetCollectionQuery(query.forFacet(field))
        }

    suspend fun getSampleFacetValues(
        field: SampleFacetField,
        query: SampleCollectionQuery = SampleCollectionQuery()
    ): ApiResult<List<FacetBucket>> =
        fetchFacetValues("samples/facets", field.apiValue) {
            appendSampleCollectionQuery(query.forFacet(field))
        }

    suspend fun addThumbnail(
        uuid: String,
        request: ThumbnailCreateRequest
    ): ApiResult<Thumbnail> = safeCall {
        post("datasets/${uuid.encodeURLPathPart()}/thumbnails", request)
    }

    suspend fun updateThumbnail(
        uuid: String,
        thumbnailId: Int,
        request: ThumbnailUpdateRequest
    ): ApiResult<Thumbnail> = safeCall {
        patch("datasets/${uuid.encodeURLPathPart()}/thumbnails/$thumbnailId", request)
    }

    suspend fun deleteThumbnail(uuid: String, thumbnailId: Int): ApiResult<Boolean> = safeCall {
        delete("datasets/${uuid.encodeURLPathPart()}/thumbnails/$thumbnailId")
    }

    suspend fun getDatasetFiles(uuid: String): ApiResult<List<crucible.lens.data.model.AssociatedFile>> = safeCall {
        get("datasets/${uuid.encodeURLPathPart()}/files")
    }

    suspend fun getFileDownloadLink(fileId: String): ApiResult<crucible.lens.data.model.FileDownloadLinkResponse> = safeCall {
        get("files/${fileId.encodeURLPathPart()}/download_link")
    }

    suspend fun getDownloadLinks(uuid: String): ApiResult<Map<String, String>> = safeCall {
        val obj: JsonObject = get("datasets/${uuid.encodeURLPathPart()}/download_links")
        // Filter to only genuine signed URLs — the server may return HTTP 200 with
        // {"detail": "No files found..."} instead of a proper 404 in some cases.
        obj.entries
            .filter { (_, v) -> runCatching { v.jsonPrimitive.content.startsWith("https://") }.getOrElse { false } }
            .associate { (k, v) -> k to v.jsonPrimitive.content }
    }

    // ── GCS signed multipart upload (xml-multipart-signed-v1) ────────────────

    suspend fun initiateMultipartUpload(
        datasetUuid: String,
        filename: String,
        size: Long,
        sha256Hash: String? = null,
        idempotencyKey: String? = null
    ): ApiResult<MultipartStatus> = safeCall {
        client.post("${baseUrl}datasets/${datasetUuid.encodeURLPathPart()}/upload/multipart/initiate") {
            authHeaders()
            if (!idempotencyKey.isNullOrBlank()) header("Idempotency-Key", idempotencyKey)
            contentType(ContentType.Application.Json)
            setBody(MultipartInitiateRequest(filename = filename, size = size, sha256Hash = sha256Hash))
        }.body()
    }

    suspend fun initiateFileReplaceMultipartUpload(
        fileMfid: String,
        size: Long,
        sha256Hash: String? = null,
        ifMatch: String? = null,
        idempotencyKey: String? = null
    ): ApiResult<MultipartStatus> = safeCall {
        client.post("${baseUrl}files/${fileMfid.encodeURLPathPart()}/upload/multipart/initiate") {
            authHeaders()
            if (!ifMatch.isNullOrBlank()) header("If-Match", ifMatch)
            if (!idempotencyKey.isNullOrBlank()) header("Idempotency-Key", idempotencyKey)
            contentType(ContentType.Application.Json)
            setBody(MultipartReplaceRequest(size = size, sha256Hash = sha256Hash))
        }.body()
    }

    suspend fun getMultipartUploadStatus(
        datasetUuid: String,
        uploadId: String,
        partNumberMarker: Int? = null,
        limit: Int? = null
    ): ApiResult<MultipartStatus> = safeCall {
        client.get("${baseUrl}datasets/${datasetUuid.encodeURLPathPart()}/upload/multipart/${uploadId.encodeURLPathPart()}") {
            authHeaders()
            if (partNumberMarker != null) url.parameters.append("part_number_marker", partNumberMarker.toString())
            if (limit != null) url.parameters.append("limit", limit.toString())
        }.body()
    }

    suspend fun signMultipartUploadParts(
        datasetUuid: String,
        uploadId: String,
        parts: List<MultipartPartRequest>
    ): ApiResult<SignedPartsResponse> = safeCall {
        post(
            "datasets/${datasetUuid.encodeURLPathPart()}/upload/multipart/${uploadId.encodeURLPathPart()}/parts",
            MultipartPartsRequest(parts = parts)
        )
    }

    suspend fun completeMultipartUpload(
        datasetUuid: String,
        uploadId: String,
        sha256Hash: String,
        crc32c: String
    ): ApiResult<AssociatedFile> = safeCall {
        client.post("${baseUrl}datasets/${datasetUuid.encodeURLPathPart()}/upload/multipart/complete") {
            authHeaders()
            timeout {
                requestTimeoutMillis = 120_000
                socketTimeoutMillis = 120_000
            }
            contentType(ContentType.Application.Json)
            setBody(MultipartCompleteRequest(uploadId = uploadId, sha256Hash = sha256Hash, crc32c = crc32c))
        }.body()
    }

    suspend fun abortMultipartUpload(
        datasetUuid: String,
        uploadId: String
    ): ApiResult<Boolean> = safeCall {
        delete("datasets/${datasetUuid.encodeURLPathPart()}/upload/multipart/${uploadId.encodeURLPathPart()}")
    }

    suspend fun requestIngestion(
        fileMfid: String,
        ingestionClass: String? = "ApiUploadIngestor"
    ): ApiResult<JsonObject> = safeCall {
        client.post("${baseUrl}files/${fileMfid.encodeURLPathPart()}/ingest") {
            authHeaders()
            if (ingestionClass != null) url.parameters.append("ingestion_class", ingestionClass)
        }.body()
    }

    suspend fun uploadSignedPartToGCS(
        signedUrl: String,
        bytes: ByteArray,
        headers: Map<String, String>
    ): ApiResult<Unit> = safeCall {
        val contentTypeValue = headers.entries
            .firstOrNull { it.key.equals(HttpHeaders.ContentType, ignoreCase = true) }
            ?.value
            ?.let { runCatching { ContentType.parse(it) }.getOrNull() }
        repeat(3) { attempt ->
            val status = try {
                gcsClient.put(signedUrl) {
                    expectSuccess = false
                    headers.forEach { (name, value) ->
                        if (!name.equals(HttpHeaders.ContentLength, ignoreCase = true) &&
                            !name.equals(HttpHeaders.ContentType, ignoreCase = true)
                        ) {
                            header(name, value)
                        }
                    }
                    setBody(ByteArrayContent(bytes, contentType = contentTypeValue))
                }.status.value
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == 2) throw e
                -1
            }
            if (status in 200..299) return@safeCall Unit
            if (status in 400..499 && status != 429) {
                error("GCS part upload failed: HTTP $status")
            }
            if (attempt == 2) {
                error("GCS part upload failed after 3 attempts: HTTP $status")
            }
        }
    }

    suspend fun requestDeletion(
        resourceId: String,
        reason: String? = null
    ): ApiResult<DeletionRequestRead> = safeCall {
        client.post("${baseUrl}resources/${resourceId.encodeURLPathPart()}/delete") {
            authHeaders()
            if (reason != null) url.parameters.append("reason", reason)
        }.body()
    }

    suspend fun getDeletionRequests(
        scope: DeletionRequestScope = DeletionRequestScope.Accessible,
        status: String? = null,
        projectMfid: String? = null
    ): ApiResult<List<DeletionRequestRead>> = fetchAllPagesCursor { limit, cursor ->
        client.get("${baseUrl}deletion_requests") {
            authHeaders()
            url.parameters.append("scope", scope.apiValue)
            if (status != null) url.parameters.append("status", status)
            if (projectMfid != null) url.parameters.append("project_mfid", projectMfid)
            url.parameters.append("limit", limit.toString())
            if (cursor != null) url.parameters.append("cursor", cursor)
        }.body<PaginatedResponse<DeletionRequestRead>>()
    }

    suspend fun getDeletionRequest(requestId: Int): ApiResult<DeletionRequestRead> = safeCall {
        get("deletion_requests/$requestId")
    }

    suspend fun reviewDeletionRequest(
        requestId: Int,
        status: DeletionReviewDecision,
        reviewerNotes: String? = null
    ): ApiResult<DeletionRequestRead> = safeCall {
        client.patch("${baseUrl}deletion_requests/$requestId") {
            authHeaders()
            url.parameters.append("status", status.apiValue)
            if (!reviewerNotes.isNullOrBlank()) {
                url.parameters.append("reviewer_notes", reviewerNotes)
            }
        }.body()
    }

    suspend fun reassignResourceProject(
        resourceId: String,
        projectId: String,
        confirm: Boolean = false
    ): ApiResult<ReassignProjectResponse> = safeCall {
        client.post("${baseUrl}resources/${resourceId.encodeURLPathPart()}/project") {
            authHeaders()
            if (confirm) url.parameters.append("confirm", "true")
            contentType(ContentType.Application.Json)
            setBody(ReassignProjectRequest(projectId))
        }.body()
    }

    suspend fun getProjectUsers(projectId: String): ApiResult<List<User>> = fetchAllPages { limit, offset ->
        client.get("${baseUrl}projects/${projectId.encodeURLPathPart()}/users") {
            authHeaders()
            url.parameters.append("limit", limit.toString())
            url.parameters.append("offset", offset.toString())
        }.body<PaginatedResponse<User>>()
    }

    suspend fun updateProject(
        projectReference: String,
        projectSlug: String? = null,
        title: String? = null,
        organization: String? = null
    ): ApiResult<Project> = safeCall {
        patch("projects/${projectReference.encodeURLPathPart()}", crucible.lens.data.model.ProjectUpdateRequest(
            projectId = projectSlug,
            title = title,
            organization = organization
        ))
    }

    suspend fun transferResourceOwnership(
        resourceId: String,
        newOwner: String,
        confirm: Boolean = false
    ): ApiResult<TransferOwnershipResponse> = safeCall {
        client.post("${baseUrl}resources/${resourceId.encodeURLPathPart()}/transfer_ownership") {
            authHeaders()
            if (confirm) url.parameters.append("confirm", "true")
            contentType(ContentType.Application.Json)
            setBody(TransferOwnershipRequest(newOwner))
        }.body()
    }

    suspend fun getResourceAccess(resourceMfid: String): ApiResult<List<AccessGrant>> = safeCall {
        get("resources/${resourceMfid.encodeURLPathPart()}/access")
    }

    suspend fun setResourceAccess(
        resourceMfid: String,
        kind: AccessPrincipalKind,
        principal: String,
        permission: crucible.lens.data.model.ResourceGrantRole
    ): ApiResult<AccessGrant> = safeCall {
        put("resources/${resourceMfid.encodeURLPathPart()}/access/${kind.pathValue}/${principal.encodeURLPathPart()}", AccessGrantWrite(permission))
    }

    suspend fun revokeResourceAccess(
        resourceMfid: String,
        kind: AccessPrincipalKind,
        principal: String
    ): ApiResult<Boolean> = safeCall {
        delete("resources/${resourceMfid.encodeURLPathPart()}/access/${kind.pathValue}/${principal.encodeURLPathPart()}")
    }

    suspend fun publishResource(resourceMfid: String): ApiResult<AccessGrant> = safeCall {
        put("resources/${resourceMfid.encodeURLPathPart()}/access/public")
    }

    suspend fun unpublishResource(resourceMfid: String): ApiResult<Boolean> = safeCall {
        delete("resources/${resourceMfid.encodeURLPathPart()}/access/public")
    }

    // Only a platform administrator may name someone else as lead (403 lead_must_be_caller); a
    // service account cannot lead (422). 404 = the named lead doesn't exist, 409 = project_id taken.
    suspend fun createProject(request: crucible.lens.data.model.ProjectCreateRequest): ApiResult<Project> = safeCall {
        post("projects", request)
    }

    suspend fun addProjectMember(
        projectReference: String,
        userId: String,
        role: String = "contributor"
    ): ApiResult<List<User>> = safeCall {
        client.post("${baseUrl}projects/${projectReference.encodeURLPathPart()}/users/${userId.encodeURLPathPart()}") {
            authHeaders()
            url.parameters.append("role", role)
        }.body()
    }

    suspend fun updateProjectMemberRole(
        projectReference: String,
        userId: String,
        role: String
    ): ApiResult<List<User>> = safeCall {
        client.patch("${baseUrl}projects/${projectReference.encodeURLPathPart()}/users/${userId.encodeURLPathPart()}") {
            authHeaders()
            url.parameters.append("role", role)
        }.body()
    }

    suspend fun setInstrumentMember(
        instrumentReference: String,
        userReference: String,
        role: String,
        add: Boolean
    ): ApiResult<List<crucible.lens.data.model.AccessGroupMember>> = safeCall {
        val path = "${baseUrl}instruments/${instrumentReference.encodeURLPathPart()}/users/${userReference.encodeURLPathPart()}"
        val request: HttpRequestBuilder.() -> Unit = {
            authHeaders()
            url.parameters.append("role", role)
        }
        (if (add) client.post(path, request) else client.patch(path, request)).body()
    }

    suspend fun removeInstrumentMember(
        instrumentReference: String,
        userReference: String
    ): ApiResult<List<crucible.lens.data.model.AccessGroupMember>> = safeCall {
        client.delete("${baseUrl}instruments/${instrumentReference.encodeURLPathPart()}/users/${userReference.encodeURLPathPart()}") {
            authHeaders()
        }.body()
    }

    suspend fun removeProjectMember(projectReference: String, userId: String): ApiResult<List<User>> = safeCall {
        client.delete("${baseUrl}projects/${projectReference.encodeURLPathPart()}/users/${userId.encodeURLPathPart()}") {
            authHeaders()
        }.body()
    }

    suspend fun requestToJoinProject(projectId: String, reason: String? = null): ApiResult<JoinRequest> = safeCall {
        post("projects/${projectId.encodeURLPathPart()}/join_requests", JoinRequestCreate(reason = reason?.ifBlank { null }))
    }

    suspend fun getJoinRequests(
        projectMfid: String? = null,
        status: String? = null,
        scope: String = "reviewable"
    ): ApiResult<List<JoinRequest>> = fetchAllPagesCursor { limit, cursor ->
        client.get("${baseUrl}join_requests") {
            authHeaders()
            url.parameters.append("scope", scope)
            if (projectMfid != null) url.parameters.append("project_mfid", projectMfid)
            if (status != null) url.parameters.append("status", status)
            url.parameters.append("limit", limit.toString())
            if (cursor != null) url.parameters.append("cursor", cursor)
        }.body<PaginatedResponse<JoinRequest>>()
    }

    suspend fun reviewJoinRequest(
        requestId: Int,
        status: String,
        reviewerNotes: String? = null
    ): ApiResult<JoinRequest> = safeCall {
        patch("join_requests/$requestId", JoinRequestReview(status = status, reviewerNotes = reviewerNotes))
    }

    suspend fun getMyJoinRequests(status: String? = null): ApiResult<List<JoinRequest>> =
        getJoinRequests(status = status, scope = "submitted")

    suspend fun searchSamples(
        q: String,
        projectId: String? = null,
        projectMfid: String? = null,
        projectScope: ProjectScope? = null,
        limit: Int = 20
    ): ApiResult<List<Sample>> = safeCall {
        client.get("${baseUrl}samples/search") {
            authHeaders()
            url.parameters.append("q", q)
            if (projectId != null) url.parameters.append("project_id", projectId)
            if (projectMfid != null) url.parameters.append("project_mfid", projectMfid)
            if (projectScope != null) url.parameters.append("project_scope", projectScope.apiValue)
            url.parameters.append("limit", limit.toString())
        }.body<PaginatedResponse<Sample>>().items
    }

    suspend fun searchDatasets(
        q: String,
        projectId: String? = null,
        projectMfid: String? = null,
        projectScope: ProjectScope? = null,
        limit: Int = 20
    ): ApiResult<List<Dataset>> = safeCall {
        client.get("${baseUrl}datasets/search") {
            authHeaders()
            url.parameters.append("q", q)
            if (projectId != null) url.parameters.append("project_id", projectId)
            if (projectMfid != null) url.parameters.append("project_mfid", projectMfid)
            if (projectScope != null) url.parameters.append("project_scope", projectScope.apiValue)
            url.parameters.append("limit", limit.toString())
        }.body<PaginatedResponse<Dataset>>().items
    }

    suspend fun searchProjects(q: String, limit: Int = 20): ApiResult<List<Project>> = safeCall {
        client.get("${baseUrl}projects/search") {
            authHeaders()
            url.parameters.append("q", q)
            url.parameters.append("limit", limit.toString())
        }.body<PaginatedResponse<Project>>().items
    }

    suspend fun searchInstruments(
        q: String,
        limit: Int = 20,
        status: InstrumentStatus? = null,
        affiliation: InstrumentAffiliation? = null
    ): ApiResult<List<Instrument>> = safeCall {
        client.get("${baseUrl}instruments/search") {
            authHeaders()
            url.parameters.append("q", q)
            url.parameters.append("include_owner", "true")
            url.parameters.append("limit", limit.toString())
            if (status != null) url.parameters.append("status", status.apiValue)
            if (affiliation != null) url.parameters.append("affiliation", affiliation.apiValue)
        }.body<PaginatedResponse<Instrument>>().items
    }

    suspend fun searchScientificMetadata(
        query: String,
        limit: Int = 20
    ): ApiResult<List<ResourceSearchResult>> = safeCall {
        client.get("${baseUrl}resources/metadata/search") {
            authHeaders()
            url.parameters.append("q", query)
            if (limit != 20) url.parameters.append("limit", limit.toString())
        }.body<PaginatedResponse<ResourceSearchResult>>().items
    }

    // ── Linking ──────────────────────────────────────────────────────────────

    suspend fun linkSamples(
        parentUuid: String,
        childUuid: String
    ): ApiResult<Unit> = safeCall {
        post<Unit>("samples/${parentUuid.encodeURLPathPart()}/children/${childUuid.encodeURLPathPart()}")
    }

    suspend fun linkDatasets(
        parentUuid: String,
        childUuid: String
    ): ApiResult<Unit> = safeCall {
        post<Unit>("datasets/${parentUuid.encodeURLPathPart()}/children/${childUuid.encodeURLPathPart()}")
    }

    suspend fun linkDatasetSample(
        datasetUuid: String,
        sampleUuid: String
    ): ApiResult<Unit> = safeCall {
        post<Unit>("datasets/${datasetUuid.encodeURLPathPart()}/samples/${sampleUuid.encodeURLPathPart()}")
    }

    suspend fun updateSample(
        uuid: String,
        request: SampleUpdateRequest
    ): ApiResult<Sample> = safeCall {
        patch("samples/${uuid.encodeURLPathPart()}", request)
    }

    suspend fun updateDataset(
        uuid: String,
        request: DatasetUpdateRequest
    ): ApiResult<Dataset> = safeCall {
        patch("datasets/${uuid.encodeURLPathPart()}", request)
    }

    // ── Unlinking ─────────────────────────────────────────────────────────────

    suspend fun unlinkSamples(
        parentUuid: String,
        childUuid: String
    ): ApiResult<Unit> = safeCall {
        delete("samples/${parentUuid.encodeURLPathPart()}/children/${childUuid.encodeURLPathPart()}")
        Unit
    }

    suspend fun unlinkDatasets(
        parentUuid: String,
        childUuid: String
    ): ApiResult<Unit> = safeCall {
        delete("datasets/${parentUuid.encodeURLPathPart()}/children/${childUuid.encodeURLPathPart()}")
        Unit
    }

    suspend fun unlinkDatasetSample(
        datasetUuid: String,
        sampleUuid: String
    ): ApiResult<Unit> = safeCall {
        delete("datasets/${datasetUuid.encodeURLPathPart()}/samples/${sampleUuid.encodeURLPathPart()}")
        Unit
    }

    // ── Pagination ───────────────────────────────────────────────────────────

    /**
     * Checks server health at the given base URL without authentication.
     * Uses GET {baseUrl}health/ready — returns ok/degraded + DB latency.
     * Pass baseUrl explicitly so callers can test an unsaved candidate URL.
     */
    suspend fun checkHealth(baseUrl: String): ApiResult<HealthStatus> {
        val normalizedUrl = baseUrl.trim().trimEnd('/') + "/"
        return try {
            val response = client.get("${normalizedUrl}health/ready") {
                expectSuccess = false
            }
            if (response.status.value == 200 || response.status.value == 503) {
                ApiResult.Success(response.body())
            } else {
                ApiResult.Error(response.status.value, response.bodyAsText())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ApiResult.Error(-1, e.message ?: "Unknown error")
        }
    }

    /**
     * Fetches all pages of an offset-paginated endpoint in parallel.
     * Fetches page 0 first to get [total], then fires all remaining pages
     * concurrently. Results are concatenated in order.
     */
    private suspend inline fun <reified T> fetchAllPages(
        pageSize: Int = 1000,
        noinline onTotalKnown: (suspend (Int) -> Unit)? = null,
        crossinline page: suspend (limit: Int, offset: Int) -> PaginatedResponse<T>
    ): ApiResult<List<T>> = safeCall {
        coroutineScope {
            val first = page(pageSize, 0)
            val total = first.total ?: first.items.size
            onTotalKnown?.invoke(total)
            val remaining = total - first.items.size
            if (remaining <= 0 || first.items.isEmpty()) return@coroutineScope first.items

            val extraPages = ceil(remaining / pageSize.toDouble()).toInt()
            val rest = (1..extraPages)
                .map { pageIndex -> async { page(pageSize, pageIndex * pageSize).items } }
                .flatMap { it.await() }

            first.items + rest
        }
    }

    /**
     * Fetches all pages of a keyset-paginated endpoint sequentially by following [next_cursor].
     * [total] is available only on the first page and forwarded to [onTotalKnown] when present.
     */
    private suspend inline fun <reified T> fetchAllPagesCursor(
        pageSize: Int = 1000,
        noinline onTotalKnown: (suspend (Int) -> Unit)? = null,
        crossinline page: suspend (limit: Int, cursor: String?) -> PaginatedResponse<T>
    ): ApiResult<List<T>> = safeCall {
        val result = mutableListOf<T>()
        val seenCursors = mutableSetOf<String>()
        var cursor: String? = null
        var isFirst = true
        do {
            val response = page(pageSize, cursor)
            if (isFirst) {
                response.total?.let { onTotalKnown?.invoke(it) }
                isFirst = false
            }
            result.addAll(response.items)
            val next = response.nextCursor?.takeIf { it.isNotBlank() }
            cursor = if (next != null && response.items.isNotEmpty() && seenCursors.add(next)) next else null
        } while (cursor != null)
        result
    }

    private suspend fun fetchFacetValues(
        endpoint: String,
        field: String,
        appendQuery: ParametersBuilder.() -> Unit = {}
    ): ApiResult<List<FacetBucket>> = safeCall {
        val result = mutableListOf<FacetBucket>()
        val seenCursors = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val response = client.get("$baseUrl$endpoint") {
                authHeaders()
                url.parameters.append("field", field)
                url.parameters.appendQuery()
                url.parameters.append("sort", "label")
                url.parameters.append("direction", "asc")
                url.parameters.append("limit", "1000")
                if (cursor != null) url.parameters.append("cursor", cursor)
            }.body<FacetResponse>()
            val items = response.buckets
            result.addAll(items)
            val next = response.nextCursor?.takeIf { it.isNotBlank() }
            cursor = if (next != null && items.isNotEmpty() && seenCursors.add(next)) next else null
        } while (cursor != null)
        result
    }
}

/** A short, user-facing sentence for a failed request's HTTP status, or -1 for a connection failure. */
fun failureReason(code: Int): String = when {
    code <= 0 -> "Check your connection and try again."
    code == 401 -> "Sign in again and retry."
    code == 403 -> "You don't have permission."
    code == 404 -> "It no longer exists or isn't visible to you."
    code == 409 -> "It changed in the meantime. Refresh and try again."
    code == 413 -> "It is too large."
    code == 422 -> "Crucible did not accept the request."
    code == 429 -> "Too many requests. Wait a moment and try again."
    code >= 500 -> "Crucible is having trouble. Try again later."
    else -> "Try again."
}

sealed class ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>()
    data class Error(val code: Int, val message: String, val recentSignInRequired: Boolean = false) : ApiResult<Nothing>()
}

internal fun io.ktor.client.statement.HttpResponse.requiresRecentSignIn(): Boolean =
    status.value == 401 && headers.getAll(HttpHeaders.WWWAuthenticate).orEmpty().any { "insufficient_user_authentication" in it }

suspend fun <T> safeCall(block: suspend () -> T): ApiResult<T> = try {
    ApiResult.Success(block())
} catch (e: ResponseException) {
    ApiResult.Error(
        e.response.status.value,
        "HTTP ${e.response.status.value}: ${e.response.status.description}",
        recentSignInRequired = e.response.requiresRecentSignIn()
    )
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    ApiResult.Error(-1, e.message ?: "Unknown error")
}
