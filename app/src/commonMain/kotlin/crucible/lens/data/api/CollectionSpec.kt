package crucible.lens.data.api

import crucible.lens.data.model.*
import crucible.lens.data.util.SortField
import crucible.lens.data.util.SortState

enum class ResourceKind(val apiValue: String) { Sample("sample"), Dataset("dataset") }

enum class CollectionFacet(val apiValue: String, val label: String) {
    Type("sample_type", "Type"), Measurement("measurement", "Measurement"),
    Owner("owner", "Owner"), Project("project", "Project"),
    Instrument("instrument", "Instrument"), Format("data_format", "Format"), Session("session", "Session")
}

data class CollectionScope(
    val projectMfid: String? = null,
    val projectScope: ProjectScope = ProjectScope.All,
    val instrumentMfid: String? = null
)

data class CollectionSpec(
    val kind: ResourceKind,
    val samples: SampleCollectionQuery = SampleCollectionQuery(),
    val datasets: DatasetCollectionQuery = DatasetCollectionQuery(),
    val scope: CollectionScope = CollectionScope(),
    val sort: ResourceSort = ResourceSort.Created,
    val direction: PageDirection = PageDirection.Descending
) {
    val supportsFacets: Boolean get() = kind == ResourceKind.Sample ||
        (datasets.keyword == null && datasets.dataType == null && (datasets.instrumentName == null || scope.instrumentMfid != null))
    val resource: ResourceCollectionQuery get() = if (kind == ResourceKind.Sample) samples.resource else datasets.resource
    val sortState: SortState get() = SortState(
        when (sort) { ResourceSort.Name -> SortField.NAME; ResourceSort.Created -> SortField.DATE; ResourceSort.Modified -> SortField.ACTIVITY },
        direction == PageDirection.Ascending
    )

    fun ordered(state: SortState): CollectionSpec = copy(
        sort = when (state.field) {
            SortField.NAME -> ResourceSort.Name
            SortField.DATE -> ResourceSort.Created
            SortField.ACTIVITY -> ResourceSort.Modified
            SortField.MFID -> error("MFID ordering is unavailable for server collections")
        },
        direction = if (state.ascending) PageDirection.Ascending else PageDirection.Descending
    )

    private fun scoped(resource: ResourceCollectionQuery, ordering: Boolean) = resource.copy(
        projectId = if (scope.projectMfid != null) null else resource.projectId,
        projectMfid = scope.projectMfid ?: resource.projectMfid,
        projectScope = if (scope.projectMfid != null) scope.projectScope else resource.projectScope,
        projectMfidIsNull = if (scope.projectMfid != null) null else resource.projectMfidIsNull,
        sort = sort.takeIf { ordering },
        direction = direction.takeIf { ordering }
    )

    fun sampleQuery(facet: CollectionFacet? = null, excludeSelection: Boolean = false): SampleCollectionQuery {
        val query = if (facet != null && excludeSelection) samples.forFacet(SampleFacetField.entries.first { it.apiValue == facet.apiValue }) else samples
        return query.copy(resource = scoped(query.resource, facet == null))
    }

    fun datasetQuery(facet: CollectionFacet? = null, excludeSelection: Boolean = false): DatasetCollectionQuery {
        val query = if (facet != null && excludeSelection) datasets.forFacet(DatasetFacetField.entries.first { it.apiValue == facet.apiValue }) else datasets
        return query.copy(
            resource = scoped(query.resource, facet == null),
            instrumentMfid = scope.instrumentMfid ?: query.instrumentMfid,
            instrumentName = if (scope.instrumentMfid != null) null else query.instrumentName,
            instrumentMfidIsNull = if (scope.instrumentMfid != null) null else query.instrumentMfidIsNull
        )
    }

    fun inBucket(field: CollectionFacet, value: String?): CollectionSpec {
        val missing = true.takeIf { value == null }
        fun ResourceCollectionQuery.selected() = when (field) {
            CollectionFacet.Owner -> copy(ownerId = value, ownerIdIsNull = missing)
            CollectionFacet.Project -> copy(projectId = null, projectMfid = value, projectScope = null, projectMfidIsNull = missing)
            else -> this
        }
        return copy(
            samples = samples.copy(
                resource = samples.resource.selected(),
                sampleType = if (field == CollectionFacet.Type) value else samples.sampleType,
                sampleTypeIsNull = if (field == CollectionFacet.Type) missing else samples.sampleTypeIsNull
            ),
            datasets = when (field) {
                CollectionFacet.Measurement -> datasets.copy(measurement = value, measurementIsNull = missing)
                CollectionFacet.Instrument -> datasets.copy(instrumentMfid = value, instrumentName = null, instrumentMfidIsNull = missing)
                CollectionFacet.Format -> datasets.copy(dataFormat = value, dataFormatIsNull = missing)
                CollectionFacet.Session -> datasets.copy(sessionName = value, sessionNameIsNull = missing)
                else -> datasets
            }.copy(resource = datasets.resource.selected())
        )
    }
}

data class ResourcePage(
    val items: List<CrucibleResource>,
    val nextCursor: String? = null,
    val total: Int? = null
)

fun appendResourcePage(current: ResourcePage, next: ResourcePage): ResourcePage = ResourcePage(
    items = (current.items + next.items).distinctBy { it.uniqueId },
    nextCursor = next.nextCursor,
    total = next.total ?: current.total
)

fun defaultSiblingSpec(resource: CrucibleResource, group: String? = null): CollectionSpec {
    val kind = if (resource is Sample) ResourceKind.Sample else ResourceKind.Dataset
    val projectMfid = when (resource) { is Sample -> resource.project?.uniqueId; is Dataset -> resource.project?.uniqueId }
    val projectId = when (resource) { is Sample -> resource.resolvedProjectId; is Dataset -> resource.resolvedProjectId }
    val base = ResourceCollectionQuery(projectId = projectId, projectScope = ProjectScope.Assigned.takeIf { projectId != null })
    val spec = CollectionSpec(kind, samples = SampleCollectionQuery(resource = base), datasets = DatasetCollectionQuery(resource = base),
        scope = CollectionScope(projectMfid = projectMfid, projectScope = ProjectScope.Assigned))
    val field = when (group) {
        "NONE" -> return spec
        "OWNER" -> CollectionFacet.Owner
        "INSTRUMENT" -> CollectionFacet.Instrument
        "FORMAT" -> CollectionFacet.Format
        "SESSION" -> CollectionFacet.Session
        else -> if (kind == ResourceKind.Sample) CollectionFacet.Type else CollectionFacet.Measurement
    }
    val value = when (field) {
        CollectionFacet.Owner -> when (resource) { is Sample -> resource.owner?.uniqueId ?: resource.ownerOrcid; is Dataset -> resource.owner?.uniqueId ?: resource.ownerOrcid }
        CollectionFacet.Type -> (resource as Sample).sampleType
        CollectionFacet.Measurement -> (resource as Dataset).measurement
        CollectionFacet.Instrument -> (resource as Dataset).instrument?.uniqueId
        CollectionFacet.Format -> (resource as Dataset).dataFormat
        CollectionFacet.Session -> (resource as Dataset).sessionName
        CollectionFacet.Project -> projectMfid
    }
    return spec.inBucket(field, value)
}
