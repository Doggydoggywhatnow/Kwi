// Port of Shared/OSMModels/OsmEditOperation.swift and UndoAction.swift

package app.kwi.osm

import app.kwi.util.LatLon
import app.kwi.util.OSMPoint
import app.kwi.util.OSMTransform

/** Equivalent of MapView.Selections in Swift */
data class Selections(
    val node: OsmNode? = null,
    val way: OsmWay? = null,
    val relation: OsmRelation? = null,
)

data class UndoContext(
    val comment: String,
    val mapTransform: OSMTransform,
    val pushpinPoint: OSMPoint?,
    val selections: Selections,
)

sealed class OsmEditOperation {
    // MARK: OsmBaseObject
    data class SetDeleted(val obj: OsmBaseObject, val deleted: Boolean) : OsmEditOperation()
    data class SetTags(val obj: OsmBaseObject, val tags: Map<String, String>) : OsmEditOperation()

    // MARK: OsmNode
    data class MoveNode(val node: OsmNode, val to: LatLon) : OsmEditOperation()

    // MARK: OsmWay
    data class AddNode(val way: OsmWay, val node: OsmNode, val index: Int) : OsmEditOperation()
    data class RemoveNode(val way: OsmWay, val index: Int) : OsmEditOperation()

    // MARK: OsmRelation
    data class AssignMembers(val relation: OsmRelation, val members: List<OsmMember>) : OsmEditOperation()
    data class AddMember(val relation: OsmRelation, val member: OsmMember, val index: Int) : OsmEditOperation()
    data class RemoveMember(val relation: OsmRelation, val index: Int) : OsmEditOperation()

    // MARK: Comment
    data class Comment(val context: UndoContext) : OsmEditOperation()

    /**
     * Performs the mutation described by this case, absorbing all side effects
     * (spatial index, cache invalidation), and returns the exact inverse operation.
     */
    fun apply(mapData: OsmMapData): OsmEditOperation {
        val token = EditToken()
        return when (this) {
            is SetDeleted -> {
                val oldDeleted = obj.deleted
                obj.setDeleted(deleted, token)
                obj.clearCachedProperties()
                if (deleted && !oldDeleted) {
                    mapData.spatial.removeMember(obj)
                } else if (!deleted && oldDeleted) {
                    mapData.spatial.addMember(obj)
                }
                SetDeleted(obj, oldDeleted)
            }
            is SetTags -> {
                val oldTags = obj.tags
                obj.setTags(tags, token)
                obj.clearCachedProperties()
                SetTags(obj, oldTags)
            }
            is MoveNode -> {
                val oldLatLon = node.latLon
                val parents = mapData.objectsContaining(node).map { Pair(it, it.boundingBox) }
                val oldNodeBox = node.boundingBox
                node.setLatLon(to, token)
                mapData.spatial.updateMember(node, oldNodeBox)
                for ((parent, oldBox) in parents) {
                    parent.clearCachedProperties()
                    mapData.spatial.updateMember(parent, oldBox)
                }
                MoveNode(node, oldLatLon)
            }
            is AddNode -> {
                val oldBox = way.boundingBox
                way.addNode(node, index, token)
                way.clearCachedProperties()
                mapData.spatial.updateMember(way, oldBox)
                RemoveNode(way, index)
            }
            is RemoveNode -> {
                val node = way.nodes[index]
                val oldBox = way.boundingBox
                way.removeNodeAtIndex(index, token)
                way.clearCachedProperties()
                mapData.spatial.updateMember(way, oldBox)
                AddNode(way, node, index)
            }
            is AssignMembers -> {
                val oldMembers = relation.members
                val oldBox = relation.boundingBox
                relation.assignMembers(members, token)
                relation.clearCachedProperties()
                mapData.spatial.updateMember(relation, oldBox)
                AssignMembers(relation, oldMembers)
            }
            is AddMember -> {
                val oldBox = relation.boundingBox
                relation.addMember(member, index, token)
                relation.clearCachedProperties()
                mapData.spatial.updateMember(relation, oldBox)
                RemoveMember(relation, index)
            }
            is RemoveMember -> {
                val member = relation.members[index]
                val oldBox = relation.boundingBox
                relation.removeMemberAtIndex(index, token)
                relation.clearCachedProperties()
                mapData.spatial.updateMember(relation, oldBox)
                AddMember(relation, member, index)
            }
            is Comment -> this
        }
    }

    /** The object whose isModified flag should be updated when this operation is applied. */
    val modifiesObject: OsmBaseObject?
        get() = when (this) {
            is Comment -> null
            is SetDeleted -> obj
            is SetTags -> obj
            is MoveNode -> node
            is AddNode -> way
            is RemoveNode -> way
            is AssignMembers -> relation
            is AddMember -> relation
            is RemoveMember -> relation
        }

    // data class equality on objects would compare by identity anyway, since OsmBaseObject doesn't override equals
}

class UndoAction(val type: OsmEditOperation, var group: Int = 0) {
    /** All OSM objects directly referenced by this action, used for selective upload grouping. */
    val osmObjects: Set<OsmBaseObject>
        get() = when (val t = type) {
            is OsmEditOperation.SetDeleted -> setOf(t.obj)
            is OsmEditOperation.SetTags -> setOf(t.obj)
            is OsmEditOperation.MoveNode -> setOf(t.node)
            is OsmEditOperation.AddNode -> setOf(t.way, t.node)
            is OsmEditOperation.RemoveNode -> setOf(t.way)
            is OsmEditOperation.AssignMembers -> setOf(t.relation)
            is OsmEditOperation.RemoveMember -> setOf(t.relation)
            is OsmEditOperation.AddMember -> listOfNotNull(t.relation, t.member.obj).toSet()
            is OsmEditOperation.Comment -> listOfNotNull<OsmBaseObject>(
                t.context.selections.relation, t.context.selections.way, t.context.selections.node,
            ).toSet()
        }

    override fun toString(): String = when (val t = type) {
        is OsmEditOperation.SetDeleted -> "UndoAction $group: ${t.obj.ident}.setDeleted(${t.deleted})"
        is OsmEditOperation.SetTags -> "UndoAction $group: ${t.obj.ident}.setTags(...)"
        is OsmEditOperation.MoveNode -> "UndoAction $group: node(${t.node.ident}).moveNode(to:${t.to})"
        is OsmEditOperation.AddNode -> "UndoAction $group: way(${t.way.ident}).addNode(${t.node.ident}, at:${t.index})"
        is OsmEditOperation.RemoveNode -> "UndoAction $group: way(${t.way.ident}).removeNode(at:${t.index})"
        is OsmEditOperation.AssignMembers -> "UndoAction $group: relation(${t.relation.ident}).assignMembers(...)"
        is OsmEditOperation.AddMember -> "UndoAction $group: relation(${t.relation.ident}).addMember(at:${t.index})"
        is OsmEditOperation.RemoveMember -> "UndoAction $group: relation(${t.relation.ident}).removeMember(at:${t.index})"
        is OsmEditOperation.Comment -> "UndoAction $group: comment(${t.context.comment})"
    }
}
