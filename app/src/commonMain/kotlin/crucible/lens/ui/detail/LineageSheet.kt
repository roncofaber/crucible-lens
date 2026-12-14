@file:OptIn(ExperimentalMaterial3Api::class)

package crucible.lens.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import crucible.lens.data.model.CrucibleResource
import crucible.lens.data.model.ResourceGraphEdge
import crucible.lens.data.model.ResourceGraphNode
import crucible.lens.data.model.ResourceGraphResponse
import crucible.lens.ui.common.AppIcon
import crucible.lens.ui.common.AppIcons
import crucible.lens.ui.common.ErrorCard
import crucible.lens.ui.common.IdText
import org.koin.compose.viewmodel.koinViewModel
import crucible.lens.ui.common.LoadState

internal data class LineageEntry(
    val node: ResourceGraphNode,
    val hopDistance: Int,
    val relationshipLabel: String,
    val relationshipKind: String = "lineage",
    val viaNodeName: String? = null
)

internal data class GroupedLineage(
    val directEntries: List<LineageEntry>,
    val extendedEntries: List<LineageEntry>
)

internal fun formatRelationshipType(type: String?, isSourceRoot: Boolean, kind: String = "lineage"): String =
    if (kind == "association") "Associated" else
    when (type) {
        null -> if (isSourceRoot) "Child resource" else "Parent resource"
        "is_derived_from" -> if (isSourceRoot) "Derived resource" else "Source resource"
        "is_part_of" -> if (isSourceRoot) "Part" else "Whole"
        "parent_sample" -> if (isSourceRoot) "Child sample" else "Parent sample"
        "parent_dataset" -> if (isSourceRoot) "Child dataset" else "Parent dataset"
        "derived_from" -> if (isSourceRoot) "Derived dataset" else "Source sample"
        "associated_sample" -> "Associated"
        else -> type.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

internal fun groupResourceLineage(graph: ResourceGraphResponse): GroupedLineage {
    val rootMfid = graph.rootMfid
    val nodesByMfid = graph.nodes.associateBy { it.mfid }

    val directEdgesByNeighbor = mutableMapOf<String, ResourceGraphEdge>()
    for (edge in graph.edges) {
        if (edge.sourceMfid == rootMfid && edge.targetMfid != rootMfid) {
            if (edge.targetMfid !in directEdgesByNeighbor) {
                directEdgesByNeighbor[edge.targetMfid] = edge
            }
        } else if (edge.targetMfid == rootMfid && edge.sourceMfid != rootMfid) {
            if (edge.sourceMfid !in directEdgesByNeighbor) {
                directEdgesByNeighbor[edge.sourceMfid] = edge
            }
        }
    }

    val directEntries = directEdgesByNeighbor.mapNotNull { (neighborMfid, edge) ->
        val node = nodesByMfid[neighborMfid] ?: ResourceGraphNode(
            mfid = neighborMfid,
            resourceType = "resource",
            redacted = true
        )
        val isSourceRoot = edge.sourceMfid == rootMfid
        LineageEntry(
            node = node,
            hopDistance = 1,
            relationshipLabel = formatRelationshipType(edge.relationshipType, isSourceRoot, edge.relationshipKind),
            relationshipKind = edge.relationshipKind
        )
    }.sortedWith(compareBy({ it.relationshipLabel }, { it.node.name ?: it.node.mfid }))

    val directMfids = directEdgesByNeighbor.keys
    val extendedEntriesMap = mutableMapOf<String, LineageEntry>()

    for (edge in graph.edges) {
        val (intermediateMfid, outerMfid, isIntermediateSource) = when {
            edge.sourceMfid in directMfids && edge.targetMfid != rootMfid && edge.targetMfid !in directMfids ->
                Triple(edge.sourceMfid, edge.targetMfid, true)
            edge.targetMfid in directMfids && edge.sourceMfid != rootMfid && edge.sourceMfid !in directMfids ->
                Triple(edge.targetMfid, edge.sourceMfid, false)
            else -> continue
        }
        if (outerMfid in extendedEntriesMap) continue
        val outerNode = nodesByMfid[outerMfid] ?: ResourceGraphNode(
            mfid = outerMfid,
            resourceType = "resource",
            redacted = true
        )
        val intermediateNode = nodesByMfid[intermediateMfid]
        val viaLabel = when {
            intermediateNode == null -> intermediateMfid.take(8)
            intermediateNode.redacted -> "restricted resource"
            !intermediateNode.name.isNullOrBlank() -> intermediateNode.name
            else -> intermediateNode.mfid.take(8)
        }
        extendedEntriesMap[outerMfid] = LineageEntry(
            node = outerNode,
            hopDistance = 2,
            relationshipLabel = formatRelationshipType(edge.relationshipType, isIntermediateSource, edge.relationshipKind),
            relationshipKind = edge.relationshipKind,
            viaNodeName = viaLabel
        )
    }

    for (node in graph.nodes) {
        if (node.mfid != rootMfid && node.mfid !in directMfids && node.mfid !in extendedEntriesMap) {
            val connectingEdge = graph.edges.firstOrNull {
                it.sourceMfid == node.mfid || it.targetMfid == node.mfid
            }
            val label = connectingEdge?.let {
                formatRelationshipType(it.relationshipType, it.sourceMfid != node.mfid, it.relationshipKind)
            } ?: "Linked"
            extendedEntriesMap[node.mfid] = LineageEntry(
                node = node,
                hopDistance = node.depth.coerceAtLeast(2),
                relationshipLabel = label,
                relationshipKind = connectingEdge?.relationshipKind ?: "lineage"
            )
        }
    }

    val extendedEntries = extendedEntriesMap.values
        .sortedWith(compareBy({ it.relationshipLabel }, { it.node.name ?: it.node.mfid }))

    return GroupedLineage(
        directEntries = directEntries,
        extendedEntries = extendedEntries
    )
}

@Composable
fun LineageSheet(
    resource: CrucibleResource,
    onDismiss: () -> Unit,
    onNavigateToResource: (String) -> Unit
) {
    val viewModel = koinViewModel<LineageViewModel>()
    var selectedDepth by rememberSaveable { mutableStateOf(2) }
    var refreshTrigger by remember { mutableStateOf(0) }
    val loadState by viewModel.state.collectAsStateWithLifecycle()
    val cachedGraph = (loadState as? LoadState.Success)?.data
        ?.takeIf { it.rootMfid == resource.uniqueId && it.depth == selectedDepth }
    val isLoading = loadState is LoadState.Loading || loadState.isRefreshingNow
    val errorMessage = (loadState as? LoadState.Error)?.message ?: (loadState as? LoadState.Success)?.refreshError

    LaunchedEffect(resource.uniqueId, selectedDepth, refreshTrigger) {
        viewModel.load(resource.uniqueId, selectedDepth, refreshTrigger > 0)
    }

    val grouped = remember(cachedGraph) {
        cachedGraph?.let { groupResourceLineage(it) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 4.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    AppIcon(
                        AppIcons.ResourceHierarchy,
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text("Resource Lineage", style = MaterialTheme.typography.titleLarge)
                        Text(
                            resource.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = { refreshTrigger++ },
                    enabled = !isLoading
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        AppIcon(AppIcons.Refresh)
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Depth",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                listOf(1, 2, 3).forEach { depthOption ->
                    FilterChip(
                        selected = selectedDepth == depthOption,
                        onClick = { selectedDepth = depthOption },
                        label = { Text(if (depthOption == 1) "1 hop" else "$depthOption hops") }
                    )
                }
            }

            if (cachedGraph?.truncated == true || cachedGraph?.hasMore == true) {
                Text("More relationships exist beyond this view. Open a linked resource to explore further.", style = MaterialTheme.typography.bodySmall)
            }
            if (errorMessage != null) {
                ErrorCard(
                    title = "Could not load lineage graph",
                    message = errorMessage,
                    onRetry = { refreshTrigger++ }
                )
            }
            if (isLoading && cachedGraph == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else if (grouped != null) {
                if (grouped.directEntries.isEmpty() && grouped.extendedEntries.isEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AppIcon(
                                AppIcons.ResourceHierarchy,
                                modifier = Modifier.size(28.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "No linked resources",
                                style = MaterialTheme.typography.titleMedium
                            )
                            Text(
                                "This resource has no recorded ancestors, descendants, or associations.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    if (grouped.directEntries.isNotEmpty()) {
                        LineageSection(
                            title = "Direct Relationships (1 hop)",
                            entries = grouped.directEntries,
                            onNodeClick = { mfid ->
                                onDismiss()
                                onNavigateToResource(mfid)
                            }
                        )
                    }
                    if (grouped.extendedEntries.isNotEmpty()) {
                        LineageSection(
                            title = "Extended Lineage (2+ hops)",
                            entries = grouped.extendedEntries,
                            onNodeClick = { mfid ->
                                onDismiss()
                                onNavigateToResource(mfid)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LineageSection(
    title: String,
    entries: List<LineageEntry>,
    onNodeClick: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = "$title (${entries.size})",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 4.dp)
        )
        for (entry in entries) {
            LineageNodeRow(
                entry = entry,
                onClick = {
                    if (!entry.node.redacted) {
                        onNodeClick(entry.node.mfid)
                    }
                }
            )
        }
    }
}

@Composable
private fun LineageNodeRow(
    entry: LineageEntry,
    onClick: () -> Unit
) {
    val node = entry.node
    val isRedacted = node.redacted
    val icon = when {
        isRedacted -> AppIcons.Private
        node.resourceType == "sample" -> AppIcons.Sample
        node.resourceType == "dataset" -> AppIcons.Dataset
        else -> AppIcons.ResourceHierarchy
    }
    val displayTitle = when {
        isRedacted -> "Restricted Resource"
        !node.name.isNullOrBlank() -> node.name
        else -> node.mfid
    }
    val subtitleParts = buildList {
        add(entry.relationshipLabel)
        entry.viaNodeName?.let { add("via $it") }
        if (!isRedacted && !node.projectId.isNullOrBlank()) {
            add(node.projectId)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .then(
                if (!isRedacted) Modifier.clickable(onClick = onClick) else Modifier
            )
            .padding(vertical = 10.dp, horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIcon(
            icon = icon,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = displayTitle,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isRedacted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitleParts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            IdText(node.mfid)
        }
        if (!isRedacted) {
            Spacer(modifier = Modifier.width(8.dp))
            AppIcon(
                AppIcons.NavigateNext,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
