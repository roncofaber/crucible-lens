package crucible.lens.ui.detail.components
import crucible.lens.ui.common.AppContentAlpha
import crucible.lens.ui.common.AppIcon
import crucible.lens.ui.common.AppIconToken
import crucible.lens.ui.common.AppIcons

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import crucible.lens.data.api.ApiResult
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.ui.common.ExpandChevron
import crucible.lens.ui.common.StandardSizeAnim
import crucible.lens.data.util.formatFileSize
import crucible.lens.platform.getPlatformContext
import crucible.lens.platform.openUrl
import crucible.lens.platform.shareText
import crucible.lens.ui.detail.AssociatedFileAction
import crucible.lens.ui.detail.AssociatedFileActionKey
import crucible.lens.ui.detail.AssociatedFileActionState
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

internal sealed class AssociatedFilesState {
    object Idle    : AssociatedFilesState()
    object Loading : AssociatedFilesState()
    object Empty   : AssociatedFilesState()
    data class Success(val files: List<crucible.lens.data.model.AssociatedFile>) : AssociatedFilesState()
    data class Err(val message: String) : AssociatedFilesState()
}

internal fun displayName(path: String): String = path.substringAfterLast('/').ifBlank { path }

internal fun fileIcon(name: String): AppIconToken {
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        "h5", "hdf5", "nc", "netcdf", "nxs" -> AppIcons.FileStorage
        "tiff", "tif", "png", "jpg", "jpeg", "bmp", "gif" -> AppIcons.FileImage
        "pdf" -> AppIcons.FilePdf
        "csv", "tsv", "txt", "dat", "log" -> AppIcons.Notes
        "json", "yaml", "yml", "xml", "toml" -> AppIcons.FileJson
        "zip", "tar", "gz", "bz2", "xz" -> AppIcons.FileArchive
        else -> AppIcons.FileGeneric
    }
}

private enum class FileActionVisual { Enabled, Disabled, Loading }

@Composable
private fun FileActionSlot(icon: AppIconToken, visual: FileActionVisual, onClick: () -> Unit) {
    Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        when (visual) {
            FileActionVisual.Loading -> CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            FileActionVisual.Disabled -> AppIcon(icon, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = AppContentAlpha.Disabled))
            FileActionVisual.Enabled -> IconButton(onClick = onClick) {
                AppIcon(icon, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

@Composable
internal fun AssociatedFilesCard(
    datasetUuid: String,
    actionStates: Map<AssociatedFileActionKey, AssociatedFileActionState>,
    onResolveAction: (AssociatedFileActionKey) -> Unit,
    onClearAction: (AssociatedFileActionKey) -> Unit,
    initialExpanded: Boolean = false,
    onExpandedChange: (Boolean) -> Unit = {}
) {
    var expanded by remember { mutableStateOf(initialExpanded) }
    val repository = koinInject<CrucibleRepository>()
    val cachedFiles by repository.observeDatasetFiles(datasetUuid)
        .collectAsStateWithLifecycle(initialValue = repository.getCachedDatasetFiles(datasetUuid))
    var fetchError by remember(datasetUuid) { mutableStateOf<String?>(null) }
    var isFetching by remember(datasetUuid) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val platformCtx = getPlatformContext()

    fun fetch(forceRefresh: Boolean = false) {
        scope.launch {
            isFetching = true
            fetchError = null
            try {
                when (val result = repository.fetchDatasetFiles(datasetUuid, forceRefresh = forceRefresh)) {
                    is ApiResult.Success -> fetchError = null
                    is ApiResult.Error -> if (result.code != 404) fetchError = result.message
                }
            } finally {
                isFetching = false
            }
        }
    }

    LaunchedEffect(datasetUuid) {
        if (cachedFiles == null) {
            fetch()
        }
    }

    val files = cachedFiles
    if (files.isNullOrEmpty()) {
        if (fetchError != null) {
            Box(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppIcon(AppIcons.ErrorOutline, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
                        Text(
                            "Could not load associated files",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { fetch(forceRefresh = true) }, enabled = !isFetching) {
                            Text("Retry")
                        }
                    }
                }
            }
        }
        return
    }

    Box(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
            Column(modifier = Modifier.padding(16.dp).animateContentSize(StandardSizeAnim)) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { val new = !expanded; expanded = new; onExpandedChange(new) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ExpandChevron(expanded = expanded, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(4.dp))
                    AppIcon(AppIcons.AttachFile, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Files (${files.size})",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (expanded) {
                    Spacer(Modifier.height(8.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        files.sortedBy { it.filename }.forEach { file ->
                            val name = displayName(file.filename)
                            val ingested = file.storagePath != null
                            val downloadKey = AssociatedFileActionKey(datasetUuid, file.mfid, AssociatedFileAction.DOWNLOAD)
                            val shareKey = AssociatedFileActionKey(datasetUuid, file.mfid, AssociatedFileAction.SHARE)
                            val downloadState = actionStates[downloadKey]
                            val shareState = actionStates[shareKey]

                            LaunchedEffect(downloadState) {
                                val ready = downloadState as? AssociatedFileActionState.Ready ?: return@LaunchedEffect
                                try {
                                    openUrl(platformCtx, ready.url)
                                } finally {
                                    onClearAction(downloadKey)
                                }
                            }
                            LaunchedEffect(shareState) {
                                val ready = shareState as? AssociatedFileActionState.Ready ?: return@LaunchedEffect
                                try {
                                    shareText(platformCtx, ready.url, name)
                                } finally {
                                    onClearAction(shareKey)
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AppIcon(fileIcon(name), modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(name, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    val statusText = when {
                                        !ingested -> "Pending"
                                        file.size != null -> formatFileSize(file.size)
                                        else -> null
                                    }
                                    if (statusText != null) {
                                        Text(
                                            statusText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    (downloadState as? AssociatedFileActionState.Error)?.let { error ->
                                        FileActionErrorRow("Download", error.message) { onResolveAction(downloadKey) }
                                    }
                                    (shareState as? AssociatedFileActionState.Error)?.let { error ->
                                        FileActionErrorRow("Share", error.message) { onResolveAction(shareKey) }
                                    }
                                }
                                FileActionSlot(
                                    icon = AppIcons.Download,
                                    visual = when {
                                        downloadState is AssociatedFileActionState.Resolving -> FileActionVisual.Loading
                                        !ingested -> FileActionVisual.Disabled
                                        else -> FileActionVisual.Enabled
                                    },
                                    onClick = { onResolveAction(downloadKey) }
                                )
                                FileActionSlot(
                                    icon = AppIcons.Share,
                                    visual = when {
                                        shareState is AssociatedFileActionState.Resolving -> FileActionVisual.Loading
                                        !ingested -> FileActionVisual.Disabled
                                        else -> FileActionVisual.Enabled
                                    },
                                    onClick = { onResolveAction(shareKey) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FileActionErrorRow(label: String, message: String, onRetry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$label: $message",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error
        )
        TextButton(onClick = onRetry) { Text("Retry") }
    }
}
