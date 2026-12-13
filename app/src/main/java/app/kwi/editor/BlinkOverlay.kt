// Port of BlinkOverlay.swift: marching-ants highlight of nodes/ways, drawn by EditorMapLayer.

package app.kwi.editor

import app.kwi.map.MapTransform
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmWay
import app.kwi.util.OSMPoint

class BlinkOverlay private constructor(
    val color: RGBAColor,
    /** Returns a list of screen-space polylines; a node is a circle (isCircle=true, single center point) */
    val provider: (MapTransform) -> List<OSMPoint>,
    val isCircle: Boolean,
) {
    enum class Direction { forward, backward }

    companion object {
        fun node(node: OsmNode, color: RGBAColor = RGBAColor.white) =
            BlinkOverlay(color, { mt -> listOf(mt.screenPoint(node.latLon, birdsEye = true)) }, true)

        fun nodes(nodes: List<OsmNode>, color: RGBAColor = RGBAColor.white) =
            BlinkOverlay(color, { mt -> nodes.map { mt.screenPoint(it.latLon, birdsEye = true) } }, false)

        fun way(way: OsmWay, color: RGBAColor = RGBAColor.white) =
            BlinkOverlay(color, { mt -> way.nodes.map { mt.screenPoint(it.latLon, birdsEye = true) } }, false)

        fun waySegment(way: OsmWay, segment: Int, color: RGBAColor = RGBAColor.white) =
            BlinkOverlay(color, { mt ->
                if (segment + 1 < way.nodes.size) {
                    way.nodes.subList(segment, segment + 2).map { mt.screenPoint(it.latLon, birdsEye = true) }
                } else {
                    emptyList()
                }
            }, false)

        fun between(way: OsmWay, from: OsmNode, to: OsmNode, direction: Direction?, color: RGBAColor = RGBAColor.white) =
            BlinkOverlay(color, { mt -> nodesAlong(way, from, to, direction).map { mt.screenPoint(it.latLon, birdsEye = true) } }, false)

        fun nodesAlong(way: OsmWay, from: OsmNode, to: OsmNode, direction: Direction?): List<OsmNode> {
            val nodes = way.nodes
            val fromIdx = nodes.indexOfFirst { it === from }
            val toIdx = nodes.indexOfFirst { it === to }
            if (fromIdx < 0 || toIdx < 0) return emptyList()
            return if (way.isClosed()) {
                val ringCount = nodes.size - 1
                val isForward = (direction ?: Direction.forward) == Direction.forward
                val start = if (isForward) fromIdx % ringCount else toIdx % ringCount
                val end = if (isForward) toIdx % ringCount else fromIdx % ringCount
                val slice = if (start <= end) nodes.subList(start, end + 1) else nodes.subList(start, ringCount) + nodes.subList(0, end + 1)
                if (isForward) slice else slice.reversed()
            } else {
                if (fromIdx <= toIdx) nodes.subList(fromIdx, toIdx + 1) else nodes.subList(toIdx, fromIdx + 1).reversed()
            }
        }
    }
}
