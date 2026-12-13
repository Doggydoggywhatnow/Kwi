// Port of Shared/Location/LocationParser.swift

package app.kwi.map

import app.kwi.osm.OSM_TYPE
import app.kwi.util.Scanner
import app.kwi.util.UrlComponents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

/** An object that parses URLs and text for coordinates */
object LocationParser {
    private enum class LatOrLon { lat, lon }

    private class Dir(val negate: Boolean, val latOrLon: LatOrLon)

    private fun scanNSEW(scanner: Scanner): Dir? = when (scanner.scanAnyCharacter("NESW")) {
        "N" -> Dir(false, LatOrLon.lat)
        "S" -> Dir(true, LatOrLon.lat)
        "E" -> Dir(false, LatOrLon.lon)
        "W" -> Dir(true, LatOrLon.lon)
        else -> null
    }

    // parse a string like "14.004°" (decimal degrees with degree symbol, no minutes/seconds)
    private fun scanDecimalDegrees(scanner: Scanner): Double? {
        val index = scanner.currentIndex
        val degrees = scanner.scanDouble()
        if (degrees == null || scanner.scanString("°") == null) {
            scanner.currentIndex = index
            return null
        }
        return degrees
    }

    private fun scanDegreesMinutesSeconds(scanner: Scanner): Double? {
        val index = scanner.currentIndex
        val degrees = scanner.scanInt()
        val ok = degrees != null && scanner.scanString("°") != null
        val minutes = if (ok) scanner.scanDouble() else null
        if (degrees == null || minutes == null || scanner.scanAnyCharacter("'′'") == null) {
            scanner.currentIndex = index
            return null
        }
        // optional seconds (absent when minutes are decimal, e.g. 52.6')
        val indexBeforeSeconds = scanner.currentIndex
        val tempSeconds = scanner.scanDouble()
        val seconds = if (tempSeconds != null && scanner.scanAnyCharacter("\"″”“") != null) {
            tempSeconds
        } else {
            scanner.currentIndex = indexBeforeSeconds
            0.0
        }
        val value = abs(degrees).toDouble() + minutes / 60.0 + seconds / 3600.0
        return if (degrees >= 0) value else -value
    }

    // parse a string like:
    // 26°35'36"N 106°40'44"E
    // 19°33'51.6"N+155°56'07.7"W
    // 49° 56′ 49″ W, 41° 43′ 57″ N
    private fun scanDegreesMinutesSecondsPair(string: String): Pair<Double, Double>? {
        val scanner = Scanner(string)
        scanner.charactersToBeSkipped = { it == ' ' || it == '\t' }

        val firstDir1 = scanNSEW(scanner)
        val first = scanDegreesMinutesSeconds(scanner) ?: scanDecimalDegrees(scanner) ?: return null
        val firstDir2 = scanNSEW(scanner)

        scanner.scanAnyCharacter("+,")

        val secondDir1 = scanNSEW(scanner)
        val second = scanDegreesMinutesSeconds(scanner) ?: scanDecimalDegrees(scanner) ?: return null
        val secondDir2 = scanNSEW(scanner)

        val firstDir = firstDir1 ?: firstDir2
        val secondDir = secondDir1 ?: secondDir2
        return when {
            firstDir == null && secondDir == null -> Pair(first, second)
            firstDir?.latOrLon == LatOrLon.lat && secondDir?.latOrLon == LatOrLon.lon ->
                Pair(if (firstDir.negate) -first else first, if (secondDir.negate) -second else second)
            firstDir?.latOrLon == LatOrLon.lon && secondDir?.latOrLon == LatOrLon.lat ->
                Pair(if (secondDir.negate) -second else second, if (firstDir.negate) -first else first)
            else -> null
        }
    }

    fun mapLocationFrom(string: String): MapLocation? {
        // first try parsing as a URL
        val text = string.trim().replace("−", "-")
        if (!text.contains(' ')) {
            mapLocationFromUrl(text)?.let { return it }
        }

        // Try a formatted value like 26°35'36"N 106°40'44"E
        scanDegreesMinutesSecondsPair(text)?.let { (lat, lon) ->
            return MapLocation(longitude = lon, latitude = lat, zoom = 0.0)
        }

        // look for any pair of adjacent potential lat/lon decimal numbers
        val scanner = Scanner(text)
        val digits = "-0123456789"
        val floats = "-.0123456789"
        val comma = ",°/"
        scanner.charactersToBeSkipped = { it == ' ' || it == '\t' }

        class Candidate(val sLon: String, val lon: Double, val sLat: String, val lat: Double)
        var candidates = ArrayList<Candidate>()

        while (true) {
            scanner.scanUpToCharacters { digits.indexOf(it) >= 0 }
            if (scanner.isAtEnd) break
            val pos = scanner.currentIndex
            run {
                val sLat = scanner.scanCharacters(floats) ?: return@run
                val lat = sLat.toDoubleOrNull() ?: return@run
                if (lat <= -90 || lat >= 90) return@run
                scanner.scanCharacters(comma) ?: return@run
                val sLon = scanner.scanCharacters(floats) ?: return@run
                val lon = sLon.toDoubleOrNull() ?: return@run
                if (lon < -180 || lon > 180) return@run
                candidates.add(Candidate(sLon, lon, sLat, lat))
            }
            if (scanner.currentIndex == pos) {
                scanner.currentIndex = pos + 1
            } else {
                scanner.currentIndex = pos
                scanner.scanCharacters(floats)
            }
        }
        if (candidates.isEmpty()) return null
        if (candidates.size > 1) {
            // remove any that lack decimal points
            val best = candidates.filter { it.sLon.contains(".") && it.sLat.contains(".") }
            if (best.isNotEmpty()) candidates = ArrayList(best)
        }
        return MapLocation(longitude = candidates.first().lon, latitude = candidates.first().lat, zoom = 0.0)
    }

    /** Attempts to parse the given URL. Returns null if the parser was not able to process the URL. */
    fun mapLocationFromUrl(url: String): MapLocation? {
        val components = UrlComponents.parse(url) ?: return null

        // geo:47.75538,-122.15979?z=18
        if (components.scheme == "geo") {
            val scanner = Scanner(components.path)
            val lat = scanner.scanDouble() ?: return null
            scanner.scanString(",") ?: return null
            val lon = scanner.scanDouble() ?: return null
            val zoom = components.query("z")?.toDoubleOrNull() ?: 0.0
            return MapLocation(longitude = lon, latitude = lat, zoom = zoom)
        }

        // https://gomaposm.com/edit?center=47.679056,-122.212559&zoom=21&view=aerial%2Beditor
        if (components.scheme == "gomaposm" || components.scheme == "kwi" ||
            components.host == "gomaposm.com" || components.host == "www.gomaposm.com"
        ) {
            var lat: Double? = null
            var lon: Double? = null
            var zoom: Double? = null
            var direction: Double? = null
            var view: MapViewState? = null
            for ((name, value) in components.queryItems ?: emptyList()) {
                when (name) {
                    "center" -> {
                        val scanner = Scanner(value ?: "")
                        val pLat = scanner.scanDouble()
                        if (pLat != null && scanner.scanString(",") != null) {
                            val pLon = scanner.scanDouble()
                            if (pLon != null && scanner.isAtEnd) {
                                lat = pLat
                                lon = pLon
                            }
                        }
                    }
                    "zoom" -> zoom = value?.toDoubleOrNull()
                    "view" -> view = when (value) {
                        "aerial+editor" -> MapViewState.EDITORAERIAL
                        "aerial" -> MapViewState.AERIAL
                        "mapnik" -> MapViewState.BASEMAP
                        "editor" -> MapViewState.EDITOR
                        else -> view
                    }
                    "direction" -> direction = value?.toDoubleOrNull()
                }
            }
            if (lat != null && lon != null) {
                return MapLocation(longitude = lon, latitude = lat, zoom = zoom ?: 0.0, direction = direction ?: 0.0, view = view)
            }
        }

        // decode as apple maps link
        if (components.host == "maps.apple.com") {
            val latLon = components.queryItems?.firstOrNull { it.first == "ll" || it.first == "coordinate" }?.second
            if (latLon != null) {
                val scanner = Scanner(latLon)
                val lat = scanner.scanDouble()
                if (lat != null && scanner.scanString(",") != null) {
                    scanner.scanDouble()?.let { lon -> return MapLocation(longitude = lon, latitude = lat, zoom = 0.0) }
                }
            }
        }

        // parse as an Organic Maps shared link
        if (components.host == "omaps.app" || components.host == "comaps.at") {
            val base64 = components.path.split("/").drop(1).firstOrNull()
            if (base64 != null && base64.length == 10) {
                val map = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
                fun decode(c: Char): Int? = map.indexOf(c).takeIf { it >= 0 }
                val zoom = decode(base64.first()) ?: 0
                var lat = 0
                var lon = 0
                for (c in base64.drop(1)) {
                    val a = decode(c) ?: 0
                    val lat1 = ((a shr 5) and 1) shl 2 or (((a shr 3) and 1) shl 1) or ((a shr 1) and 1)
                    val lon1 = ((a shr 4) and 1) shl 2 or (((a shr 2) and 1) shl 1) or (a and 1)
                    lat = lat or lat1
                    lon = lon or lon1
                    lat = lat shl 3
                    lon = lon shl 3
                }
                lat += 4
                lon += 4
                val maxValue = ((1 shl 30) - 1).toDouble()
                val dLat = lat.toDouble() / maxValue * 180 - 90
                val dLon = lon.toDouble() / (maxValue + 1) * 360 - 180
                return MapLocation(longitude = dLon, latitude = dLat, zoom = zoom.toDouble() / 4 + 4)
            }
        }

        // parse as a Google Maps link
        if (components.host == "www.google.com") {
            for (name in components.path.split("/").reversed()) {
                if (name.startsWith("@")) {
                    val scanner = Scanner(name.drop(1))
                    val lat = scanner.scanDouble()
                    if (lat != null && scanner.scanString(",") != null) {
                        val lon = scanner.scanDouble()
                        if (lon != null && scanner.scanString(",") != null) {
                            scanner.scanDouble()?.let { zoom -> return MapLocation(longitude = lon, latitude = lat, zoom = zoom) }
                        }
                    }
                }
            }
        }

        // try parsing as any URL containing lat=,lon= or mlat=,mlon= (OpenStreetMap)
        components.queryItems?.let {
            val lat = (components.query("lat") ?: components.query("mlat"))?.toDoubleOrNull()
            val lon = (components.query("lon") ?: components.query("mlon"))?.toDoubleOrNull()
            if (lat != null && lon != null) {
                val zoom = components.query("zoom")?.toDoubleOrNull() ?: 0.0
                return MapLocation(longitude = lon, latitude = lat, zoom = zoom)
            }
        }

        // try parsing as a link containing zoom/lat/lon triple
        val fragments = (components.queryItems?.map { it.second } ?: emptyList()) + listOf(components.fragment)
        val float = """-?(0|[1-9]\d*)(\.\d+)?"""
        val regex = Regex("""([0-9]+)/($float)/($float)""")
        for (fragment in fragments.filterNotNull()) {
            for (match in regex.findAll(fragment)) {
                val zoom = match.groupValues[1].toIntOrNull() ?: continue
                val lat = match.groupValues[2].toDoubleOrNull() ?: continue
                val lon = match.groupValues[5].toDoubleOrNull() ?: continue
                if (zoom in 1..21 && lat in -90.0..90.0 && lon in -180.0..180.0) {
                    return MapLocation(longitude = lon, latitude = lat, zoom = zoom.toDouble())
                }
            }
        }
        return null
    }

    /**
     * try parsing as an OSM object or URL:
     * Node 4137621426
     * https://www.openstreetmap.org/node/4137621426
     */
    fun osmObjectReference(string0: String): Pair<OSM_TYPE, Long>? {
        var string = string0.lowercase()
        string.indexOf('#').takeIf { it >= 0 }?.let { string = string.substring(0, it) }
        val scanner = Scanner(string.reversed())
        scanner.charactersToBeSkipped = null
        val objIdent = scanner.scanCharacters { it.isLetterOrDigit() } ?: return null
        val ident = objIdent.reversed().toLongOrNull() ?: return null
        scanner.scanCharacters(":/,. -") ?: return null
        val objType = scanner.scanCharacters { it.isLetterOrDigit() } ?: return null
        val type = try {
            OSM_TYPE.fromString(objType.reversed())
        } catch (_: Exception) {
            return null
        }
        return Pair(type, ident)
    }

    /** decode as google maps, e.g. https://maps.app.goo.gl/1G7doKp5QEgBCkir7 */
    fun isGoogleMapsRedirect(urlString: String, callback: (MapLocation?) -> Unit): Boolean {
        val host = UrlComponents.parse(urlString)?.host ?: return false
        if (!(host.endsWith("goo.gl") || host.endsWith("google.com"))) return false
        CoroutineScope(Dispatchers.Main).launch {
            val resolved = resolveShortenedURL(urlString)
            var loc: MapLocation? = null
            if (resolved != null) {
                loc = extractLatLongFromGoogleURL(resolved)
                if (loc == null) {
                    val ftid = UrlComponents.parse(resolved)?.query("ftid")
                    if (ftid != null) {
                        resolveShortenedURL("https://www.google.com/maps?ftid=$ftid")?.let { loc = extractLatLongFromGoogleURL(it) }
                    }
                }
            }
            callback(loc)
        }
        return true
    }

    fun extractLatLongFromGoogleURL(url: String): MapLocation? {
        val q = UrlComponents.parse(url)?.query("q") ?: return null
        val comma = q.indexOf(',')
        if (comma < 0) return null
        val lat = q.substring(0, comma).toDoubleOrNull() ?: return null
        val lon = q.substring(comma + 1).toDoubleOrNull() ?: return null
        return MapLocation(longitude = lon, latitude = lat)
    }

    /** Follows redirects and returns the final URL */
    private suspend fun resolveShortenedURL(url: String): String? = withContext(Dispatchers.IO) {
        try {
            var current = url
            repeat(10) {
                val conn = URL(current).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0.1 Safari/605.1.15",
                )
                val code = conn.responseCode
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (code in 300..399 && location != null) {
                    current = URL(URL(current), location).toString()
                } else {
                    return@withContext current
                }
            }
            current
        } catch (_: Exception) {
            null
        }
    }
}
