// Port of Shared/OSMModels/OsmServer.swift

package app.kwi.osm

import app.kwi.BuildConfig
import app.kwi.util.Http
import app.kwi.util.HttpRequest
import app.kwi.util.Json
import app.kwi.util.OAuth2
import app.kwi.util.UserPrefs
import app.kwi.util.appendingPathComponent
import app.kwi.util.appendingQueryItems
import app.kwi.util.gzipped
import app.kwi.util.XmlDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.net.URI

class OsmServer private constructor(
    /** friendly name of the server */
    val fullName: String,
    /** e.g. https://www.openstreetmap.org/ */
    val serverURL: String,
    /** e.g. https://api.openstreetmap.org/ */
    val apiURL: String,
    val oAuth2: OAuth2?,
    val nominatimUrl: String,
    val osmchaUrl: String?,
) {
    constructor(
        fullName: String,
        serverHost: String,
        apiHost: String,
        nominatimHost: String,
        osmchaHost: String?,
        oAuth_client_id: String,
    ) : this(
        fullName = fullName,
        serverURL = "https://$serverHost/",
        apiURL = "https://$apiHost/",
        oAuth2 = OAuth2(
            serverURL = "https://$serverHost/",
            basePath = "oauth2",
            authPath = "authorize",
            client_id = oAuth_client_id,
            scope = "read_prefs write_prefs read_gpx write_gpx write_notes write_api",
        ),
        nominatimUrl = "https://$nominatimHost/",
        osmchaUrl = osmchaHost?.let { "https://$it/" },
    )

    /** A custom server given only by URL */
    constructor(apiUrl: String) : this("", apiUrl, apiUrl, null, apiUrl, null)

    val taginfoUrl: String
        get() = try {
            val u = URI(serverURL)
            val parts = u.host.split(".")
            val newHost = (listOf("taginfo") + parts.drop(1)).joinToString(".")
            URI(u.scheme, null, newHost, u.port, u.path, null, null).toString()
        } catch (e: Exception) {
            serverURL
        }

    // Capabilities
    var capabilities: Map<String, Any?>? = null
    var bannedUrls: List<Regex> = emptyList()

    suspend fun fetchCapabilities() {
        try {
            val url = apiURL.appendingPathComponent("api/0.6/capabilities.json")
            val data = Http.data(url)
            @Suppress("UNCHECKED_CAST")
            val caps = Json.parseToNative(String(data, Charsets.UTF_8)) as? Map<String, Any?>
            capabilities = caps
            val policy = caps?.get("policy") as? Map<*, *>
            val imagery = policy?.get("imagery") as? Map<*, *>
            val blacklist = imagery?.get("blacklist") as? List<*>
            bannedUrls = blacklist?.mapNotNull { item ->
                val regex = (item as? Map<*, *>)?.get("regex") as? String ?: return@mapNotNull null
                try {
                    Regex(regex.replace("\\\\", "\\"), RegexOption.IGNORE_CASE)
                } catch (e: Exception) {
                    null
                }
            } ?: emptyList()
        } catch (e: Exception) {
            println("$fullName capabilities: ${e.message}")
        }
    }

    fun isBannedURL(url: String): Boolean = bannedUrls.any { it.containsMatchIn(url) }

    /** Perform an authenticated request against the API */
    suspend fun putRequest(relativeUrl: String, queryItems: Map<String, String>, method: String, xml: XmlDocument?): ByteArray {
        val url = apiURL.appendingPathComponent(relativeUrl).appendingQueryItems(queryItems)
        val request: HttpRequest = oAuth2?.urlRequest(url) ?: throw OsmMapData.Error.badURL(url)
        request.setUserAgent()
        request.method = method
        if (xml != null) {
            val xmlData = xml.xmlData()
            request.headers["Content-Type"] = "text/xml; charset=utf-8"
            request.body = xmlData.gzipped()
            request.headers["Content-Encoding"] = "gzip"
        } else if (method == "PUT" || method == "POST") {
            request.body = ByteArray(0)
        }
        return Http.data(request)
    }

    companion object {
        val serverList: List<OsmServer> = listOf(
            OsmServer(
                "OpenStreetMap", "www.openstreetmap.org", "api.openstreetmap.org",
                "nominatim.openstreetmap.org", "osmcha.org", BuildConfig.OSM_OAUTH_CLIENT_ID,
            ),
            OsmServer(
                "OSM Dev Server", "master.apis.dev.openstreetmap.org", "api06.dev.openstreetmap.org",
                "nominatim.openstreetmap.org", null, BuildConfig.OSM_DEV_OAUTH_CLIENT_ID,
            ),
            OsmServer(
                "OpenHistoricalMap", "www.openhistoricalmap.org", "www.openhistoricalmap.org",
                "nominatim-api.openhistoricalmap.org", "osmcha.openhistoricalmap.org", BuildConfig.OHM_OAUTH_CLIENT_ID,
            ),
            OsmServer(
                "OpenGeoFiction", "opengeofiction.net", "opengeofiction.net",
                "nominatim.opengeofiction.net", null, BuildConfig.OGF_OAUTH_CLIENT_ID,
            ),
        )

        fun serverNameCanonicalized(hostname0: String): String {
            var hostname = hostname0.trim()
            if (!(hostname.startsWith("http://") || hostname.startsWith("https://"))) hostname = "https://$hostname"
            while (hostname.endsWith("/")) hostname = hostname.dropLast(1)
            return "$hostname/"
        }

        fun serverForUrl(string: String): OsmServer? {
            val s = serverNameCanonicalized(string)
            val url = try {
                URI(s)
            } catch (e: Exception) {
                return null
            }
            val scheme = url.scheme?.lowercase()
            if ((scheme != "http" && scheme != "https") || url.host == null) return null
            serverList.firstOrNull { URI(it.apiURL).host == url.host }?.let { return it }
            return OsmServer(s)
        }

        private var _current: OsmServer? = null

        /** Called when the server changes (OsmMapData.resetServer, userName = nil, etc.) */
        var onServerChanged: ((OsmServer) -> Unit)? = null

        /** Global OSM_SERVER */
        var current: OsmServer
            get() {
                _current?.let { return it }
                val server = UserPrefs.shared.osmServerUrl.value?.let { serverForUrl(it) } ?: serverList.first()
                _current = server
                CoroutineScope(Dispatchers.IO).launch { server.fetchCapabilities() }
                return server
            }
            set(value) {
                val old = _current
                _current = value
                if (old?.apiURL == value.apiURL) return
                UserPrefs.shared.osmServerUrl.value = value.apiURL
                onServerChanged?.invoke(value)
                CoroutineScope(Dispatchers.IO).launch { value.fetchCapabilities() }
            }
    }
}

/** Global accessor matching Swift's OSM_SERVER */
val OSM_SERVER: OsmServer get() = OsmServer.current
