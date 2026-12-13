// Port of Shared/OSMModels/OsmMapData.swift

package app.kwi.osm

import app.kwi.db.Database
import app.kwi.util.MainThread
import app.kwi.util.OSMPoint
import app.kwi.util.OSMRect
import app.kwi.util.OSMSize
import app.kwi.util.UrlSessionError
import app.kwi.util.UserPrefs
import app.kwi.util.XmlDocument
import app.kwi.util.appendingPathComponent
import app.kwi.util.appendingQueryItems
import app.kwi.util.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Date

class OsmUserStatistics {
    var user = ""
    var lastEdit: Date = Date(0)
    var editCount = 0
    var changeSets = HashSet<Long>()
    var changeSetsCount = 0
}

/** Progress reporting for downloads (MapViewProgress in Swift) */
interface MapViewProgress {
    fun progressIncrement(amount: Int = 1)
    fun progressDecrement()
}

/** Hooks into the app layer that the Swift code reached via AppDelegate */
object OsmMapDataHooks {
    /** Objects currently displayed on the map, used to limit the search in objectsContaining() */
    var shownObjects: () -> Collection<OsmBaseObject> = { emptyList() }

    /** Called 10 seconds after an edit to save the archive (mainView.save()) */
    var periodicSave: () -> Unit = {}

    /** mapView.discardStaleData() */
    var discardStaleData: () -> Unit = {}

    /** "Kwi 1.0" */
    var appNameAndVersion: () -> String = { "Kwi" }
}

private class ServerQuery {
    var quadList = ArrayList<QuadBox>()
    var rect = OSMRect.zero
}

class OsmMapData {

    sealed class Error(message: String) : Exception(message) {
        object unableToOpenDatabase : Error("OsmMapDataError.unableToOpenDatabase")
        object osmWayResolveToMapDataFoundNilNodeRefs : Error("OsmMapDataError.osmWayResolveToMapDataFoundNilNodeRefs")
        object osmWayResolveToMapDataCouldntFindNodeRef : Error("OsmMapDataError.osmWayResolveToMapDataCouldntFindNodeRef")
        class badURL(url: String) : Error("OsmMapDataError.badURL($url)")
        class otherError(val text: String) : Error(text)
        object badServerUpdateValue : Error("badServerUpdateValue")
        object badXML : Error("OsmMapDataError:badXML")
        class serverReturnedUnknownObjectId(id: OsmIdentifier) : Error("serverReturnedUnknownObjectId($id)")
        object serverSkippedDelete : Error("serverSkippedDelete")
        class versionMismatch(
            val extId: OsmExtendedIdentifier,
            val changesetID: Long,
            val localVersion: Int,
            val serverVersion: Int,
        ) : Error("Version mismatch: ${extId.type.string} ${extId.ident} (local $localVersion, server $serverVersion)")
    }

    var nodes = HashMap<OsmIdentifier, OsmNode>()
        private set
    var ways = HashMap<OsmIdentifier, OsmWay>()
        private set
    var relations = HashMap<OsmIdentifier, OsmRelation>()
        private set

    /** the regions of the map that we have previously downloaded */
    val region: QuadMap

    /** spatial index of OSM objects */
    val spatial: QuadMap
    val undoManager: MyUndoManager

    // undo comments
    var undoContextForComment: ((String) -> UndoContext)? = null
    var undoCommentCallback: ((Boolean, UndoContext) -> Unit)? = null

    private var previousDiscardDate = Date(0)
    private var periodicSavePending = false

    constructor() : this(QuadMap(encodingContentsOnSave = true), QuadMap(encodingContentsOnSave = false), MyUndoManager())

    internal constructor(region: QuadMap, spatial: QuadMap, undoManager: MyUndoManager) {
        this.region = region
        this.spatial = spatial
        this.undoManager = undoManager
        undoManager.mapData = this
        setupPeriodicSaveTimer()
    }

    // MARK: Utility

    fun resetServer(@Suppress("UNUSED_PARAMETER") host: OsmServer) {
        purgeSoft()
    }

    private fun setupPeriodicSaveTimer() {
        undoManager.onChange.subscribe(this) {
            if (!periodicSavePending) {
                periodicSavePending = true
                MainThread.asyncAfter(10.0) {
                    if (periodicSavePending) {
                        periodicSavePending = false
                        OsmMapDataHooks.periodicSave()
                    }
                }
            }
        }
    }

    fun wayCount() = ways.size
    fun nodeCount() = nodes.size
    fun relationCount() = relations.size

    fun obj(withExtendedIdentifier: OsmExtendedIdentifier): OsmBaseObject? = when (withExtendedIdentifier.type) {
        OSM_TYPE.NODE -> nodes[withExtendedIdentifier.ident]
        OSM_TYPE.WAY -> ways[withExtendedIdentifier.ident]
        OSM_TYPE.RELATION -> relations[withExtendedIdentifier.ident]
    }

    fun waysContaining(node: OsmNode): List<OsmWay> = ways.values.filter { w -> w.nodes.any { it === node } }

    fun objectsContaining(obj: OsmBaseObject): List<OsmBaseObject> {
        val result = ArrayList<OsmBaseObject>()
        if (obj is OsmNode) {
            // Don't scan everything: for performance reasons only consider visible objects
            for (o in OsmMapDataHooks.shownObjects()) {
                if (o is OsmWay && o.nodes.any { it === obj }) result.add(o)
            }
        }
        for (relation in relations.values) {
            if (relation.containsObject(obj)) result.add(relation)
        }
        return result
    }

    fun enumerateObjects(block: (OsmBaseObject) -> Unit) {
        for (n in nodes.values.toList()) block(n)
        for (w in ways.values.toList()) block(w)
        for (r in relations.values.toList()) block(r)
    }

    fun enumerateObjects(inRegion: OSMRect, block: (OsmBaseObject) -> Unit) {
        val bbox = inRegion
        if (bbox.origin.x < 180 && bbox.origin.x + bbox.size.width > 180) {
            val left = OSMRect(OSMPoint(bbox.origin.x, bbox.origin.y), OSMSize(180 - bbox.origin.x, bbox.size.height))
            val right = OSMRect(OSMPoint(-180.0, bbox.origin.y), OSMSize(bbox.origin.x + bbox.size.width - 180, bbox.size.height))
            enumerateObjects(left, block)
            enumerateObjects(right, block)
            return
        }
        spatial.findObjects(bbox, block)
    }

    fun tagKeys(): Set<String> {
        val set = HashSet<String>()
        for (o in nodes.values) set.addAll(o.tags.keys)
        for (o in ways.values) set.addAll(o.tags.keys)
        for (o in relations.values) set.addAll(o.tags.keys)
        return set
    }

    fun tagValues(forKey: String): Set<String> {
        val set = HashSet<String>()
        for (o in nodes.values) o.tags[forKey]?.let { set.add(it) }
        for (o in ways.values) o.tags[forKey]?.let { set.add(it) }
        for (o in relations.values) o.tags[forKey]?.let { set.add(it) }
        // special case for street names
        if (forKey == "addr:street") {
            for (o in ways.values) {
                if (o.tags["highway"] != null) o.tags["name"]?.let { set.add(it) }
            }
        }
        return set
    }

    fun userStatistics(forRegion: OSMRect): List<OsmUserStatistics> {
        val dict = HashMap<String, OsmUserStatistics>()
        enumerateObjects(forRegion) { base ->
            val date = base.dateForTimestamp()
            if (base.user.isEmpty()) return@enumerateObjects
            val stats = dict[base.user]
            if (stats != null) {
                stats.editCount += 1
                stats.changeSets.add(base.changeset)
                if (date.after(stats.lastEdit)) stats.lastEdit = date
                stats.changeSetsCount = stats.changeSets.size
            } else {
                val s = OsmUserStatistics()
                s.user = base.user
                s.changeSets = hashSetOf(base.changeset)
                s.lastEdit = date
                s.editCount = 1
                s.changeSetsCount = 1
                dict[base.user] = s
            }
        }
        return dict.values.toList()
    }

    fun clearCachedProperties() = enumerateObjects { it.clearCachedProperties() }

    fun modificationCount(): Int {
        var modifications = 0
        fun count(o: OsmBaseObject) {
            if (if (o.deleted) o.ident > 0 else o.isModified) modifications += 1
        }
        nodes.values.forEach(::count)
        ways.values.forEach(::count)
        relations.values.forEach(::count)
        val undoCount = undoManager.countUndoGroups
        return if (undoCount == 0) modifications else minOf(modifications, undoCount)
    }

    fun hasDataAwaitingUpload(): Boolean = changesetAsXml() != null

    // MARK: Editing

    fun setTags(dict: Map<String, String>, obj: OsmBaseObject) {
        val localDict = OsmTags.DictWithTagsTruncatedTo255(dict)
        registerUndoCommentString(tr("set tags"))
        undoManager.apply(OsmEditOperation.SetTags(obj, localDict))
    }

    private val userName get() = UserPrefs.shared.userName.value ?: ""

    fun createNode(atLocation: app.kwi.util.LatLon): OsmNode {
        val node = OsmNode.userCreated(userName, atLocation)
        node.mapData = this
        nodes[node.ident] = node
        registerUndoCommentString(tr("create node"))
        undoManager.apply(OsmEditOperation.SetDeleted(node, false))
        return node
    }

    fun createWay(): OsmWay {
        val way = OsmWay.userCreated(userName)
        way.mapData = this
        ways[way.ident] = way
        registerUndoCommentString(tr("create way"))
        undoManager.apply(OsmEditOperation.SetDeleted(way, false))
        return way
    }

    fun createRelation(): OsmRelation {
        val relation = OsmRelation.userCreated(userName)
        relation.mapData = this
        relations[relation.ident] = relation
        registerUndoCommentString(tr("create relation"))
        undoManager.apply(OsmEditOperation.SetDeleted(relation, false))
        return relation
    }

    fun removeFromParentRelationsUnsafe(obj: OsmBaseObject) {
        while (obj.parentRelations.isNotEmpty()) {
            val relation = obj.parentRelations.last()
            var memberIndex = 0
            while (memberIndex < relation.members.size) {
                val member = relation.members[memberIndex]
                if (member.obj === obj) {
                    deleteMemberInRelationUnsafe(relation, memberIndex, deletingRelationIfEmpty = true)
                    if (relation.deleted) break
                } else {
                    memberIndex += 1
                }
            }
        }
    }

    fun deleteNodeUnsafe(node: OsmNode) {
        registerUndoCommentString(tr("delete node"))
        removeFromParentRelationsUnsafe(node)
        undoManager.apply(OsmEditOperation.SetDeleted(node, true))
    }

    fun deleteWayUnsafe(way: OsmWay) {
        registerUndoCommentString(tr("delete way"))
        removeFromParentRelationsUnsafe(way)
        while (way.nodes.isNotEmpty()) {
            val node = way.nodes.last()
            deleteNodeInWayUnsafe(way, way.nodes.size - 1, preserveNode = node.hasInterestingTags())
        }
        undoManager.apply(OsmEditOperation.SetDeleted(way, true))
    }

    fun deleteRelationUnsafe(relation: OsmRelation) {
        val message = when {
            relation.isRestriction() -> tr("delete restriction")
            relation.isMultipolygon() -> tr("delete multipolygon")
            relation.isRoute() -> tr("delete route")
            else -> tr("delete relation")
        }
        registerUndoCommentString(message)
        removeFromParentRelationsUnsafe(relation)
        while (relation.members.isNotEmpty()) {
            undoManager.apply(OsmEditOperation.RemoveMember(relation, relation.members.size - 1))
        }
        undoManager.apply(OsmEditOperation.SetDeleted(relation, true))
    }

    fun addNodeUnsafe(node: OsmNode, way: OsmWay, index: Int) {
        registerUndoCommentString(tr("add node to way"))
        undoManager.apply(OsmEditOperation.AddNode(way, node, index))
    }

    fun deleteNodeInWayUnsafe(way: OsmWay, index: Int, preserveNode: Boolean) {
        registerUndoCommentString(tr("delete node from way"))
        val node = way.nodes[index]
        undoManager.apply(OsmEditOperation.RemoveNode(way, index))
        // if removing the node leads to 2 identical nodes being consecutive delete one of them as well
        while (index > 0 && index < way.nodes.size && way.nodes[index - 1] === way.nodes[index]) {
            undoManager.apply(OsmEditOperation.RemoveNode(way, index))
        }
        if (node.wayCount == 0 && !preserveNode) deleteNodeUnsafe(node)
    }

    // MARK: external editing commands

    fun setLatLon(latLon: app.kwi.util.LatLon, node: OsmNode) {
        registerUndoCommentString(tr("move"))
        undoManager.apply(OsmEditOperation.MoveNode(node, latLon))
    }

    fun addMemberUnsafe(member: OsmMember, relation: OsmRelation, index: Int) {
        registerUndoCommentString(tr("add object to relation"))
        undoManager.apply(OsmEditOperation.AddMember(relation, member, index))
        updateMultipolygonRelationRoles(relation)
    }

    fun deleteMemberInRelationUnsafe(relation: OsmRelation, index: Int, deletingRelationIfEmpty: Boolean) {
        if (deletingRelationIfEmpty && relation.members.size == 1) {
            deleteRelationUnsafe(relation)
        } else {
            registerUndoCommentString(tr("delete object from relation"))
            undoManager.apply(OsmEditOperation.RemoveMember(relation, index))
            updateMultipolygonRelationRoles(relation)
        }
    }

    fun updateMembersUnsafe(memberList: List<OsmMember>?, relation: OsmRelation?) {
        if (memberList != null && relation != null) {
            registerUndoCommentString(tr("update relation members"))
            undoManager.apply(OsmEditOperation.AssignMembers(relation, memberList))
        }
    }

    // MARK: Undo manager interface

    fun undo(): UndoContext? {
        val ctx = undoManager.undo()
        if (ctx != null) undoCommentCallback?.invoke(true, ctx)
        return ctx
    }

    fun redo(): UndoContext? {
        val ctx = undoManager.redo()
        if (ctx != null) undoCommentCallback?.invoke(false, ctx)
        return ctx
    }

    fun canUndo() = undoManager.canUndo
    fun canRedo() = undoManager.canRedo

    fun addChangeCallback(owner: Any, callback: () -> Unit) {
        undoManager.onChange.subscribe(owner) { callback() }
    }

    fun beginUndoGrouping() = undoManager.beginUndoGrouping()
    fun endUndoGrouping() = undoManager.endUndoGrouping()
    fun removeMostRecentRedo() = undoManager.removeMostRecentRedo()

    fun registerUndoCommentContext(context: UndoContext) = undoManager.registerUndoComment(context)

    fun registerUndoCommentString(comment: String) {
        undoContextForComment?.invoke(comment)?.let { registerUndoCommentContext(it) }
    }

    fun undoManagerDescription() = undoManager.toString()

    // MARK: Server query

    /**
     * Download any data not yet downloaded for the given region.
     * The completion callback may be called one or more times.
     */
    fun downloadMissingData(inRect: OSMRect, progress: MapViewProgress, didUpdate: (Throwable?) -> Unit) {
        val newQuads = region.missingQuads(inRect)
        if (newQuads.isEmpty()) return
        val queryList = coalesceQuadQueries(newQuads)
        for (query in queryList) {
            progress.progressIncrement(1)
            val rc = query.rect
            val url = OSM_SERVER.apiURL.appendingPathComponent("api/0.6/map").appendingQueryItems(
                mapOf("bbox" to "${rc.origin.x},${rc.origin.y},${rc.origin.x + rc.size.width},${rc.origin.y + rc.size.height}"),
            )
            mainScope.launch {
                var didGetData: Boolean
                try {
                    val data = OsmDownloader.osmData(url)
                    try {
                        saveAndMerge(data)
                        didGetData = true
                        didUpdate(null)
                    } catch (e: Exception) {
                        didGetData = false
                        didUpdate(e)
                    }
                } catch (e: Exception) {
                    didGetData = false
                    didUpdate(e)
                }
                for (quadBox in query.quadList) region.updateDownloadStatus(quadBox, didGetData)
                progress.progressDecrement()
                archiveModifiedData()
            }
        }
    }

    private val saveAndMergeMutex = Mutex()

    /** Saves data downloaded from the server to the database, then merges it into memory. Serialized. */
    suspend fun saveAndMerge(data: OsmServerData) {
        saveAndMergeMutex.withLock {
            withContext(mainDispatcher) { saveAndMergeSerially(data) }
        }
    }

    private suspend fun saveAndMergeSerially(data: OsmServerData) {
        fun isNew(d: OsmServerObject<*>, current: OsmBaseObject?) = current == null || current.version < d.version
        val saveNodes = data.nodes.filter { isNew(it, nodes[it.ident]) }
        val saveWays = data.ways.filter { isNew(it, ways[it.ident]) }
        val saveRelations = data.relations.filter { isNew(it, relations[it.ident]) }
        withContext(Dispatchers.IO) {
            Database.sync {
                writeDatabase(saveNodes, saveWays, saveRelations, emptyList(), emptyList(), emptyList(), false)
            }
        }
        // merge even if the save failed, so the user gets the data
        merge(data)
        // purge old data
        mainScope.launch {
            delay(1000)
            OsmMapDataHooks.discardStaleData()
        }
    }

    /** Downloads a relation along with all of its members. */
    suspend fun downloadMembers(relation: OsmRelation) {
        val url = OSM_SERVER.apiURL.appendingPathComponent("api/0.6/relation/${relation.ident}/full")
        val data = OsmDownloader.osmData(url)
        saveAndMerge(data)
    }

    /** Downloads fresh copies of the specified objects from the server and merges them. */
    suspend fun downloadFreshCopies(objects: Set<OsmBaseObject>) {
        val combined = OsmServerData()
        for (obj in objects) {
            if (obj.ident <= 0) continue
            var url = OSM_SERVER.apiURL.appendingPathComponent("api/0.6/${obj.osmType.string}/${obj.ident}")
            if (obj.osmType != OSM_TYPE.NODE) url = url.appendingPathComponent("full")
            try {
                val data = OsmDownloader.osmData(url)
                combined.nodes.addAll(data.nodes)
                combined.ways.addAll(data.ways)
                combined.relations.addAll(data.relations)
            } catch (e: Exception) {
                println("Failed to download ${obj.osmType.string} ${obj.ident}: $e")
            }
        }
        try {
            saveAndMerge(combined)
        } catch (e: Exception) {
        }
    }

    // MARK: Download

    fun merge(newData: OsmServerData) {
        if (newData.nodes.size + newData.ways.size + newData.relations.size == 0) return

        for (newNode in newData.nodes) {
            val currentNode = nodes[newNode.ident]
            if (currentNode != null) {
                if (currentNode.version < newNode.version) {
                    val bbox = currentNode.boundingBox
                    currentNode.serverUpdate(newNode)
                    spatial.updateMember(currentNode, bbox)
                }
            } else {
                val node = OsmNode(newNode)
                node.mapData = this
                nodes[node.ident] = node
                spatial.addMember(node)
            }
        }

        for (newWay in newData.ways) {
            val currentWay = ways[newWay.ident]
            if (currentWay != null) {
                if (currentWay.version < newWay.version) {
                    val bbox = currentWay.boundingBox
                    currentWay.serverUpdate(newWay)
                    currentWay.resolveToMapData(this)
                    spatial.updateMember(currentWay, bbox)
                }
            } else {
                val way = OsmWay(newWay)
                way.mapData = this
                way.resolveToMapData(this)
                ways[way.ident] = way
                spatial.addMember(way)
            }
        }

        for (newRelation in newData.relations) {
            val currentRelation = relations[newRelation.ident]
            if (currentRelation != null) {
                if (currentRelation.version < newRelation.version) {
                    val bbox = currentRelation.boundingBox
                    currentRelation.serverUpdate(newRelation)
                    spatial.updateMember(currentRelation, bbox)
                }
            } else {
                val relation = OsmRelation(newRelation)
                relation.mapData = this
                relations[relation.ident] = relation
                spatial.addMember(relation)
            }
        }

        // All relations need to be resolved against new objects and bounding boxes recomputed
        var didChange = true
        while (didChange) {
            didChange = false
            for (relation in relations.values) {
                val bbox = relation.boundingBox
                relation.clearCachedProperties()
                didChange = relation.resolveToMapData(this) || didChange
                spatial.updateMember(relation, bbox)
            }
        }
        invalidateParentRelationCache()
    }

    // MARK: Upload

    sealed class UploadContent {
        /** OSM objects from which XML is generated internally */
        class Objects(val objects: Set<OsmBaseObject>) : UploadContent()

        /** Pre-built XML (e.g. user-edited); uploaded as-is */
        class Xml(val doc: XmlDocument) : UploadContent()
    }

    /** Uploads the changes. Returns true if the server skipped any of our deletes because of if-unused. */
    private suspend fun uploadChangesetXml(xmlChanges: XmlDocument, changesetID: Long): Boolean {
        val postData: ByteArray
        try {
            postData = OSM_SERVER.putRequest("api/0.6/changeset/$changesetID/upload", emptyMap(), "POST", xmlChanges)
        } catch (e: UrlSessionError) {
            if (e.statusCode == 409 && e.text.startsWith("Version mismatch")) {
                // "Version mismatch: Provided %d, server had: %d of %[a-zA-Z] %lld"
                val m = Regex("Version mismatch: Provided (\\d+), server had: (\\d+) of (\\w+) (-?\\d+)").find(e.text)
                    ?: throw Error.badServerUpdateValue
                val extId = OsmExtendedIdentifier(OSM_TYPE.fromString(m.groupValues[3].lowercase()), m.groupValues[4].toLong())
                throw Error.versionMismatch(extId, changesetID, m.groupValues[1].toInt(), m.groupValues[2].toInt())
            }
            throw e
        }
        val response = String(postData, Charsets.UTF_8)
        if (!response.startsWith("<?xml")) throw Error.otherError(response)
        val diffDoc = XmlDocument.parse(postData)
        val diffResult = diffDoc.rootElement()
        if (diffResult.name != "diffResult") throw Error.otherError("Upload failed: invalid server response")

        return withContext(mainDispatcher) {
            val timestamp = Date()
            val userName = UserPrefs.shared.userName.value ?: ""
            val sqlUpdate = LinkedHashMap<OsmBaseObject, Boolean>()
            var skippedDelete = false
            for (element in diffResult.children) {
                val oldId = element.attribute("old_id")?.toLongOrNull()
                val newId = (element.attribute("new_id") ?: "0").toLongOrNull()
                val newVersion = (element.attribute("new_version") ?: "0").toIntOrNull()
                if (oldId == null || newId == null || newVersion == null) continue
                skippedDelete = when (element.name) {
                    "node" -> updateObjectDictionary(nodes, oldId, newId, newVersion, changesetID, userName, timestamp, sqlUpdate)
                    "way" -> updateObjectDictionary(ways, oldId, newId, newVersion, changesetID, userName, timestamp, sqlUpdate)
                    "relation" -> updateObjectDictionary(relations, oldId, newId, newVersion, changesetID, userName, timestamp, sqlUpdate)
                    else -> false
                } || skippedDelete
            }
            updateSql(sqlUpdate)
            skippedDelete
        }
    }

    /** can be called by UploadViewController to manually close a changeset that had errors. */
    suspend fun closeChangeset(changesetID: Long) {
        OSM_SERVER.putRequest("api/0.6/changeset/$changesetID/close", emptyMap(), "PUT", null)
    }

    private fun <T : OsmBaseObject> updateObjectDictionary(
        dictionary: HashMap<OsmIdentifier, T>,
        oldId: OsmIdentifier,
        newId: OsmIdentifier,
        newVersion: Int,
        changeset: Long,
        user: String,
        timestamp: Date,
        sqlUpdate: MutableMap<OsmBaseObject, Boolean>,
    ): Boolean {
        val obj = dictionary[oldId] ?: throw Error.serverReturnedUnknownObjectId(oldId)
        if (newVersion == 0 && newId == 0L) {
            dictionary.remove(obj.ident)
            sqlUpdate[obj] = false
            return false
        }
        if (obj.deleted) {
            // delete skipped because of if-unused
            dictionary.remove(oldId)
            sqlUpdate[obj] = false
            return true
        }
        obj.serverUpdate(newId, newVersion, changeset, user, timestamp)
        sqlUpdate[obj] = true
        if (oldId != newId) {
            dictionary.remove(oldId)
            dictionary[obj.ident] = obj
        }
        obj.resetModified()
        return false
    }

    class OsmServerError(message: String) : Exception(message)

    /** Create a new changeset to upload to, or refresh the tags of one left open by a previous attempt */
    private suspend fun openChangeset(pendingID: Long?, comment: String, source: String, imagery: String, locale: String): Long {
        val tags = LinkedHashMap<String, String>()
        tags["created_by"] = OsmMapDataHooks.appNameAndVersion()
        if (comment.isNotEmpty()) tags["comment"] = comment
        if (imagery.isNotEmpty()) tags["imagery_used"] = imagery
        if (source.isNotEmpty()) tags["source"] = source
        if (locale.isNotEmpty()) tags["locale"] = locale
        val xmlCreate = OsmXmlGenerator.createXml("changeset", tags)
        if (pendingID != null) {
            try {
                OSM_SERVER.putRequest("api/0.6/changeset/$pendingID", emptyMap(), "PUT", xmlCreate)
                return pendingID
            } catch (e: UrlSessionError) {
                // The server closes idle changesets after an hour, so fall through and open a new one
            }
        }
        val putData = OSM_SERVER.putRequest("api/0.6/changeset/create", emptyMap(), "PUT", xmlCreate)
        val responseString = String(putData, Charsets.UTF_8)
        return responseString.trim().toLongOrNull()
            ?: throw OsmServerError("OsmServerError.changesetIdNotDecimal($responseString")
    }

    suspend fun uploadChangeset(
        content: UploadContent,
        comment: String,
        source: String,
        imagery: String,
        generator: String,
        locale: String,
        groupIds: Set<Int>,
        pendingChangesetID: Long? = null,
    ): Long {
        val changesetID = openChangeset(pendingChangesetID, comment, source, imagery, locale)
        val skippedDelete = when (content) {
            is UploadContent.Xml -> {
                addChangesetId(changesetID, content.doc)
                uploadChangesetXml(content.doc, changesetID)
            }
            is UploadContent.Objects -> {
                val xml = withContext(mainDispatcher) { OsmXmlGenerator.createXmlFor(content.objects, generator) }
                    ?: throw Error.badXML
                addChangesetId(changesetID, xml)
                uploadChangesetXml(xml, changesetID)
            }
        }
        closeChangeset(changesetID)
        withContext(mainDispatcher) { undoManager.removeGroups(groupIds) }
        if (skippedDelete) throw Error.serverSkippedDelete
        return changesetID
    }

    /** Upload the given groups of connected objects. */
    suspend fun uploadChangeset(
        groups: List<ConnectedObjects>,
        comment: String,
        source: String,
        imagery: String,
        generator: String,
        locale: String,
        pendingChangesetID: Long? = null,
    ): Long {
        val objects = HashSet<OsmBaseObject>()
        val groupIds = HashSet<Int>()
        for (g in groups) {
            objects.addAll(g.objects)
            groupIds.addAll(g.undoGroups)
        }
        return uploadChangeset(UploadContent.Objects(objects), comment, source, imagery, generator, locale, groupIds, pendingChangesetID)
    }

    fun changesetAsXml(): String? =
        OsmXmlGenerator.createXmlFor(nodes.values, ways.values, relations.values, OsmMapDataHooks.appNameAndVersion())
            ?.xmlString(pretty = true)

    // MARK: Init/Save/Restore

    internal fun modifiedObjects(): Triple<List<OsmNode>, List<OsmWay>, List<OsmRelation>> {
        val undoObjects = HashSet(undoManager.objectRefs())
        val modWays = undoObjects.filterIsInstance<OsmWay>()
        for (way in modWays) undoObjects.addAll(way.nodes)
        // relation members referenced only by ref aren't needed; ways need their nodes
        return Triple(
            undoObjects.filterIsInstance<OsmNode>(),
            modWays,
            undoObjects.filterIsInstance<OsmRelation>(),
        )
    }

    private fun purgeExceptUndo() {
        for (rel in relations.values) rel.deresolveRefs()
        nodes.clear()
        ways.clear()
        relations.clear()
        region.rootQuad.reset()
        spatial.rootQuad.reset()
        if (Database.enabled) Database.async { Database.delete("") }
    }

    fun purgeHard() {
        purgeExceptUndo()
        undoManager.removeAllActions()
    }

    fun purgeSoft() {
        val dirty = HashSet<OsmBaseObject>()
        nodes.values.filterTo(dirty) { it.isModified }
        ways.values.filterTo(dirty) { it.isModified }
        relations.values.filterTo(dirty) { it.isModified }
        dirty.addAll(undoManager.objectRefs())
        dirty.addAll(dirty.flatMap { (it as? OsmWay)?.nodes ?: emptyList() })

        purgeExceptUndo()

        for (obj in dirty) {
            when (obj) {
                is OsmNode -> nodes[obj.ident] = obj
                is OsmWay -> ways[obj.ident] = obj
                is OsmRelation -> relations[obj.ident] = obj
            }
        }
        for (node in nodes.values) node.wayCount = 0
        for (way in ways.values) for (node in way.nodes) node.wayCount += 1
        for (rel in dirty) if (rel is OsmRelation) rel.resolveToMapData(this)
        for (obj in dirty) if (!obj.deleted) spatial.addMember(obj)

        val serverData = unmodifiedServerData()
        if (Database.enabled) {
            Database.async {
                writeDatabase(serverData.nodes, serverData.ways, serverData.relations, emptyList(), emptyList(), emptyList(), false)
            }
        }
    }

    /** The server copy of every server-originated object, for writing to the database. */
    fun unmodifiedServerData(): OsmServerData = OsmServerData(
        nodes = nodes.values.mapNotNull { if (it.ident > 0) (it.serverObject ?: OsmServerNode(it)) else null }.toMutableList(),
        ways = ways.values.mapNotNull { if (it.ident > 0) (it.serverObject ?: OsmServerWay(it)) else null }.toMutableList(),
        relations = relations.values.mapNotNull { if (it.ident > 0) (it.serverObject ?: OsmServerRelation(it)) else null }.toMutableList(),
    )

    /** after uploading a changeset we have to update the SQL database to reflect the changes the server replied with */
    private fun updateSql(sqlUpdate: Map<OsmBaseObject, Boolean>) {
        val saveNodes = ArrayList<OsmServerNode>()
        val saveWays = ArrayList<OsmServerWay>()
        val saveRelations = ArrayList<OsmServerRelation>()
        val deleteNodes = ArrayList<OsmIdentifier>()
        val deleteWays = ArrayList<OsmIdentifier>()
        val deleteRelations = ArrayList<OsmIdentifier>()
        for ((obj, insert) in sqlUpdate) {
            when (obj) {
                is OsmNode -> if (insert) saveNodes.add(OsmServerNode(obj)) else deleteNodes.add(obj.ident)
                is OsmWay -> if (insert) saveWays.add(OsmServerWay(obj)) else deleteWays.add(obj.ident)
                is OsmRelation -> if (insert) saveRelations.add(OsmServerRelation(obj)) else deleteRelations.add(obj.ident)
            }
        }
        val ok = if (Database.enabled) {
            Database.sync { writeDatabase(saveNodes, saveWays, saveRelations, deleteNodes, deleteWays, deleteRelations, true) }
        } else {
            true
        }
        if (!ok) region.rootQuad.reset()
        archiveModifiedData()
    }

    fun archiveModifiedData() {
        OsmMapDataArchiver.saveArchive(this)
        periodicSavePending = false
    }

    // Parent relations structure

    private var _parentRelationCache: Map<OsmExtendedIdentifier, List<OsmRelation>>? = null

    fun parentRelations(obj: OsmExtendedIdentifier): List<OsmRelation> {
        if (_parentRelationCache == null) _parentRelationCache = buildParentRelationCache()
        return _parentRelationCache!![obj] ?: emptyList()
    }

    fun invalidateParentRelationCache() {
        _parentRelationCache = null
    }

    private fun buildParentRelationCache(): Map<OsmExtendedIdentifier, List<OsmRelation>> {
        val cache = HashMap<OsmExtendedIdentifier, MutableList<OsmRelation>>()
        for (relation in relations.values) {
            for (member in relation.members) {
                val obj = member.obj ?: continue
                val list = cache.getOrPut(obj.extendedIdentifier) { ArrayList() }
                if (!list.contains(relation)) list.add(relation)
            }
        }
        return cache
    }

    fun consistencyCheck() {}

    // MARK: - Discard stale data

    /** Returns true if any objects were discarded */
    fun discardStaleData(
        maxObjects: Int = 100000,
        maxAge: Int = 24 * 60 * 60,
        protectedObjects: Set<OsmBaseObject> = emptySet(),
    ): Boolean {
        val minTimeBetweenDiscards = 60.0
        if (modificationCount() > 0) return false
        val undoObjects = undoManager.objectRefs()

        val protected = HashSet(protectedObjects)
        protectedObjects.filterIsInstance<OsmWay>().forEach { protected.addAll(it.nodes) }

        val now = Date()
        if ((now.time - previousDiscardDate.time) / 1000.0 < minTimeBetweenDiscards) return false

        var oldest = Date(now.time - maxAge * 1000L)
        var fraction = (nodes.size + ways.size + relations.size).toDouble() / maxObjects
        if (fraction <= 1.0) {
            fraction = 0.0
        } else {
            fraction = 1.0 - 1.0 / fraction
            if (fraction < 0.3) fraction = 0.3
        }

        var didDeresolveRelations = false
        var didExpand = false
        while (true) {
            val newOldest = region.discardOldestQuads(fraction, oldest)
            if (newOldest == null) {
                if (!didExpand) return false
                break
            }
            oldest = newOldest
            previousDiscardDate = Date(Long.MAX_VALUE)

            val removeRelations = ArrayList<OsmIdentifier>()
            val removeWays = ArrayList<OsmIdentifier>()
            val removeNodes = ArrayList<OsmIdentifier>()

            for ((ident, relation) in relations) {
                if (relation.isModified || undoObjects.contains(relation) || protected.contains(relation)) continue
                var covered = false
                for (obj in relation.allMemberObjects()) {
                    if (obj is OsmNode) {
                        if (region.pointIsCovered(obj.location())) {
                            covered = true
                            break
                        }
                    } else if (obj is OsmWay) {
                        if (region.anyNodeIsCovered(obj.nodes)) {
                            covered = true
                            break
                        }
                    }
                }
                if (!covered) removeRelations.add(ident)
            }

            for ((ident, way) in ways) {
                if (way.isModified || undoObjects.contains(way) || protected.contains(way)) continue
                if (!region.anyNodeIsCovered(way.nodes)) {
                    removeWays.add(ident)
                    for (node in way.nodes) node.wayCount -= 1
                }
            }

            for ((ident, node) in nodes) {
                if (node.isModified || undoObjects.contains(node) || protected.contains(node)) continue
                if (node.wayCount == 0 && !region.pointIsCovered(node.location())) removeNodes.add(ident)
            }

            if (!didDeresolveRelations && removeNodes.size + removeWays.size + removeRelations.size > 0) {
                for (relation in relations.values) relation.deresolveRefs()
                didDeresolveRelations = true
            }

            for (k in removeNodes) nodes.remove(k)
            for (k in removeWays) ways.remove(k)
            for (k in removeRelations) relations.remove(k)

            if ((nodes.size + ways.size + relations.size).toDouble() < maxObjects * 1.3) {
                if (!didExpand && !didDeresolveRelations && removeNodes.size + removeWays.size + removeRelations.size == 0) {
                    previousDiscardDate = now
                    return false
                }
                break
            }
            didExpand = true
            fraction = 0.3
        }

        spatial.deleteObjects { obj ->
            when (obj) {
                is OsmNode -> nodes[obj.ident] == null
                is OsmWay -> ways[obj.ident] == null
                is OsmRelation -> relations[obj.ident] == null
                else -> true
            }
        }

        for (relation in relations.values) {
            val bbox = relation.boundingBox
            relation.clearCachedProperties()
            relation.resolveToMapData(this)
            spatial.updateMember(relation, bbox)
        }
        invalidateParentRelationCache()

        val serverData = unmodifiedServerData()
        if (Database.enabled) {
            Database.async {
                try {
                    Database.delete("tmp")
                    val tmpPath: String
                    Database("tmp").use { db2 ->
                        tmpPath = db2.path
                        db2.createTables()
                        db2.save(serverData.nodes, serverData.ways, serverData.relations, emptyList(), emptyList(), emptyList(), false)
                    }
                    val realPath = Database.databasePath("")
                    if (!File(tmpPath).renameTo(File(realPath))) println("failed to rename SQL database")
                } catch (e: Exception) {
                    println("failed to recreate SQL database")
                    return@async
                }
                MainThread.async { previousDiscardDate = Date() }
            }
        } else {
            previousDiscardDate = Date()
        }
        return true
    }

    companion object {
        /** Dispatcher for "MainActor" work. Android sets this to Dispatchers.Main. */
        var mainDispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.Unconfined

        val mainScope: CoroutineScope get() = CoroutineScope(mainDispatcher)

        /** returns a list of ServerQuery objects */
        private fun coalesceQuadQueries(quadList: List<QuadBox>): List<ServerQuery> {
            val queries = quadList.map { quad ->
                ServerQuery().also {
                    it.quadList = arrayListOf(quad)
                    it.rect = quad.rect
                }
            }.toMutableList()
            var merged = true
            while (merged) {
                merged = false
                var i = 0
                while (i < queries.size) {
                    val q = queries[i]
                    val j = queries.indices.firstOrNull { it != i && q.rect.sharesEdge(queries[it].rect) }
                    if (j != null) {
                        val other = queries[j]
                        q.rect = q.rect.union(other.rect)
                        q.quadList.addAll(other.quadList)
                        queries.removeAt(j)
                        if (j < i) i -= 1
                        merged = true
                    } else {
                        i += 1
                    }
                }
            }
            return queries
        }

        /** Adds a changeset=* value to each node/way/relation in the XML */
        private fun addChangesetId(changesetID: Long, xmlDoc: XmlDocument) {
            for (changeType in xmlDoc.rootElement().children) {
                for (osmObject in changeType.children) osmObject.setAttribute("changeset", changesetID.toString())
            }
        }

        /** Writes to the database. Must be called on the database thread. Returns false on failure. */
        fun writeDatabase(
            saveNodes: List<OsmServerNode>,
            saveWays: List<OsmServerWay>,
            saveRelations: List<OsmServerRelation>,
            deleteNodes: List<OsmIdentifier>,
            deleteWays: List<OsmIdentifier>,
            deleteRelations: List<OsmIdentifier>,
            isUpdate: Boolean,
        ): Boolean {
            if (!Database.enabled) return true
            if (saveNodes.size + saveWays.size + saveRelations.size + deleteNodes.size + deleteWays.size + deleteRelations.size == 0) {
                return true
            }
            return try {
                Database("").use { db ->
                    db.createTables()
                    db.save(saveNodes, saveWays, saveRelations, deleteNodes, deleteWays, deleteRelations, isUpdate)
                }
                true
            } catch (e: Exception) {
                println("sql save failed: $e")
                false
            }
        }

        /** Load the archived edits plus the SQL cache */
        fun withArchivedData(): OsmMapData {
            val mapData = OsmMapDataArchiver.loadArchive()
            if (mapData.spatial.countOfObjects() > 0) mapData.spatial.rootQuad.reset()
            mapData.setObjectMapDataReferences()
            for (relation in mapData.relations.values) relation.resolveToMapData(mapData)
            mapData.enumerateObjects { if (!it.deleted) mapData.spatial.addMember(it) }
            if (Database.enabled) {
                try {
                    val newData = Database("").use { db ->
                        db.createTables()
                        OsmServerData(db.queryNodes().toMutableList(), db.queryWays().toMutableList(), db.queryRelations().toMutableList())
                    }
                    mapData.merge(newData)
                } catch (e: Exception) {
                    println("Unable to read database: recreating from scratch: $e")
                    try {
                        Database.delete("")
                    } catch (e2: Exception) {
                    }
                    mapData.purgeSoft()
                }
            }
            return mapData
        }
    }

    internal fun setObjectMapDataReferences() {
        for (n in nodes.values) n.mapData = this
        for (w in ways.values) w.mapData = this
        for (r in relations.values) r.mapData = this
    }

    /** Used by the archiver to install restored objects */
    internal fun installArchived(n: Map<OsmIdentifier, OsmNode>, w: Map<OsmIdentifier, OsmWay>, r: Map<OsmIdentifier, OsmRelation>) {
        nodes = HashMap(n)
        ways = HashMap(w)
        relations = HashMap(r)
    }
}
