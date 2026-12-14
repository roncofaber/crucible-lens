@file:OptIn(ExperimentalMaterial3Api::class)
package crucible.lens.ui.detail
import androidx.compose.material3.ExperimentalMaterial3Api
import crucible.lens.platform.*

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import crucible.lens.ui.common.AppIcon
import crucible.lens.ui.common.AppIcons
import crucible.lens.ui.common.AppTopBar
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.unit.dp
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import crucible.lens.ui.common.EffectsFastSpring
import crucible.lens.ui.common.SpatialDefaultSizeSpring
import crucible.lens.ui.common.SpatialFastSizeSpring
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import crucible.lens.data.api.ApiClient
import crucible.lens.data.api.ApiResult
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.data.repository.ResourceResult
import crucible.lens.data.model.CrucibleResource
import crucible.lens.data.model.Dataset
import crucible.lens.data.model.DeletionRequestRead
import crucible.lens.data.model.DeletionReviewDecision
import crucible.lens.data.model.Sample
import crucible.lens.data.model.ThumbnailUpdateRequest
import crucible.lens.data.model.resolvedProjectId
import crucible.lens.data.util.SortField
import crucible.lens.data.util.SortState
import crucible.lens.ui.common.AppScaffold
import crucible.lens.ui.common.DeletionReviewDialog
import crucible.lens.ui.common.OpenInWebMenuItem
import crucible.lens.ui.common.ShareMenuItem
import crucible.lens.ui.common.ErrorCard
import crucible.lens.ui.common.LoadingContent
import crucible.lens.ui.common.QrCodeDialog
import crucible.lens.ui.common.QrCodeDialogWithNavigation
import crucible.lens.ui.common.ScrollToTopButton
import crucible.lens.ui.common.formatDeletionBlockingSummary
import crucible.lens.ui.common.formatDeletionPreviewSummary
import crucible.lens.ui.detail.components.*
import org.koin.compose.viewmodel.koinViewModel
import org.koin.compose.koinInject

private data class UnlinkRequest(val name: String, val otherUuid: String, val action: suspend () -> ApiResult<Unit>)
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ResourceDetailScreen(
    uuid: String,
    graphExplorerUrl: String,
    modifier: Modifier = Modifier,
    isRefreshing: Boolean = false,
    siblingGroupBy: String? = null,
    sequenceId: String? = null,
    onBack: () -> Unit,
    onNavigateToResource: (String) -> Unit,
    onNavigateToProject: (String) -> Unit,
    onNavigateToInstrument: (String) -> Unit = {},
    onHome: () -> Unit,
    onRefresh: (uuid: String) -> Unit,
    onDuplicate: (CrucibleResource) -> Unit = {},
    recentHistory: List<crucible.lens.data.preferences.HistoryItem> = emptyList(),
    onSaveToHistory: (uuid: String, name: String, resourceType: String?, projectId: String?) -> Unit = { _, _, _, _ -> },
    getCardState: (key: String) -> Boolean = { false },
    onCardStateChange: (key: String, value: Boolean) -> Unit = { _, _ -> },
    onNavigateToAddFiles: (datasetUuid: String) -> Unit = {},
    onNavigateToEdit: (uuid: String) -> Unit = {},
    onNavigateToManageAccess: (uuid: String) -> Unit = {},
    onNavigateToUser: (String) -> Unit = {},
    canCreateSample: Boolean = false,
    canCreateDataset: Boolean = false,
    deletionRequestSubmissionState: DeletionRequestSubmissionState,
    onRequestDeletion: (resourceId: String, reason: String) -> Unit,
    onClearDeletionRequestSubmission: () -> Unit,
    deletionRequestReviewState: DeletionRequestReviewState = DeletionRequestReviewState.Idle,
    onReviewDeletionRequest: (requestId: Int, resourceId: String, decision: DeletionReviewDecision, reviewerNotes: String?) -> Unit = { _, _, _, _ -> },
    onClearDeletionRequestReview: () -> Unit = {},
    associatedFileActionStates: Map<AssociatedFileActionKey, AssociatedFileActionState>,
    onResolveAssociatedFileAction: (AssociatedFileActionKey) -> Unit,
    onClearAssociatedFileAction: (AssociatedFileActionKey) -> Unit,
    thumbnailMutationStates: Map<ThumbnailMutationKey, ThumbnailMutationState>,
    onDeleteThumbnail: (datasetUuid: String, thumbnailId: Int) -> Unit,
    onUpdateThumbnail: (datasetUuid: String, thumbnailId: Int, request: ThumbnailUpdateRequest) -> Unit,
) {
    val apiClient = koinInject<ApiClient>()
    val repository = koinInject<CrucibleRepository>()
    var showQrDialog by remember { mutableStateOf(false) }
    var siblingOrganizeMenuExpanded by remember { mutableStateOf(false) }
    var activeSiblingGroupBy by rememberSaveable { mutableStateOf(siblingGroupBy) }
    val resource by repository.observeResource(uuid)
        .collectAsStateWithLifecycle(initialValue = repository.getCachedResource(uuid))
    val sequenceViewModel: ResourceSequenceViewModel = koinViewModel(key = "sequence:$uuid")
    val sequenceState by sequenceViewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(uuid, resource != null, sequenceId) {
        resource?.let { sequenceViewModel.open(it, sequenceId, siblingGroupBy) }
    }
    val sortedSiblingList = sequenceState.sequence?.page?.items ?: listOfNotNull(resource)
    val siblingsResolved = !sequenceState.loading
    val siblingSort = sequenceState.sequence?.spec?.sortState ?: SortState(SortField.DATE, false)
    val siblingSortField = siblingSort.field
    val siblingSortAscending = siblingSort.ascending
    val siblingIndex = sortedSiblingList.indexOfFirst { it.uniqueId == (sequenceState.focusMfid ?: uuid) }
    val pagerState = rememberPagerState(initialPage = siblingIndex.coerceAtLeast(0), pageCount = { sortedSiblingList.size.coerceAtLeast(1) })
    LaunchedEffect(sequenceState.revision) {
        if (siblingIndex >= 0) pagerState.scrollToPage(siblingIndex)
    }

    val currentPageUuid = sortedSiblingList.getOrNull(pagerState.currentPage)?.uniqueId ?: uuid
    val currentDisplayResource: CrucibleResource? by repository.observeResource(currentPageUuid)
        .collectAsStateWithLifecycle(initialValue = repository.getCachedResource(currentPageUuid))

    var showLinkSheet by rememberSaveable { mutableStateOf(false) }
    var showLineageSheet by rememberSaveable { mutableStateOf(false) }
    var showDeletionDialog by rememberSaveable { mutableStateOf(false) }
    var pendingDeletionReview by remember { mutableStateOf<Pair<DeletionRequestRead, DeletionReviewDecision>?>(null) }
    var pendingUnlink by remember { mutableStateOf<UnlinkRequest?>(null) }
    var overflowMenuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(deletionRequestSubmissionState) {
        val submitted = deletionRequestSubmissionState as? DeletionRequestSubmissionState.Submitted
        if (submitted != null) {
            showDeletionDialog = false
            onRefresh(submitted.resourceId)
            onClearDeletionRequestSubmission()
        }
    }

    LaunchedEffect(deletionRequestReviewState) {
        val reviewed = deletionRequestReviewState as? DeletionRequestReviewState.Reviewed
        if (reviewed != null) {
            pendingDeletionReview = null
            onClearDeletionRequestReview()
            if (reviewed.deleted) {
                onBack()
            } else {
                onRefresh(reviewed.resourceId)
            }
        }
    }

    LaunchedEffect(pagerState.currentPage, pagerState.targetPage) {
        val targetPage = if (pagerState.isScrollInProgress) pagerState.targetPage else pagerState.currentPage
        val targetResource = sortedSiblingList.getOrNull(targetPage)
        if (targetResource != null) {
            val rtype = if (targetResource is Sample) "sample" else "dataset"
            val projectId = when (targetResource) {
                is Sample -> targetResource.resolvedProjectId
                is Dataset -> targetResource.resolvedProjectId
            }
            onSaveToHistory(targetResource.uniqueId, targetResource.name, rtype, projectId)
        }
    }

    val scope = rememberCoroutineScope()
    val platformContext = getPlatformContext()
    val isDarkTheme = isSystemInDarkTheme()
    val primaryColorValue = MaterialTheme.colorScheme.primary.value.toLong()

    var localRefreshState by remember { mutableStateOf(false) }
    var refreshError by remember { mutableStateOf<String?>(null) }

    fun triggerRefresh() {
        val currentUuid = sortedSiblingList.getOrNull(pagerState.currentPage)?.uniqueId ?: uuid
        if (currentUuid != uuid) {
            scope.launch {
                localRefreshState = true
                try {
                    when (val result = repository.fetchResourceByUuid(currentUuid, forceRefresh = true)) {
                        is ResourceResult.Success -> {
                            refreshError = null
                            if (result.resource is Dataset) {
                                repository.fetchThumbnails(currentUuid, forceRefresh = true)
                                repository.fetchDatasetFiles(currentUuid, forceRefresh = true)
                            }
                        }
                        is ResourceResult.Error -> refreshError = result.message
                        is ResourceResult.Loading -> {}
                    }
                } finally {
                    localRefreshState = false
                }
            }
        } else {
            refreshError = null
            onRefresh(currentUuid)
        }
    }

    LaunchedEffect(isRefreshing) {
        localRefreshState = isRefreshing
    }

    AppScaffold(
        topBar = {
            AppTopBar(
                title = if (resource is Sample) "Sample" else "Dataset",
                onBack = onBack,
                actions = {
                    IconButton(onClick = onHome) {
                        AppIcon(AppIcons.Home)
                    }
                    val organizeResource = currentDisplayResource ?: sortedSiblingList.getOrNull(pagerState.currentPage)
                    if (organizeResource != null) {
                        Box {
                            IconButton(onClick = { siblingOrganizeMenuExpanded = true }) {
                                AppIcon(AppIcons.Sort)
                            }
                            DropdownMenu(
                                expanded = siblingOrganizeMenuExpanded,
                                onDismissRequest = { siblingOrganizeMenuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text(if (sequenceState.sequence?.fixedResults == true) "Search result order" else "Order by", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                                    onClick = {}, enabled = false
                                )
                                listOf(SortField.NAME, SortField.DATE, SortField.ACTIVITY).filter { sequenceState.sequence?.fixedResults != true }.forEach { field ->
                                    val isSelected = siblingSortField == field
                                    DropdownMenuItem(
                                        text = { Text(field.label) },
                                        leadingIcon = {
                                            if (isSelected) AppIcon(AppIcons.Check, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                            else Spacer(modifier = Modifier.size(18.dp))
                                        },
                                        trailingIcon = if (isSelected) {
                                            { Text(if (siblingSortAscending) "↑" else "↓", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary) }
                                        } else null,
                                        onClick = {
                                            sequenceViewModel.reorder(SortState(field, if (isSelected) !siblingSortAscending else field == SortField.NAME), organizeResource)
                                            siblingOrganizeMenuExpanded = false
                                        }
                                    )
                                }
                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                DropdownMenuItem(
                                    text = { Text("Browse related", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                                    onClick = {}, enabled = false
                                )
                                val groupOptions: List<Pair<String, String>> = when (organizeResource) {
                                    is Sample  -> listOf("NONE" to if (organizeResource.resolvedProjectId != null) "Same project" else "All samples", "TYPE" to "Type", "OWNER" to "Owner")
                                    is Dataset -> listOf(
                                        "MEASUREMENT" to "Measurement",
                                        "INSTRUMENT"  to "Instrument",
                                        "NONE"        to if (organizeResource.resolvedProjectId != null) "Same project" else "All datasets",
                                        "FORMAT"      to "Format",
                                        "SESSION"     to "Session",
                                        "OWNER"       to "Owner"
                                    )
                                }
                                val effectiveGroup = activeSiblingGroupBy ?: when (organizeResource) {
                                    is Sample -> "TYPE"; is Dataset -> "MEASUREMENT"
                                }
                                groupOptions.forEach { (value, label) ->
                                    DropdownMenuItem(
                                        text = { Text(label) },
                                        leadingIcon = {
                                            if (effectiveGroup == value) AppIcon(AppIcons.Check, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                                            else Spacer(modifier = Modifier.size(18.dp))
                                        },
                                        onClick = { activeSiblingGroupBy = value; sequenceViewModel.regroup(value, organizeResource); siblingOrganizeMenuExpanded = false }
                                    )
                                }
                            }
                        }
                    }
                    Box {
                        IconButton(onClick = { overflowMenuExpanded = true }) {
                            AppIcon(AppIcons.MoreVert)
                        }
                        DropdownMenu(
                            expanded = overflowMenuExpanded,
                            onDismissRequest = { overflowMenuExpanded = false }
                        ) {
                            val displayForMenu = currentDisplayResource
                            if (displayForMenu?.capabilities?.canEdit == true) {
                                DropdownMenuItem(
                                    text = { Text("Edit") },
                                    leadingIcon = { AppIcon(AppIcons.Edit) },
                                    onClick = { overflowMenuExpanded = false; onNavigateToEdit(displayForMenu.uniqueId) }
                                )
                            }
                            if (displayForMenu?.capabilities?.canManageAccess == true) {
                                DropdownMenuItem(
                                    text = { Text("Manage access") },
                                    leadingIcon = { AppIcon(AppIcons.ManageMembers) },
                                    onClick = {
                                        overflowMenuExpanded = false
                                        onNavigateToManageAccess(displayForMenu.uniqueId)
                                    }
                                )
                            }
                            val canDuplicate = when (displayForMenu) {
                                is Sample -> canCreateSample
                                is Dataset -> canCreateDataset
                                null -> false
                            }
                            if (canDuplicate) {
                                DropdownMenuItem(
                                    text = { Text("Duplicate") },
                                    leadingIcon = { AppIcon(AppIcons.CopyResource) },
                                    onClick = { displayForMenu?.let { overflowMenuExpanded = false; onDuplicate(it) } }
                                )
                            }
                            if (displayForMenu is Dataset && displayForMenu.capabilities?.canEdit == true) {
                                DropdownMenuItem(
                                    text = { Text("Add file") },
                                    leadingIcon = { AppIcon(AppIcons.AttachFile) },
                                    onClick = {
                                        overflowMenuExpanded = false
                                        onNavigateToAddFiles(displayForMenu.uniqueId)
                                    }
                                )
                            }
                            if (displayForMenu?.capabilities?.canEdit == true) {
                                DropdownMenuItem(
                                    text = { Text("Link") },
                                    leadingIcon = { AppIcon(AppIcons.LinkResource) },
                                    onClick = { overflowMenuExpanded = false; showLinkSheet = true }
                                )
                            }
                            if (displayForMenu != null) {
                                DropdownMenuItem(
                                    text = { Text("Lineage") },
                                    leadingIcon = { AppIcon(AppIcons.ResourceHierarchy) },
                                    onClick = { overflowMenuExpanded = false; showLineageSheet = true }
                                )
                            }
                            val deletionRequest = when (displayForMenu) {
                                is Sample -> displayForMenu.deletionRequest
                                is Dataset -> displayForMenu.deletionRequest
                                null -> null
                            }
                            val deletionStatus = deletionRequest?.status
                            if (displayForMenu != null && (displayForMenu.capabilities?.canRequestDeletion == true || deletionStatus != null)) {
                                DropdownMenuItem(
                                    text = { Text(if (deletionStatus == "pending") "Deletion Pending" else "Request deletion") },
                                    leadingIcon = { AppIcon(AppIcons.RequestDeletion) },
                                    enabled = displayForMenu.capabilities?.canRequestDeletion == true && deletionStatus != "pending",
                                    onClick = {
                                        overflowMenuExpanded = false
                                        onClearDeletionRequestSubmission()
                                        showDeletionDialog = true
                                    }
                                )
                            }
                            val projectId = when (displayForMenu) {
                                is Sample -> displayForMenu.resolvedProjectId
                                is Dataset -> displayForMenu.resolvedProjectId
                                null -> null
                            }
                            if (displayForMenu != null && projectId != null && graphExplorerUrl.isNotBlank()) {
                                val webUrl = when (displayForMenu) {
                                    is Sample -> buildCrucibleWebUrl(graphExplorerUrl, projectId, "samples", displayForMenu.uniqueId)
                                    is Dataset -> buildCrucibleWebUrl(graphExplorerUrl, projectId, "datasets", displayForMenu.uniqueId)
                                }
                                OpenInWebMenuItem { overflowMenuExpanded = false; openInBrowser(platformContext, webUrl) }
                                ShareMenuItem {
                                    overflowMenuExpanded = false
                                    shareResource(
                                        context = platformContext,
                                        resource = displayForMenu,
                                        shareText = webUrl,
                                        subject = displayForMenu.name,
                                        darkTheme = isDarkTheme,
                                        bannerColorValue = primaryColorValue
                                    )
                                }
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = localRefreshState,
            onRefresh = { triggerRefresh() },
            modifier = modifier
                .fillMaxSize()
                .padding(padding)
        ) {
          Box(modifier = Modifier.fillMaxSize()) {
            if (sortedSiblingList.isNotEmpty() && siblingIndex >= 0) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    key = { sortedSiblingList.getOrNull(it)?.uniqueId ?: uuid },
                    userScrollEnabled = !sequenceState.loading
                ) { pageIndex ->
                    if (pageIndex >= sortedSiblingList.size) return@HorizontalPager
                    val pageResource = sortedSiblingList[pageIndex]
                    val pageUuid = pageResource.uniqueId

                    key(pageUuid) {
                        val displayResource by repository.observeResource(pageUuid)
                            .collectAsStateWithLifecycle(initialValue = repository.getCachedResource(pageUuid) ?: pageResource)
                        var enrichmentFailed by remember { mutableStateOf(false) }
                        var enrichmentRetryTrigger by remember { mutableStateOf(0) }

                        LaunchedEffect(pageUuid, enrichmentRetryTrigger) {
                            when (repository.fetchResourceByUuid(pageUuid)) {
                                is ResourceResult.Error -> enrichmentFailed = true
                                is ResourceResult.Success -> enrichmentFailed = false
                                is ResourceResult.Loading -> {}
                            }
                        }

                        val displayThumbnails by repository.observeThumbnails(pageUuid)
                            .collectAsStateWithLifecycle(initialValue = repository.getCachedThumbnails(pageUuid))
                        LaunchedEffect(pageUuid) {
                            if (pageResource is Dataset && displayThumbnails == null) {
                                repository.fetchThumbnails(pageUuid)
                            }
                        }
                        val resolvedThumbnails = displayThumbnails ?: emptyList()

                        val scrollState = rememberScrollState()
                        val showScrollToTop by remember { derivedStateOf { scrollState.value > 300 } }
                        val pageGetCardState: (String) -> Boolean = { k -> getCardState("$pageUuid/$k") }
                        val pageSetCardState: (String, Boolean) -> Unit = { k, value -> onCardStateChange("$pageUuid/$k", value) }

                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(scrollState)
                                    .padding(16.dp)
                            ) {
                                val hasPrev = (pageIndex > 0 || sequenceState.sequence?.previousCursor != null) && siblingsResolved
                                val hasNext = (pageIndex < sortedSiblingList.size - 1 || sequenceState.sequence?.page?.nextCursor != null) && siblingsResolved

                                sequenceState.sequence?.let {
                                    Text(it.label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(bottom = 8.dp))
                                }

                                Box(modifier = Modifier.padding(bottom = 16.dp)) {
                                    BasicInfoCard(
                                        resource = displayResource ?: pageResource,
                                        onPrev = if (hasPrev) {
                                            { if (pageIndex > 0) scope.launch { pagerState.animateScrollToPage(pageIndex - 1) } else sequenceViewModel.loadMore(false, pageUuid) }
                                        } else null,
                                        onNext = if (hasNext) {
                                            { if (pageIndex < sortedSiblingList.lastIndex) scope.launch { pagerState.animateScrollToPage(pageIndex + 1) } else sequenceViewModel.loadMore(true, pageUuid) }
                                        } else null,
                                        currentIndex = pageIndex,
                                        totalCount = sortedSiblingList.size,
                                        siblingsResolved = siblingsResolved,
                                        hasMoreSiblings = sequenceState.sequence?.let { it.previousCursor != null || it.page.nextCursor != null } == true
                                    )
                                }

                                if (sequenceState.error != null) {
                                    Text(sequenceState.error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
                                    TextButton(onClick = sequenceViewModel::retry) { Text("Retry sequence") }
                                }
                                if (sequenceState.sequence?.offline == true) Text("Offline project sequence", modifier = Modifier.padding(horizontal = 16.dp))

                                val resolved = displayResource ?: pageResource

                                AnimatedVisibility(
                                    visible = enrichmentFailed,
                                    enter = fadeIn(animationSpec = EffectsFastSpring) + expandVertically(animationSpec = SpatialDefaultSizeSpring),
                                    exit = fadeOut(animationSpec = EffectsFastSpring) + shrinkVertically(animationSpec = SpatialFastSizeSpring)
                                ) {
                                    ErrorCard(
                                        title = "Could not load full data",
                                        message = "Links and metadata may be incomplete.",
                                        modifier = Modifier.padding(bottom = 16.dp),
                                        onRetry = {
                                            enrichmentFailed = false
                                            enrichmentRetryTrigger++
                                        }
                                    )
                                }

                                val displayDeletionRequest = when (resolved) {
                                    is Sample -> resolved.deletionRequest
                                    is Dataset -> resolved.deletionRequest
                                }
                                if (displayDeletionRequest != null) {
                                    val delStatus = displayDeletionRequest.status.ifBlank { "pending" }
                                    val delReason = displayDeletionRequest.reason?.ifBlank { null }
                                    val delReviewerNotes = displayDeletionRequest.reviewerNotes?.ifBlank { null }
                                    val blockingSummary = formatDeletionBlockingSummary(displayDeletionRequest.preview)
                                    val impactSummary = formatDeletionPreviewSummary(displayDeletionRequest.preview)
                                    val canReviewInline = displayDeletionRequest.capabilities?.canReview == true &&
                                        displayDeletionRequest.status == "pending" &&
                                        displayDeletionRequest.id > 0
                                    val isApproveBlocked = blockingSummary.isNotEmpty()
                                    Card(
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                                        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                AppIcon(AppIcons.RequestDeletion, tint = MaterialTheme.colorScheme.onErrorContainer)
                                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(
                                                        "Deletion ${delStatus.replaceFirstChar { it.uppercase() }}",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.onErrorContainer
                                                    )
                                                    if (delReason != null) {
                                                        Text(
                                                            delReason,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onErrorContainer
                                                        )
                                                    }
                                                    if (delReviewerNotes != null) {
                                                        Text(
                                                            "Note: $delReviewerNotes",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = MaterialTheme.colorScheme.onErrorContainer
                                                        )
                                                    }
                                                    if (blockingSummary.isNotEmpty()) {
                                                        Text(
                                                            "Blocked by: ${blockingSummary.joinToString(", ")}",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onErrorContainer
                                                        )
                                                    } else if (impactSummary.isNotEmpty()) {
                                                        Text(
                                                            impactSummary.joinToString(" · "),
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = MaterialTheme.colorScheme.onErrorContainer
                                                        )
                                                    }
                                                }
                                            }
                                            if (canReviewInline) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    OutlinedButton(
                                                        onClick = {
                                                            onClearDeletionRequestReview()
                                                            pendingDeletionReview = displayDeletionRequest to DeletionReviewDecision.Rejected
                                                        },
                                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                                    ) {
                                                        Text("Reject", style = MaterialTheme.typography.labelMedium)
                                                    }
                                                    Button(
                                                        onClick = {
                                                            onClearDeletionRequestReview()
                                                            pendingDeletionReview = displayDeletionRequest to DeletionReviewDecision.Approved
                                                        },
                                                        enabled = !isApproveBlocked,
                                                        colors = ButtonDefaults.buttonColors(
                                                            containerColor = MaterialTheme.colorScheme.error,
                                                            contentColor = MaterialTheme.colorScheme.onError
                                                        ),
                                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                                    ) {
                                                        Text("Approve", style = MaterialTheme.typography.labelMedium)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                when (resolved) {
                                    is Sample -> Box(modifier = Modifier.padding(bottom = 16.dp)) {
                                        SampleDetailsCard(
                                            sample = resolved,
                                            onProjectClick = onNavigateToProject,
                                            onUserClick = onNavigateToUser,
                                            onShowQr = { showQrDialog = true },
                                            initialAdvanced = pageGetCardState("advanced"),
                                            onAdvancedChange = { pageSetCardState("advanced", it) }
                                        )
                                    }
                                    is Dataset -> Box(modifier = Modifier.padding(bottom = 16.dp)) {
                                        DatasetDetailsCard(
                                            dataset = resolved,
                                            onProjectClick = onNavigateToProject,
                                            onUserClick = onNavigateToUser,
                                            onInstrumentClick = onNavigateToInstrument,
                                            onShowQr = { showQrDialog = true },
                                            initialAdvanced = pageGetCardState("advanced"),
                                            onAdvancedChange = { pageSetCardState("advanced", it) }
                                        )
                                    }
                                }

                                when (resolved) {
                                    is Dataset -> {
                                        AnimatedVisibility(
                                            visible = resolvedThumbnails.isNotEmpty(),
                                            enter = fadeIn(animationSpec = EffectsFastSpring) + expandVertically(animationSpec = SpatialDefaultSizeSpring),
                                            exit = fadeOut(animationSpec = EffectsFastSpring) + shrinkVertically(animationSpec = SpatialFastSizeSpring)
                                        ) {
                                            Box(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp), contentAlignment = Alignment.Center) {
                                                Column(modifier = Modifier.fillMaxWidth(0.9f)) {
                                                    ThumbnailsSection(
                                                        uuid = pageUuid,
                                                        thumbnails = resolvedThumbnails,
                                                        deletingThumbnailIds = thumbnailMutationIds(
                                                            thumbnailMutationStates,
                                                            pageUuid,
                                                            ThumbnailMutationType.DELETE
                                                        ),
                                                        deleteErrors = thumbnailMutationErrors(
                                                            thumbnailMutationStates,
                                                            pageUuid,
                                                            ThumbnailMutationType.DELETE
                                                        ),
                                                        updatingThumbnailIds = thumbnailMutationIds(
                                                            thumbnailMutationStates,
                                                            pageUuid,
                                                            ThumbnailMutationType.UPDATE
                                                        ),
                                                        updateErrors = thumbnailMutationErrors(
                                                            thumbnailMutationStates,
                                                            pageUuid,
                                                            ThumbnailMutationType.UPDATE
                                                        ),
                                                        canEdit = resolved.capabilities?.canEdit == true,
                                                        onDelete = { thumbnailId -> onDeleteThumbnail(pageUuid, thumbnailId) },
                                                        onUpdate = { thumbnailId, request -> onUpdateThumbnail(pageUuid, thumbnailId, request) }
                                                    )
                                                }
                                            }
                                        }
                                        AnimatedVisibility(
                                            visible = resolved.links?.any { it.resourceType == "sample" && it.relationship == "associated" } == true,
                                            enter = fadeIn(animationSpec = EffectsFastSpring) + expandVertically(animationSpec = SpatialDefaultSizeSpring),
                                            exit = fadeOut(animationSpec = EffectsFastSpring) + shrinkVertically(animationSpec = SpatialFastSizeSpring)
                                        ) {
                                            Box(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                                                LinkedSamplesCard(
                                                    samples = resolved.links.orEmpty().filter { it.resourceType == "sample" && it.relationship == "associated" }.sortedBy { it.uniqueId },
                                                    onNavigateToResource = onNavigateToResource,
                                                    onUnlink = if (resolved.capabilities?.canEdit == true) {
                                                        { u, name -> pendingUnlink = UnlinkRequest(name, u) { apiClient.service.unlinkDatasetSample(resolved.uniqueId, u) } }
                                                    } else null,
                                                    initialExpanded = pageGetCardState("linked_samples"),
                                                    onExpandChange = { pageSetCardState("linked_samples", it) }
                                                )
                                            }
                                        }
                                        AnimatedVisibility(
                                            visible = resolved.links?.any { it.resourceType == "dataset" && it.relationship == "parent" } == true,
                                            enter = fadeIn(animationSpec = EffectsFastSpring) + expandVertically(animationSpec = SpatialDefaultSizeSpring),
                                            exit = fadeOut(animationSpec = EffectsFastSpring) + shrinkVertically(animationSpec = SpatialFastSizeSpring)
                                        ) {
                                            Box(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                                                ParentDatasetsCard(
                                                    parents = resolved.links.orEmpty().filter { it.resourceType == "dataset" && it.relationship == "parent" }.sortedBy { it.uniqueId },
                                                    onNavigateToResource = onNavigateToResource,
                                                    onUnlink = if (resolved.capabilities?.canEdit == true) {
                                                        { u, name -> pendingUnlink = UnlinkRequest(name, u) { apiClient.service.unlinkDatasets(u, resolved.uniqueId) } }
                                                    } else null,
                                                    initialExpanded = pageGetCardState("parent_datasets"),
                                                    onExpandChange = { pageSetCardState("parent_datasets", it) }
                                                )
                                            }
                                        }
                                        AnimatedVisibility(
                                            visible = resolved.links?.any { it.resourceType == "dataset" && it.relationship == "child" } == true,
                                            enter = fadeIn(animationSpec = EffectsFastSpring) + expandVertically(animationSpec = SpatialDefaultSizeSpring),
                                            exit = fadeOut(animationSpec = EffectsFastSpring) + shrinkVertically(animationSpec = SpatialFastSizeSpring)
                                        ) {
                                            Box(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                                                ChildDatasetsCard(
                                                    children = resolved.links.orEmpty().filter { it.resourceType == "dataset" && it.relationship == "child" }.sortedBy { it.uniqueId },
                                                    onNavigateToResource = onNavigateToResource,
                                                    onUnlink = if (resolved.capabilities?.canEdit == true) {
                                                        { u, name -> pendingUnlink = UnlinkRequest(name, u) { apiClient.service.unlinkDatasets(resolved.uniqueId, u) } }
                                                    } else null,
                                                    initialExpanded = pageGetCardState("child_datasets"),
                                                    onExpandChange = { pageSetCardState("child_datasets", it) }
                                                )
                                            }
                                        }
                                        AnimatedVisibility(
                                            visible = !resolved.scientificMetadata.isNullOrEmpty(),
                                            enter = fadeIn(animationSpec = EffectsFastSpring) + expandVertically(animationSpec = SpatialDefaultSizeSpring),
                                            exit = fadeOut(animationSpec = EffectsFastSpring) + shrinkVertically(animationSpec = SpatialFastSizeSpring)
                                        ) {
                                            Box(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                                                ScientificMetadataCard(
                                                    metadata = resolved.scientificMetadata ?: emptyMap(),
                                                    initialExpanded = pageGetCardState("sci_meta_expanded"),
                                                    initialExpandAll = pageGetCardState("sci_meta_expand_all"),
                                                    onExpandedChange = { pageSetCardState("sci_meta_expanded", it) },
                                                    onExpandAllChange = { pageSetCardState("sci_meta_expand_all", it) }
                                                )
                                            }
                                        }
                                        AssociatedFilesCard(
                                            datasetUuid = pageUuid,
                                            actionStates = associatedFileActionStates,
                                            onResolveAction = onResolveAssociatedFileAction,
                                            onClearAction = onClearAssociatedFileAction,
                                            initialExpanded = pageGetCardState("download_links"),
                                            onExpandedChange = { pageSetCardState("download_links", it) }
                                        )
                                    }
                                    is Sample -> {
                                        AnimatedVisibility(
                                            visible = resolved.links?.any { it.resourceType == "sample" && it.relationship == "parent" } == true,
                                            enter = fadeIn(animationSpec = EffectsFastSpring) + expandVertically(animationSpec = SpatialDefaultSizeSpring),
                                            exit = fadeOut(animationSpec = EffectsFastSpring) + shrinkVertically(animationSpec = SpatialFastSizeSpring)
                                        ) {
                                            Box(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                                                ParentSamplesCard(
                                                    parents = resolved.links.orEmpty().filter { it.resourceType == "sample" && it.relationship == "parent" }.sortedBy { it.uniqueId },
                                                    onNavigateToResource = onNavigateToResource,
                                                    onUnlink = if (resolved.capabilities?.canEdit == true) {
                                                        { u, name -> pendingUnlink = UnlinkRequest(name, u) { apiClient.service.unlinkSamples(u, resolved.uniqueId) } }
                                                    } else null,
                                                    initialExpanded = pageGetCardState("parent_samples"),
                                                    onExpandChange = { pageSetCardState("parent_samples", it) }
                                                )
                                            }
                                        }
                                        AnimatedVisibility(
                                            visible = resolved.links?.any { it.resourceType == "sample" && it.relationship == "child" } == true,
                                            enter = fadeIn(animationSpec = EffectsFastSpring) + expandVertically(animationSpec = SpatialDefaultSizeSpring),
                                            exit = fadeOut(animationSpec = EffectsFastSpring) + shrinkVertically(animationSpec = SpatialFastSizeSpring)
                                        ) {
                                            Box(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                                                ChildSamplesCard(
                                                    children = resolved.links.orEmpty().filter { it.resourceType == "sample" && it.relationship == "child" }.sortedBy { it.uniqueId },
                                                    onNavigateToResource = onNavigateToResource,
                                                    onUnlink = if (resolved.capabilities?.canEdit == true) {
                                                        { u, name -> pendingUnlink = UnlinkRequest(name, u) { apiClient.service.unlinkSamples(resolved.uniqueId, u) } }
                                                    } else null,
                                                    initialExpanded = pageGetCardState("child_samples"),
                                                    onExpandChange = { pageSetCardState("child_samples", it) }
                                                )
                                            }
                                        }
                                        AnimatedVisibility(
                                            visible = resolved.links?.any { it.resourceType == "dataset" && it.relationship == "associated" } == true,
                                            enter = fadeIn(animationSpec = EffectsFastSpring) + expandVertically(animationSpec = SpatialDefaultSizeSpring),
                                            exit = fadeOut(animationSpec = EffectsFastSpring) + shrinkVertically(animationSpec = SpatialFastSizeSpring)
                                        ) {
                                            Box(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                                                LinkedDatasetsCard(
                                                    datasets = resolved.links.orEmpty().filter { it.resourceType == "dataset" && it.relationship == "associated" }.sortedBy { it.uniqueId },
                                                    onNavigateToResource = onNavigateToResource,
                                                    onUnlink = if (resolved.capabilities?.canEdit == true) {
                                                        { u, name -> pendingUnlink = UnlinkRequest(name, u) { apiClient.service.unlinkDatasetSample(u, resolved.uniqueId) } }
                                                    } else null,
                                                    initialExpanded = pageGetCardState("linked_datasets"),
                                                    onExpandChange = { pageSetCardState("linked_datasets", it) }
                                                )
                                            }
                                        }
                                        AnimatedVisibility(
                                            visible = !resolved.scientificMetadata.isNullOrEmpty(),
                                            enter = fadeIn(animationSpec = EffectsFastSpring) + expandVertically(animationSpec = SpatialDefaultSizeSpring),
                                            exit = fadeOut(animationSpec = EffectsFastSpring) + shrinkVertically(animationSpec = SpatialFastSizeSpring)
                                        ) {
                                            Box(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                                                ScientificMetadataCard(
                                                    metadata = resolved.scientificMetadata ?: emptyMap(),
                                                    initialExpanded = pageGetCardState("sci_meta_expanded"),
                                                    initialExpandAll = pageGetCardState("sci_meta_expand_all"),
                                                    onExpandedChange = { pageSetCardState("sci_meta_expanded", it) },
                                                    onExpandAllChange = { pageSetCardState("sci_meta_expand_all", it) }
                                                )
                                            }
                                        }
                                    }
                                }

                                Spacer(Modifier.height(16.dp))
                            }

                            ScrollToTopButton(
                                visible = showScrollToTop,
                                onClick = {
                                    scope.launch {
                                        scrollState.animateScrollTo(0)
                                    }
                                },
                                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                            )
                        }
                    } // end key()
                } // end HorizontalPager
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    LoadingContent(title = "Loading Resource")
                }
            }

            AnimatedVisibility(
                visible = refreshError != null,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(16.dp),
                enter = fadeIn(animationSpec = EffectsFastSpring) + expandVertically(animationSpec = SpatialDefaultSizeSpring),
                exit = fadeOut(animationSpec = EffectsFastSpring) + shrinkVertically(animationSpec = SpatialFastSizeSpring)
            ) {
                ErrorCard(
                    title = "Failed to refresh",
                    message = refreshError ?: "",
                    onRetry = { refreshError = null; triggerRefresh() }
                )
            }
          } // end content Box
        } // end PullToRefreshBox
    } // end AppScaffold

    // Screen-level sheets and dialogs — operate on currentDisplayResource
    val linkSheetResource = currentDisplayResource
    if (showLinkSheet && linkSheetResource != null) {
        LinkResourceSheet(
            resource = linkSheetResource,
            recentHistory = recentHistory,
            onDismiss = { showLinkSheet = false },
            onLinked = { showLinkSheet = false; onRefresh(linkSheetResource.uniqueId) }
        )
    }
    val lineageSheetResource = currentDisplayResource
    if (showLineageSheet && lineageSheetResource != null) {
        LineageSheet(
            resource = lineageSheetResource,
            onDismiss = { showLineageSheet = false },
            onNavigateToResource = onNavigateToResource
        )
    }
    val deletionResource = currentDisplayResource
    if (showDeletionDialog && deletionResource != null) {
        DeletionRequestDialog(
            resource = deletionResource,
            submissionState = deletionRequestSubmissionState,
            onDismiss = {
                onClearDeletionRequestSubmission()
                showDeletionDialog = false
            },
            onSubmit = { reason -> onRequestDeletion(deletionResource.uniqueId, reason) }
        )
    }
    pendingDeletionReview?.let { (reviewRequest, decision) ->
        val isSubmittingReview = deletionRequestReviewState is DeletionRequestReviewState.Submitting
        val reviewError = (deletionRequestReviewState as? DeletionRequestReviewState.Error)?.message
        val targetResourceId = reviewRequest.resourceMfid.ifBlank { currentDisplayResource?.uniqueId ?: uuid }
        DeletionReviewDialog(
            request = reviewRequest,
            decision = decision,
            isSubmitting = isSubmittingReview,
            errorMessage = reviewError,
            onDismiss = {
                if (!isSubmittingReview) {
                    onClearDeletionRequestReview()
                    pendingDeletionReview = null
                }
            },
            onConfirm = { notes ->
                onReviewDeletionRequest(reviewRequest.id, targetResourceId, decision, notes)
            }
        )
    }
    pendingUnlink?.let { req ->
        var isUnlinking by remember(req) { mutableStateOf(false) }
        var unlinkError by remember(req) { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { if (!isUnlinking) pendingUnlink = null },
            title = {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(AppIcons.UnlinkResource, tint = MaterialTheme.colorScheme.error)
                    Text("Unlink resource?")
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Remove link to \"${req.name}\"? The resources themselves will not be deleted.")
                    unlinkError?.let {
                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            isUnlinking = true
                            unlinkError = null
                            try {
                                when (val result = req.action()) {
                                    is ApiResult.Success -> {
                                        repository.invalidateResource(req.otherUuid)
                                        pendingUnlink = null
                                        currentDisplayResource?.let { onRefresh(it.uniqueId) }
                                    }
                                    is ApiResult.Error -> unlinkError = "Unlink failed (${result.code})"
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                unlinkError = "Connection error. Check your network and try again"
                            } finally {
                                isUnlinking = false
                            }
                        }
                    },
                    enabled = !isUnlinking,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    if (isUnlinking) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onError)
                    else Text("Unlink")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingUnlink = null }, enabled = !isUnlinking) { Text("Cancel") }
            }
        )
    }

    // QR Code Dialog with horizontal navigation
    if (showQrDialog) {
        if (sortedSiblingList.isNotEmpty() && siblingIndex >= 0) {
            QrCodeDialogWithNavigation(
                resources = sortedSiblingList,
                initialIndex = pagerState.currentPage % sortedSiblingList.size,
                onDismiss = { showQrDialog = false },
                onPageChange = { pageIndex ->
                    scope.launch { pagerState.animateScrollToPage(pageIndex) }
                }
            )
        } else {
            val qrResource = currentDisplayResource
            if (qrResource != null) {
                QrCodeDialog(
                    mfid = qrResource.uniqueId,
                    name = qrResource.name,
                    onDismiss = { showQrDialog = false }
                )
            }
        }
    }
}
