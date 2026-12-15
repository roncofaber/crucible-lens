package crucible.lens.ui.common

import crucible.lens.data.api.*
import crucible.lens.data.model.CrucibleResource
import crucible.lens.data.model.FacetBucket
import crucible.lens.data.repository.CollectionRevision

typealias CollectionPageState = CursorPageState<CrucibleResource>

val CollectionPageState.page: ResourcePage get() = ResourcePage(items, nextCursor, total)

fun FacetBucket.collectionKey(): String = value?.let { "value:$it" } ?: "missing"

data class ResourceBrowserState(
    val spec: CollectionSpec? = null,
    val facet: CollectionFacet? = null,
    val flat: CollectionPageState = CursorPageState(),
    val directory: CursorPageState<FacetBucket> = CursorPageState(),
    val groupPages: Map<String, CollectionPageState> = emptyMap(),
    val expanded: Set<String> = emptySet(),
    val offline: Boolean = false,
    val needsRefresh: Boolean = false
) {
    val groups: List<FacetBucket> get() = directory.items
    val total: Int? get() = when {
        offline -> flat.items.size
        facet == null || flat.total != null -> flat.total ?: flat.items.size.takeIf { flat.initialized && flat.nextCursor == null }
        directory.initialized && directory.nextCursor == null -> directory.items.sumOf { it.count }
        else -> null
    }
    val isRefreshing: Boolean get() = flat.isRefreshing || directory.isRefreshing || groupPages.values.any { it.isRefreshing }

    fun cancelLoads(): ResourceBrowserState = copy(flat = flat.cancel(), directory = directory.cancel(), groupPages = groupPages.mapValues { it.value.cancel() })

    fun invalidate(previous: CollectionRevision, current: CollectionRevision): ResourceBrowserState = when {
        !current.affects(previous, spec?.kind) -> this
        current.epoch != previous.epoch -> ResourceBrowserState(spec = spec, facet = facet, needsRefresh = true)
        else -> cancelLoads().copy(needsRefresh = true)
    }

    fun groupsLoaded(page: CursorPageState<FacetBucket>, refreshed: Boolean = false): ResourceBrowserState {
        val keys = page.items.map { it.collectionKey() }.toSet()
        return copy(directory = page, offline = false, expanded = expanded.intersect(keys),
            groupPages = if (offline) emptyMap() else groupPages.filterKeys { it in keys && (!refreshed || it in expanded) })
    }

    fun offlineSnapshot(rows: List<CrucibleResource>): ResourceBrowserState = copy(
        offline = true,
        flat = CursorPageState(items = rows, initialized = true),
        directory = CursorPageState(items = facet?.let { offlineFacetBuckets(rows, it) }.orEmpty(), initialized = true),
        groupPages = emptyMap(), expanded = emptySet()
    )
}
