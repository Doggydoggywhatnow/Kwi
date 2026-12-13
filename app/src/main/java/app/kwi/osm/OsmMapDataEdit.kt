// Port of Shared/OSMModels/OsmMapData+Edit.swift

package app.kwi.osm

import app.kwi.map.MapTransform
import app.kwi.map.lat2latp
import app.kwi.map.latp2lat
import app.kwi.util.Add
import app.kwi.util.Dot
import app.kwi.util.LatLon
import app.kwi.util.MagSquared
import app.kwi.util.Mult
import app.kwi.util.OSMPoint
import app.kwi.util.Sub
import app.kwi.util.tr
import app.kwi.util.trf
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

typealias EditAction = () -> Unit
typealias EditActionWithNode = (OsmNode) -> Unit
typealias EditActionReturnWay = () -> OsmWay
typealias EditActionReturnNode = () -> OsmNode

sealed class EditError(message: String) : Exception(message) {
    class Text(val text: String) : EditError(text)

    /** Tag conflict during node merge. Carries the two tag sets and a closure that completes the merge. */
    class TagConflict(
        val current: Map<String, String>,
        val incoming: Map<String, String>,
        val finishMerge: (Map<String, String>) -> OsmNode,
    ) : EditError(tr("The merged nodes contain conflicting tags"))
}

private fun err(s: String): Nothing = throw EditError.Text(tr(s))

private fun <T> List<T>.indexOfIdentity(x: T): Int = indexOfFirst { it === x }

// MARK: Rectangularize

private var rectoLowerThreshold = 0.0
private var rectoUpperThreshold = 0.0

// MARK: canDeleteNode

/** Only for solitary nodes. Otherwise use delete node in way. */
fun OsmMapData.canDelete(node: OsmNode): EditAction {
    if (node.wayCount > 0 || node.parentRelations.isNotEmpty()) err("Can't delete node that is part of a relation")
    return { deleteNodeUnsafe(node) }
}

// MARK: canDeleteWay

fun OsmMapData.canDelete(way: OsmWay): EditAction {
    val parents = way.parentRelations
    if (parents.isNotEmpty()) {
        var ok = false
        if (parents.size == 1) {
            val relation = parents.last()
            if (relation.isMultipolygon()) {
                ok = true
            } else if (relation.isRestriction()) {
                // allow deleting if we're both from and to (u-turn)
                val from = relation.member(byRole = "from")
                val to = relation.member(byRole = "to")
                if (from?.obj === way && to?.obj === way) {
                    return {
                        deleteRelationUnsafe(relation)
                        deleteWayUnsafe(way)
                    }
                }
            }
        }
        if (!ok) err("Can't delete way that is part of a Route or similar relation")
    }
    return { deleteWayUnsafe(way) }
}

// MARK: canDeleteRelation

fun OsmMapData.canDelete(relation: OsmRelation): EditAction {
    if (!relation.isMultipolygon() && !relation.isRestriction()) err("Can't delete relation that is not a multipolygon")
    return { deleteRelationUnsafe(relation) }
}

// MARK: canAddWayToRelation

fun OsmMapData.canAdd(obj: OsmBaseObject, relation: OsmRelation, withRole: String?): EditAction {
    var role = withRole
    if (relation.isRoute()) err("Members can't be added to this type of relation")
    if (relation.isMultipolygon() && obj.isWay() == null) err("Can only add ways to multipolygons")

    // place an inner/outer way adjacent to a way its connected to, if any, otherwise at the end
    var index = relation.members.size
    val newWay = obj.isWay()
    if (newWay != null && (role == null || role == "inner" || role == "outer")) {
        for ((i, m) in relation.members.withIndex()) {
            val w = m.obj as? OsmWay ?: continue
            if (m.role != "inner" && m.role != "outer") continue
            if (newWay.connectsTo(w) != null) {
                if (role != null && role != m.role) err("Cannot connect an inner way to an outer way")
                role = m.role
                index = i + 1
                break
            }
        }
    }
    if (role == null) err("Unknown role")
    val finalRole = role
    return {
        addMemberUnsafe(OsmMember(obj, finalRole), relation, index)
    }
}

// MARK: canAddNodeToWay

fun OsmMapData.canAddNode(way: OsmWay, index: Int): EditActionWithNode {
    if (way.nodes.size >= 2 && (index == 0 || index == way.nodes.size)) {
        // we don't want to extend a way that is a portion of a route relation, polygon, etc.
        for (relation in way.parentRelations) {
            if (relation.isRestriction()) {
                val viaList = relation.members(byRole = "via")
                val prevNode = if (index != 0) way.nodes.last() else way.nodes[0]
                for (viaMember in viaList) {
                    val via = viaMember.obj ?: err("The way belongs to a relation that is not fully downloaded")
                    if (via.isWay() != null && (via === way || via.isWay()!!.nodes.any { it === prevNode })) {
                        err("Extending a 'via' in a Turn Restriction will break the relation")
                    }
                }
            } else {
                err("Extending a way which belongs to a Route or similar relation may damage the relation")
            }
        }
    }
    if (way.nodes.size == 2000) err("Maximum way length is 2000 nodes")
    return { node -> addNodeUnsafe(node, way, index) }
}

// MARK: canRemoveObject:fromRelation

fun OsmMapData.canRemove(obj: OsmBaseObject, relation: OsmRelation): EditAction {
    if (relation.isRoute()) err("Members can't be removed from this type of relation")
    return {
        for (index in relation.members.indices.reversed()) {
            if (index < relation.members.size && relation.members[index].obj === obj) {
                deleteMemberInRelationUnsafe(relation, index, deletingRelationIfEmpty = true)
            }
        }
    }
}

// MARK: canOrthogonalizeWay

private fun filterDotProduct(dotp: Double): Double =
    if (rectoLowerThreshold > abs(dotp) || abs(dotp) > rectoUpperThreshold) dotp else 0.0

private class IntRef(var v: Int)
private class DoubleRef(var v: Double)

private fun calcMotion(b: OSMPoint, i: Int, array: List<OSMPoint>, pCorner: IntRef, pDotp: DoubleRef): OSMPoint {
    val a = array[(i - 1 + array.size) % array.size]
    val c = array[(i + 1) % array.size]
    var p = Sub(a, b)
    var q = Sub(c, b)
    val scale = 2 * min(p.distanceToPoint(OSMPoint.zero), q.distanceToPoint(OSMPoint.zero))
    p = p.unitVector()
    q = q.unitVector()
    if (p.x.isNaN() || q.x.isNaN()) {
        if (pDotp.v != 0.0) pDotp.v = 1.0
        return OSMPoint(0.0, 0.0)
    }
    var dotp = filterDotProduct(Dot(p, q))
    if (array.size > 3) {
        if (dotp < -0.707106781186547) dotp += 1.0
    } else {
        if (dotp != 0.0 && pDotp.v != 0.0 && abs(dotp.toFloat()) < pDotp.v.toFloat()) {
            pCorner.v = i
            pDotp.v = abs(dotp.toFloat()).toDouble()
        }
    }
    val r = Add(p, q).unitVector()
    return Mult(r, 0.1 * dotp * scale)
}

private fun normalizedDotProduct(i: Int, points: List<OSMPoint>): Double {
    val a = points[(i - 1 + points.size) % points.size]
    val b = points[i]
    val c = points[(i + 1) % points.size]
    return Dot(Sub(a, b).unitVector(), Sub(c, b).unitVector())
}

private fun squareness(points: List<OSMPoint>): Double {
    var sum = 0.0
    for (i in points.indices) {
        val dotp = filterDotProduct(normalizedDotProduct(i, points))
        sum += 2.0 * min(abs(dotp - 1.0), min(abs(dotp), abs(dotp + 1.0)))
    }
    return sum
}

fun OsmMapData.canOrthogonalizeWay(way: OsmWay): EditAction {
    if (!way.isClosed() || way.nodes.size < 5) err("Requires a closed way with at least 4 nodes")
    return {
        registerUndoCommentString(tr("Make Rectangular"))
        val rectoThreshold = 12.0
        rectoLowerThreshold = cos((90 - rectoThreshold) * Math.PI / 180)
        rectoUpperThreshold = cos(rectoThreshold * Math.PI / 180)

        var points = way.nodes.dropLast(1).map { OSMPoint(it.latLon.lon, lat2latp(it.latLon.lat)) }.toMutableList()
        val epsilon = 1e-4

        if (points.size == 3) {
            val corner = IntRef(0)
            val dotp = DoubleRef(1.0)
            for (step in 0 until 1000) {
                val motions = points.indices.map { calcMotion(points[it], it, points, corner, dotp) }
                points[corner.v] = Add(points[corner.v], motions[corner.v])
                if (dotp.v < epsilon) break
            }
            val node = way.nodes[corner.v]
            setLatLon(LatLon(lon = points[corner.v].x, lat = latp2lat(points[corner.v].y)), node)
        } else {
            val originalPoints = points.toList()
            var bestScore = 1e9
            var bestPoints: List<OSMPoint> = points.toList()
            for (step in 0 until 1000) {
                val tempInt = IntRef(0)
                val tempDouble = DoubleRef(0.0)
                val motions = points.indices.map { calcMotion(points[it], it, points, tempInt, tempDouble) }
                for (i in points.indices) {
                    if (!motions[i].x.isNaN()) points[i] = Add(points[i], motions[i])
                }
                val newScore = squareness(points)
                if (newScore < bestScore) {
                    bestPoints = points.toList()
                    bestScore = newScore
                }
                if (bestScore < epsilon) break
            }
            points = bestPoints.toMutableList()
            val nodes = way.nodes.toList()
            for (i in nodes.indices) {
                val modi = if (i < points.size) i else 0
                if (points[modi] != originalPoints[modi]) {
                    setLatLon(LatLon(lon = points[modi].x, lat = latp2lat(points[modi].y)), nodes[i])
                }
            }
            // remove empty nodes on straight sections
            for (i in points.indices.reversed()) {
                val node = way.nodes[i]
                if (node.wayCount > 1 || node.parentRelations.isNotEmpty() || node.hasInterestingTags()) {
                    // skip
                } else {
                    val dotp = normalizedDotProduct(i, points)
                    if (dotp < -1 + epsilon) {
                        try {
                            canDelete(node, way)()
                        } catch (e: EditError) {
                        }
                    }
                }
            }
        }
    }
}

// MARK: canMergeNode:intoNode

/** used when dragging a node into another node */
fun OsmMapData.canMerge(node1: OsmNode, node2: OsmNode): EditActionReturnNode {
    val survivor = when {
        node1.ident < 0 -> node2
        node2.ident < 0 -> node1
        node1.wayCount > node2.wayCount -> node1
        else -> node2
    }
    val deadNode = if (survivor === node1) node2 else node1

    // 1. disable if the nodes being connected have conflicting relation roles
    val nodes = listOf(survivor, deadNode)
    val restrictions = ArrayList<OsmRelation>()
    val seen = HashMap<OsmIdentifier, String?>()
    for (node in nodes) {
        for (relation in node.parentRelations) {
            val role = relation.member(byRef = node)?.role
            if (relation.isRestriction()) restrictions.add(relation)
            if (seen.containsKey(relation.ident) && seen[relation.ident] != role) {
                err("The nodes have conflicting roles in parent relations")
            } else {
                seen[relation.ident] = role
            }
        }
    }
    for (node in nodes) {
        for (parent in waysContaining(node)) {
            for (relation in parent.parentRelations) if (relation.isRestriction()) restrictions.add(relation)
        }
    }

    for (relation in restrictions) {
        val memberWays = ArrayList<OsmWay>()
        for (member in relation.members) {
            if (member.isWay()) {
                memberWays.add(member.obj as? OsmWay ?: err("A relation the node belongs to is not fully downloaded"))
            }
        }
        val f = relation.member(byRole = "from")
        val t = relation.member(byRole = "to")
        val isUturn = f?.ref == t?.ref

        val collection = HashMap<String, MutableSet<OsmNode>>()
        val keyfrom = ArrayList<OsmNode>()
        val keyto = ArrayList<OsmNode>()
        for (member in relation.members) {
            val role = member.role ?: ""
            if (member.isNode()) {
                val node = member.obj as? OsmNode ?: err("A relation the node belongs to is not fully downloaded")
                collection.getOrPut(role) { HashSet() }.add(node)
                if (member.role == "via") {
                    keyfrom.add(node)
                    keyto.add(node)
                }
            } else if (member.isWay()) {
                val way = member.obj as? OsmWay
                if (way == null || way.nodes.isEmpty()) err("A relation the node belongs to is not fully downloaded")
                collection.getOrPut(role) { HashSet() }.addAll(way.nodes)
                if (member.role == "from" || member.role == "via") {
                    keyfrom.add(way.nodes.first())
                    keyfrom.add(way.nodes.last())
                }
                if (member.role == "to" || member.role == "via") {
                    keyto.add(way.nodes.first())
                    keyto.add(way.nodes.last())
                }
            }
        }
        val filter = { n: OsmNode -> !keyfrom.contains(n) && !keyto.contains(n) }
        val from = (collection["from"] ?: emptySet<OsmNode>()).filter(filter)
        val to = (collection["to"] ?: emptySet<OsmNode>()).filter(filter)
        val via = (collection["via"] ?: emptySet<OsmNode>()).filter(filter)

        var connectFrom = false
        var connectVia = false
        var connectTo = false
        var connectKeyFrom = false
        var connectKeyTo = false
        for (n in nodes) {
            if (from.contains(n)) connectFrom = true
            if (via.contains(n)) connectVia = true
            if (to.contains(n)) connectTo = true
            if (keyfrom.contains(n)) connectKeyFrom = true
            if (keyto.contains(n)) connectKeyTo = true
        }
        if ((connectFrom && connectTo && !isUturn) || (connectFrom && connectVia) || (connectTo && connectVia)) {
            err("Connecting the nodes would damage a relation")
        }
        if (connectKeyFrom || connectKeyTo) {
            var n0: OsmNode? = null
            var n1: OsmNode? = null
            for (way in memberWays) {
                if (way.nodes.any { it === nodes[0] }) n0 = nodes[0]
                if (way.nodes.any { it === nodes[1] }) n1 = nodes[1]
            }
            if (n0 != null && n1 != null) err("Connecting the nodes would damage a relation")
        }
    }

    val finishMerge: (Map<String, String>) -> OsmNode = { resolvedTags ->
        if (survivor === node1) {
            // update survivor to have location of other node
            setLatLon(node2.latLon, survivor)
        }
        setTags(resolvedTags, survivor)
        // need to replace the node in all objects everywhere
        for (way in ways.values.toList()) {
            while (true) {
                val index = way.nodes.indexOfIdentity(deadNode)
                if (index < 0) break
                addNodeUnsafe(survivor, way, index)
                deleteNodeInWayUnsafe(way, index + 1, preserveNode = false)
            }
        }
        for (relation in relations.values.toList()) {
            while (true) {
                val index = relation.members.indexOfFirst { it.obj === deadNode }
                if (index < 0) break
                val member = relation.members[index]
                addMemberUnsafe(OsmMember(survivor, member.role), relation, index + 1)
                deleteMemberInRelationUnsafe(relation, index, deletingRelationIfEmpty = true)
            }
        }
        deleteNodeUnsafe(deadNode)
        survivor
    }

    return when (val outcome = OsmTags.mergeTags(survivor.tags, deadNode.tags)) {
        is OsmTags.MergeOutcome.Identical -> ({ finishMerge(survivor.tags) })
        is OsmTags.MergeOutcome.Trivial -> ({ finishMerge(outcome.tags) })
        else -> throw EditError.TagConflict(survivor.tags, deadNode.tags, finishMerge)
    }
}

// MARK: canStraightenWay

private fun positionAlongWay(node: OSMPoint, start: OSMPoint, end: OSMPoint): Double =
    ((node.x - start.x) * (end.x - start.x) + (node.y - start.y) * (end.y - start.y)) / MagSquared(Sub(end, start))

fun OsmMapData.canStraightenWay(way: OsmWay): EditAction {
    val count = way.nodes.size
    val points: MutableList<OSMPoint?> = way.nodes.map { OSMPoint(it.latLon.lon, lat2latp(it.latLon.lat)) }.toMutableList()
    if (count > 2) {
        val startPoint = points[0]!!
        val endPoint = points[count - 1]!!
        val threshold = 0.2 * startPoint.distanceToPoint(endPoint)
        for (i in 1 until count - 1) {
            val node = way.nodes[i]
            val point = points[i]!!
            val u = positionAlongWay(point, startPoint, endPoint)
            val newPoint = Add(startPoint, Mult(Sub(endPoint, startPoint), u))
            if (newPoint.distanceToPoint(point) > threshold) err("The way is not sufficiently straight")
            if (node.wayCount > 1 || node.parentRelations.isNotEmpty() || node.hasInterestingTags()) {
                points[i] = newPoint
            } else {
                points[i] = null
            }
        }
    }
    return {
        registerUndoCommentString(tr("Straighten"))
        var i = count - 1
        while (i >= 0) {
            val point = points[i]
            val node = way.nodes[i]
            if (point != null) {
                setLatLon(LatLon(lon = point.x, lat = latp2lat(point.y)), node)
            } else {
                try {
                    canDelete(node, way)()
                } catch (e: EditError) {
                }
            }
            i -= 1
        }
    }
}

// MARK: canReverse

object ReverseTags {
    fun reverseKey(key: String): String {
        if (key.startsWith("red_turn:right") || key.startsWith("red_turn:left")) return key
        val infix = listOf(":right:" to ":left:", ":left:" to ":right:", ":forward:" to ":backward:", ":backward:" to ":forward:")
        for ((old, new) in infix) if (key.contains(old)) return key.replace(old, new)
        val suffix = listOf(":right" to ":left", ":left" to ":right", ":forward" to ":backward", ":backward" to ":forward")
        for ((old, new) in suffix) if (key.endsWith(old)) return key.dropLast(old.length) + new
        return key
    }

    private fun isNumeric(s: String) = s.toDoubleOrNull() != null

    private val descriptiveWords = setOf("description", "name", "note", "website", "ref", "source", "comment", "watch", "attribution")

    private fun isDescriptiveKey(key: String) = key.split(':', '_').any { descriptiveWords.contains(it) }

    fun reverseValue(key: String, value: String, allTags: Map<String, String>): String {
        if (isDescriptiveKey(key)) return value
        if (key.startsWith("turn:")) return value
        if (key == "driving_side") return value
        if (key == "side" && allTags["highway"] == "cyclist_waiting_aid") return value
        if (key == "railway:turnout_side") return value
        if (key == "incline" && isNumeric(value)) {
            return when (value[0]) {
                '-' -> value.drop(1)
                '+' -> "-" + value.drop(1)
                else -> "-$value"
            }
        }
        val valueReplacements = mapOf(
            "left" to "right", "right" to "left", "up" to "down", "down" to "up",
            "forward" to "backward", "backward" to "forward", "forwards" to "backward", "backwards" to "forward",
        )
        return valueReplacements[value] ?: value
    }
}

fun OsmMapData.canReverse(way: OsmWay): EditAction {
    val roleReversals = mapOf("forward" to "backward", "backward" to "forward", "forwards" to "backward", "backwards" to "forward")
    return {
        registerUndoCommentString(tr("Reverse"))
        val newNodes = way.nodes.reversed()
        for (i in newNodes.indices) addNodeUnsafe(newNodes[i], way, i)
        while (way.nodes.size > newNodes.size) deleteNodeInWayUnsafe(way, way.nodes.size - 1, preserveNode = false)

        val newWayTags = HashMap<String, String>()
        for ((key, value) in way.tags) newWayTags[ReverseTags.reverseKey(key)] = ReverseTags.reverseValue(key, value, way.tags)
        setTags(newWayTags, way)

        for (node in way.nodes) {
            if (node.tags.isEmpty()) continue
            val newNodeTags = HashMap<String, String>()
            for ((key, value) in node.tags) newNodeTags[ReverseTags.reverseKey(key)] = ReverseTags.reverseValue(key, value, node.tags)
            if (newNodeTags != node.tags) setTags(newNodeTags, node)
        }

        for (relation in way.parentRelations) {
            for (member in relation.members.toList()) {
                val role = member.role ?: continue
                val newRole = roleReversals[role] ?: continue
                if (member.obj !== way) continue
                val index = relation.members.indexOfIdentity(member)
                if (index < 0) continue
                deleteMemberInRelationUnsafe(relation, index, deletingRelationIfEmpty = false)
                addMemberUnsafe(OsmMember(way, newRole), relation, index)
            }
        }
    }
}

// MARK: deleteNodeFromWay

fun OsmMapData.canDisconnectOrDelete(node: OsmNode, way: OsmWay, isDelete: Boolean) {
    // only care if node is an endpoint
    if (node === way.nodes.firstOrNull() || node === way.nodes.lastOrNull()) {
        for (relation in way.parentRelations) {
            if (relation.isRestriction()) {
                for (member in relation.members) {
                    if (member.obj == null) err("The way belongs to a relation that is not fully downloaded")
                }
                val viaList = relation.members(byRole = "via")
                val from = relation.member(byRole = "from")
                val to = relation.member(byRole = "to")
                if (from?.obj === way || to?.obj === way) {
                    if (isDelete && way.nodes.size <= 2) err("Can't remove Turn Restriction to/from way")
                    for (viaMember in viaList) {
                        if (viaMember.obj === node) {
                            err("Can't remove Turn Restriction 'via' node")
                        } else {
                            val common = viaMember.obj?.isWay()?.connectsTo(way)
                            if (common != null && common === node) {
                                err("Can't remove Turn Restriction node connecting 'to'/'from' to 'via'")
                            }
                        }
                    }
                }
                for (viaMember in viaList) {
                    if (viaMember.obj === way) err("Can't remove node in Turn Restriction 'via' way")
                }
            } else if (relation.isMultipolygon()) {
                // okay
            } else {
                err("Can't remove component of a Route or similar relation")
            }
        }
    }
}

fun OsmMapData.canDelete(node: OsmNode, way: OsmWay): EditAction {
    canDisconnectOrDelete(node, way, isDelete = true)
    return {
        val needAreaFixup = way.nodes.lastOrNull() === node && way.nodes.firstOrNull() === node
        while (true) {
            val index = way.nodes.indexOfIdentity(node)
            if (index < 0) break
            deleteNodeInWayUnsafe(way, index, preserveNode = false)
        }
        if (way.nodes.size < 2) {
            try {
                canDelete(way)()
            } catch (e: EditError) {
                deleteWayUnsafe(way)
            }
        } else if (needAreaFixup) {
            addNodeUnsafe(way.nodes.first(), way, way.nodes.size)
        }
        updateParentMultipolygonRelationRoles(way)
    }
}

// MARK: canDisconnectWay

/** disconnect all other ways from the selected way joined to it at node */
fun OsmMapData.canDisconnectWay(way: OsmWay, node: OsmNode): EditActionReturnNode {
    if (way.nodes.indexOfIdentity(node) < 0) err("Node is not an element of way")
    if (node.wayCount < 2) err("The way must have at least 2 nodes")
    canDisconnectOrDelete(node, way, isDelete = false)
    return {
        registerUndoCommentString(tr("Disconnect"))
        val newNode = createNode(node.latLon)
        setTags(node.tags, newNode)
        if (waysContaining(node).size > 1) {
            while (true) {
                val index = way.nodes.indexOfIdentity(node)
                if (index < 0) break
                addNodeUnsafe(newNode, way, index + 1)
                deleteNodeInWayUnsafe(way, index, preserveNode = false)
            }
        } else {
            val index = way.nodes.indexOfIdentity(node)
            if (index >= 0) {
                addNodeUnsafe(newNode, way, index + 1)
                deleteNodeInWayUnsafe(way, index, preserveNode = false)
            }
        }
        newNode
    }
}

// MARK: canExtractNode

fun OsmMapData.canExtractNode(node: OsmNode): EditAction = {
    registerUndoCommentString(tr("Extract Node"))
    val newNode = createNode(node.latLon)
    for (way in waysContaining(node)) {
        while (true) {
            val index = way.nodes.indexOfIdentity(node)
            if (index < 0) break
            undoManager.apply(OsmEditOperation.AddNode(way, newNode, index + 1))
            undoManager.apply(OsmEditOperation.RemoveNode(way, index))
        }
    }
}

// MARK: canSplitWay

private fun splitArea(nodes: List<OsmNode>, idxA: Int): Int {
    val count = nodes.size
    val lengths = DoubleArray(count)
    var best = 0.0
    var idxB = 0
    var length = 0.0
    var i = (idxA + 1) % count
    while (i != idxA) {
        val n1 = nodes[i]
        val n2 = nodes[(i - 1 + count) % count]
        length += n1.location().distanceToPoint(n2.location())
        lengths[i] = length
        i = (i + 1) % count
    }
    lengths[idxA] = 0.0
    length = 0.0
    i = (idxA - 1 + count) % count
    while (i != idxA) {
        val n1 = nodes[i]
        val n2 = nodes[(i + 1) % count]
        length += n1.location().distanceToPoint(n2.location())
        if (length < lengths[i]) lengths[i] = length
        i = (i - 1 + count) % count
    }
    for (j in 0 until count) {
        if (j == idxA) continue
        val cost = lengths[j] / nodes[idxA].location().distanceToPoint(nodes[j].location())
        if (cost > best) {
            idxB = j
            best = cost
        }
    }
    return idxB
}

/** returns the new other half */
@Suppress("UNUSED_PARAMETER")
fun OsmMapData.canSplitWay(selectedWay: OsmWay, node: OsmNode): EditActionReturnWay = {
    registerUndoCommentString(tr("Split"))
    val wayA = selectedWay
    val wayB = createWay()
    setTags(wayA.tags, wayB)

    val wayIsOuter = if (wayA.isSimpleMultipolygonOuterMember()) wayA.parentRelations.lastOrNull() else null

    if (wayA.isClosed()) {
        deleteNodeInWayUnsafe(wayA, wayA.nodes.size - 1, preserveNode = false)
        val idxA = wayA.nodes.indexOfIdentity(node)
        val idxB = splitArea(wayA.nodes, idxA)
        var i = idxB
        while (i != idxA) {
            addNodeUnsafe(wayA.nodes[i], wayB, wayB.nodes.size)
            i = (i + 1) % wayA.nodes.size
        }
        for (n in wayB.nodes.toList()) {
            val k = wayA.nodes.indexOfIdentity(n)
            deleteNodeInWayUnsafe(wayA, k, preserveNode = false)
        }
        while (wayA.nodes.first() !== node) {
            addNodeUnsafe(wayA.nodes.first(), wayA, wayA.nodes.size)
            deleteNodeInWayUnsafe(wayA, 0, preserveNode = false)
        }
        addNodeUnsafe(wayB.nodes.first(), wayA, wayA.nodes.size)
        addNodeUnsafe(wayA.nodes.first(), wayB, wayB.nodes.size)
    } else {
        addNodeUnsafe(node, wayB, 0)
        val idx = wayA.nodes.indexOfIdentity(node) + 1
        while (idx < wayA.nodes.size) {
            addNodeUnsafe(wayA.nodes[idx], wayB, wayB.nodes.size)
            deleteNodeInWayUnsafe(wayA, idx, preserveNode = false)
        }
    }

    val parentRelations = LinkedHashSet(wayA.parentRelations)
    for (relation in parentRelations) {
        if (relation.isRestriction()) {
            val f = relation.member(byRole = "from")
            val v = relation.members(byRole = "via")
            val t = relation.member(byRole = "to")
            if (f?.obj === wayA || t?.obj === wayA) {
                // 1. split a FROM/TO
                var keepB = false
                for (member in v) {
                    val via = member.obj ?: continue
                    val isNode = via.isNode()
                    if (isNode != null) {
                        if (wayB.nodes.any { it === isNode }) {
                            keepB = true
                            break
                        }
                    } else if (via.isWay()?.connectsTo(wayB) != null) {
                        keepB = true
                        break
                    }
                }
                if (keepB) {
                    for (index in 0 until relation.members.size) {
                        val memberA = relation.members[index]
                        if (memberA.obj === wayA) {
                            addMemberUnsafe(OsmMember(wayB, memberA.role), relation, index + 1)
                            deleteMemberInRelationUnsafe(relation, index, deletingRelationIfEmpty = false)
                        }
                    }
                }
            } else {
                // 2. split a VIA
                var prevWay = f?.obj
                for (index in 0 until relation.members.size) {
                    val memberA = relation.members[index]
                    if (memberA.role == "via") {
                        if (memberA.obj === wayA) {
                            val memberB = OsmMember(wayB, memberA.role)
                            val pw = prevWay as? OsmWay
                            if (pw != null) {
                                val insertBefore = wayB.connectsTo(pw) != null
                                addMemberUnsafe(memberB, relation, if (insertBefore) index else index + 1)
                                break
                            }
                        }
                        prevWay = memberA.obj
                    }
                }
            }
        } else {
            if (relation === wayIsOuter) {
                val merged = relation.tags + wayA.tags
                setTags(merged, relation)
                setTags(emptyMap(), wayA)
                setTags(emptyMap(), wayB)
            }
            var prevWay: OsmWay? = null
            var index = 0
            for (member in relation.members) {
                if (member.obj === wayA) {
                    val insertBefore = prevWay != null && prevWay.connectsTo(wayB) != null
                    addMemberUnsafe(OsmMember(wayB, member.role), relation, if (insertBefore) index else index + 1)
                    break
                }
                prevWay = member.obj as? OsmWay
                index += 1
            }
        }
    }
    wayB
}

// MARK: Turn-restriction relations

fun OsmMapData.updateTurnRestrictionRelation(
    restriction0: OsmRelation?,
    viaNode: OsmNode,
    fromWay0: OsmWay,
    fromWayNode: OsmNode,
    toWay0: OsmWay,
    toWayNode: OsmNode,
    strTurn: String,
    resultWays: MutableList<OsmWay>,
    requiresSplitting: ((List<OsmWay>) -> Boolean)?,
): OsmRelation? {
    fun has(w: OsmWay, n: OsmNode) = w.nodes.any { it === n }
    if (!has(fromWay0, viaNode) || !has(fromWay0, fromWayNode) || !has(toWay0, viaNode) || !has(toWay0, toWayNode) ||
        viaNode === fromWayNode || viaNode === toWayNode
    ) {
        return null
    }
    val splits = ArrayList<OsmWay>()
    val list = if (fromWay0 === toWay0) listOf(fromWay0) else listOf(fromWay0, toWay0)
    for (way in list) {
        val split = way.isClosed() || (way.nodes.first() !== viaNode && way.nodes.last() !== viaNode)
        if (split) splits.add(way)
    }
    if (requiresSplitting != null && splits.isNotEmpty() && !requiresSplitting(splits)) return null

    val splitFuncs = splits.map { way ->
        try {
            canSplitWay(way, viaNode)
        } catch (e: EditError) {
            return null
        }
    }
    registerUndoCommentString(tr("create turn restriction"))
    var fromWay = fromWay0
    var toWay = toWay0
    val newWays = ArrayList<OsmWay>()
    for (i in splitFuncs.indices) {
        val way = splits[i]
        val newWay = splitFuncs[i]()
        if (way === fromWay && has(newWay, fromWayNode)) fromWay = newWay
        if (way === toWay && has(newWay, toWayNode)) toWay = newWay
        newWays.add(newWay)
    }
    var restriction = restriction0
    if (restriction == null) {
        restriction = createRelation()
    } else {
        while (restriction.members.isNotEmpty()) deleteMemberInRelationUnsafe(restriction, 0, deletingRelationIfEmpty = false)
    }
    setTags(mapOf("type" to "restriction", "restriction" to strTurn), restriction)
    addMemberUnsafe(OsmMember(fromWay, "from"), restriction, 0)
    addMemberUnsafe(OsmMember(viaNode, "via"), restriction, 1)
    addMemberUnsafe(OsmMember(toWay, "to"), restriction, 2)
    resultWays.clear()
    resultWays.addAll(newWays)
    return restriction
}

// MARK: joinWay

/** Join two ways together, returning the new way (which is the older of the two) */
fun OsmMapData.canJoin(selectedWay0: OsmWay, selectedNode: OsmNode): EditActionReturnWay {
    if (selectedWay0.nodes.firstOrNull() !== selectedNode && selectedWay0.nodes.lastOrNull() !== selectedNode) {
        err("Node must be the first or last node of the way")
    }
    val ways = waysContaining(selectedNode)
    var otherWays = ArrayList<OsmWay>()
    val otherMatchingTags = ArrayList<OsmWay>()
    for (way in ways) {
        if (way === selectedWay0) continue
        if (way.nodes.first() === selectedNode || way.nodes.last() === selectedNode) {
            if (way.tags == selectedWay0.tags) otherMatchingTags.add(way) else otherWays.add(way)
        }
    }
    if (otherMatchingTags.isNotEmpty()) otherWays = otherMatchingTags
    if (otherWays.size > 1) err("The target way is ambiguous")
    if (otherWays.isEmpty()) err("Missing way to connect to")
    var otherWay = otherWays.first()
    if (otherWay.nodes.size + selectedWay0.nodes.size > 2000) err("Max nodes after joining is 2000")

    val relations = selectedWay0.parentRelations.toSet().intersect(otherWay.parentRelations.toSet())
    for (relation in relations) {
        if (relation.isRestriction()) {
            var foundSet = 0
            for (member in relation.members(byRole = "via")) {
                if (member.obj === selectedWay0) foundSet = foundSet or 1
                if (member.obj === otherWay) foundSet = foundSet or 2
            }
            if (foundSet != 3) err("Joining would invalidate a Turn Restriction the way belongs to")
        }
    }

    var loc = max(0, selectedWay0.nodes.indexOfIdentity(selectedNode))
    canAddNode(selectedWay0, if (loc > 0) loc else loc + 1)
    loc = max(0, otherWay.nodes.indexOfIdentity(selectedNode))
    canAddNode(otherWay, if (loc > 0) loc else loc + 1)

    val newTags: Map<String, String> = when (val o = OsmTags.mergeTags(selectedWay0.tags, otherWay.tags)) {
        is OsmTags.MergeOutcome.Identical -> selectedWay0.tags
        is OsmTags.MergeOutcome.Trivial -> o.tags
        is OsmTags.MergeOutcome.Merged -> o.tags
        is OsmTags.MergeOutcome.Conflicted -> err("The ways contain incompatible tags")
    }

    var selectedWay = selectedWay0
    if (selectedWay.version < otherWay.version || (selectedWay.ident < 0 && otherWay.ident > 0)) {
        val tmp = selectedWay
        selectedWay = otherWay
        otherWay = tmp
    }
    val sw = selectedWay
    val ow = otherWay
    return {
        if (sw.nodes.last() === ow.nodes[0]) {
            registerUndoCommentString(tr("Join"))
            for (n in ow.nodes.drop(1)) addNodeUnsafe(n, sw, sw.nodes.size)
        } else if (sw.nodes.last() === ow.nodes.last()) {
            registerUndoCommentString(tr("Join"))
            canReverse(ow)()
            for (n in ow.nodes.drop(1)) addNodeUnsafe(n, sw, sw.nodes.size)
        } else if (sw.nodes[0] === ow.nodes[0]) {
            registerUndoCommentString(tr("Join"))
            canReverse(ow)()
            for (n in ow.nodes.reversed().drop(1)) addNodeUnsafe(n, sw, 0)
        } else if (sw.nodes[0] === ow.nodes.last()) {
            registerUndoCommentString(tr("Join"))
            for (n in ow.nodes.reversed().drop(1)) addNodeUnsafe(n, sw, 0)
        } else {
            throw IllegalStateException()
        }
        setTags(newTags, sw)
        deleteWayUnsafe(ow)
        updateParentMultipolygonRelationRoles(sw)
        sw
    }
}

// MARK: canCloseWay

/** Returns an action that closes way by appending the nodes in pathNodes to the way. */
fun OsmMapData.canCloseWay(way: OsmWay, pathNodes: List<OsmNode>): EditAction {
    if (pathNodes.size < 2 || pathNodes.first() !== way.nodes.lastOrNull() || pathNodes.last() !== way.nodes.firstOrNull()) {
        err("Invalid closing path")
    }
    val nodesToAdd = pathNodes.drop(1)
    if (way.nodes.size + nodesToAdd.size > 2000) err("Maximum way length is 2000 nodes")
    return {
        registerUndoCommentString(tr("Close Area"))
        for (node in nodesToAdd) addNodeUnsafe(node, way, way.nodes.size)
        updateParentMultipolygonRelationRoles(way)
    }
}

// MARK: canCircularizeWay

private fun averageDistanceToCenter(way: OsmWay, center: LatLon): Double {
    var d = 0.0
    for (i in 0 until way.nodes.size - 1) {
        val n = way.nodes[i]
        d += hypot(n.latLon.lon - center.lon, lat2latp(n.latLon.lat) - center.lat)
    }
    return d / (way.nodes.size - 1)
}

fun OsmMapData.canCircularizeWay(way: OsmWay, nodeCount: Int): EditAction {
    if (!way.isClosed() || way.nodes.size < 4) err("Requires a closed way with at least 3 nodes")
    val nodes = way.nodes.dropLast(1)
    fun isPinned(i: Int) = i == 0 || nodes[i].wayCount > 1 || nodes[i].hasInterestingTags() || nodes[i].parentRelations.isNotEmpty()
    val pinnedCount = nodes.indices.count { isPinned(it) }
    if (pinnedCount > nodeCount) {
        throw EditError.Text(trf("The way has too many nodes that can't be removed.", pinnedCount, nodeCount))
    }
    val c0 = way.centerPoint()
    val center = LatLon(lon = c0.lon, lat = lat2latp(c0.lat))
    val radius = averageDistanceToCenter(way, center)
    val bearings = nodes.map { atan2(it.latLon.lon - center.lon, lat2latp(it.latLon.lat) - center.lat) * 180 / Math.PI }
    val deltas = bearings.indices.map { i ->
        var d = bearings[(i + 1) % bearings.size] - bearings[i]
        if (d > 180) d -= 360 else if (d <= -180) d += 360
        d
    }
    val dir = if (deltas.sum() > 0) 1.0 else -1.0
    val gaps = deltas.map { max(0.0, it * dir) }.toMutableList()
    val keep = nodes.indices.toMutableList()
    while (keep.size > nodeCount) {
        val k = keep.indices.filter { !isPinned(keep[it]) }.minByOrNull { gaps[it - 1] + gaps[it] }!!
        gaps[k - 1] += gaps[k]
        gaps.removeAt(k)
        keep.removeAt(k)
    }
    val alloc = IntArray(keep.size)
    repeat(nodeCount - keep.size) {
        val k = gaps.indices.maxByOrNull { gaps[it] / (alloc[it] + 1).toDouble() }!!
        alloc[k] += 1
    }
    return {
        registerUndoCommentString(tr("Make Circular"))
        val step = dir * 360 / nodeCount
        fun point(slot: Int): LatLon {
            val b = (bearings[0] + slot * step) * Math.PI / 180
            return LatLon(lon = center.lon + sin(b) * radius, lat = latp2lat(center.lat + cos(b) * radius))
        }
        var slot = nodeCount
        var k = keep.size - 1
        for (i in nodes.indices.reversed()) {
            if (i != keep[k]) {
                deleteNodeInWayUnsafe(way, i, preserveNode = false)
                continue
            }
            slot -= alloc[k] + 1
            setLatLon(point(slot), nodes[i])
            for (m in alloc[k] downTo 1) addNodeUnsafe(createNode(point(slot + m)), way, i + 1)
            k -= 1
        }
    }
}

// MARK: Duplicate

private fun OsmMapData.duplicateNode(node: OsmNode, offset: OSMPoint): OsmNode {
    val newNode = createNode(LatLon(lon = node.latLon.lon + offset.x, lat = node.latLon.lat + offset.y))
    setTags(node.tags, newNode)
    return newNode
}

private fun OsmMapData.duplicateWay(way: OsmWay, offset: OSMPoint): OsmWay {
    val newWay = createWay()
    for (index in way.nodes.indices) {
        val node = way.nodes[index]
        val prev = way.nodes.indexOfIdentity(node).let { if (it < 0) index else it }
        val newNode = if (prev < index) newWay.nodes[prev] else duplicateNode(node, offset)
        addNodeUnsafe(newNode, newWay, index)
    }
    setTags(way.tags, newWay)
    return newWay
}

private fun OsmMapData.duplicateRelationMultipolygon(relation: OsmRelation, offset: OSMPoint): OsmRelation {
    val newRelation = createRelation()
    val mapping = HashMap<OsmWay, OsmWay>()
    for (member in relation.members) {
        val way = member.obj as? OsmWay ?: continue
        val newWay = mapping.getOrPut(way) { duplicateWay(way, offset) }
        undoManager.apply(OsmEditOperation.AddMember(newRelation, OsmMember(newWay, member.role), newRelation.members.size))
    }
    setTags(relation.tags, newRelation)
    return newRelation
}

fun OsmMapData.duplicate(obj: OsmBaseObject, offset: OSMPoint): OsmBaseObject? {
    val comment = tr("duplicate")
    return when {
        obj is OsmNode -> {
            registerUndoCommentString(comment)
            duplicateNode(obj, offset)
        }
        obj is OsmWay -> {
            registerUndoCommentString(comment)
            duplicateWay(obj, offset)
        }
        obj is OsmRelation && obj.isMultipolygon() -> {
            registerUndoCommentString(comment)
            duplicateRelationMultipolygon(obj, offset)
        }
        else -> null
    }
}

// MARK: updateMultipolygonRelationRoles

const val AUTOMATICALLY_ASSIGN_MEMBER_ROLES = false

private fun pathContainsPoint(path: OsmPath, pt: OSMPoint): Boolean {
    // non-zero winding rule
    var winding = 0
    for (sp in path.subpaths) {
        for (i in sp.indices) {
            val a = sp[i]
            val b = sp[(i + 1) % sp.size]
            if (a.y <= pt.y) {
                if (b.y > pt.y && (b.x - a.x) * (pt.y - a.y) - (pt.x - a.x) * (b.y - a.y) > 0) winding++
            } else {
                if (b.y <= pt.y && (b.x - a.x) * (pt.y - a.y) - (pt.x - a.x) * (b.y - a.y) < 0) winding--
            }
        }
    }
    return winding != 0
}

fun OsmMapData.updateMultipolygonRelationRoles(relation: OsmRelation) {
    // This code can be called when moving arbitrary nodes, and the risk is too high
    if (!AUTOMATICALLY_ASSIGN_MEMBER_ROLES || !relation.isMultipolygon()) return
    val members = relation.members.toMutableList()
    val (loopList, isComplete) = OsmRelation.buildMultipolygonFromMembers(members, repairing = false)
    if (!isComplete) return
    val innerSet = HashSet<OsmMember>()
    for (loop in loopList) {
        val (path, refPoint) = OsmWay.shapePath(loop, forward = true) ?: continue
        for (member in members) {
            val way = member.obj as? OsmWay ?: continue
            val node = way.nodes.lastOrNull() ?: continue
            if (loop.any { it === node }) continue
            val pt = Mult(Sub(MapTransform.mapPoint(node.latLon), refPoint), PATH_SCALING)
            if (pathContainsPoint(path, pt)) innerSet.add(member)
        }
    }
    var changed = false
    for (m in members.indices) {
        val member = members[m]
        val obj = member.obj ?: continue
        val want = if (innerSet.contains(member)) "inner" else "outer"
        if (member.role != want) {
            members[m] = OsmMember(obj, want)
            changed = true
        }
    }
    if (changed) updateMembersUnsafe(members, relation)
}

fun OsmMapData.updateParentMultipolygonRelationRoles(way: OsmWay) {
    for (relation in way.parentRelations) updateMultipolygonRelationRoles(relation)
}
