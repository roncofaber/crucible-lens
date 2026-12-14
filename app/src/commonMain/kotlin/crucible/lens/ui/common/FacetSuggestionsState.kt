package crucible.lens.ui.common

import crucible.lens.data.api.*
import crucible.lens.data.model.FacetBucket
import crucible.lens.data.repository.CollectionRevision

data class FacetSuggestionsState(
    val pages: Map<FacetQuery, CursorPageState<FacetBucket>> = emptyMap(),
    val unsupported: Boolean = false
) {
    val loading: Boolean get() = pages.values.any { it.loading || (!it.initialized && it.error == null) }
    val hasMore: Boolean get() = pages.values.any { it.canAppend }
    val error: String? get() = when {
        unsupported -> "Some filter suggestions are unavailable with keyword, data type, or unresolved instrument-name filters."
        pages.values.any { it.error != null } -> "Some filter values could not be loaded"
        else -> null
    }
    val suggestions: FacetSuggestions get() {
        fun values(field: CollectionFacet) = normalizeFacetBuckets(pages.filterKeys { it.field == field }.values.flatMap { it.items })
        return FacetSuggestions(projects = values(CollectionFacet.Project), owners = values(CollectionFacet.Owner),
            instruments = values(CollectionFacet.Instrument), measurements = values(CollectionFacet.Measurement),
            dataFormats = values(CollectionFacet.Format), sessionNames = values(CollectionFacet.Session), sampleTypes = values(CollectionFacet.Type))
    }

    fun cancelLoads(): FacetSuggestionsState = copy(pages = pages.mapValues { (_, page) -> page.cancel() })

    fun invalidate(previous: CollectionRevision, current: CollectionRevision): FacetSuggestionsState = copy(
        pages = pages.mapValues { (key, page) -> if (current.affects(previous, key.spec.kind)) CursorPageState() else page }
    )

    fun select(specs: List<CollectionSpec>): FacetSuggestionsState {
        val keys = specs.filter { it.supportsFacets }.flatMap { spec -> spec.suggestionFacets().map { FacetQuery.from(spec, it, true) } }.distinct()
        return copy(pages = keys.associateWith { pages[it] ?: CursorPageState() }, unsupported = specs.any { !it.supportsFacets })
    }
}
