// Rendering of bundled SVG/PNG icons (UIImage(named:) on iOS)

package app.kwi.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.LruCache
import app.kwi.util.Assets
import com.caverock.androidsvg.SVG
import kotlin.math.max

object Icons {
    private val cache = LruCache<String, Bitmap>(8 * 1024 * 1024)
    private val missing = HashSet<String>()

    /** Render a POI icon (assets/poi-icons) at the given pixel size, preserving aspect ratio. */
    fun poiIcon(name: String, sizePx: Int): Bitmap? = named("poi-icons/$name", sizePx)

    /** Render a quest icon (assets/quest-icons) at the given pixel size */
    fun questIcon(name: String, sizePx: Int): Bitmap? = named("quest-icons/$name", sizePx)

    /** Render an app image (assets/images) at the given pixel size */
    fun image(name: String, sizePx: Int): Bitmap? = named("images/$name", sizePx)

    private fun named(base: String, sizePx: Int): Bitmap? {
        val key = "$base@$sizePx"
        cache.get(key)?.let { return it }
        if (missing.contains(key)) return null
        val bmp = loadSvg("$base.svg", sizePx) ?: loadPng("$base.png", sizePx) ?: loadPng("$base.jpg", sizePx)
        if (bmp == null) {
            missing.add(key)
            return null
        }
        cache.put(key, bmp)
        return bmp
    }

    private fun loadSvg(path: String, sizePx: Int): Bitmap? = try {
        val data = Assets.dataOrNull(path) ?: return null
        val svg = SVG.getFromString(String(data, Charsets.UTF_8))
        val w0 = if (svg.documentViewBox != null) svg.documentViewBox.width() else svg.documentWidth
        val h0 = if (svg.documentViewBox != null) svg.documentViewBox.height() else svg.documentHeight
        val scale = sizePx / max(w0, h0)
        val w = max(1, (w0 * scale).toInt())
        val h = max(1, (h0 * scale).toInt())
        svg.setDocumentWidth(w.toFloat())
        svg.setDocumentHeight(h.toFloat())
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        svg.renderToCanvas(Canvas(bmp))
        bmp
    } catch (e: Exception) {
        null
    }

    private fun loadPng(path: String, sizePx: Int): Bitmap? {
        val data = Assets.dataOrNull(path) ?: return null
        val bmp = BitmapFactory.decodeByteArray(data, 0, data.size) ?: return null
        val scale = sizePx.toFloat() / max(bmp.width, bmp.height)
        return Bitmap.createScaledBitmap(bmp, max(1, (bmp.width * scale).toInt()), max(1, (bmp.height * scale).toInt()), true)
    }

    /** Loads the raw image at its natural size */
    fun imageNatural(name: String): Bitmap? {
        val data = Assets.dataOrNull("images/$name.png") ?: return null
        return BitmapFactory.decodeByteArray(data, 0, data.size)
    }
}
