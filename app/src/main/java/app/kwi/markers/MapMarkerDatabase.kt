// Port of Shared/MapMarkers/MapMarkerIgnoreList.swift and MapMarkerDatabase.swift

package app.kwi.markers

import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmMapData
import app.kwi.osm.OsmNote
import app.kwi.osm.MapViewProgress
import app.kwi.quests.QuestProtocol
import app.kwi.util.ArchivePath
import app.kwi.util.LatLon
import app.kwi.util.MainThread
import app.kwi.util.OSMPoint
import app.kwi.util.OSMRect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

sealed class MapMarkerIgnoreReason {
    object userRequest : MapMarkerIgnoreReason()
    class userRequestUntil(val date: Long) : MapMarkerIgnoreReason()
}

interface MapMarkerIgnoreListProtocol {
    fun shouldIgnore(ident: String): Boolean
    fun shouldIgnore(marker: MapMarker): Boolean
    fun ignore(marker: MapMarker, reason: MapMarkerIgnoreReason)
}

class MapMarkerIgnoreList : MapMarkerIgnoreListProtocol {
    private val ignoreList = HashMap<String, MapMarkerIgnoreReason>()

    init {
        try {
            val file = ArchivePath.MapMarkerIgnoreList.file()
            if (file.exists()) {
                val json = JSONObject(file.readText())
                val now = System.currentTimeMillis()
                for (k in json.keys()) {
                    val v = json.get(k)
                    if (v is Number) {
                        if (v.toLong() > now) ignoreList[k] = MapMarkerIgnoreReason.userRequestUntil(v.toLong())
                    } else {
                        ignoreList[k] = MapMarkerIgnoreReason.userRequest
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    override fun shouldIgnore(ident: String) = ignoreList.containsKey(ident)
    override fun shouldIgnore(marker: MapMarker) = shouldIgnore(marker.markerIdentifier)

    override fun ignore(marker: MapMarker, reason: MapMarkerIgnoreReason) {
        ignoreList[marker.markerIdentifier] = reason
        write()
    }

    private fun write() {
        try {
            val json = JSONObject()
            for ((k, v) in ignoreList) {
                when (v) {
                    is MapMarkerIgnoreReason.userRequest -> json.put(k, true)
                    is MapMarkerIgnoreReason.userRequestUntil -> json.put(k, v.date)
                }
            }
            ArchivePath.MapMarkerIgnoreList.file().writeText(json.toString())
        } catch (e: Exception) {
            println("$e")
        }
    }
}

/** Data sources owned by other modules */
object MapMarkerSources {
    /** Quests that apply to an object */
    var questsForObject: (OsmBaseObject) -> List<QuestProtocol> = { emptyList() }

    /** GPX waypoints: location, name, description */
    var gpxWaypoints: () -> List<Triple<LatLon, String, String>> = { emptyList() }

    /** Point features of visible GeoJSON overlays: location and pretty-printed properties */
    var geojsonPoints: () -> List<Pair<LatLon, String>> = { emptyList() }
}

class MapMarkerDatabase : MapMarkerIgnoreListProtocol {
    object Set {
        const val notes = 1 shl 0
        const val fixme = 1 shl 1
        const val quest = 1 shl 2
        const val gpx = 1 shl 3
        const val geojson = 1 shl 4
    }

    private var pendingUpdate: Job? = null
    private val markerForIdentifier = LinkedHashMap<String, MapMarker>()
    private val ignoreList = MapMarkerIgnoreList()
    var progress: MapViewProgress? = null

    /** Whether quests/notes overlays are enabled (from the main view state) */
    var questsEnabled: () -> Boolean = { false }
    var notesEnabled: () -> Boolean = { false }

    val allMapMarkers: List<MapMarker> get() = markerForIdentifier.values.toList()

    fun removeAll() {
        pendingUpdate?.cancel()
        markerForIdentifier.clear()
    }

    fun refreshMarkersFor(o: OsmBaseObject): List<MapMarker> {
        markerForIdentifier.entries.removeAll { it.value.obj === o }
        if (o.deleted) return emptyList()
        val list = ArrayList<MapMarker>()
        if (questsEnabled()) {
            for (quest in MapMarkerSources.questsForObject(o)) {
                QuestMarker.create(o, quest, this)?.let {
                    addOrUpdate(it)
                    list.add(it)
                }
            }
        }
        if (notesEnabled()) {
            FixmeMarker.fixmeTag(o)?.let {
                val m = FixmeMarker(o, it)
                addOrUpdate(m)
                list.add(m)
            }
        }
        return list
    }

    override fun shouldIgnore(ident: String) = ignoreList.shouldIgnore(ident)
    override fun shouldIgnore(marker: MapMarker) = ignoreList.shouldIgnore(marker)
    override fun ignore(marker: MapMarker, reason: MapMarkerIgnoreReason) {
        markerForIdentifier.remove(marker.markerIdentifier)
        ignoreList.ignore(marker, reason)
    }

    fun addOrUpdate(marker: MapMarker) {
        markerForIdentifier[marker.markerIdentifier]?.let { marker.reuseButtonFrom(it) }
        markerForIdentifier[marker.markerIdentifier] = marker
    }

    fun removeMarkers(predicate: (MapMarker) -> Boolean) {
        markerForIdentifier.entries.removeAll { predicate(it.value) }
    }

    private suspend fun updateMarkers(box: OSMRect, mapData: OsmMapData, including: Int, isLargeArea: Boolean) {
        if (including and Set.fixme != 0 && !isLargeArea) {
            removeMarkers { it is FixmeMarker && (it.obj == null || it.shouldHide()) }
            mapData.enumerateObjects(box) { o ->
                FixmeMarker.fixmeTag(o)?.let { addOrUpdate(FixmeMarker(o, it)) }
            }
        } else {
            removeMarkers { it is FixmeMarker }
        }
        if (including and Set.quest != 0 && !isLargeArea) {
            removeMarkers { it is QuestMarker && it.obj == null }
            mapData.enumerateObjects(box) { o ->
                for (quest in MapMarkerSources.questsForObject(o)) {
                    QuestMarker.create(o, quest, this)?.let { addOrUpdate(it) }
                }
            }
        } else {
            removeMarkers { it is QuestMarker }
        }
        if (including and Set.gpx != 0) {
            if (including == Set.gpx) removeMarkers { it is WayPointMarker }
            for ((latLon, name, desc) in MapMarkerSources.gpxWaypoints()) {
                val message = listOf(WayPointMarker.plainText(name), WayPointMarker.plainText(desc)).filter { it.isNotEmpty() }.joinToString("\n\n")
                addOrUpdate(WayPointMarker(latLon, message))
            }
        } else {
            removeMarkers { it is WayPointMarker }
        }
        if (including and Set.geojson != 0) {
            for ((latLon, props) in MapMarkerSources.geojsonPoints()) {
                if (box.containsPoint(OSMPoint(latLon.lon, latLon.lat))) addOrUpdate(GeoJsonMarker(latLon, props))
            }
        } else {
            removeMarkers { it is GeoJsonMarker }
        }
        if (including and Set.notes != 0 && !isLargeArea) {
            removeMarkers { (it as? OsmNoteMarker)?.shouldHide() ?: false }
            progress?.progressIncrement(1)
            try {
                for (note in OsmNote.download(box)) addOrUpdate(OsmNoteMarker(note))
            } finally {
                progress?.progressDecrement()
            }
        } else {
            removeMarkers { it is OsmNoteMarker }
        }
    }

    fun updateRegion(delaySeconds: Double, box: () -> OSMRect, mapData: OsmMapData, including: Int, completion: () -> Unit) {
        pendingUpdate?.cancel()
        pendingUpdate = CoroutineScope(Dispatchers.Main).launch {
            delay(((delaySeconds + 0.25) * 1000).toLong())
            val bbox = box()
            val isLargeArea = bbox.size.width * bbox.size.height > 0.25
            updateMarkers(bbox, mapData, including, isLargeArea)
            completion()
        }
    }

    fun mapMarker(buttonId: Int): MapMarker? = markerForIdentifier.values.firstOrNull { it.buttonId == buttonId }

    @Suppress("unused")
    private fun onMain(block: () -> Unit) = MainThread.run(block)
}
