package crucible.lens.data.util

enum class SortField(val label: String) {
    NAME("Name"), MFID("MFID"), DATE("Date"), ACTIVITY("Last activity")
}

data class SortState(
    val field: SortField = SortField.NAME,
    val ascending: Boolean = true
) {
    fun toServerResourceSort(): Pair<String, String>? {
        val sortParam = when (field) {
            SortField.NAME -> "name"
            SortField.DATE -> "created"
            SortField.ACTIVITY -> "updated"
            SortField.MFID -> return null
        }
        val directionParam = if (ascending) "asc" else "desc"
        return sortParam to directionParam
    }
}

fun <T> List<T>.applySortState(
    sortState: SortState,
    name: T.() -> String,
    mfid: T.() -> String,
    date: T.() -> String,
    activity: T.() -> String = date
): List<T> {
    val selector: (T) -> String = when (sortState.field) {
        SortField.NAME -> name
        SortField.MFID -> mfid
        SortField.DATE -> date
        SortField.ACTIVITY -> activity
    }
    return if (sortState.ascending) sortedBy { selector(it) }
           else sortedByDescending { selector(it) }
}
