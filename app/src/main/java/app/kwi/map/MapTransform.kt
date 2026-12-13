// Port of Shared/MapTransform.swift

package app.kwi.map

import app.kwi.osm.OsmBaseObject
import app.kwi.util.LatLon
import app.kwi.util.NotificationService
import app.kwi.util.OSMPoint
import app.kwi.util.OSMRect
import app.kwi.util.OSMTransform
import app.kwi.util.notify
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/** Convert from latitude to Mercator projected latitude */
fun lat2latp(a: Double): Double = 180 / Math.PI * ln(tan(Math.PI / 4 + a * (Math.PI / 180) / 2))

/** Convert Mercator projected latitude to latitude */
fun latp2lat(a: Double): Double = 180 / Math.PI * (2 * atan(exp(a * Math.PI / 180)) - Math.PI / 2)

/** Encapsulates all information for translating between a lat/lon coordinate and the screen */
class MapTransform {
    /** screen center, needed for bird's eye calculations */
    var center: OSMPoint = OSMPoint.zero

    // This matrix translates between a "mapPoint" (a 256x256 mercator map of the world) and the screen
    private var _transform = OSMTransform.identity
    var inverseTransform = OSMTransform.identity
        private set

    var transform: OSMTransform
        get() = _transform
        set(newValue) {
            val inverse = newValue.inverse()
            val t = wrapTransform(newValue, inverse)
            if (t != null) {
                _transform = t
                inverseTransform = t.inverse()
            } else {
                _transform = newValue
                inverseTransform = inverse
            }
            onChange.notify()
        }

    // MARK: Observers
    val onChange = NotificationService<Unit>()

    // MARK: Bird's eye view
    val birdsEyeDistance = 1000.0
    var birdsEyeRotation = 0.0
        set(value) {
            field = value
            onChange.notify()
        }

    fun birdsEye(): Pair<Double, Double>? =
        if (birdsEyeRotation != 0.0) Pair(birdsEyeDistance, birdsEyeRotation) else null

    fun toBirdsEye(point: OSMPoint, center: OSMPoint): OSMPoint =
        ToBirdsEye(point, center, birdsEyeDistance, birdsEyeRotation)

    // MARK: Transform screenPoint <--> mapPoint

    fun screenPoint(forMapPoint: OSMPoint, birdsEye: Boolean): OSMPoint {
        var point = forMapPoint.withTransform(transform)
        if (birdsEye && birdsEyeRotation != 0.0) {
            point = ToBirdsEye(point, center, birdsEyeDistance, birdsEyeRotation)
        }
        return point
    }

    fun mapPoint(forScreenPoint: OSMPoint, birdsEye: Boolean): OSMPoint {
        var point = forScreenPoint
        if (birdsEye && birdsEyeRotation != 0.0) {
            point = FromBirdsEye(point, center, birdsEyeDistance, birdsEyeRotation)
        }
        return point.withTransform(inverseTransform)
    }

    // MARK: Transform screenPoint <--> latLon

    fun latLon(forScreenPoint: OSMPoint): LatLon {
        val mapPoint = mapPoint(forScreenPoint, birdsEye = true)
        return latLon(forMapPoint = mapPoint)
    }

    fun screenPoint(forLatLon: LatLon, birdsEye: Boolean): OSMPoint {
        val pt = mapPoint(forLatLon = forLatLon)
        return screenPoint(forMapPoint = pt, birdsEye = birdsEye)
    }

    // MARK: Transform screenRect <--> mapRect

    fun screenRect(fromMapRect: OSMRect): OSMRect = fromMapRect.withTransform(transform)
    fun mapRect(fromScreenRect: OSMRect): OSMRect = fromScreenRect.withTransform(inverseTransform)

    fun boundingScreenRect(forMapRect: OSMRect): OSMRect {
        val corners = forMapRect.corners().map { screenPoint(forMapPoint = it, birdsEye = true) }
        return boundingRectFor(corners)
    }

    fun boundingMapRect(forScreenRect: OSMRect): OSMRect {
        val corners = forScreenRect.corners().map { mapPoint(forScreenPoint = it, birdsEye = true) }
        return boundingRectFor(corners)
    }

    // MARK: Miscellaneous

    fun zoom(): Double = transform.zoom()
    fun scale(): Double = transform.scale()
    fun rotation(): Double = transform.rotation()

    /**
     * When fully zoomed out there can be multiple instances of the earth on-screen.
     * This relocates the point to be on the "best" one for displaying the user location.
     */
    fun wrappedScreenPoint(pt0: OSMPoint, screenBounds: OSMRect): OSMPoint {
        if (zoom() >= 4) return pt0
        var x = pt0.x
        var y = pt0.y
        val rc = screenBounds
        val unitX = transform.unitX()
        val unitY = OSMPoint(-unitX.y, unitX.x)
        val mapSize = 256 * transform.scale()
        if (x >= rc.origin.x + rc.size.width) {
            x -= mapSize * unitX.x
            y -= mapSize * unitX.y
        } else if (x < rc.origin.x) {
            x += mapSize * unitX.x
            y += mapSize * unitX.y
        }
        if (y >= rc.origin.y + rc.size.height) {
            x -= mapSize * unitY.x
            y -= mapSize * unitY.y
        } else if (y < rc.origin.y) {
            x += mapSize * unitY.x
            y += mapSize * unitY.y
        }
        return OSMPoint(x, y)
    }

    fun metersPerPixel(atScreenPoint: OSMPoint): Double {
        val p2 = OSMPoint(atScreenPoint.x + 1.0, atScreenPoint.y)
        val c1 = latLon(forScreenPoint = atScreenPoint)
        val c2 = latLon(forScreenPoint = p2)
        return c1.greatCircleDistance(c2)
    }

    fun meters(from: OSMPoint, to: OSMPoint): Double =
        latLon(forScreenPoint = from).greatCircleDistance(latLon(forScreenPoint = to))

    fun screenPoint(on: OsmBaseObject, forScreenPoint: OSMPoint): OSMPoint {
        val latLon = latLon(forScreenPoint = forScreenPoint)
        val latLon2 = on.latLonOnObject(latLon)
        return screenPoint(forLatLon = latLon2, birdsEye = true)
    }

    companion object {
        /** If we scroll horizontally around the world then wrap, and if vertically keep the map visible. */
        private fun wrapTransform(t: OSMTransform, inverse: OSMTransform): OSMTransform? {
            val mapCenter = OSMPoint.zero.withTransform(inverse)
            var adjustedX = mapCenter.x
            if (mapCenter.x < 0) adjustedX += 256 else if (mapCenter.x > 256) adjustedX -= 256
            var adjustedY = mapCenter.y
            if (mapCenter.y < 0) adjustedY = 0.0 else if (mapCenter.y > 256) adjustedY = 256.0
            if (adjustedX == mapCenter.x && adjustedY == mapCenter.y) return null
            return t.copy(
                tx = -(t.a * adjustedX + t.c * adjustedY),
                ty = -(t.b * adjustedX + t.d * adjustedY),
            )
        }

        private fun FromBirdsEye(point0: OSMPoint, center: OSMPoint, D: Double, r: Double): OSMPoint {
            var x = point0.x - center.x
            var y = point0.y - center.y
            y *= D / (D * cos(r) + y * sin(r))
            x -= x * y * sin(r) / D
            return OSMPoint(x + center.x, y + center.y)
        }

        private fun ToBirdsEye(point0: OSMPoint, center: OSMPoint, D: Double, rotation: Double): OSMPoint {
            var x = point0.x - center.x
            var y = point0.y - center.y
            val z = y * -sin(rotation)
            var scale = D / (D + z)
            if (scale < 0) scale = Double.POSITIVE_INFINITY
            x *= scale
            y *= scale * cos(rotation)
            return OSMPoint(x + center.x, y + center.y)
        }

        /** Convert Web-Mercator projection of 0..256 x 0..256 to longitude/latitude */
        fun latLon(forMapPoint: OSMPoint): LatLon {
            var x = forMapPoint.x / 256
            var y = forMapPoint.y / 256
            x -= floor(x)
            x -= 0.5
            y -= 0.5
            return LatLon(lon = 360 * x, lat = 90 - 360 * atan(exp(y * 2 * Math.PI)) / Math.PI)
        }

        /** Convert longitude/latitude to a Web-Mercator projection of 0..256 x 0..256 */
        fun mapPoint(forLatLon: LatLon): OSMPoint {
            val x = (forLatLon.lon + 180) / 360
            val sinLatitude = sin(forLatLon.lat * Math.PI / 180)
            val y = 0.5 - ln((1 + sinLatitude) / (1 - sinLatitude)) / (4 * Math.PI)
            return OSMPoint(x * 256, y * 256)
        }

        fun mapRect(forLatLonRect: OSMRect): OSMRect {
            val rc = forLatLonRect
            val ll1 = LatLon(lon = rc.origin.x, lat = rc.origin.y + rc.size.height)
            val ll2 = LatLon(lon = rc.origin.x + rc.size.width, lat = rc.origin.y)
            val p1 = mapPoint(ll1)
            val p2 = mapPoint(ll2)
            return OSMRect(p1.x, p1.y, p2.x - p1.x, p2.y - p1.y)
        }

        fun latLon(forMapRect: OSMRect): OSMRect {
            val rc = forMapRect
            val southwest = OSMPoint(latLon(OSMPoint(rc.origin.x, rc.origin.y + rc.size.height)))
            val northeast = OSMPoint(latLon(OSMPoint(rc.origin.x + rc.size.width, rc.origin.y)))
            var w = northeast.x - southwest.x
            var h = northeast.y - southwest.y
            if (w < 0) w += 360
            if (h < 0) h += 180
            return OSMRect(southwest.x, southwest.y, w, h)
        }

        fun boundingRectFor(points: List<OSMPoint>): OSMRect {
            var minX = points[0].x
            var minY = points[0].y
            var maxX = minX
            var maxY = minY
            for (pt in points.drop(1)) {
                minX = min(minX, pt.x)
                maxX = max(maxX, pt.x)
                minY = min(minY, pt.y)
                maxY = max(maxY, pt.y)
            }
            return OSMRect(minX, minY, maxX - minX, maxY - minY)
        }
    }
}
