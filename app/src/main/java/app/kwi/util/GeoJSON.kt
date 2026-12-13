// Port of Shared/GeoJSON.swift

package app.kwi.util

class GeoJsonError(message: String) : Exception(message)

/** A "bezier path" of lat/lon points: a list of sub-paths. Closed loops are flagged. */
class LatLonPath(val subpaths: List<List<OSMPoint>>, val closed: List<Boolean>) {
    val bounds: OSMRect by lazy {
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
        if (minX.isInfinite()) OSMRect.zero else OSMRect(minX, minY, maxX - minX, maxY - minY)
    }

    fun firstPoint(): OSMPoint? = subpaths.firstOrNull { it.isNotEmpty() }?.first()

    /** Non-zero winding containment test (UIBezierPath.contains) */
    fun contains(pt: OSMPoint): Boolean {
        if (!bounds.containsPoint(pt)) return false
        var winding = 0
        for (sp in subpaths) {
            val n = sp.size
            if (n < 2) continue
            for (i in 0 until n) {
                val a = sp[i]
                val b = sp[(i + 1) % n]
                if (a.y <= pt.y) {
                    if (b.y > pt.y && isLeft(a, b, pt) > 0) winding++
                } else {
                    if (b.y <= pt.y && isLeft(a, b, pt) < 0) winding--
                }
            }
        }
        return winding != 0
    }

    private fun isLeft(a: OSMPoint, b: OSMPoint, p: OSMPoint) = (b.x - a.x) * (p.y - a.y) - (p.x - a.x) * (b.y - a.y)
}

sealed class GeoJSONGeometryPoints {
    data class Point(val point: LatLon) : GeoJSONGeometryPoints()
    data class MultiPoint(val points: List<LatLon>) : GeoJSONGeometryPoints()
    data class LineString(val points: List<LatLon>) : GeoJSONGeometryPoints()
    data class MultiLineString(val points: List<List<LatLon>>) : GeoJSONGeometryPoints()
    data class Polygon(val points: List<List<LatLon>>) : GeoJSONGeometryPoints()
    data class MultiPolygon(val points: List<List<List<LatLon>>>) : GeoJSONGeometryPoints()
    data class GeometryCollection(val geometries: List<GeoJSONGeometry>) : GeoJSONGeometryPoints()

    fun isPoint() = this is Point

    companion object {
        private fun latLon(a: Any?): LatLon {
            val l = a as? List<*> ?: throw GeoJsonError("invalidDataShapeForType")
            if (l.size !in 2..3) throw GeoJsonError("badCoordinateArray(${l.size})")
            return LatLon(lon = (l[0] as Number).toDouble(), lat = (l[1] as Number).toDouble())
        }

        private fun list(a: Any?) = a as? List<*> ?: throw GeoJsonError("invalidDataShapeForType")

        /** Parse from a JSON dictionary (already decoded to Map/List) */
        fun fromJson(json: Map<String, Any?>): GeoJSONGeometryPoints {
            val type = json["type"] as? String ?: throw GeoJsonError("missingType")
            if (type == "GeometryCollection") {
                val geoms = list(json["geometries"]).map { GeoJSONGeometry(fromJson(it as Map<String, Any?>)) }
                return GeometryCollection(geoms)
            }
            val c = json["coordinates"] ?: throw GeoJsonError("missingType")
            return when (type) {
                "Point" -> Point(latLon(c))
                "MultiPoint" -> MultiPoint(list(c).map { latLon(it) })
                "LineString" -> LineString(list(c).map { latLon(it) })
                "MultiLineString" -> MultiLineString(list(c).map { l -> list(l).map { latLon(it) } })
                "Polygon" -> Polygon(list(c).map { l -> list(l).map { latLon(it) } })
                "MultiPolygon" -> MultiPolygon(list(c).map { p -> list(p).map { l -> list(l).map { latLon(it) } } })
                else -> throw GeoJsonError("invalidGeometryType($type)")
            }
        }
    }

    fun bezierPath(): LatLonPath {
        val subpaths = ArrayList<List<OSMPoint>>()
        val closed = ArrayList<Boolean>()
        fun line(points: List<LatLon>) {
            if (points.size < 2) throw GeoJsonError("lineStringHasTooFewPoints")
            subpaths.add(points.map { OSMPoint(it.lon, it.lat) })
            closed.add(false)
        }
        fun loop(points: List<LatLon>) {
            if (points.size < 4) throw GeoJsonError("polygonHasTooFewPoints")
            subpaths.add(points.map { OSMPoint(it.lon, it.lat) })
            closed.add(true)
        }
        when (this) {
            is Point, is MultiPoint -> {}
            is LineString -> line(points)
            is MultiLineString -> points.forEach { line(it) }
            is Polygon -> points.forEach { loop(it) }
            is MultiPolygon -> points.forEach { p -> p.forEach { loop(it) } }
            is GeometryCollection -> for (g in geometries) {
                val p = g.latLonBezierPath ?: continue
                subpaths.addAll(p.subpaths)
                closed.addAll(p.closed)
            }
        }
        return LatLonPath(subpaths, closed)
    }
}

class GeoJSONGeometry(val geometryPoints: GeoJSONGeometryPoints) {
    val latLonBezierPath: LatLonPath? = try {
        geometryPoints.bezierPath()
    } catch (e: Exception) {
        null
    }
    val uuid: String = java.util.UUID.randomUUID().toString()

    constructor(json: Map<String, Any?>) : this(GeoJSONGeometryPoints.fromJson(json))

    fun firstPoint(): LatLon? = when (val g = geometryPoints) {
        is GeoJSONGeometryPoints.Point -> g.point
        is GeoJSONGeometryPoints.MultiPoint -> g.points.firstOrNull()
        else -> latLonBezierPath?.firstPoint()?.let { LatLon(it.x, it.y) }
    }

    fun firstLinePoint(): LatLon? = latLonBezierPath?.firstPoint()?.let { LatLon(it.x, it.y) }

    fun contains(point: OSMPoint): Boolean = latLonBezierPath?.contains(point) ?: false
    fun contains(latLon: LatLon): Boolean = contains(OSMPoint(latLon.lon, latLon.lat))
}

class GeoJSONFeature(
    val id: String?,
    val geometry: GeoJSONGeometry?,
    val properties: Map<String, Any?>?,
) {
    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromJson(m: Map<String, Any?>): GeoJSONFeature {
            if (m["type"] != "Feature") throw GeoJsonError("invalidDataShapeForType")
            val id = when (val i = m["id"]) {
                null -> null
                is Number -> i.toLong().toString()
                else -> i.toString()
            }
            val geom = (m["geometry"] as? Map<String, Any?>)?.let { GeoJSONGeometry(it) }
            return GeoJSONFeature(id, geom, m["properties"] as? Map<String, Any?>)
        }
    }
}

class GeoJSONFeatureCollection(val features: List<GeoJSONFeature>) {
    fun firstPoint(): LatLon? =
        features.asSequence().mapNotNull { it.geometry?.firstLinePoint() }.firstOrNull()
            ?: features.firstOrNull()?.geometry?.firstPoint()

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun parse(data: ByteArray): GeoJSONFeatureCollection {
            val m = Json.parseToNative(String(data, Charsets.UTF_8)) as? Map<String, Any?>
                ?: throw GeoJsonError("invalidDataShapeForType")
            if (m["type"] != "FeatureCollection") throw GeoJsonError("invalidDataShapeForType")
            val features = (m["features"] as? List<Any?>)?.map { GeoJSONFeature.fromJson(it as Map<String, Any?>) } ?: emptyList()
            return GeoJSONFeatureCollection(features)
        }
    }
}
