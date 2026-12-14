// Port of Shared/MapMarkers/MapMarkersView.swift and Shared/CustomViews/MapPinButton.swift.
// Markers are drawn on a canvas rather than as individual buttons.

package app.kwi.markers

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import app.kwi.map.MapViewPort
import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmMapData
import app.kwi.osm.OsmWay
import app.kwi.quests.QuestProtocol
import app.kwi.ui.Icons
import app.kwi.util.LatLon
import app.kwi.util.MetersPerDegreeAt
import app.kwi.util.OSMPoint
import kotlin.math.asin
import kotlin.math.hypot

@SuppressLint("ViewConstructor")
class MapMarkersView(context: Context, val viewPort: MapViewPort) : View(context) {
    val database = MapMarkerDatabase()
    private val density = resources.displayMetrics.density

    /** Called when the user taps a marker */
    var onMarkerPress: ((MapMarker) -> Unit)? = null

    private class Placed(val marker: MapMarker, val pos: OSMPoint)

    private var placed: List<Placed> = emptyList()
    private val subscribed = java.util.WeakHashMap<OsmBaseObject, Boolean>()
    private var selectedObject: OsmBaseObject? = null

    init {
        viewPort.mapTransform.onChange.subscribe(this) { updateMapMarkerButtonPositions() }
    }

    fun reset() {
        database.removeAll()
        updateMapMarkerButtonPositions()
    }

    fun removeMarkers(predicate: (MapMarker) -> Boolean) = database.removeMarkers(predicate)

    fun didSelectObject(o: OsmBaseObject?) {
        selectedObject = o
        invalidate()
    }

    fun updateMapMarkerButtonPositions() {
        val maxMarkers = 50
        val list = ArrayList<Placed>()
        val bounds = viewPort.screenBounds
        val transform = viewPort.mapTransform
        for (marker in database.allMapMarkers) {
            if (list.size > maxMarkers) break
            val o = marker.obj
            if (o != null && !subscribed.containsKey(o)) {
                subscribed[o] = true
                o.notificationService.subscribe(this) { changed ->
                    database.refreshMarkersFor(changed)
                    updateMapMarkerButtonPositions()
                }
            }
            if (o is OsmWay) {
                val current = transform.screenPoint(forLatLon = marker.latLon, birdsEye = true)
                if (!bounds.containsPoint(current)) {
                    val centerLatLon = transform.latLon(forScreenPoint = OSMPoint(bounds.midX, bounds.midY))
                    marker.latLon = o.latLonOnObject(centerLatLon)
                }
            }
            val offsetX = if (marker is FixmeMarker) 1.0 / MetersPerDegreeAt(marker.latLon.lat).x else 0.0
            val latLon = LatLon(lon = marker.latLon.lon + offsetX, lat = marker.latLon.lat)
            val pos = transform.screenPoint(forLatLon = latLon, birdsEye = true)
            if (bounds.containsPoint(pos)) list.add(Placed(marker, pos))
        }
        placed = list
        invalidate()
    }

    fun updateRegion(delaySeconds: Double, mapData: OsmMapData, including: Int) {
        database.updateRegion(delaySeconds, { viewPort.boundingLatLonForScreen() }, mapData, including) {
            updateMapMarkerButtonPositions()
        }
    }

    suspend fun upload(note: OsmNoteMarker, action: app.kwi.osm.OsmNote.UploadAction, comment: String): OsmNoteMarker {
        val updated = note.note.upload(action, comment)
        val newMarker = OsmNoteMarker(updated)
        database.addOrUpdate(newMarker)
        return newMarker
    }

    // MARK: Drawing

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val pinRadius = 18.0f
    private val pinHeight = 15.0f + 18.0f

    private fun pinPath(): Path {
        // a circle above the arrow point at (0,0), joined to it by lines tangent to the circle
        val r = pinRadius
        val h = pinHeight
        val a = asin((r / h).toDouble())
        val tx = (r * kotlin.math.cos(a)).toFloat()
        val ty = (-h + r * kotlin.math.sin(a)).toFloat()
        val circle = Path().apply { addCircle(0f, -h, r, Path.Direction.CW) }
        val tri = Path().apply {
            moveTo(0f, 0f)
            lineTo(-tx, ty)
            lineTo(tx, ty)
            close()
        }
        return Path().apply { op(circle, tri, Path.Op.UNION) }
    }

    private val pin by lazy { pinPath() }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(density, density)
        for (p in placed) {
            val m = p.marker
            val x = p.pos.x.toFloat()
            val y = p.pos.y.toFloat()
            val highlighted = selectedObject != null && m.obj === selectedObject
            if (m.isPin) {
                canvas.save()
                canvas.translate(x, y)
                fill.color = Color.BLUE
                canvas.drawPath(pin, fill)
                stroke.color = if (highlighted) Color.GREEN else Color.BLUE
                stroke.strokeWidth = 2f
                canvas.drawPath(pin, stroke)
                val cy = -pinHeight
                val r = pinRadius - 1
                val label = m.buttonLabel
                if (QuestProtocol.isImage(label)) {
                    Icons.questIcon(label, ((2 * r) * density).toInt())?.let { bmp ->
                        canvas.drawBitmap(bmp, null, RectF(-r, cy - r, r, cy + r), null)
                    }
                } else {
                    fill.color = Color.rgb(0xFD, 0xFF, 0xDE)
                    canvas.drawCircle(0f, cy, r, fill)
                    text.color = Color.BLACK
                    text.textSize = 20f
                    canvas.drawText(label, 0f, cy - (text.descent() + text.ascent()) / 2, text)
                }
                canvas.restore()
            } else {
                val rect = RectF(x - 10, y - 10, x + 10, y + 10)
                fill.color = m.buttonColor
                if (highlighted) fill.alpha = 160
                canvas.drawRoundRect(rect, 5f, 5f, fill)
                stroke.color = Color.WHITE
                stroke.strokeWidth = 1f
                canvas.drawRoundRect(rect, 5f, 5f, stroke)
                text.color = Color.WHITE
                text.textSize = 17f
                canvas.drawText(m.buttonLabel, x, y - (text.descent() + text.ascent()) / 2, text)
            }
        }
        canvas.restore()
    }

    // MARK: Touches

    /** The marker at a screen point, if any */
    fun markerAt(pt: OSMPoint): MapMarker? {
        for (p in placed.asReversed()) {
            val m = p.marker
            if (m.isPin) {
                val cx = p.pos.x
                val cy = p.pos.y - pinHeight
                if (hypot(pt.x - cx, pt.y - cy) <= pinRadius + 4) return m
            } else if (kotlin.math.abs(pt.x - p.pos.x) <= 14 && kotlin.math.abs(pt.y - p.pos.y) <= 14) {
                return m
            }
        }
        return null
    }

    private fun toPoint(ev: MotionEvent) = OSMPoint((ev.x - width / 2f) / density.toDouble(), (ev.y - height / 2f) / density.toDouble())

    private var downMarker: MapMarker? = null
    private var downX = 0f
    private var downY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downMarker = markerAt(toPoint(ev)) ?: return false
                downX = ev.x
                downY = ev.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                val m = downMarker
                downMarker = null
                if (m != null && hypot(ev.x - downX, ev.y - downY) < 10 * density) onMarkerPress?.invoke(m)
                return true
            }
            MotionEvent.ACTION_CANCEL -> downMarker = null
        }
        return downMarker != null
    }
}
