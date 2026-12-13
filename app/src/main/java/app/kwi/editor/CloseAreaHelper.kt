// Port of Shared/EditorLayer/CloseAreaHelper.swift

package app.kwi.editor

import app.kwi.map.MapTransform
import app.kwi.osm.OsmMapData
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmWay
import app.kwi.util.OSMPoint

class CloseAreaHelper private constructor(val selectedWay: OsmWay, val paths: List<ConnectingPath>) {

    /** All nodes along the path, including the two endpoints of selectedWay */
    class ConnectingPath(val nodes: List<OsmNode>)

    /** Returns the index into paths of the path closest to point, or null if none within radius. */
    fun pathIndex(nearScreenPoint: OSMPoint, mapTransform: MapTransform, radius: Double): Int? {
        var bestIndex: Int? = null
        var bestDist = radius
        for ((i, path) in paths.withIndex()) {
            for (j in 1 until path.nodes.size) {
                val p1 = mapTransform.screenPoint(path.nodes[j - 1].latLon, birdsEye = true)
                val p2 = mapTransform.screenPoint(path.nodes[j].latLon, birdsEye = true)
                val dist = nearScreenPoint.distanceToLineSegment(p1, p2)
                if (dist < bestDist) {
                    bestDist = dist
                    bestIndex = i
                }
            }
        }
        return bestIndex
    }

    private class SearchState(
        val currentNode: OsmNode,
        val pathNodes: List<OsmNode>,
        val usedWayIdents: Set<Long>,
        val usedWays: Set<OsmWay>,
        val visitedNodeIdents: Set<Long>,
    )

    companion object {
        private const val maxWaysPerPath = 6
        private const val maxPaths = 10

        /** Returns null when the way is already closed, has fewer than 2 nodes, or no connecting path is found. */
        fun create(selectedWay: OsmWay, mapData: OsmMapData): CloseAreaHelper? {
            if (selectedWay.isClosed() || selectedWay.nodes.size < 2) return null
            val firstNode = selectedWay.nodes.first()
            val lastNode = selectedWay.nodes.last()
            if (firstNode === lastNode) return null
            val raw = findConnectingPaths(lastNode, firstNode, selectedWay, mapData)
            if (raw.isEmpty()) return null
            return CloseAreaHelper(selectedWay, raw.take(maxPaths).map { ConnectingPath(it) })
        }

        private fun findConnectingPaths(start: OsmNode, goal: OsmNode, excluding: OsmWay, mapData: OsmMapData): List<List<OsmNode>> {
            val results = ArrayList<List<OsmNode>>()
            val queue = ArrayList<SearchState>()
            queue.add(SearchState(start, listOf(start), setOf(excluding.ident), emptySet(), setOf(start.ident)))
            while (queue.isNotEmpty() && results.size < maxPaths) {
                val state = queue.removeAt(queue.size - 1)
                if (state.usedWays.size >= maxWaysPerPath) continue
                for (way in mapData.waysContaining(state.currentNode)) {
                    if (state.usedWayIdents.contains(way.ident)) continue
                    val wayNodes = way.nodes
                    for ((startIdx, node) in wayNodes.withIndex()) {
                        if (node !== state.currentNode) continue
                        if (way.isClosed() && startIdx == wayNodes.size - 1) continue
                        walk(wayNodes, startIdx, 1, way, state, goal, queue, results)
                        walk(wayNodes, startIdx, -1, way, state, goal, queue, results)
                    }
                }
            }
            return results
        }

        private fun walk(
            wayNodes: List<OsmNode>,
            startIdx: Int,
            step: Int,
            way: OsmWay,
            state: SearchState,
            goal: OsmNode,
            queue: MutableList<SearchState>,
            results: MutableList<List<OsmNode>>,
        ) {
            val newPath = state.pathNodes.toMutableList()
            val newVisited = state.visitedNodeIdents.toMutableSet()
            val newUsedIdents = state.usedWayIdents + way.ident
            val newUsedWays = state.usedWays + way

            fun visit(node: OsmNode): Boolean? {
                if (node === goal) {
                    newPath.add(node)
                    results.add(newPath.toList())
                    return false
                }
                if (newVisited.contains(node.ident)) return false
                newPath.add(node)
                newVisited.add(node.ident)
                if (node.wayCount > 1) {
                    queue.add(SearchState(node, newPath.toList(), newUsedIdents, newUsedWays, newVisited.toSet()))
                }
                return true
            }

            if (way.isClosed()) {
                val ringCount = wayNodes.size - 1
                var idx = (startIdx + step + ringCount) % ringCount
                repeat(ringCount - 1) {
                    if (visit(wayNodes[idx]) != true) return
                    idx = (idx + step + ringCount) % ringCount
                }
            } else {
                var idx = startIdx + step
                while (idx >= 0 && idx < wayNodes.size) {
                    if (visit(wayNodes[idx]) != true) return
                    idx += step
                }
            }
        }
    }
}
