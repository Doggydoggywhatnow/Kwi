// Port of Shared/MapMarkers/*Marker.swift

package app.kwi.markers

import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmNote
import app.kwi.osm.OsmRelation
import app.kwi.osm.OsmTags
import app.kwi.quests.QuestProtocol
import app.kwi.util.LatLon
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicInteger

abstract class MapMarker(var latLon: LatLon) {
    /** A unique value identifying the marker's on-screen button */
    var buttonId: Int = nextButtonId.incrementAndGet()
        private set

    private var objectRef: WeakReference<OsmBaseObject>? = null
    var obj: OsmBaseObject?
        get() = objectRef?.get()
        set(v) {
            objectRef = v?.let { WeakReference(it) }
        }

    var ignorable: MapMarkerIgnoreListProtocol? = null

    abstract val markerIdentifier: String
    open val buttonLabel: String get() = "?"

    /** ARGB */
    open val buttonColor: Int get() = 0xFF0000FF.toInt()

    /** Whether the marker is drawn as a map pin (quests) rather than a small square */
    open val isPin: Boolean get() = false

    fun reuseButtonFrom(other: MapMarker) {
        buttonId = other.buttonId
    }

    companion object {
        private val nextButtonId = AtomicInteger(0)
    }
}

class OsmNoteMarker(val note: OsmNote) : MapMarker(note.latLon) {
    constructor(latLon: LatLon) : this(OsmNote(latLon))

    val noteId get() = note.noteId
    val status get() = note.status
    val comments get() = note.comments
    override val markerIdentifier get() = "note-$noteId"
    override val buttonLabel get() = "N"
    fun shouldHide() = status == "closed"
}

class FixmeMarker(obj: OsmBaseObject, @Suppress("UNUSED_PARAMETER") text: String) : MapMarker(obj.selectionPoint()) {
    val fixmeID = obj.extendedIdentifier

    init {
        this.obj = obj
    }

    override val markerIdentifier get() = "fixme-${fixmeID.type.string}${fixmeID.ident}"
    override val buttonLabel get() = "F"

    private val isRelationMember: Boolean
        get() {
            val o = obj ?: return false
            return o is OsmRelation || o.parentRelations.isNotEmpty()
        }

    override val buttonColor: Int get() = if (isRelationMember) 0xFF42BCF4.toInt() else 0xFF0000FF.toInt()

    fun shouldHide(): Boolean {
        val o = obj ?: return true
        return fixmeTag(o) == null
    }

    companion object {
        fun fixmeTag(o: OsmBaseObject): String? = o.tags.entries.firstOrNull { OsmTags.isFixme(it.key) }?.value
    }
}

class QuestMarker private constructor(
    override val markerIdentifier: String,
    val quest: QuestProtocol,
    o: OsmBaseObject,
) : MapMarker(o.selectionPoint()) {
    init {
        obj = o
    }

    override val buttonLabel get() = quest.label
    override val isPin get() = true

    companion object {
        fun create(o: OsmBaseObject, quest: QuestProtocol, ignorable: MapMarkerIgnoreListProtocol): QuestMarker? {
            val typeChar = when (o.osmType) {
                app.kwi.osm.OSM_TYPE.NODE -> "n"
                app.kwi.osm.OSM_TYPE.WAY -> "w"
                app.kwi.osm.OSM_TYPE.RELATION -> "r"
            }
            val ident = "quest-${quest.ident}-$typeChar${o.ident}"
            if (ignorable.shouldIgnore(ident)) return null
            return QuestMarker(ident, quest, o).also { it.ignorable = ignorable }
        }
    }
}

class GeoJsonMarker(latLon: LatLon, val description: String) : MapMarker(latLon) {
    override val markerIdentifier get() = "geojson-${latLon.lat},${latLon.lon}"
    override val buttonLabel get() = "G"
}

class WayPointMarker(latLon: LatLon, val description: String) : MapMarker(latLon) {
    override val markerIdentifier get() = "waypoint-${latLon.lat},${latLon.lon}"
    override val buttonLabel get() = "W"

    companion object {
        /** Strip simple HTML markup from GPX names/descriptions */
        fun plainText(html: String): String =
            if (html.contains('<') || html.contains('&')) {
                androidx.core.text.HtmlCompat.fromHtml(html, androidx.core.text.HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()
            } else {
                html
            }
    }
}
