@file:OptIn(ExperimentalMaterial3Api::class)
package crucible.lens.ui.common
import androidx.compose.material3.ExperimentalMaterial3Api
import crucible.lens.ui.common.AppIcon
import crucible.lens.ui.common.AppIconToken
import crucible.lens.ui.common.AppIcons

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import crucible.lens.data.api.ApiClient
import crucible.lens.data.api.DatasetCollectionQuery
import crucible.lens.data.api.PageDirection
import crucible.lens.data.api.ResourceAffiliation
import crucible.lens.data.api.ResourceCollectionQuery
import crucible.lens.data.api.ResourceVisibility
import crucible.lens.data.api.SampleCollectionQuery
import crucible.lens.data.model.FacetBucket
import crucible.lens.data.model.User
import crucible.lens.data.util.SortState
import crucible.lens.data.util.isMfidReference
import crucible.lens.data.util.toUtcQueryTimestamp
import crucible.lens.data.util.userDisplayName
import org.koin.compose.koinInject

@kotlinx.serialization.Serializable
data class SearchFilters(
    val projectId: String = "",
    val ownerId: String = "",
    val ownerUsername: String = "",
    val createdAfter: String = "",
    val createdBefore: String = "",
    val modifiedAfter: String = "",
    val modifiedBefore: String = "",
    val visibility: ResourceVisibility? = null,
    val ownedByMe: Boolean = false,
    val projectMissing: Boolean = false,
    // Dataset-specific
    val measurement: String = "",
    val instrumentName: String = "",
    val instrumentMfid: String = "",
    val dataFormat: String = "",
    val sessionName: String = "",
    val keyword: String = "",
    val dataType: String = "",
    val measurementMissing: Boolean = false,
    val instrumentMissing: Boolean = false,
    val dataFormatMissing: Boolean = false,
    val sessionNameMissing: Boolean = false,
    // Sample-specific
    val sampleType: String = "",
    val sampleTypeMissing: Boolean = false
) {
    val isActive: Boolean get() = activeCount > 0
    val activeCount: Int get() = listOf(
        projectId, ownerId, createdAfter, createdBefore, modifiedAfter, modifiedBefore,
        measurement, instrumentMfid, dataFormat, sessionName, keyword, dataType, sampleType
    ).count { it.isNotBlank() } + listOf(
        ownedByMe, projectMissing, measurementMissing, instrumentMissing,
        dataFormatMissing, sessionNameMissing, sampleTypeMissing
    ).count { it } + if (visibility == null) 0 else 1
}

fun SearchFilters.toResourceCollectionQuery(sortState: SortState? = null): ResourceCollectionQuery {
    val serverSort = sortState?.toServerResourceSort()
    val direction = when (serverSort?.second) {
        "asc" -> PageDirection.Ascending
        "desc" -> PageDirection.Descending
        else -> null
    }
    return ResourceCollectionQuery(
        projectId = projectId.takeIf { it.isNotBlank() && !isMfidReference(it) },
        projectMfid = projectId.takeIf(::isMfidReference),
        ownerId = ownerId.ifBlank { null },
        creationTimeGte = toUtcQueryTimestamp(createdAfter),
        creationTimeLte = toUtcQueryTimestamp(createdBefore),
        modificationTimeGte = toUtcQueryTimestamp(modifiedAfter),
        modificationTimeLte = toUtcQueryTimestamp(modifiedBefore),
        visibility = visibility,
        affiliation = ResourceAffiliation.Owner.takeIf { ownedByMe },
        projectMfidIsNull = projectMissing.takeIf { it },
        sort = serverSort?.first?.let { value -> crucible.lens.data.api.ResourceSort.entries.first { it.apiValue == value } },
        direction = direction
    )
}

fun SearchFilters.toDatasetCollectionQuery(
    instrumentMfid: String? = null,
    sortState: SortState? = null
): DatasetCollectionQuery = DatasetCollectionQuery(
    resource = toResourceCollectionQuery(sortState),
    measurement = measurement.ifBlank { null },
    instrumentMfid = instrumentMfid?.ifBlank { null } ?: this.instrumentMfid.ifBlank { null },
    dataFormat = dataFormat.ifBlank { null },
    sessionName = sessionName.ifBlank { null },
    keyword = keyword.ifBlank { null },
    dataType = dataType.ifBlank { null },
    measurementIsNull = measurementMissing.takeIf { it },
    instrumentMfidIsNull = if (instrumentMfid.isNullOrBlank() && this.instrumentMfid.isBlank()) instrumentMissing.takeIf { it } else null,
    dataFormatIsNull = dataFormatMissing.takeIf { it },
    sessionNameIsNull = sessionNameMissing.takeIf { it }
)

fun SearchFilters.toSampleCollectionQuery(
    sortState: SortState? = null
): SampleCollectionQuery = SampleCollectionQuery(
    resource = toResourceCollectionQuery(sortState),
    sampleType = sampleType.ifBlank { null },
    sampleTypeIsNull = sampleTypeMissing.takeIf { it }
)

data class FacetSuggestions(
    val projects: List<FacetBucket> = emptyList(),
    val owners: List<FacetBucket> = emptyList(),
    val instruments: List<FacetBucket> = emptyList(),
    val measurements: List<FacetBucket> = emptyList(),
    val dataFormats: List<FacetBucket> = emptyList(),
    val sessionNames: List<FacetBucket> = emptyList(),
    val sampleTypes: List<FacetBucket> = emptyList()
)

@Composable
fun FilterSheet(
    filters: SearchFilters,
    suggestions: FacetSuggestions = FacetSuggestions(),
    suggestionsError: String? = null,
    onRetrySuggestions: () -> Unit = {},
    onFiltersChanged: (SearchFilters) -> Unit = {},
    datasetOnly: Boolean = false,
    hideProjectFilter: Boolean = false,
    hideInstrumentFilter: Boolean = false,
    hasMoreSuggestions: Boolean = false,
    suggestionsLoading: Boolean = false,
    onMoreSuggestions: () -> Unit = {},
    onApply: (SearchFilters) -> Unit,
    onDismiss: () -> Unit
) {
    var local by rememberSaveable(filters, stateSaver = SearchFiltersSaver) { mutableStateOf(filters) }
    var moreExpanded by rememberSaveable { mutableStateOf(filters.modifiedAfter.isNotBlank() || filters.modifiedBefore.isNotBlank() || filters.keyword.isNotBlank() || filters.dataType.isNotBlank()) }
    LaunchedEffect(local) {
        onFiltersChanged(local)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Filters", style = MaterialTheme.typography.titleLarge)
                if (local.isActive) {
                    TextButton(onClick = { local = SearchFilters() }) { Text("Clear all") }
                }
            }

            // ── Common ────────────────────────────────────────────────────────
            Text("Common", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary)

            if (!hideProjectFilter) {
                FacetSuggestionField(
                    value = local.projectId,
                    onValueChange = { local = local.copy(projectId = it, projectMissing = false) },
                    suggestions = suggestions.projects,
                    label = "Project ID",
                    icon = AppIcons.Project,
                    noneLabel = "No project",
                    missing = local.projectMissing,
                    onMissingChange = { local = local.copy(projectMissing = it, projectId = "") }
                )
            }
            OwnerPickerField(
                ownerId = local.ownerId,
                ownerUsername = local.ownerUsername,
                suggestions = suggestions.owners,
                onOwnerSelected = { user ->
                    local = local.copy(
                        ownerId = user.uniqueId ?: "",
                        ownerUsername = user.username ?: user.uniqueId ?: "",
                        ownedByMe = false
                    )
                },
                onOwnerCleared = { local = local.copy(ownerId = "", ownerUsername = "") }
            )
            FilterChip(
                selected = local.ownedByMe,
                onClick = { local = local.copy(ownedByMe = !local.ownedByMe, ownerId = "", ownerUsername = "") },
                label = { Text("Owned by me") },
                leadingIcon = if (local.ownedByMe) {{ AppIcon(AppIcons.Check, modifier = Modifier.size(18.dp)) }} else null
            )
            Text("Visibility", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    null to "All",
                    ResourceVisibility.Public to "Public",
                    ResourceVisibility.Private to "Private"
                ).forEach { (value, label) ->
                    FilterChip(
                        selected = local.visibility == value,
                        onClick = { local = local.copy(visibility = value) },
                        label = { Text(label) }
                    )
                }
            }
            DateTimePickerField(
                value = local.createdAfter,
                onValueChange = { local = local.copy(createdAfter = it) },
                label = "Created after",
                modifier = Modifier.fillMaxWidth(),
                onClear = { local = local.copy(createdAfter = "") }
            )
            DateTimePickerField(
                value = local.createdBefore,
                onValueChange = { local = local.copy(createdBefore = it) },
                label = "Created before",
                modifier = Modifier.fillMaxWidth(),
                onClear = { local = local.copy(createdBefore = "") }
            )

            HorizontalDivider()

            // ── Datasets ──────────────────────────────────────────────────────
            Text("Datasets", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary)

            FacetSuggestionField(
                value = local.measurement,
                onValueChange = { local = local.copy(measurement = it, measurementMissing = false) },
                suggestions = suggestions.measurements,
                label = "Measurement",
                icon = AppIcons.Sample,
                noneLabel = "No measurement",
                missing = local.measurementMissing,
                onMissingChange = { local = local.copy(measurementMissing = it, measurement = "") }
            )
            if (!hideInstrumentFilter) {
                if (!local.instrumentMissing) InstrumentPickerField(
                    value = local.instrumentName,
                    onValueChange = { local = local.copy(instrumentName = it, instrumentMissing = false) },
                    onInstrumentSelected = { local = local.copy(instrumentMfid = it?.uniqueId.orEmpty()) },
                    modifier = Modifier.fillMaxWidth()
                )
                if (local.instrumentName.isBlank()) {
                    val topInstruments = remember(suggestions.instruments) {
                        suggestions.instruments
                            .filter { !it.value.isNullOrBlank() || !it.instrument?.instrumentName.isNullOrBlank() }
                            .sortedByDescending { it.count }
                            .take(8)
                    }
                    Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = local.instrumentMissing,
                                onClick = { local = local.copy(instrumentMissing = !local.instrumentMissing, instrumentName = "", instrumentMfid = "") },
                                label = { Text("No instrument") },
                                leadingIcon = if (local.instrumentMissing) {{ AppIcon(AppIcons.Check, modifier = Modifier.size(18.dp)) }} else null
                            )
                            if (!local.instrumentMissing) topInstruments.forEach { bucket ->
                                val targetName = bucket.instrument?.instrumentName?.takeIf { it.isNotBlank() }
                                    ?: bucket.displayLabel
                                SuggestionChip(
                                    onClick = {
                                        local = local.copy(instrumentName = targetName, instrumentMfid = bucket.value.orEmpty(), instrumentMissing = false)
                                    },
                                    label = {
                                        Text(
                                            if (bucket.count > 0) "${bucket.displayLabel} (${bucket.count})"
                                            else bucket.displayLabel
                                        )
                                    }
                                )
                            }
                        }
                }
            }
            FacetSuggestionField(
                value = local.dataFormat,
                onValueChange = { local = local.copy(dataFormat = it, dataFormatMissing = false) },
                suggestions = suggestions.dataFormats,
                label = "Data format",
                icon = AppIcons.DataFormat,
                noneLabel = "No data format",
                missing = local.dataFormatMissing,
                onMissingChange = { local = local.copy(dataFormatMissing = it, dataFormat = "") }
            )
            FacetSuggestionField(
                value = local.sessionName,
                onValueChange = { local = local.copy(sessionName = it, sessionNameMissing = false) },
                suggestions = suggestions.sessionNames,
                label = "Session name",
                icon = AppIcons.Tag,
                noneLabel = "No session name",
                missing = local.sessionNameMissing,
                onMissingChange = { local = local.copy(sessionNameMissing = it, sessionName = "") }
            )

            if (!datasetOnly) {
                HorizontalDivider()

                // ── Samples ───────────────────────────────────────────────────
                Text("Samples", style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary)

                FacetSuggestionField(
                    value = local.sampleType,
                    onValueChange = { local = local.copy(sampleType = it, sampleTypeMissing = false) },
                    suggestions = suggestions.sampleTypes,
                    label = "Sample type",
                    icon = AppIcons.Category,
                    noneLabel = "No sample type",
                    missing = local.sampleTypeMissing,
                    onMissingChange = { local = local.copy(sampleTypeMissing = it, sampleType = "") }
                )
            }

            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth().clickable { moreExpanded = !moreExpanded }.padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("More filters", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                ExpandChevron(expanded = moreExpanded)
            }
            if (moreExpanded) {
            DateTimePickerField(value = local.modifiedAfter, onValueChange = { local = local.copy(modifiedAfter = it) }, label = "Modified after",
                modifier = Modifier.fillMaxWidth(), onClear = { local = local.copy(modifiedAfter = "") })
            DateTimePickerField(value = local.modifiedBefore, onValueChange = { local = local.copy(modifiedBefore = it) }, label = "Modified before",
                modifier = Modifier.fillMaxWidth(), onClear = { local = local.copy(modifiedBefore = "") })
            OutlinedTextField(
                value = local.keyword,
                onValueChange = { local = local.copy(keyword = it) },
                label = { Text("Keyword") },
                leadingIcon = { AppIcon(AppIcons.Tag, modifier = Modifier.size(20.dp)) },
                trailingIcon = if (local.keyword.isNotEmpty()) {
                    {
                        IconButton(onClick = { local = local.copy(keyword = "") }) {
                            AppIcon(AppIcons.ClearInput)
                        }
                    }
                } else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = local.dataType,
                onValueChange = { local = local.copy(dataType = it) },
                label = { Text("Data type") },
                leadingIcon = { AppIcon(AppIcons.Category, modifier = Modifier.size(20.dp)) },
                trailingIcon = if (local.dataType.isNotEmpty()) {
                    {
                        IconButton(onClick = { local = local.copy(dataType = "") }) {
                            AppIcon(AppIcons.ClearInput)
                        }
                    }
                } else null,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            }

            if (hasMoreSuggestions || suggestionsLoading) {
                TextButton(onClick = onMoreSuggestions, enabled = !suggestionsLoading) {
                    Text(if (suggestionsLoading) "Loading filter values…" else "Load more filter values")
                }
            }
            if (suggestionsError != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        suggestionsError,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                    TextButton(onClick = onRetrySuggestions) { Text("Retry") }
                }
            }

            // ── Apply ─────────────────────────────────────────────────────────
            Button(
                onClick = {
                    onApply(if (local.instrumentMfid.isBlank()) local.copy(instrumentName = "") else local)
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                AppIcon(AppIcons.Filter, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (local.isActive) "Apply ${local.activeCount} filter${if (local.activeCount > 1) "s" else ""}" else "Apply")
            }
        }
    }
}

@Composable
private fun OwnerPickerField(
    ownerId: String,
    ownerUsername: String,
    suggestions: List<FacetBucket> = emptyList(),
    onOwnerSelected: (User) -> Unit,
    onOwnerCleared: () -> Unit
) {
    // Seeded from ownerUsername (not "") so reopening the sheet with a previous pick starts the
    // field already showing that value - the search this triggers on mount re-resolves it to the
    // resolved field within one debounce window, rather than needing a separate "already
    // resolved" branch.
    var query by remember { mutableStateOf(ownerUsername) }
    val apiClient = koinInject<ApiClient>()

    val liveSearch = rememberDebouncedSearchState<User>(query = query) { q ->
        apiClient.service.searchUsers(q)
    }
    // Selecting a user changes `query` to their own exact username, which would otherwise
    // retrigger rememberDebouncedSearchState's LaunchedEffect(query) and briefly flip the field
    // back to searching before the redundant re-search confirms the same match again - visible as
    // a flash between the resolved and editable renderings. Pinning the pick locally skips that
    // pointless re-search entirely instead of just animating over the flash.
    var pinned by remember { mutableStateOf<User?>(null) }
    LaunchedEffect(ownerId, ownerUsername) {
        if (ownerId.isBlank() && ownerUsername.isBlank()) {
            pinned = null
            query = ""
        }
    }
    val pinnedKey = pinned?.let { it.username?.takeIf { u -> u.isNotBlank() } ?: it.uniqueId }
    val isPinned = !pinnedKey.isNullOrBlank() && pinnedKey == query
    val results = if (isPinned) listOf(pinned!!) else liveSearch.results
    val isSearching = if (isPinned) false else liveSearch.isSearching
    SearchPickerField(
        query = query,
        onQueryChange = {
            pinned = null
            query = it
            if (ownerId.isNotBlank()) onOwnerCleared()
        },
        isSearching = isSearching,
        results = results,
        onSelect = { user ->
            pinned = user
            query = user.username?.takeIf { it.isNotBlank() } ?: user.uniqueId.orEmpty()
            onOwnerSelected(user)
        },
        label = "Owner",
        searchError = liveSearch.error.takeUnless { isPinned },
        onRetrySearch = liveSearch.retry,
        leadingIcon = AppIcons.Search,
        modifier = Modifier.fillMaxWidth(),
        resolution = ResolvedPicker(
            keyOf = { it.username?.takeIf { u -> u.isNotBlank() } ?: it.uniqueId },
            resolvedLabel = { userDisplayName(it) },
            onClear = { pinned = null; query = ""; onOwnerCleared() },
            resolvedLeading = { user -> UserChipLeading(user) }
        ),
        itemContent = { user -> UserPickerItemContent(user) }
    )
    if (ownerId.isBlank() && suggestions.isNotEmpty()) {
        val topOwners = remember(suggestions) {
            suggestions
                .filter { !it.value.isNullOrBlank() || !it.owner?.uniqueId.isNullOrBlank() }
                .sortedByDescending { it.count }
                .take(8)
        }
        if (topOwners.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                topOwners.forEach { bucket ->
                    val user = bucket.owner ?: User(
                        uniqueId = bucket.value,
                        username = bucket.secondaryLabel?.removePrefix("@") ?: bucket.value,
                        firstName = bucket.label
                    )
                    SuggestionChip(
                        onClick = {
                            pinned = user
                            query = user.username?.takeIf { it.isNotBlank() } ?: user.uniqueId.orEmpty()
                            onOwnerSelected(user)
                        },
                        label = {
                            Text(
                                if (bucket.count > 0) "${bucket.displayLabel} (${bucket.count})"
                                else bucket.displayLabel
                            )
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun FacetSuggestionField(
    value: String,
    onValueChange: (String) -> Unit,
    suggestions: List<FacetBucket>,
    label: String,
    icon: AppIconToken,
    noneLabel: String,
    missing: Boolean,
    onMissingChange: (Boolean) -> Unit
) {
    if (missing) {
        OutlinedTextField(
            value = noneLabel,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            leadingIcon = { AppIcon(icon, modifier = Modifier.size(20.dp)) },
            trailingIcon = { IconButton(onClick = { onMissingChange(false) }) { AppIcon(AppIcons.ClearInput) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        return
    }
    val none = remember(suggestions, noneLabel) {
        FacetBucket(value = null, label = noneLabel, count = suggestions.firstOrNull { it.value == null }?.count ?: 0)
    }
    val matches = remember(value, suggestions, none) {
        listOfNotNull(none.takeIf { value.isBlank() || noneLabel.contains(value, ignoreCase = true) }) + suggestions
        suggestions
            .filter { bucket ->
                val bucketValue = bucket.value?.takeIf { it.isNotBlank() } ?: return@filter false
                value.isBlank() ||
                    bucketValue.contains(value, ignoreCase = true) ||
                    bucket.displayLabel.contains(value, ignoreCase = true) ||
                    (bucket.secondaryLabel?.contains(value, ignoreCase = true) == true)
            }
            .take(20)
    }
    SearchPickerField(
        query = value,
        onQueryChange = onValueChange,
        isSearching = false,
        results = matches,
        onSelect = { if (it.value == null) onMissingChange(true) else onValueChange(it.value) },
        label = label,
        leadingIcon = icon,
        reopenOnFocus = true,
        modifier = Modifier.fillMaxWidth(),
        itemContent = { bucket ->
            val primary = bucket.displayLabel
            val secondary = bucket.secondaryLabel?.takeIf { it.isNotBlank() && it != primary }
                ?: bucket.value?.takeIf { it.isNotBlank() && it != primary }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(primary, style = MaterialTheme.typography.bodyMedium)
                    if (secondary != null) {
                        Text(
                            secondary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (bucket.count > 0) {
                    Text(
                        bucket.count.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 12.dp)
                    )
                }
            }
        }
    )
}
