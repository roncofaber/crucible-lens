package crucible.lens.data.api

import crucible.lens.data.model.*
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.data.repository.ResourceSequence
import crucible.lens.data.repository.ResourceSequences
import crucible.lens.ui.detail.anchoredSequence
import crucible.lens.ui.detail.extendSequence
import crucible.lens.ui.common.SearchFilters
import crucible.lens.ui.common.toResourceCollectionQuery
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class ResourceCollectionsTest {
    private fun client(engine: MockEngine) = ApiClient.withEngine(engine).apply {
        setApiKey("test-key")
        setBaseUrl("https://example.test/api/")
    }
    private val headers = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun pagesPreserveServerOrderAndContinueWithTheSameFilters() = runTest {
        val requests = mutableListOf<Parameters>()
        val api = client(MockEngine { request ->
            requests += request.url.parameters
            respond(if (requests.size == 1) """{"limit":50,"next_cursor":"page2","items":[{"unique_id":"z","dataset_name":"a"},{"unique_id":"b","dataset_name":"Z"}]}"""
                else """{"limit":50,"next_cursor":null,"items":[{"unique_id":"c","dataset_name":"B"}]}""", headers = headers)
        })
        val query = CollectionSpec(ResourceKind.Dataset,
            datasets = DatasetCollectionQuery(resource = ResourceCollectionQuery(modificationTimeGte = "2026-10-01T00:00:00Z", ownerId = "owner"), sessionName = "run 2"),
            scope = CollectionScope(instrumentMfid = "instrument"), sort = ResourceSort.Modified, direction = PageDirection.Ascending)
        val first = assertIs<ApiResult.Success<ResourcePage>>(api.service.getCollectionPage(query)).data
        val second = assertIs<ApiResult.Success<ResourcePage>>(api.service.getCollectionPage(query, first.nextCursor)).data
        assertEquals(listOf("z", "b", "c"), appendResourcePage(first, second).items.map { it.uniqueId })
        requests.forEach {
            assertEquals("updated", it["sort"])
            assertEquals("asc", it["direction"])
            assertEquals("instrument", it["instrument_mfid"])
            assertEquals("run 2", it["session_name"])
            assertEquals("owner", it["owner_ref"])
            assertEquals("2026-10-01T00:00:00Z", it["modification_time_gte"])
            assertNull(it["anchor_mfid"])
        }
        assertEquals("page2", requests[1]["cursor"])
        assertNull(second.nextCursor)
    }

    @Test
    fun anchorUsesSelectedOrderAndNullGroupFilters() = runTest {
        var parameters: Parameters = Parameters.Empty
        val api = client(MockEngine { request ->
            parameters = request.url.parameters
            respond("""{"limit":50,"next_cursor":"next","items":[{"unique_id":"anchor"}]}""", headers = headers)
        })
        val spec = CollectionSpec(ResourceKind.Sample, scope = CollectionScope(projectMfid = "project", projectScope = ProjectScope.All),
            sort = ResourceSort.Created, direction = PageDirection.Descending).inBucket(CollectionFacet.Type, null)
        val page = assertIs<ApiResult.Success<ResourcePage>>(api.service.getCollectionPage(spec, anchorMfid = "anchor")).data
        assertEquals("next", page.nextCursor)
        assertEquals("anchor", parameters["anchor_mfid"])
        assertEquals("created", parameters["sort"])
        assertEquals("desc", parameters["direction"])
        assertEquals("project", parameters["project_mfid"])
        assertEquals("all", parameters["project_scope"])
        assertEquals("true", parameters["sample_type_is_null"])
        assertNull(parameters["cursor"])
    }

    @Test
    fun facetsFetchOnlyOnePageAndPreserveMissingBuckets() = runTest {
        var calls = 0
        val api = client(MockEngine { request ->
            calls++
            assertEquals("/api/datasets/facets", request.url.encodedPath)
            assertEquals("label", request.url.parameters["sort"])
            assertEquals("asc", request.url.parameters["direction"])
            assertEquals("XRD", request.url.parameters["measurement"])
            respond("""{"field":"session","limit":50,"next_cursor":"more","items":[{"value":null,"count":7},{"value":"run","label":"Run","count":2}]}""", headers = headers)
        })
        val spec = CollectionSpec(ResourceKind.Dataset, datasets = DatasetCollectionQuery(measurement = "XRD"), sort = ResourceSort.Modified)
        val result = assertIs<ApiResult.Success<FacetResponse>>(api.service.getCollectionFacets(spec, CollectionFacet.Session)).data
        assertEquals(1, calls)
        assertEquals("more", result.nextCursor)
        assertEquals(listOf(null, "run"), result.buckets.map { it.value })
    }

    @Test
    fun facetSuggestionsClearOnlyTheSelectionAndKeepFixedScope() {
        val resource = ResourceCollectionQuery(projectMfid = "selected-project", ownerId = "owner", ownerIdIsNull = false, affiliation = ResourceAffiliation.Owner,
            modificationTimeLte = "2026-11-09T00:00:00Z")
        val spec = CollectionSpec(ResourceKind.Dataset, datasets = DatasetCollectionQuery(resource = resource, instrumentMfid = "selected-instrument", measurement = "XRD"),
            scope = CollectionScope(projectMfid = "fixed-project", instrumentMfid = "fixed-instrument"))
        val owner = spec.datasetQuery(CollectionFacet.Owner, excludeSelection = true)
        assertNull(owner.resource.ownerId)
        assertNull(owner.resource.ownerIdIsNull)
        assertEquals(ResourceAffiliation.Owner, owner.resource.affiliation)
        assertEquals("2026-11-09T00:00:00Z", owner.resource.modificationTimeLte)
        assertEquals("fixed-project", spec.datasetQuery(CollectionFacet.Project, true).resource.projectMfid)
        assertEquals("fixed-instrument", spec.datasetQuery(CollectionFacet.Instrument, true).instrumentMfid)
        assertEquals("XRD", owner.measurement)
        assertNull(owner.resource.sort)
        assertNull(owner.resource.direction)
    }

    @Test
    fun groupQueriesReplaceConflictingSelectionsIncludingNulls() {
        val spec = CollectionSpec(ResourceKind.Dataset, datasets = DatasetCollectionQuery(measurement = "XRD", measurementIsNull = false))
        val missing = spec.inBucket(CollectionFacet.Measurement, null).datasetQuery()
        assertNull(missing.measurement)
        assertEquals(true, missing.measurementIsNull)
        val selected = spec.inBucket(CollectionFacet.Instrument, "instrument").datasetQuery()
        assertEquals("instrument", selected.instrumentMfid)
        assertNull(selected.instrumentMfidIsNull)
        val noOwner = spec.inBucket(CollectionFacet.Owner, null).datasetQuery().resource
        assertNull(noOwner.ownerId)
        assertEquals(true, noOwner.ownerIdIsNull)
    }

    @Test
    fun filtersNotSupportedByFacetsUseFlatCollections() {
        assertFalse(CollectionSpec(ResourceKind.Dataset, datasets = DatasetCollectionQuery(keyword = "x")).supportsFacets)
        assertFalse(CollectionSpec(ResourceKind.Dataset, datasets = DatasetCollectionQuery(dataType = "raw")).supportsFacets)
        assertTrue(CollectionSpec(ResourceKind.Dataset, datasets = DatasetCollectionQuery(instrumentMfid = "id")).supportsFacets)
    }

    @Test
    fun anchoredWindowsPreserveOrderAndExtendBothBoundaries() {
        fun page(vararg ids: String, next: String? = null) = ResourcePage(ids.map { Sample(it, sampleName = "same") }, next)
        val spec = CollectionSpec(ResourceKind.Sample, sort = ResourceSort.Modified)
        val initial = anchoredSequence(spec, "c", page("c", "d", next = "next"), page("c", "b", next = "previous"))
        assertEquals(listOf("b", "c", "d"), initial.page.items.map { it.uniqueId })
        assertEquals("next", initial.page.nextCursor)
        assertEquals("previous", initial.previousCursor)
        val before = extendSequence(initial, page("b", "a", next = "earlier"), false)
        val after = extendSequence(before, page("d", "e"), true)
        assertEquals(listOf("a", "b", "c", "d", "e"), after.page.items.map { it.uniqueId })
        assertEquals("earlier", after.previousCursor)
        assertNull(after.page.nextCursor)
        assertEquals(spec, after.spec)
        assertFailsWith<IllegalArgumentException> { anchoredSequence(spec, "missing", page("a"), page("b")) }
    }

    @Test
    fun sequenceCounterUsesTheServerTotal() {
        fun page(vararg ids: String, next: String? = null) = ResourcePage(ids.map { Sample(it, sampleName = "same") }, next)
        val spec = CollectionSpec(ResourceKind.Sample)
        val fromStart = ResourceSequence(spec, page("a", "b", next = "next").copy(total = 40))
        assertEquals("2 / 40", fromStart.counterText(1))
        val middle = anchoredSequence(spec, "c", page("c", "d", next = "next").copy(total = 40), page("c", "b", next = "previous"))
        assertEquals("40 in total", middle.counterText(1))
        val atEnd = extendSequence(middle, page("d", "e"), true)
        assertEquals("39 / 40", atEnd.counterText(2))
    }

    @Test
    fun unassignedResourcesCanHaveAnAutomaticSequence() {
        val spec = defaultSiblingSpec(Sample("sample", sampleType = null))
        assertNull(spec.scope.projectMfid)
        assertEquals(true, spec.sampleQuery().sampleTypeIsNull)
        assertNull(spec.sampleQuery().resource.projectId)
    }

    @Test
    fun sequenceSessionsAreDiscardedWhenAccountOrPrivilegeScopeChanges() {
        val repository = CrucibleRepository(ApiClient())
        val sessions = ResourceSequences(repository)
        val id = sessions.start(ResourceSequence(CollectionSpec(ResourceKind.Sample), ResourcePage(listOf(Sample("s")))))
        assertNotNull(sessions.get(id))
        repository.invalidateAll()
        assertNull(sessions.get(id))
    }

    @Test
    fun lateCollectionResponsesCannotCrossAccountScopes() = runTest {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val api = client(MockEngine {
            started.complete(Unit)
            finish.await()
            respond("""{"limit":50,"items":[{"unique_id":"private"}]}""", headers = headers)
        })
        val repository = CrucibleRepository(api)
        val pending = async { repository.fetchCollectionPage(CollectionSpec(ResourceKind.Sample)) }
        started.await()
        repository.invalidateAll()
        finish.complete(Unit)
        assertEquals(409, assertIs<ApiResult.Error>(pending.await()).code)
    }

    @Test
    fun offlineOrderingUsesInstantsStableTiesAndNullsLast() {
        val rows = listOf(Sample("b", creationTime = "2026-11-09T10:00:00Z"), Sample("unknown"),
            Sample("a", creationTime = "2026-11-09T03:00:00-07:00"), Sample("earlier", creationTime = "2026-11-09T09:00:00Z"))
        val spec = CollectionSpec(ResourceKind.Sample)
        assertEquals(listOf("b", "a", "earlier", "unknown"), offlineCollectionPage(rows, spec).items.map { it.uniqueId })
        assertEquals(listOf("earlier", "a", "b", "unknown"), offlineCollectionPage(rows, spec.copy(direction = PageDirection.Ascending)).items.map { it.uniqueId })
    }

    @Test
    fun modificationBoundsDoNotSubstituteCreationTime() {
        val rows = listOf(Sample("unmodified", creationTime = "2026-11-09T10:00:00Z"),
            Sample("modified", modificationTime = "2026-11-09T10:00:00Z"))
        val spec = CollectionSpec(ResourceKind.Sample, samples = SampleCollectionQuery(resource = ResourceCollectionQuery(modificationTimeGte = "2026-11-09T09:00:00Z")))
        assertEquals(listOf("modified"), offlineCollectionPage(rows, spec).items.map { it.uniqueId })
    }

    @Test
    fun offlineGroupsHonorFixedScopeAndMissingValues() {
        val rows = listOf(
            Dataset("selected", instrument = InstrumentReference("fixed", instrumentName = "Selected"), measurement = "XRD"),
            Dataset("missing", instrument = InstrumentReference("fixed", instrumentName = "Selected")),
            Dataset("other", instrument = InstrumentReference("other", instrumentName = "Other"), measurement = "XRD"),
            Sample("sample")
        )
        val spec = CollectionSpec(ResourceKind.Dataset,
            datasets = DatasetCollectionQuery(instrumentMfid = "other"),
            scope = CollectionScope(projectMfid = "project", instrumentMfid = "fixed"))
        val page = offlineCollectionPage(rows, spec)
        assertEquals(setOf("selected", "missing"), page.items.map { it.uniqueId }.toSet())
        assertEquals(setOf(null, "XRD"), offlineFacetBuckets(page.items, CollectionFacet.Measurement).map { it.value }.toSet())
        val missing = offlineCollectionPage(rows, spec.inBucket(CollectionFacet.Measurement, null))
        assertEquals(listOf("missing"), missing.items.map { it.uniqueId })
    }

    @Test
    fun projectFacetSelectionsUseCanonicalMfidWhileTypedSlugsKeepTheirParameter() {
        val mfid = "01arzg3ndektsv4rrffq69g5fa"
        val selected = SearchFilters(projectId = mfid).toResourceCollectionQuery()
        assertEquals(mfid, selected.projectMfid)
        assertNull(selected.projectId)
        val typed = SearchFilters(projectId = "my-project").toResourceCollectionQuery()
        assertEquals("my-project", typed.projectId)
        assertNull(typed.projectMfid)
        assertEquals(1, SearchFilters(instrumentMfid = mfid).activeCount)
        assertEquals(1, SearchFilters(instrumentMfid = mfid, instrumentName = "Microscope").activeCount)
    }

    @Test
    fun resourceMutationsInvalidateBrowserPagesWithoutInvalidatingTheAccount() {
        val repository = CrucibleRepository(ApiClient())
        val epoch = repository.captureCacheEpoch()
        val before = repository.collectionRevision.value
        repository.cacheResource("sample", Sample("sample", sampleName = "Renamed"), epoch)
        assertTrue(repository.collectionRevision.value.samples > before.samples)
        assertEquals(before.datasets, repository.collectionRevision.value.datasets)
        assertTrue(repository.isCacheEpochCurrent(epoch))
        repository.invalidateAll()
        val afterLogout = repository.collectionRevision.value
        repository.cacheResource("sample", Sample("sample"), epoch)
        assertEquals(afterLogout, repository.collectionRevision.value)
        assertNull(repository.getCachedResource("sample"))
    }

    @Test
    fun anAnchorCannotBeSentAlongsideAContinuationCursor() = runTest {
        val api = client(MockEngine { error("An invalid collection request must not reach the server") })
        assertIs<ApiResult.Error>(api.service.getCollectionPage(CollectionSpec(ResourceKind.Sample), cursor = "next", anchorMfid = "anchor"))
    }
}
