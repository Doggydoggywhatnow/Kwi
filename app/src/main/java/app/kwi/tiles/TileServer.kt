// Port of Shared/Tiles/TileServer.swift and TileQuadKey.swift

package app.kwi.tiles

import app.kwi.BuildConfig
import app.kwi.util.Assets
import app.kwi.util.GeoJSONGeometry
import app.kwi.util.LatLon
import app.kwi.util.OSMPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.atan
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

private const val BingIdentifier = "BingIdentifier"

fun TileToQuadKey(x: Int, y: Int, z: Int): String {
    val sb = StringBuilder()
    var i = z
    while (i > 0) {
        var digit = 0
        val mask = 1 shl (i - 1)
        if ((x and mask) != 0) digit += 1
        if ((y and mask) != 0) digit += 2
        sb.append(digit)
        i -= 1
    }
    return sb.toString()
}

fun QuadKeyToTileXY(quadKey: String): Triple<Int, Int, Int> {
    val z = quadKey.length
    var x = 0
    var y = 0
    var i = z
    for (c in quadKey) {
        val mask = 1 shl (i - 1)
        when (c) {
            '1' -> x = x or mask
            '2' -> y = y or mask
            '3' -> {
                x = x or mask
                y = y or mask
            }
        }
        i -= 1
    }
    return Triple(x, y, z)
}

class TileServer(
    val name: String,
    val identifier: String,
    url: String,
    val best: Boolean,
    val overlay: Boolean,
    val apiKey: String,
    maxZoom: Int,
    val roundZoomUp: Boolean,
    val startDate: String?,
    val endDate: String?,
    wmsProjection: String?,
    val geoJSON: GeoJSONGeometry?,
    attribString: String,
    val attributionIconString: String?,
    val attributionUrl: String,
    val isVector: Boolean,
) {
    val url: String = url.replace("{ty}", "{-y}").replace("{zoom}", "{z}")
    val maxZoom: Int = if (maxZoom > 0) maxZoom else 21
    val wmsProjection: String = wmsProjection ?: ""
    val attributionString: String = if (attribString.isNotEmpty()) attribString else name
    val placeholderImage: ByteArray? = getPlaceholderImage(identifier)

    override fun equals(other: Any?) = other is TileServer && other.identifier == identifier
    override fun hashCode() = identifier.hashCode()
    override fun toString() = name

    fun isBingAerial() = identifier == BingIdentifier
    fun isMaxar() = this === maxarPremiumAerial
    fun daysToCache(): Double = if (this === mapnik) 7.0 else 90.0
    fun coversLocation(point: LatLon): Boolean = geoJSON?.contains(point) ?: true
    fun isGlobalImagery() = geoJSON == null

    @Volatile private var cachedAttributionIcon: android.graphics.Bitmap? = null

    /** Returns the attribution logo scaled to heightPx, or null. If it must be downloaded then completion is called when it arrives. */
    fun attributionIcon(heightPx: Int, completion: (() -> Unit)?): android.graphics.Bitmap? {
        cachedAttributionIcon?.let { return it }
        val str = attributionIconString
        if (str.isNullOrEmpty()) return null
        fun scaled(b: android.graphics.Bitmap): android.graphics.Bitmap {
            if (b.height == 0) return b
            val w = maxOf(1, b.width * heightPx / b.height)
            return android.graphics.Bitmap.createScaledBitmap(b, w, heightPx, true)
        }
        if (str.startsWith("http")) {
            if (completion == null) return null
            val icon = iconCache.obj(
                identifier,
                fallbackURL = { str },
                objectForData = { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) },
                completion = { r ->
                    r.getOrNull()?.let { cachedAttributionIcon = scaled(it) }
                    completion()
                },
            )
            if (icon != null) cachedAttributionIcon = scaled(icon)
            return cachedAttributionIcon
        }
        val comma = str.indexOf(',')
        if (comma >= 0) {
            val format = str.substring(0, comma)
            if (format != "data:image/png;base64" && format != "png:base64") return null
            try {
                val data = java.util.Base64.getMimeDecoder().decode(str.substring(comma + 1))
                android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size)?.let { cachedAttributionIcon = scaled(it) }
            } catch (_: Exception) {
            }
            return cachedAttributionIcon
        }
        app.kwi.ui.Icons.imageNatural(str)?.let { cachedAttributionIcon = scaled(it) }
        return cachedAttributionIcon
    }

    fun dictionary(): Map<String, Any?> = mapOf(
        "name" to name,
        "url" to url,
        "zoom" to maxZoom,
        "roundUp" to roundZoomUp,
        "projection" to wmsProjection,
    )

    val metadataUrl: String?
        get() = if (isBingAerial()) {
            "https://dev.virtualearth.net/REST/V1/Imagery/Metadata/Aerial/%f,%f?zl=%d&include=ImageryProviders&key=" + BuildConfig.BING_MAPS_KEY
        } else {
            null
        }

    fun isPlaceholderImage(data: ByteArray): Boolean = placeholderImage?.contentEquals(data) ?: false

    /** Returns the tile URL for the given tile coordinates. retina = screen density > 1 */
    fun url(zoom: Int, tileX: Int, tileY: Int, retina: Boolean = true): String {
        var url = this.url
        val begin = url.indexOf("{switch:")
        if (begin >= 0) {
            val end = url.indexOf("}", begin + 8)
            if (end >= 0) {
                val list = url.substring(begin + 8, end).split(",")
                if (list.isNotEmpty()) {
                    val t = list[(tileX + tileY) % list.size]
                    url = url.substring(0, begin) + t + url.substring(end + 1)
                }
            }
        }
        if (wmsProjection.isNotEmpty()) {
            val minXmaxY = TileToWMSCoords(tileX, tileY, zoom, wmsProjection)
            val maxXminY = TileToWMSCoords(tileX + 1, tileY + 1, zoom, wmsProjection)
            val bbox = if (epsg4326Aliases.contains(wmsProjection) && url.lowercase().contains("crs={proj}")) {
                "${maxXminY.y},${minXmaxY.x},${minXmaxY.y},${maxXminY.x}"
            } else {
                "${minXmaxY.x},${maxXminY.y},${maxXminY.x},${minXmaxY.y}"
            }
            url = url.replace("{width}", "256").replace("{height}", "256")
                .replace("{proj}", wmsProjection).replace("{bbox}", bbox)
                .replace("{wkid}", wmsProjection.replace("EPSG:", ""))
                .replace("{w}", "${minXmaxY.x}").replace("{s}", "${maxXminY.y}")
                .replace("{n}", "${maxXminY.x}").replace("{e}", "${minXmaxY.y}")
        } else {
            url = url.replace("{u}", TileToQuadKey(tileX, tileY, zoom))
                .replace("{x}", "$tileX").replace("{y}", "$tileY")
                .replace("{-y}", "${(1 shl zoom) - tileY - 1}")
                .replace("{z}", "$zoom")
        }
        url = url.replace("{@2x}", if (retina) "@2x" else "")
        url = url.replace("{apikey}", apiKey)
        url = url.replace(" ", "%20")
        return url
    }

    companion object {
        private val iconCache: app.kwi.util.PersistentWebCache<android.graphics.Bitmap> by lazy {
            app.kwi.util.PersistentWebCache("AttributionIcons", 10_000_000, 90.0) { it.byteCount }
        }

        val supportedProjections = listOf(
            "EPSG:3857", "EPSG:4326", "EPSG:900913", "EPSG:3587", "EPSG:54004",
            "EPSG:41001", "EPSG:102113", "EPSG:102100", "EPSG:3785", "EPSG:3765",
        )
        private val epsg4326Aliases = listOf("EPSG:4326", "EPSG:3765")

        private fun TileToWMSCoords(tx: Int, ty: Int, z: Int, projection: String): OSMPoint {
            val zoomSize = (1 shl z).toDouble()
            val lon = tx / zoomSize * Math.PI * 2 - Math.PI
            val lat = atan(sinh(Math.PI * (1 - 2.0 * ty / zoomSize)))
            return if (epsg4326Aliases.contains(projection)) {
                OSMPoint(lon * 180 / Math.PI, lat * 180 / Math.PI)
            } else {
                OSMPoint(lon, ln(tan((Math.PI / 2 + lat) / 2))) * (20_037508.34 / Math.PI)
            }
        }

        fun date(from: String?): Date? {
            if (from == null) return null
            for (fmt in listOf("yyyy-MM-dd", "yyyy-MM", "yyyy")) {
                try {
                    val f = SimpleDateFormat(fmt, Locale.US)
                    f.timeZone = TimeZone.getTimeZone("UTC")
                    f.isLenient = false
                    return f.parse(from)
                } catch (e: Exception) {
                }
            }
            return null
        }

        private fun getPlaceholderImage(ident: String): ByteArray? = when (ident) {
            BingIdentifier -> Assets.dataOrNull("images/BingPlaceholderImage.png")
            "EsriWorldImagery" -> Assets.dataOrNull("images/EsriPlaceholderImage.jpg")
            else -> null
        }

        fun make(
            name: String, identifier: String, url: String, best: Boolean = false, overlay: Boolean = false,
            apiKey: String = "", maxZoom: Int = 0, roundUp: Boolean = false, isVector: Boolean = false,
            attribIconString: String? = null, attribUrl: String = "",
        ) = TileServer(name, identifier, url, best, overlay, apiKey, maxZoom, roundUp, null, null, null, null, "",
            attribIconString, attribUrl, isVector)

        val none = make("<none>", "", "")

        val maxarPremiumAerial = TileServer("Maxar Premium", "Maxar-Premium", BuildConfig.MAXAR_PREMIUM_URL, false, false, "", 21, true,
            null, null, null, null, "Maxar Premium", "https://osmlab.github.io/editor-layer-index/sources/world/Maxar.png",
            "https://wiki.openstreetmap.org/wiki/DigitalGlobe", false)

        val mapnik = make("Mapnik", "MapnikIdentifier", "https://tile.openstreetmap.org/{z}/{x}/{y}.png", best = true, maxZoom = 19)

        val humanitarian = make("Humanitarian", "HotOSMIdentifier", "http://{switch:a,b,c}.tile.openstreetmap.fr/hot/{z}/{x}/{y}.png", maxZoom = 20)

        val americana = make("Americana", "AmericanaIdentifier", "https://americanamap.org/style.json", maxZoom = 20, isVector = true)

        val openHistoricalMap = make("OpenHistoricalMap", "OpenHistoricalMapIdentifier",
            "https://openhistoricalmap.github.io/map-styles/main/main.json", maxZoom = 20, isVector = true)

        val mapboxLocator = make("Mapbox Locator", "MapboxLocatorIdentifier",
            "https://api.mapbox.com/styles/v1/openstreetmap/ckasmteyi1tda1ipfis6wqhuq/tiles/256/{zoom}/{x}/{y}?access_token={apikey}",
            apiKey = BuildConfig.MAPBOX_LOCATOR_TOKEN, maxZoom = 20)

        val noName = make("Unnamed Roads", "Unnamed Roads", "https://tile{switch:2,3}.poole.ch/noname/{zoom}/{x}/{y}.png",
            overlay = true, maxZoom = 25)

        val openGeoFiction = make("OpenGeoFiction", "OpenGeoFictionIdentifier",
            "https://tiles04.rent-a-planet.com/ogf-carto/{z}/{x}/{y}.png", maxZoom = 20)

        val bingAerial = make("Bing", BingIdentifier,
            "https://ecn.{switch:t0,t1,t2,t3}.tiles.virtualearth.net/tiles/a{u}.jpeg?g=15458&key={apikey}",
            apiKey = BuildConfig.BING_MAPS_KEY, maxZoom = 21, roundUp = true, attribIconString = "bing-logo-white",
            attribUrl = "https://www.bingmapsportal.com/terms/EndUserTerms")

        fun fromDictionary(dict: Map<String, Any?>): TileServer {
            var url = dict["url"] as String
            (dict["subdomains"] as? List<*>)?.let { subdomains ->
                if (subdomains.isNotEmpty()) url = url.replace("{t}", "{switch:${subdomains.joinToString(",")}}")
            }
            val projection = (dict["projection"] as? String)?.ifEmpty { null }
            return TileServer(dict["name"] as String, url, url, false, false, "", (dict["zoom"] as? Number)?.toInt() ?: 0,
                dict["roundUp"] as? Boolean ?: false, null, null, projection, null, "", null, "", false)
        }
    }
}
