package crucible.lens.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import crucible.lens.data.model.DeletionPreviewRead
import crucible.lens.data.model.DeletionRequestRead
import crucible.lens.data.model.DeletionReviewDecision
import crucible.lens.data.model.User
import crucible.lens.data.util.formatDateTime
import crucible.lens.data.util.userDisplayName

internal fun formatDeletionBlockingSummary(preview: DeletionPreviewRead?): List<String> {
    if (preview == null) return emptyList()
    return preview.blocking.entries
        .filter { it.value > 0 }
        .map { (key, count) ->
            val label = key.replace('_', ' ')
            "$count blocking $label"
        }
}

internal fun formatDeletionPreviewSummary(preview: DeletionPreviewRead?): List<String> {
    if (preview == null) return emptyList()
    return buildList {
        if (preview.removedGrants.isNotEmpty()) {
            val count = preview.removedGrants.size
            add("$count access grant${if (count == 1) "" else "s"} will be removed")
        }
        if (preview.membershipsRemoved > 0) {
            val count = preview.membershipsRemoved
            add("$count membership${if (count == 1) "" else "s"} will be removed")
        }
        if (preview.joinRequestsRemoved > 0) {
            val count = preview.joinRequestsRemoved
            add("$count join request${if (count == 1) "" else "s"} will be removed")
        }
        if (preview.serviceAccountsUnbound > 0) {
            val count = preview.serviceAccountsUnbound
            add("$count service account${if (count == 1) "" else "s"} will be unbound")
        }
    }
}

internal fun deletionResourceDisplayLabel(request: DeletionRequestRead): String =
    request.resourceName?.takeIf { it.isNotBlank() }
        ?: request.resourceId?.takeIf { it.isNotBlank() }
        ?: request.resourceMfid

@Composable
internal fun DeletionRequestRow(
    request: DeletionRequestRead,
    requesterFallback: User? = null,
    reviewerFallback: User? = null,
    showRequester: Boolean = true,
    showProject: Boolean = false,
    isReviewing: Boolean = false,
    reviewDisabled: Boolean = false,
    onResourceClick: ((DeletionRequestRead) -> Unit)? = null,
    onUserClick: ((String) -> Unit)? = null,
    onApprove: ((DeletionRequestRead) -> Unit)? = null,
    onReject: ((DeletionRequestRead) -> Unit)? = null
) {
    val icon = when (request.resourceType) {
        "sample" -> AppIcons.Sample
        "dataset" -> AppIcons.Dataset
        "project" -> AppIcons.Project
        "instrument" -> AppIcons.Instrument
        else -> AppIcons.RequestDeletion
    }
    val resourceLabel = deletionResourceDisplayLabel(request)
    val canOpenResource = onResourceClick != null &&
        request.resourceMfid.isNotBlank() &&
        request.status != "approved" &&
        request.preview?.deleted != true
    val blockingLines = formatDeletionBlockingSummary(request.preview)
    val previewLines = formatDeletionPreviewSummary(request.preview)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        AppIcon(
            icon = icon,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .then(
                    if (canOpenResource) {
                        Modifier.clickable { onResourceClick(request) }
                    } else {
                        Modifier
                    }
                ),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = resourceLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = if (canOpenResource) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
            if (showProject && !request.projectId.isNullOrBlank()) {
                Text(
                    text = "Project: ${request.projectId}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (showRequester && (request.requester != null || request.requesterId.isNotBlank())) {
                val requester = request.requester ?: requesterFallback
                val requesterId = request.requesterId.ifBlank { requester?.uniqueId.orEmpty() }
                val requesterLabel = userDisplayName(
                    requester?.firstName,
                    requester?.lastName,
                    requester?.username,
                    requesterId
                )
                val requesterTarget = requester?.username ?: requesterId.takeIf { it.isNotBlank() }
                Text(
                    text = "Requested by $requesterLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (onUserClick != null && requesterTarget != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = if (onUserClick != null && requesterTarget != null) {
                        Modifier.clickable { onUserClick(requesterTarget) }
                    } else {
                        Modifier
                    }
                )
            }
            if (!request.reason.isNullOrBlank()) {
                Text(
                    text = request.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            blockingLines.forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            previewLines.forEach { line ->
                Text(
                    text = line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!request.requestTime.isNullOrBlank()) {
                Text(
                    text = formatDateTime(request.requestTime),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            val reviewer = request.reviewer ?: reviewerFallback
            val reviewerId = request.reviewerId ?: reviewer?.uniqueId
            if (request.status != "pending" && !reviewerId.isNullOrBlank()) {
                val reviewerLabel = userDisplayName(
                    reviewer?.firstName,
                    reviewer?.lastName,
                    reviewer?.username,
                    reviewerId
                )
                val reviewerTarget = reviewer?.username ?: reviewerId
                Text(
                    text = "Reviewed by $reviewerLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (onUserClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = if (onUserClick != null) {
                        Modifier.clickable { onUserClick(reviewerTarget) }
                    } else {
                        Modifier
                    }
                )
            }
            if (!request.reviewerNotes.isNullOrBlank()) {
                Text(
                    text = "Note: ${request.reviewerNotes}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (onApprove != null && onReject != null && request.status == "pending") {
            if (isReviewing) {
                Box(modifier = Modifier.width(64.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                }
            } else {
                IconButton(
                    onClick = { onApprove(request) },
                    enabled = !reviewDisabled && blockingLines.isEmpty(),
                    modifier = Modifier.size(32.dp).semantics { contentDescription = "Approve deletion request" }
                ) {
                    AppIcon(
                        AppIcons.Check,
                        modifier = Modifier.size(20.dp),
                        tint = if (!reviewDisabled && blockingLines.isEmpty()) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = AppContentAlpha.Disabled)
                        }
                    )
                }
                IconButton(
                    onClick = { onReject(request) },
                    enabled = !reviewDisabled,
                    modifier = Modifier.size(32.dp).semantics { contentDescription = "Reject deletion request" }
                ) {
                    AppIcon(
                        AppIcons.UsernameTaken,
                        modifier = Modifier.size(18.dp),
                        tint = if (!reviewDisabled) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = AppContentAlpha.Disabled)
                        }
                    )
                }
            }
        } else {
            val (statusLabel, statusColor) = when (request.status) {
                "approved" -> "Approved" to MaterialTheme.colorScheme.primary
                "rejected" -> "Rejected" to MaterialTheme.colorScheme.error
                else -> request.status.replaceFirstChar { it.uppercase() } to MaterialTheme.colorScheme.onSurfaceVariant
            }
            Text(statusLabel, style = MaterialTheme.typography.labelMedium, color = statusColor)
        }
    }
}

@Composable
internal fun DeletionReviewDialog(
    request: DeletionRequestRead,
    decision: DeletionReviewDecision,
    isSubmitting: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onConfirm: (notes: String) -> Unit
) {
    var notes by rememberSaveable(request.id, decision) { mutableStateOf("") }
    val isApprove = decision == DeletionReviewDecision.Approved
    val resourceLabel = deletionResourceDisplayLabel(request)
    val blockingLines = formatDeletionBlockingSummary(request.preview)
    val previewLines = formatDeletionPreviewSummary(request.preview)

    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(
                    icon = if (isApprove) AppIcons.Delete else AppIcons.UsernameTaken,
                    tint = if (isApprove) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                Text(if (isApprove) "Approve deletion" else "Reject deletion request")
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (isApprove) {
                        "Approving this request will permanently delete \"$resourceLabel\"."
                    } else {
                        "Reject the deletion request for \"$resourceLabel\"."
                    },
                    style = MaterialTheme.typography.bodySmall
                )
                if (!request.reason.isNullOrBlank()) {
                    Text(
                        text = "Reason: ${request.reason}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                blockingLines.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                previewLines.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Reviewer notes (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isSubmitting,
                    minLines = 2,
                    maxLines = 4
                )
                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(notes) },
                enabled = !isSubmitting && (!isApprove || blockingLines.isEmpty())
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(
                        text = if (isApprove) "Delete" else "Reject",
                        color = if (isApprove) MaterialTheme.colorScheme.error else Color.Unspecified
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isSubmitting) {
                Text("Cancel")
            }
        }
    )
}
