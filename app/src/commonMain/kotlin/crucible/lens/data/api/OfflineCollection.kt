package crucible.lens.data.api

import crucible.lens.data.model.*
import kotlin.time.Instant

fun CrucibleResource.facetValue(field: CollectionFacet): String? = when (field) {
    CollectionFacet.Type -> (this as? Sample)?.sampleType
    CollectionFacet.Measurement -> (this as? Dataset)?.measurement
    CollectionFacet.Owner -> when (this) { is Sample -> owner?.uniqueId ?: ownerOrcid; is Dataset -> owner?.uniqueId ?: ownerOrcid }
    CollectionFacet.Project -> when (this) { is Sample -> project?.uniqueId; is Dataset -> project?.uniqueId }
    CollectionFacet.Instrument -> (this as? Dataset)?.instrument?.uniqueId
    CollectionFacet.Format -> (this as? Dataset)?.dataFormat
    CollectionFacet.Session -> (this as? Dataset)?.sessionName
}

fun offlineCollectionPage(resources: List<CrucibleResource>, spec: CollectionSpec): ResourcePage {
    val samples = spec.sampleQuery()
    val datasets = spec.datasetQuery()
    val query = if (spec.kind == ResourceKind.Sample) samples.resource else datasets.resource
    fun selected(value: String?, selection: String?, missing: Boolean?) =
        (selection == null || value == selection) && (missing == null || (value == null) == missing)
    fun inRange(value: String, lower: String?, upper: String?): Boolean {
        fun instant(text: String?) = text?.let { runCatching { Instant.parse(it) }.getOrNull() }
        val time = instant(value)
        return (lower == null || (time != null && instant(lower)?.let { time >= it } == true)) &&
            (upper == null || (time != null && instant(upper)?.let { time <= it } == true))
    }
    val filtered = resources.filter { resource ->
        val public = when (resource) { is Sample -> resource.isPublic; is Dataset -> resource.isPublic }
        val common = (resource is Sample) == (spec.kind == ResourceKind.Sample) &&
            selected(resource.facetValue(CollectionFacet.Owner), query.ownerId, query.ownerIdIsNull) &&
            (query.visibility == null || (public == true) == (query.visibility == ResourceVisibility.Public)) &&
            inRange(resource.creationTimeOrEmpty(), query.creationTimeGte, query.creationTimeLte) &&
            inRange(when (resource) { is Sample -> resource.modificationTime; is Dataset -> resource.modificationTime }.orEmpty(), query.modificationTimeGte, query.modificationTimeLte)
        common && when (resource) {
            is Sample -> selected(resource.sampleType, samples.sampleType, samples.sampleTypeIsNull)
            is Dataset -> with(datasets) {
                selected(resource.measurement, measurement, measurementIsNull) &&
                    selected(resource.instrument?.uniqueId, instrumentMfid, instrumentMfidIsNull) &&
                    selected(resource.dataFormat, dataFormat, dataFormatIsNull) &&
                    selected(resource.sessionName, sessionName, sessionNameIsNull) &&
                    (instrumentName == null || resource.resolvedInstrumentName == instrumentName) &&
                    (dataType == null || resource.dataType == dataType) &&
                    (keyword == null || resource.name.contains(keyword, ignoreCase = true))
            }
        }
    }
    val sign = if (spec.direction == PageDirection.Ascending) 1 else -1
    fun <T : Comparable<T>> compareNullable(a: T?, b: T?): Int = when {
        a == null && b == null -> 0
        a == null -> 1
        b == null -> -1
        else -> a.compareTo(b) * sign
    }
    fun CrucibleResource.time(modified: Boolean) = runCatching { Instant.parse(if (modified) modificationTimeOrEmpty() else creationTimeOrEmpty()) }.getOrNull()
    fun CrucibleResource.sortName() = when (this) { is Sample -> sampleName; is Dataset -> datasetName }?.lowercase()
    val items = filtered.sortedWith { a, b ->
        val primary = when (spec.sort) {
            ResourceSort.Name -> compareNullable(a.sortName(), b.sortName())
            ResourceSort.Created -> compareNullable(a.time(false), b.time(false))
            ResourceSort.Modified -> compareNullable(a.time(true), b.time(true))
        }
        if (primary == 0) a.uniqueId.compareTo(b.uniqueId) * sign else primary
    }
    return ResourcePage(items, total = items.size)
}

fun offlineFacetBuckets(items: List<CrucibleResource>, field: CollectionFacet): List<FacetBucket> =
    items.groupBy { it.facetValue(field) }.map { (value, resources) ->
        val first = resources.first()
        val owner = when (first) { is Sample -> first.owner; is Dataset -> first.owner }
        val project = when (first) { is Sample -> first.project; is Dataset -> first.project }
        FacetBucket(value = value, count = resources.size,
            owner = owner.takeIf { field == CollectionFacet.Owner },
            project = project.takeIf { field == CollectionFacet.Project },
            instrument = (first as? Dataset)?.instrument.takeIf { field == CollectionFacet.Instrument })
    }.sortedBy { it.displayLabel.lowercase() }
