package crucible.lens.data.api

import crucible.lens.data.model.GraphDirection
import crucible.lens.data.model.RelationshipKind
import crucible.lens.data.preferences.AppPreferences
import crucible.lens.data.preferences.HistoryItem
import crucible.lens.data.preferences.buildPinnedProjectsPatch
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.data.model.User
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CrucibleApiServicePhase2Test {

    @Test
    fun recentResourcesEndpointsSendExpectedRequestsAndParseResponses() = runTest {
        val requests = mutableListOf<Pair<HttpMethod, String>>()
        val engine = MockEngine { request ->
            requests += request.method to request.url.encodedPath
            when {
                request.method == HttpMethod.Get && request.url.encodedPath == "/api/account/recent-resources" -> {
                    assertEquals("50", request.url.parameters["limit"])
                    respond(
                        content = """[{"resource_mfid":"01k4abcdefghjkmnpqrstvwxyz","resource_type":"sample","name":"Sample A","project_id":"proj-1","viewed_at":"2026-04-19T12:00:00Z"}]""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                    )
                }
                request.method == HttpMethod.Post && request.url.encodedPath == "/api/account/recent-resources" -> {
                    respond("", HttpStatusCode.NoContent)
                }
                request.method == HttpMethod.Delete && request.url.encodedPath == "/api/account/recent-resources/01k4abcdefghjkmnpqrstvwxyz" -> {
                    respond("", HttpStatusCode.NoContent)
                }
                request.method == HttpMethod.Delete && request.url.encodedPath == "/api/account/recent-resources" -> {
                    respond("", HttpStatusCode.NoContent)
                }
                else -> error("Unexpected request: ${request.method} ${request.url}")
            }
        }
        val apiClient = ApiClient.withEngine(engine).apply {
            setApiKey("test-key")
            setBaseUrl("https://example.test/api/")
        }

        val listResult = apiClient.service.getRecentResources(limit = 50)
        val items = assertIs<ApiResult.Success<*>>(listResult).data as List<*>
        assertEquals(1, items.size)

        assertIs<ApiResult.Success<Boolean>>(apiClient.service.recordRecentResource("01k4abcdefghjkmnpqrstvwxyz"))
        assertIs<ApiResult.Success<Boolean>>(apiClient.service.deleteRecentResource("01k4abcdefghjkmnpqrstvwxyz"))
        assertIs<ApiResult.Success<Boolean>>(apiClient.service.clearRecentResources())
        assertEquals(4, requests.size)
    }

    @Test
    fun accountPreferencesSyncRebasesAndRetriesOn412Conflict() = runTest {
        var patchAttempts = 0
        var getAttempts = 0
        val seenIfMatch = mutableListOf<String?>()

        val engine = MockEngine { request ->
            when {
                request.method == HttpMethod.Patch && request.url.encodedPath == "/api/account/preferences" -> {
                    patchAttempts++
                    seenIfMatch += request.headers[HttpHeaders.IfMatch]
                    if (patchAttempts == 1) {
                        respond(
                            content = """{"detail":"etag_mismatch"}""",
                            status = HttpStatusCode.PreconditionFailed,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                        )
                    } else {
                        respond(
                            content = """{"schema_version":1,"revision":5,"updated_at":"2026-04-19T12:05:00Z","preferences":{"pinned_projects":["proj-1"],"archived_projects":["proj-old"],"record_recent_resources":true}}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(
                                HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                                HttpHeaders.ETag to listOf("\"5\"")
                            )
                        )
                    }
                }
                request.method == HttpMethod.Get && request.url.encodedPath == "/api/account/preferences" -> {
                    getAttempts++
                    respond(
                        content = """{"schema_version":1,"revision":4,"updated_at":"2026-04-19T12:04:00Z","preferences":{"pinned_projects":[],"archived_projects":["proj-old"],"record_recent_resources":true}}""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(
                            HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
                            HttpHeaders.ETag to listOf("\"4\"")
                        )
                    )
                }
                else -> error("Unexpected request: ${request.method} ${request.url}")
            }
        }
        val apiClient = ApiClient.withEngine(engine).apply {
            setApiKey("test-key")
            setBaseUrl("https://example.test/api/")
        }
        val repository = CrucibleRepository(apiClient)
        val prefs = FakePhase2AppPreferences().apply {
            savePreferencesEtag("\"3\"")
            setPinnedProjects(setOf("proj-1"))
        }

        val result = repository.pushAccountPreferencesPatch(
            prefs,
            buildPinnedProjectsPatch(prefs.pinnedProjects.value)
        )

        assertIs<ApiResult.Success<*>>(result)
        assertEquals(2, patchAttempts)
        assertEquals(1, getAttempts)
        assertEquals(listOf<String?>("\"3\"", "\"4\""), seenIfMatch)
        assertEquals("\"5\"", prefs.preferencesEtag.value)
        assertEquals(setOf("proj-old"), prefs.archivedProjects.value)
    }

    @Test
    fun resourceGraphFetchCachesCurrentWireResponse() = runTest {
        var calls = 0
        val rootMfid = "01k4abcdefghjkmnpqrstvwxyz"
        val engine = MockEngine { request ->
            calls++
            assertEquals("/api/resources/$rootMfid/graph", request.url.encodedPath)
            assertEquals("2", request.url.parameters["depth"])
            assertEquals("both", request.url.parameters["direction"])
            respond(
                content = """
                {
                  "root_mfid": "$rootMfid",
                  "requested_depth": 2,
                  "returned_depth": 1,
                  "has_more": true,
                  "truncated": true,
                  "nodes": [
                    {"mfid": "$rootMfid", "resource_type": "sample", "name": "Root Sample", "traversal_depth": 0},
                    {"mfid": "dataset-mfid", "resource_type": "dataset", "name": null, "traversal_depth": 1}
                  ],
                  "edges": [
                    {"source_mfid": "$rootMfid", "target_mfid": "dataset-mfid", "kind": "association", "relationship_type": null}
                  ]
                }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val apiClient = ApiClient.withEngine(engine).apply {
            setApiKey("test-key")
            setBaseUrl("https://example.test/api/")
        }
        val repository = CrucibleRepository(apiClient)

        val first = repository.fetchResourceGraph(rootMfid, depth = 2, direction = GraphDirection.Both)
        val second = repository.fetchResourceGraph(rootMfid, depth = 2, direction = GraphDirection.Both)

        assertEquals(1, calls)
        val graph = assertIs<ApiResult.Success<*>>(first).data as crucible.lens.data.model.ResourceGraphResponse
        assertEquals(assertIs<ApiResult.Success<*>>(second).data, graph)
        assertEquals(2, graph.nodes.size)
        assertTrue(graph.truncated)
        assertEquals(1, graph.returnedDepth)
        assertEquals(1, graph.nodes.first { it.mfid == "dataset-mfid" }.depth)
        assertEquals("association", graph.edges.single().relationshipKind)
    }
}

internal class FakePhase2AppPreferences : AppPreferences {
    override val oauthSession = MutableStateFlow<crucible.lens.data.auth.OAuthSession?>(null)
    var failCredentialSave = false
    override suspend fun saveOAuthSession(session: crucible.lens.data.auth.OAuthSession) {
        check(!failCredentialSave) { "Secure storage unavailable" }
        apiKey.value = null
        oauthSession.value = session
    }
    override val isLoaded: StateFlow<Boolean> = MutableStateFlow(true)
    override val apiKey = MutableStateFlow<String?>("test-key")
    override val activeAccountId = MutableStateFlow<String?>("account-1")
    override val apiBaseUrl = MutableStateFlow(AppPreferences.DEFAULT_API_BASE_URL)
    override val graphExplorerUrl: StateFlow<String> = MutableStateFlow(AppPreferences.DEFAULT_GRAPH_EXPLORER_URL)
    override val themeMode: StateFlow<String> = MutableStateFlow(AppPreferences.THEME_MODE_SYSTEM)
    override val accentColor: StateFlow<String> = MutableStateFlow(AppPreferences.DEFAULT_ACCENT_COLOR)
    override val accentContrast: StateFlow<String> = MutableStateFlow(AppPreferences.DEFAULT_ACCENT_CONTRAST)
    override val useDynamicColor: StateFlow<Boolean> = MutableStateFlow(false)
    override val lastVisitedResource: StateFlow<String?> = MutableStateFlow(null)
    override val lastVisitedResourceName: StateFlow<String?> = MutableStateFlow(null)
    override val floatingScanButton: StateFlow<Boolean> = MutableStateFlow(false)
    override val pinnedProjects = MutableStateFlow<Set<String>>(emptySet())
    override val archivedProjects = MutableStateFlow<Set<String>>(emptySet())
    override val syncedProjects = MutableStateFlow<Set<String>>(emptySet())
    override val syncSetupComplete = MutableStateFlow(false)
    override val pinnedInstruments = MutableStateFlow<Set<String>>(emptySet())
    override val hiddenInstruments = MutableStateFlow<Set<String>>(emptySet())
    override val userOrcid = MutableStateFlow<String?>(null)
    override val userProfile = MutableStateFlow<User?>(null)
    override val resourceHistory = MutableStateFlow<List<HistoryItem>>(emptyList())
    override val recordRecentResources = MutableStateFlow(true)
    override val preferencesEtag = MutableStateFlow<String?>(null)
    override val sampleGroupBy = MutableStateFlow("TYPE")
    override val datasetGroupBy = MutableStateFlow("MEASUREMENT")
    override val instrumentGroupBy = MutableStateFlow("CATEGORY")
    override val defaultProjectTab = MutableStateFlow(AppPreferences.PROJECT_TAB_SAMPLES)
    override val peopleResultLimit = MutableStateFlow(AppPreferences.DEFAULT_SEARCH_RESULT_LIMIT)
    override val projectResultLimit = MutableStateFlow(AppPreferences.DEFAULT_SEARCH_RESULT_LIMIT)

    override suspend fun saveApiKey(key: String) { oauthSession.value = null; apiKey.value = key }
    override suspend fun activateAccount(accountId: String) { activeAccountId.value = accountId }
    override suspend fun deactivateAccount() { activeAccountId.value = null }
    override suspend fun saveApiBaseUrl(url: String) { apiBaseUrl.value = url }
    override suspend fun saveGraphExplorerUrl(url: String) {}
    override suspend fun saveThemeMode(mode: String) {}
    override suspend fun saveAccentColor(color: String) {}
    override suspend fun saveAccentContrast(contrast: String) {}
    override suspend fun saveUseDynamicColor(enabled: Boolean) {}
    override suspend fun saveLastVisitedResource(uuid: String, name: String) {}
    override suspend fun saveFloatingScanButton(enabled: Boolean) {}
    override suspend fun clearApiKey() { apiKey.value = null; oauthSession.value = null }
    override suspend fun togglePinnedProject(id: String) {}
    override suspend fun setPinnedProjects(ids: Set<String>) { pinnedProjects.value = ids }
    override suspend fun toggleArchivedProject(id: String) {}
    override suspend fun setArchivedProjects(ids: Set<String>) { archivedProjects.value = ids }
    override suspend fun toggleSyncedProject(id: String) {}
    override suspend fun setSyncedProjects(ids: Set<String>) { syncedProjects.value = ids }
    override suspend fun togglePinnedInstrument(id: String) {}
    override suspend fun setPinnedInstruments(ids: Set<String>) { pinnedInstruments.value = ids }
    override suspend fun toggleHiddenInstrument(id: String) {}
    override suspend fun setHiddenInstruments(ids: Set<String>) { hiddenInstruments.value = ids }
    override suspend fun saveSyncSetupComplete(complete: Boolean) {}
    override suspend fun saveUserOrcid(orcid: String?) {}
    override suspend fun saveUserProfile(user: User?) {}
    override suspend fun clearUserProfile() {}
    override suspend fun saveRecordRecentResources(enabled: Boolean) { recordRecentResources.value = enabled }
    override suspend fun savePreferencesEtag(etag: String?) { preferencesEtag.value = etag }
    override suspend fun addToHistory(uuid: String, name: String, resourceType: String?, projectId: String?) {}
    override suspend fun removeFromHistory(uuid: String) {}
    override suspend fun mergeHistory(items: List<HistoryItem>) {}
    override suspend fun mergeHistoryIfCurrent(items: List<HistoryItem>, isCurrent: () -> Boolean) {
        if (isCurrent()) mergeHistory(items)
    }
    override suspend fun applySyncedPreferences(preferences: crucible.lens.data.preferences.SyncedAccountPreferences, etag: String, isCurrent: () -> Boolean) {
        if (!isCurrent()) return
        preferences.pinnedProjects?.let { pinnedProjects.value = it }
        preferences.archivedProjects?.let { archivedProjects.value = it }
        preferences.pinnedInstruments?.let { pinnedInstruments.value = it }
        preferences.hiddenInstruments?.let { hiddenInstruments.value = it }
        preferences.recordRecentResources?.let { recordRecentResources.value = it }
        preferencesEtag.value = etag
    }
    override suspend fun clearHistory() {}
    override suspend fun saveSampleGroupBy(value: String) {}
    override suspend fun saveDatasetGroupBy(value: String) {}
    override suspend fun saveInstrumentGroupBy(value: String) {}
    override suspend fun saveDefaultProjectTab(tab: String) {}
    override suspend fun savePeopleResultLimit(limit: Int) {}
    override suspend fun saveProjectResultLimit(limit: Int) {}
}
