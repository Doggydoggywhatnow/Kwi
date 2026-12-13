// Platform-independent replacement for CGPath as used by the OSM model classes.

package app.kwi.osm

import app.kwi.util.OSMPoint
import app.kwi.util.OSMRect

/** A path made of polyline sub-paths (each starts with a moveTo). */
class OsmPath(val subpaths: List<List<OSMPoint>>) {
    val boundingBox: OSMRect by lazy {
        var minX = Double.POSITIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        for (sp in subpaths) for (p in sp) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        if (minX.isInfinite()) OSMRect(OSMPoint(Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY), app.kwi.util.OSMSize.zero)
        else OSMRect(minX, minY, maxX - minX, maxY - minY)
    }

    fun translated(dx: Double, dy: Double) = OsmPath(subpaths.map { sp -> sp.map { OSMPoint(it.x + dx, it.y + dy) } })

    val isEmpty get() = subpaths.all { it.isEmpty() }
}

class OsmPathBuilder {
    private val subpaths = ArrayList<MutableList<OSMPoint>>()
    fun moveTo(p: OSMPoint) {
        subpaths.add(mutableListOf(p))
    }

    fun lineTo(p: OSMPoint) {
        if (subpaths.isEmpty()) subpaths.add(mutableListOf())
        subpaths.last().add(p)
    }

    fun build() = OsmPath(subpaths)
}
