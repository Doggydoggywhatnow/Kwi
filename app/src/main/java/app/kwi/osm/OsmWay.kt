// Port of Shared/OSMModels/OsmWay.swift

package app.kwi.osm

import app.kwi.map.MapTransform
import app.kwi.presets.PresetArea
import app.kwi.util.AreaInSquareMeters
import app.kwi.util.LatLon
import app.kwi.util.LineSegmentsIntersect
import app.kwi.util.MagSquared
import app.kwi.util.OSMPoint
import app.kwi.util.OSMRect
import app.kwi.util.OSMSize

class OsmWay(
    version: Int,
    changeset: Long,
    user: String,
    uid: Int,
    ident: Long,
    timestamp: String,
    tags: Map<String, String>,
    nodeRefs: List<OsmIdentifier> = emptyList(),
    deleted: Boolean = false,
) : OsmBaseObject(ident, user, timestamp, version, changeset, uid, tags, deleted) {

    /** only used during construction */
    var nodeRefs: List<OsmIdentifier>? = if (nodeRefs.isEmpty()) null else nodeRefs

    private val _nodes = ArrayList<OsmNode>()
    val nodes: List<OsmNode> get() = _nodes

    /** The last state received from the server, kept only while the object has local edits */
    var serverObject: OsmServerWay? = null
        internal set

    constructor(data: OsmServerWay) : this(
        data.version, data.changeset, data.user, data.uid, data.ident, data.timestamp, data.tags, data.nodeRefs,
    )

    override fun toString() = "OsmWay ${super.toString()}"

    fun nodeRefCount() = nodeRefs?.size ?: 0

    override fun isWay(): OsmWay = this

    fun resolveToMapData(mapData: OsmMapData) {
        val refs = nodeRefs ?: throw OsmMapData.Error.osmWayResolveToMapDataFoundNilNodeRefs
        check(_nodes.isEmpty())
        // look up everything before changing anything, so a failure has no side effects
        val list = refs.map { ref ->
            mapData.nodes[ref] ?: throw OsmMapData.Error.osmWayResolveToMapDataCouldntFindNodeRef
        }
        _nodes.addAll(list)
        for (node in _nodes) node.wayCount += 1
        nodeRefs = null
    }

    /** Used when restoring from an archive */
    internal fun setNodesForArchive(list: List<OsmNode>) {
        _nodes.clear()
        _nodes.addAll(list)
        for (node in list) node.wayCount += 1
    }

    fun removeNodeAtIndex(index: Int, @Suppress("UNUSED_PARAMETER") token: EditToken) {
        val node = _nodes.removeAt(index)
        node.wayCount -= 1
        computeBoundingBox()
    }

    fun addNode(node: OsmNode, atIndex: Int, @Suppress("UNUSED_PARAMETER") token: EditToken) {
        _nodes.add(atIndex, node)
        node.wayCount += 1
        computeBoundingBox()
    }

    /** After calling this the caller must call resolveToMapData() to rebuild nodes */
    fun serverUpdate(data: OsmServerWay) {
        serverUpdateHeader(data)
        for (node in _nodes) node.wayCount -= 1
        _nodes.clear()
        nodeRefs = data.nodeRefs
        serverObject = null
    }

    override fun captureServerCopy() {
        if (ident > 0 && serverObject == null) serverObject = OsmServerWay(this)
    }

    override fun clearServerCopy() {
        serverObject = null
    }

    fun isArea(): Boolean = PresetArea.shared.isArea(this)

    fun isClosed(): Boolean = _nodes.size > 2 && _nodes[0] === _nodes.last()

    fun computeIsOneWay(): ONEWAY {
        val oneWayVal = tags["oneway"]
        if (oneWayVal != null) {
            if (oneWayVal == "yes" || oneWayVal == "1") return ONEWAY.FORWARD
            if (oneWayVal == "no" || oneWayVal == "0") return ONEWAY.NONE
            if (oneWayVal == "-1") return ONEWAY.BACKWARD
        }
        for ((tag, value) in tags) {
            val valueDict = computeIsOneWayOneWayTags[tag]
            if (valueDict != null && valueDict.contains(value)) return ONEWAY.FORWARD
        }
        return ONEWAY.NONE
    }

    fun sharesNodes(way: OsmWay): Boolean {
        if (_nodes.size * way.nodes.size < 100) {
            return way.nodes.any { n -> _nodes.any { it === n } }
        }
        val set2 = _nodes.toHashSet()
        return way.nodes.any { set2.contains(it) }
    }

    fun isMultipolygonMember(): Boolean =
        parentRelations.any { it.isMultipolygon() && it.tags.isNotEmpty() }

    fun isSimpleMultipolygonOuterMember(): Boolean {
        val parents = parentRelations
        if (parents.size != 1) return false
        val parent = parents[0]
        if (!parent.isMultipolygon()) return false
        for (member in parent.members) {
            if (member.obj === this) {
                if (member.role != "outer") return false
            } else {
                if (member.role == null || member.role == "outer") return false
            }
        }
        return true
    }

    fun isSelfIntersection(node: OsmNode): Boolean {
        if (_nodes.size < 3) return false
        val first = _nodes.indexOfFirst { it === node }
        if (first < 0 || first + 1 >= _nodes.size) return false
        return _nodes.subList(first + 1, _nodes.size).any { it === node }
    }

    fun needsNoNameHighlight(): Boolean {
        when (tags["highway"]) {
            null, "bridleway", "footway", "path", "pedestrian", "proposed", "service", "steps", "track" -> return false
        }
        if (givenName() != null) return false
        if (tags["noname"] == "yes") return false
        return true
    }

    override fun clearCachedProperties() {
        _isOneWay = null
        super.clearCachedProperties()
    }

    private var _isOneWay: ONEWAY? = null
    val isOneWay: ONEWAY
        get() {
            if (_isOneWay == null) _isOneWay = computeIsOneWay()
            return _isOneWay!!
        }

    /** True when the way is one-way for general traffic but cyclists may use the opposite direction. */
    fun allowsBicycleContraflow(): Boolean {
        if (isOneWay == ONEWAY.NONE) return false
        return tags["oneway:bicycle"] == "no"
    }

    /** return the point on the way closest to the supplied point */
    override fun latLonOnObject(target: LatLon): LatLon {
        when (_nodes.size) {
            0 -> return target
            1 -> return _nodes.last().latLon
        }
        val t = OSMPoint(target)
        var bestPoint = OSMPoint(0.0, 0.0)
        var bestDist = Double.MAX_VALUE
        for (i in 1 until _nodes.size) {
            val p1 = _nodes[i - 1].location()
            val p2 = _nodes[i].location()
            val linePoint = t.nearestPointOnLineSegment(p1, p2)
            val dist = MagSquared(linePoint - t)
            if (dist < bestDist) {
                bestDist = dist
                bestPoint = linePoint
            }
        }
        return LatLon(bestPoint)
    }

    override fun distanceToLineSegment(latLon1: LatLon, latLon2: LatLon): Double {
        if (_nodes.size == 1) return _nodes.last().distanceToLineSegment(latLon1, latLon2)
        var dist = 1_000000.0
        var prevNode: OsmNode? = null
        val p1 = OSMPoint(latLon1)
        val p2 = OSMPoint(latLon2)
        for (node in _nodes) {
            if (prevNode != null && LineSegmentsIntersect(prevNode.location(), node.location(), p1, p2)) {
                return 0.0
            }
            val d = node.distanceToLineSegment(latLon1, latLon2)
            if (d < dist) dist = d
            prevNode = node
        }
        return dist
    }

    override fun nodeSet(): Set<OsmNode> = _nodes.toHashSet()

    override fun computeBoundingBox() {
        if (_nodes.isEmpty()) {
            _boundingBox = OSMRect.zero
            return
        }
        val first = _nodes[0].location()
        var minX = first.x
        var maxX = first.x
        var minY = first.y
        var maxY = first.y
        for (i in 1 until _nodes.size) {
            val loc = _nodes[i].location()
            if (loc.y < minY) minY = loc.y
            if (loc.x < minX) minX = loc.x
            if (loc.y > maxY) maxY = loc.y
            if (loc.x > maxX) maxX = loc.x
        }
        _boundingBox = OSMRect(OSMPoint(minX, minY), OSMSize(maxX - minX, maxY - minY))
    }

    override fun centerPoint(): LatLon {
        if (isClosed()) {
            var sum = 0.0
            var sumX = 0.0
            var sumY = 0.0
            val offset = _nodes.first().location()
            var previous = OSMPoint(0.0, 0.0)
            for (i in 1 until _nodes.size) {
                val node = _nodes[i]
                val current = OSMPoint(node.latLon.lon - offset.x, node.latLon.lat - offset.y)
                val partialSum = previous.x * current.y - previous.y * current.x
                sum += partialSum
                sumX += (previous.x + current.x) * partialSum
                sumY += (previous.y + current.y) * partialSum
                previous = current
            }
            val area = sum / 2
            if (area == 0.0) {
                val rc = boundingBox
                return LatLon(rc.origin.x + rc.size.width / 2, rc.origin.y + rc.size.height / 2)
            }
            return LatLon(sumX / 6 / area + offset.x, sumY / 6 / area + offset.y)
        }
        val n = _nodes.size
        return when {
            n > 2 -> {
                var sumX = 0.0
                var sumY = 0.0
                for (node in _nodes) {
                    sumX += node.latLon.lon
                    sumY += node.latLon.lat
                }
                LatLon(sumX / n, sumY / n)
            }
            n == 2 -> LatLon(
                (_nodes[0].latLon.lon + _nodes[1].latLon.lon) / 2,
                (_nodes[0].latLon.lat + _nodes[1].latLon.lat) / 2,
            )
            n == 1 -> _nodes[0].latLon
            else -> LatLon.zero
        }
    }

    fun lengthInMeters(): Double {
        var len = 0.0
        for (i in 1 until _nodes.size) len += _nodes[i].latLon.greatCircleDistance(_nodes[i - 1].latLon)
        return len
    }

    fun areaInSquareMeters(): Double? = AreaInSquareMeters(_nodes.map { it.latLon })

    /** pick a point close to the center of the way */
    override fun selectionPoint(): LatLon = when (_nodes.size) {
        0 -> LatLon.zero
        1 -> _nodes[0].latLon
        else -> LatLon(
            lon = (_nodes[0].latLon.lon + _nodes[1].latLon.lon) / 2,
            lat = (_nodes[0].latLon.lat + _nodes[1].latLon.lat) / 2,
        )
    }

    fun isClockwise(): Boolean = isClockwiseArrayOfNodes(_nodes)

    override fun shapePathForObject(): Pair<OsmPath, OSMPoint>? = shapePath(_nodes, isClockwise())

    fun hasDuplicatedNode(): Boolean {
        var prev: OsmNode? = null
        for (node in _nodes) {
            if (node === prev) return true
            prev = node
        }
        return false
    }

    fun connectsTo(way: OsmWay): OsmNode? {
        if (_nodes.isNotEmpty() && way.nodes.isNotEmpty()) {
            if (_nodes[0] === way.nodes[0] || _nodes[0] === way.nodes.last()) return _nodes[0]
            if (_nodes.last() === way.nodes[0] || _nodes.last() === way.nodes.last()) return _nodes.last()
        }
        return null
    }

    fun segmentClosestToPoint(point: LatLon): Int {
        val p = OSMPoint(point)
        var best = -1
        var bestDist = 100_000000.0
        for (index in 0 until _nodes.size - 1) {
            val dist = p.distanceToLineSegment(_nodes[index].location(), _nodes[index + 1].location())
            if (dist < bestDist) {
                bestDist = dist
                best = index
            }
        }
        return best
    }

    companion object {
        val computeIsOneWayOneWayTags: Map<String, Set<String>> = mapOf(
            "aerialway" to setOf("chair_lift", "mixed_lift", "t-bar", "j-bar", "platter", "rope_tow", "magic_carpet", "yes"),
            "barrier" to setOf("retaining_wall"),
            "highway" to setOf("motorway", "motorway_link", "steps"),
            "junction" to setOf("roundabout"),
            "man_made" to setOf("piste:halfpipe", "embankment"),
            "natural" to setOf("cliff", "coastline"),
            "piste:type" to setOf("downhill", "sled", "yes"),
            "waterway" to setOf("brook", "canal", "ditch", "drain", "fairway", "river", "stream", "weir"),
        )

        fun isClockwiseArrayOfNodes(nodes: List<OsmNode>): Boolean {
            if (nodes.size < 4 || nodes[0] !== nodes.last()) return false
            var sum = 0.0
            val offset = nodes.first().location()
            var previous = OSMPoint(0.0, 0.0)
            for (i in 1 until nodes.size) {
                val current = nodes[i].location() - offset
                sum += previous.x * current.y - previous.y * current.x
                previous = current
            }
            return sum >= 0
        }

        fun shapePath(nodes: List<OsmNode>, forward: Boolean): Pair<OsmPath, OSMPoint>? {
            if (nodes.isEmpty() || nodes[0] !== nodes.last()) return null
            val builder = OsmPathBuilder()
            var refPoint = OSMPoint.zero
            var first = true
            for (n in if (forward) nodes else nodes.asReversed()) {
                val pt = MapTransform.mapPoint(n.latLon)
                if (first) {
                    first = false
                    refPoint = pt
                    builder.moveTo(OSMPoint(0.0, 0.0))
                } else {
                    builder.lineTo(OSMPoint((pt.x - refPoint.x) * PATH_SCALING, (pt.y - refPoint.y) * PATH_SCALING))
                }
            }
            return Pair(builder.build(), refPoint)
        }

        fun userCreated(userName: String): OsmWay {
            val ident = nextUnusedIdentifier()
            return OsmWay(1, 0, userName, 0, ident, "", emptyMap(), deleted = true)
        }
    }
}
