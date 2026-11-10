package crucible.lens.ui.detail

import crucible.lens.data.model.ResourceGraphEdge
import crucible.lens.data.model.ResourceGraphNode
import crucible.lens.data.model.ResourceGraphResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LineageGraphGroupTest {

    @Test
    fun currentRelationshipKindsAndThirdHopRemainDistinctInCycle() {
        val graph = ResourceGraphResponse(
            rootMfid = "root", depth = 3,
            nodes = listOf(
                ResourceGraphNode(mfid = "root", resourceType = "sample", depth = 0),
                ResourceGraphNode(mfid = "child", resourceType = "sample", depth = 1),
                ResourceGraphNode(mfid = "association", resourceType = "dataset", depth = 1),
                ResourceGraphNode(mfid = "second", resourceType = "sample", depth = 2),
                ResourceGraphNode(mfid = "third", resourceType = "sample", depth = 3)
            ),
            edges = listOf(
                ResourceGraphEdge(sourceMfid = "root", targetMfid = "child", relationshipType = "is_derived_from"),
                ResourceGraphEdge(sourceMfid = "root", targetMfid = "association", relationshipKind = "association"),
                ResourceGraphEdge(sourceMfid = "child", targetMfid = "second", relationshipType = "is_part_of"),
                ResourceGraphEdge(sourceMfid = "second", targetMfid = "third", relationshipType = "is_derived_from"),
                ResourceGraphEdge(sourceMfid = "child", targetMfid = "root", relationshipType = "is_derived_from")
            )
        )
        val grouped = groupResourceLineage(graph)
        assertEquals(setOf("child", "association"), grouped.directEntries.map { it.node.mfid }.toSet())
        assertEquals("Derived resource", grouped.directEntries.first { it.node.mfid == "child" }.relationshipLabel)
        assertEquals("Associated", grouped.directEntries.first { it.node.mfid == "association" }.relationshipLabel)
        assertEquals("Part", grouped.extendedEntries.first { it.node.mfid == "second" }.relationshipLabel)
        assertEquals(3, grouped.extendedEntries.first { it.node.mfid == "third" }.hopDistance)
        assertEquals(4, (grouped.directEntries + grouped.extendedEntries).size)
    }

    @Test
    fun groupResourceLineagePartitionsDirectAndExtendedNodesAndHandlesRedacted() {
        val graph = ResourceGraphResponse(
            rootMfid = "root-sample",
            depth = 2,
            nodes = listOf(
                ResourceGraphNode(
                    mfid = "root-sample",
                    resourceType = "sample",
                    name = "Root Sample",
                    projectId = "proj-1"
                ),
                ResourceGraphNode(
                    mfid = "parent-sample",
                    resourceType = "sample",
                    name = "Parent Sample",
                    projectId = "proj-1"
                ),
                ResourceGraphNode(
                    mfid = "child-dataset",
                    resourceType = "dataset",
                    name = "Child Dataset",
                    projectId = "proj-1"
                ),
                ResourceGraphNode(
                    mfid = "grandparent-sample",
                    resourceType = "sample",
                    name = null,
                    projectId = null,
                    redacted = true
                )
            ),
            edges = listOf(
                ResourceGraphEdge(
                    sourceMfid = "parent-sample",
                    targetMfid = "root-sample",
                    relationshipKind = "lineage",
                    relationshipType = "parent_sample"
                ),
                ResourceGraphEdge(
                    sourceMfid = "root-sample",
                    targetMfid = "child-dataset",
                    relationshipKind = "lineage",
                    relationshipType = "derived_from"
                ),
                ResourceGraphEdge(
                    sourceMfid = "grandparent-sample",
                    targetMfid = "parent-sample",
                    relationshipKind = "lineage",
                    relationshipType = "parent_sample"
                )
            )
        )

        val grouped = groupResourceLineage(graph)

        assertEquals(2, grouped.directEntries.size)
        val directMfids = grouped.directEntries.map { it.node.mfid }.toSet()
        assertEquals(setOf("parent-sample", "child-dataset"), directMfids)

        val parentEntry = grouped.directEntries.first { it.node.mfid == "parent-sample" }
        assertEquals("Parent sample", parentEntry.relationshipLabel)
        assertEquals(1, parentEntry.hopDistance)

        val childEntry = grouped.directEntries.first { it.node.mfid == "child-dataset" }
        assertEquals("Derived dataset", childEntry.relationshipLabel)
        assertEquals(1, childEntry.hopDistance)

        assertEquals(1, grouped.extendedEntries.size)
        val extendedEntry = grouped.extendedEntries.single()
        assertEquals("grandparent-sample", extendedEntry.node.mfid)
        assertTrue(extendedEntry.node.redacted)
        assertEquals(2, extendedEntry.hopDistance)
        assertEquals("Parent sample", extendedEntry.relationshipLabel)
        assertEquals("Parent Sample", extendedEntry.viaNodeName)
    }
}
