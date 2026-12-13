// Port of Shared/Tiles/TileServerList.swift and TileServerList+JSON.swift

package app.kwi.tiles

import app.kwi.BuildConfig
import app.kwi.util.ArchivePath
import app.kwi.util.GeoJSONGeometry
import app.kwi.util.Http
import app.kwi.util.Json
import app.kwi.util.LatLon
import app.kwi.util.MainThread
import app.kwi.util.MostRecentlyUsed
import app.kwi.util.NotificationService
import app.kwi.util.UserPrefs
import app.kwi.util.notify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Date

class TileServerList {
    private var userDefinedList = ArrayList<TileServer>()
    private var downloadedList: List<TileServer> = emptyList()
    var mapboxLocator = TileServer.mapboxLocator

    private val recentlyUsedList = MostRecentlyUsed(6, UserPrefs.shared.recentAerialsList)
    var lastDownloadDate: Date?
        get() = UserPrefs.shared.lastImageryDownloadDate.value
        private set(v) {
            UserPrefs.shared.lastImageryDownloadDate.value = v
        }

    val onChange = NotificationService<Unit>()

    var currentServer: TileServer = TileServer.bingAerial
        set(value) {
            field = value
            recentlyUsedList.updateWith(value.identifier)
        }

    init {
        fetchOsmLabAerials { isAsync ->
            load()
            if (isAsync) onChange.notify()
        }
        if (downloadedList.isEmpty()) load()
        UserPrefs.shared.customAerialList.onChange.subscribe(this) {
            load()
            onChange.notify()
        }
    }

    fun builtinServers(): List<TileServer> = listOf(TileServer.bingAerial)
    fun userDefinedServices(): List<TileServer> = userDefinedList
    fun serviceWithIdentifier(identifier: String) = downloadedList.firstOrNull { it.identifier == identifier }

    private fun updateDownloadList(list0: List<TileServer>) {
        val list = list0.toMutableList()
        val locatorIdx = list.indexOfFirst { it.identifier == MapBoxLocatorId }
        if (locatorIdx >= 0) {
            mapboxLocator = list[locatorIdx]
            list.removeAt(locatorIdx)
        }
        downloadedList = list
    }

    private fun fetchOsmLabAerials(completion: (Boolean) -> Unit) {
        val cacheFile = ArchivePath.AerialProviders.file()
        var cachedData: ByteArray? = try {
            if (cacheFile.exists()) cacheFile.readBytes() else null
        } catch (e: Exception) {
            null
        }
        if (cachedData != null) {
            val externalAerials = processOsmLabAerialsData(cachedData)
            updateDownloadList(externalAerials)
            completion(false)
            if (externalAerials.size < 100) cachedData = null
        }
        val last = lastDownloadDate
        if (last == null || System.currentTimeMillis() - last.time >= 7L * 24 * 60 * 60 * 1000) cachedData = null

        if (cachedData == null) {
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val data = Http.data("https://osmlab.github.io/editor-layer-index/imagery.geojson")
                    if (data.size > 100000) lastDownloadDate = Date()
                    val externalAerials = processOsmLabAerialsData(data)
                    if (externalAerials.size > 100) {
                        cacheFile.writeBytes(data)
                        MainThread.async {
                            updateDownloadList(externalAerials)
                            completion(true)
                        }
                    }
                } catch (e: Exception) {
                    println("imagery download failed: $e")
                }
            }
        }
    }

    fun allServices(): List<TileServer> = builtinServers() + downloadedList + userDefinedList
    fun allServicesDict(): Map<String, TileServer> = allServices().associateBy { it.identifier }

    private fun load() {
        val customList = UserPrefs.shared.customAerialList.value ?: emptyList()
        userDefinedList = ArrayList(customList.map { TileServer.fromDictionary(it) })
        val dict = allServicesDict()
        val currentIdentifier = UserPrefs.shared.currentAerialSelection.value ?: TileServer.bingAerial.identifier
        currentServer = dict[currentIdentifier] ?: dict[TileServer.bingAerial.identifier] ?: builtinServers()[0]
    }

    fun save() {
        UserPrefs.shared.customAerialList.value = userDefinedList.map { it.dictionary() }
        UserPrefs.shared.currentAerialSelection.value = currentServer.identifier
    }

    fun allServices(latLon: LatLon, overlay: Boolean): List<TileServer> =
        downloadedList.filter { it.overlay == overlay && it.coversLocation(latLon) }
            .sortedWith { a, b ->
                if (a.best && !b.best) -1 else if (b.best && !a.best) 1 else a.name.compareTo(b.name, ignoreCase = true)
            }

    fun bestService(latLon: LatLon): TileServer? = downloadedList.firstOrNull { it.best && it.coversLocation(latLon) }

    fun recentlyUsed(): List<TileServer> {
        val dict = allServicesDict()
        return recentlyUsedList.items.mapNotNull { dict[it] }
    }

    fun count() = userDefinedList.size
    fun service(index: Int) = userDefinedList[index]
    fun addUserDefinedService(service: TileServer, index: Int) = userDefinedList.add(index, service)

    fun removeUserDefinedService(index: Int) {
        if (index >= userDefinedList.size) return
        val service = userDefinedList.removeAt(index)
        if (service == currentServer) currentServer = builtinServers()[0]
        recentlyUsedList.remove(service.identifier)
    }

    companion object {
        const val MapBoxLocatorId = "mapbox_locator_overlay"
        const val MapBoxLayerId = "Mapbox"

        private val discardRE = listOf(
            "^osmbe$", "^osmfr(-(basque|breton|occitan))?$", "^osm-mapnik-german_style$", "^HDM_HOT$",
            "^osm-mapnik-black_and_white$", "^osm-mapnik-no_labels$", "^OpenStreetMap-turistautak$",
            "^cyclosm$", "^hike_n_bike$", "^landsat$", "^skobbler$", "^public_transport_oepnv$",
            "^tf-(cycle|landscape|outdoors)$", "^qa_no_address$", "^wikimedia-map$",
            "^openpt_map$", "^openrailwaymap$", "^openseamap$", "^opensnowmap-overlay$",
            "^osmim-", "^US-TIGER-Roads-201\\d", "^Waymarked_Trails", "^OSM_Inspector", "^EOXAT",
        ).map { Regex(it) }

        private val categories = setOf("photo", "historicphoto", "other", "elevation")

        @Suppress("UNCHECKED_CAST")
        fun processOsmLabAerialsData(data: ByteArray?): List<TileServer> {
            if (data == null || data.isEmpty()) return emptyList()
            return try {
                val json = Json.parseToNative(String(data, Charsets.UTF_8)) as Map<String, Any?>
                val meta = json["meta"] as? Map<String, Any?>
                if (meta != null && (meta["format_version"] != "1.0" || json["type"] != "FeatureCollection")) return emptyList()
                val features = json["features"] as List<Any?>
                processList(features.map { it as Map<String, Any?> })
            } catch (e: Exception) {
                println(e)
                emptyList()
            }
        }

        @Suppress("UNCHECKED_CAST")
        private fun processList(featureArray: List<Map<String, Any?>>): List<TileServer> {
            val externalAerials = ArrayList<TileServer>()
            for (entry in featureArray) {
                try {
                    val properties = entry["properties"] as Map<String, Any?>
                    val name = properties["name"] as String
                    if (entry["type"] != "Feature") continue
                    val type = properties["type"] as String
                    if (type != "tms" && type != "wms") continue
                    if (name.startsWith("Maxar ")) continue
                    val identifier = properties["id"] as String
                    val category = properties["category"] as? String
                    if (category != null && categories.contains(category)) {
                        // good
                    } else if (identifier == "OpenTopoMap" || identifier == MapBoxLocatorId) {
                        // special exceptions
                    } else {
                        continue
                    }
                    if (discardRE.any { it.containsMatchIn(identifier) }) continue
                    val startDateString = properties["start_date"] as? String
                    val endDateString = properties["end_date"] as? String
                    val endDate = TileServer.date(endDateString)
                    if (endDate != null && endDate.time - System.currentTimeMillis() < -20 * 365L * 24 * 60 * 60 * 1000) continue
                    val url = properties["url"] as String
                    if (!(url.startsWith("http:") || url.startsWith("https:"))) continue
                    val maxZoom = (properties["max_zoom"] as? Number)?.toInt() ?: 0
                    var projection: String? = null
                    if (type == "wms") {
                        val aerial = (properties["available_projections"] as? List<String>) ?: emptyList()
                        projection = TileServer.supportedProjections.firstOrNull { aerial.contains(it) } ?: continue
                    }
                    val attribIconString = properties["icon"] as? String
                    val attribDict = properties["attribution"] as? Map<String, Any?>
                    val attribString = attribDict?.get("text") as? String ?: ""
                    val attribUrl = attribDict?.get("url") as? String ?: ""
                    val best = properties["best"] as? Boolean ?: false
                    val overlay = properties["overlay"] as? Boolean ?: false
                    var apikey = ""
                    if (identifier == MapBoxLocatorId || identifier == MapBoxLayerId) {
                        apikey = BuildConfig.MAPBOX_LOCATOR_TOKEN
                    } else if (url.contains(".thunderforest.com/")) {
                        apikey = BuildConfig.THUNDERFOREST_API_KEY
                    }
                    if (url.contains("{apikey}") && apikey == "") continue
                    val geometry = (entry["geometry"] as? Map<String, Any?>)?.let { GeoJSONGeometry(it) }
                    externalAerials.add(
                        TileServer(name, identifier, url, best, overlay, apikey, maxZoom, true, startDateString, endDateString,
                            projection, geometry, attribString, attribIconString, attribUrl, false),
                    )
                } catch (e: Exception) {
                    println("TileServer ${entry["properties"]}: $e")
                }
            }
            externalAerials.add(TileServer.noName)
            return externalAerials
        }
    }
}
