package crucible.lens.ui.common

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import crucible.lens.data.util.SortField
import crucible.lens.data.util.SortState
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

val SearchFiltersSaver = Saver<SearchFilters, String>(
    save = { Json.encodeToString(it) },
    restore = { Json.decodeFromString<SearchFilters>(it) }
)

val SortStateSaver = listSaver<SortState, Any>(
    save = { listOf(it.field.name, it.ascending) },
    restore = { SortState(SortField.valueOf(it[0] as String), it[1] as Boolean) }
)

inline fun <reified E : Enum<E>> enumStateSaver(): Saver<E, String> = Saver(
    save = { it.name }, restore = { enumValueOf<E>(it) }
)
