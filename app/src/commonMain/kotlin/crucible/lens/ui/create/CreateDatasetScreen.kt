@file:Suppress("DEPRECATION")
@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package crucible.lens.ui.create
import androidx.compose.material3.ExperimentalMaterial3Api
import crucible.lens.ui.common.AppIcon
import crucible.lens.ui.common.AppIcons
import crucible.lens.ui.common.AppTopBar
import crucible.lens.ui.common.DiscardChangesDialog
import crucible.lens.ui.common.NullableJsonObjectSaver

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import crucible.lens.data.model.DatasetCreateRequest
import crucible.lens.data.model.Project
import crucible.lens.data.repository.CrucibleRepository
import crucible.lens.ui.create.DuplicateHolder
import crucible.lens.ui.create.FilesHolder
import crucible.lens.ui.metadata.MetadataHolder
import crucible.lens.platform.currentIsoDateTime
import crucible.lens.platform.getPlatformContext
import crucible.lens.platform.showToast
import crucible.lens.ui.common.DateTimePickerField
import crucible.lens.ui.common.InstrumentPickerField
import crucible.lens.ui.create.CreateDatasetViewModel
import crucible.lens.ui.create.SaveState
import kotlinx.serialization.json.JsonObject
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun CreateDatasetScreen(
    initialProjectId: String?,
    onBack: () -> Unit,
    onCreated: (uuid: String) -> Unit,
    onOpenMetadataEditor: () -> Unit = {},
    onOpenFilesScreen: () -> Unit = {},
    onHome: () -> Unit = {}
) {
    val prefill = remember { DuplicateHolder.takeDataset() }
    var name by rememberSaveable { mutableStateOf(prefill?.name?.let { "$it (copy)" } ?: "") }
    var measurement by rememberSaveable { mutableStateOf(prefill?.measurement ?: "") }
    var instrumentName by rememberSaveable { mutableStateOf(prefill?.instrumentName ?: "") }
    var instrumentId by rememberSaveable { mutableStateOf(prefill?.instrumentId) }
    var instrumentMfid by rememberSaveable { mutableStateOf<String?>(null) }
    var sessionName by rememberSaveable { mutableStateOf(prefill?.sessionName ?: "") }
    var dataType by rememberSaveable { mutableStateOf("") }
    var metadata by rememberSaveable(stateSaver = NullableJsonObjectSaver) { mutableStateOf(null) }
    var isPublic by rememberSaveable { mutableStateOf(false) }
    var timestamp by rememberSaveable { mutableStateOf(prefill?.timestamp ?: currentIsoDateTime()) }
    var selectedProjectId by rememberSaveable { mutableStateOf(prefill?.projectId ?: initialProjectId) }
    var projectDropdownExpanded by remember { mutableStateOf(false) }
    // Initialised from FilesHolder so the list survives navigation away and back
    // (remember is wiped when the screen leaves composition; FilesHolder bridges the gap).
    var pendingFiles by remember { mutableStateOf(FilesHolder.files) }

    val repository = koinInject<CrucibleRepository>()
    val projects: List<Project> = remember { repository.getCachedProjects() ?: emptyList() }
    val selectedProject = projects.firstOrNull { it.projectId == selectedProjectId }

    val createViewModel: CreateDatasetViewModel = koinViewModel()
    val saveState by createViewModel.saveState.collectAsStateWithLifecycle()
    val isSaving = saveState is SaveState.Saving
    val snackbarHostState = remember { SnackbarHostState() }
    val ctx = getPlatformContext()

    // Only the fields a user could have actually typed/toggled/attached - timestamp defaults to
    // "now" on first composition, so it would always read as dirty if included here.
    val hasUnsavedChanges = name.isNotBlank() || measurement.isNotBlank() || instrumentName.isNotBlank() ||
        sessionName.isNotBlank() || dataType.isNotBlank() || !metadata.isNullOrEmpty() || isPublic ||
        pendingFiles.isNotEmpty() || (initialProjectId == null && selectedProjectId != null)
    var pendingNavigation by remember { mutableStateOf<(() -> Unit)?>(null) }

    BackHandler(enabled = hasUnsavedChanges && !isSaving) {
        pendingNavigation = onBack
    }

    LaunchedEffect(saveState) {
        when (val s = saveState) {
            is SaveState.Success -> {
                if (s.uploadWarning != null) showToast(ctx, s.uploadWarning)
                FilesHolder.clear()
                MetadataHolder.clear()
                createViewModel.resetState()
                onCreated(s.uuid)
            }
            is SaveState.Error   -> { snackbarHostState.showSnackbar(s.message); createViewModel.resetState() }
            else -> {}
        }
    }

    LaunchedEffect(MetadataHolder.isDirty) {
        if (MetadataHolder.isDirty) metadata = MetadataHolder.take()
    }
    LaunchedEffect(FilesHolder.isDirty) {
        if (FilesHolder.isDirty) pendingFiles = FilesHolder.take()
    }

    pendingNavigation?.let { action ->
        DiscardChangesDialog(
            onConfirm = {
                FilesHolder.clear()
                MetadataHolder.clear()
                pendingNavigation = null
                action()
            },
            onDismiss = { pendingNavigation = null }
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            AppTopBar(
                title = "New Dataset",
                onBack = { if (hasUnsavedChanges) pendingNavigation = onBack else { FilesHolder.clear(); MetadataHolder.clear(); onBack() } },
                actions = {
                    IconButton(onClick = { if (hasUnsavedChanges) pendingNavigation = onHome else { FilesHolder.clear(); MetadataHolder.clear(); onHome() } }) {
                        AppIcon(AppIcons.Home)
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(12.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedCard(
                onClick = {
                    FilesHolder.put(pendingFiles)
                    onOpenFilesScreen()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(AppIcons.AttachFile, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Column {
                            Text("Attached files", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                if (pendingFiles.isEmpty()) "No files attached"
                                else "${pendingFiles.size} file${if (pendingFiles.size != 1) "s" else ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    AppIcon(AppIcons.NavigateNext, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // Section: Basic Info
            Text("Basic Info", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name *") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { AppIcon(AppIcons.Dataset) }
            )
            OutlinedTextField(
                value = measurement,
                onValueChange = { measurement = it },
                label = { Text("Measurement") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { AppIcon(AppIcons.Sample) }
            )

            if (initialProjectId == null) {
                ExposedDropdownMenuBox(
                    expanded = projectDropdownExpanded,
                    onExpandedChange = { projectDropdownExpanded = it }
                ) {
                    OutlinedTextField(
                        value = selectedProject?.title ?: selectedProjectId ?: "",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Project *") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = projectDropdownExpanded) },
                        leadingIcon = { AppIcon(AppIcons.Project) },
                        modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(
                        expanded = projectDropdownExpanded,
                        onDismissRequest = { projectDropdownExpanded = false }
                    ) {
                        projects.forEach { project ->
                            DropdownMenuItem(
                                text = { Text(project.title ?: project.projectId) },
                                onClick = { selectedProjectId = project.projectId; projectDropdownExpanded = false }
                            )
                        }
                    }
                }
            } else {
                OutlinedTextField(
                    value = selectedProject?.title ?: initialProjectId,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Project *") },
                    leadingIcon = { AppIcon(AppIcons.Project) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Public", style = MaterialTheme.typography.bodyMedium)
                    Text("Visible to all users", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = isPublic, onCheckedChange = { isPublic = it })
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            Text("Scientific Details", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)

            OutlinedTextField(
                value = sessionName,
                onValueChange = { sessionName = it },
                label = { Text("Session") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { AppIcon(AppIcons.Tag) }
            )
            InstrumentPickerField(
                value = instrumentName,
                onValueChange = { instrumentName = it },
                onInstrumentSelected = {
                    instrumentId = it?.instrumentId
                    instrumentMfid = it?.uniqueId
                },
                modifier = Modifier.fillMaxWidth()
            )
            DateTimePickerField(value = timestamp, onValueChange = { timestamp = it }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                value = dataType,
                onValueChange = { dataType = it },
                label = { Text("Data Type") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                leadingIcon = { AppIcon(AppIcons.DataType) }
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            Text("Metadata", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)

            OutlinedCard(
                onClick = {
                    FilesHolder.put(pendingFiles)
                    MetadataHolder.put(metadata)
                    onOpenMetadataEditor()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(AppIcons.FileJson, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Column {
                            Text("Scientific metadata", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                if ((metadata?.size ?: 0) == 0) "No fields added"
                                else "${metadata!!.size} field${if (metadata!!.size != 1) "s" else ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    AppIcon(AppIcons.NavigateNext, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Button(
                onClick = {
                    createViewModel.create(
                        DatasetCreateRequest(
                            datasetName = name.trim(),
                            projectId = selectedProjectId.takeIf { selectedProject == null },
                            projectMfid = selectedProject?.uniqueId,
                            measurement = measurement.trim().ifBlank { null },
                            instrumentName = instrumentName.trim().ifBlank { null }.takeIf { instrumentMfid == null },
                            instrumentId = instrumentId.takeIf { instrumentMfid == null },
                            instrumentMfid = instrumentMfid,
                            sessionName = sessionName.trim().ifBlank { null },
                            timestamp = timestamp.trim().ifBlank { null },
                            dataType = dataType.trim().ifBlank { null },
                            public = isPublic
                        ),
                        files = pendingFiles,
                        metadata = metadata
                    )
                },
                enabled = name.isNotBlank() && !selectedProjectId.isNullOrBlank() && !isSaving,
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) {
                if (isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                } else {
                    AppIcon(AppIcons.Add, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Create Dataset")
                }
            }
        }
    }
}
