@file:OptIn(ExperimentalMaterial3Api::class)
package crucible.lens.ui.navigation

import crucible.lens.data.api.failureReason
import androidx.compose.material3.ExperimentalMaterial3Api
import crucible.lens.platform.*

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import crucible.lens.ui.common.NavEnterDuration
import crucible.lens.ui.common.NavExitDuration
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import androidx.navigation.NavType
import kotlinx.coroutines.launch
import crucible.lens.data.preferences.HistoryItem
import crucible.lens.data.preferences.AppPreferences
import org.koin.core.parameter.parametersOf
import crucible.lens.data.preferences.migrateOfficialApiBaseUrl
import crucible.lens.data.preferences.migratePinnedProjectReferences
import crucible.lens.data.preferences.migrateSyncedProjectReferences
import crucible.lens.data.preferences.syncedProjectReferencesNeedMigration
import crucible.lens.data.util.isMfidReference
import crucible.lens.ui.home.HomeScreen
import crucible.lens.ui.history.HistoryScreen
import crucible.lens.ui.scanner.ScannerScreen
import crucible.lens.ui.search.SearchScreen
import crucible.lens.ui.settings.SettingsScreen
import crucible.lens.ui.settings.ApiSettingsScreen
import crucible.lens.ui.settings.BrowserLoginScreen
import crucible.lens.data.auth.OAuthSessionManager
import crucible.lens.data.auth.OAuthCallbackHandler
import crucible.lens.ui.settings.AppearanceSettingsScreen
import crucible.lens.ui.settings.CacheSettingsScreen
import crucible.lens.ui.settings.SearchSettingsScreen
import crucible.lens.ui.settings.AboutSettingsScreen
import crucible.lens.ui.settings.TypographySettingsScreen
import crucible.lens.ui.settings.AccountScreen
import crucible.lens.ui.settings.AccountViewModel
import crucible.lens.ui.settings.CompleteProfileScreen
import crucible.lens.ui.settings.ProfileCompletionGate
import crucible.lens.ui.settings.UserProfileScreen
import crucible.lens.ui.settings.UserProfileViewModel
import crucible.lens.ui.settings.ServiceAccountsScreen
import crucible.lens.ui.settings.ServiceAccountsViewModel
import crucible.lens.ui.detail.ResourceDetailViewModel
import crucible.lens.ui.detail.UiState
import crucible.lens.ui.detail.ResourceDetailScreen
import crucible.lens.ui.detail.EditResourceScreen
import crucible.lens.ui.access.ManageResourceAccessScreen
import crucible.lens.ui.projects.ProjectsListScreen
import crucible.lens.ui.projects.ProjectDetailScreen
import crucible.lens.ui.projects.ManageProjectScreen
import crucible.lens.ui.projects.ManageProjectViewModel
import crucible.lens.ui.projects.SyncPickerScreen
import crucible.lens.ui.instruments.InstrumentListScreen
import crucible.lens.ui.instruments.InstrumentDetailScreen
import crucible.lens.ui.instruments.ManageInstrumentScreen
import crucible.lens.ui.instruments.ManageInstrumentViewModel
import crucible.lens.ui.common.LoadingContent
import crucible.lens.ui.common.AppTopBar
import crucible.lens.ui.common.ToastHost
import crucible.lens.data.api.ApiClient
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.data.cache.PersistentProjectCache
import crucible.lens.data.sync.DataSyncManager
import crucible.lens.data.sync.toSyncTarget
import crucible.lens.data.model.Dataset
import crucible.lens.data.model.Sample
import crucible.lens.data.model.resolvedInstrumentId
import crucible.lens.data.model.resolvedInstrumentName
import crucible.lens.data.model.resolvedProjectId
import crucible.lens.ui.create.DuplicateHolder
import crucible.lens.ui.create.CreateSampleScreen
import crucible.lens.ui.create.CreateDatasetScreen
import crucible.lens.ui.create.CreateInstrumentScreen
import crucible.lens.ui.create.CreateProjectScreen
import crucible.lens.ui.create.AddFilesScreen
import crucible.lens.ui.metadata.MetadataEditorScreen
import crucible.lens.ui.metadata.MetadataHolder
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import crucible.lens.ui.common.AppIcon
import crucible.lens.ui.common.AppIcons
import androidx.compose.material3.*
import androidx.compose.material3.FloatingActionButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.currentBackStackEntryAsState


import kotlin.math.roundToInt



@OptIn(ExperimentalAnimationApi::class)
@Composable
fun NavGraph(
    navController: NavHostController,
    deepLinkTarget: DeepLinkTarget?,
    onDeepLinkOpened: () -> Unit = {},
    openScanner: Boolean = false,
    onScannerOpened: () -> Unit = {},
    viewModel: ResourceDetailViewModel = koinViewModel()
) {
    val platformCtx = getPlatformContext()
    val scope = rememberCoroutineScope()
    val prefs = koinInject<AppPreferences>()
    val apiClient = koinInject<ApiClient>()
    val repository = koinInject<CrucibleRepository>()
    val dataSyncManager = koinInject<DataSyncManager>()
    val sessions = koinInject<OAuthSessionManager>()

    // ── Preference state ──────────────────────────────────────────────────────
    val storedApiKey by prefs.apiKey.collectAsStateWithLifecycle()
    val oauthSession by prefs.oauthSession.collectAsStateWithLifecycle()
    val activeAccountId by prefs.activeAccountId.collectAsStateWithLifecycle()
    val storedApiBaseUrl by prefs.apiBaseUrl.collectAsStateWithLifecycle()
    val apiBaseUrl = migrateOfficialApiBaseUrl(storedApiBaseUrl)
    val apiKey = oauthSession?.takeIf { it.apiBaseUrl == apiBaseUrl.trimEnd('/') }?.sessionId
    val isApiUrlMigrationPending = apiBaseUrl != storedApiBaseUrl
    val graphExplorerUrl by prefs.graphExplorerUrl.collectAsStateWithLifecycle()
    val themeMode by prefs.themeMode.collectAsStateWithLifecycle()
    val accentColor by prefs.accentColor.collectAsStateWithLifecycle()
    val accentContrast by prefs.accentContrast.collectAsStateWithLifecycle()
    val useDynamicColor by prefs.useDynamicColor.collectAsStateWithLifecycle()
    val darkTheme = themeMode == AppPreferences.THEME_MODE_DARK ||
        (themeMode == AppPreferences.THEME_MODE_SYSTEM && isSystemInDarkTheme())
    val lastVisitedResource by prefs.lastVisitedResource.collectAsStateWithLifecycle()
    val lastVisitedResourceName by prefs.lastVisitedResourceName.collectAsStateWithLifecycle()
    val floatingScanButton by prefs.floatingScanButton.collectAsStateWithLifecycle()
    val pinnedProjects by prefs.pinnedProjects.collectAsStateWithLifecycle()
    val archivedProjects by prefs.archivedProjects.collectAsStateWithLifecycle()
    val liveProjects by repository.observeLiveProjects().collectAsStateWithLifecycle(
        initialValue = repository.getCachedLiveProjects()
    )
    val syncedProjects by prefs.syncedProjects.collectAsStateWithLifecycle()
    val pinnedInstruments by prefs.pinnedInstruments.collectAsStateWithLifecycle()
    val hiddenInstruments by prefs.hiddenInstruments.collectAsStateWithLifecycle()
    val resourceHistory by prefs.resourceHistory.collectAsStateWithLifecycle()
    val defaultProjectTab by prefs.defaultProjectTab.collectAsStateWithLifecycle()
    val peopleResultLimit by prefs.peopleResultLimit.collectAsStateWithLifecycle()
    val projectResultLimit by prefs.projectResultLimit.collectAsStateWithLifecycle()
    val userProfile by prefs.userProfile.collectAsStateWithLifecycle()
    val userOrcid = userProfile?.uniqueId

    SideEffect {
        apiClient.setBaseUrl(apiBaseUrl)
        repository.activateCacheScope(activeAccountId)
        dataSyncManager.activateCacheScope(activeAccountId)
    }

    LaunchedEffect(sessions) {
        OAuthCallbackHandler.callback.collect { value ->
            if (value != null) {
                OAuthCallbackHandler.consume()?.let { sessions.completeLogin(it) }
                val error = sessions.loginState.value as? crucible.lens.data.auth.BrowserLoginState.Error
                if (error != null) showToast(platformCtx, error.message)
            }
        }
    }

    LaunchedEffect(oauthSession?.apiBaseUrl) {
        val sessionUrl = oauthSession?.apiBaseUrl ?: return@LaunchedEffect
        if (sessionUrl + "/" in AppPreferences.RETIRED_API_BASE_URLS) {
            sessions.signOut(revokeAt = migrateOfficialApiBaseUrl(sessionUrl))
        }
    }

    // Lens accepts only browser sign-in sessions; a key saved by an earlier version ends that sign-in.
    LaunchedEffect(storedApiKey) {
        if (!storedApiKey.isNullOrBlank()) {
            sessions.signOut()
            repository.invalidateAll()
            showToast(platformCtx, "Sign in with your browser to continue. API keys are no longer accepted.")
        }
    }

    LaunchedEffect(storedApiBaseUrl) {
        if (isApiUrlMigrationPending) {
            repository.invalidateAll()
            PersistentProjectCache.clear(platformCtx)
            prefs.saveApiBaseUrl(apiBaseUrl)
        }
    }

    LaunchedEffect(activeAccountId, liveProjects, pinnedProjects, archivedProjects, syncedProjects) {
        val accountId = activeAccountId ?: return@LaunchedEffect
        val projects = liveProjects ?: return@LaunchedEffect
        val migratedPins = migratePinnedProjectReferences(pinnedProjects, projects)
        if (migratedPins != pinnedProjects) prefs.setPinnedProjects(migratedPins)
        val migratedArchives = migratePinnedProjectReferences(archivedProjects, projects)
        if (migratedArchives != archivedProjects) prefs.setArchivedProjects(migratedArchives)
        if (syncedProjectReferencesNeedMigration(syncedProjects, projects)) {
            val migratedSync = migrateSyncedProjectReferences(syncedProjects, projects)
            dataSyncManager.retainProjects(platformCtx, accountId, migratedSync)
            prefs.setSyncedProjects(migratedSync)
        }
    }

    LaunchedEffect(apiKey, activeAccountId, isApiUrlMigrationPending) {
        if (!isApiUrlMigrationPending && !apiKey.isNullOrBlank() && activeAccountId != null) {
            repository.syncAccountPreferences(prefs)
            repository.syncRecentResources(prefs)
        }
    }

    val hasLegacySyncedProjects = syncedProjects.any { reference ->
        liveProjects?.none { it.uniqueId == reference } ?: !isMfidReference(reference)
    }

    LaunchedEffect(apiKey, activeAccountId, hasLegacySyncedProjects) {
        val accountId = activeAccountId
        if (hasLegacySyncedProjects && !apiKey.isNullOrBlank() && accountId != null) {
            try {
                dataSyncManager.refreshOverview(platformCtx, accountId)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
            }
        }
    }

    LaunchedEffect(apiKey, apiBaseUrl, activeAccountId, isApiUrlMigrationPending, hasLegacySyncedProjects) {
        if (isApiUrlMigrationPending || hasLegacySyncedProjects) {
            viewModel.stopBackgroundSync()
            return@LaunchedEffect
        }
        val accountId = activeAccountId
        if (!apiKey.isNullOrBlank() && accountId != null) {
            viewModel.startBackgroundSync(platformCtx, accountId, syncedProjects, userOrcid)
        } else {
            viewModel.stopBackgroundSync()
        }
    }

    LaunchedEffect(deepLinkTarget, apiKey) {
        val target = deepLinkTarget ?: return@LaunchedEffect
        if (apiKey.isNullOrBlank()) {
            navController.navigate(Screen.SettingsAccount.route) {
                launchSingleTop = true
            }
            return@LaunchedEffect
        }
        when (target) {
            is DeepLinkTarget.Project -> {
                val projectMfid = if (isMfidReference(target.projectReference)) {
                    target.projectReference
                } else {
                    when (val result = repository.fetchProject(target.projectReference)) {
                        is crucible.lens.data.api.ApiResult.Success -> result.data.uniqueId
                        is crucible.lens.data.api.ApiResult.Error -> {
                            showToast(platformCtx, "Could not open project. ${failureReason(result.code)}")
                            null
                        }
                    }
                }
                if (projectMfid != null) navController.navigate(Screen.ProjectDetail.createRoute(projectMfid)) {
                    launchSingleTop = true
                }
            }
            is DeepLinkTarget.Resource -> navController.navigate(Screen.Detail.createRoute(target.resourceReference)) {
                launchSingleTop = true
            }
        }
        onDeepLinkOpened()
    }

    LaunchedEffect(openScanner, apiKey) {
        if (openScanner && !apiKey.isNullOrBlank()) {
            navController.navigate(Screen.Scanner.route) {
                launchSingleTop = true
            }
            onScannerOpened()
        }
    }

    // Applies regardless of which screen is currently showing (deep links included). Re-fires only when apiKey/userProfile actually change, so "Skip for
    // now" (which sets the flag before popping back) doesn't get immediately re-triggered by
    // recomposition; it's only re-evaluated on the next real profile change, e.g. next launch.
    LaunchedEffect(apiKey, userProfile) {
        val profile = userProfile
        val incomplete = profile != null && (profile.username.isNullOrBlank() || profile.email.isNullOrBlank())
        if (apiKey != null && incomplete && !ProfileCompletionGate.skippedThisLaunch) {
            navController.navigate(Screen.CompleteProfile.route) {
                launchSingleTop = true
            }
        }
    }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val isSyncing by viewModel.isSyncing.collectAsStateWithLifecycle()
    val deletionRequestSubmissionState by viewModel.deletionRequestSubmissionState.collectAsStateWithLifecycle()
    val deletionRequestReviewState by viewModel.deletionRequestReviewState.collectAsStateWithLifecycle()
    val associatedFileActionStates by viewModel.associatedFileActionStates.collectAsStateWithLifecycle()
    val thumbnailMutationStates by viewModel.thumbnailMutationStates.collectAsStateWithLifecycle()
    val userUsername = userProfile?.username

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    val showFab = floatingScanButton &&
        currentRoute != null &&
        currentRoute != Screen.Home.route &&
        !currentRoute.startsWith("settings") &&
        currentRoute != Screen.Scanner.route

    val fabOffsetX = remember { Animatable(0f) }
    val fabOffsetY = remember { Animatable(0f) }
    var fabInitialized by remember { mutableStateOf(false) }
    val fabScope = rememberCoroutineScope()

    // Stable navigation lambdas — hoisted so NavGraph recompositions (e.g. due to isSyncing,
    // apiKey, etc.) don't create new lambda instances and force child screens to recompose.
    val navigateBack: () -> Unit = remember(navController) { { navController.popBackStack() } }
    val navigateHome = remember(navController) {
        {
            navController.navigate(Screen.Home.route) {
                popUpTo(Screen.Home.route) { inclusive = true }
                launchSingleTop = true
            }
        }
    }
    val navigateSearch = remember(navController) { { navController.navigate(Screen.Search.route) } }
    val navigateSettings = remember(navController) { { navController.navigate(Screen.Settings.route) } }
    val navigateToProject: (String) -> Unit = { reference ->
        if (isMfidReference(reference)) {
            navController.navigate(Screen.ProjectDetail.createRoute(reference))
        } else {
            scope.launch {
                when (val result = repository.fetchProject(reference)) {
                    is crucible.lens.data.api.ApiResult.Success -> {
                        navController.navigate(Screen.ProjectDetail.createRoute(result.data.uniqueId))
                    }
                    is crucible.lens.data.api.ApiResult.Error -> {
                        showToast(platformCtx, "Could not open project. ${failureReason(result.code)}")
                    }
                }
            }
        }
    }
    val navigateToInstrument: (String) -> Unit = { reference ->
        if (isMfidReference(reference)) {
            navController.navigate(Screen.InstrumentDetail.createRoute(reference))
        } else {
            scope.launch {
                when (val result = repository.fetchInstrument(reference)) {
                    is crucible.lens.data.api.ApiResult.Success -> {
                        navController.navigate(Screen.InstrumentDetail.createRoute(result.data.uniqueId))
                    }
                    is crucible.lens.data.api.ApiResult.Error -> {
                        showToast(platformCtx, "Could not open instrument. ${failureReason(result.code)}")
                    }
                }
            }
        }
    }
    val toggleProjectSync: (String) -> Unit = { projectMfid ->
        val wasSynced = projectMfid in syncedProjects
        val accountId = activeAccountId
        val project = repository.getCachedProject(projectMfid)
        scope.launch {
            prefs.toggleSyncedProject(projectMfid)
            if (accountId != null) {
                if (wasSynced) {
                    dataSyncManager.removeProject(platformCtx, accountId, projectMfid)
                } else if (project != null) {
                    try {
                        dataSyncManager.syncProject(platformCtx, accountId, project.toSyncTarget(), forceRefresh = true)
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }
    val togglePinnedProject: (String) -> Unit = { id ->
        scope.launch {
            prefs.togglePinnedProject(id)
            repository.syncPinnedProjectsToServer(prefs)
        }
    }
    val toggleArchivedProject: (String) -> Unit = { id ->
        scope.launch {
            prefs.toggleArchivedProject(id)
            repository.syncArchivedProjectsToServer(prefs)
        }
    }
    val togglePinnedInstrument: (String) -> Unit = { id ->
        scope.launch {
            prefs.togglePinnedInstrument(id)
            repository.syncLensInstrumentsToServer(prefs)
        }
    }
    val toggleHiddenInstrument: (String) -> Unit = { id ->
        scope.launch {
            prefs.toggleHiddenInstrument(id)
            repository.syncLensInstrumentsToServer(prefs)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val density = LocalDensity.current
        val fabSizePx = with(density) { 56.dp.toPx() }
        val scrollButtonSizePx = with(density) { 42.dp.toPx() }
        val marginPx = with(density) { 16.dp.toPx() }
        val gapPx = with(density) { 8.dp.toPx() }
        val screenWidthPx = with(density) { maxWidth.toPx() }
        val screenHeightPx = with(density) { maxHeight.toPx() }
        LaunchedEffect(screenWidthPx, screenHeightPx) {
            if (!fabInitialized) {
                // Position at bottom-right, above where scroll-to-top button appears
                fabOffsetX.snapTo(screenWidthPx - fabSizePx - marginPx)
                fabOffsetY.snapTo(screenHeightPx - marginPx - scrollButtonSizePx - gapPx - fabSizePx)
                fabInitialized = true
            }
        }
    NavHost(
        navController = navController,
        startDestination = Screen.Home.route,
        // UNIFIED TRANSITIONS - Simple and consistent
        // Forward: slide in from right
        enterTransition = {
            fadeIn(animationSpec = tween(NavEnterDuration)) +
            slideInHorizontally(initialOffsetX = { it / 4 }, animationSpec = tween(NavEnterDuration))
        },
        // Forward: fade out current screen
        exitTransition = {
            fadeOut(animationSpec = tween(NavExitDuration))
        },
        // Back: fade in previous screen
        popEnterTransition = {
            fadeIn(animationSpec = tween(NavEnterDuration))
        },
        // Back: slide out to right
        popExitTransition = {
            fadeOut(animationSpec = tween(NavExitDuration)) +
            slideOutHorizontally(targetOffsetX = { it / 4 }, animationSpec = tween(NavExitDuration))
        }
    ) {
        composable(
            route = Screen.Home.route,
            // EXCEPTION: Home button from detail/project should fade only (context jump)
            enterTransition = {
                val fromDetailOrProject = initialState.destination.route?.startsWith("detail/") == true ||
                                         initialState.destination.route?.startsWith("project") == true
                if (fromDetailOrProject) {
                    // Fade only - jumping contexts, not navigating linearly
                    fadeIn(animationSpec = tween(NavEnterDuration))
                } else {
                    // Use default (slide from right)
                    null
                }
            },
            exitTransition = {
                val goingToDetailOrProject = targetState.destination.route?.startsWith("detail/") == true ||
                                            targetState.destination.route?.startsWith("project") == true
                if (goingToDetailOrProject) {
                    // Slide out left to coordinate with detail sliding in from right
                    fadeOut(animationSpec = tween(NavExitDuration)) + slideOutHorizontally(
                        targetOffsetX = { -it / 4 },
                        animationSpec = tween(NavExitDuration)
                    )
                } else {
                    // Use default (fade)
                    null
                }
            }
        ) {
            HomeScreen(
                graphExplorerUrl = graphExplorerUrl,
                isDarkTheme = darkTheme,
                lastVisitedResource = resourceHistory.firstOrNull()?.uuid ?: lastVisitedResource,
                lastVisitedResourceName = resourceHistory.firstOrNull()?.name ?: lastVisitedResourceName,
                apiKey = apiKey,
                accountId = activeAccountId,
                onScanClick = {
                    if (apiKey.isNullOrBlank()) {
                        navController.navigate(Screen.SettingsAccount.route)
                    } else {
                        viewModel.reset()
                        navController.navigate(Screen.Scanner.route) {
                            launchSingleTop = true
                        }
                    }
                },
                onManualEntry = { uuid ->
                    if (apiKey.isNullOrBlank()) {
                        navController.navigate(Screen.SettingsAccount.route)
                    } else {
                        val historyItem = resourceHistory.firstOrNull { it.uuid == uuid }
                        when (historyItem?.resourceType) {
                            "project" -> navigateToProject(uuid)
                            "instrument" -> navigateToInstrument(uuid)
                            else -> navController.navigate(Screen.Detail.createRoute(uuid))
                        }
                    }
                },
                onBrowseProjects = {
                    if (apiKey.isNullOrBlank()) {
                        navController.navigate(Screen.SettingsAccount.route)
                    } else {
                        navController.navigate(Screen.Projects.route)
                    }
                },
                onBrowseInstruments = {
                    if (apiKey.isNullOrBlank()) {
                        navController.navigate(Screen.SettingsAccount.route)
                    } else {
                        navController.navigate(Screen.Instruments.route)
                    }
                },
                onSettingsClick = {
                    navController.navigate(Screen.Settings.route)
                },
                onAccountClick = {
                    navController.navigate(Screen.SettingsAccount.route)
                },
                onHistory = {
                    navController.navigate(Screen.History.route)
                },
                onSearch = {
                    navController.navigate(Screen.Search.route)
                },
                pinnedProjects = pinnedProjects - archivedProjects,
                syncedProjects = syncedProjects,
                onProjectClick = navigateToProject,
                onTogglePinnedProject = togglePinnedProject,
                pinnedInstruments = pinnedInstruments,
                onInstrumentClick = navigateToInstrument,
                onTogglePinnedInstrument = togglePinnedInstrument,
                onCreateSample = {
                    navController.navigate(Screen.CreateSample.createRoute())
                },
                onCreateDataset = {
                    navController.navigate(Screen.CreateDataset.createRoute())
                },
                canCreateSample = userProfile?.capabilities?.canCreateSample ?: true,
                canCreateDataset = userProfile?.capabilities?.canCreateDataset ?: true,
                isSyncing = isSyncing
            )
        }

        composable(Screen.Scanner.route) {
            ScannerScreen(
                onResourceResolved = { resourceMfid ->
                    navController.navigate(Screen.Detail.createRoute(resourceMfid))
                },
                onProjectResolved = { projectMfid ->
                    navController.navigate(Screen.ProjectDetail.createRoute(projectMfid))
                },
                onBack = navigateBack
            )
        }

        composable(Screen.Settings.route) {
            SettingsScreen(
                currentApiKey = apiKey,
                userUsername = userUsername,
                syncedCount = syncedProjects.size,
                totalProjectCount = repository.getCachedProjects()?.size ?: 0,
                canManageServiceAccounts = userProfile?.capabilities?.canManageServiceAccounts == true,
                onNavigateToAccount = { navController.navigate(Screen.SettingsAccount.route) },
                onNavigateToApi = { navController.navigate(Screen.SettingsApi.route) },
                onNavigateToAppearance = { navController.navigate(Screen.SettingsAppearance.route) },
                onNavigateToCache = { navController.navigate(Screen.SettingsCache.route) },
                onNavigateToSearch = { navController.navigate(Screen.SettingsSearch.route) },
                onNavigateToSyncedProjects = { navController.navigate(Screen.SyncedProjects.createRoute(firstRun = false)) },
                onNavigateToServiceAccounts = { navController.navigate(Screen.SettingsServiceAccounts.route) },
                onNavigateToAbout = { navController.navigate(Screen.SettingsAbout.route) },
                onNavigateToTypography = { navController.navigate(Screen.SettingsTypography.route) },
                onBack = navigateBack,
                onHome = navigateHome
            )
        }

        composable(Screen.SettingsServiceAccounts.route) {
            val serviceAccountsViewModel: ServiceAccountsViewModel = koinViewModel()
            ServiceAccountsScreen(
                viewModel = serviceAccountsViewModel,
                onBack = navigateBack,
                onHome = navigateHome,
                onSignInAgain = {
                    serviceAccountsViewModel.clearSignInPrompt()
                    navController.navigate(Screen.BrowserLogin.createRoute(stepUp = true))
                }
            )
        }

        composable(Screen.SettingsApi.route) {
            ApiSettingsScreen(
                currentApiBaseUrl = apiBaseUrl,
                currentGraphExplorerUrl = graphExplorerUrl,
                onApiBaseUrlSave = { url -> scope.launch {
                    try {
                        if (url.trimEnd('/') != apiBaseUrl.trimEnd('/')) {
                            val revoked = sessions.signOut()
                            apiClient.setApiKey("")
                            if (!revoked) showToast(platformCtx, "Signed out locally. The previous server could not end the session remotely.")
                        }
                        prefs.saveApiBaseUrl(url)
                        apiClient.setBaseUrl(url)
                        repository.invalidateAll()
                        PersistentProjectCache.clear(platformCtx)
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        showToast(platformCtx, "Could not update the server or clear saved credentials. Please try again.")
                    }
                } },
                onGraphExplorerUrlSave = { url -> scope.launch { prefs.saveGraphExplorerUrl(url) } },
                onBack = navigateBack,
                onHome = navigateHome
            )
        }

        composable(
            route = Screen.BrowserLogin.route,
            arguments = listOf(navArgument("stepUp") { type = NavType.StringType; defaultValue = "false" })
        ) { backStackEntry ->
            val stepUp = backStackEntry.savedStateHandle.get<String>("stepUp")?.toBoolean() ?: false
            BrowserLoginScreen(
                viewModel = koinViewModel { parametersOf(stepUp) },
                onBack = navigateBack,
                onSignedIn = {
                    if (stepUp) {
                        showToast(platformCtx, "Signed in. Try again to continue.")
                    } else {
                        apiClient.setApiKey("")
                        repository.invalidateAll()
                        showToast(platformCtx, "Signed in")
                    }
                    navController.popBackStack()
                }
            )
        }

        composable(Screen.SettingsAppearance.route) {
            AppearanceSettingsScreen(
                currentThemeMode = themeMode,
                currentAccentColor = accentColor,
                currentAccentContrast = accentContrast,
                currentFloatingScanButton = floatingScanButton,
                currentUseDynamicColor = useDynamicColor,
                currentDefaultProjectTab = defaultProjectTab,
                onThemeModeSave = { mode -> scope.launch { prefs.saveThemeMode(mode) } },
                onAccentColorSave = { color -> scope.launch { prefs.saveAccentColor(color) } },
                onAccentContrastSave = { contrast -> scope.launch { prefs.saveAccentContrast(contrast) } },
                onUseDynamicColorSave = { enabled -> scope.launch { prefs.saveUseDynamicColor(enabled) } },
                onFloatingScanButtonSave = { enabled -> scope.launch { prefs.saveFloatingScanButton(enabled) } },
                onDefaultProjectTabSave = { tab -> scope.launch { prefs.saveDefaultProjectTab(tab) } },
                onBack = navigateBack,
                onHome = navigateHome
            )
        }

        composable(Screen.SettingsSearch.route) {
            SearchSettingsScreen(
                currentPeopleResultLimit = peopleResultLimit,
                currentProjectResultLimit = projectResultLimit,
                onPeopleResultLimitSave = { limit -> scope.launch { prefs.savePeopleResultLimit(limit) } },
                onProjectResultLimitSave = { limit -> scope.launch { prefs.saveProjectResultLimit(limit) } },
                onBack = navigateBack,
                onHome = navigateHome
            )
        }

        composable(Screen.SettingsAbout.route) {
            AboutSettingsScreen(
                isDarkTheme = darkTheme,
                onBack = navigateBack,
                onHome = navigateHome
            )
        }

        composable(Screen.SettingsTypography.route) {
            TypographySettingsScreen(
                onBack = navigateBack,
                onHome = navigateHome
            )
        }

        composable(Screen.CompleteProfile.route) {
            val accountViewModel: AccountViewModel = koinViewModel()
            CompleteProfileScreen(
                viewModel = accountViewModel,
                onDone = { navController.popBackStack() }
            )
        }

        composable(Screen.SettingsAccount.route) {
            val accountViewModel: AccountViewModel = koinViewModel()
            AccountScreen(
                viewModel = accountViewModel,
                onBack = navigateBack,
                onHome = navigateHome,
                onNavigateToBrowserLogin = { navController.navigate(Screen.BrowserLogin.createRoute()) },
                onAccountCredentialsChanging = {
                    repository.invalidateAll()
                    scope.launch { PersistentProjectCache.clear(platformCtx) }
                },
                onUserClick = { identifier ->
                    navController.navigate(Screen.UserProfile.createRoute(identifier))
                },
                onResourceClick = { type, id ->
                    when (type) {
                        "project" -> navigateToProject(id)
                        "instrument" -> navigateToInstrument(id)
                        else -> navController.navigate(Screen.Detail.createRoute(id))
                    }
                }
            )
        }

        composable(Screen.SettingsCache.route) {
            CacheSettingsScreen(
                onBack = navigateBack,
                onHome = navigateHome
            )
        }

        composable(
            route = Screen.SyncedProjects.route,
            arguments = listOf(
                navArgument("firstRun") { type = NavType.StringType; defaultValue = "false" }
            )
        ) { backStackEntry ->
            val firstRun = backStackEntry.savedStateHandle.get<String>("firstRun")?.toBoolean() ?: false
            SyncPickerScreen(
                isFirstRun = firstRun,
                onDone = navigateBack,
                onBack = navigateBack
            )
        }

        composable(
            route = Screen.Detail.route,
            arguments = listOf(
                navArgument("mfid") { type = NavType.StringType },
                navArgument("groupBy") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("sequence") { type = NavType.StringType; nullable = true; defaultValue = null }
            )
            // Uses all default transitions - even sibling navigation
        ) { backStackEntry ->
            val mfid = backStackEntry.savedStateHandle.get<String>("mfid") ?: ""
            val siblingGroupBy = backStackEntry.savedStateHandle.get<String>("groupBy")?.takeIf { it.isNotBlank() }

            LaunchedEffect(mfid) {
                viewModel.reset()
                viewModel.fetchResource(mfid)
            }

            // Reset horizontal translation for ALL states to prevent diagonal animation
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = 0f
                    }
            ) {
                AnimatedContent(
                    targetState = uiState,
                    // All Success states share the same composable instance so that
                    // isRefreshing changes recompose (not recreate) ResourceDetailScreen.
                    // This preserves pullRefreshState so endRefresh() is called correctly.
                    contentKey = { state ->
                        when (state) {
                            is UiState.Idle    -> "idle"
                            is UiState.Loading -> "loading"
                            // Treat a stale success (wrong resource still loaded) as loading
                            // so the old resource never flashes during navigation
                            is UiState.Success -> if (state.uuid == mfid) "success" else "loading"
                            is UiState.Error   -> "error"
                        }
                    },
                    transitionSpec = {
                        // All transitions fade smoothly to work with NavGraph slide
                        fadeIn(tween(NavExitDuration)) togetherWith fadeOut(tween(NavExitDuration))
                    },
                    label = "resource state"
                ) { state ->
                when (state) {
                    is UiState.Idle -> {
                        // Shown for the 1-2 frames before LaunchedEffect fires fetchResource.
                        // Plain background so there is no transparent/white flash on entry.
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background)
                        )
                    }
                    is UiState.Loading -> {
                        Scaffold(
                            topBar = {
                                AppTopBar(
                                    title = "Loading...",
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        ) { padding ->
                            LoadingContent(
                                title = "Loading Resource",
                                modifier = Modifier.padding(padding)
                            )
                        }
                    }
                is UiState.Success -> if (state.uuid != mfid) {
                    // Stale state from a previous navigation — show blank background
                    // rather than flashing the wrong resource. LaunchedEffect will
                    // call reset() + fetchResource(mfid) momentarily.
                    Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                } else {
                    ResourceDetailScreen(
                        uuid = mfid,
                        isRefreshing = state.isRefreshing,
                        graphExplorerUrl = graphExplorerUrl,
                        siblingGroupBy = siblingGroupBy,
                        sequenceId = backStackEntry.savedStateHandle.get<String>("sequence"),
                        onSaveToHistory = { uuid, name, resourceType, projectId ->
                            scope.launch {
                                prefs.saveLastVisitedResource(uuid, name)
                                repository.recordRecentResourceVisit(prefs, uuid, name, resourceType, projectId)
                            }
                        },
                        onBack = {
                            navController.popBackStack()
                        },
                        onNavigateToResource = { newMfid ->
                            navController.navigate(Screen.Detail.createRoute(newMfid))
                        },
                        onNavigateToProject = navigateToProject,
                        onNavigateToInstrument = navigateToInstrument,
                        onHome = navigateHome,
                        onRefresh = { uuid ->
                            viewModel.refreshResource(uuid)
                        },
                        getCardState = { key -> viewModel.getCardState(mfid, key) },
                        onCardStateChange = { key, value -> viewModel.setCardState(mfid, key, value) },
                        deletionRequestSubmissionState = deletionRequestSubmissionState,
                        onRequestDeletion = viewModel::submitDeletionRequest,
                        onClearDeletionRequestSubmission = viewModel::clearDeletionRequestSubmission,
                        deletionRequestReviewState = deletionRequestReviewState,
                        onReviewDeletionRequest = viewModel::reviewDeletionRequest,
                        onClearDeletionRequestReview = viewModel::clearDeletionRequestReview,
                        associatedFileActionStates = associatedFileActionStates,
                        onResolveAssociatedFileAction = viewModel::resolveAssociatedFileAction,
                        onClearAssociatedFileAction = viewModel::clearAssociatedFileAction,
                        thumbnailMutationStates = thumbnailMutationStates,
                        onDeleteThumbnail = viewModel::deleteThumbnail,
                        onUpdateThumbnail = viewModel::updateThumbnail,
                        onNavigateToAddFiles = { datasetUuid ->
                            navController.navigate(Screen.AddFiles.createRoute(datasetUuid))
                        },
                        onNavigateToEdit = { uuid ->
                            navController.navigate(Screen.EditResource.createRoute(uuid))
                        },
                        onNavigateToManageAccess = { uuid ->
                            navController.navigate(Screen.ManageResourceAccess.createRoute(uuid))
                        },
                        onNavigateToUser = { identifier ->
                            navController.navigate(Screen.UserProfile.createRoute(identifier))
                        },
                        canCreateSample = userProfile?.capabilities?.canCreateSample ?: true,
                        canCreateDataset = userProfile?.capabilities?.canCreateDataset ?: true,
                        recentHistory = resourceHistory,
                        onDuplicate = { resource ->
                            when (resource) {
                                is Sample -> {
                                    DuplicateHolder.putSample(DuplicateHolder.SamplePrefill(
                                        name = resource.name,
                                        type = resource.sampleType,
                                        description = resource.description,
                                        timestamp = resource.timestamp,
                                        projectId = resource.resolvedProjectId
                                    ))
                                    navController.navigate(Screen.CreateSample.createRoute())
                                }
                                is Dataset -> {
                                    DuplicateHolder.putDataset(DuplicateHolder.DatasetPrefill(
                                        name = resource.name,
                                        measurement = resource.measurement,
                                        instrumentId = resource.resolvedInstrumentId,
                                        instrumentName = resource.resolvedInstrumentName,
                                        dataFormat = resource.dataFormat,
                                        sessionName = resource.sessionName,
                                        timestamp = resource.timestamp,
                                        projectId = resource.resolvedProjectId
                                    ))
                                    navController.navigate(Screen.CreateDataset.createRoute())
                                }
                            }
                        }
                    )
                } // end else (correct resource)
                is UiState.Error -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                        contentAlignment = Alignment.Center
                    ) {
                        Card(
                            modifier = Modifier
                                .padding(32.dp)
                                .fillMaxWidth(0.9f),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                AppIcon(AppIcons.Error,
                                    modifier = Modifier.size(64.dp),
                                    tint = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Text(
                                    text = "Unable to Load Resource",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = state.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    textAlign = TextAlign.Center
                                )

                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant
                                )

                                Text(
                                    text = "Possible causes:",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )

                                Column(
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    ErrorHint("• Invalid or incorrect MFID")
                                    ErrorHint("• Network connection issues")
                                    ErrorHint("• Not signed in")
                                    ErrorHint("• Resource not found in system")
                                }

                                Spacer(modifier = Modifier.height(8.dp))

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { navController.popBackStack() }
                                    ) {
                                        AppIcon(AppIcons.Back, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Go Back")
                                    }
                                    Button(
                                        onClick = { viewModel.fetchResource(mfid) }
                                    ) {
                                        AppIcon(AppIcons.Refresh, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Retry")
                                    }
                                }
                            }
                        }
                    }
                }
            }
            } // end AnimatedContent
            } // end Box wrapper
        }

        composable(
            route = Screen.EditResource.route,
            arguments = listOf(navArgument("mfid") { type = NavType.StringType })
        ) { backStackEntry ->
            val mfid = backStackEntry.savedStateHandle.get<String>("mfid") ?: ""
            EditResourceScreen(
                uuid = mfid,
                onBack = navigateBack,
                onSaved = { navController.popBackStack() },
                onOpenMetadataEditor = { navController.navigate(Screen.MetadataEditor.route) },
                onHome = navigateHome
            )
        }

        composable(
            route = Screen.ManageResourceAccess.route,
            arguments = listOf(navArgument("mfid") { type = NavType.StringType })
        ) { backStackEntry ->
            val mfid = backStackEntry.savedStateHandle.get<String>("mfid") ?: ""
            ManageResourceAccessScreen(
                resourceMfid = mfid,
                onBack = navigateBack,
                onHome = navigateHome
            )
        }

        composable(Screen.Projects.route) {
            val setupComplete by prefs.syncSetupComplete.collectAsStateWithLifecycle()
            LaunchedEffect(setupComplete) {
                if (!setupComplete && navController.currentDestination?.route == Screen.Projects.route) {
                    navController.navigate(Screen.SyncedProjects.createRoute(firstRun = true))
                }
            }
            ProjectsListScreen(
                onBack = navigateBack,
                onHome = navigateHome,
                onProjectClick = navigateToProject,
                pinnedProjects = pinnedProjects,
                onTogglePin = togglePinnedProject,
                archivedProjects = archivedProjects,
                onToggleArchive = toggleArchivedProject,
                syncedProjects = syncedProjects,
                onToggleSync = toggleProjectSync,
                onManageSyncedProjects = { navController.navigate(Screen.SyncedProjects.createRoute(firstRun = false)) },
                onCreateProject = { navController.navigate(Screen.CreateProject.route) },
                canCreateProject = userProfile?.capabilities?.canCreateProject ?: true,
                onManageProject = { projectId -> navController.navigate(Screen.ManageProject.createRoute(projectId)) },
                currentUserOrcid = userOrcid,
                accountId = activeAccountId
            )
        }

        composable(
            route = Screen.ProjectDetail.route,
            arguments = listOf(navArgument("projectReference") { type = NavType.StringType })
            // Uses all default transitions
        ) { backStackEntry ->
            val projectReference = backStackEntry.savedStateHandle.get<String>("projectReference") ?: ""
            if (!isMfidReference(projectReference)) {
                LaunchedEffect(projectReference) {
                    when (val result = repository.fetchProject(projectReference)) {
                        is crucible.lens.data.api.ApiResult.Success -> {
                            navController.navigate(Screen.ProjectDetail.createRoute(result.data.uniqueId)) {
                                popUpTo(backStackEntry.destination.id) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                        is crucible.lens.data.api.ApiResult.Error -> {
                            showToast(platformCtx, "Could not open project. ${failureReason(result.code)}")
                            navController.popBackStack()
                        }
                    }
                }
                LoadingContent(title = "Opening project")
                return@composable
            }
            val routedProject by repository.observeProject(projectReference).collectAsStateWithLifecycle(
                initialValue = repository.getCachedProject(projectReference)
            )
            val projectSlug = routedProject?.projectId
            val projectMfid = routedProject?.uniqueId ?: projectReference
            LaunchedEffect(routedProject?.uniqueId, routedProject?.title, routedProject?.projectId) {
                val proj = routedProject ?: return@LaunchedEffect
                repository.recordRecentResourceVisit(
                    prefs = prefs,
                    uuid = proj.uniqueId,
                    name = proj.title ?: proj.projectId,
                    resourceType = "project",
                    projectId = proj.projectId
                )
            }
            ProjectDetailScreen(
                projectReference = projectReference,
                graphExplorerUrl = graphExplorerUrl,
                onBack = navigateBack,
                onHome = navigateHome,
                onResourceClick = { mfid, sequence ->
                    navController.navigate(Screen.Detail.createRoute(mfid, sequence = sequence))
                },
                isPinned = projectMfid in pinnedProjects,
                onTogglePin = { togglePinnedProject(projectMfid) },
                isSynced = projectMfid in syncedProjects,
                onToggleSync = { toggleProjectSync(projectMfid) },
                onCreateSample = {
                    projectSlug?.let { navController.navigate(Screen.CreateSample.createRoute(it)) }
                },
                onCreateDataset = {
                    projectSlug?.let { navController.navigate(Screen.CreateDataset.createRoute(it)) }
                },
                canCreateSample = userProfile?.capabilities?.canCreateSample ?: true,
                canCreateDataset = userProfile?.capabilities?.canCreateDataset ?: true,
                onManageProject = {
                    navController.navigate(Screen.ManageProject.createRoute(projectMfid))
                },
                onUserClick = { identifier ->
                    navController.navigate(Screen.UserProfile.createRoute(identifier))
                },
                currentUserOrcid = userOrcid,
                accountId = activeAccountId
            )
        }

        composable(
            route = Screen.ManageProject.route,
            arguments = listOf(navArgument("projectReference") { type = NavType.StringType })
        ) { backStackEntry ->
            val projectReference = backStackEntry.savedStateHandle.get<String>("projectReference") ?: ""
            val manageViewModel: ManageProjectViewModel = koinViewModel()
            val currentUserProfile by prefs.userProfile.collectAsStateWithLifecycle()
            LaunchedEffect(projectReference) { manageViewModel.init(projectReference, currentUserProfile?.uniqueId) }
            ManageProjectScreen(
                viewModel = manageViewModel,
                onBack = navigateBack,
                onHome = navigateHome,
                onUserClick = { identifier ->
                    navController.navigate(Screen.UserProfile.createRoute(identifier))
                },
                onResourceClick = { type, id ->
                    when (type) {
                        "project" -> navigateToProject(id)
                        "instrument" -> navigateToInstrument(id)
                        else -> navController.navigate(Screen.Detail.createRoute(id))
                    }
                }
            )
        }

        composable(Screen.Instruments.route) { backStackEntry ->
            val refreshKey by backStackEntry.savedStateHandle
                .getStateFlow("instrumentRefreshKey", 0)
                .collectAsStateWithLifecycle()
            InstrumentListScreen(
                onBack = navigateBack,
                onHome = navigateHome,
                onInstrumentClick = navigateToInstrument,
                onCreateInstrument = { navController.navigate(Screen.CreateInstrument.route) },
                canRegisterInstrument = userProfile?.capabilities?.canRegisterInstrument
                    ?: (userProfile?.isServiceAccount == false),
                refreshKey = refreshKey,
                pinnedInstruments = pinnedInstruments,
                onTogglePin = togglePinnedInstrument,
                hiddenInstruments = hiddenInstruments,
                onToggleHide = toggleHiddenInstrument
            )
        }

        composable(Screen.CreateInstrument.route) {
            CreateInstrumentScreen(
                onBack = navigateBack,
                onCreated = { instrumentMfid ->
                    navController.previousBackStackEntry?.savedStateHandle?.let { handle ->
                        handle["instrumentRefreshKey"] = handle.get<Int>("instrumentRefreshKey")?.plus(1) ?: 1
                    }
                    navController.popBackStack()
                    navController.navigate(Screen.ManageInstrument.createRoute(instrumentMfid))
                },
                onHome = navigateHome
            )
        }

        composable(
            route = Screen.InstrumentDetail.route,
            arguments = listOf(navArgument("instrumentId") { type = NavType.StringType })
        ) { backStackEntry ->
            val instrumentId = backStackEntry.savedStateHandle.get<String>("instrumentId") ?: ""
            if (!isMfidReference(instrumentId)) {
                LaunchedEffect(instrumentId) {
                    when (val result = repository.fetchInstrument(instrumentId)) {
                        is crucible.lens.data.api.ApiResult.Success -> {
                            navController.navigate(Screen.InstrumentDetail.createRoute(result.data.uniqueId)) {
                                popUpTo(backStackEntry.destination.id) { inclusive = true }
                                launchSingleTop = true
                            }
                        }
                        is crucible.lens.data.api.ApiResult.Error -> {
                            showToast(platformCtx, "Could not open instrument. ${failureReason(result.code)}")
                            navController.popBackStack()
                        }
                    }
                }
                LoadingContent(title = "Opening instrument")
                return@composable
            }
            val routedInstrument by repository.observeInstrument(instrumentId).collectAsStateWithLifecycle(
                initialValue = repository.getCachedInstrument(instrumentId)
            )
            LaunchedEffect(routedInstrument?.uniqueId, routedInstrument?.instrumentName) {
                val inst = routedInstrument ?: return@LaunchedEffect
                repository.recordRecentResourceVisit(
                    prefs = prefs,
                    uuid = inst.uniqueId,
                    name = inst.instrumentName ?: inst.instrumentId ?: inst.uniqueId,
                    resourceType = "instrument",
                    projectId = null
                )
            }
            InstrumentDetailScreen(
                instrumentId = instrumentId,
                isPinned = instrumentId in pinnedInstruments,
                onTogglePin = { togglePinnedInstrument(instrumentId) },
                onBack = navigateBack,
                onHome = navigateHome,
                onDatasetClick = { mfid, sequence ->
                    navController.navigate(Screen.Detail.createRoute(mfid, sequence = sequence))
                },
                onManageInstrument = {
                    navController.navigate(Screen.ManageInstrument.createRoute(instrumentId))
                },
                graphExplorerUrl = graphExplorerUrl
            )
        }

        composable(
            route = Screen.ManageInstrument.route,
            arguments = listOf(navArgument("instrumentId") { type = NavType.StringType })
        ) { backStackEntry ->
            val instrumentId = backStackEntry.savedStateHandle.get<String>("instrumentId") ?: ""
            val manageViewModel: ManageInstrumentViewModel = koinViewModel()
            val currentUserProfile by prefs.userProfile.collectAsStateWithLifecycle()
            LaunchedEffect(instrumentId, currentUserProfile?.uniqueId) {
                manageViewModel.init(instrumentId, currentUserProfile?.uniqueId)
            }
            ManageInstrumentScreen(
                viewModel = manageViewModel,
                onBack = navigateBack,
                onHome = navigateHome,
                onUserClick = { identifier -> navController.navigate(Screen.UserProfile.createRoute(identifier)) }
            )
        }

        composable(
            route = Screen.CreateSample.route,
            arguments = listOf(navArgument("projectId") { type = NavType.StringType; defaultValue = "" })
        ) { backStackEntry ->
            val projectId = backStackEntry.savedStateHandle.get<String>("projectId")?.ifBlank { null }
            CreateSampleScreen(
                initialProjectId = projectId,
                onBack = navigateBack,
                onCreated = { uuid ->
                    navController.popBackStack()
                    navController.navigate(Screen.Detail.createRoute(uuid))
                },
                onOpenMetadataEditor = { navController.navigate(Screen.MetadataEditor.route) },
                onHome = navigateHome
            )
        }

        composable(
            route = Screen.CreateDataset.route,
            arguments = listOf(navArgument("projectId") { type = NavType.StringType; defaultValue = "" })
        ) { backStackEntry ->
            val projectId = backStackEntry.savedStateHandle.get<String>("projectId")?.ifBlank { null }
            CreateDatasetScreen(
                initialProjectId = projectId,
                onBack = navigateBack,
                onCreated = { uuid ->
                    navController.popBackStack()
                    navController.navigate(Screen.Detail.createRoute(uuid))
                },
                onOpenMetadataEditor = { navController.navigate(Screen.MetadataEditor.route) },
                onOpenFilesScreen = { navController.navigate(Screen.AddFiles.createRoute()) },
                onHome = navigateHome
            )
        }

        composable(Screen.CreateProject.route) {
            CreateProjectScreen(
                onBack = navigateBack,
                onCreated = { projectId ->
                    navController.popBackStack()
                    navController.navigate(Screen.ProjectDetail.createRoute(projectId))
                },
                onHome = navigateHome
            )
        }

        composable(
            route = Screen.AddFiles.route,
            arguments = listOf(navArgument("datasetId") { type = NavType.StringType; defaultValue = "" })
        ) { backStackEntry ->
            val datasetId = backStackEntry.savedStateHandle.get<String>("datasetId")?.ifBlank { null }
            AddFilesScreen(
                onBack = navigateBack,
                onDone = {
                    if (datasetId != null) viewModel.refreshThumbnails(datasetId)
                    navigateBack()
                },
                datasetUuid = datasetId
            )
        }

        composable(Screen.MetadataEditor.route) {
            MetadataEditorScreen(
                onBack = {
                    // Signal the edit sheet to reopen — MetadataHolder.metadata still holds
                    // the original (unedited) value, so the sheet reopens unchanged.
                    MetadataHolder.isDirty = true
                    navigateBack()
                },
                onDone = {
                    navController.previousBackStackEntry
                        ?.savedStateHandle
                        ?.set("metadata_updated", true)
                    navController.popBackStack()
                }
            )
        }

        composable(Screen.UserProfile.route) { backStackEntry ->
            val identifier = backStackEntry.savedStateHandle.get<String>("identifier") ?: return@composable
            val userProfileViewModel: UserProfileViewModel = koinViewModel()
            UserProfileScreen(
                viewModel = userProfileViewModel,
                identifier = identifier,
                onBack = navigateBack,
                onHome = navigateHome
            )
        }

        composable(Screen.History.route) {
            var isHistoryRefreshing by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                if (!apiKey.isNullOrBlank()) {
                    repository.syncRecentResources(prefs)
                }
            }
            HistoryScreen(
                history = resourceHistory,
                isRefreshing = isHistoryRefreshing,
                onRefresh = {
                    scope.launch {
                        isHistoryRefreshing = true
                        try {
                            repository.syncRecentResources(prefs)
                        } finally {
                            isHistoryRefreshing = false
                        }
                    }
                },
                onBack = navigateBack,
                onHome = navigateHome,
                onSearch = navigateSearch,
                onItemClick = { item ->
                    when (item.resourceType) {
                        "project" -> navigateToProject(item.uuid)
                        "instrument" -> navigateToInstrument(item.uuid)
                        else -> navController.navigate(Screen.Detail.createRoute(item.uuid))
                    }
                },
                onDeleteItem = { uuid ->
                    scope.launch { repository.deleteRecentResourceItem(prefs, uuid) }
                },
                onRestoreItem = { item ->
                    scope.launch {
                        repository.recordRecentResourceVisit(
                            prefs = prefs,
                            uuid = item.uuid,
                            name = item.name,
                            resourceType = item.resourceType,
                            projectId = item.projectId
                        )
                    }
                },
                onClearHistory = {
                    scope.launch { repository.clearAllRecentResources(prefs) }
                },
                graphExplorerUrl = graphExplorerUrl
            )
        }

        composable(
            route = Screen.Search.route,
            enterTransition = { fadeIn(animationSpec = tween(NavEnterDuration)) },
            exitTransition = { fadeOut(animationSpec = tween(NavExitDuration)) },
            popEnterTransition = { fadeIn(animationSpec = tween(NavEnterDuration)) },
            popExitTransition = { fadeOut(animationSpec = tween(NavExitDuration)) }
        ) {
            SearchScreen(
                apiKey = apiKey,
                userOrcid = userOrcid,
                graphExplorerUrl = graphExplorerUrl,
                onBack = navigateBack,
                onHome = navigateHome,
                onResourceClick = { uuid ->
                    navController.navigate(Screen.Detail.createRoute(uuid))
                },
                onCollectionResourceClick = { uuid, sequence ->
                    navController.navigate(Screen.Detail.createRoute(uuid, sequence = sequence))
                },
                onProjectClick = navigateToProject,
                onUserClick = { identifier ->
                    navController.navigate(Screen.UserProfile.createRoute(identifier))
                }
            )
        }
    } // end NavHost

    if (showFab && fabInitialized) {
        FloatingActionButton(
            onClick = {
                if (!apiKey.isNullOrBlank()) {
                    viewModel.reset()
                    navController.navigate(Screen.Scanner.route) {
                        launchSingleTop = true
                    }
                } else {
                    navController.navigate(Screen.Settings.route)
                }
            },
            modifier = Modifier
                .offset { IntOffset(fabOffsetX.value.roundToInt(), fabOffsetY.value.roundToInt()) }
                .pointerInput(Unit) {
                    val fabSnapSpec = spring<Float>(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow)
                    fun snapToEdge() {
                        val distLeft   = fabOffsetX.value
                        val distRight  = screenWidthPx  - fabSizePx - fabOffsetX.value
                        val distTop    = fabOffsetY.value
                        val distBottom = screenHeightPx - fabSizePx - fabOffsetY.value
                        val xBounds = marginPx..(screenWidthPx  - fabSizePx - marginPx)
                        val yBounds = marginPx..(screenHeightPx - fabSizePx - marginPx)
                        if (minOf(distLeft, distRight) <= minOf(distTop, distBottom)) {
                            val targetX = if (distLeft <= distRight) marginPx else screenWidthPx - fabSizePx - marginPx
                            fabScope.launch { fabOffsetX.animateTo(targetX, animationSpec = fabSnapSpec) }
                            fabScope.launch { fabOffsetY.animateTo(fabOffsetY.value.coerceIn(yBounds), animationSpec = fabSnapSpec) }
                        } else {
                            val targetY = if (distTop <= distBottom) marginPx else screenHeightPx - fabSizePx - marginPx
                            fabScope.launch { fabOffsetY.animateTo(targetY, animationSpec = fabSnapSpec) }
                            fabScope.launch { fabOffsetX.animateTo(fabOffsetX.value.coerceIn(xBounds), animationSpec = fabSnapSpec) }
                        }
                    }
                    detectDragGestures(
                        onDragEnd = { snapToEdge() },
                        onDragCancel = { snapToEdge() }
                    ) { _, dragAmount ->
                        fabScope.launch {
                            fabOffsetX.snapTo((fabOffsetX.value + dragAmount.x).coerceIn(0f, screenWidthPx - fabSizePx))
                            fabOffsetY.snapTo((fabOffsetY.value + dragAmount.y).coerceIn(0f, screenHeightPx - fabSizePx))
                        }
                    }
                },
            containerColor = MaterialTheme.colorScheme.primary
        ) {
            AppIcon(AppIcons.ScanQr,
                tint = MaterialTheme.colorScheme.onPrimary
            )
        }
    }
    ToastHost()
    } // end BoxWithConstraints
}

@Composable
private fun ErrorHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onErrorContainer
    )
}
