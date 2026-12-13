// Port of Shared/OSMModels/OsmMapDataArchiver.swift
//
// iOS uses NSKeyedArchiver. Kwi stores the user's edits (modified objects, the
// downloaded-region quad tree and the undo/redo stacks) as JSON.

package app.kwi.osm

import app.kwi.util.ArchivePath
import app.kwi.util.Json
import app.kwi.util.LatLon
import app.kwi.util.OSMPoint
import app.kwi.util.OSMTransform
import java.io.File

class MapDataError(message: String) : Exception(message) {
    companion object {
        val archiveDoesNotExist = MapDataError("MapDataError.archiveDoesNotExist")
        val archiveCannotBeRead = MapDataError("MapDataError.archiveCannotBeRead")
        val archiveCannotBeDecoded = MapDataError("MapDataError.archiveCannotBeDecoded")
    }
}

object OsmMapDataArchiver {
    private const val FORMAT_VERSION = 1

    fun archiveFile(): File = ArchivePath.OsmDataArchive.file()

    // MARK: encode

    private fun header(o: OsmBaseObject): LinkedHashMap<String, Any?> = linkedMapOf(
        "id" to o.ident,
        "user" to o.user,
        "timestamp" to o.timestamp,
        "version" to o.version,
        "changeset" to o.changeset,
        "uid" to o.uid,
        "visible" to o.visible,
        "tags" to o.tags,
        "deleted" to o.deleted,
        "modified" to o.isModified,
    )

    private fun serverHeader(s: OsmServerObject<*>): LinkedHashMap<String, Any?> = linkedMapOf(
        "id" to s.ident,
        "version" to s.version,
        "changeset" to s.changeset,
        "user" to s.user,
        "uid" to s.uid,
        "timestamp" to s.timestamp,
        "tags" to s.tags,
    )

    private fun memberDict(type: OSM_TYPE, ref: Long, role: String?) =
        mapOf("type" to type.string, "ref" to ref, "role" to role)

    private fun encodeNode(n: OsmNode) = header(n).apply {
        put("lat", n.latLon.lat)
        put("lon", n.latLon.lon)
        n.serverObject?.let { s -> put("server", serverHeader(s).apply { put("lat", s.latLon.lat); put("lon", s.latLon.lon) }) }
    }

    private fun encodeWay(w: OsmWay) = header(w).apply {
        put("nodes", w.nodes.map { it.ident })
        w.serverObject?.let { s -> put("server", serverHeader(s).apply { put("nodes", s.nodeRefs) }) }
    }

    private fun encodeRelation(r: OsmRelation) = header(r).apply {
        put("members", r.members.map { memberDict(it.type, it.ref, it.role) })
        r.serverObject?.let { s ->
            put("server", serverHeader(s).apply { put("members", s.members.map { memberDict(it.type, it.ref, it.role) }) })
        }
    }

    private fun ref(o: OsmBaseObject) = mapOf("type" to o.osmType.string, "id" to o.ident)

    private fun encodeOp(op: OsmEditOperation): Map<String, Any?> = when (op) {
        is OsmEditOperation.SetDeleted -> mapOf("op" to "setDeleted", "obj" to ref(op.obj), "bool" to op.deleted)
        is OsmEditOperation.SetTags -> mapOf("op" to "setTags", "obj" to ref(op.obj), "tags" to op.tags)
        is OsmEditOperation.MoveNode -> mapOf("op" to "moveNode", "node" to ref(op.node), "lat" to op.to.lat, "lon" to op.to.lon)
        is OsmEditOperation.AddNode -> mapOf("op" to "addNode", "way" to ref(op.way), "node" to ref(op.node), "index" to op.index)
        is OsmEditOperation.RemoveNode -> mapOf("op" to "removeNode", "way" to ref(op.way), "index" to op.index)
        is OsmEditOperation.AssignMembers -> mapOf(
            "op" to "assignMembers", "relation" to ref(op.relation),
            "members" to op.members.map { memberDict(it.type, it.ref, it.role) },
        )
        is OsmEditOperation.AddMember -> mapOf(
            "op" to "addMember", "relation" to ref(op.relation),
            "member" to memberDict(op.member.type, op.member.ref, op.member.role), "index" to op.index,
        )
        is OsmEditOperation.RemoveMember -> mapOf("op" to "removeMember", "relation" to ref(op.relation), "index" to op.index)
        is OsmEditOperation.Comment -> {
            val ctx = op.context
            val t = ctx.mapTransform
            mapOf(
                "op" to "comment",
                "comment" to ctx.comment,
                "transform" to listOf(t.a, t.b, t.c, t.d, t.tx, t.ty),
                "pushpin" to ctx.pushpinPoint?.let { listOf(it.x, it.y) },
                "node" to ctx.selections.node?.let { ref(it) },
                "way" to ctx.selections.way?.let { ref(it) },
                "relation" to ctx.selections.relation?.let { ref(it) },
            )
        }
    }

    fun encode(mapData: OsmMapData): String {
        val (nodes, ways, relations) = mapData.modifiedObjects()
        val um = mapData.undoManager
        val dict = linkedMapOf<String, Any?>(
            "format" to FORMAT_VERSION,
            "nodes" to nodes.map { encodeNode(it) },
            "ways" to ways.map { encodeWay(it) },
            "relations" to relations.map { encodeRelation(it) },
            "region" to mapData.region.rootQuad.toArchive(),
            "undo" to mapOf(
                "runLoopCounter" to um.runLoopCounter,
                "undoStack" to um.undoStack.map { mapOf("group" to it.group, "action" to encodeOp(it.type)) },
                "redoStack" to um.redoStack.map { mapOf("group" to it.group, "action" to encodeOp(it.type)) },
            ),
        )
        return Json.stringify(dict)
    }

    fun saveArchive(mapData: OsmMapData): Boolean = try {
        val text = encode(mapData)
        val file = archiveFile()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(text)
        tmp.renameTo(file)
    } catch (e: Exception) {
        println("archive save failed: $e")
        false
    }

    // MARK: decode

    private fun Map<String, Any?>.long(k: String) = (this[k] as? Number)?.toLong() ?: 0L
    private fun Map<String, Any?>.int(k: String) = (this[k] as? Number)?.toInt() ?: 0
    private fun Map<String, Any?>.double(k: String) = (this[k] as? Number)?.toDouble() ?: 0.0
    private fun Map<String, Any?>.str(k: String) = this[k] as? String ?: ""

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.tags(): Map<String, String> =
        (this["tags"] as? Map<String, Any?>)?.mapValues { it.value.toString() } ?: emptyMap()

    @Suppress("UNCHECKED_CAST")
    private fun Map<String, Any?>.list(k: String): List<Any?> = this[k] as? List<Any?> ?: emptyList()

    @Suppress("UNCHECKED_CAST")
    private fun Any?.dict(): Map<String, Any?>? = this as? Map<String, Any?>

    private fun decodeMember(m: Map<String, Any?>) =
        OsmServerMember(OSM_TYPE.fromString(m.str("type")), m.long("ref"), m["role"] as? String)

    @Suppress("UNCHECKED_CAST")
    fun decode(text: String): OsmMapData {
        val root = Json.parseToNative(text).dict() ?: throw MapDataError.archiveCannotBeDecoded
        val nodes = LinkedHashMap<Long, OsmNode>()
        val ways = LinkedHashMap<Long, OsmWay>()
        val relations = LinkedHashMap<Long, OsmRelation>()

        for (item in root.list("nodes")) {
            val d = item.dict() ?: continue
            val n = OsmNode(d.int("version"), d.long("changeset"), d.str("user"), d.int("uid"), d.long("id"), d.str("timestamp"),
                d.tags(), LatLon(lon = d.double("lon"), lat = d.double("lat")), d["deleted"] as? Boolean ?: false)
            n.restoreArchivedState(d["visible"] as? Boolean ?: true, d["modified"] as? Boolean ?: false)
            d["server"].dict()?.let { s ->
                n.serverObject = OsmServerObject(s.long("id"), s.int("version"), s.long("changeset"), s.str("user"), s.int("uid"),
                    s.str("timestamp"), s.tags(), LatLon(lon = s.double("lon"), lat = s.double("lat")))
            }
            nodes[n.ident] = n
        }
        for (item in root.list("ways")) {
            val d = item.dict() ?: continue
            val w = OsmWay(d.int("version"), d.long("changeset"), d.str("user"), d.int("uid"), d.long("id"), d.str("timestamp"),
                d.tags(), emptyList(), d["deleted"] as? Boolean ?: false)
            w.restoreArchivedState(d["visible"] as? Boolean ?: true, d["modified"] as? Boolean ?: false)
            val wayNodes = d.list("nodes").mapNotNull { nodes[(it as Number).toLong()] }
            w.setNodesForArchive(wayNodes)
            d["server"].dict()?.let { s ->
                w.serverObject = OsmServerObject(s.long("id"), s.int("version"), s.long("changeset"), s.str("user"), s.int("uid"),
                    s.str("timestamp"), s.tags(), s.list("nodes").map { (it as Number).toLong() })
            }
            ways[w.ident] = w
        }
        for (item in root.list("relations")) {
            val d = item.dict() ?: continue
            val members = d.list("members").mapNotNull { it.dict()?.let { m -> OsmMember(decodeMember(m)) } }
            val r = OsmRelation(d.int("version"), d.long("changeset"), d.str("user"), d.int("uid"), d.long("id"), d.str("timestamp"),
                d.tags(), members, d["deleted"] as? Boolean ?: false)
            r.restoreArchivedState(d["visible"] as? Boolean ?: true, d["modified"] as? Boolean ?: false)
            d["server"].dict()?.let { s ->
                r.serverObject = OsmServerObject(s.long("id"), s.int("version"), s.long("changeset"), s.str("user"), s.int("uid"),
                    s.str("timestamp"), s.tags(), s.list("members").mapNotNull { it.dict()?.let { m -> decodeMember(m) } })
            }
            relations[r.ident] = r
        }

        val region = root["region"].dict()?.let { QuadBox.fromArchive(it) } ?: QuadBox()
        val undoManager = MyUndoManager()
        val mapData = OsmMapData(QuadMap(region, true), QuadMap(QuadBox(), false), undoManager)
        mapData.installArchived(nodes, ways, relations)

        fun lookup(r: Any?): OsmBaseObject? {
            val d = r.dict() ?: return null
            val id = d.long("id")
            return when (d.str("type")) {
                "node" -> nodes[id]
                "way" -> ways[id]
                "relation" -> relations[id]
                else -> null
            }
        }

        fun decodeOp(d: Map<String, Any?>): OsmEditOperation? {
            return when (d.str("op")) {
                "setDeleted" -> lookup(d["obj"])?.let { OsmEditOperation.SetDeleted(it, d["bool"] as? Boolean ?: false) }
                "setTags" -> lookup(d["obj"])?.let { OsmEditOperation.SetTags(it, d.tags()) }
                "moveNode" -> (lookup(d["node"]) as? OsmNode)?.let {
                    OsmEditOperation.MoveNode(it, LatLon(lon = d.double("lon"), lat = d.double("lat")))
                }
                "addNode" -> {
                    val way = lookup(d["way"]) as? OsmWay ?: return null
                    val node = lookup(d["node"]) as? OsmNode ?: return null
                    OsmEditOperation.AddNode(way, node, d.int("index"))
                }
                "removeNode" -> (lookup(d["way"]) as? OsmWay)?.let { OsmEditOperation.RemoveNode(it, d.int("index")) }
                "assignMembers" -> (lookup(d["relation"]) as? OsmRelation)?.let { rel ->
                    OsmEditOperation.AssignMembers(rel, d.list("members").mapNotNull { m -> m.dict()?.let { OsmMember(decodeMember(it)) } })
                }
                "addMember" -> {
                    val rel = lookup(d["relation"]) as? OsmRelation ?: return null
                    val m = d["member"].dict() ?: return null
                    OsmEditOperation.AddMember(rel, OsmMember(decodeMember(m)), d.int("index"))
                }
                "removeMember" -> (lookup(d["relation"]) as? OsmRelation)?.let { OsmEditOperation.RemoveMember(it, d.int("index")) }
                "comment" -> {
                    val t = d.list("transform").map { (it as Number).toDouble() }
                    if (t.size != 6) return null
                    val p = d.list("pushpin").map { (it as Number).toDouble() }
                    OsmEditOperation.Comment(
                        UndoContext(
                            comment = d.str("comment"),
                            mapTransform = OSMTransform(t[0], t[1], t[2], t[3], t[4], t[5]),
                            pushpinPoint = if (p.size == 2) OSMPoint(p[0], p[1]) else null,
                            selections = Selections(
                                node = lookup(d["node"]) as? OsmNode,
                                way = lookup(d["way"]) as? OsmWay,
                                relation = lookup(d["relation"]) as? OsmRelation,
                            ),
                        ),
                    )
                }
                else -> null
            }
        }

        root["undo"].dict()?.let { u ->
            undoManager.runLoopCounter = u.int("runLoopCounter")
            for (item in u.list("undoStack")) {
                val d = item.dict() ?: continue
                val op = d["action"].dict()?.let { decodeOp(it) } ?: continue
                undoManager.undoStack.add(UndoAction(op, d.int("group")))
            }
            for (item in u.list("redoStack")) {
                val d = item.dict() ?: continue
                val op = d["action"].dict()?.let { decodeOp(it) } ?: continue
                undoManager.redoStack.add(UndoAction(op, d.int("group")))
            }
        }
        return mapData
    }

    fun loadArchive(): OsmMapData {
        val file = archiveFile()
        if (!file.exists()) throw MapDataError.archiveDoesNotExist
        val text = try {
            file.readText()
        } catch (e: Exception) {
            throw MapDataError.archiveCannotBeRead
        }
        return try {
            decode(text)
        } catch (e: MapDataError) {
            throw e
        } catch (e: Exception) {
            throw MapDataError.archiveCannotBeDecoded
        }
    }
}
