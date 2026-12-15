package crucible.lens.ui.common

enum class PageLoad { Initial, Refresh, Append }

data class CursorPageState<T>(
    val items: List<T> = emptyList(),
    val nextCursor: String? = null,
    val total: Int? = null,
    val initialized: Boolean = false,
    val operation: PageLoad? = null,
    val error: String? = null,
    val failedOperation: PageLoad? = null
) {
    val loading: Boolean get() = operation != null
    val isRefreshing: Boolean get() = operation == PageLoad.Refresh
    val canAppend: Boolean get() = initialized && nextCursor != null && !loading && error == null
    val canUseOfflineSnapshot: Boolean get() = !initialized && operation != PageLoad.Append

    fun begin(append: Boolean = false): CursorPageState<T> = copy(
        operation = if (append) PageLoad.Append else if (initialized) PageLoad.Refresh else PageLoad.Initial,
        error = null, failedOperation = null
    )

    fun complete(rows: List<T>, cursor: String?, total: Int? = null, key: (T) -> Any?): CursorPageState<T> {
        if (operation == PageLoad.Append && cursor != null && cursor == nextCursor) {
            return fail("Could not load more. Pull to refresh.")
        }
        return CursorPageState(
            items = ((if (operation == PageLoad.Append) items else emptyList()) + rows).distinctBy(key),
            nextCursor = cursor, total = total ?: this.total.takeIf { operation == PageLoad.Append }, initialized = true
        )
    }

    fun fail(message: String): CursorPageState<T> = copy(
        operation = null, error = message, failedOperation = operation ?: failedOperation ?: PageLoad.Initial
    )

    fun cancel(): CursorPageState<T> = copy(operation = null)
}
