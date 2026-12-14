// Port of GoMap's Shared/Tiles/MapLibreVectorTilesView.swift (Copyright (c) 2012 Bryce Cogswell, ISC License).
// Renders vector basemaps (Americana, OpenHistoricalMap) with MapLibre, following the app's viewport.

package app.kwi.tiles

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import app.kwi.map.MapViewPort
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.storage.FileSource
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import java.io.File

@SuppressLint("ViewConstructor")
class MapLibreVectorTilesView private constructor(
    context: Context,
    val viewPort: MapViewPort,
    val tileServer: TileServer,
    options: MapLibreMapOptions,
) : MapView(context, options) {
    private var map: MapLibreMap? = null

    init {
        onCreate(null)
        getMapAsync { m ->
            map = m
            m.uiSettings.setAllGesturesEnabled(false)
            m.setStyle(tileServer.url) { style ->
                // show labels in the user's preferred language
                val names = preferredLanguageCodes().map { Expression.get(it) }.toTypedArray()
                val text = Expression.coalesce(*names)
                for (layer in style.layers) {
                    (layer as? SymbolLayer)?.setProperties(PropertyFactory.textField(text))
                }
            }
            updateUsingCurrentMapTransform()
        }
        viewPort.mapTransform.onChange.subscribe(this) { updateUsingCurrentMapTransform() }
    }

    // gestures are handled by the map layers view, which drives the viewport
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent?): Boolean = false
    override fun dispatchTouchEvent(event: MotionEvent?): Boolean = false

    fun updateUsingCurrentMapTransform() {
        val m = map ?: return
        val center = viewPort.screenCenterLatLon()
        val zoom = viewPort.mapTransform.zoom() - 1.0
        val dir = Math.IEEEremainder(360.0 + viewPort.mapTransform.rotation() * 180 / Math.PI, 360.0)
        if (!center.lat.isFinite() || !center.lon.isFinite() || !zoom.isFinite()) return
        val position = CameraPosition.Builder()
            .target(LatLng(center.lat.coerceIn(-85.0, 85.0), center.lon))
            .zoom(zoom)
            .bearing(360 - dir)
            .tilt(0.0)
            .build()
        m.moveCamera(CameraUpdateFactory.newCameraPosition(position))
    }

    private fun preferredLanguageCodes(): List<String> {
        val keys = ArrayList<String>()
        fun addKey(key: String) {
            if (!keys.contains(key)) keys.add(key)
        }
        val locales = android.os.LocaleList.getDefault()
        for (i in 0 until locales.size()) {
            val parts = locales[i].toLanguageTag().split("-")
            for (n in parts.size downTo 1) {
                addKey("name:" + parts.take(n).joinToString("-"))
                if (n == 2 && parts.size >= 3) addKey("name:${parts[0]}-${parts.last()}")
            }
        }
        addKey("name")
        addKey("name:en")
        return keys
    }

    /** Lifecycle forwarding: MapLibre renders only between start and stop */
    fun lifecycleStart() {
        onStart()
        onResume()
    }

    fun lifecycleStop() {
        onPause()
        onStop()
    }

    fun destroy() {
        viewPort.mapTransform.onChange.unsubscribe(this)
        lifecycleStop()
        onDestroy()
    }

    // MARK: TilesProvider equivalents

    fun purgeTileCache() {
        OfflineManager.getInstance(context).resetDatabase(object : OfflineManager.FileSourceCallback {
            override fun onSuccess() {}
            override fun onError(message: String) {}
        })
    }

    fun getDiskCacheSize(): Pair<Long, Int> {
        val file = File(FileSource.getResourcesCachePath(context), "mbgl-offline.db")
        return if (file.exists()) Pair(file.length(), 1) else Pair(0L, 0)
    }

    companion object {
        fun create(context: Context, viewPort: MapViewPort, tileServer: TileServer): MapLibreVectorTilesView {
            MapLibre.getInstance(context.applicationContext)
            val options = MapLibreMapOptions.createFromAttributes(context)
                .textureMode(true)
                .compassEnabled(false)
                .logoEnabled(false)
                .attributionEnabled(false)
                .pixelRatio(context.resources.displayMetrics.density)
            return MapLibreVectorTilesView(context, viewPort, tileServer, options)
        }
    }
}
