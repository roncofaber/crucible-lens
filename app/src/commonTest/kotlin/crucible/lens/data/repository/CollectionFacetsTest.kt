package crucible.lens.data.repository

import crucible.lens.data.api.*
import crucible.lens.data.model.*
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.yield
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class CollectionFacetsTest {
    private val headers = headersOf(HttpHeaders.ContentType, "application/json")
    private fun repository(engine: MockEngine) = CrucibleRepository(ApiClient.withEngine(engine).apply {
        setApiKey("test-key")
        setBaseUrl("https://example.test/api/")
    })
    private val response = """{"field":"measurement","limit":50,"next_cursor":"next","items":[{"value":null,"count":2}]}"""

    @Test
    fun normalizedKeysKeepFixedScopeAndRemoveIrrelevantFieldsAndOrder() {
        val spec = CollectionSpec(ResourceKind.Dataset, samples = SampleCollectionQuery(sampleType = "unused"),
            datasets = DatasetCollectionQuery(measurement = "XRD", instrumentMfid = "selection"),
            scope = CollectionScope(projectMfid = "project", instrumentMfid = "fixed"), sort = ResourceSort.Modified)
        val key = FacetQuery.from(spec, CollectionFacet.Measurement, true)
        assertNull(key.spec.datasets.measurement)
        assertEquals("fixed", key.spec.datasets.instrumentMfid)
        assertEquals("project", key.spec.datasets.resource.projectMfid)
        assertEquals(ProjectScope.All, key.spec.datasets.resource.projectScope)
        assertEquals(SampleCollectionQuery(), key.spec.samples)
        assertEquals(key, FacetQuery.from(spec.copy(sort = ResourceSort.Name, direction = PageDirection.Ascending,
            datasets = spec.datasets.copy(measurement = "SAXS")), CollectionFacet.Measurement, true))
        assertNotEquals(key, FacetQuery.from(spec, CollectionFacet.Measurement, false))
        assertEquals(listOf(CollectionFacet.Measurement, CollectionFacet.Owner, CollectionFacet.Format, CollectionFacet.Session), spec.suggestionFacets())
    }

    @Test
    fun equivalentSuggestionsReuseResponsesButGroupingAndCursorsStayDistinct() = runTest {
        val requests = mutableListOf<Parameters>()
        val repo = repository(MockEngine { request ->
            requests += request.url.parameters
            respond(response, headers = headers)
        })
        val spec = CollectionSpec(ResourceKind.Dataset, datasets = DatasetCollectionQuery(measurement = "X"), scope = CollectionScope(projectMfid = "project"))
        val first = repo.fetchCollectionFacets(spec, CollectionFacet.Measurement, excludeSelection = true)
        assertIs<ApiResult.Success<FacetResponse>>(first)
        assertEquals(first, repo.fetchCollectionFacets(spec.copy(datasets = spec.datasets.copy(measurement = "XRD"), sort = ResourceSort.Name), CollectionFacet.Measurement, excludeSelection = true))
        assertEquals(1, requests.size)
        assertEquals("project", requests.single()["project_mfid"])
        assertEquals("count", requests.single()["sort"])
        assertNull(requests.single()["measurement"])
        repo.fetchCollectionFacets(spec, CollectionFacet.Measurement, cursor = "next", excludeSelection = true)
        repo.fetchCollectionFacets(spec, CollectionFacet.Measurement)
        assertEquals(3, requests.size)
        assertEquals("next", requests[1]["cursor"])
        assertEquals("label", requests[2]["sort"])
        assertEquals("X", requests[2]["measurement"])
    }

    @Test
    fun simultaneousFacetRequestsShareOneNetworkCall() = runTest {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var calls = 0
        val repo = repository(MockEngine {
            calls++
            started.complete(Unit)
            finish.await()
            respond(response, headers = headers)
        })
        val query = CollectionSpec(ResourceKind.Dataset)
        val first = async { repo.fetchCollectionFacets(query, CollectionFacet.Measurement) }
        started.await()
        val second = async { repo.fetchCollectionFacets(query, CollectionFacet.Measurement) }
        yield()
        finish.complete(Unit)
        assertEquals(first.await(), second.await())
        assertEquals(1, calls)
    }

    @Test
    fun mutationsInvalidateTheAffectedResourceKindAndLogoutInvalidatesBoth() = runTest {
        var calls = 0
        val repo = repository(MockEngine { calls++; respond(response, headers = headers) })
        val sample = CollectionSpec(ResourceKind.Sample)
        val dataset = CollectionSpec(ResourceKind.Dataset)
        repo.fetchCollectionFacets(sample, CollectionFacet.Owner)
        repo.fetchCollectionFacets(dataset, CollectionFacet.Owner)
        repo.cacheResource("sample", Sample("sample"))
        val sampleRevision = repo.collectionRevision.value
        repo.invalidateProjectData("project")
        repo.invalidateInstrumentDatasets("instrument")
        assertEquals(sampleRevision, repo.collectionRevision.value)
        repo.fetchCollectionFacets(sample, CollectionFacet.Owner)
        repo.fetchCollectionFacets(dataset, CollectionFacet.Owner)
        assertEquals(3, calls)
        repo.cacheResource("dataset", Dataset("dataset"))
        repo.fetchCollectionFacets(sample, CollectionFacet.Owner)
        repo.fetchCollectionFacets(dataset, CollectionFacet.Owner)
        assertEquals(4, calls)
        repo.invalidateAll()
        repo.fetchCollectionFacets(sample, CollectionFacet.Owner)
        repo.fetchCollectionFacets(dataset, CollectionFacet.Owner)
        assertEquals(6, calls)
    }

    @Test
    fun forceRefreshBypassesFacetCacheAndFailedPagesRemainRetryable() = runTest {
        var calls = 0
        val repo = repository(MockEngine {
            calls++
            if (calls == 2) respond("unavailable", status = HttpStatusCode.ServiceUnavailable)
            else respond(response, headers = headers)
        })
        val query = CollectionSpec(ResourceKind.Sample)
        assertIs<ApiResult.Success<*>>(repo.fetchCollectionFacets(query, CollectionFacet.Owner))
        assertIs<ApiResult.Error>(repo.fetchCollectionFacets(query, CollectionFacet.Owner, forceRefresh = true))
        assertIs<ApiResult.Success<*>>(repo.fetchCollectionFacets(query, CollectionFacet.Owner, forceRefresh = true))
        repo.fetchCollectionFacets(query, CollectionFacet.Owner)
        assertEquals(3, calls)
    }

    @Test
    fun staleMutationNotificationsDoNotInvalidateTheNewAccount() = runTest {
        var calls = 0
        val repo = repository(MockEngine { calls++; respond(response, headers = headers) })
        val oldEpoch = repo.captureCacheEpoch()
        repo.invalidateAll()
        repo.cacheResource("sample", Sample("sample", sampleName = "New account"))
        val revision = repo.collectionRevision.value
        val query = CollectionSpec(ResourceKind.Sample)
        repo.fetchCollectionFacets(query, CollectionFacet.Owner)
        repo.cacheResource("sample", Sample("sample", sampleName = "Old account"), oldEpoch)
        repo.invalidateResource("sample", oldEpoch)
        repo.invalidateCollections(epoch = oldEpoch)
        repo.invalidateProjectData("project", oldEpoch)
        repo.invalidateInstrumentDatasets("instrument", oldEpoch)
        assertEquals(revision, repo.collectionRevision.value)
        assertEquals("New account", repo.getCachedResource("sample")?.name)
        repo.fetchCollectionFacets(query, CollectionFacet.Owner)
        assertEquals(1, calls)
    }

    @Test
    fun sharingMutationsInvalidateCollectionsOfTheCachedResourceKind() = runTest {
        val repo = repository(MockEngine { request ->
            if (request.method == HttpMethod.Delete) respond("", HttpStatusCode.NoContent)
            else respond("""{"principal_id":"project","principal_type":"project","permission":"viewer","slug":"shared-project"}""", headers = headers)
        })
        repo.cacheResource("sample", Sample("sample"))
        val before = repo.collectionRevision.value
        val grant = assertIs<ApiResult.Success<AccessGrant>>(repo.setResourceAccess(
            "sample", AccessPrincipalKind.Projects, "project", ResourceGrantRole.Viewer
        )).data
        assertEquals(before.changed(ResourceKind.Sample), repo.collectionRevision.value)
        assertIs<ApiResult.Success<*>>(repo.revokeResourceAccess("sample", grant))
        assertEquals(before.changed(ResourceKind.Sample).changed(ResourceKind.Sample), repo.collectionRevision.value)
    }

    @Test
    fun rejectedSharingMutationDoesNotInvalidateCollections() = runTest {
        val repo = repository(MockEngine { respond("forbidden", HttpStatusCode.Forbidden) })
        repo.cacheResource("sample", Sample("sample"))
        val before = repo.collectionRevision.value
        assertIs<ApiResult.Error>(repo.setResourceAccess("sample", AccessPrincipalKind.Projects, "project", ResourceGrantRole.Viewer))
        assertEquals(before, repo.collectionRevision.value)
    }

    @Test
    fun lateFacetResultsCannotCrossAccountBoundaries() = runTest {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var calls = 0
        val repo = repository(MockEngine {
            calls++
            started.complete(Unit)
            finish.await()
            respond(response, headers = headers)
        })
        val query = CollectionSpec(ResourceKind.Sample)
        val pending = async { repo.fetchCollectionFacets(query, CollectionFacet.Owner) }
        started.await()
        repo.invalidateAll()
        finish.complete(Unit)
        assertEquals(409, assertIs<ApiResult.Error>(pending.await()).code)
        assertIs<ApiResult.Success<*>>(repo.fetchCollectionFacets(query, CollectionFacet.Owner))
        assertEquals(2, calls)
    }

    @Test
    fun lateFacetResultsCannotRepopulateAMutatedCollection() = runTest {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        var calls = 0
        val repo = repository(MockEngine {
            calls++
            started.complete(Unit)
            finish.await()
            respond(response, headers = headers)
        })
        val query = CollectionSpec(ResourceKind.Sample)
        val pending = async { repo.fetchCollectionFacets(query, CollectionFacet.Owner) }
        started.await()
        repo.cacheResource("sample", Sample("sample"))
        finish.complete(Unit)
        assertEquals(409, assertIs<ApiResult.Error>(pending.await()).code)
        assertIs<ApiResult.Success<FacetResponse>>(repo.fetchCollectionFacets(query, CollectionFacet.Owner))
        assertEquals(2, calls)
    }
}
