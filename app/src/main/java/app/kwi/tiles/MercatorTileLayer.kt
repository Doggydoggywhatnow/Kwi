// Port of Shared/Tiles/MercatorTileLayer.swift
//
// Draws raster tiles for a TileServer. Instead of maintaining a CALayer per tile, each
// draw pass computes the visible tiles, draws those that are cached (falling back to
// lower-zoom parent tiles while higher resolution tiles download) and requests the rest.

package app.kwi.tiles

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import app.kwi.map.MapViewPort
import app.kwi.osm.MapViewProgress
import app.kwi.util.HttpRequest
import app.kwi.util.Http
import app.kwi.util.OSMPoint
import app.kwi.util.PersistentWebCache
import app.kwi.util.UrlSessionError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

@SuppressLint("ViewConstructor")
class MercatorTileLayer(context: Context, val viewPort: MapViewPort, val progress: MapViewProgress) : View(context) {

    private var webCache: PersistentWebCache<Bitmap>? = null
    var supportDarkMode = false
    var darkMode = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    /** Called when a tile fails to load at the minimum zoom (MessageDisplay.presentError) */
    var onError: ((TileServer, Throwable) -> Unit)? = null

    private val failed = HashSet<String>()
    private val pendingKeys = HashSet<String>()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val darkPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        val cm = ColorMatrix()
        // brightness -0.2 (CIColorControls)
        cm.set(
            floatArrayOf(
                1f, 0f, 0f, 0f, -0.2f * 255,
                0f, 1f, 0f, 0f, -0.2f * 255,
                0f, 0f, 1f, 0f, -0.2f * 255,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        colorFilter = ColorMatrixColorFilter(cm)
    }
    private val density get() = resources.displayMetrics.density

    var tileServer: TileServer = TileServer.none
        set(value) {
            if (field === value) return
            field = value
            failed.clear()
            pendingKeys.clear()
            webCache = PersistentWebCache(value.identifier, 30 * 1024 * 1024, value.daysToCache()) { it.byteCount }
            invalidate()
        }

    /** Imagery offset in meters (x = east, y = north) */
    var imageryOffsetMeters = OSMPoint.zero
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    init {
        viewPort.mapTransform.onChange.subscribe(this) {
            if (visibility == VISIBLE) invalidate()
        }
        setWillNotDraw(false)
    }

    fun zoomLevel(): Int {
        val z = viewPort.mapTransform.zoom()
        if (!z.isFinite()) return 0
        return if (tileServer.roundZoomUp) ceil(z).toInt() else floor(z).toInt()
    }

    /** Fetch Bing-style imagery metadata for the screen center */
    suspend fun metadata(): ByteArray {
        val metadataUrl = tileServer.metadataUrl ?: throw UrlSessionError(404, "No metadata")
        val center = viewPort.screenCenterLatLon()
        val z = min(zoomLevel(), 21)
        val url = String.format(java.util.Locale.US, metadataUrl, center.lat, center.lon, z)
        return withContext(Dispatchers.IO) { Http.dataBlocking(HttpRequest(url).setUserAgent()) }
    }

    fun updateDarkMode() {
        webCache?.resetMemoryCache()
        invalidate()
    }

    fun purgeTileCache() {
        webCache?.removeAllObjects()
        failed.clear()
        invalidate()
    }

    fun currentTiles(): List<String> = webCache?.allKeys() ?: emptyList()
    fun maxZoom(): Int = tileServer.maxZoom
    fun getDiskCacheSize(): Pair<Long, Int> = webCache?.getDiskCacheSize() ?: Pair(0L, 0)

    private fun modulus(a: Int, n: Int): Int {
        var m = a % n
        if (m < 0) m += n
        return m
    }

    private fun objectForData(data: ByteArray): Bitmap? {
        if (data.isEmpty() || tileServer.isPlaceholderImage(data)) return null
        return BitmapFactory.decodeByteArray(data, 0, data.size)
    }

    /** Returns cached bitmap, or null and starts a download. */
    private fun tileBitmap(z: Int, x: Int, y: Int, request: Boolean): Bitmap? {
        val cache = webCache ?: return null
        val tileModX = modulus(x, 1 shl z)
        val cacheKey = TileToQuadKey(tileModX, y, z)
        if (!request) return cache.peek(cacheKey)
        if (failed.contains(cacheKey)) return null
        cache.peek(cacheKey)?.let { return it }
        if (pendingKeys.contains(cacheKey)) return null
        pendingKeys.add(cacheKey)
        val server = tileServer
        val retina = density > 1
        var completed = false
        val bmp = cache.obj(
            cacheKey,
            { server.url(z, tileModX, y, retina) },
            { data -> objectForData(data) },
        ) { result ->
            completed = true
            pendingKeys.remove(cacheKey)
            progress.progressDecrement()
            if (server !== tileServer) return@obj
            if (result.isFailure) {
                failed.add(cacheKey)
                val err = result.exceptionOrNull()
                if (z <= max(zoomLevel() - 6, 1) && err != null && server != TileServer.mapboxLocator) {
                    onError?.invoke(server, err)
                }
            }
            invalidate()
        }
        if (bmp == null && !completed) progress.progressIncrement(1)
        if (bmp != null) pendingKeys.remove(cacheKey)
        return bmp
    }

    override fun onDraw(canvas: Canvas) {
        if (tileServer === TileServer.none || tileServer.url.isEmpty()) return
        val rect = viewPort.boundingMapRectForScreen()
        var zoomLevel = zoomLevel()
        if (zoomLevel < 1) zoomLevel = 1 else if (zoomLevel > tileServer.maxZoom) zoomLevel = tileServer.maxZoom

        val zoom = (1 shl zoomLevel) / 256.0
        fun tileValue(v: Double): Int? = if (v.isFinite() && v >= -5_000000.0 && v <= 5_000000.0) v.toInt() else null
        val tileNorth = tileValue(floor(rect.origin.y * zoom)) ?: return
        val tileWest = tileValue(floor(rect.origin.x * zoom)) ?: return
        val tileSouth = tileValue(ceil((rect.origin.y + rect.size.height) * zoom)) ?: return
        val tileEast = tileValue(ceil((rect.origin.x + rect.size.width) * zoom)) ?: return
        if ((tileEast - tileWest).toLong() * (tileSouth - tileNorth) >= 4000) return

        canvas.save()
        // screen points (centered) -> pixels
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(density, density)
        // bird's eye perspective
        viewPort.mapTransform.birdsEye()?.let { (distance, rotation) ->
            val camera = Camera()
            camera.setLocation(0f, 0f, (-distance / 72).toFloat())
            camera.rotateX((-rotation * 180 / Math.PI).toFloat())
            val m = Matrix()
            camera.getMatrix(m)
            canvas.concat(m)
        }
        // imagery offset
        val metersPerPixel = viewPort.metersPerPixel()
        canvas.translate((imageryOffsetMeters.x / metersPerPixel).toFloat(), (-imageryOffsetMeters.y / metersPerPixel).toFloat())

        val t = viewPort.mapTransform.transform
        val mapMatrix = Matrix().apply { setValues(t.toMatrixValues()) }
        canvas.concat(mapMatrix)

        val minZoom = max(zoomLevel - 6, 1)
        val drawPaint = if (supportDarkMode && darkMode) darkPaint else paint
        val src = Rect()
        val dst = RectF()
        for (tileX in tileWest until tileEast) {
            for (tileY in tileNorth until tileSouth) {
                if (tileY < 0 || tileY >= (1 shl zoomLevel)) continue
                val scale = 256.0 / (1 shl zoomLevel)
                dst.set((tileX * scale).toFloat(), (tileY * scale).toFloat(), ((tileX + 1) * scale).toFloat(), ((tileY + 1) * scale).toFloat())
                val bmp = tileBitmap(zoomLevel, tileX, tileY, true)
                if (bmp != null) {
                    // slightly overdraw to hide seams
                    canvas.drawBitmap(bmp, null, dst, drawPaint)
                    continue
                }
                // fall back to a parent tile at lower resolution
                var z = zoomLevel - 1
                var px = tileX
                var py = tileY
                var subX = 0
                var subY = 0
                var subSize = 256
                while (z >= minZoom) {
                    subSize /= 2
                    subX = subX / 2 + (if (px and 1 != 0) 128 else 0)
                    subY = subY / 2 + (if (py and 1 != 0) 128 else 0)
                    px = px shr 1
                    py = py shr 1
                    val tileModX = modulus(px, 1 shl z)
                    val key = TileToQuadKey(tileModX, py, z)
                    // only request a parent if the child failed, otherwise just use it if cached
                    val childKey = TileToQuadKey(modulus(tileX, 1 shl zoomLevel), tileY, zoomLevel)
                    val parent = if (failed.contains(childKey)) tileBitmap(z, px, py, true) else memoryOnly(key)
                    if (parent != null) {
                        val f = parent.width / 256.0
                        src.set((subX * f).toInt(), (subY * f).toInt(), ((subX + subSize) * f).toInt(), ((subY + subSize) * f).toInt())
                        canvas.drawBitmap(parent, src, dst, drawPaint)
                        break
                    }
                    z -= 1
                }
            }
        }
        canvas.restore()
    }

    private fun memoryOnly(key: String): Bitmap? = webCache?.peek(key)

    /** used for bulk downloading tiles */
    fun downloadTile(cacheKey: String, completion: () -> Unit) {
        val (x, y, z) = QuadKeyToTileXY(cacheKey)
        val cache = webCache ?: return completion()
        val server = tileServer
        val r = cache.obj(cacheKey, { server.url(z, x, y, density > 1) }, { objectForData(it) }) { completion() }
        if (r != null) completion()
    }
}
