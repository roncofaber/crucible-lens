package crucible.lens.data.api

import crucible.lens.data.model.AccessPermission
import crucible.lens.data.model.AccessPrincipalType
import crucible.lens.data.model.DeletionRequestScope
import crucible.lens.data.model.DeletionReviewDecision
import crucible.lens.data.model.InstrumentAffiliation
import crucible.lens.data.model.InstrumentStatus
import crucible.lens.data.model.PlatformRole
import crucible.lens.data.model.PrivilegeMode
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CrucibleApiServicePrivilegeAndV31Test {

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    @Test
    fun privilegeModeHeaderDefaultsToNormalAndTogglesAndResetsOnCredentialChange() = runTest {
        val observedPrivilegeHeaders = mutableListOf<String?>()
        val observedAuthHeaders = mutableListOf<String?>()

        val engine = MockEngine { request ->
            observedPrivilegeHeaders += request.headers["Crucible-Privilege-Mode"]
            observedAuthHeaders += request.headers[HttpHeaders.Authorization]
            respond(
                content = """
                    {
                      "id": 1,
                      "unique_id": "0000-0002-1825-0097",
                      "username": "jdoe",
                      "platform_role": "admin",
                      "authorization": {
                        "platform_role": "admin",
                        "effective_privilege_mode": "${request.headers["Crucible-Privilege-Mode"]}",
                        "can_elevate": true
                      },
                      "capabilities": {
                        "can_manage_users": true,
                        "can_manage_service_accounts": true,
                        "can_create_for_others": false
                      },
                      "user_capabilities": {
                        "can_view_private": true,
                        "can_edit_profile": true,
                        "can_manage_api_key": true,
                        "can_change_platform_role": false
                      },
                      "api_key_status": {
                        "valid": true,
                        "created_at": "2026-10-01T00:00:00Z",
                        "expires_at": "2027-10-01T00:00:00Z",
                        "last_used_at": "2026-10-15T01:00:00Z"
                      },
                      "last_active_at": "2026-10-15T01:05:00Z"
                    }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = jsonHeaders
            )
        }

        val apiClient = ApiClient.withEngine(engine)
        apiClient.setApiKey("key-1")
        assertEquals(PrivilegeMode.Normal, apiClient.privilegeMode.value)

        val normalProfile = apiClient.service.getProfile()
        assertTrue(normalProfile is ApiResult.Success)
        assertEquals("normal", observedPrivilegeHeaders.last())
        assertEquals("Bearer key-1", observedAuthHeaders.last())
        assertEquals(true, normalProfile.data.authorization?.canElevate)
        assertEquals(PlatformRole.Admin, normalProfile.data.authorization?.platformRole)
        assertEquals(PrivilegeMode.Normal, normalProfile.data.authorization?.effectivePrivilegeMode)
        assertEquals(true, normalProfile.data.capabilities?.canManageUsers)
        assertEquals(true, normalProfile.data.userCapabilities?.canManageApiKey)
        assertEquals("2026-10-15T01:00:00Z", normalProfile.data.apiKeyStatus?.lastUsedAt)
        assertEquals("2026-10-15T01:05:00Z", normalProfile.data.lastActiveAt)

        apiClient.setPrivilegeMode(PrivilegeMode.Elevated)
        assertEquals(PrivilegeMode.Elevated, apiClient.privilegeMode.value)

        val elevatedProfile = apiClient.service.getProfile()
        assertTrue(elevatedProfile is ApiResult.Success)
        assertEquals("elevated", observedPrivilegeHeaders.last())
        assertEquals(PrivilegeMode.Elevated, elevatedProfile.data.authorization?.effectivePrivilegeMode)

        apiClient.setApiKey("key-2")
        assertEquals(PrivilegeMode.Normal, apiClient.privilegeMode.value)

        apiClient.service.getProfile()
        assertEquals("normal", observedPrivilegeHeaders.last())
        assertEquals("Bearer key-2", observedAuthHeaders.last())

        apiClient.setPrivilegeMode(PrivilegeMode.Elevated)
        apiClient.setBaseUrl("https://staging.crucible.lbl.gov/api/v1")
        assertEquals(PrivilegeMode.Normal, apiClient.privilegeMode.value)
    }

    @Test
    fun getProjectAndInstrumentSupportIncludeMembersAndV31Fields() = runTest {
        val observedUrls = mutableListOf<String>()
        val engine = MockEngine { request ->
            observedUrls += request.url.toString()
            when {
                request.url.encodedPath.endsWith("/projects/01j9prjc000000000000000000") -> respond(
                    content = """
                        {
                          "unique_id": "01j9prjc000000000000000000",
                          "project_id": "10001-abc",
                          "title": "Quantum Dots",
                          "role": "lead",
                          "last_activity_at": "2026-10-14T12:00:00Z",
                          "scientific_metadata": {"beamline": "ALS-11"},
                          "capabilities": {
                            "can_edit": true,
                            "can_manage_access": true,
                            "can_delete": true
                          },
                          "members": [
                            {
                              "unique_id": "0000-0002-1825-0097",
                              "username": "jdoe",
                              "role": "lead"
                            }
                          ]
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = jsonHeaders
                )
                request.url.encodedPath.endsWith("/instruments/01j9abc0000000000000000000") -> respond(
                    content = """
                        {
                          "unique_id": "01j9abc0000000000000000000",
                          "instrument_name": "TEAM 0.5",
                          "role": "admin",
                          "last_activity_at": "2026-10-14T15:30:00Z",
                          "capabilities": {
                            "can_edit": true,
                            "can_manage_access": true,
                            "can_delete": true
                          },
                          "members": [
                            {
                              "unique_id": "0000-0002-1825-0097",
                              "first_name": "Ada",
                              "last_name": "Lovelace",
                              "role": "admin"
                            }
                          ]
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = jsonHeaders
                )
                else -> respond("Not found", HttpStatusCode.NotFound)
            }
        }

        val apiClient = ApiClient.withEngine(engine)
        apiClient.setApiKey("test-key")

        val projectResult = apiClient.service.getProject("01j9prjc000000000000000000", includeMembers = true)
        assertTrue(projectResult is ApiResult.Success)
        assertTrue(observedUrls[0].contains("include_members=true"))
        val project = projectResult.data
        assertEquals("lead", project.role)
        assertEquals("2026-10-14T12:00:00Z", project.lastActivityAt)
        assertEquals(true, project.capabilities?.canDelete)
        assertEquals(1, project.members?.size)
        assertEquals("jdoe", project.members?.first()?.username)
        assertEquals("lead", project.members?.first()?.role)

        val instrumentResult = apiClient.service.getInstrument("01j9abc0000000000000000000", includeMembers = true)
        assertTrue(instrumentResult is ApiResult.Success)
        assertTrue(observedUrls[1].contains("include_members=true"))
        val instrument = instrumentResult.data
        assertEquals(AccessPermission.Admin, instrument.role)
        assertEquals("2026-10-14T15:30:00Z", instrument.lastActivityAt)
        assertEquals(true, instrument.capabilities?.canDelete)
        assertEquals(1, instrument.members?.size)
        val member = instrument.members?.first()?.asAccessGrant()
        assertEquals(AccessPrincipalType.User, member?.principalType)
        assertEquals(AccessPermission.Admin, member?.permission)
    }

    @Test
    fun transferOwnershipAndReassignProjectDeserializeV31MfidFields() = runTest {
        val engine = MockEngine { request ->
            when {
                request.url.encodedPath.endsWith("/transfer_ownership") -> respond(
                    content = """
                        {
                          "resource_mfid": "01j9sample0000000000000000",
                          "previous_owner": {
                            "unique_id": "0000-0001-0000-0000",
                            "username": "prev"
                          },
                          "new_owner": {
                            "unique_id": "0000-0002-1825-0097",
                            "username": "jdoe"
                          }
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = jsonHeaders
                )
                request.url.encodedPath.endsWith("/project") -> respond(
                    content = """
                        {
                          "resource_mfid": "01j9dataset000000000000000",
                          "previous_project_id": "old-slug",
                          "previous_project_mfid": "01j9oldproj000000000000000",
                          "new_project_id": "new-slug",
                          "new_project_mfid": "01j9newproj000000000000000"
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = jsonHeaders
                )
                else -> respond("Not found", HttpStatusCode.NotFound)
            }
        }

        val apiClient = ApiClient.withEngine(engine)
        apiClient.setApiKey("test-key")

        val transferResult = apiClient.service.transferResourceOwnership(
            resourceId = "01j9sample0000000000000000",
            newOwner = "0000-0002-1825-0097",
            confirm = true
        )
        assertTrue(transferResult is ApiResult.Success)
        assertEquals("01j9sample0000000000000000", transferResult.data.resourceMfid)
        assertNotNull(transferResult.data.resourceMfid)

        val moveResult = apiClient.service.reassignResourceProject(
            resourceId = "01j9dataset000000000000000",
            projectId = "new-slug",
            confirm = true
        )
        assertTrue(moveResult is ApiResult.Success)
        assertEquals("01j9dataset000000000000000", moveResult.data.resolvedResourceMfid)
        assertEquals("01j9oldproj000000000000000", moveResult.data.previousProjectMfid)
        assertEquals("01j9newproj000000000000000", moveResult.data.newProjectMfid)
    }

    @Test
    fun getAndSearchInstrumentsSendAffiliationParameter() = runTest {
        val observedUrls = mutableListOf<String>()
        val itemJson = """
            {
              "unique_id": "01j9abc0000000000000000000",
              "instrument_name": "TEAM 0.5",
              "status": "active",
              "role": "editor"
            }
        """.trimIndent()
        val engine = MockEngine { request ->
            observedUrls += request.url.toString()
            respond(
                content = """{"total":1,"limit":1000,"offset":0,"items":[$itemJson]}""",
                status = HttpStatusCode.OK,
                headers = jsonHeaders
            )
        }

        val apiClient = ApiClient.withEngine(engine)
        apiClient.setApiKey("test-key")

        val listResult = apiClient.service.getInstruments(
            status = InstrumentStatus.Active,
            affiliation = InstrumentAffiliation.Maintainer
        )
        assertTrue(listResult is ApiResult.Success)
        assertTrue(observedUrls[0].contains("status=active"))
        assertTrue(observedUrls[0].contains("affiliation=maintainer"))
        assertEquals(AccessPermission.Editor, listResult.data.first().role)

        val searchResult = apiClient.service.searchInstruments(
            q = "TEAM",
            status = null,
            affiliation = InstrumentAffiliation.Owner
        )
        assertTrue(searchResult is ApiResult.Success)
        assertTrue(observedUrls[1].contains("affiliation=owner"))
        assertTrue(!observedUrls[1].contains("status="))
    }

    @Test
    fun deletionRequestAndReviewEndpointsSerializeAndDeserializePreview() = runTest {
        val observedRequests = mutableListOf<Pair<HttpMethod, String>>()
        val deletionJson = """
            {
              "id": 42,
              "resource_mfid": "01j9sample0000000000000000",
              "resource_type": "sample",
              "resource_name": "Au Film",
              "project_id": "10001-abc",
              "project_mfid": "01j9prjc000000000000000000",
              "status": "pending",
              "reason": "Duplicate record",
              "preview": {
                "resource_mfid": "01j9sample0000000000000000",
                "resource_type": "sample",
                "blocking": {"datasets": 1},
                "removed_grants": [
                  {
                    "resource_mfid": "01j9sample0000000000000000",
                    "resource_type": "sample",
                    "permission": "owner"
                  }
                ]
              },
              "capabilities": {
                "can_review": true
              }
            }
        """.trimIndent()

        val engine = MockEngine { request ->
            observedRequests += request.method to request.url.toString()
            when {
                request.url.encodedPath.endsWith("/delete") && request.method == HttpMethod.Post -> respond(
                    content = deletionJson,
                    status = HttpStatusCode.Created,
                    headers = jsonHeaders
                )
                request.url.encodedPath.endsWith("/deletion_requests") && request.method == HttpMethod.Get -> respond(
                    content = """{"total":1,"limit":1000,"items":[$deletionJson]}""",
                    status = HttpStatusCode.OK,
                    headers = jsonHeaders
                )
                request.url.encodedPath.endsWith("/deletion_requests/42") && request.method == HttpMethod.Get -> respond(
                    content = deletionJson,
                    status = HttpStatusCode.OK,
                    headers = jsonHeaders
                )
                request.url.encodedPath.endsWith("/deletion_requests/42") && request.method == HttpMethod.Patch -> respond(
                    content = deletionJson.replace("\"status\": \"pending\"", "\"status\": \"approved\""),
                    status = HttpStatusCode.OK,
                    headers = jsonHeaders
                )
                else -> respond("Not found", HttpStatusCode.NotFound)
            }
        }

        val apiClient = ApiClient.withEngine(engine)
        apiClient.setApiKey("test-key")

        val createResult = apiClient.service.requestDeletion("01j9sample0000000000000000", "Duplicate record")
        assertTrue(createResult is ApiResult.Success)
        assertEquals(42, createResult.data.id)
        assertEquals(1, createResult.data.preview?.blocking?.get("datasets"))
        assertEquals(1, createResult.data.preview?.removedGrants?.size)
        assertEquals(true, createResult.data.capabilities?.canReview)

        val listResult = apiClient.service.getDeletionRequests(
            scope = DeletionRequestScope.Reviewable,
            status = "pending",
            projectMfid = "01j9prjc000000000000000000"
        )
        assertTrue(listResult is ApiResult.Success)
        assertEquals(1, listResult.data.size)
        assertTrue(observedRequests[1].second.contains("scope=reviewable"))
        assertTrue(observedRequests[1].second.contains("status=pending"))
        assertTrue(observedRequests[1].second.contains("project_mfid=01j9prjc000000000000000000"))

        val singleResult = apiClient.service.getDeletionRequest(42)
        assertTrue(singleResult is ApiResult.Success)
        assertEquals("Au Film", singleResult.data.resourceName)

        val reviewResult = apiClient.service.reviewDeletionRequest(
            requestId = 42,
            status = DeletionReviewDecision.Approved,
            reviewerNotes = "Confirmed"
        )
        assertTrue(reviewResult is ApiResult.Success)
        assertEquals("approved", reviewResult.data.status)
    }
}
