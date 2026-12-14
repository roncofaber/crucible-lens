package crucible.lens.data.repository

import crucible.lens.data.api.CollectionSpec
import crucible.lens.data.api.ResourcePage

data class ResourceSequence(
    val spec: CollectionSpec,
    val page: ResourcePage,
    val previousCursor: String? = null,
    val offline: Boolean = false,
    val fixedResults: Boolean = false
) {
    val label: String get() {
        if (fixedResults) return "Search results"
        val context = when {
            spec.scope.instrumentMfid != null -> "Instrument datasets"
            spec.scope.projectMfid != null || spec.resource.projectId != null || spec.resource.projectMfid != null -> "Project ${spec.kind.apiValue}s"
            else -> "Filtered ${spec.kind.apiValue}s"
        }
        return "$context · ${spec.sortState.field.label} ${if (spec.sortState.ascending) "ascending" else "descending"}"
    }
}

class ResourceSequences(private val repository: CrucibleRepository) {
    private var serial = 0L
    private var epoch = repository.captureCacheEpoch()
    private val sessions = linkedMapOf<String, ResourceSequence>()

    private fun checkScope() {
        if (!repository.isCacheEpochCurrent(epoch)) {
            sessions.clear()
            epoch = repository.captureCacheEpoch()
        }
    }

    fun start(sequence: ResourceSequence): String {
        checkScope()
        val id = (++serial).toString()
        sessions[id] = sequence
        while (sessions.size > 8) sessions.remove(sessions.keys.first())
        return id
    }

    fun get(id: String?): ResourceSequence? {
        checkScope()
        return sessions[id]
    }
}
