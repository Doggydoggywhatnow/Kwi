// Port of Shared/Utility/VectorMath.swift
//
// OSMPoint, OSMRect, etc are explicitly 64-bit doubles. They are used both for
// map coordinates and for screen coordinates (Swift's CGPoint/CGRect).

package app.kwi.util

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// MARK: OSMPoint

data class OSMPoint(val x: Double, val y: Double) {
    constructor(loc: LatLon) : this(loc.lon, loc.lat)

    operator fun plus(b: OSMPoint) = OSMPoint(x + b.x, y + b.y)
    operator fun minus(b: OSMPoint) = OSMPoint(x - b.x, y - b.y)
    operator fun times(c: Double) = OSMPoint(x * c, y * c)
    operator fun unaryMinus() = OSMPoint(-x, -y)

    fun withOffset(dx: Double, dy: Double) = OSMPoint(x + dx, y + dy)

    fun withTransform(t: OSMTransform): OSMPoint =
        OSMPoint(x * t.a + y * t.c + t.tx, x * t.b + y * t.d + t.ty)

    fun unitVector(): OSMPoint {
        val d = Mag(this)
        return OSMPoint(x / d, y / d)
    }

    fun distanceToPoint(b: OSMPoint): Double = Mag(this - b)

    fun distanceToLineSegment(line1: OSMPoint, line2: OSMPoint): Double {
        val ab = line2 - line1
        val length2 = MagSquared(ab)
        if (length2 == 0.0) return distanceToPoint(line1)
        val t = Dot(this - line1, ab) / length2
        if (t <= 0.0) return distanceToPoint(line1)
        if (t >= 1.0) return distanceToPoint(line2)
        return distanceToPoint(line1 + ab * t)
    }

    /** note: lineDirection must be unit vector */
    fun distanceFromLine(lineStart: OSMPoint, lineDirection: OSMPoint): Double {
        val dir = lineStart - this
        return Mag(dir - lineDirection * Dot(dir, lineDirection))
    }

    fun nearestPointOnLineSegment(lineA: OSMPoint, lineB: OSMPoint): OSMPoint {
        val ap = this - lineA
        val ab = lineB - lineA
        val ab2 = ab.x * ab.x + ab.y * ab.y
        val t = Dot(ap, ab) / ab2
        if (t <= 0) return lineA
        if (t >= 1.0) return lineB
        return lineA + ab * t
    }

    /** Angle in radians at `this` formed by neighbors a and b, in [0, π]. Null if coincident. */
    fun angle(prev: OSMPoint, next: OSMPoint): Double? {
        val vA = prev - this
        val vB = next - this
        val lenA = Mag(vA)
        val lenB = Mag(vB)
        if (lenA <= 0 || lenB <= 0) return null
        return acos(max(-1.0, min(1.0, Dot(vA, vB) / (lenA * lenB))))
    }

    override fun toString() = "OSMPoint(x:$x,y:$y)"

    companion object {
        val zero = OSMPoint(0.0, 0.0)
    }
}

fun Dot(a: OSMPoint, b: OSMPoint) = a.x * b.x + a.y * b.y
fun MagSquared(a: OSMPoint) = a.x * a.x + a.y * a.y
fun Mag(a: OSMPoint) = hypot(a.x, a.y)
fun Add(a: OSMPoint, b: OSMPoint) = OSMPoint(a.x + b.x, a.y + b.y)
fun Sub(a: OSMPoint, b: OSMPoint) = OSMPoint(a.x - b.x, a.y - b.y)
fun Mult(a: OSMPoint, c: Double) = OSMPoint(a.x * c, a.y * c)
fun CrossMag(a: OSMPoint, b: OSMPoint) = a.x * b.y - a.y * b.x

fun LineSegmentsIntersect(p0: OSMPoint, p1: OSMPoint, p2: OSMPoint, p3: OSMPoint): Boolean {
    val s1 = p1 - p0
    val s2 = p3 - p2
    val s = (-s1.y * (p0.x - p2.x) + s1.x * (p0.y - p2.y)) / (-s2.x * s1.y + s1.x * s2.y)
    val t = (s2.x * (p0.y - p2.y) - s2.y * (p0.x - p2.x)) / (-s2.x * s1.y + s1.x * s2.y)
    return s >= 0 && s <= 1 && t >= 0 && t <= 1
}

/** returned in terms of units of dir1 */
fun DistanceToVector(pos1: OSMPoint, dir1: OSMPoint, pos2: OSMPoint, dir2: OSMPoint): Double =
    CrossMag(pos2 - pos1, dir2) / CrossMag(dir1, dir2)

fun IntersectionOfTwoVectors(pos1: OSMPoint, dir1: OSMPoint, pos2: OSMPoint, dir2: OSMPoint): OSMPoint {
    val a = CrossMag(pos2 - pos1, dir2) / CrossMag(dir1, dir2)
    return pos1 + dir1 * a
}

// MARK: OSMSize

data class OSMSize(val width: Double, val height: Double) {
    override fun toString() = "OSMSize(w:$width,h:$height)"

    companion object {
        val zero = OSMSize(0.0, 0.0)
    }
}

// MARK: OSMRect

data class OSMRect(val origin: OSMPoint, val size: OSMSize) {
    constructor(x: Double, y: Double, width: Double, height: Double) :
        this(OSMPoint(x, y), OSMSize(width, height))

    val minX get() = origin.x
    val minY get() = origin.y
    val maxX get() = origin.x + size.width
    val maxY get() = origin.y + size.height
    val width get() = size.width
    val height get() = size.height
    val midX get() = origin.x + size.width / 2
    val midY get() = origin.y + size.height / 2

    fun center() = OSMPoint(midX, midY)

    fun containsPoint(pt: OSMPoint): Boolean =
        pt.x >= origin.x && pt.x <= origin.x + size.width &&
            pt.y >= origin.y && pt.y <= origin.y + size.height

    fun intersectsRect(b: OSMRect): Boolean {
        if (origin.x >= b.origin.x + b.size.width) return false
        if (origin.y >= b.origin.y + b.size.height) return false
        if (origin.x + size.width < b.origin.x) return false
        if (origin.y + size.height < b.origin.y) return false
        return true
    }

    fun containsRect(b: OSMRect): Boolean =
        origin.x <= b.origin.x && origin.y <= b.origin.y &&
            origin.x + size.width >= b.origin.x + b.size.width &&
            origin.y + size.height >= b.origin.y + b.size.height

    /** True if the two rects share a complete edge, so that their union is also a rect. */
    fun sharesEdge(b: OSMRect): Boolean {
        if (size.width == b.size.width && origin.x == b.origin.x) {
            return origin.y == b.origin.y + b.size.height || origin.y + size.height == b.origin.y
        }
        if (size.height == b.size.height && origin.y == b.origin.y) {
            return origin.x == b.origin.x + b.size.width || origin.x + size.width == b.origin.x
        }
        return false
    }

    fun union(b: OSMRect): OSMRect {
        val minX = min(origin.x, b.origin.x)
        val minY = min(origin.y, b.origin.y)
        val maxX = max(origin.x + size.width, b.origin.x + b.size.width)
        val maxY = max(origin.y + size.height, b.origin.y + b.size.height)
        return OSMRect(minX, minY, maxX - minX, maxY - minY)
    }

    fun withTransform(transform: OSMTransform): OSMRect {
        val p1 = origin.withTransform(transform)
        val p2 = OSMPoint(origin.x + size.width, origin.y + size.height).withTransform(transform)
        return OSMRect(p1.x, p1.y, p2.x - p1.x, p2.y - p1.y)
    }

    fun corners(): List<OSMPoint> = listOf(
        OSMPoint(origin.x, origin.y),
        OSMPoint(origin.x + size.width, origin.y),
        OSMPoint(origin.x + size.width, origin.y + size.height),
        OSMPoint(origin.x, origin.y + size.height),
    )

    fun offsetBy(dx: Double, dy: Double) = OSMRect(OSMPoint(origin.x + dx, origin.y + dy), size)

    fun insetBy(dx: Double, dy: Double) =
        OSMRect(origin.x + dx, origin.y + dy, size.width - 2 * dx, size.height - 2 * dy)

    /** Rect-vs-line-segment intersection (CGRect.intersectsLineSegment in Swift) */
    fun intersectsLineSegment(p1: OSMPoint, p2: OSMPoint): Boolean {
        val rMinX = origin.x
        val rMinY = origin.y
        val rMaxX = origin.x + size.width
        val rMaxY = origin.y + size.height
        var minX = p1.x
        var maxX = p2.x
        if (p1.x > p2.x) {
            minX = p2.x
            maxX = p1.x
        }
        if (maxX > rMaxX) maxX = rMaxX
        if (minX < rMinX) minX = rMinX
        if (minX > maxX) return false

        var minY = p1.y
        var maxY = p2.y
        val dx = p2.x - p1.x
        if (abs(dx) > 0.0000001) {
            val a = (p2.y - p1.y) / dx
            val b = p1.y - a * p1.x
            minY = a * minX + b
            maxY = a * maxX + b
        }
        if (minY > maxY) {
            val tmp = maxY
            maxY = minY
            minY = tmp
        }
        if (maxY > rMaxY) maxY = rMaxY
        if (minY < rMinY) minY = rMinY
        return minY <= maxY
    }

    val boundsString get() = "OSMRect(ul:(${origin.x},${origin.y}),lr:(${origin.x + size.width},${origin.y + size.height})"

    override fun toString() = "OSMRect(x:${origin.x},y:${origin.y},w:${size.width},h:${size.height}"

    companion object {
        val zero = OSMRect(0.0, 0.0, 0.0, 0.0)
    }
}

// MARK: OSMTransform

/**
 *      |  a   b   0  |
 *      |  c   d   0  |
 *      | tx  ty   1  |
 */
data class OSMTransform(
    val a: Double,
    val b: Double,
    val c: Double,
    val d: Double,
    val tx: Double,
    val ty: Double,
) {
    /** Rotation around Z-axis */
    fun rotation(): Double = atan2(b, a)

    /** Scaling factor: 1.0 == identity. We never have skew, and scaleX == scaleY. */
    fun scale(): Double = hypot(a, c)

    fun zoom(): Double = ln(scale()) / ln(2.0)

    fun inverse(): OSMTransform {
        val det = determinant()
        val s = 1.0 / det
        return OSMTransform(
            a = s * d,
            b = s * -b,
            c = s * -c,
            d = s * a,
            tx = s * (c * ty - d * tx),
            ty = s * (b * tx - a * ty),
        )
    }

    /** Returns the unit vector for (1.0,0.0) rotated by the current transform */
    fun unitX(): OSMPoint = OSMPoint(a, b).unitVector()

    fun translation(): OSMPoint = OSMPoint(tx, ty)

    fun scaledBy(scale: Double) = copy(a = a * scale, b = b * scale, c = c * scale, d = d * scale)

    fun translatedBy(dx: Double, dy: Double) =
        copy(tx = tx + a * dx + c * dy, ty = ty + b * dx + d * dy)

    fun scaledBy(scaleX: Double, scaleY: Double) =
        copy(a = a * scaleX, b = b * scaleY, c = c * scaleX, d = d * scaleY)

    fun rotatedBy(angle: Double): OSMTransform {
        val s = sin(angle)
        val c = cos(angle)
        return OSMTransform(c, s, -s, c, 0.0, 0.0).concat(this)
    }

    fun concat(b: OSMTransform): OSMTransform {
        val a = this
        return OSMTransform(
            a = a.a * b.a + a.b * b.c,
            b = a.a * b.b + a.b * b.d,
            c = a.c * b.a + a.d * b.c,
            d = a.c * b.b + a.d * b.d,
            tx = a.tx * b.a + a.ty * b.c + b.tx,
            ty = a.tx * b.b + a.ty * b.d + b.ty,
        )
    }

    fun determinant() = a * d - b * c

    /** Convert to an android.graphics.Matrix compatible float array (row-major 3x3) */
    fun toMatrixValues(): FloatArray = floatArrayOf(
        a.toFloat(), c.toFloat(), tx.toFloat(),
        b.toFloat(), d.toFloat(), ty.toFloat(),
        0f, 0f, 1f,
    )

    companion object {
        val identity = OSMTransform(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)
        fun translation(dx: Double, dy: Double) = OSMTransform(1.0, 0.0, 0.0, 1.0, dx, dy)
    }
}

// MARK: LatLon

data class LatLon(val lon: Double, val lat: Double) {
    constructor(pt: OSMPoint) : this(pt.x, pt.y)

    /** Distance between two lon,lat points in degrees, result in meters */
    fun greatCircleDistance(other: LatLon): Double = GreatCircleDistance(this, other)

    val plist: List<Double> get() = listOf(lon, lat)

    companion object {
        val zero = LatLon(0.0, 0.0)
        fun of(latitude: Double, longitude: Double) = LatLon(lon = longitude, lat = latitude)
        fun fromPlist(plist: List<Double>?): LatLon? =
            if (plist == null || plist.size != 2) null else LatLon(plist[0], plist[1])
    }
}

// MARK: miscellaneous

/** Radius in meters */
const val EarthRadius = 6_378137.0

fun radiansFromDegrees(degrees: Double) = degrees * (Math.PI / 180)

fun MetersPerDegreeAt(latitude: Double): OSMPoint {
    val latitude = latitude * Math.PI / 180
    val lat = 111132.954 - 559.822 * cos(2 * latitude) + 1.175 * cos(4 * latitude)
    val lon = 111132.954 * cos(latitude)
    return OSMPoint(lon, lat)
}

/** convert a distance in meters to degrees */
fun metersToDegrees(meters: Double, latitude: Double): Double {
    val metersPerDegreeAtEquator = 111321.0
    val scalingFactor = cos(latitude * Math.PI / 180.0)
    return meters / (metersPerDegreeAtEquator * scalingFactor)
}

/** Ground resolution of Web Mercator tile imagery at a given zoom level and latitude. */
fun tileMetersPerPixel(zoom: Int, latitude: Double): Double {
    val earthCircumference = 2 * Math.PI * EarthRadius
    return earthCircumference * cos(latitude * Math.PI / 180) / (256.0 * 2.0.pow(zoom.toDouble()))
}

/** Approximate Earth surface area visible (m²) on a 430×932 pt display at a given zoom level. */
fun visibleEarthAreaAt(zoom: Double): Double {
    val earthSurfaceAreaM2 = 5.1e14
    val displayWidth = 430.0
    val displayHeight = 932.0
    val worldPixels = 256.0 * 2.0.pow(zoom)
    val fractionVisible = (displayWidth * displayHeight) / (worldPixels * worldPixels)
    return earthSurfaceAreaM2 * fractionVisible
}

/** Distance between two lon,lat points in degrees, result in meters (haversine) */
fun GreatCircleDistance(p1: LatLon, p2: LatLon): Double {
    val dlon = (p2.lon - p1.lon) * Math.PI / 180
    val dlat = (p2.lat - p1.lat) * Math.PI / 180
    val a = sin(dlat / 2).pow(2) + cos(p1.lat * Math.PI / 180) * cos(p2.lat * Math.PI / 180) * sin(dlon / 2).pow(2)
    val c = 2 * atan2(sqrt(a), sqrt(1 - a))
    return EarthRadius * c
}

/** area of a closed polygon (first and last points repeat), and boolean if it's clockwise */
fun AreaOfPolygonClockwise(points: List<OSMPoint>): Pair<Double, Boolean>? {
    if (points.size < 4) return null
    if (points[0] != points.last()) return null
    var area = 0.0
    var previous = points[0]
    for (point in points.drop(1)) {
        area += (previous.x + point.x) * (previous.y - point.y)
        previous = point
    }
    area *= 0.5
    return if (area < 0) Pair(-area, true) else Pair(area, false)
}

fun IsClockwisePolygon(points: List<OSMPoint>): Boolean? = AreaOfPolygonClockwise(points)?.second

/** Input is a list of points in degrees, with the first and last points being equal */
fun AreaInSquareMeters(points: List<LatLon>): Double? {
    if (points.size <= 3 || points[0] != points.last()) return null
    val radians = points.map { LatLon(it.lon * (Math.PI / 180), it.lat * (Math.PI / 180)) }
    var area = 0.0
    var p1 = radians[0]
    for (p2 in radians.drop(1)) {
        area += (p2.lon - p1.lon) * (2 + sin(p1.lat) + sin(p2.lat))
        p1 = p2
    }
    area = area * EarthRadius * EarthRadius / 2
    return abs(area)
}
