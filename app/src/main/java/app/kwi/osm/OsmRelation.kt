// Port of Shared/OSMModels/OsmRelation.swift

package app.kwi.osm

import app.kwi.map.MapTransform
import app.kwi.util.LatLon
import app.kwi.util.OSMPoint
import app.kwi.util.OSMRect
import java.util.Collections
import java.util.IdentityHashMap

class OsmRelation(
    version: Int,
    changeset: Long,
    user: String,
    uid: Int,
    ident: Long,
    timestamp: String,
    tags: Map<String, String>,
    members: List<OsmMember> = emptyList(),
    deleted: Boolean = false,
) : OsmBaseObject(ident, user, timestamp, version, changeset, uid, tags, deleted) {

    var members: List<OsmMember> = members
        private set

    /** The last state received from the server, kept only while the object has local edits */
    var serverObject: OsmServerRelation? = null
        internal set

    constructor(data: OsmServerRelation) : this(
        data.version, data.changeset, data.user, data.uid, data.ident, data.timestamp, data.tags,
        data.members.map { OsmMember(it) },
    )

    override fun toString() = "OsmRelation ${super.toString()}"

    override fun isRelation(): OsmRelation = this

    fun allMemberObjects(): Set<OsmBaseObject> {
        val objects = LinkedHashSet<OsmBaseObject>()
        forAllMemberObjects(this) { objects.add(it) }
        return objects
    }

    fun resolveToMapData(mapData: OsmMapData): Boolean {
        mapData.invalidateParentRelationCache()
        var needsRedraw = false
        for (member in members) {
            if (member.obj != null) continue
            val obj: OsmBaseObject? = when (member.type) {
                OSM_TYPE.WAY -> mapData.ways[member.ref]
                OSM_TYPE.NODE -> mapData.nodes[member.ref]
                OSM_TYPE.RELATION -> mapData.relations[member.ref]
            }
            if (obj != null) {
                member.resolveRef(obj)
                needsRedraw = true
            }
        }
        if (needsRedraw) clearCachedProperties()
        return needsRedraw
    }

    /** remove object pointers in members */
    fun deresolveRefs() {
        for (member in members) {
            if (member.obj != null) member.deresolveRef()
        }
        mapData?.invalidateParentRelationCache()
    }

    fun assignMembers(newMembers: List<OsmMember>, @Suppress("UNUSED_PARAMETER") token: EditToken) {
        members = newMembers
        mapData?.invalidateParentRelationCache()
    }

    fun removeMemberAtIndex(index: Int, @Suppress("UNUSED_PARAMETER") token: EditToken) {
        members = members.toMutableList().also { it.removeAt(index) }
        mapData?.invalidateParentRelationCache()
    }

    fun addMember(member: OsmMember, atIndex: Int, @Suppress("UNUSED_PARAMETER") token: EditToken) {
        members = members.toMutableList().also { it.add(atIndex, member) }
        mapData?.invalidateParentRelationCache()
    }

    /** Used when restoring from an archive */
    internal fun setMembersForArchive(list: List<OsmMember>) {
        members = list
    }

    fun serverUpdate(data: OsmServerRelation) {
        serverUpdateHeader(data)
        members = data.members.map { OsmMember(it) }
        serverObject = null
    }

    override fun captureServerCopy() {
        if (ident > 0 && serverObject == null) serverObject = OsmServerRelation(this)
    }

    override fun clearServerCopy() {
        serverObject = null
    }

    override fun computeBoundingBox() {
        val boxList = allMemberObjects().mapNotNull { obj ->
            if (obj is OsmRelation) return@mapNotNull null
            val rc = obj.boundingBox
            if (rc.origin.x == 0.0 && rc.origin.y == 0.0 && rc.size.height == 0.0 && rc.size.width == 0.0) null else rc
        }
        if (boxList.isNotEmpty()) {
            var box = boxList[0]
            for (i in 1 until boxList.size) box = box.union(boxList[i])
            _boundingBox = box
        } else {
            _boundingBox = OSMRect.zero
        }
    }

    override fun nodeSet(): Set<OsmNode> {
        val set = HashSet<OsmNode>()
        for (obj in allMemberObjects()) {
            when (obj) {
                is OsmNode -> set.add(obj)
                is OsmWay -> set.addAll(obj.nodes)
                else -> {}
            }
        }
        return set
    }

    fun member(byRole: String?): OsmMember? = members.firstOrNull { it.role == byRole }
    fun members(byRole: String): List<OsmMember> = members.filter { it.role == byRole }
    fun member(byRef: OsmBaseObject): OsmMember? = members.firstOrNull { it.obj === byRef }

    fun isMultipolygon(): Boolean {
        val type = tags["type"]
        return type == "multipolygon" || type == "building"
    }

    fun isBoundary() = tags["type"] == "boundary"
    fun isWaterway() = tags["type"] == "waterway"
    fun isRoute() = tags["type"] == "route"

    fun isRestriction(): Boolean {
        val type = tags["type"] ?: return false
        return type == "restriction" || type.startsWith("restriction:")
    }

    fun waysInMultipolygon(): List<OsmWay> {
        if (!isMultipolygon()) return emptyList()
        return members.mapNotNull { mem ->
            if (mem.role == "outer" || mem.role == "inner") mem.obj as? OsmWay else null
        }
    }

    fun buildMultipolygonRepairing(repairing: Boolean): List<List<OsmNode>> {
        if (!isMultipolygon()) return emptyList()
        return buildMultipolygonFromMembers(members, repairing).first
    }

    override fun shapePathForObject(): Pair<OsmPath, OSMPoint>? {
        val loopList = buildMultipolygonRepairing(true)
        if (loopList.isEmpty()) return null
        val builder = OsmPathBuilder()
        var refPoint: OSMPoint? = null
        for (loop in loopList) {
            var first = true
            for (n in loop) {
                val pt = MapTransform.mapPoint(n.latLon)
                if (refPoint == null) refPoint = pt
                val p = OSMPoint((pt.x - refPoint.x) * PATH_SCALING, (pt.y - refPoint.y) * PATH_SCALING)
                if (first) {
                    first = false
                    builder.moveTo(p)
                } else {
                    builder.lineTo(p)
                }
            }
        }
        val ref = refPoint ?: return null
        return Pair(builder.build(), ref)
    }

    override fun centerPoint(): LatLon {
        val outerSet = members.mapNotNull { if (it.role == "outer") it.obj as? OsmWay else null }
        if (outerSet.size == 1) return outerSet[0].centerPoint()
        val rc = boundingBox
        return LatLon(rc.origin.x + rc.size.width / 2, rc.origin.y + rc.size.height / 2)
    }

    override fun selectionPoint(): LatLon {
        val bbox = boundingBox
        val center = LatLon(bbox.origin.x + bbox.size.width / 2, bbox.origin.y + bbox.size.height / 2)
        if (isMultipolygon()) {
            for (member in members) {
                val way = member.obj as? OsmWay
                if (member.role == "outer" && way != null && way.nodes.isNotEmpty()) {
                    return way.latLonOnObject(center)
                }
            }
        }
        if (isRestriction()) {
            for (member in members) {
                val obj = member.obj
                if (member.role == "via" && obj != null && (obj is OsmNode || obj is OsmWay)) {
                    return obj.selectionPoint()
                }
            }
        }
        val all = allMemberObjects()
        all.firstOrNull()?.let { return it.selectionPoint() }
        return center
    }

    override fun distanceToLineSegment(latLon1: LatLon, latLon2: LatLon): Double {
        var dist = 1_000000.0
        for (member in members) {
            val obj = member.obj ?: continue
            if (obj.isRelation() == null) {
                val d = obj.distanceToLineSegment(latLon1, latLon2)
                if (d < dist) dist = d
            }
        }
        return dist
    }

    override fun latLonOnObject(target: LatLon): LatLon {
        var bestPoint = target
        var bestDistance = 10_000000.0
        for (obj in allMemberObjects()) {
            if (obj is OsmRelation) continue
            val pt = obj.latLonOnObject(target)
            val dist = OSMPoint(target).distanceToPoint(OSMPoint(pt))
            if (dist < bestDistance) {
                bestDistance = dist
                bestPoint = pt
            }
        }
        return bestPoint
    }

    fun containsObject(target: OsmBaseObject): Boolean {
        val visited: MutableSet<OsmRelation> = Collections.newSetFromMap(IdentityHashMap())
        visited.add(this)
        val needToVisit = ArrayDeque<OsmRelation>()
        needToVisit.add(this)
        while (needToVisit.isNotEmpty()) {
            val relation = needToVisit.removeLast()
            for (member in relation.members) {
                val obj = member.obj ?: continue
                if (obj === target) return true
                if (target is OsmNode && obj is OsmWay && obj.nodes.any { it === target }) return true
                if (obj is OsmRelation && visited.add(obj)) needToVisit.add(obj)
            }
        }
        return false
    }

    companion object {
        fun forAllMemberObjects(relation: OsmRelation, callback: (OsmBaseObject) -> Unit) {
            val alreadySeen = HashSet<OsmRelation>()
            alreadySeen.add(relation)
            val needToVisit = ArrayDeque<OsmRelation>()
            needToVisit.add(relation)
            while (needToVisit.isNotEmpty()) {
                val rel = needToVisit.removeLast()
                for (member in rel.members) {
                    val obj = member.obj ?: continue
                    if (obj is OsmRelation) {
                        if (!alreadySeen.contains(obj)) {
                            callback(obj)
                            alreadySeen.add(obj)
                            needToVisit.add(obj)
                        }
                    } else {
                        callback(obj)
                    }
                }
            }
        }

        fun buildMultipolygonFromMembers(memberList: List<OsmMember>, repairing: Boolean): Pair<List<List<OsmNode>>, Boolean> {
            val loopList = ArrayList<List<OsmNode>>()
            var loop = ArrayList<OsmNode>()
            val members = memberList.filter { it.obj is OsmWay && (it.role == "outer" || it.role == "inner") }.toMutableList()
            var isInner = false
            var foundAdjacent = false
            var isComplete = members.size == memberList.size

            while (members.isNotEmpty()) {
                if (loop.isEmpty()) {
                    val member = members.removeAt(members.size - 1)
                    isInner = member.role == "inner"
                    val way = member.obj as OsmWay
                    loop = ArrayList(way.nodes)
                    foundAdjacent = true
                } else {
                    foundAdjacent = false
                    for (i in members.indices) {
                        val member = members[i]
                        if ((member.role == "inner") != isInner) continue
                        val way = member.obj as OsmWay
                        val seq: List<OsmNode>? = when {
                            way.nodes.firstOrNull() === loop.last() -> way.nodes
                            way.nodes.lastOrNull() === loop.last() -> way.nodes.asReversed()
                            else -> null
                        }
                        if (seq != null) {
                            foundAdjacent = true
                            for (j in 1 until seq.size) loop.add(seq[j])
                            members.removeAt(i)
                            break
                        }
                    }
                    if (!foundAdjacent && repairing) {
                        isComplete = false
                        loop.add(loop[0])
                    }
                }
                if (loop.isNotEmpty() && (loop.last() === loop[0] || !foundAdjacent)) {
                    if (OsmWay.isClockwiseArrayOfNodes(loop) == isInner) {
                        loopList.add(loop.asReversed().toList())
                    } else {
                        loopList.add(loop)
                    }
                    loop = ArrayList()
                }
            }
            return Pair(loopList, isComplete)
        }

        fun userCreated(userName: String): OsmRelation {
            val ident = nextUnusedIdentifier()
            return OsmRelation(1, 0, userName, 0, ident, "", emptyMap(), deleted = true)
        }
    }
}
