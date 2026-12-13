// Port of Shared/OSMModels/OsmNode.swift

package app.kwi.osm

import app.kwi.util.LatLon
import app.kwi.util.MetersPerDegreeAt
import app.kwi.util.OSMPoint
import app.kwi.util.OSMRect
import app.kwi.util.OSMSize

class OsmNode(
    version: Int,
    changeset: Long,
    user: String,
    uid: Int,
    ident: Long,
    timestamp: String,
    tags: Map<String, String>,
    latLon: LatLon = LatLon.zero,
    deleted: Boolean = false,
) : OsmBaseObject(ident, user, timestamp, version, changeset, uid, tags, deleted) {

    var latLon: LatLon = latLon
        private set

    /** The last state received from the server, kept only while the object has local edits */
    var serverObject: OsmServerNode? = null
        internal set

    var wayCount: Int = 0
        set(value) {
            field = value
            // a node is drawn differently depending on whether it belongs to a way
            clearCachedProperties()
        }

    /** temporarily used during turn restriction processing */
    var turnRestrictionParentWay: OsmWay? = null

    constructor(data: OsmServerNode) : this(
        data.version, data.changeset, data.user, data.uid, data.ident, data.timestamp, data.tags, data.latLon,
    )

    override fun toString() = "OsmNode (${latLon.lon},${latLon.lat}) ${super.toString()}"

    override fun isNode(): OsmNode = this

    fun location(): OSMPoint = OSMPoint(latLon)

    override fun centerPoint(): LatLon = latLon
    override fun selectionPoint(): LatLon = latLon
    override fun latLonOnObject(target: LatLon): LatLon = latLon

    fun isBetter(toKeepThan: OsmNode): Boolean {
        if ((ident > 0) == (toKeepThan.ident > 0)) {
            return tags.size > toKeepThan.tags.size
        }
        return ident > 0
    }

    override fun nodeSet(): Set<OsmNode> = setOf(this)

    override fun computeBoundingBox() {
        _boundingBox = if (latLon.lon != 0.0 || latLon.lat != 0.0) {
            OSMRect(OSMPoint(latLon), OSMSize.zero)
        } else {
            // object at null island
            OSMRect(OSMPoint(java.lang.Double.MIN_NORMAL, latLon.lat), OSMSize.zero)
        }
    }

    override fun distanceToLineSegment(latLon1: LatLon, latLon2: LatLon): Double {
        val mpd = MetersPerDegreeAt(latLon.lat)
        val p0 = OSMPoint(latLon.lon * mpd.x, latLon.lat * mpd.y)
        val p1 = OSMPoint(latLon1.lon * mpd.x, latLon1.lat * mpd.y)
        val p2 = OSMPoint(latLon2.lon * mpd.x, latLon2.lat * mpd.y)
        return p0.distanceToLineSegment(p1, p2)
    }

    fun setLatLon(latLon: LatLon, @Suppress("UNUSED_PARAMETER") token: EditToken) {
        this.latLon = latLon
        clearCachedProperties()
    }

    fun serverUpdate(data: OsmServerNode) {
        serverUpdateHeader(data)
        latLon = data.latLon
        serverObject = null
    }

    override fun captureServerCopy() {
        if (ident > 0 && serverObject == null) serverObject = OsmServerNode(this)
    }

    override fun clearServerCopy() {
        serverObject = null
    }

    companion object {
        fun userCreated(userName: String, latLon: LatLon): OsmNode {
            val ident = nextUnusedIdentifier()
            return OsmNode(1, 0, userName, 0, ident, "", emptyMap(), latLon, deleted = true)
        }
    }
}
