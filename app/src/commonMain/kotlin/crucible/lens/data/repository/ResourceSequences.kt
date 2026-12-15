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
    /** "12 / 340" from the server's total; the position is known only when the loaded window reaches either end. */
    fun counterText(index: Int): String? {
        val loaded = page.items.size
        if (index !in 0 until loaded) return null
        val total = page.total ?: loaded.takeIf { previousCursor == null && page.nextCursor == null }
        val position = when {
            previousCursor == null -> index + 1
            page.nextCursor == null && total != null -> total - (loaded - 1 - index)
            else -> null
        }
        return when {
            position != null && total != null -> "$position / $total"
            total != null -> "$total in total"
            else -> "${index + 1} / $loaded+"
        }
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
