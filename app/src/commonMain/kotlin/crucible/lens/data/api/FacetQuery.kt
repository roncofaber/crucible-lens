package crucible.lens.data.api

val ResourceKind.facets: List<CollectionFacet>
    get() = if (this == ResourceKind.Sample) listOf(CollectionFacet.Type, CollectionFacet.Owner, CollectionFacet.Project)
    else CollectionFacet.entries.filter { it != CollectionFacet.Type }

fun CollectionSpec.suggestionFacets(): List<CollectionFacet> = kind.facets.filter {
    (it != CollectionFacet.Project || scope.projectMfid == null) &&
        (it != CollectionFacet.Instrument || scope.instrumentMfid == null)
}

data class FacetQuery(val spec: CollectionSpec, val field: CollectionFacet, val byCount: Boolean) {
    companion object {
        fun from(spec: CollectionSpec, field: CollectionFacet, excludeSelection: Boolean): FacetQuery {
            require(field in spec.kind.facets)
            val normalized = if (spec.kind == ResourceKind.Sample) {
                CollectionSpec(spec.kind, samples = spec.sampleQuery(field, excludeSelection))
            } else {
                CollectionSpec(spec.kind, datasets = spec.datasetQuery(field, excludeSelection))
            }
            return FacetQuery(normalized, field, byCount = excludeSelection)
        }
    }
}
