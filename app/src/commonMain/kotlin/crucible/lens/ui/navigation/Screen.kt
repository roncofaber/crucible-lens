package crucible.lens.ui.navigation

private fun encodeRouteSegment(s: String) =
    s.replace("%", "%25").replace("/", "%2F").replace("?", "%3F").replace("&", "%26").replace("=", "%3D").replace(" ", "%20")

sealed class Screen(val route: String) {
    object Home : Screen("home")
    object Scanner : Screen("scanner")
    object Settings : Screen("settings")
    object SettingsApi : Screen("settings/api")
    object SettingsAppearance : Screen("settings/appearance")
    object SettingsCache : Screen("settings/cache")
    object SettingsSearch : Screen("settings/search")
    object SettingsAbout : Screen("settings/about")
    object SettingsAccount : Screen("settings/account")
    object SettingsServiceAccounts : Screen("settings/service-accounts")
    object CompleteProfile : Screen("complete-profile")
    object SettingsTypography : Screen("settings/typography")
    object SyncedProjects : Screen("settings/synced-projects?firstRun={firstRun}") {
        fun createRoute(firstRun: Boolean = false) = "settings/synced-projects?firstRun=${firstRun.toString()}"
    }
    object Projects : Screen("projects")
    object ProjectDetail : Screen("project/{projectReference}") {
        fun createRoute(projectReference: String) = "project/${encodeRouteSegment(projectReference)}"
    }
    object ManageProject : Screen("project/{projectReference}/manage") {
        fun createRoute(projectReference: String) = "project/${encodeRouteSegment(projectReference)}/manage"
    }
    object ManageInstrument : Screen("instrument/{instrumentId}/manage") {
        fun createRoute(id: String) = "instrument/${encodeRouteSegment(id)}/manage"
    }
    object Detail : Screen("detail/{mfid}?groupBy={groupBy}&sequence={sequence}") {
        fun createRoute(mfid: String, groupBy: String? = null, sequence: String? = null) =
            "detail/${encodeRouteSegment(mfid)}?groupBy=${groupBy?.let(::encodeRouteSegment) ?: ""}&sequence=${sequence?.let(::encodeRouteSegment) ?: ""}"
    }
    object EditResource : Screen("edit-resource/{mfid}") {
        fun createRoute(mfid: String) = "edit-resource/${encodeRouteSegment(mfid)}"
    }
    object ManageResourceAccess : Screen("detail/{mfid}/access") {
        fun createRoute(mfid: String) = "detail/${encodeRouteSegment(mfid)}/access"
    }
    object History : Screen("history")
    object Search : Screen("search")
    object BrowserLogin : Screen("browser-login?stepUp={stepUp}") {
        fun createRoute(stepUp: Boolean = false) = "browser-login?stepUp=$stepUp"
    }
    object CreateSample : Screen("create-sample?projectId={projectId}") {
        fun createRoute(projectId: String? = null) =
            if (projectId != null) "create-sample?projectId=${encodeRouteSegment(projectId)}" else "create-sample?projectId="
    }
    object CreateDataset : Screen("create-dataset?projectId={projectId}") {
        fun createRoute(projectId: String? = null) =
            if (projectId != null) "create-dataset?projectId=${encodeRouteSegment(projectId)}" else "create-dataset?projectId="
    }
    object CreateProject : Screen("create-project")
    object CreateInstrument : Screen("create-instrument")
    object Instruments : Screen("instruments")
    object InstrumentDetail : Screen("instrument/{instrumentId}") {
        fun createRoute(id: String) = "instrument/${encodeRouteSegment(id)}"
    }
    object MetadataEditor : Screen("metadata-editor")
    object AddFiles : Screen("add-files?datasetId={datasetId}") {
        fun createRoute(datasetId: String? = null) =
            if (datasetId != null) "add-files?datasetId=${encodeRouteSegment(datasetId)}" else "add-files?datasetId="
    }
    object UserProfile : Screen("user/{identifier}") {
        fun createRoute(identifier: String) = "user/${encodeRouteSegment(identifier)}"
    }
}
