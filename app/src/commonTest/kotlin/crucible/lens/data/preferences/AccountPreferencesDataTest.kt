package crucible.lens.data.preferences

import crucible.lens.data.model.RecentResourceRead
import crucible.lens.data.model.User
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountPreferencesDataTest {

    @Test
    fun serializationRoundTripPreservesAccountData() {
        val data = AccountPreferencesData(
            lastVisitedResource = "sample-1",
            lastVisitedResourceName = "Sample One",
            pinnedProjects = setOf("project-a"),
            archivedProjects = setOf("project-archived"),
            syncedProjects = setOf("project-a", "project-b"),
            syncSetupComplete = true,
            pinnedInstruments = setOf("instrument-a"),
            hiddenInstruments = setOf("instrument-b"),
            recordRecentResources = false,
            preferencesEtag = "\"3\"",
            userOrcid = "0000-0001",
            userProfile = User(uniqueId = "0000-0001", username = "scientist"),
            resourceHistory = listOf(HistoryItem("sample-1", "Sample One", 123L, "sample", "project-a"))
        )

        assertEquals(data, decodeAccountPreferences(encodeAccountPreferences(data)))
    }

    @Test
    fun malformedAccountDataFallsBackToEmpty() {
        assertEquals(AccountPreferencesData(), decodeAccountPreferences("not-json"))
    }

    @Test
    fun storageKeysAreStableAndAccountSpecific() {
        assertEquals(accountPreferencesStorageKey("account-a"), accountPreferencesStorageKey("account-a"))
        assertNotEquals(accountPreferencesStorageKey("account-a"), accountPreferencesStorageKey("account-b"))
    }

    @Test
    fun accountIdentityPrefersOrcid() {
        assertEquals("0000-0001", accountIdFor(User(uniqueId = "0000-0001", username = "scientist")))
    }

    @Test
    fun accountIdentityFallsBackToNamespacedUsername() {
        assertEquals("username:scientist", accountIdFor(User(username = "scientist")))
    }

    @Test
    fun accountIdentityRequiresStableField() {
        assertNull(accountIdFor(User(firstName = "Ada")))
    }

    @Test
    fun mergeHistoryItemsDeduplicatesAndPrefersNewestTimestamp() {
        val local = listOf(
            HistoryItem("sample-1", "Local Name", 1_000L, "sample", null),
            HistoryItem("dataset-2", "Dataset Two", 3_000L, "dataset", "proj-1")
        )
        val remote = listOf(
            RecentResourceRead(
                resourceMfid = "sample-1",
                resourceType = "sample",
                name = "Server Name",
                projectId = "proj-server",
                viewedAt = "1970-01-01T00:00:02Z"
            ).toHistoryItem(),
            RecentResourceRead(
                resourceMfid = "project-3",
                resourceType = "project",
                name = "Project Three",
                projectId = "proj-3",
                viewedAt = "1970-01-01T00:00:01.500Z"
            ).toHistoryItem()
        )

        val merged = mergeHistoryItems(local = local, remote = remote, maxItems = 50)
        assertEquals(listOf("dataset-2", "sample-1", "project-3"), merged.map { it.uuid })
        val mergedSample = merged.first { it.uuid == "sample-1" }
        assertEquals("Server Name", mergedSample.name)
        assertEquals("proj-server", mergedSample.projectId)
        assertEquals(2_000L, mergedSample.timestamp)
    }

    @Test
    fun parseSyncedAccountPreferencesExtractsTopLevelAndLensNamespace() {
        val raw = Json.parseToJsonElement(
            """
            {
              "pinned_projects": ["proj-1", "proj-2"],
              "archived_projects": ["proj-3"],
              "record_recent_resources": false,
              "lens": {
                "pinned_instruments": ["inst-1"],
                "hidden_instruments": ["inst-2", "inst-3"]
              }
            }
            """.trimIndent()
        ).jsonObject

        val parsed = parseSyncedAccountPreferences(raw)
        assertEquals(setOf("proj-1", "proj-2"), parsed.pinnedProjects)
        assertEquals(setOf("proj-3"), parsed.archivedProjects)
        assertFalse(parsed.recordRecentResources!!)
        assertEquals(setOf("inst-1"), parsed.pinnedInstruments)
        assertEquals(setOf("inst-2", "inst-3"), parsed.hiddenInstruments)
    }

    @Test
    fun patchBuildersProduceExpectedMergePatchPayloads() {
        val pinsPatch = buildPinnedProjectsPatch(setOf("b", "a"))
        assertEquals(listOf("a", "b"), pinsPatch["pinned_projects"]?.jsonArray?.map { it.jsonPrimitive.content })

        val archivePatch = buildArchivedProjectsPatch(setOf("proj-z"))
        assertEquals(listOf("proj-z"), archivePatch["archived_projects"]?.jsonArray?.map { it.jsonPrimitive.content })

        val recordPatch = buildRecordRecentResourcesPatch(true)
        assertTrue(recordPatch["record_recent_resources"]?.jsonPrimitive?.booleanOrNull == true)

        val lensPatch = buildLensInstrumentsPatch(
            pinnedInstruments = setOf("inst-1"),
            hiddenInstruments = setOf("inst-2")
        )
        val lensObj = lensPatch["lens"]!!.jsonObject
        assertEquals(listOf("inst-1"), lensObj["pinned_instruments"]?.jsonArray?.map { it.jsonPrimitive.content })
        assertEquals(listOf("inst-2"), lensObj["hidden_instruments"]?.jsonArray?.map { it.jsonPrimitive.content })
    }

    @Test
    fun withUpdatedHistoryMirrorsNewestHistoryEntryOrClearsWhenEmpty() {
        val merged = mergeHistoryItems(
            local = listOf(HistoryItem("sample-1", "Sample One", 1_000L, "sample", "proj-1")),
            remote = listOf(
                RecentResourceRead(
                    resourceMfid = "inst-9",
                    resourceType = "instrument",
                    name = "Beamline 9",
                    projectId = null,
                    viewedAt = "1970-01-01T00:00:05Z"
                ).toHistoryItem()
            ),
            maxItems = 50
        )

        val updated = AccountPreferencesData().withUpdatedHistory(merged)
        assertEquals("inst-9", updated.lastVisitedResource)
        assertEquals("Beamline 9", updated.lastVisitedResourceName)

        val cleared = updated.withUpdatedHistory(emptyList())
        assertNull(cleared.lastVisitedResource)
        assertNull(cleared.lastVisitedResourceName)
    }
}
