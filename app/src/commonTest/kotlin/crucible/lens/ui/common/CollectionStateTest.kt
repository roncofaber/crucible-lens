package crucible.lens.ui.common

import androidx.compose.runtime.saveable.SaverScope
import crucible.lens.data.api.*
import crucible.lens.data.model.*
import crucible.lens.data.repository.CollectionRevision
import crucible.lens.data.util.SortField
import crucible.lens.data.util.SortState
import kotlin.test.*

class CollectionStateTest {
    @Test
    fun browserInvalidationRetainsContentUntilResumeButAccountChangesClearIt() {
        val bucket = FacetBucket("film", count = 2)
        val page = CursorPageState<CrucibleResource>(listOf(Sample("sample")), "next", initialized = true)
        val loaded = ResourceBrowserState(
            spec = CollectionSpec(ResourceKind.Sample), facet = CollectionFacet.Type,
            directory = CursorPageState(listOf(bucket), "groups", initialized = true),
            groupPages = mapOf(bucket.collectionKey() to page.begin(append = true)),
            expanded = setOf(bucket.collectionKey())
        )
        val before = CollectionRevision()
        val datasetEdit = before.changed(ResourceKind.Dataset)
        assertEquals(loaded, loaded.invalidate(before, datasetEdit))
        val sampleEdit = datasetEdit.changed(ResourceKind.Sample)
        val waiting = loaded.invalidate(datasetEdit, sampleEdit)
        assertTrue(waiting.needsRefresh)
        assertEquals(loaded.groups, waiting.groups)
        assertEquals(loaded.expanded, waiting.expanded)
        assertEquals(page, waiting.groupPages[bucket.collectionKey()])
        assertEquals(waiting, waiting.invalidate(sampleEdit, sampleEdit))
        val switched = waiting.invalidate(sampleEdit, sampleEdit.copy(epoch = 1))
        assertTrue(switched.needsRefresh)
        assertEquals(loaded.spec, switched.spec)
        assertTrue(switched.groups.isEmpty())
        assertTrue(switched.groupPages.isEmpty())
        assertTrue(switched.expanded.isEmpty())
    }

    @Test
    fun closingFacetSheetPreservesPagesAndRetryStateWithoutStuckLoads() {
        val initial = FacetSuggestionsState().select(listOf(CollectionSpec(ResourceKind.Sample)))
        val type = initial.pages.keys.single { it.field == CollectionFacet.Type }
        val owner = initial.pages.keys.single { it.field == CollectionFacet.Owner }
        val project = initial.pages.keys.single { it.field == CollectionFacet.Project }
        val loaded = CursorPageState(listOf(FacetBucket("film", count = 2)), "next", initialized = true)
        val failed = CursorPageState<FacetBucket>().begin().fail("offline")
        val open = initial.copy(pages = mapOf(type to loaded.begin(true), owner to failed, project to CursorPageState<FacetBucket>().begin()))
        val closed = open.cancelLoads()
        assertTrue(closed.pages.values.none { it.loading })
        assertEquals(loaded, closed.pages[type])
        assertTrue(closed.pages.getValue(type).canAppend)
        assertEquals(failed, closed.pages[owner])
        assertFalse(closed.pages.getValue(project).initialized)
        assertEquals(closed, closed.select(listOf(CollectionSpec(ResourceKind.Sample))))
        val refreshed = closed.invalidate(CollectionRevision(), CollectionRevision(samples = 1))
        assertTrue(refreshed.pages.values.all { !it.initialized && it.items.isEmpty() && it.error == null })
    }

    @Test
    fun hiddenFacetSheetsInvalidateOnlyAffectedKindsAndClearBothOnAccountChange() {
        val initial = FacetSuggestionsState().select(ResourceKind.entries.map { CollectionSpec(it) })
        val loaded = initial.copy(pages = initial.pages.mapValues {
            CursorPageState(listOf(FacetBucket("value", count = 1)), initialized = true)
        })
        val before = CollectionRevision()
        val sampleEdit = before.changed(ResourceKind.Sample)
        val stale = loaded.cancelLoads().invalidate(before, sampleEdit)
        assertTrue(stale.pages.filterKeys { it.spec.kind == ResourceKind.Sample }.values.all { !it.initialized })
        assertEquals(loaded.pages.filterKeys { it.spec.kind == ResourceKind.Dataset }, stale.pages.filterKeys { it.spec.kind == ResourceKind.Dataset })
        val switched = stale.invalidate(sampleEdit, sampleEdit.copy(epoch = 1))
        assertTrue(switched.pages.values.all { !it.initialized && it.items.isEmpty() })
    }

    @Test
    fun refreshKeepsRowsAndCursorAndRetriesRefreshAfterFailure() {
        val loaded = CursorPageState(items = listOf("a", "b"), nextCursor = "next", initialized = true)
        val refreshing = loaded.begin()
        assertEquals(PageLoad.Refresh, refreshing.operation)
        assertEquals(loaded.items, refreshing.items)
        assertFalse(refreshing.canUseOfflineSnapshot)
        val failed = refreshing.fail("offline")
        assertEquals(loaded.items, failed.items)
        assertEquals("next", failed.nextCursor)
        assertEquals(PageLoad.Refresh, failed.failedOperation)
        val retried = failed.begin().complete(listOf("c"), null) { it }
        assertEquals(listOf("c"), retried.items)
        assertNull(retried.error)
        assertNull(retried.nextCursor)
    }

    @Test
    fun continuationFailureRetainsRowsAndNeverEnablesOfflineFallback() {
        val loaded = CursorPageState(items = listOf("a"), nextCursor = "next", initialized = true)
        val failed = loaded.begin(append = true).fail("offline")
        assertEquals(PageLoad.Append, failed.failedOperation)
        assertFalse(failed.canUseOfflineSnapshot)
        val retried = failed.begin(append = true).complete(listOf("a", "b"), null) { it }
        assertEquals(listOf("a", "b"), retried.items)
        assertNull(retried.nextCursor)
        val repeated = loaded.begin(append = true).complete(listOf("b"), "next") { it }
        assertEquals(listOf("a"), repeated.items)
        assertNotNull(repeated.error)
    }

    @Test
    fun anEmptySuccessfulCollectionIsStillRetainedOnRefreshFailure() {
        val initial = CursorPageState<String>().begin()
        assertTrue(initial.canUseOfflineSnapshot)
        val loaded = initial.complete(emptyList(), null) { it }
        assertFalse(loaded.begin().canUseOfflineSnapshot)
        assertTrue(loaded.begin().fail("offline").initialized)
    }

    @Test
    fun offlineTransitionReplacesOnlineGroupsRowsAndCursorsTogether() {
        val bucket = FacetBucket(value = "film", count = 2)
        val key = bucket.collectionKey()
        val online = ResourceBrowserState(spec = CollectionSpec(ResourceKind.Sample), facet = CollectionFacet.Type,
            directory = CursorPageState(items = listOf(bucket), nextCursor = "groups", initialized = true),
            groupPages = mapOf(key to CursorPageState(items = listOf(Sample("shared", sampleType = "film")), nextCursor = "rows", initialized = true)),
            expanded = setOf(key))
        val failed = online.copy(directory = online.directory.begin(true).fail("offline"))
        assertEquals(online.groupPages, failed.groupPages)
        assertFalse(failed.offline)
        val snapshot = online.offlineSnapshot(listOf(Sample("assigned", sampleType = "film")))
        assertTrue(snapshot.offline)
        assertEquals(1, snapshot.groups.single().count)
        assertTrue(snapshot.groupPages.isEmpty())
        assertTrue(snapshot.expanded.isEmpty())
        assertNull(snapshot.directory.nextCursor)
        assertNull(snapshot.flat.nextCursor)
    }

    @Test
    fun groupRefreshKeepsExpansionAndDropsOnlyClosedOrRemovedPages() {
        val keep = FacetBucket("film", count = 1)
        val closed = FacetBucket("powder", count = 2)
        val removed = FacetBucket("old", count = 1)
        val original = ResourceBrowserState(facet = CollectionFacet.Type,
            directory = CursorPageState(items = listOf(keep, closed, removed), initialized = true),
            expanded = setOf(keep.collectionKey(), removed.collectionKey()),
            groupPages = listOf(keep, closed, removed).associate { it.collectionKey() to CursorPageState<CrucibleResource>(initialized = true) })
        val refreshed = original.groupsLoaded(CursorPageState(items = listOf(keep, closed), initialized = true), refreshed = true)
        assertEquals(setOf(keep.collectionKey()), refreshed.expanded)
        assertEquals(setOf(keep.collectionKey()), refreshed.groupPages.keys)
        assertTrue(original.copy(offline = true).groupsLoaded(refreshed.directory, true).groupPages.isEmpty())
    }

    @Test
    fun facetEditsRetainUnchangedPagesAndOnlyReplaceAffectedQueries() {
        fun specs(measurement: String) = listOf(CollectionSpec(ResourceKind.Sample),
            CollectionSpec(ResourceKind.Dataset, datasets = DatasetCollectionQuery(measurement = measurement)))
        val initial = FacetSuggestionsState().select(specs("X"))
        assertEquals(9, initial.pages.size)
        val loaded = initial.copy(pages = initial.pages.mapValues { CursorPageState(listOf(FacetBucket("value", count = 1)), "next", initialized = true) })
        val edited = loaded.select(specs("XRD"))
        assertEquals(4, edited.pages.values.count { it.initialized })
        assertEquals(5, edited.pages.values.count { !it.initialized })
        assertEquals(loaded.pages.filterKeys { it.field == CollectionFacet.Measurement }, edited.pages.filterKeys { it.field == CollectionFacet.Measurement })
        val reordered = edited.select(specs("XRD").map { it.copy(sort = ResourceSort.Name, direction = PageDirection.Ascending) })
        assertEquals(edited, reordered)
    }

    @Test
    fun successfulFacetContinuationCannotEraseAnotherFieldsFailure() {
        val initial = FacetSuggestionsState().select(listOf(CollectionSpec(ResourceKind.Sample)))
        val owner = initial.pages.keys.single { it.field == CollectionFacet.Owner }
        val type = initial.pages.keys.single { it.field == CollectionFacet.Type }
        val failed = initial.copy(pages = initial.pages + (owner to CursorPageState<FacetBucket>().begin().fail("offline")))
        val continued = failed.copy(pages = failed.pages + (type to CursorPageState<FacetBucket>(nextCursor = "more", initialized = true)
            .begin(true).complete(listOf(FacetBucket("film", count = 1)), null) { it.value }))
        assertNotNull(continued.error)
        assertEquals(PageLoad.Initial, continued.pages.getValue(owner).failedOperation)
        assertNull(continued.pages.getValue(type).error)
        val recovered = continued.copy(pages = continued.pages + (owner to continued.pages.getValue(owner).begin().complete(emptyList(), null) { it.value }))
        assertNull(recovered.error)
    }

    @Test
    fun unsupportedDatasetFacetsDoNotSuppressSampleSuggestions() {
        val state = FacetSuggestionsState().select(listOf(CollectionSpec(ResourceKind.Sample),
            CollectionSpec(ResourceKind.Dataset, datasets = DatasetCollectionQuery(keyword = "x"))))
        assertEquals(3, state.pages.size)
        assertTrue(state.unsupported)
    }

    @Test
    fun navigationSaversRestoreFiltersSortingAndResourceKind() {
        val scope = object : SaverScope { override fun canBeSaved(value: Any) = true }
        val filters = SearchFilters(projectId = "project", ownerId = "owner", ownerUsername = "user", createdAfter = "2026-11-10",
            modifiedBefore = "2026-11-11", visibility = ResourceVisibility.Private, ownedByMe = true,
            measurement = "XRD", instrumentMfid = "instrument", dataFormat = "hdf5", sampleTypeMissing = true)
        val savedFilters = with(SearchFiltersSaver) { scope.save(filters) }
        assertEquals(filters, SearchFiltersSaver.restore(assertNotNull(savedFilters)))
        val sort = SortState(SortField.ACTIVITY, false)
        val savedSort = with(SortStateSaver) { scope.save(sort) }
        assertEquals(sort, SortStateSaver.restore(assertNotNull(savedSort)))
        val saver = enumStateSaver<ResourceKind>()
        assertEquals(ResourceKind.Sample, saver.restore(assertNotNull(with(saver) { scope.save(ResourceKind.Sample) })))
    }

    @Test
    fun browserTotalComesFromTheServerOrCompleteGroups() {
        val spec = CollectionSpec(ResourceKind.Sample)
        val flat = ResourceBrowserState(spec, flat = CursorPageState<CrucibleResource>(nextCursor = "next", initialized = true).complete(listOf(Sample("a")), "next", total = 40) { it.uniqueId })
        assertEquals(40, flat.total)
        val grouped = ResourceBrowserState(spec, CollectionFacet.Owner, directory = CursorPageState(listOf(FacetBucket("x", count = 3), FacetBucket(null, count = 2)), initialized = true))
        assertEquals(5, grouped.total)
        assertNull(grouped.copy(directory = grouped.directory.copy(nextCursor = "more")).total)
    }
}
