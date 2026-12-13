// Port of Shared/OSMModels/OsmServerData.swift
//
// Immutable snapshots of objects exactly as the server sent them.

package app.kwi.osm

import app.kwi.util.LatLon

data class OsmServerMember(val type: OSM_TYPE, val ref: OsmIdentifier, val role: String?) {
    constructor(member: OsmMember) : this(member.type, member.ref, member.role)
}

data class OsmServerObject<Body>(
    val ident: OsmIdentifier,
    val version: Int,
    val changeset: Long,
    val user: String,
    val uid: Int,
    val timestamp: String,
    val tags: Map<String, String>,
    val body: Body,
) {
    companion object {
        /** Copy the server-visible fields of a live object. Only for objects received from the server. */
        fun <B> from(obj: OsmBaseObject, body: B): OsmServerObject<B> = OsmServerObject(
            ident = obj.ident,
            version = obj.version,
            changeset = obj.changeset,
            user = obj.user,
            uid = obj.uid,
            timestamp = obj.timestamp,
            tags = obj.tags,
            body = body,
        )
    }
}

typealias OsmServerNode = OsmServerObject<LatLon>
typealias OsmServerWay = OsmServerObject<List<OsmIdentifier>>
typealias OsmServerRelation = OsmServerObject<List<OsmServerMember>>

val OsmServerNode.latLon: LatLon get() = body
@get:JvmName("wayNodeRefs")
val OsmServerWay.nodeRefs: List<OsmIdentifier> get() = body
@get:JvmName("relationMembers")
val OsmServerRelation.members: List<OsmServerMember> get() = body

fun OsmServerNode(node: OsmNode): OsmServerNode = OsmServerObject.from(node, node.latLon)
fun OsmServerWay(way: OsmWay): OsmServerWay = OsmServerObject.from(way, way.nodes.map { it.ident })
fun OsmServerRelation(rel: OsmRelation): OsmServerRelation =
    OsmServerObject.from(rel, rel.members.map { OsmServerMember(it) })

data class OsmServerData(
    val nodes: MutableList<OsmServerNode> = mutableListOf(),
    val ways: MutableList<OsmServerWay> = mutableListOf(),
    val relations: MutableList<OsmServerRelation> = mutableListOf(),
)
