// Port of Shared/CustomViews/DrawingLayer.swift and GpxLayer.swift:
// draws GeoJSON line/area geometries (GPX tracks, data overlays) on the map.

package app.kwi.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import app.kwi.util.GeoJSONGeometry
import app.kwi.util.OSMPoint

class OverlayData(val geom: GeoJSONGeometry, val color: Int, val properties: Map<String, Any?>? = null)

@SuppressLint("ViewConstructor")
open class DrawingLayer(context: Context, val viewPort: MapViewPort) : View(context) {
    var geojsonData: () -> List<OverlayData> = { emptyList() }
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
        strokeCap = Paint.Cap.SQUARE
        strokeJoin = Paint.Join.MITER
    }

    init {
        viewPort.mapTransform.onChange.subscribe(this) { if (visibility == VISIBLE) invalidate() }
        setWillNotDraw(false)
    }

    fun setNeedsLayout() = postInvalidate()

    override fun onDraw(canvas: Canvas) {
        val list = geojsonData().filter { !it.geom.geometryPoints.isPoint() }
        if (list.isEmpty()) return
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(density, density)
        val transform = viewPort.mapTransform
        val bounds = viewPort.screenBounds.insetBy(-200.0, -200.0)
        for (item in list) {
            val latLonPath = item.geom.latLonBezierPath ?: continue
            val path = Path()
            for ((i, sp) in latLonPath.subpaths.withIndex()) {
                var prev: OSMPoint? = null
                var penDown = false
                for (ll in sp) {
                    val pt = transform.screenPoint(forLatLon = app.kwi.util.LatLon(lon = ll.x, lat = ll.y), birdsEye = true)
                    // skip points that are within half a point of the previous one
                    if (prev != null && kotlin.math.abs(pt.x - prev.x) < 0.5 && kotlin.math.abs(pt.y - prev.y) < 0.5) continue
                    val visible = bounds.containsPoint(pt) || (prev != null && bounds.containsPoint(prev))
                    if (!penDown) {
                        path.moveTo(pt.x.toFloat(), pt.y.toFloat())
                        penDown = true
                    } else if (visible) {
                        path.lineTo(pt.x.toFloat(), pt.y.toFloat())
                    } else {
                        path.moveTo(pt.x.toFloat(), pt.y.toFloat())
                    }
                    prev = pt
                }
                if (latLonPath.closed.getOrNull(i) == true) path.close()
            }
            paint.color = item.color
            canvas.drawPath(path, paint)
        }
        canvas.restore()
    }
}
