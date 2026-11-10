package crucible.lens.data.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonObject

sealed class CrucibleResource {
    abstract val uniqueId: String
    abstract val name: String
    abstract val description: String?
    open val resourceType: String? get() = null
    open val capabilities: ResourceCapabilities? get() = null
}

@Serializable
data class Sample(
    @SerialName("unique_id") override val uniqueId: String,
    @SerialName("sample_name") val sampleName: String? = null,
    @SerialName("description") override val description: String? = null,
    @SerialName("sample_type") val sampleType: String? = null,
    @SerialName("owner_orcid") val ownerOrcid: String? = null,
    @SerialName("project_id") val projectId: String? = null,
    @SerialName("project") val project: ProjectReference? = null,
    @SerialName("project_relation") val projectRelation: ProjectRelation? = null,
    @SerialName("public") val isPublic: Boolean? = null,
    @SerialName("timestamp") val timestamp: String? = null,
    @SerialName("creation_time") val creationTime: String? = null,
    @SerialName("modification_time") val modificationTime: String? = null,
    @SerialName("resource_type") override val resourceType: String? = null,
    @SerialName("scientific_metadata") val scientificMetadata: JsonObject? = null,
    @SerialName("datasets") val datasets: List<DatasetReference>? = null,
    @SerialName("deletion_request") val deletionRequest: DeletionRequestRead? = null,
    @SerialName("links") val links: List<ResourceLink>? = null,
    @SerialName("owner") val owner: User? = null,
    @SerialName("capabilities") override val capabilities: ResourceCapabilities? = null
) : CrucibleResource() {
    override val name: String get() = sampleName ?: uniqueId
}

@Serializable
data class InstrumentReference(
    @SerialName("unique_id") val uniqueId: String,
    @SerialName("instrument_id") val instrumentId: String? = null,
    @SerialName("instrument_name") val instrumentName: String
)

@Serializable
data class ProjectReference(
    @SerialName("unique_id") val uniqueId: String,
    @SerialName("project_id") val projectId: String,
    @SerialName("title") val title: String? = null
)

@Serializable
enum class ProjectRelation {
    @SerialName("assigned") Assigned,
    @SerialName("shared") Shared
}

enum class ProjectScope(val apiValue: String) {
    Assigned("assigned"),
    Shared("shared"),
    All("all")
}

@Serializable
data class Dataset(
    @SerialName("unique_id") override val uniqueId: String,
    @SerialName("dataset_name") val datasetName: String? = null,
    @SerialName("description") override val description: String? = null,
    @SerialName("measurement") val measurement: String? = null,
    @SerialName("project_id") val projectId: String? = null,
    @SerialName("instrument_name") val instrumentName: String? = null,
    @SerialName("instrument_id") val instrumentId: String? = null,
    @SerialName("instrument") val instrument: InstrumentReference? = null,
    @SerialName("project") val project: ProjectReference? = null,
    @SerialName("project_relation") val projectRelation: ProjectRelation? = null,
    @SerialName("owner_orcid") val ownerOrcid: String? = null,
    @SerialName("data_format") val dataFormat: String? = null,
    @SerialName("scientific_metadata") val scientificMetadata: JsonObject? = null,
    @SerialName("timestamp") val timestamp: String? = null,
    @SerialName("creation_time") val creationTime: String? = null,
    @SerialName("modification_time") val modificationTime: String? = null,
    @SerialName("public") val isPublic: Boolean? = null,
    @SerialName("session_name") val sessionName: String? = null,
    @SerialName("data_type") val dataType: String? = null,
    @SerialName("size") val size: Long? = null,
    @SerialName("resource_type") override val resourceType: String? = null,
    @SerialName("deletion_request") val deletionRequest: DeletionRequestRead? = null,
    @SerialName("links") val links: List<ResourceLink>? = null,
    @SerialName("owner") val owner: User? = null,
    @SerialName("capabilities") override val capabilities: ResourceCapabilities? = null
) : CrucibleResource() {
    override val name: String get() = datasetName ?: uniqueId
}

val Dataset.resolvedInstrumentName: String?
    get() = instrument?.instrumentName?.takeIf { it.isNotBlank() } ?: instrumentName

val Dataset.resolvedInstrumentReference: String?
    get() = instrument?.uniqueId ?: instrumentId

val Dataset.resolvedInstrumentId: String?
    get() = instrument?.instrumentId ?: instrumentId

val Dataset.resolvedProjectName: String?
    get() = project?.title?.takeIf { it.isNotBlank() } ?: project?.projectId ?: projectId

val Dataset.resolvedProjectReference: String?
    get() = project?.uniqueId ?: projectId

val Dataset.resolvedProjectId: String?
    get() = project?.projectId ?: projectId

val Sample.resolvedProjectName: String?
    get() = project?.title?.takeIf { it.isNotBlank() } ?: project?.projectId ?: projectId

val Sample.resolvedProjectReference: String?
    get() = project?.uniqueId ?: projectId

val Sample.resolvedProjectId: String?
    get() = project?.projectId ?: projectId

/** Shared accessor for date-based sorting — Sample and Dataset each declare their own field. */
fun CrucibleResource.creationTimeOrEmpty(): String = when (this) {
    is Sample -> creationTime ?: ""
    is Dataset -> creationTime ?: ""
}

fun CrucibleResource.modificationTimeOrEmpty(): String = when (this) {
    is Sample -> modificationTime ?: creationTime ?: ""
    is Dataset -> modificationTime ?: creationTime ?: ""
}

@Serializable
data class ResourceLink(
    @SerialName("unique_id") val uniqueId: String,
    @SerialName("resource_type") val resourceType: String,
    @SerialName("name") val name: String? = null,
    @SerialName("relationship") val relationship: String = "associated"
)

@Serializable
data class DatasetReference(
    @SerialName("unique_id") val uniqueId: String,
    @SerialName("dataset_name") val datasetName: String? = null,
    @SerialName("measurement") val measurement: String? = null,
    @SerialName("id") val internalId: Int? = null
)

@Serializable
data class Thumbnail(
    val id: Int = -1,
    @SerialName("dataset_mfid") val datasetMfid: String? = null,
    @SerialName("thumbnail_b64str") val thumbnailB64: String,
    @SerialName("thumbnail_name") val thumbnailName: String? = null,
    @SerialName("mime_type") val mimeType: String = "image/jpeg",
    @SerialName("dataset_id") val datasetId: Int? = null
)

@Serializable
data class ResourceType(
    @SerialName("resource_type") val objectType: String? = null,
    @SerialName("object_type") val objectTypeLegacy: String? = null
) {
    val resolvedType: String? get() = objectType ?: objectTypeLegacy
}

@Serializable
data class GraphNode(
    @SerialName("id") val id: String,
    @SerialName("sample_name") val sampleName: String? = null,
    @SerialName("dataset_name") val datasetName: String? = null
)

@Serializable
data class GraphLink(
    @SerialName("source") val source: String,
    @SerialName("target") val target: String
)

@Serializable
enum class PrivilegeMode(val apiValue: String) {
    @SerialName("normal") Normal("normal"),
    @SerialName("elevated") Elevated("elevated")
}

@Serializable
data class AccountAuthorization(
    @SerialName("platform_role") val platformRole: PlatformRole = PlatformRole.None,
    @SerialName("effective_privilege_mode") val effectivePrivilegeMode: PrivilegeMode = PrivilegeMode.Normal,
    @SerialName("can_elevate") val canElevate: Boolean = false
)

@Serializable
data class UserCapabilities(
    @SerialName("can_view_private") val canViewPrivate: Boolean = false,
    @SerialName("can_edit_profile") val canEditProfile: Boolean = false,
    @SerialName("can_manage_api_key") val canManageApiKey: Boolean = false,
    @SerialName("can_change_platform_role") val canChangePlatformRole: Boolean = false
)

@Serializable
data class User(
    @SerialName("first_name") val firstName: String? = null,
    @SerialName("last_name") val lastName: String? = null,
    @SerialName("email") val email: String? = null,
    @SerialName("unique_id") val uniqueId: String? = null,
    @SerialName("orcid") val orcid: String? = null,
    @SerialName("orcid_verified") val orcidVerified: Boolean? = null,
    @SerialName("username") val username: String? = null,
    @SerialName("is_service_account") val isServiceAccount: Boolean = false,
    @SerialName("role") val role: String? = null,
    @SerialName("platform_role") val platformRole: PlatformRole? = null,
    @SerialName("authorization") val authorization: AccountAuthorization? = null,
    @SerialName("capabilities") val capabilities: AccountCapabilities? = null,
    @SerialName("user_capabilities") val userCapabilities: UserCapabilities? = null,
    @SerialName("api_key_status") val apiKeyStatus: ServiceAccountKeyStatus? = null,
    @SerialName("last_active_at") val lastActiveAt: String? = null
)

@Serializable
data class AccountCapabilities(
    @SerialName("can_manage_service_accounts") val canManageServiceAccounts: Boolean = false,
    @SerialName("can_manage_users") val canManageUsers: Boolean = false,
    @SerialName("can_create_project") val canCreateProject: Boolean = false,
    @SerialName("can_register_instrument") val canRegisterInstrument: Boolean = false,
    @SerialName("can_create_sample") val canCreateSample: Boolean = false,
    @SerialName("can_create_dataset") val canCreateDataset: Boolean = false,
    @SerialName("can_create_for_others") val canCreateForOthers: Boolean = false
)

@Serializable
data class AccountResponse(
    @SerialName("user_unique_id") val userUniqueId: String? = null,
    @SerialName("user_info") val userInfo: User? = null
)

@Serializable
data class UserSearchResult(
    val username: String? = null,
    @SerialName("unique_id") val uniqueId: String? = null
)

@Serializable
data class ProfileUpdateRequest(
    @SerialName("first_name") val firstName: String? = null,
    @SerialName("last_name") val lastName: String? = null,
    val email: String? = null,
    val username: String? = null
)

@Serializable
enum class ResourceGrantRole {
    @SerialName("viewer") Viewer,
    @SerialName("contributor") Contributor,
    @SerialName("editor") Editor,
    @SerialName("admin") Admin
}

@Serializable
data class ResourceCapabilities(
    @SerialName("can_edit") val canEdit: Boolean = false,
    @SerialName("can_manage_access") val canManageAccess: Boolean = false,
    @SerialName("can_change_status") val canChangeStatus: Boolean = false,
    @SerialName("can_transfer") val canTransfer: Boolean = false,
    @SerialName("can_delete") val canDelete: Boolean = false,
    @SerialName("can_request_deletion") val canRequestDeletion: Boolean = false,
    @SerialName("max_grant_role") val maxGrantRole: ResourceGrantRole? = null
)

@Serializable
enum class AccessPrincipalType {
    @SerialName("user") User,
    @SerialName("service_account") ServiceAccount,
    @SerialName("project") Project,
    @SerialName("instrument") Instrument,
    @SerialName("public") Public,
    @SerialName("system") System,
    @SerialName("unknown") Unknown
}

@Serializable
enum class AccessPermission {
    @SerialName("viewer") Viewer,
    @SerialName("contributor") Contributor,
    @SerialName("editor") Editor,
    @SerialName("admin") Admin,
    @SerialName("owner") Owner
}

enum class AccessPrincipalKind(val pathValue: String) {
    Users("users"),
    Projects("projects")
}

@Serializable
data class AccessGrant(
    @SerialName("principal_id") val principalId: String,
    @SerialName("principal_type") val principalType: AccessPrincipalType,
    @SerialName("permission") val permission: AccessPermission,
    @SerialName("slug") val slug: String? = null,
    @SerialName("display_name") val displayName: String? = null
)

@Serializable
data class AccessGrantWrite(
    @SerialName("permission") val permission: ResourceGrantRole
)

@Serializable
data class AccessGroupMember(
    @SerialName("unique_id") val uniqueId: String,
    val username: String? = null,
    @SerialName("first_name") val firstName: String? = null,
    @SerialName("last_name") val lastName: String? = null,
    val email: String? = null,
    @SerialName("is_service_account") val isServiceAccount: Boolean = false,
    val role: String
)

@Serializable
data class Project(
    @SerialName("unique_id") val uniqueId: String,
    @SerialName("project_id") val projectId: String,
    @SerialName("title") val title: String? = null,
    @SerialName("organization") val organization: String? = null,
    @SerialName("project_lead_orcid") val projectLeadOrcid: String? = null,
    @SerialName("status") val status: String? = null,
    @SerialName("role") val role: String? = null,
    @SerialName("lead") val lead: User? = null,
    @SerialName("creation_time") val createdAt: String? = null,
    @SerialName("modification_time") val modifiedAt: String? = null,
    @SerialName("last_activity_at") val lastActivityAt: String? = null,
    @SerialName("deletion_request") val deletionRequest: DeletionRequestRead? = null,
    @SerialName("scientific_metadata") val scientificMetadata: JsonObject? = null,
    @SerialName("members") val members: List<AccessGroupMember>? = null,
    @SerialName("capabilities") val capabilities: ResourceCapabilities? = null
)

@Serializable
data class InstrumentUpdateRequest(
    @SerialName("instrument_id") val instrumentId: String? = null,
    @SerialName("instrument_name") val instrumentName: String? = null,
    @SerialName("instrument_type") val instrumentType: String? = null,
    @SerialName("manufacturer") val manufacturer: String? = null,
    @SerialName("model") val model: String? = null,
    @SerialName("location") val location: String? = null,
    @SerialName("description") val description: String? = null,
    @SerialName("other_id") val otherId: String? = null,
    @SerialName("other_id_source") val otherIdSource: String? = null
)

@Serializable
data class InstrumentCreateRequest(
    @SerialName("instrument_id") val instrumentId: String,
    @SerialName("instrument_name") val instrumentName: String,
    @SerialName("location") val location: String,
    @SerialName("instrument_type") val instrumentType: String? = null,
    @SerialName("manufacturer") val manufacturer: String? = null,
    @SerialName("model") val model: String? = null,
    @SerialName("description") val description: String? = null,
    @SerialName("other_id") val otherId: String? = null,
    @SerialName("other_id_source") val otherIdSource: String? = null
)

enum class InstrumentStatus(val apiValue: String, val label: String) {
    Active("active", "Active"),
    Maintenance("maintenance", "Maintenance"),
    Decommissioned("decommissioned", "Decommissioned");

    companion object {
        fun fromApi(value: String?): InstrumentStatus? = entries.firstOrNull { it.apiValue == value }
    }
}

enum class InstrumentAffiliation(val apiValue: String, val label: String) {
    Owner("owner", "Owned"),
    Maintainer("maintainer", "Maintained")
}

@Serializable
data class ProjectUpdateRequest(
    @SerialName("project_id") val projectId: String? = null,
    @SerialName("title") val title: String? = null,
    @SerialName("organization") val organization: String? = null
)

@Serializable
data class ProjectCreateRequest(
    @SerialName("project_id") val projectId: String,
    @SerialName("title") val title: String,
    @SerialName("organization") val organization: String,
    @SerialName("project_lead_username") val projectLeadUsername: String? = null,
    @SerialName("status") val status: String = "active"
)

@Serializable
data class TransferOwnershipRequest(
    @SerialName("new_owner") val newOwner: String
)

@Serializable
data class TransferOwnershipResponse(
    @SerialName("resource_mfid") val resourceMfid: String? = null,
    @SerialName("resource_id") val resourceId: String = "",
    @SerialName("previous_owner") val previousOwner: User? = null,
    @SerialName("new_owner") val newOwner: User
) {
    val resolvedResourceMfid: String get() = resourceMfid?.takeIf { it.isNotBlank() } ?: resourceId
}

@Serializable
data class JoinRequest(
    @SerialName("id") val id: Int,
    @SerialName("group_name") val groupName: String? = null,
    @SerialName("requester_id") val requesterId: String,
    @SerialName("reason") val reason: String? = null,
    @SerialName("status") val status: String,
    @SerialName("request_time") val requestTime: String? = null,
    @SerialName("review_time") val reviewTime: String? = null,
    @SerialName("reviewer_id") val reviewerId: String? = null,
    @SerialName("reviewer_notes") val reviewerNotes: String? = null,
    @SerialName("project_mfid") val projectMfid: String? = null,
    @SerialName("project") val project: Project? = null,
    @SerialName("requester") val requester: User? = null,
    @SerialName("reviewer") val reviewer: User? = null
) {
    val projectLabel: String get() = project?.projectId ?: groupName ?: projectMfid.orEmpty()

    fun belongsToProject(reference: String): Boolean =
        reference == projectMfid || reference == project?.projectId || reference == groupName
}

@Serializable
data class JoinRequestCreate(
    @SerialName("reason") val reason: String? = null
)

@Serializable
data class JoinRequestReview(
    @SerialName("status") val status: String,
    @SerialName("reviewer_notes") val reviewerNotes: String? = null
)

@Serializable
data class ResourceSearchResult(
    @SerialName("unique_id") val uniqueId: String,
    @SerialName("resource_type") val resourceType: String? = null,
    val name: String? = null,
    @SerialName("owner_orcid") val ownerOrcid: String? = null,
    @SerialName("creation_time") val creationTime: String? = null,
    @SerialName("modification_time") val modificationTime: String? = null,
    val rank: Float? = null,
    // Not returned by /resources/metadata/search — that endpoint has no project_id. Populated
    // client-side in name-search mode, where the underlying Sample/Dataset already carries it,
    // so a result row can say which project it belongs to when searching across all of them.
    @SerialName("project_id") val projectId: String? = null,
    @Transient val projectLabel: String? = null,
    @SerialName("scientific_metadata") val scientificMetadata: JsonObject? = null
)

@Serializable
data class Instrument(
    @SerialName("unique_id") val uniqueId: String,
    @SerialName("instrument_id") val instrumentId: String? = null,
    @SerialName("instrument_name") val instrumentName: String? = null,
    @SerialName("instrument_type") val instrumentType: String? = null,
    @SerialName("manufacturer") val manufacturer: String? = null,
    @SerialName("model") val model: String? = null,
    @SerialName("owner_orcid") val ownerOrcid: String? = null,
    @SerialName("owner") val owner: User? = null,
    @SerialName("location") val location: String? = null,
    @SerialName("description") val description: String? = null,
    @SerialName("other_id") val otherId: String? = null,
    @SerialName("other_id_source") val otherIdSource: String? = null,
    @SerialName("creation_time") val createdAt: String? = null,
    @SerialName("modification_time") val modifiedAt: String? = null,
    @SerialName("last_activity_at") val lastActivityAt: String? = null,
    @SerialName("resource_type") val resourceType: String? = null,
    @SerialName("scientific_metadata") val scientificMetadata: JsonObject? = null,
    @SerialName("status") val status: String? = null,
    @SerialName("role") val role: AccessPermission? = null,
    @SerialName("deletion_request") val deletionRequest: DeletionRequestRead? = null,
    @SerialName("members") val members: List<AccessGrant>? = null,
    @SerialName("capabilities") val capabilities: ResourceCapabilities? = null
)

@Serializable
data class PaginatedResponse<T>(
    @SerialName("total") val total: Int? = null,
    @SerialName("limit") val limit: Int,
    @SerialName("offset") val offset: Int? = null,
    @SerialName("next_cursor") val nextCursor: String? = null,
    @SerialName("items") val items: List<T>
)

// ── Write request bodies ──────────────────────────────────────────────────────

@Serializable
data class SampleCreateRequest(
    @SerialName("sample_name") val sampleName: String,
    @SerialName("sample_type") val sampleType: String? = null,
    @SerialName("description") val description: String? = null,
    @SerialName("project_id") val projectId: String? = null,
    @SerialName("project_mfid") val projectMfid: String? = null,
    @SerialName("timestamp") val timestamp: String? = null,
    @SerialName("public") val public: Boolean = false
)

@Serializable
data class DatasetCreateRequest(
    @SerialName("dataset_name") val datasetName: String? = null,
    @SerialName("project_id") val projectId: String? = null,
    @SerialName("project_mfid") val projectMfid: String? = null,
    @SerialName("measurement") val measurement: String? = null,
    @SerialName("instrument_name") val instrumentName: String? = null,
    @SerialName("instrument_id") val instrumentId: String? = null,
    @SerialName("instrument_mfid") val instrumentMfid: String? = null,
    @SerialName("data_format") val dataFormat: String? = null,
    @SerialName("session_name") val sessionName: String? = null,
    @SerialName("timestamp") val timestamp: String? = null,
    @SerialName("public") val public: Boolean = false,
    @SerialName("data_type") val dataType: String? = null
)

@Serializable
data class ThumbnailCreateRequest(
    @SerialName("thumbnail_name") val thumbnailName: String,
    @SerialName("thumbnail_b64str") val thumbnailB64str: String
)

@Serializable
data class ThumbnailUpdateRequest(
    @SerialName("thumbnail_name") val thumbnailName: String? = null,
    @SerialName("thumbnail_b64str") val thumbnailB64str: String? = null
)

@Serializable
enum class PlatformRole {
    @SerialName("none") None,
    @SerialName("contributor") Contributor,
    @SerialName("support") Support,
    @SerialName("admin") Admin
}

@Serializable
data class ServiceAccountSummary(
    @SerialName("unique_id") val uniqueId: String,
    val username: String,
    @SerialName("first_name") val firstName: String = "",
    @SerialName("last_name") val lastName: String = "",
    val email: String? = null,
    @SerialName("is_service_account") val isServiceAccount: Boolean = true,
    @SerialName("platform_role") val platformRole: PlatformRole,
    @SerialName("last_active_at") val lastActiveAt: String? = null
)

@Serializable
data class ServiceAccountKeyStatus(
    val valid: Boolean = false,
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("expires_at") val expiresAt: String = "",
    @SerialName("last_used_at") val lastUsedAt: String? = null
)

@Serializable
data class ServiceAccountDetail(
    @SerialName("unique_id") val uniqueId: String,
    val username: String,
    @SerialName("first_name") val firstName: String = "",
    @SerialName("last_name") val lastName: String = "",
    val email: String? = null,
    @SerialName("is_service_account") val isServiceAccount: Boolean = true,
    @SerialName("platform_role") val platformRole: PlatformRole,
    @SerialName("api_key_status") val apiKeyStatus: ServiceAccountKeyStatus? = null,
    @SerialName("last_active_at") val lastActiveAt: String? = null
)

@Serializable
data class ServiceAccountCredential(
    @SerialName("unique_id") val uniqueId: String,
    val username: String,
    @SerialName("is_service_account") val isServiceAccount: Boolean = true,
    @SerialName("api_key") val apiKey: String
)

@Serializable
data class ServiceAccountCreateRequest(val username: String)

@Serializable
data class ServiceAccountRoleUpdateRequest(
    @SerialName("platform_role") val platformRole: PlatformRole
)

@Serializable
data class SampleUpdateRequest(
    @SerialName("sample_name") val sampleName: String? = null,
    @SerialName("sample_type") val sampleType: String? = null,
    @SerialName("description") val description: String? = null,
    @SerialName("timestamp") val timestamp: String? = null,
    @SerialName("public") val public: Boolean? = null
)

@Serializable
data class DatasetUpdateRequest(
    @SerialName("dataset_name") val datasetName: String? = null,
    @SerialName("measurement") val measurement: String? = null,
    @SerialName("data_format") val dataFormat: String? = null,
    @SerialName("session_name") val sessionName: String? = null,
    @SerialName("timestamp") val timestamp: String? = null,
    @SerialName("public") val public: Boolean? = null,
    @SerialName("data_type") val dataType: String? = null
)

@Serializable
data class ReassignProjectRequest(
    @SerialName("project_id") val projectId: String
)

@Serializable
data class ReassignProjectResponse(
    @SerialName("resource_mfid") val resourceMfid: String? = null,
    @SerialName("resource_id") val resourceId: String = "",
    @SerialName("previous_project_mfid") val previousProjectMfid: String? = null,
    @SerialName("previous_project_id") val previousProjectId: String? = null,
    @SerialName("new_project_mfid") val newProjectMfid: String? = null,
    @SerialName("new_project_id") val newProjectId: String = ""
) {
    val resolvedResourceMfid: String get() = resourceMfid?.takeIf { it.isNotBlank() } ?: resourceId
}

@Serializable
data class HealthStatus(
    @SerialName("status") val status: String,
    @SerialName("build") val build: HealthBuildInfo,
    @SerialName("database") val database: HealthDatabaseStatus
)

@Serializable
data class HealthBuildInfo(
    @SerialName("api_version") val apiVersion: String,
    @SerialName("git_commit") val gitCommit: String? = null,
    @SerialName("branch") val branch: String? = null
)

@Serializable
data class HealthDatabaseStatus(
    @SerialName("status") val status: String,
    @SerialName("latency_ms") val latencyMs: Double? = null,
    @SerialName("schema_revisions") val schemaRevisions: List<String> = emptyList()
)

@Serializable
enum class DatasetFacetField(val apiValue: String) {
    @SerialName("session") Session("session"),
    @SerialName("measurement") Measurement("measurement"),
    @SerialName("data_format") DataFormat("data_format"),
    @SerialName("owner") Owner("owner"),
    @SerialName("instrument") Instrument("instrument"),
    @SerialName("project") Project("project")
}

@Serializable
enum class SampleFacetField(val apiValue: String) {
    @SerialName("sample_type") SampleType("sample_type"),
    @SerialName("owner") Owner("owner"),
    @SerialName("project") Project("project")
}

@Serializable
data class FacetBucket(
    @SerialName("value") val value: String? = null,
    @SerialName("label") val label: String? = null,
    @SerialName("secondary_label") val secondaryLabel: String? = null,
    @SerialName("count") val count: Int = 0,
    @SerialName("owner") val owner: User? = null,
    @SerialName("instrument") val instrument: InstrumentReference? = null,
    @SerialName("project") val project: ProjectReference? = null
) {
    val displayLabel: String
        get() = label?.takeIf { it.isNotBlank() }
            ?: owner?.let {
                listOfNotNull(it.firstName, it.lastName).joinToString(" ").trim().takeIf(String::isNotBlank)
                    ?: it.username?.takeIf(String::isNotBlank)?.let { u -> "@$u" }
                    ?: it.uniqueId
            }
            ?: instrument?.instrumentName?.takeIf { it.isNotBlank() }
            ?: project?.title?.takeIf { it.isNotBlank() }
            ?: project?.projectId?.takeIf { it.isNotBlank() }
            ?: value?.takeIf { it.isNotBlank() }
            ?: "None"
}

@Serializable
data class FacetResponse(
    @SerialName("field") val field: String,
    @SerialName("limit") val limit: Int = 0,
    @SerialName("next_cursor") val nextCursor: String? = null,
    @SerialName("items") val items: List<FacetBucket> = emptyList(),
    @SerialName("data") val data: List<FacetBucket> = emptyList()
) {
    val buckets: List<FacetBucket>
        get() = items.ifEmpty { data }
}

@Serializable
data class DatasetInstrumentAssignRequest(
    @SerialName("instrument_mfid") val instrumentMfid: String
)

@Serializable
data class DatasetInstrumentAssignment(
    @SerialName("dataset_mfid") val datasetMfid: String,
    @SerialName("instrument") val instrument: InstrumentReference,
    @SerialName("previous_instrument") val previousInstrument: InstrumentReference? = null,
    @SerialName("previous_instrument_name") val previousInstrumentName: String? = null
)

// ── GCS signed multipart upload models (xml-multipart-signed-v1) ─────────────

@Serializable
data class MultipartInitiateRequest(
    val filename: String,
    val size: Long,
    @SerialName("sha256_hash") val sha256Hash: String? = null
)

@Serializable
data class MultipartReplaceRequest(
    val size: Long,
    @SerialName("sha256_hash") val sha256Hash: String? = null
)

@Serializable
data class UploadedPart(
    @SerialName("part_number") val partNumber: Int,
    val size: Long,
    val etag: String
)

@Serializable
data class MultipartStatus(
    val state: String = "uploading",
    @SerialName("upload_protocol") val uploadProtocol: String = "xml-multipart-signed-v1",
    @SerialName("upload_id") val uploadId: String? = null,
    @SerialName("expires_at") val expiresAt: String? = null,
    @SerialName("part_size") val partSize: Long? = null,
    @SerialName("part_count") val partCount: Int? = null,
    val parts: List<UploadedPart> = emptyList(),
    @SerialName("next_part_number_marker") val nextPartNumberMarker: Int? = null,
    @SerialName("existing_file") val existingFile: AssociatedFile? = null,
    @SerialName("failure_code") val failureCode: String? = null
)

@Serializable
data class MultipartPartRequest(
    @SerialName("part_number") val partNumber: Int,
    val crc32c: String
)

@Serializable
data class MultipartPartsRequest(
    val parts: List<MultipartPartRequest>
)

@Serializable
data class SignedPart(
    @SerialName("part_number") val partNumber: Int,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val offset: Long,
    val size: Long,
    @SerialName("expires_at") val expiresAt: String
)

@Serializable
data class SignedPartsResponse(
    val parts: List<SignedPart> = emptyList()
)

@Serializable
data class MultipartCompleteRequest(
    @SerialName("upload_id") val uploadId: String,
    @SerialName("sha256_hash") val sha256Hash: String,
    val crc32c: String
)

@Serializable
data class AssociatedFile(
    val mfid: String,
    val filename: String,
    @SerialName("storage_backend") val storageBackend: String = "gcs",
    @SerialName("storage_path") val storagePath: String? = null,
    @SerialName("access_note") val accessNote: String? = null,
    val size: Long? = null,
    @SerialName("sha256_hash") val sha256Hash: String? = null,
    val etag: String? = null,
    @SerialName("dataset_mfid") val datasetMfid: String? = null
)

@Serializable
data class FileDownloadLinkResponse(
    val url: String,
    @SerialName("expires_in") val expiresIn: Int = 3600
)

@Serializable
data class RecentResourceRead(
    @SerialName("resource_mfid") val resourceMfid: String,
    @SerialName("resource_type") val resourceType: String,
    @SerialName("name") val name: String? = null,
    @SerialName("project_id") val projectId: String? = null,
    @SerialName("viewed_at") val viewedAt: String
)

@Serializable
data class RecentResourceRecord(
    @SerialName("resource_mfid") val resourceMfid: String
)

@Serializable
data class PreferencesRead(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    @SerialName("revision") val revision: Int = 0,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("preferences") val preferences: JsonObject = JsonObject(emptyMap())
)

data class AccountPreferencesEnvelope(
    val preferencesRead: PreferencesRead,
    val etag: String? = null
)

enum class GraphDirection(val wireValue: String) {
    Both("both"),
    Upstream("upstream"),
    Downstream("downstream")
}

enum class RelationshipKind(val wireValue: String) {
    Lineage("lineage"),
    Association("association")
}

@Serializable
data class ResourceGraphNode(
    @SerialName("mfid") val mfid: String,
    @SerialName("resource_type") val resourceType: String,
    @SerialName("name") val name: String? = null,
    @SerialName("project_id") val projectId: String? = null,
    @SerialName("redacted") val redacted: Boolean = false,
    @SerialName("project") val project: ProjectReference? = null,
    @SerialName("traversal_depth") val depth: Int = 0,
    @SerialName("detail") val detail: JsonObject? = null
)

@Serializable
data class ResourceGraphEdge(
    @SerialName("source_mfid") val sourceMfid: String,
    @SerialName("source_type") val sourceType: String? = null,
    @SerialName("target_mfid") val targetMfid: String,
    @SerialName("target_type") val targetType: String? = null,
    @SerialName("relationship_type") val relationshipType: String? = null,
    @SerialName("kind") val relationshipKind: String = "lineage",
    @SerialName("predicate") val predicate: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("created_by") val createdBy: Int? = null
)

@Serializable
data class ResourceGraphResponse(
    @SerialName("root_mfid") val rootMfid: String,
    @SerialName("requested_depth") val depth: Int,
    @SerialName("returned_depth") val returnedDepth: Int = depth,
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("truncated") val truncated: Boolean = false,
    @SerialName("nodes") val nodes: List<ResourceGraphNode> = emptyList(),
    @SerialName("edges") val edges: List<ResourceGraphEdge> = emptyList()
)

@Serializable
data class DeletionGrantRead(
    @SerialName("resource_mfid") val resourceMfid: String = "",
    @SerialName("resource_type") val resourceType: String = "",
    @SerialName("permission") val permission: String = ""
)

@Serializable
data class DeletionPreviewRead(
    @SerialName("resource_id") val resourceId: String = "",
    @SerialName("resource_mfid") val resourceMfid: String = "",
    @SerialName("resource_type") val resourceType: String = "",
    @SerialName("deleted") val deleted: Boolean = false,
    @SerialName("blocking") val blocking: Map<String, Int> = emptyMap(),
    @SerialName("join_requests_removed") val joinRequestsRemoved: Int = 0,
    @SerialName("memberships_removed") val membershipsRemoved: Int = 0,
    @SerialName("removed_grants") val removedGrants: List<DeletionGrantRead> = emptyList(),
    @SerialName("service_accounts_unbound") val serviceAccountsUnbound: Int = 0
)

@Serializable
data class DeletionRequestCapabilities(
    @SerialName("can_review") val canReview: Boolean = false
)

@Serializable
data class DeletionRequestRead(
    @SerialName("id") val id: Int = -1,
    @SerialName("resource_mfid") val resourceMfid: String = "",
    @SerialName("resource_id") val resourceId: String? = null,
    @SerialName("resource_name") val resourceName: String? = null,
    @SerialName("resource_type") val resourceType: String? = null,
    @SerialName("project_id") val projectId: String? = null,
    @SerialName("project_mfid") val projectMfid: String? = null,
    @SerialName("requester_id") val requesterId: String = "",
    @SerialName("requester") val requester: User? = null,
    @SerialName("request_time") val requestTime: String? = null,
    @SerialName("reason") val reason: String? = null,
    @SerialName("status") val status: String = "pending",
    @SerialName("reviewer_id") val reviewerId: String? = null,
    @SerialName("reviewer") val reviewer: User? = null,
    @SerialName("review_time") val reviewTime: String? = null,
    @SerialName("reviewer_notes") val reviewerNotes: String? = null,
    @SerialName("capabilities") val capabilities: DeletionRequestCapabilities? = null,
    @SerialName("preview") val preview: DeletionPreviewRead? = null
)

enum class DeletionRequestScope(val apiValue: String) {
    Accessible("accessible"),
    Submitted("submitted"),
    Reviewable("reviewable")
}

enum class DeletionReviewDecision(val apiValue: String) {
    Approved("approved"),
    Rejected("rejected")
}
