// Port of Shared/OSMModels/OsmBaseObject.swift

package app.kwi.osm

import app.kwi.editor.RenderInfo
import app.kwi.map.MapTransform
import app.kwi.presets.AppEnvironment
import app.kwi.presets.PresetLanguages
import app.kwi.presets.PresetsDatabase
import app.kwi.util.LatLon
import app.kwi.util.MainThread
import app.kwi.util.NotificationService
import app.kwi.util.OSMPoint
import app.kwi.util.OSMRect
import app.kwi.util.UserPrefs
import app.kwi.util.tr
import app.kwi.util.trf
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Token that only OsmEditOperation.apply can create, so model mutations are funneled through undo. */
class EditToken internal constructor()

abstract class OsmBaseObject protected constructor(
    ident: OsmIdentifier,
    user: String,
    timestamp: String,
    version: Int,
    changeset: OsmIdentifier,
    uid: Int,
    tags: Map<String, String>,
    deleted: Boolean,
) {
    var ident: OsmIdentifier = ident
        private set
    var user: String = user
        private set
    var timestamp: String = if (timestamp == "") rfc3339DateFormatter().format(Date()) else timestamp
        private set
    var version: Int = version
        private set
    var changeset: OsmIdentifier = changeset
        private set
    var uid: Int = uid
        private set
    var visible: Boolean = true
        private set
    var mapData: OsmMapData? = null

    var isShown = TRISTATE.UNKNOWN

    var deleted: Boolean = deleted
        private set

    var tags: Map<String, String> = tags
        private set

    private var _renderInfo: RenderInfo? = null
    val renderInfo: RenderInfo
        get() {
            _renderInfo?.let { return it }
            val info = RenderInfo.forObject(this)
            _renderInfo = info
            return info
        }

    var isModified: Boolean = false
        private set

    val notificationService = NotificationService<OsmBaseObject>()

    val parentRelations: List<OsmRelation>
        get() = mapData?.parentRelations(extendedIdentifier) ?: emptyList()

    /** Restores persisted state when loading from an archive */
    internal fun restoreArchivedState(visible: Boolean, isModified: Boolean) {
        this.visible = visible
        this.isModified = isModified
    }

    val osmType: OSM_TYPE
        get() = when (this) {
            is OsmNode -> OSM_TYPE.NODE
            is OsmWay -> OSM_TYPE.WAY
            else -> OSM_TYPE.RELATION
        }

    val extendedIdentifier: OsmExtendedIdentifier get() = OsmExtendedIdentifier(osmType, ident)

    @Suppress("PropertyName")
    var _boundingBox: OSMRect? = null
    val boundingBox: OSMRect
        get() {
            if (_boundingBox == null) computeBoundingBox()
            return _boundingBox!!
        }

    /** Cached rendering data used by the editor layer (replaces CALayer list in iOS) */
    var shapeLayers: Any? = null

    override fun toString(): String {
        val sb = StringBuilder("id=$ident deleted=${if (deleted) "Yes" else "No"} isModified=$isModified")
        for ((k, v) in tags) sb.append("\n  '$k' = '$v'")
        return sb.toString()
    }

    fun hasInterestingTags(): Boolean = tags.keys.any { OsmTags.IsInterestingKey(it) }

    fun isCoastline(): Boolean {
        val natural = tags["natural"] ?: return false
        if (natural == "coastline") return this is OsmWay
        if (natural == "water") {
            if (this is OsmWay) return !this.isClosed()
            if (this is OsmRelation) return this.isMultipolygon()
        }
        return false
    }

    open fun isNode(): OsmNode? = null
    open fun isWay(): OsmWay? = null
    open fun isRelation(): OsmRelation? = null

    abstract fun computeBoundingBox()
    abstract fun distanceToLineSegment(latLon1: LatLon, latLon2: LatLon): Double

    /** Center point is the geometric center of an area (or an approximation to it) */
    abstract fun centerPoint(): LatLon

    /** Selection point is where to place the pushpin when the object is selected */
    abstract fun selectionPoint(): LatLon

    abstract fun latLonOnObject(target: LatLon): LatLon

    /** Returns a path in map coordinates (scaled by PATH_SCALING), relative to refPoint */
    fun linePathForObject(): Pair<OsmPath, OSMPoint>? {
        val wayList: List<OsmWay> = when (this) {
            is OsmWay -> listOf(this)
            is OsmRelation -> this.waysInMultipolygon()
            else -> return null
        }
        val builder = OsmPathBuilder()
        var initial = OSMPoint(0.0, 0.0)
        var haveInitial = false
        for (way in wayList) {
            var first = true
            for (node in way.nodes) {
                var pt = MapTransform.mapPoint(node.latLon)
                if (pt.x.isInfinite()) break
                if (!haveInitial) {
                    initial = pt
                    haveInitial = true
                }
                pt = OSMPoint((pt.x - initial.x) * PATH_SCALING, (pt.y - initial.y) * PATH_SCALING)
                if (first) {
                    builder.moveTo(pt)
                    first = false
                } else {
                    builder.lineTo(pt)
                }
            }
        }
        if (!haveInitial) return null
        val path = builder.build()
        val bbox = path.boundingBox
        if (bbox.origin.x.isInfinite()) return null
        val path2 = path.translated(-bbox.origin.x, -bbox.origin.y)
        val refPoint = OSMPoint(
            initial.x + bbox.origin.x / PATH_SCALING,
            initial.y + bbox.origin.y / PATH_SCALING,
        )
        return Pair(path2, refPoint)
    }

    /** suitable for drawing polygon areas with holes, etc. */
    open fun shapePathForObject(): Pair<OsmPath, OSMPoint>? = null

    fun dateForTimestamp(): Date = try {
        rfc3339DateFormatter().parse(timestamp) ?: Date()
    } catch (e: Exception) {
        Date()
    }

    /** Invalidates all cached rendering state for this object. */
    open fun clearCachedProperties() {
        _renderInfo = null
        isShown = TRISTATE.UNKNOWN
        _boundingBox = null
        _geometry = null
        shapeLayers = null
        // need to do this async because changes won't have been applied to the object yet
        scheduleChangeNotification(this)
    }

    /** Sets isModified and clears cached rendering state if the value changed. Called by MyUndoManager. */
    fun setModified(value: Boolean) {
        if (isModified == value) return
        isModified = value
        clearCachedProperties()
    }

    /** Resets isModified to false after a successful upload. */
    fun resetModified() {
        isModified = false
        clearServerCopy()
        clearCachedProperties()
    }

    // MARK: Server copy

    /** Called by MyUndoManager before an edit is applied */
    abstract fun captureServerCopy()
    abstract fun clearServerCopy()

    // MARK: Update properties with refreshed data from server

    fun serverUpdate(ident: OsmIdentifier, version: Int, changeset: OsmIdentifier, user: String, timestamp: Date) {
        this.ident = ident
        this.version = version
        this.changeset = changeset
        this.user = user
        this.timestamp = rfc3339DateFormatter().format(timestamp)
    }

    /** Replace the server-visible fields with a newer version from the server. */
    protected fun <Body> serverUpdateHeader(data: OsmServerObject<Body>) {
        tags = data.tags
        user = data.user
        timestamp = data.timestamp
        version = data.version
        changeset = data.changeset
        uid = data.uid
        clearCachedProperties()
    }

    fun setDeleted(deleted: Boolean, @Suppress("UNUSED_PARAMETER") token: EditToken) {
        this.deleted = deleted
    }

    fun setTags(tags: Map<String, String>, @Suppress("UNUSED_PARAMETER") token: EditToken) {
        this.tags = tags
    }

    /** get all keys that contain another part, like "restriction:conditional" */
    fun extendedKeys(forKey: String): List<String> =
        tags.keys.filter { it.startsWith(forKey) && it.length > forKey.length && it[forKey.length] == ':' }

    abstract fun nodeSet(): Set<OsmNode>

    fun overlapsBox(box: OSMRect): Boolean = boundingBox.intersectsRect(box)

    private enum class Uses { NAME, REF }

    fun givenName(): String? {
        var preferredLocale = PresetLanguages.preferredLanguageCode()
        tags["name:$preferredLocale"]?.let { return it }
        while (true) {
            val index = preferredLocale.lastIndexOf('-')
            if (index < 0) break
            preferredLocale = preferredLocale.substring(0, index)
            tags["name:$preferredLocale"]?.let { return it }
        }
        tags["name"]?.let { return it }
        tags["name:en"]?.let { return it }
        tags.entries.firstOrNull { (k, _) ->
            k.startsWith("name:") && isLanguageCode(k.substring(5))
        }?.let { return it.value }
        if (this is OsmWay) {
            val highway = tags["highway"]
            if (highway != null && givenNameHighwayTypes[highway] == Uses.REF) {
                tags["ref"]?.let { return it }
            }
        }
        tags["brand"]?.let { return it }
        val countryCode = AppEnvironment.currentRegion.country
        val format = PresetsDatabase.shared.addressFormat(countryCode)
        format.formattedStreetAddress(tags)?.let { return it }
        return null
    }

    private fun featureName(details: Boolean): String {
        val location = AppEnvironment.currentRegion
        val feature = PresetsDatabase.shared.presetFeatureMatching(
            tags = tags, geometry = geometry(), location = location, includeNSI = true,
        )
        if (feature != null && !feature.isGeneric()) {
            if (feature.nsiSuggestion && feature.friendlyName() == givenName()) {
                feature.summary()?.let { return it }
            }
            return feature.friendlyName()
        }

        if (this is OsmRelation) {
            var restriction = tags["restriction"]
            if (restriction == null) {
                val a = extendedKeys("restriction")
                a.lastOrNull()?.let { restriction = tags[it] }
            }
            val r = restriction
            if (r != null) {
                if (r.startsWith("no_left_turn")) return tr("No Left Turn restriction")
                if (r.startsWith("no_right_turn")) return tr("No Right Turn restriction")
                if (r.startsWith("no_straight_on")) return tr("No Straight On restriction")
                if (r.startsWith("only_left_turn")) return tr("Only Left Turn restriction")
                if (r.startsWith("only_right_turn")) return tr("Only Right Turn restriction")
                if (r.startsWith("only_straight_on")) return tr("Only Straight On restriction")
                if (r.startsWith("no_u_turn")) return tr("No U-Turn restriction")
                return trf("Restriction: %@", r)
            } else {
                val type = tags["type"] ?: "<>"
                return trf("Relation: %@", type)
            }
        }

        val featureKeys = PresetsDatabase.shared.allFeatureKeys()
        for ((key, value) in tags) {
            if (featureKeys.contains(key)) return "$key = $value"
        }
        for (key in listOf("addr:housename", "addr:housenumber")) {
            tags[key]?.let { return "$key = $it" }
        }
        for ((key, value) in tags) {
            if (OsmTags.IsInterestingKey(key)) return "$key = $value"
        }

        isNode()?.let { node ->
            if (node.wayCount > 0) {
                return if (details) trf("node %@ (in way)", "$ident") else tr("(node in way)")
            }
            return if (details) trf("node %@", "$ident") else tr("(node)")
        }
        if (isWay() != null) {
            return if (details) trf("way %@", "$ident") else tr("(way)")
        }
        if (isRelation() != null) {
            val type = tags["type"]
            if (type != null) {
                val name = tags[type]
                return if (name != null) "$type ($name)" else trf("%@ (relation)", type)
            }
            return trf("(relation %@)", "$ident")
        }
        return tr("other object")
    }

    fun friendlyDescription(): String = givenName() ?: featureName(details = false)
    fun friendlyDescriptionWithDetails(): String = givenName() ?: featureName(details = true)
    fun friendlyDescriptionWithFeature(): Pair<String?, String> = Pair(givenName(), featureName(details = false))

    private fun computeGeometry(): GEOMETRY {
        isWay()?.let { return if (it.isArea()) GEOMETRY.AREA else GEOMETRY.LINE }
        isNode()?.let { return if (it.wayCount > 0) GEOMETRY.VERTEX else GEOMETRY.POINT }
        isRelation()?.let { return if (it.isMultipolygon()) GEOMETRY.AREA else GEOMETRY.RELATION }
        throw IllegalStateException()
    }

    @Suppress("PropertyName")
    var _geometry: GEOMETRY? = null
    fun geometry(): GEOMETRY {
        if (_geometry == null) _geometry = computeGeometry()
        return _geometry!!
    }

    fun geometryName(): String = geometry().rawValue

    /** Returns the building height in meters if this object has a "building" tag, otherwise null. */
    fun buildingHeight(): Double? {
        if (tags["building"] == null) return null
        val value = tags["height"]
        if (value != null) {
            val m = Regex("^\\s*([-+]?[0-9]*\\.?[0-9]+(?:[eE][-+]?[0-9]+)?)\\s*(.*)$").find(value)
            if (m != null) {
                val v1 = m.groupValues[1].toDouble()
                val rest = m.groupValues[2]
                if (rest.startsWith("'")) {
                    val m2 = Regex("^'\\s*([-+]?[0-9]*\\.?[0-9]+)?").find(rest)
                    val v2 = m2?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                    return (v1 * 12 + v2) * 0.0254
                } else if (rest.startsWith("ft")) {
                    return v1 * 0.3048
                } else if (rest.startsWith("yd")) {
                    return v1 * 0.9144
                }
            }
            return 0.0
        } else {
            var levels = tags["building:levels"]?.toDoubleOrNull() ?: 0.0
            if (levels == 0.0) levels = 1.0
            return 3 * levels
        }
    }

    companion object {
        // Objects whose change notification is pending. Clearing the caches of a whole download
        // touches thousands of objects; one main-thread post for all of them keeps the queue free
        // for touch input, instead of one post per object.
        private val pendingNotifications = LinkedHashSet<OsmBaseObject>()
        private var notificationScheduled = false

        private fun scheduleChangeNotification(obj: OsmBaseObject) {
            synchronized(pendingNotifications) {
                pendingNotifications.add(obj)
                if (notificationScheduled) return
                notificationScheduled = true
            }
            MainThread.async {
                val list = synchronized(pendingNotifications) {
                    notificationScheduled = false
                    pendingNotifications.toList().also { pendingNotifications.clear() }
                }
                for (o in list) o.notificationService.notify(o)
            }
        }

        private val givenNameHighwayTypes = mapOf(
            "motorway" to Uses.REF,
            "trunk" to Uses.REF,
            "primary" to Uses.REF,
            "secondary" to Uses.REF,
            "tertiary" to Uses.REF,
            "unclassified" to Uses.NAME,
            "residential" to Uses.NAME,
            "road" to Uses.NAME,
            "living_street" to Uses.NAME,
        )

        private val isoLanguageCodes: Set<String> by lazy {
            Locale.getISOLanguages().toSet() + setOf("zh", "yue", "nan", "hak", "gsw", "ast", "sco")
        }

        /** True if code is a language/locale code (e.g. "en", "zh-Hans") rather than e.g. "etymology" */
        fun isLanguageCode(code: String): Boolean {
            val base = code.substringBefore('-')
            return isoLanguageCodes.contains(base)
        }

        private var _nextUnusedIdentifier: Long? = null
        fun nextUnusedIdentifier(): Long {
            val current = _nextUnusedIdentifier ?: (UserPrefs.shared.nextUnusedIdentifier.value ?: 0L)
            val next = current - 1
            _nextUnusedIdentifier = next
            UserPrefs.shared.nextUnusedIdentifier.value = next
            return next
        }

        private val formatter = ThreadLocal.withInitial {
            SimpleDateFormat("yyyy'-'MM'-'dd'T'HH':'mm':'ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
        }

        fun rfc3339DateFormatter(): SimpleDateFormat = formatter.get()!!
    }
}
