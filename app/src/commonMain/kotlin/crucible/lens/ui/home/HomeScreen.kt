@file:OptIn(ExperimentalMaterial3Api::class)
package crucible.lens.ui.home
import androidx.compose.material3.ExperimentalMaterial3Api
import crucible.lens.ui.common.AppElevation
import crucible.lens.ui.common.AppIcon
import crucible.lens.ui.common.AppIconToken
import crucible.lens.ui.common.AppIcons
import crucible.lens.platform.*


import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color


import androidx.lifecycle.compose.collectAsStateWithLifecycle
import crucible.lens.data.model.Project
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.ui.common.AppScaffold
import crucible.lens.ui.common.ConfirmationDialog
import crucible.lens.ui.common.NotificationDot
import crucible.lens.ui.common.TaglineEnterSpec
import crucible.lens.ui.common.TaglineExitSpec
import crucible.lens.ui.common.allLoadingMessages
import crucible.lens.ui.common.fadeEndEdge
import kotlinx.coroutines.delay
import kotlin.time.Clock
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel


@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    graphExplorerUrl: String,
    isDarkTheme: Boolean,
    lastVisitedResource: String?,
    lastVisitedResourceName: String?,
    apiKey: String?,
    accountId: String?,
    modifier: Modifier = Modifier,
    onScanClick: () -> Unit,
    onManualEntry: (String) -> Unit,
    onBrowseProjects: () -> Unit,
    onBrowseInstruments: () -> Unit = {},
    onSettingsClick: () -> Unit,
    onAccountClick: () -> Unit = {},
    onHistory: () -> Unit = {},
    onSearch: () -> Unit = {},
    pinnedProjects: Set<String> = emptySet(),
    syncedProjects: Set<String> = emptySet(),
    onProjectClick: (String) -> Unit = {},
    onTogglePinnedProject: (String) -> Unit = {},
    pinnedInstruments: Set<String> = emptySet(),
    onInstrumentClick: (String) -> Unit = {},
    onTogglePinnedInstrument: (String) -> Unit = {},
    onCreateSample: () -> Unit = {},
    onCreateDataset: () -> Unit = {},
    canCreateSample: Boolean = true,
    canCreateDataset: Boolean = true,
    isSyncing: Boolean = false,
) {
    var showHelpDialog by remember { mutableStateOf(false) }
    var showEasterEggDialog by remember { mutableStateOf(false) }
    var clickCount by remember { mutableIntStateOf(0) }
    val platformContext = getPlatformContext()
    val viewModel: HomeViewModel = koinViewModel()
    var backPressedOnce by remember { mutableStateOf(false) }

    BackPressHandler(enabled = !backPressedOnce) {
        backPressedOnce = true
        showToast(platformContext, "Press back again to exit")
    }
    LaunchedEffect(backPressedOnce) {
        if (backPressedOnce) {
            delay(2000)
            backPressedOnce = false
        }
    }

    val allProjects by viewModel.projects.collectAsStateWithLifecycle()
    val allInstruments by viewModel.instruments.collectAsStateWithLifecycle()
    val fetchError by viewModel.fetchError.collectAsStateWithLifecycle()
    LaunchedEffect(accountId, apiKey) {
        viewModel.selectAccount(platformContext, accountId, syncedProjects)
        viewModel.ensureLoaded(platformContext, apiKey, accountId)
    }
    LaunchedEffect(accountId, pinnedInstruments) {
        if (accountId != null) viewModel.loadPinnedInstruments(pinnedInstruments)
    }

    val pinnedList = remember(pinnedProjects, allProjects) {
        allProjects.filter { it.uniqueId in pinnedProjects }
    }
    val pinnedInstrumentList = remember(pinnedInstruments, allInstruments) {
        allInstruments.filter { it.uniqueId in pinnedInstruments }
    }

    val isBackgroundLoading = isSyncing

    AppScaffold(
        topBar = {
            TopAppBar(
                    title = {
                        Text(
                            "Crucible Lens",
                            modifier = Modifier.clickable(
                                indication = null,
                                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                            ) {
                                clickCount++
                                if (clickCount >= 7) { showEasterEggDialog = true; clickCount = 0 }
                            }
                        )
                    },
                    actions = {
                        if (isBackgroundLoading) {
                            Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            }
                        } else {
                            IconButton(onClick = { viewModel.refresh(platformContext, apiKey, accountId) }) {
                                AppIcon(AppIcons.Refresh)
                            }
                        }
                        IconButton(onClick = { showHelpDialog = true }) { AppIcon(AppIcons.Help) }
                        IconButton(onClick = onAccountClick) { AppIcon(AppIcons.User) }
                        IconButton(onClick = onSettingsClick) { AppIcon(AppIcons.Settings) }
                    }
                )
        }
    ) { padding ->
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Fixed content — always visible, never scrolls
                HomeLogo(isDarkTheme = isDarkTheme)
                HomeSearchPill(onClick = onSearch, onScan = onScanClick)
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                HomeBrowseSection(
                    onBrowseProjects = onBrowseProjects,
                    onBrowseInstruments = onBrowseInstruments
                )
                if (canCreateSample || canCreateDataset) {
                    HomeCreateSection(onCreateSample, onCreateDataset, canCreateSample, canCreateDataset)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (lastVisitedResource != null && lastVisitedResourceName != null) {
                    HomeLastVisited(
                        name = lastVisitedResourceName,
                        onClick = { onManualEntry(lastVisitedResource) },
                        onHistory = onHistory
                    )
                }

                // Pinned section — takes remaining space and scrolls independently
                HomePinnedProjects(
                    pinnedList = pinnedList,
                    onProjectClick = onProjectClick,
                    pinnedInstrumentList = pinnedInstrumentList,
                    onInstrumentClick = onInstrumentClick,
                    onTogglePinnedProject = onTogglePinnedProject,
                    onTogglePinnedInstrument = onTogglePinnedInstrument,
                    modifier = Modifier.weight(1f)
                )

                HomeFooter(graphExplorerUrl = graphExplorerUrl)
            } // end outer Column

            // Error banner — slides in from top as an overlay
            AnimatedVisibility(
                visible = fetchError != null,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut()
            ) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    elevation = CardDefaults.cardElevation(defaultElevation = AppElevation.Level1)
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppIcon(AppIcons.Error,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            fetchError ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { viewModel.refresh(platformContext, apiKey, accountId) },
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = MaterialTheme.colorScheme.onErrorContainer
                            )
                        ) {
                            Text("Retry")
                        }
                        IconButton(
                            onClick = { viewModel.dismissError() },
                            modifier = Modifier.size(32.dp)
                        ) {
                            AppIcon(AppIcons.ClearInput,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        } // end Box
    }

    if (showHelpDialog) {
        HelpDialog(onDismiss = { showHelpDialog = false }, onSettings = { showHelpDialog = false; onSettingsClick() })
    }
    if (showEasterEggDialog) {
        EasterEggDialog(onDismiss = { showEasterEggDialog = false })
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeLogo(isDarkTheme: Boolean) {
    val taglines = remember {
        listOf(
            "Your mobile window into the Molecular Foundry's data ecosystem.",
            "Because scientists deserve decent mobile apps, too.",
            "Point. Scan. Science.",
            "The Molecular Foundry in your pocket — data only tho, the lab stays there.",
            "For when you need your sample data but left your laptop behind.",
            "Turning QR codes into knowledge, one scan at a time.",
            "Data at your fingertips. Samples in the lab. Coffee in hand.",
            "Scan first, ask questions later...",
            "Where QR codes meet 'real' science.",
            "Bridging the gap between the glove box and the couch.",
            "Your lab notebook — fits in your pocket and won't absorb spills.",
            "Track samples, not sticky notes.",
            "Less clipboard, more science.",
            "Samples have stories. Crucible helps tell them.",
            "What about the 11k project?"
        )
    }
    var tagline by remember { mutableStateOf(taglines[0]) }
    var lastTapTime by remember { mutableLongStateOf(0L) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        AppLogo(
            isDarkTheme = isDarkTheme,
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null
                ) {
                    val now = Clock.System.now().toEpochMilliseconds()
                    if (now - lastTapTime < 350L) {
                        tagline = taglines.filter { it != tagline }.random()
                        lastTapTime = 0L
                    } else {
                        lastTapTime = now
                    }
                }
        )
        AnimatedContent(
            targetState = tagline,
            modifier = Modifier.fillMaxWidth().heightIn(min = 36.dp),
            transitionSpec = {
                fadeIn(TaglineEnterSpec) togetherWith fadeOut(TaglineExitSpec)
            },
            label = "tagline"
        ) { text ->
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
            )
        }
    }
}

@Composable
private fun HomeSearchPill(onClick: () -> Unit, onScan: () -> Unit) {
    // tonalElevation has no effect once `color` is set to anything other than the default
    // `colorScheme.surface` - Compose's auto tonal-elevation blend only applies to that one role.
    // Containment here comes from the explicit `surfaceContainerHigh` role instead, per M3's
    // current guidance that surface roles aren't tied to elevation (see AppElevation's KDoc).
    // Neutral, not accent-tinted - matches M3's own SearchBar default and every other search
    // field in the app (`ui/common/SearchBar.kt`, `SearchScreen`'s expanded SearchBar); search is
    // passive input chrome, not a confirmed selection, so it stays off the secondaryContainer
    // role reserved for badges/chips.
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().height(52.dp),
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppIcon(AppIcons.Search, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Text("Search samples, datasets...", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f).padding(start = 12.dp))
            IconButton(onClick = onScan) {
                AppIcon(AppIcons.ScanQr, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun HomeBrowseSection(
    onBrowseProjects: () -> Unit,
    onBrowseInstruments: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Browse", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onBrowseProjects,
                modifier = Modifier.weight(1f).height(72.dp),
                shape = MaterialTheme.shapes.medium,
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AppIcon(AppIcons.Project, modifier = Modifier.size(28.dp))
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Projects")
                }
            }
            Button(
                onClick = onBrowseInstruments,
                modifier = Modifier.weight(1f).height(72.dp),
                shape = MaterialTheme.shapes.medium,
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AppIcon(AppIcons.Instrument, modifier = Modifier.size(28.dp))
                    Spacer(modifier = Modifier.height(4.dp))
                    Text("Instruments")
                }
            }
        }
    }
}

@Composable
private fun HomeCreateSection(
    onCreateSample: () -> Unit,
    onCreateDataset: () -> Unit,
    canCreateSample: Boolean,
    canCreateDataset: Boolean
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Create", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (canCreateSample) {
                OutlinedButton(
                    onClick = onCreateSample,
                    modifier = Modifier.weight(1f).height(52.dp),
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                ) {
                    AppIcon(AppIcons.Add, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("New Sample")
                }
            }
            if (canCreateDataset) {
                OutlinedButton(
                    onClick = onCreateDataset,
                    modifier = Modifier.weight(1f).height(52.dp),
                    shape = MaterialTheme.shapes.medium,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                ) {
                    AppIcon(AppIcons.Dataset, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("New Dataset")
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeLastVisited(name: String, onClick: () -> Unit, onHistory: () -> Unit = {}) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AppIcon(AppIcons.History, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                Text("Last Visited", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            Row(
                modifier = Modifier.clickable(onClick = onHistory),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text("See all", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                AppIcon(AppIcons.NavigateNext, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        Card(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                AppIcon(AppIcons.RecentItems, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fadeEndEdge(startFraction = 0.8f)
                ) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.basicMarquee()
                    )
                }
                AppIcon(AppIcons.NavigateNext, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun HomePinnedProjects(
    pinnedList: List<Project>,
    onProjectClick: (String) -> Unit,
    pinnedInstrumentList: List<crucible.lens.data.model.Instrument> = emptyList(),
    onInstrumentClick: (String) -> Unit = {},
    onTogglePinnedProject: (String) -> Unit = {},
    onTogglePinnedInstrument: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var pendingUnpinProjectId by remember { mutableStateOf<String?>(null) }
    var pendingUnpinInstrumentId by remember { mutableStateOf<String?>(null) }

    // Confirmation dialog for unpin
    val pendingProjectName = pendingUnpinProjectId?.let { id ->
        pinnedList.find { it.uniqueId == id || it.projectId == id }?.let { it.title ?: it.projectId } ?: id
    }
    val pendingInstrumentName = pendingUnpinInstrumentId?.let { id ->
        pinnedInstrumentList.find { it.uniqueId == id }?.instrumentName ?: id
    }
    if (pendingProjectName != null) {
        ConfirmationDialog(
            icon = AppIcons.RemovePin,
            title = "Unpin project?",
            text = "Remove \"$pendingProjectName\" from pinned items?",
            confirmLabel = "Unpin",
            onConfirm = {
                onTogglePinnedProject(pendingUnpinProjectId!!)
                pendingUnpinProjectId = null
            },
            onDismiss = { pendingUnpinProjectId = null }
        )
    }
    if (pendingInstrumentName != null) {
        ConfirmationDialog(
            icon = AppIcons.RemovePin,
            title = "Unpin instrument?",
            text = "Remove \"$pendingInstrumentName\" from pinned items?",
            confirmLabel = "Unpin",
            onConfirm = {
                onTogglePinnedInstrument(pendingUnpinInstrumentId!!)
                pendingUnpinInstrumentId = null
            },
            onDismiss = { pendingUnpinInstrumentId = null }
        )
    }

    val hasAny = pinnedList.isNotEmpty() || pinnedInstrumentList.isNotEmpty()
    Column(modifier = modifier.fillMaxWidth()) {
        // Fixed label — always visible even when cards scroll
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(bottom = 6.dp)
        ) {
            AppIcon(AppIcons.Pinned, modifier = Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
            Text("Pinned", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
        // Scrollable cards area — fade at bottom signals more content
        val pinnedScrollState = rememberScrollState()
        Box(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(pinnedScrollState),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
        if (hasAny) {
            val repository = koinInject<CrucibleRepository>()
            pinnedList.forEach { project ->
                // Only ever non-null/non-zero for projects the caller leads — DataSyncManager's
                // preload scopes this fetch to led projects.
                val pendingRequestCount by repository.observePendingJoinRequestCount(project.projectId)
                    .collectAsStateWithLifecycle(initialValue = repository.getCachedPendingJoinRequestCount(project.projectId))
                Card(
                    modifier = Modifier.fillMaxWidth().combinedClickable(
                        onClick = { onProjectClick(project.uniqueId) },
                        onLongClick = { pendingUnpinProjectId = project.uniqueId }
                    ),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        NotificationDot(count = pendingRequestCount) {
                            AppIcon(AppIcons.Project, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                        }
                        Text(
                            text = project.title ?: project.projectId,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        AppIcon(AppIcons.NavigateNext, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }
            pinnedInstrumentList.forEach { instrument ->
                Card(
                    modifier = Modifier.fillMaxWidth().combinedClickable(
                        onClick = { onInstrumentClick(instrument.uniqueId) },
                        onLongClick = { pendingUnpinInstrumentId = instrument.uniqueId }
                    ),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        AppIcon(AppIcons.Instrument, modifier = Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                        Text(
                            text = instrument.instrumentName ?: instrument.uniqueId,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        AppIcon(AppIcons.NavigateNext, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }
        } else {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AppIcon(AppIcons.Pinned, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(26.dp))
                    Text("No pinned items", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Choose projects to sync, or pin one to keep it here", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        } // end scrollable inner Column
        // Bottom fade — only shown when more content is below
        if (pinnedScrollState.canScrollForward) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(32.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, MaterialTheme.colorScheme.background)
                        )
                    )
            )
        }
        } // end Box
    } // end outer Column
}

@Composable
private fun HomeFooter(graphExplorerUrl: String) {
    val ctx = getPlatformContext()
    Column(
        modifier = Modifier.padding(top = 2.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedButton(
            onClick = { openInBrowser(ctx, buildCrucibleWebUrl(graphExplorerUrl)) },
            shape = MaterialTheme.shapes.medium,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
        ) {
            AppIcon(AppIcons.WebUrl, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Open Crucible Web")
        }
        val footerColor = MaterialTheme.colorScheme.onSurfaceVariant
        val footerStyle = MaterialTheme.typography.bodySmall
        // One Text, not three - TextAutoSize shrinks a single Text as a unit to fit the
        // available width; three separate Texts in a Row would each measure and shrink (or
        // overflow) independently, landing on different sizes and no longer lining up. The
        // "Crucible Team" link is a LinkAnnotation.Clickable span within the same AnnotatedString
        // rather than a separate clickable Text, for the same reason.
        val footerText = buildAnnotatedString {
            withStyle(SpanStyle(color = footerColor)) {
                append("Crucible Lens ${displayVersionName()} • by ")
            }
            withLink(
                LinkAnnotation.Clickable(tag = "crucible_team", linkInteractionListener = {
                    openUrl(ctx, "https://crucible.lbl.gov/")
                })
            ) {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) {
                    append("Crucible Team")
                }
            }
            withStyle(SpanStyle(color = footerColor)) {
                append(" • Molecular Foundry")
            }
        }
        Text(
            text = footerText,
            style = footerStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = 8.sp, maxFontSize = footerStyle.fontSize)
        )
    }
}

@Composable
private fun HelpDialog(onDismiss: () -> Unit, onSettings: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("How to use Crucible Lens") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                HelpSection(AppIcons.ScanQr, "Scan QR Codes",
                    "Point the camera at a Crucible QR code to open a sample or dataset.")
                HelpSection(AppIcons.Search, "Search",
                    "Search samples, datasets, projects, and instruments by name, type, metadata, or keywords.")
                HelpSection(AppIcons.Project, "Projects",
                    "Browse all projects and their contents. Tap the pin icon to keep a project on the home screen. Swipe left to stop syncing it. Synced projects stay up to date in the background; others still open normally.")
                HelpSection(AppIcons.Instrument, "Instruments",
                    "Browse instruments at the Molecular Foundry and the datasets collected with each one.")
                HelpSection(AppIcons.History, "History",
                    "The home screen shows your last visited resource. Tap \"See all\" to view your full browsing history.")
                HelpSection(AppIcons.Info, "Resource Details",
                    "From any sample or dataset: view metadata and thumbnails, copy the ID, generate a QR code, or open in the web interface.")
                HelpSection(AppIcons.WebUrl, "Crucible Web",
                    "Opens the resource in Crucible Web for full data management.")

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Need to configure your API key? ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Go to Settings.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable(onClick = onSettings))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
private fun HelpSection(icon: AppIconToken, title: String, description: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        AppIcon(icon, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun EasterEggDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(AppIcons.AiFeature, tint = MaterialTheme.colorScheme.primary)
                Text("Loading Messages")
            }
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "All ${allLoadingMessages.size} things the app thinks about while you wait:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                allLoadingMessages.forEachIndexed { index, message ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                        Text("${index + 1}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(28.dp))
                        Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss) { Text("Nice!") } }
    )
}
