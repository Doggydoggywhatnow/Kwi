// Port of App/MapViewPort.swift
//
// Screen coordinates are in density-independent points with (0,0) at the center of the
// map view, matching Go Map!! (MapLayersView sets bounds.origin to -size/2).

package app.kwi.map

import app.kwi.util.LatLon
import app.kwi.util.MetersPerDegreeAt
import app.kwi.util.OSMPoint
import app.kwi.util.OSMRect
import app.kwi.util.OSMSize
import app.kwi.util.OSMTransform
import app.kwi.util.UserPrefs
import app.kwi.util.metersToDegrees
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

enum class ViewPortRotationStyle { none, smallShift, largeShift }

class MapViewPort {
    val mapTransform = MapTransform()

    /** Size of the map view in points */
    var screenSize: OSMSize = OSMSize(1.0, 1.0)

    /** Bounds of the map view in points, centered on (0,0) */
    val screenBounds: OSMRect get() = OSMRect(-screenSize.width / 2, -screenSize.height / 2, screenSize.width, screenSize.height)

    fun screenCenterPoint(): OSMPoint = OSMPoint.zero

    fun metersPerPixel(): Double = mapTransform.metersPerPixel(screenCenterPoint())

    fun pixelsPerDegree(): OSMSize {
        val metersPerPixel = metersPerPixel()
        val metersPerDegree = MetersPerDegreeAt(screenCenterLatLon().lat)
        return OSMSize(metersPerDegree.x / metersPerPixel, metersPerDegree.y / metersPerPixel)
    }

    fun boundingMapRectForScreen(): OSMRect = mapTransform.boundingMapRect(screenBounds)

    fun boundingLatLonForScreen(): OSMRect = MapTransform.latLon(forMapRect = boundingMapRectForScreen())

    fun screenCenterLatLon(): LatLon = mapTransform.latLon(forScreenPoint = screenCenterPoint())

    fun isLocationSpecified() = mapTransform.transform != OSMTransform.identity

    fun adjustOrigin(delta: OSMPoint) {
        if (delta.x == 0.0 && delta.y == 0.0) return
        mapTransform.transform = mapTransform.transform.concat(OSMTransform.translation(delta.x, delta.y))
    }

    fun adjustZoom(ratio0: Double, zoomCenter: OSMPoint) {
        if (!ratio0.isFinite() || ratio0 <= 0 || ratio0 == 1.0) return
        val maxZoomIn = (1L shl 30).toDouble()
        val scale = mapTransform.scale()
        var ratio = ratio0
        if (ratio * scale < 1.0) ratio = 1.0 / scale
        if (ratio * scale > maxZoomIn) ratio = maxZoomIn / scale
        val offset = mapTransform.mapPoint(forScreenPoint = zoomCenter, birdsEye = false)
        mapTransform.transform = mapTransform.transform
            .translatedBy(offset.x, offset.y)
            .scaledBy(ratio)
            .translatedBy(-offset.x, -offset.y)
    }

    private fun animateWithEasing(id: DisplayLink.AnimationId, duration: Double, update: (Double) -> Unit) {
        val startTime = DisplayLink.now()
        DisplayLink.shared.add(id) {
            var elapsed = DisplayLink.now() - startTime
            if (elapsed > duration) elapsed = duration
            val t = elapsed / duration
            val progress = if (t < 0.5) 2 * t * t else -1 + (4 - 2 * t) * t
            update(progress)
            if (elapsed >= duration) DisplayLink.shared.remove(id)
        }
    }

    fun animateOrigin(delta: OSMPoint) {
        var prevProgress = 0.0
        animateWithEasing(DisplayLink.AnimationId.panSmoothing, 0.25) { progress ->
            val step = progress - prevProgress
            adjustOrigin(OSMPoint(delta.x * step, delta.y * step))
            prevProgress = progress
        }
    }

    fun animateZoom(ratio: Double, zoomCenter: OSMPoint) {
        var prevRatio = 1.0
        animateWithEasing(DisplayLink.AnimationId.zoomSmoothing, 0.4) { progress ->
            val currentRatio = 1.0 + (ratio - 1.0) * progress
            adjustZoom(currentRatio / prevRatio, zoomCenter)
            prevRatio = currentRatio
        }
    }

    private fun rotate(angle: Double, center: OSMPoint) {
        if (angle == 0.0) return
        val offset = mapTransform.mapPoint(forScreenPoint = center, birdsEye = false)
        mapTransform.transform = mapTransform.transform
            .translatedBy(offset.x, offset.y)
            .rotatedBy(angle)
            .translatedBy(-offset.x, -offset.y)
    }

    fun rotate(deltaHeading0: Double, center: OSMPoint, animation: ViewPortRotationStyle) {
        var deltaHeading = deltaHeading0
        while (deltaHeading < -PI) deltaHeading += 2 * PI
        while (deltaHeading > PI) deltaHeading -= 2 * PI
        if (abs(deltaHeading) < 0.00001) return
        when (animation) {
            ViewPortRotationStyle.none -> rotate(deltaHeading, center)
            ViewPortRotationStyle.smallShift -> {
                var currentDelta = 0.0
                DisplayLink.shared.add(DisplayLink.AnimationId.rotateScreenSmoothing) {
                    var delta = deltaHeading - currentDelta
                    if (abs(delta) < 0.001) {
                        DisplayLink.shared.remove(DisplayLink.AnimationId.rotateScreenSmoothing)
                    } else {
                        delta *= 0.15
                    }
                    currentDelta += delta
                    rotate(delta, center)
                }
            }
            ViewPortRotationStyle.largeShift -> {
                var prevHeading = 0.0
                animateWithEasing(DisplayLink.AnimationId.rotateScreenSmoothing, 0.4) { progress ->
                    val currentHeading = deltaHeading * progress
                    rotate(currentHeading - prevHeading, center)
                    prevHeading = currentHeading
                }
            }
        }
    }

    fun rotateBirdsEye(angle0: Double) {
        var angle = angle0
        var t = mapTransform.transform
        val maxRotation = 65 * (PI / 180)
        val currentRotation = mapTransform.birdsEyeRotation
        if (currentRotation + angle > maxRotation) angle = maxRotation - currentRotation
        if (currentRotation + angle < 0) angle = -currentRotation
        val offset = mapTransform.mapPoint(forScreenPoint = screenCenterPoint(), birdsEye = false)
        t = t.translatedBy(offset.x, offset.y)
        mapTransform.birdsEyeRotation += angle
        t = t.translatedBy(-offset.x, -offset.y)
        mapTransform.transform = t
    }

    fun rotateToHeading(heading: Double) {
        val screenAngle = mapTransform.rotation()
        rotate(-(screenAngle + heading), screenCenterPoint(), ViewPortRotationStyle.largeShift)
    }

    fun saveToUserDefaults() {
        val latLon = screenCenterLatLon()
        UserPrefs.shared.view_scale.value = mapTransform.scale()
        UserPrefs.shared.view_latitude.value = latLon.lat
        UserPrefs.shared.view_longitude.value = latLon.lon
    }

    /** Returns false if no location was saved */
    fun loadFromUserDefaults(): Boolean {
        val lat = UserPrefs.shared.view_latitude.value ?: return false
        val lon = UserPrefs.shared.view_longitude.value ?: return false
        val scale = UserPrefs.shared.view_scale.value ?: return false
        setTransformFor(LatLon(lon = lon, lat = lat), scale, 0.0)
        return true
    }

    fun setTransformFor(latLon: LatLon, newScale: Double? = null, rotation: Double? = null) {
        val old = mapTransform.transform
        val currentScale = mapTransform.scale()
        val scale = newScale ?: currentScale
        val a: Double
        val b: Double
        val c: Double
        val d: Double
        if (rotation != null) {
            val angle = -rotation
            a = cos(angle) * scale
            b = sin(angle) * scale
            c = -sin(angle) * scale
            d = cos(angle) * scale
        } else {
            val factor = scale / currentScale
            a = old.a * factor
            b = old.b * factor
            c = old.c * factor
            d = old.d * factor
        }
        val pt = MapTransform.mapPoint(forLatLon = latLon)
        mapTransform.transform = OSMTransform(a, b, c, d, -(pt.x * a + pt.y * c), -(pt.x * b + pt.y * d))
    }

    /** center without changing zoom or rotation, such as when pressing the Center button */
    fun centerOn2(latLon: LatLon, zoom: Double?, rotation: Double?) {
        setTransformFor(latLon, zoom?.let { 2.0.pow(it) }, rotation)
    }

    /** Centers on a location specified by the user where zoom and orientation are expected to change. */
    fun centerOn2(latLon: LatLon, metersWide: Double?, orientNorth: Boolean) {
        val degrees = metersToDegrees(metersWide ?: 20.0, latLon.lat)
        val scale = 360 / (degrees / 2)
        setTransformFor(latLon, scale, if (orientNorth) 0.0 else null)
    }
}
