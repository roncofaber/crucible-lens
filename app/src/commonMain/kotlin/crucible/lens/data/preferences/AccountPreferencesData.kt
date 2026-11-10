package crucible.lens.data.preferences

import crucible.lens.data.model.RecentResourceRead
import crucible.lens.data.model.User
import crucible.lens.data.util.PlatformCrypto
import crucible.lens.data.util.parseIsoEpochMillis
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

@Serializable
internal data class AccountPreferencesData(
    val lastVisitedResource: String? = null,
    val lastVisitedResourceName: String? = null,
    val pinnedProjects: Set<String> = emptySet(),
    val archivedProjects: Set<String> = emptySet(),
    val syncedProjects: Set<String> = emptySet(),
    val syncSetupComplete: Boolean = false,
    val pinnedInstruments: Set<String> = emptySet(),
    val hiddenInstruments: Set<String> = emptySet(),
    val userOrcid: String? = null,
    val userProfile: User? = null,
    val resourceHistory: List<HistoryItem> = emptyList(),
    val recordRecentResources: Boolean = true,
    val preferencesEtag: String? = null
)

data class SyncedAccountPreferences(
    val pinnedProjects: Set<String>? = null,
    val archivedProjects: Set<String>? = null,
    val recordRecentResources: Boolean? = null,
    val pinnedInstruments: Set<String>? = null,
    val hiddenInstruments: Set<String>? = null
)

fun RecentResourceRead.toHistoryItem(): HistoryItem = HistoryItem(
    uuid = resourceMfid,
    name = name?.takeIf { it.isNotBlank() } ?: resourceMfid,
    timestamp = parseIsoEpochMillis(viewedAt) ?: 0L,
    resourceType = resourceType.takeIf { it.isNotBlank() },
    projectId = projectId?.takeIf { it.isNotBlank() }
)

fun mergeHistoryItems(
    local: List<HistoryItem>,
    remote: List<HistoryItem>,
    maxItems: Int = AppPreferences.MAX_HISTORY_ITEMS
): List<HistoryItem> {
    val byUuid = linkedMapOf<String, HistoryItem>()
    for (item in local) {
        if (item.uuid.isBlank()) continue
        byUuid[item.uuid] = item
    }
    for (remoteItem in remote) {
        if (remoteItem.uuid.isBlank()) continue
        val existing = byUuid[remoteItem.uuid]
        byUuid[remoteItem.uuid] = if (existing == null) {
            remoteItem
        } else {
            val remoteName = remoteItem.name.takeIf { it.isNotBlank() && it != remoteItem.uuid }
            val existingName = existing.name.takeIf { it.isNotBlank() && it != existing.uuid }
            HistoryItem(
                uuid = remoteItem.uuid,
                name = remoteName ?: existingName ?: remoteItem.name.ifBlank { existing.name },
                timestamp = maxOf(existing.timestamp, remoteItem.timestamp),
                resourceType = remoteItem.resourceType?.takeIf { it.isNotBlank() } ?: existing.resourceType,
                projectId = remoteItem.projectId?.takeIf { it.isNotBlank() } ?: existing.projectId
            )
        }
    }
    return byUuid.values
        .sortedByDescending { it.timestamp }
        .take(maxItems)
}

internal fun AccountPreferencesData.withUpdatedHistory(history: List<HistoryItem>): AccountPreferencesData {
    val latest = history.firstOrNull()
    return copy(
        resourceHistory = history,
        lastVisitedResource = latest?.uuid,
        lastVisitedResourceName = latest?.name
    )
}

internal fun AccountPreferencesData.withSyncedPreferences(
    preferences: SyncedAccountPreferences,
    etag: String
): AccountPreferencesData = copy(
    pinnedProjects = preferences.pinnedProjects ?: pinnedProjects,
    archivedProjects = preferences.archivedProjects ?: archivedProjects,
    recordRecentResources = preferences.recordRecentResources ?: recordRecentResources,
    pinnedInstruments = preferences.pinnedInstruments ?: pinnedInstruments,
    hiddenInstruments = preferences.hiddenInstruments ?: hiddenInstruments,
    preferencesEtag = etag
)

fun parseSyncedAccountPreferences(preferences: JsonObject): SyncedAccountPreferences {
    fun JsonObject.readStringSet(key: String): Set<String>? {
        val array = this[key] as? JsonArray ?: return null
        return array.mapNotNullTo(linkedSetOf()) { element ->
            (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    val lensObj = preferences["lens"] as? JsonObject
    val recordRecent = (preferences["record_recent_resources"] as? JsonPrimitive)?.booleanOrNull
    return SyncedAccountPreferences(
        pinnedProjects = preferences.readStringSet("pinned_projects"),
        archivedProjects = preferences.readStringSet("archived_projects"),
        recordRecentResources = recordRecent,
        pinnedInstruments = lensObj?.readStringSet("pinned_instruments"),
        hiddenInstruments = lensObj?.readStringSet("hidden_instruments")
    )
}

fun buildPinnedProjectsPatch(ids: Set<String>): JsonObject = buildJsonObject {
    putJsonArray("pinned_projects") {
        ids.sorted().forEach { add(it) }
    }
}

fun buildArchivedProjectsPatch(ids: Set<String>): JsonObject = buildJsonObject {
    putJsonArray("archived_projects") {
        ids.sorted().forEach { add(it) }
    }
}

fun buildRecordRecentResourcesPatch(enabled: Boolean): JsonObject = buildJsonObject {
    put("record_recent_resources", enabled)
}

fun buildLensInstrumentsPatch(
    pinnedInstruments: Set<String>? = null,
    hiddenInstruments: Set<String>? = null
): JsonObject = buildJsonObject {
    putJsonObject("lens") {
        pinnedInstruments?.let { ids ->
            putJsonArray("pinned_instruments") {
                ids.sorted().forEach { add(it) }
            }
        }
        hiddenInstruments?.let { ids ->
            putJsonArray("hidden_instruments") {
                ids.sorted().forEach { add(it) }
            }
        }
    }
}

internal val accountPreferencesJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

internal fun accountPreferencesStorageKey(accountId: String): String {
    val digest = PlatformCrypto.sha256Hex(accountId.encodeToByteArray())
    return "account_preferences_$digest"
}

internal fun accountIdFor(user: User): String? =
    user.uniqueId ?: user.username?.let { "username:$it" } ?: user.email?.let { "email:$it" }

internal fun decodeAccountPreferences(value: String?): AccountPreferencesData =
    value?.let { runCatching { accountPreferencesJson.decodeFromString<AccountPreferencesData>(it) }.getOrNull() }
        ?: AccountPreferencesData()

internal fun encodeAccountPreferences(value: AccountPreferencesData): String =
    accountPreferencesJson.encodeToString(AccountPreferencesData.serializer(), value)
