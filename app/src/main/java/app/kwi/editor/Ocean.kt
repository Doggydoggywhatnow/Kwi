// Port of Shared/EditorLayer/EditorMapLayer+Ocean.swift
//
// Computes a fill path (in screen coordinates) for water bounded by coastlines.

package app.kwi.editor

import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmPath
import app.kwi.osm.OsmPathBuilder
import app.kwi.osm.OsmRelation
import app.kwi.osm.OsmWay
import app.kwi.util.IsClockwisePolygon
import app.kwi.util.LatLon
import app.kwi.util.OSMPoint
import app.kwi.util.OSMRect
import kotlin.math.abs
import kotlin.math.atan2

object Ocean {
    private enum class CoastType { landOnLeft, outer, inner, unknown }

    private class Coastline<T>(var points: MutableList<T>, var coastType: CoastType)

    private fun <T> appendNodes(list: MutableList<T>, from: List<T>, addToBack: Boolean, reverseNodes: Boolean) {
        val nodes = if (reverseNodes) from.reversed() else from
        if (addToBack) list.addAll(nodes.drop(1)) else list.addAll(0, nodes.dropLast(1))
    }

    private fun isPointInRect(pt: OSMPoint, rect: OSMRect): Boolean {
        val delta = 0.0001
        return !(pt.x < rect.minX - delta || pt.x > rect.maxX + delta || pt.y < rect.minY - delta || pt.y > rect.maxY + delta)
    }

    private enum class SIDE { LEFT, TOP, RIGHT, BOTTOM }

    private fun wallForPoint(pt: OSMPoint, rect: OSMRect): SIDE? {
        val delta = 0.01
        if (abs(pt.x - rect.minX) < delta) return SIDE.LEFT
        if (abs(pt.y - rect.minY) < delta) return SIDE.TOP
        if (abs(pt.x - rect.maxX) < delta) return SIDE.RIGHT
        if (abs(pt.y - rect.maxY) < delta) return SIDE.BOTTOM
        return null
    }

    private fun containsPoint(rect: OSMRect, p: OSMPoint) =
        p.x >= rect.minX && p.x < rect.maxX && p.y >= rect.minY && p.y < rect.maxY

    private fun rotateLoop(loop: MutableList<OSMPoint>, viewRect: OSMRect): Boolean {
        if (loop.size < 4 || loop[0] != loop.last()) return false
        loop.removeAt(loop.size - 1)
        var index = 0
        for (point in loop) {
            if (!containsPoint(viewRect, point)) break
            index += 1
            if (index >= loop.size) {
                index = -1
                break
            }
        }
        if (index > 0) {
            val a = loop.subList(0, index).toList()
            repeat(index) { loop.removeAt(0) }
            loop.addAll(a)
        }
        loop.add(loop[0])
        return index >= 0
    }

    fun clipLineToRect(p1: OSMPoint, p2: OSMPoint, rect: OSMRect): List<OSMPoint> {
        val dx = p2.x - p1.x
        val dy = p2.y - p1.y
        val cross = ArrayList<Double>()
        if (dx != 0.0) {
            val vLeft = (rect.minX - p1.x) / dx
            val vRight = (rect.maxX - p1.x) / dx
            if (vLeft in 0.0..1.0) cross.add(vLeft)
            if (vRight in 0.0..1.0) cross.add(vRight)
        }
        if (dy != 0.0) {
            val vTop = (rect.minY - p1.y) / dy
            val vBottom = (rect.maxY - p1.y) / dy
            if (vTop in 0.0..1.0) cross.add(vTop)
            if (vBottom in 0.0..1.0) cross.add(vBottom)
        }
        cross.sort()
        return cross.map { OSMPoint(p1.x + it * dx, p1.y + it * dy) }.filter { isPointInRect(it, rect) }
    }

    private fun joinConnectedWays(origList0: List<Coastline<LatLon>>): List<Coastline<LatLon>> {
        val origList = origList0.filter { it.points.size > 1 }.toMutableList()
        val newList = ArrayList<Coastline<LatLon>>()
        while (origList.isNotEmpty()) {
            val parent = origList.removeAt(origList.size - 1)
            while (true) {
                val firstNode = parent.points[0]
                val lastNode = parent.points.last()
                if (firstNode == lastNode) break
                var found: Triple<Int, Boolean, Boolean>? = null
                for (index in origList.indices) {
                    val way = origList[index]
                    if (way.coastType != parent.coastType) continue
                    if (lastNode == way.points[0]) { found = Triple(index, true, false); break }
                    if (lastNode == way.points.last()) { found = Triple(index, true, true); break }
                    if (firstNode == way.points.last()) { found = Triple(index, false, false); break }
                    if (firstNode == way.points[0]) { found = Triple(index, false, true); break }
                }
                if (found == null) break
                val sibling = origList[found.first]
                appendNodes(parent.points, sibling.points, found.second, found.third)
                if (sibling.coastType.ordinal < parent.coastType.ordinal) {
                    parent.coastType = sibling.coastType
                    if (found.third) parent.points.reverse()
                }
                origList.removeAt(found.first)
            }
            newList.add(parent)
        }
        return newList
    }

    private fun intersectsLineSegment(rect: OSMRect, p1: OSMPoint, p2: OSMPoint) = rect.intersectsLineSegment(p1, p2)

    private fun visibleSegmentsOfWay(way0: List<OSMPoint>, viewRect: OSMRect): List<List<OSMPoint>> {
        val way = way0.toMutableList()
        val newWays = ArrayList<List<OSMPoint>>()
        var first = true
        var prevInside = false
        val isLoop = way[0] == way.last()
        var prevPoint = OSMPoint(0.0, 0.0)
        var trimmedSegment: MutableList<OSMPoint>? = null
        if (isLoop) {
            if (!rotateLoop(way, viewRect)) return listOf(way)
        }
        for (pt in way) {
            val isInside = containsPoint(viewRect, pt)
            if (first) {
                first = false
            } else {
                var isEntry = false
                var isExit = false
                if (prevInside) {
                    if (!isInside) isExit = true
                } else {
                    if (isInside) {
                        isEntry = true
                    } else if (intersectsLineSegment(viewRect, prevPoint, pt) && !pt.x.isInfinite() && !prevPoint.x.isInfinite()) {
                        isEntry = true
                        isExit = true
                    }
                }
                val pts = if (isEntry || isExit) clipLineToRect(prevPoint, pt, viewRect) else null
                if (isEntry) {
                    if (pts.isNullOrEmpty()) {
                        isExit = false
                    } else {
                        trimmedSegment = mutableListOf(pts[0])
                    }
                }
                if (isExit) {
                    if (trimmedSegment != null && !pts.isNullOrEmpty()) {
                        trimmedSegment.add(pts.last())
                        newWays.add(trimmedSegment)
                        trimmedSegment = null
                    }
                } else if (isInside) {
                    trimmedSegment?.add(pt)
                }
            }
            prevPoint = pt
            prevInside = isInside
        }
        return newWays
    }

    private fun addPointList(list: List<OSMPoint>, path: OsmPathBuilder) {
        var first = true
        for (pt in list) {
            if (pt.x.isInfinite()) break
            if (first) {
                first = false
                path.moveTo(pt)
            } else {
                path.lineTo(pt)
            }
        }
    }

    /** Returns an ocean fill path in screen coordinates, or null */
    fun oceanPath(objectList: List<OsmBaseObject>, viewRect: OSMRect, toScreen: (LatLon) -> OSMPoint): OsmPath? {
        val osmWays = ArrayList<Pair<OsmWay, CoastType>>()
        for (obj in objectList) {
            if (obj is OsmNode) continue
            if (!obj.isCoastline()) continue
            if (obj is OsmWay && obj.nodes.size >= 2) {
                osmWays.add(Pair(obj, if (obj.tags["natural"] == "coastline") CoastType.landOnLeft else CoastType.unknown))
            } else if (obj is OsmRelation) {
                for (member in obj.members) {
                    val way = member.obj as? OsmWay ?: continue
                    if (way.nodes.size < 2) continue
                    if (member.role == "outer") osmWays.add(Pair(way, CoastType.outer))
                    else if (member.role == "inner") osmWays.add(Pair(way, CoastType.inner))
                }
            }
        }
        if (osmWays.isEmpty()) return null

        osmWays.sortBy { it.second.ordinal }
        val seen = HashSet<OsmWay>()
        var latLonWays = ArrayList<Coastline<LatLon>>()
        for ((way, type) in osmWays) {
            if (!seen.add(way)) continue
            latLonWays.add(Coastline(way.nodes.map { it.latLon }.toMutableList(), type))
        }
        latLonWays = ArrayList(joinConnectedWays(latLonWays))

        var screenWays = latLonWays.map { w -> Coastline(w.points.map(toScreen).toMutableList(), w.coastType) }
        screenWays = screenWays.filter { it.points.size >= 4 || it.points[0] != it.points.last() }
        screenWays = screenWays.filter { w -> w.points.all { it.x.isFinite() && it.y.isFinite() } }

        for (way in screenWays) {
            if (way.points[0] == way.points.last()) {
                val reverse = when (way.coastType) {
                    CoastType.outer -> !(IsClockwisePolygon(way.points) ?: true)
                    CoastType.inner -> IsClockwisePolygon(way.points) ?: false
                    else -> false
                }
                if (reverse) way.points.reverse()
            } else if (way.coastType != CoastType.landOnLeft) {
                way.coastType = CoastType.unknown
            }
        }

        val visibleSegments = screenWays.flatMap { way ->
            visibleSegmentsOfWay(way.points, viewRect).map { Coastline(it.toMutableList(), way.coastType) }
        }.toMutableList()
        if (visibleSegments.isEmpty()) return null

        val islands = ArrayList<List<OSMPoint>>()
        visibleSegments.removeAll { a ->
            if (a.points[0] == a.points.last()) {
                islands.add(a.points)
                true
            } else {
                false
            }
        }

        val pointSet = LinkedHashSet<OSMPoint>()
        val entryDict = HashMap<OSMPoint, Coastline<OSMPoint>>()
        for (way in visibleSegments) {
            pointSet.add(way.points[0])
            pointSet.add(way.points.last())
            entryDict[way.points[0]] = way
        }
        val viewCenter = viewRect.center()
        val borderPoints = pointSet.sortedBy { atan2(it.y - viewCenter.y, it.x - viewCenter.x) }

        visibleSegments.sortBy { it.coastType.ordinal }

        val path = OsmPathBuilder()
        while (visibleSegments.isNotEmpty()) {
            val firstOutline = visibleSegments.removeAt(visibleSegments.size - 1)
            var exit = firstOutline.points.last()
            addPointList(firstOutline.points, path)
            while (true) {
                var nextOutline = entryDict[exit]
                if (nextOutline == null) {
                    val exitIndex = borderPoints.indexOf(exit)
                    if (exitIndex < 0) return null
                    val entryIndex = (exitIndex + 1) % borderPoints.size
                    nextOutline = entryDict[borderPoints[entryIndex]]
                }
                if (nextOutline == null) return null
                val entry = nextOutline.points[0]

                var point1 = exit
                val point2 = entry
                var wall1 = wallForPoint(point1, viewRect) ?: return null
                val wall2 = wallForPoint(point2, viewRect) ?: return null
                var loopCount = 0
                wallLoop@ while (true) {
                    loopCount += 1
                    if (loopCount > 100) return null
                    var w = wall1
                    while (true) {
                        when (w) {
                            SIDE.LEFT -> {
                                if (wall2 == SIDE.LEFT && point1.y > point2.y) break@wallLoop
                                point1 = OSMPoint(viewRect.minX, viewRect.minY)
                                path.lineTo(point1)
                                w = SIDE.TOP
                            }
                            SIDE.TOP -> {
                                if (wall2 == SIDE.TOP && point1.x < point2.x) break@wallLoop
                                point1 = OSMPoint(viewRect.maxX, viewRect.minY)
                                path.lineTo(point1)
                                w = SIDE.RIGHT
                            }
                            SIDE.RIGHT -> {
                                if (wall2 == SIDE.RIGHT && point1.y < point2.y) break@wallLoop
                                point1 = OSMPoint(viewRect.maxX, viewRect.maxY)
                                path.lineTo(point1)
                                w = SIDE.BOTTOM
                            }
                            SIDE.BOTTOM -> {
                                if (wall2 == SIDE.BOTTOM && point1.x > point2.x) break@wallLoop
                                point1 = OSMPoint(viewRect.minX, viewRect.maxY)
                                path.lineTo(point1)
                                wall1 = SIDE.LEFT
                                break
                            }
                        }
                    }
                }
                if (nextOutline === firstOutline) break
                if (!visibleSegments.contains(nextOutline)) return null
                for (pt in nextOutline.points) path.lineTo(pt)
                exit = nextOutline.points.last()
                visibleSegments.remove(nextOutline)
            }
        }
        for (island in islands) addPointList(island, path)
        return path.build()
    }

    val oceanColor = RGBAColor(0.0, 0.0, 1.0, 0.1)
}
