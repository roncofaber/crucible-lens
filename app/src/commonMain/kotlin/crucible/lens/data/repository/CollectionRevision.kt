package crucible.lens.data.repository

import crucible.lens.data.api.ResourceKind

data class CollectionRevision(val epoch: Long = 0, val samples: Long = 0, val datasets: Long = 0) {
    fun forKind(kind: ResourceKind): Long = if (kind == ResourceKind.Sample) samples else datasets

    fun affects(previous: CollectionRevision, kind: ResourceKind?): Boolean =
        epoch != previous.epoch || (kind != null && forKind(kind) != previous.forKind(kind))

    fun changed(kind: ResourceKind? = null): CollectionRevision = copy(
        samples = samples + if (kind != ResourceKind.Dataset) 1 else 0,
        datasets = datasets + if (kind != ResourceKind.Sample) 1 else 0
    )
}
