// Port of Shared/UserPrefs.swift
//
// iOS stores preferences in UserDefaults (and iCloud for "ubiquitous" ones).
// On Android every preference is stored as a string in SharedPreferences, encoded by a Codec.

package app.kwi.util

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.Date

/** Backing store for preferences. Android uses SharedPreferences; unit tests use an in-memory map. */
interface PrefStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
}

class MemoryPrefStore : PrefStore {
    private val map = HashMap<String, String>()
    override fun getString(key: String) = synchronized(map) { map[key] }
    override fun putString(key: String, value: String?) {
        synchronized(map) { if (value == null) map.remove(key) else map[key] = value }
    }
}

interface PrefCodec<T> {
    fun encode(value: T): String
    fun decode(s: String): T?
}

object Codecs {
    val string = object : PrefCodec<String> {
        override fun encode(value: String) = value
        override fun decode(s: String) = s
    }
    val int = object : PrefCodec<Int> {
        override fun encode(value: Int) = value.toString()
        override fun decode(s: String) = s.toIntOrNull()
    }
    val long = object : PrefCodec<Long> {
        override fun encode(value: Long) = value.toString()
        override fun decode(s: String) = s.toLongOrNull()
    }
    val double = object : PrefCodec<Double> {
        override fun encode(value: Double) = value.toString()
        override fun decode(s: String) = s.toDoubleOrNull()
    }
    val bool = object : PrefCodec<Boolean> {
        override fun encode(value: Boolean) = value.toString()
        override fun decode(s: String) = s.toBooleanStrictOrNull()
    }
    val date = object : PrefCodec<Date> {
        override fun encode(value: Date) = value.time.toString()
        override fun decode(s: String) = s.toLongOrNull()?.let { Date(it) }
    }
    val data = object : PrefCodec<ByteArray> {
        override fun encode(value: ByteArray): String = Base64.getEncoder().encodeToString(value)
        override fun decode(s: String): ByteArray? = try {
            Base64.getDecoder().decode(s)
        } catch (e: Exception) {
            null
        }
    }
    val stringList = object : PrefCodec<List<String>> {
        override fun encode(value: List<String>) = JSONArray(value).toString()
        override fun decode(s: String): List<String>? = try {
            val a = JSONArray(s)
            List(a.length()) { a.getString(it) }
        } catch (e: Exception) {
            null
        }
    }
    val doubleList = object : PrefCodec<List<Double>> {
        override fun encode(value: List<Double>) = JSONArray(value).toString()
        override fun decode(s: String): List<Double>? = try {
            val a = JSONArray(s)
            List(a.length()) { a.getDouble(it) }
        } catch (e: Exception) {
            null
        }
    }
    val boolMap = object : PrefCodec<Map<String, Boolean>> {
        override fun encode(value: Map<String, Boolean>) = JSONObject(value).toString()
        override fun decode(s: String): Map<String, Boolean>? = try {
            val o = JSONObject(s)
            o.keys().asSequence().associateWith { o.getBoolean(it) }
        } catch (e: Exception) {
            null
        }
    }
    val stringMap = object : PrefCodec<Map<String, String>> {
        override fun encode(value: Map<String, String>) = JSONObject(value).toString()
        override fun decode(s: String): Map<String, String>? = try {
            val o = JSONObject(s)
            o.keys().asSequence().associateWith { o.getString(it) }
        } catch (e: Exception) {
            null
        }
    }
    val numberMap = object : PrefCodec<Map<String, Double>> {
        override fun encode(value: Map<String, Double>) = JSONObject(value).toString()
        override fun decode(s: String): Map<String, Double>? = try {
            val o = JSONObject(s)
            o.keys().asSequence().associateWith { o.getDouble(it) }
        } catch (e: Exception) {
            null
        }
    }
    /** Array of JSON dictionaries */
    val dictList = object : PrefCodec<List<Map<String, Any?>>> {
        override fun encode(value: List<Map<String, Any?>>) = JSONArray(value.map { JSONObject(it) }).toString()
        override fun decode(s: String): List<Map<String, Any?>>? = try {
            val a = JSONArray(s)
            List(a.length()) { Json.toMap(a.getJSONObject(it)) }
        } catch (e: Exception) {
            null
        }
    }
}

class Pref<T>(val key: String, private val codec: PrefCodec<T>, val ubiquitous: Boolean = false) {
    init {
        require(key.isNotEmpty())
    }

    var value: T?
        get() {
            val s = UserPrefs.store.getString(key) ?: return null
            return codec.decode(s)
        }
        set(newValue) {
            UserPrefs.store.putString(key, newValue?.let { codec.encode(it) })
            didChange()
        }

    val onChange = NotificationService<Pref<T>>()

    fun didChange() {
        MainThread.async { onChange.notify(this) }
    }
}

class UserPrefs private constructor() {
    companion object {
        @JvmStatic
        var store: PrefStore = MemoryPrefStore()
        val shared = UserPrefs()
    }

    val userName = Pref("userName", Codecs.string)
    val appVersion = Pref("appVersion", Codecs.string)
    val mapViewButtonLayout = Pref("buttonLayout", Codecs.int)
    val hoursRecognizerLanguage = Pref("HoursRecognizerLanguage", Codecs.string, true)

    val poiTabIndex = Pref("POITabIndex", Codecs.int, true)
    val currentRegion = Pref("CurrentRegion", Codecs.data)

    // Next OSM ID
    val nextUnusedIdentifier = Pref("nextUnusedIdentifier", Codecs.long)

    val osmServerUrl = Pref("OSM Server", Codecs.string)
    val preferredLanguage = Pref("preferredLanguage", Codecs.string, true)

    // Uploads
    val recentCommitComments = Pref("recentCommitComments", Codecs.stringList, true)
    val recentSourceComments = Pref("recentSourceComments", Codecs.stringList, true)
    val uploadComment = Pref("uploadComment", Codecs.string, true)
    val uploadSource = Pref("uploadSource", Codecs.string, true)
    val userDidPreviousUpload = Pref("userDidPreviousUpload", Codecs.bool, true)
    val uploadCountPerVersion = Pref("uploadCount", Codecs.int)

    // MapView
    val view_scale = Pref("view.scale", Codecs.double)
    val view_latitude = Pref("view.latitude", Codecs.double)
    val view_longitude = Pref("view.longitude", Codecs.double)
    val mapViewState = Pref("mapViewState", Codecs.int)
    val mapViewOverlays = Pref("mapViewOverlays", Codecs.int)
    val mapViewEnableBirdsEye = Pref("mapViewEnableBirdsEye", Codecs.bool)
    val mapViewEnableRotation = Pref("mapViewEnableRotation", Codecs.bool)
    val mapViewEnableBreadCrumb = Pref("mapViewEnableBreadCrumb", Codecs.bool)
    val mapViewEnableDataOverlay = Pref("mapViewEnableDataOverlay", Codecs.bool)
    val mapViewEnableTurnRestriction = Pref("mapViewEnableTurnRestriction", Codecs.bool)
    val automaticCacheManagement = Pref("automaticCacheManagement", Codecs.bool)
    val latestAerialCheckLatLon = Pref("LatestAerialCheckLatLon2", Codecs.doubleList)
    val latestOverlayCheckLatLon = Pref("LatestOverlayCheckLatLon", Codecs.doubleList)
    val maximizeFrameRate = Pref("maximizeFrameRate", Codecs.bool)

    // Nominatim
    val searchHistory = Pref("searchHistory", Codecs.stringList, true)

    // GPX
    val gpxRecordsTracksInBackground = Pref("GpxTrackBackgroundTracking", Codecs.bool)
    val gpxUploadedGpxTracks = Pref("GpxUploads", Codecs.numberMap)
    val gpxTracksExpireAfterDays = Pref("GpxTrackExpirationDays", Codecs.int)

    // GeoJSON
    val geoJsonFileList = Pref("GeoJsonFileList", Codecs.boolMap)
    val tileOverlaySelections = Pref("tileOverlaySelections", Codecs.stringList)
    val showModifiedObjectHalo = Pref("showModifiedObjectHalo", Codecs.bool)

    // Quest stuff
    val questTypeEnabledDict = Pref("QuestTypeEnabledDict", Codecs.boolMap, true)
    val questUserDefinedListV1 = Pref("QuestUserDefinedList", Codecs.data, true)
    val questUserDefinedListV2 = Pref("QuestUserDefinedList2", Codecs.data, true)

    // Panoramax
    val panoramaxPendingUploads = Pref("panoramax.pendingUploads", Codecs.data)

    // Tile Server List
    val lastImageryDownloadDate = Pref("lastImageryDownloadDate", Codecs.date)
    val customAerialList = Pref("AerialList", Codecs.dictList, true)
    val currentAerialSelection = Pref("AerialListSelection", Codecs.string)
    val recentAerialsList = Pref("AerialListRecentlyUsed", Codecs.stringList)

    // Basemap server
    val currentBasemapSelection = Pref("BasemapSelectionId", Codecs.string)

    // POI presets
    /** When false, brand/chain (NSI) presets are omitted from preset search and logo downloads. */
    val includeNSISuggestions = Pref("includeNSISuggestions", Codecs.bool, true)
    val userDefinedPresetKeys = Pref("userDefinedPresetKeys", Codecs.data, true)
    val userDefinedFeatures = Pref("userDefinedFeatures", Codecs.data, true)
    val preferredUnitsForKeys = Pref("preferredUnitsForKeys", Codecs.stringMap, true)

    // Stuff for most recent POI features
    val mostRecentTypesMaximum = Pref("mostRecentTypesMaximum", Codecs.int, true)
    val mostRecentTypes_point = Pref("mostRecentTypes.point", Codecs.stringList, true)
    val mostRecentTypes_line = Pref("mostRecentTypes.line", Codecs.stringList, true)
    val mostRecentTypes_area = Pref("mostRecentTypes.area", Codecs.stringList, true)
    val mostRecentTypes_vertex = Pref("mostRecentTypes.vertex", Codecs.stringList, true)
    val mostRecentTypes_relation = Pref("mostRecentTypes.relation", Codecs.stringList, true)

    // Editor filters
    val editor_enableObjectFilters = Pref("editor.enableObjectFilters", Codecs.bool)
    val editor_showLevel = Pref("editor.showLevel", Codecs.bool)
    val editor_showLevelRange = Pref("editor.showLevelRange", Codecs.string)
    val editor_showPoints = Pref("editor.showPoints", Codecs.bool)
    val editor_showTrafficRoads = Pref("editor.showTrafficRoads", Codecs.bool)
    val editor_showServiceRoads = Pref("editor.showServiceRoads", Codecs.bool)
    val editor_showPaths = Pref("editor.showPaths", Codecs.bool)
    val editor_showBuildings = Pref("editor.showBuildings", Codecs.bool)
    val editor_showLanduse = Pref("editor.showLanduse", Codecs.bool)
    val editor_showBoundaries = Pref("editor.showBoundaries", Codecs.bool)
    val editor_showWater = Pref("editor.showWater", Codecs.bool)
    val editor_showRail = Pref("editor.showRail", Codecs.bool)
    val editor_showPower = Pref("editor.showPower", Codecs.bool)
    val editor_showPastFuture = Pref("editor.showPastFuture", Codecs.bool)
    val editor_showOthers = Pref("editor.showOthers", Codecs.bool)

    fun mostRecentPrefFor(geom: app.kwi.osm.GEOMETRY): Pref<List<String>> = when (geom) {
        app.kwi.osm.GEOMETRY.AREA -> mostRecentTypes_area
        app.kwi.osm.GEOMETRY.VERTEX -> mostRecentTypes_vertex
        app.kwi.osm.GEOMETRY.LINE -> mostRecentTypes_line
        app.kwi.osm.GEOMETRY.POINT -> mostRecentTypes_point
        app.kwi.osm.GEOMETRY.RELATION -> mostRecentTypes_relation
    }

    /** Name Suggestion Index brand/chain presets in search (default on). */
    val includeNSISuggestionsEnabled: Boolean get() = includeNSISuggestions.value ?: true
}
