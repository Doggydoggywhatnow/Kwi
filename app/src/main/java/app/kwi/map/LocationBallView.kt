// Port of Shared/CustomViews/LocationBallView.swift

package app.kwi.map

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.location.Location
import android.view.View
import app.kwi.util.LatLon
import kotlin.math.PI

@SuppressLint("ViewConstructor")
class LocationBallView(context: Context, private val viewPort: MapViewPort) : View(context) {
    private val density = resources.displayMetrics.density
    private val circleColor = Color.rgb(79, 138, 247)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    var location: LatLon = LatLon.zero
        private set
    var showHeading = false
        set(v) { field = v; invalidate() }

    /** radians */
    var heading = 0.0
        set(v) { field = v; invalidate() }
    var headingAccuracy = 0.0
        set(v) { field = v; invalidate() }
    var radiusInPixels = 25.0

    private val startTime = System.currentTimeMillis()

    init {
        viewPort.mapTransform.onChange.subscribe(this) { invalidate() }
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun updateLocation(latLon: LatLon) {
        location = latLon
        invalidate()
    }

    fun updateGpsLocation(loc: Location) {
        if (!loc.hasAccuracy() || loc.accuracy < 0 || loc.accuracy >= 1000) return
        updateLocation(LatLon(lon = loc.longitude, lat = loc.latitude))
        var pixels = loc.accuracy / viewPort.metersPerPixel()
        if (pixels == 0.0) pixels = 100.0
        radiusInPixels = pixels
    }

    override fun onDraw(canvas: Canvas) {
        if (visibility != VISIBLE) return
        val pt0 = viewPort.mapTransform.screenPoint(location, birdsEye = true)
        val pt = viewPort.mapTransform.wrappedScreenPoint(pt0, viewPort.screenBounds)
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(density, density)
        canvas.translate(pt.x.toFloat(), pt.y.toFloat())

        // expanding accuracy ring, 2 second period
        val t = ((System.currentTimeMillis() - startTime) % 2000) / 2000f
        val r = 5f + (radiusInPixels.toFloat() - 5f) * t
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f
        paint.color = circleColor
        paint.shader = null
        canvas.drawCircle(0f, 0f, r, paint)

        // heading cone
        if (showHeading && headingAccuracy > 0) {
            val screenAngle = viewPort.mapTransform.rotation()
            val h = screenAngle + heading - PI / 2
            val radius = 40f
            val path = Path()
            path.moveTo(0f, 0f)
            path.arcTo(RectF(-radius, -radius, radius, radius), ((h - headingAccuracy) * 180 / PI).toFloat(), (2 * headingAccuracy * 180 / PI).toFloat())
            path.close()
            paint.style = Paint.Style.FILL
            paint.shader = RadialGradient(
                0f, 0f, radius * 1.41f,
                intArrayOf(circleColor, circleColor, (circleColor and 0xffffff) or 0xb3000000.toInt(), (circleColor and 0xffffff) or 0x66000000, (circleColor and 0xffffff) or 0x33000000),
                null, Shader.TileMode.CLAMP,
            )
            canvas.drawPath(path, paint)
            paint.shader = null
        }

        // location circle with shadow
        paint.style = Paint.Style.FILL
        paint.color = circleColor
        paint.setShadowLayer(3f, 3f, 3f, Color.argb(153, 0, 0, 0))
        canvas.drawCircle(0f, 0f, 8f, paint)
        paint.clearShadowLayer()
        paint.style = Paint.Style.STROKE
        paint.color = Color.WHITE
        paint.strokeWidth = 2f
        canvas.drawCircle(0f, 0f, 8f, paint)
        canvas.restore()
        postInvalidateOnAnimation()
    }
}
