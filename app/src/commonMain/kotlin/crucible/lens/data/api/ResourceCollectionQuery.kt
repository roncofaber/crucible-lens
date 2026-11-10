package crucible.lens.data.api

import crucible.lens.data.model.DatasetFacetField
import crucible.lens.data.model.FacetBucket
import crucible.lens.data.model.ProjectScope
import crucible.lens.data.model.SampleFacetField

enum class ResourceVisibility(val apiValue: String) {
    Public("public"),
    Private("private")
}

enum class ResourceAffiliation(val apiValue: String) {
    Owner("owner")
}

enum class PageDirection(val apiValue: String) {
    Ascending("asc"),
    Descending("desc")
}

data class ResourceCollectionQuery(
    val projectId: String? = null,
    val projectMfid: String? = null,
    val projectScope: ProjectScope? = null,
    val ownerId: String? = null,
    val creationTimeGte: String? = null,
    val creationTimeLte: String? = null,
    val visibility: ResourceVisibility? = null,
    val affiliation: ResourceAffiliation? = null,
    val projectMfidIsNull: Boolean? = null,
    val sort: String? = null,
    val direction: PageDirection? = null
)

data class SampleCollectionQuery(
    val resource: ResourceCollectionQuery = ResourceCollectionQuery(),
    val sampleType: String? = null,
    val sampleTypeIsNull: Boolean? = null
) {
    fun forFacet(field: SampleFacetField): SampleCollectionQuery {
        val baseResource = resource.copy(sort = null, direction = null)
        return when (field) {
            SampleFacetField.SampleType -> copy(resource = baseResource, sampleType = null, sampleTypeIsNull = null)
            SampleFacetField.Owner -> copy(resource = baseResource.copy(ownerId = null, affiliation = null))
            SampleFacetField.Project -> copy(
                resource = baseResource.copy(
                    projectId = null,
                    projectMfid = null,
                    projectScope = null,
                    projectMfidIsNull = null
                )
            )
        }
    }
}

data class DatasetCollectionQuery(
    val resource: ResourceCollectionQuery = ResourceCollectionQuery(),
    val measurement: String? = null,
    val instrumentMfid: String? = null,
    val instrumentName: String? = null,
    val dataFormat: String? = null,
    val sessionName: String? = null,
    val keyword: String? = null,
    val dataType: String? = null,
    val measurementIsNull: Boolean? = null,
    val instrumentMfidIsNull: Boolean? = null,
    val dataFormatIsNull: Boolean? = null,
    val sessionNameIsNull: Boolean? = null
) {
    fun forFacet(field: DatasetFacetField): DatasetCollectionQuery {
        val baseResource = resource.copy(sort = null, direction = null)
        return when (field) {
            DatasetFacetField.Session -> copy(resource = baseResource, sessionName = null, sessionNameIsNull = null)
            DatasetFacetField.Measurement -> copy(resource = baseResource, measurement = null, measurementIsNull = null)
            DatasetFacetField.DataFormat -> copy(resource = baseResource, dataFormat = null, dataFormatIsNull = null)
            DatasetFacetField.Owner -> copy(resource = baseResource.copy(ownerId = null, affiliation = null))
            DatasetFacetField.Instrument -> copy(
                resource = baseResource,
                instrumentMfid = null,
                instrumentName = null,
                instrumentMfidIsNull = null
            )
            DatasetFacetField.Project -> copy(
                resource = baseResource.copy(
                    projectId = null,
                    projectMfid = null,
                    projectScope = null,
                    projectMfidIsNull = null
                )
            )
        }
    }
}

fun normalizeFacetBuckets(buckets: List<FacetBucket>): List<FacetBucket> =
    buckets
        .filter { !it.value.isNullOrBlank() && it.count > 0 }
        .groupBy { it.value!!.trim() }
        .map { (value, group) ->
            val first = group.first()
            FacetBucket(
                value = value,
                label = group.firstNotNullOfOrNull { it.label?.takeIf(String::isNotBlank) } ?: first.label,
                secondaryLabel = group.firstNotNullOfOrNull { it.secondaryLabel?.takeIf(String::isNotBlank) } ?: first.secondaryLabel,
                count = group.sumOf { it.count },
                owner = group.firstNotNullOfOrNull { it.owner },
                instrument = group.firstNotNullOfOrNull { it.instrument },
                project = group.firstNotNullOfOrNull { it.project }
            )
        }
        .sortedBy { it.displayLabel.lowercase() }

data class SampleSiblingQuery(
    val anchorMfid: String,
    val projectId: String,
    val direction: PageDirection,
    val sampleType: String? = null,
    val ownerId: String? = null,
    val limit: Int = 40
)

data class DatasetSiblingQuery(
    val anchorMfid: String,
    val projectId: String,
    val direction: PageDirection,
    val measurement: String? = null,
    val instrumentMfid: String? = null,
    val instrumentName: String? = null,
    val dataFormat: String? = null,
    val sessionName: String? = null,
    val ownerId: String? = null,
    val limit: Int = 40
)
