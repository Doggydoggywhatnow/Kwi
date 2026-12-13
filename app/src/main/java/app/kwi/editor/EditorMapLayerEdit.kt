// Port of Shared/EditorLayer/EditorMapLayer+Edit.swift

package app.kwi.editor

import app.kwi.map.lat2latp
import app.kwi.map.latp2lat
import app.kwi.osm.EditAction
import app.kwi.osm.EditActionWithNode
import app.kwi.osm.EditError
import app.kwi.osm.GEOMETRY
import app.kwi.osm.NodeDirection
import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmRelation
import app.kwi.osm.OsmTags
import app.kwi.osm.OsmWay
import app.kwi.osm.canAdd
import app.kwi.osm.canAddNode
import app.kwi.osm.canCircularizeWay
import app.kwi.osm.canCloseWay
import app.kwi.osm.canDelete
import app.kwi.osm.canDisconnectWay
import app.kwi.osm.canExtractNode
import app.kwi.osm.canJoin
import app.kwi.osm.canMerge
import app.kwi.osm.canOrthogonalizeWay
import app.kwi.osm.canRemove
import app.kwi.osm.canReverse
import app.kwi.osm.canSplitWay
import app.kwi.osm.canStraightenWay
import app.kwi.osm.direction
import app.kwi.osm.duplicate
import app.kwi.osm.updateParentMultipolygonRelationRoles
import app.kwi.presets.AppEnvironment
import app.kwi.presets.PresetFeature
import app.kwi.presets.PresetRelationMemberRole
import app.kwi.presets.PresetsDatabase
import app.kwi.ui.AlertAction
import app.kwi.util.LatLon
import app.kwi.util.OSMPoint
import app.kwi.util.tr
import app.kwi.util.trf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Localized label for a relation member role. Port of localizedRoleLabel() in POIRelationsViewController.swift */
fun localizedRoleLabel(role: String, feature: PresetFeature?): String {
    feature?.localizedRelationRoleLabel(role)?.let { return it }
    return if (role.isEmpty()) tr("No role") else role
}

fun EditorMapLayer.undo() {
    mapData.undo()
    setNeedsLayout()
}

fun EditorMapLayer.redo() {
    mapData.redo()
    setNeedsLayout()
}

// MARK: Copy/Paste

private var EditorMapLayer.copyPasteTags: Map<String, String>
    get() = display.clipboardText?.let { OsmTags.tagsForString(it) } ?: emptyMap()
    set(value) {
        display.clipboardText = OsmTags.stringForTags(value)
    }

fun EditorMapLayer.copyTags(obj: OsmBaseObject): Boolean {
    if (obj.tags.isEmpty()) return false
    copyPasteTags = obj.tags
    return true
}

fun EditorMapLayer.canPasteTags(): Boolean = true

/** Offers the option to either merge tags or replace them with the copied tags. */
fun EditorMapLayer.pasteTags(string: String?) {
    val pastedTags = if (string != null) OsmTags.tagsForString(string) ?: emptyMap() else copyPasteTags
    if (pastedTags.isEmpty()) {
        display.showAlert(tr("No tags to paste"), null)
        return
    }
    if (selectedPrimary == null) setTagsForCurrentObject(emptyMap())
    val selectedPrimary = selectedPrimary ?: return
    if (selectedPrimary.tags.isEmpty()) {
        mapData.setTags(pastedTags, selectedPrimary)
        setNeedsLayout()
        owner.didUpdateObject()
        return
    }
    when (OsmTags.mergeTags(selectedPrimary.tags, pastedTags)) {
        is OsmTags.MergeOutcome.Identical -> display.flashMessage(null, tr("Tags are identical"))
        else -> owner.presentTagMerge(selectedPrimary.tags, pastedTags, selectedPrimary.friendlyDescription(), app.kwi.ui.TagMergeSource.paste) { tags ->
            if (tags != null) {
                mapData.setTags(tags, selectedPrimary)
                setNeedsLayout()
                owner.didUpdateObject()
            }
        }
    }
}

/** Called by the tag editor when user commits changes. Creates a node at the pushpin if nothing is selected. */
fun EditorMapLayer.setTagsForCurrentObject(tags: Map<String, String>) {
    val primary = selectedPrimary
    if (primary != null) {
        mapData.setTags(tags, primary)
        owner.didUpdateObject()
    } else {
        val pushpin = owner.pushpinView() ?: return
        val node = createNode(pushpin.arrowPoint)
        mapData.setTags(tags, node)
        selectedNode = node
        owner.placePushpinForSelection(null)
    }
    setNeedsLayout()
    dragState.confirmDrag = false
    owner.didUpdateObject()
}

// MARK: Selection

fun EditorMapLayer.selectObjectAtPoint(point: OSMPoint) {
    currentBlink = null
    val closer = closeAreaHelper
    if (closer != null) {
        val idx = closer.pathIndex(point, viewPort.mapTransform, EditorMapLayer.DefaultHitTestRadius)
        if (idx != null) applyCloseAreaPath(closer.paths[idx], closer.selectedWay)
        closeAreaHelper = null
        closeAreaBlinks = emptyList()
        return
    }

    val nodeHit = if (selectedWay != null) osmHitTestNodeInSelectedWay(point, EditorMapLayer.DefaultHitTestRadius) else null
    if (nodeHit != null) {
        selectedNode = nodeHit
    } else {
        when (val hit = osmHitTest(point, EditorMapLayer.DefaultHitTestRadius, false, emptyList())) {
            is OsmNode -> {
                selectedNode = hit
                selectedWay = null
                selectedRelation = null
            }
            is OsmWay -> {
                val selRel = selectedRelation
                if (selRel != null && hit.parentRelations.contains(selRel)) {
                    selectedNode = null
                    selectedWay = hit
                } else if (hit.parentRelations.isNotEmpty()) {
                    var relations = hit.parentRelations.filter { it.isMultipolygon() || it.isBoundary() || it.isWaterway() }
                    if (relations.isEmpty() && !hit.hasInterestingTags()) relations = hit.parentRelations
                    val relation = relations.firstOrNull()
                    if (relation != null) {
                        selectedNode = null
                        selectedWay = null
                        selectedRelation = relation
                    } else {
                        selectedNode = null
                        selectedWay = hit
                        selectedRelation = null
                    }
                } else {
                    selectedNode = null
                    selectedWay = hit
                    selectedRelation = null
                }
            }
            is OsmRelation -> {
                selectedNode = null
                selectedWay = null
                selectedRelation = hit
            }
            else -> {
                selectedNode = null
                selectedWay = null
                selectedRelation = null
            }
        }
    }
    owner.removePin()
    val primary = selectedPrimary ?: return
    var latLon = viewPort.mapTransform.latLon(forScreenPoint = point)
    latLon = primary.latLonOnObject(latLon)
    owner.placePushpin(viewPort.mapTransform.screenPoint(latLon, birdsEye = true), primary)
    if (primary is OsmWay || primary is OsmRelation) {
        dragState.confirmDrag = !primary.isModified
    }
}

// MARK: Dragging pushPin

fun EditorMapLayer.dragBegin(from: OSMPoint) {
    mapData.beginUndoGrouping()
    dragState.startPoint = viewPort.mapTransform.latLon(forScreenPoint = from)
    dragState.didMove = false
}

fun EditorMapLayer.dragContinue(obj: OsmBaseObject, toPoint: OSMPoint, rotateObjectCenter: LatLon?) {
    if (dragState.didMove) {
        mapData.endUndoGrouping()
        silentUndo = true
        val ctx = mapData.undo()
        silentUndo = false
        mapData.beginUndoGrouping()
        if (ctx != null) mapData.registerUndoCommentContext(ctx)
    }
    dragState.didMove = true

    val p1 = viewPort.mapTransform.screenPoint(dragState.startPoint, birdsEye = true)
    val totalMovement = toPoint - p1

    if (rotateObjectCenter != null) {
        val delta = -(totalMovement.x + totalMovement.y) / 100
        val axis = viewPort.mapTransform.screenPoint(rotateObjectCenter, birdsEye = true)
        val nodeSet = if (obj.isNode() != null) selectedWay?.nodeSet() else obj.nodeSet()
        for (node in nodeSet ?: emptySet()) {
            val pt = viewPort.mapTransform.screenPoint(node.latLon, birdsEye = true)
            val diff = pt - axis
            val radius = hypot(diff.x, diff.y)
            val angle = atan2(diff.y, diff.x) + delta
            val new = OSMPoint(axis.x + radius * cos(angle), axis.y + radius * sin(angle))
            adjust(node, OSMPoint(new.x - pt.x, -(new.y - pt.y)))
        }
    } else {
        val delta = OSMPoint(totalMovement.x, -totalMovement.y)
        for (node in obj.nodeSet()) adjust(node, delta)
    }

    // do hit testing for connecting to other objects
    if (selectedWay != null && obj is OsmNode) {
        val seg = IntArray(1) { -1 }
        val hit = hitTestDragConnection(obj, seg)
        if (hit != null) {
            val target = connectionBlinkTarget
            if (target?.first !== hit || target.second != seg[0]) {
                when (hit) {
                    is OsmNode -> {
                        currentBlink = BlinkOverlay.node(hit)
                        connectionBlinkTarget = Pair(hit, seg[0])
                    }
                    is OsmWay -> {
                        currentBlink = BlinkOverlay.waySegment(hit, seg[0])
                        connectionBlinkTarget = Pair(hit, seg[0])
                    }
                    else -> currentBlink = null
                }
            }
        } else {
            currentBlink = null
        }
    }
}

fun EditorMapLayer.dragFinish(obj: OsmBaseObject, isRotate: Boolean) {
    mapData.endUndoGrouping()
    val selWay = selectedWay
    if (obj is OsmWay) {
        mapData.updateParentMultipolygonRelationRoles(obj)
    } else if (selWay != null && obj is OsmNode) {
        mapData.updateParentMultipolygonRelationRoles(selWay)
    }

    if (selWay != null && obj is OsmNode) {
        val dragWay = selWay
        val seg = IntArray(1) { -1 }
        when (val hit = hitTestDragConnection(obj, seg)) {
            is OsmNode -> {
                try {
                    val merge = mapData.canMerge(obj, hit)
                    finishNodeMerge(merge(), dragWay)
                } catch (e: EditError.TagConflict) {
                    owner.presentTagMerge(e.current, e.incoming, hit.friendlyDescription(), app.kwi.ui.TagMergeSource.nodeDrag) { tags ->
                        if (tags != null) {
                            finishNodeMerge(e.finishMerge(tags), dragWay)
                        } else {
                            mapData.undo()
                            mapData.removeMostRecentRedo()
                            setNeedsLayout()
                        }
                    }
                } catch (e: Exception) {
                    display.showAlert(e.message ?: "", null)
                }
            }
            is OsmWay -> {
                val pt = hit.latLonOnObject(obj.latLon)
                mapData.setLatLon(pt, obj)
                try {
                    canAddNode(hit, seg[0] + 1)(obj)
                } catch (e: Exception) {
                    display.showAlert(tr("Error connecting to way"), e.message)
                }
            }
            else -> {}
        }
        return
    }
    if (isRotate) return
    if (selWay != null && selWay.tags.isEmpty() && selWay.parentRelations.isEmpty()) return
    if (selWay != null && selectedNode != null) return
    if (dragState.confirmDrag) {
        dragState.confirmDrag = false
        display.presentAlert(
            tr("Confirm move"), tr("Move selected object?"),
            listOf(
                AlertAction(tr("Undo"), AlertAction.Style.cancel) {
                    mapData.undo()
                    mapData.removeMostRecentRedo()
                    owner.unselectAll()
                    setNeedsLayout()
                },
                AlertAction(tr("Move")) {},
            ),
        )
    }
}

private fun EditorMapLayer.finishNodeMerge(survivor: OsmNode, dragWay: OsmWay) {
    if (dragWay.isArea()) {
        selectedNode = null
        owner.placePushpin(viewPort.mapTransform.screenPoint(survivor.latLon, birdsEye = true), dragWay)
    } else {
        selectedNode = survivor
        owner.placePushpinForSelection(null)
    }
    setNeedsLayout()
}

fun EditorMapLayer.hitTestDragConnection(node: OsmNode, segment: IntArray): OsmBaseObject? {
    val way = selectedWay ?: return null
    val index = way.nodes.indexOfFirst { it === node }
    if (index < 0) return null
    val point = owner.pushpinView()?.arrowPoint ?: return null
    val parentWays: List<OsmWay> = if (node.wayCount == 1) listOf(way) else mapData.waysContaining(node)
    val ignoreList: List<OsmBaseObject> = when {
        way.nodes.size < 3 -> parentWays + way.nodes
        index == 0 -> parentWays + listOf(way.nodes[0], way.nodes[1], way.nodes[2])
        index == way.nodes.size - 1 -> parentWays + listOf(way.nodes[index], way.nodes[index - 1], way.nodes[index - 2])
        parentWays.isNotEmpty() -> parentWays + way.nodes
        else -> emptyList()
    }
    return osmHitTest(point, EditorMapLayer.DragConnectHitTestRadius, true, ignoreList, segment)
}

// MARK: Rotate

fun EditorMapLayer.rotateBegin() {
    mapData.beginUndoGrouping()
    dragState.didMove = false
}

fun EditorMapLayer.rotateContinue(delta: Double, center: LatLon) {
    if (dragState.didMove) {
        mapData.endUndoGrouping()
        silentUndo = true
        mapData.undo()
        silentUndo = false
        mapData.beginUndoGrouping()
    }
    dragState.didMove = true
    val ndr = nodeDirectionRotation
    val node = selectedNode
    if (ndr != null && node != null) {
        val deltaDegrees = (delta * 180 / PI).roundToInt()
        val newDirection = ndr.initialDirection.with(ndr.initialDirection.start + deltaDegrees)
        val tags = node.tags.toMutableMap()
        tags[ndr.key] = newDirection.valueString()
        mapData.setTags(tags, node)
        setNeedsLayout()
    } else {
        val axis = viewPort.mapTransform.screenPoint(center, birdsEye = true)
        val rotatedObject: OsmBaseObject? = selectedWay ?: selectedRelation
        for (n in rotatedObject?.nodeSet() ?: emptySet()) {
            val pt = viewPort.mapTransform.screenPoint(n.latLon, birdsEye = true)
            val diff = pt - axis
            val radius = hypot(diff.x, diff.y)
            val angle = atan2(diff.y, diff.x) + delta
            val new = OSMPoint(axis.x + radius * cos(angle), axis.y + radius * sin(angle))
            adjust(n, OSMPoint(new.x - pt.x, -(new.y - pt.y)))
        }
    }
}

fun EditorMapLayer.rotateFinish() {
    mapData.endUndoGrouping()
    if (nodeDirectionRotation != null) {
        if (dragState.didMove) owner.didUpdateObject()
        nodeDirectionRotation = null
    }
}

fun EditorMapLayer.prepareNodeRotation() {
    val node = selectedNode ?: return
    val dir = node.direction
    if (dir != null) {
        nodeDirectionRotation = EditorMapLayer.NodeDirectionState(dir.first, dir.second)
    } else {
        rotatableDirectionTagKeyFor(node)?.let { nodeDirectionRotation = EditorMapLayer.NodeDirectionState(it, NodeDirection(0)) }
    }
}

// MARK: Editing

fun EditorMapLayer.adjust(node: OsmNode, delta: OSMPoint) {
    val pt0 = viewPort.mapTransform.screenPoint(node.latLon, birdsEye = true)
    val pt = OSMPoint(pt0.x + delta.x, pt0.y - delta.y)
    mapData.setLatLon(viewPort.mapTransform.latLon(forScreenPoint = pt), node)
    setNeedsLayout()
}

fun EditorMapLayer.duplicateObject(obj: OsmBaseObject, offset: OSMPoint): OsmBaseObject? {
    val newObject = mapData.duplicate(obj, offset)
    setNeedsLayout()
    return newObject
}

fun EditorMapLayer.createNode(point: OSMPoint): OsmNode {
    val node = mapData.createNode(viewPort.mapTransform.latLon(forScreenPoint = point))
    setNeedsLayout()
    return node
}

fun EditorMapLayer.createWay(node: OsmNode): OsmWay {
    val way = mapData.createWay()
    mapData.canAddNode(way, 0)(node)
    setNeedsLayout()
    return way
}

fun EditorMapLayer.canAddNode(way: OsmWay, index: Int): EditActionWithNode {
    val action = mapData.canAddNode(way, index)
    return { node ->
        action(node)
        setNeedsLayout()
    }
}

fun EditorMapLayer.canDeleteSelectedObject(): EditAction {
    val node = selectedNode
    val way = selectedWay
    val relation = selectedRelation
    if (node != null) {
        val action = if (way != null) mapData.canDelete(node, way) else mapData.canDelete(node)
        return {
            action()
            selectedNode = null
            if (way?.deleted == true) selectedWay = null
            setNeedsLayout()
        }
    } else if (way != null) {
        try {
            val action = mapData.canDelete(way)
            return {
                action()
                selectedNode = null
                selectedWay = null
                setNeedsLayout()
            }
        } catch (e: EditError) {
        }
    } else if (relation != null) {
        try {
            val action = mapData.canDelete(relation)
            return {
                action()
                selectedNode = null
                selectedWay = null
                selectedRelation = null
                setNeedsLayout()
            }
        } catch (e: EditError) {
        }
    }
    throw EditError.Text("")
}

fun EditorMapLayer.deleteCurrentSelection() {
    val selectedPrimary = selectedPrimary ?: return
    val pushpinView = owner.pushpinView() ?: return

    val deleteHandler = {
        try {
            val canDelete = canDeleteSelectedObject()
            val selNode = selectedNode
            val deletedNode: Int? = if (selNode == null) null else selectedWay?.nodes?.indexOfFirst { it === selNode }
            canDelete()
            var pos = pushpinView.arrowPoint
            owner.removePin()
            val primary = this.selectedPrimary
            if (primary != null) {
                val way = primary as? OsmWay
                val node = if (way != null && deletedNode != null) {
                    if (deletedNode == 0) way.nodes.firstOrNull() else if (deletedNode == way.nodes.size) way.nodes.lastOrNull() else null
                } else {
                    null
                }
                if (node != null) {
                    selectedNode = node
                    pos = viewPort.mapTransform.screenPoint(node, pos)
                    owner.placePushpin(pos, node)
                } else {
                    pos = viewPort.mapTransform.screenPoint(primary, pos)
                    owner.placePushpin(pos, primary)
                }
            }
        } catch (e: Exception) {
            display.showAlert(tr("Delete failed"), e.message)
        }
    }

    val selRel = selectedRelation
    if (selRel != null && selectedPrimary.isWay() != null && editableRelationFeature(selRel) != null) {
        display.presentActionSheet(
            tr("Delete"),
            if (selRel.isMultipolygon()) tr("Member of multipolygon relation") else tr("Member of relation"),
            listOf(
                AlertAction(tr("Cancel"), AlertAction.Style.cancel),
                AlertAction(tr("Delete completely")) { deleteHandler() },
                AlertAction(tr("Detach from relation")) {
                    try {
                        mapData.canRemove(selectedPrimary, selRel)()
                        selectedRelation = null
                        owner.didUpdateObject()
                    } catch (e: Exception) {
                        display.showAlert(tr("Delete failed"), e.message)
                    }
                },
            ),
        )
    } else {
        val name = selectedPrimary.friendlyDescription()
        display.presentAlert(
            tr("Delete"), trf("Delete %@?", name),
            listOf(
                AlertAction(tr("Cancel"), AlertAction.Style.cancel),
                AlertAction(tr("Delete"), AlertAction.Style.destructive) { deleteHandler() },
            ),
        )
    }
}

fun EditorMapLayer.editActionsAvailable(): List<EDIT_ACTION> {
    val actionList = ArrayList<EDIT_ACTION>()
    if (selectedPrimary?.tags?.isNotEmpty() == true) actionList.add(EDIT_ACTION.COPYTAGS)
    val selWay = selectedWay
    val selNode = selectedNode
    val selRel = selectedRelation
    if (selWay != null) {
        if (selNode != null) {
            val parentWays = mapData.waysContaining(selNode)
            val disconnect = parentWays.size > 1 || selNode.hasInterestingTags() || selWay.isSelfIntersection(selNode)
            val extract = selNode.hasInterestingTags()
            val split = selWay.isClosed() || (selNode !== selWay.nodes[0] && selNode !== selWay.nodes.last())
            val join = parentWays.size > 1
            val restriction = owner.useTurnRestrictions() && selWay.tags["highway"] != null && parentWays.size > 1
            if (disconnect) actionList.add(EDIT_ACTION.DISCONNECT)
            if (extract) actionList.add(EDIT_ACTION.EXTRACTNODE)
            if (split) actionList.add(EDIT_ACTION.SPLIT)
            if (join) actionList.add(EDIT_ACTION.JOIN)
            actionList.add(EDIT_ACTION.ROTATE)
            if (restriction) actionList.add(EDIT_ACTION.RESTRICT)
            if (!selWay.isClosed() && (selNode === selWay.nodes.first() || selNode === selWay.nodes.last()) && selNode.wayCount > 1) {
                actionList.add(EDIT_ACTION.CLOSE_AREA)
            }
            val index = selWay.nodes.indexOfFirst { it === selNode }
            if (index > 0 && index < selWay.nodes.size - 1) {
                val prev = selWay.nodes[index - 1]
                val next = selWay.nodes[index + 1]
                val c = OSMPoint(selNode.latLon.lon, lat2latp(selNode.latLon.lat))
                val p = OSMPoint(prev.latLon.lon, lat2latp(prev.latLon.lat))
                val n = OSMPoint(next.latLon.lon, lat2latp(next.latLon.lat))
                val angle = c.angle(p, n)
                if (angle != null && abs(angle - PI) * 180 / PI < 45.0) actionList.add(EDIT_ACTION.ALIGN_NODE)
            }
        } else {
            if (selWay.isClosed()) {
                actionList.addAll(
                    listOf(EDIT_ACTION.RECTANGULARIZE, EDIT_ACTION.CIRCULARIZE, EDIT_ACTION.ROTATE, EDIT_ACTION.DUPLICATE,
                        EDIT_ACTION.REVERSE, EDIT_ACTION.CREATE_RELATION),
                )
            } else {
                actionList.addAll(listOf(EDIT_ACTION.STRAIGHTEN, EDIT_ACTION.REVERSE, EDIT_ACTION.DUPLICATE, EDIT_ACTION.CREATE_RELATION))
            }
        }
    } else if (selNode != null) {
        actionList.add(EDIT_ACTION.DUPLICATE)
        if (canRotateSelectedNode()) actionList.add(EDIT_ACTION.ROTATE)
    } else if (selRel != null) {
        if (selRel.isMultipolygon()) actionList.addAll(listOf(EDIT_ACTION.ROTATE, EDIT_ACTION.DUPLICATE)) else actionList.add(EDIT_ACTION.PASTETAGS)
    } else {
        return emptyList()
    }
    return actionList
}

/** If trying to edit a node in a way that has no tags assume user wants to edit the way instead */
private fun EditorMapLayer.promoteSelectedNodeToWay() {
    val way = selectedWay ?: return
    val node = selectedNode ?: return
    if (node.tags.isEmpty() && way.tags.isEmpty() && !way.isMultipolygonMember()) {
        selectedNode = null
        owner.didUpdateObject()
    }
}

fun EditorMapLayer.pasteFromClipboard(text: String) {
    promoteSelectedNodeToWay()
    pasteTags(text)
}

/** Performs the selected action on the currently selected editor objects */
fun EditorMapLayer.performEdit(action: EDIT_ACTION) {
    when (action) {
        EDIT_ACTION.RECTANGULARIZE, EDIT_ACTION.STRAIGHTEN, EDIT_ACTION.REVERSE, EDIT_ACTION.DUPLICATE, EDIT_ACTION.ROTATE,
        EDIT_ACTION.CIRCULARIZE, EDIT_ACTION.COPYTAGS, EDIT_ACTION.PASTETAGS, EDIT_ACTION.EDITTAGS, EDIT_ACTION.CREATE_RELATION,
        -> promoteSelectedNodeToWay()
        else -> {}
    }
    try {
        when (action) {
            EDIT_ACTION.COPYTAGS -> selectedPrimary?.let {
                if (!copyTags(it)) throw EditError.Text(tr("The object does not contain any tags"))
            }
            EDIT_ACTION.PASTETAGS -> pasteTags(null)
            EDIT_ACTION.DUPLICATE -> {
                val primary = selectedPrimary ?: return
                val pushpinView = owner.pushpinView() ?: return
                val delta = viewPort.screenCenterPoint() - pushpinView.arrowPoint
                val offset = if (hypot(delta.x, delta.y) > 20) {
                    val p1 = viewPort.mapTransform.latLon(forScreenPoint = pushpinView.arrowPoint)
                    val p2 = viewPort.screenCenterLatLon()
                    OSMPoint(p2.lon - p1.lon, p2.lat - p1.lat)
                } else {
                    OSMPoint(0.00005, -0.00005)
                }
                val newObject = duplicateObject(primary, offset) ?: throw EditError.Text(tr("Could not duplicate object"))
                selectedNode = newObject.isNode()
                selectedWay = newObject.isWay()
                selectedRelation = newObject.isRelation()
                owner.placePushpinForSelection(null)
            }
            EDIT_ACTION.ROTATE -> {
                val canRotateGeometry = selectedWay != null || selectedRelation?.isMultipolygon() == true
                if (!(canRotateGeometry || canRotateSelectedNode())) throw EditError.Text(tr("Only ways/multipolygons can be rotated"))
                owner.startObjectRotation()
            }
            EDIT_ACTION.RECTANGULARIZE -> {
                val way = selectedWay ?: return
                if (way.ident >= 0 && !viewPort.boundingLatLonForScreen().containsRect(way.boundingBox)) {
                    throw EditError.Text(tr("The selected way must be completely visible"))
                }
                mapData.canOrthogonalizeWay(way)()
            }
            EDIT_ACTION.REVERSE -> mapData.canReverse(selectedWay ?: return)()
            EDIT_ACTION.JOIN -> {
                val way = selectedWay ?: return
                val node = selectedNode ?: return
                selectedWay = mapData.canJoin(way, node)()
            }
            EDIT_ACTION.DISCONNECT -> {
                selectedNode = mapData.canDisconnectWay(selectedWay ?: return, selectedNode ?: return)()
                owner.placePushpinForSelection(null)
            }
            EDIT_ACTION.EXTRACTNODE -> mapData.canExtractNode(selectedNode ?: return)()
            EDIT_ACTION.SPLIT -> mapData.canSplitWay(selectedWay ?: return, selectedNode ?: return)()
            EDIT_ACTION.STRAIGHTEN -> {
                val way = selectedWay
                if (way != null) {
                    if (way.ident >= 0 && !viewPort.boundingLatLonForScreen().containsRect(way.boundingBox)) {
                        throw EditError.Text(tr("The selected way must be completely visible"))
                    }
                    mapData.canStraightenWay(way)()
                }
            }
            EDIT_ACTION.CIRCULARIZE -> {
                val way = selectedWay ?: return
                val counts = listOf(3, 4, 5, 6, 8, 10, 12, 16, 20, 24, 32)
                mapData.canCircularizeWay(way, counts.last())
                val actions = counts.map { count ->
                    val prefix = if (count == 20) "✓ " else "  "
                    AlertAction(prefix + count) {
                        try {
                            mapData.canCircularizeWay(way, count)()
                            setNeedsLayout()
                            owner.didUpdateObject()
                        } catch (e: Exception) {
                            display.showAlert(e.message ?: "", null)
                        }
                    }
                } + AlertAction(tr("Cancel"), AlertAction.Style.cancel)
                display.presentActionSheet(tr("Make Circular"), tr("How many nodes?"), actions)
                return
            }
            EDIT_ACTION.EDITTAGS -> owner.presentTagEditor()
            EDIT_ACTION.ADDNOTE -> owner.addNote()
            EDIT_ACTION.DELETE -> deleteCurrentSelection()
            EDIT_ACTION.MORE -> owner.presentEditActionSheet()
            EDIT_ACTION.RESTRICT -> owner.presentTurnRestrictionEditor()
            EDIT_ACTION.CREATE_RELATION -> {
                presentCreateRelation()
                return
            }
            EDIT_ACTION.CLOSE_AREA -> {
                val way = selectedWay ?: return
                val closer = CloseAreaHelper.create(way, mapData) ?: throw EditError.Text(tr("No connecting path found to close the way"))
                closeAreaHelper = closer
                val pathColors = listOf(
                    RGBAColor(1.0, 0.85, 0.0, 1.0),
                    RGBAColor(0.0, 0.85, 1.0, 1.0),
                    RGBAColor(0.2, 1.0, 0.2, 1.0),
                    RGBAColor(1.0, 0.5, 0.0, 1.0),
                    RGBAColor(1.0, 0.0, 1.0, 1.0),
                )
                closeAreaBlinks = closer.paths.mapIndexed { index, path -> BlinkOverlay.nodes(path.nodes, pathColors[index % pathColors.size]) }
                display.showAlert(tr("Close Area"), tr("Tap a highlighted path to close the area, or tap elsewhere to cancel."))
                return
            }
            EDIT_ACTION.ALIGN_NODE -> {
                val way = selectedWay ?: return
                val node = selectedNode ?: return
                val index = way.nodes.indexOfFirst { it === node }
                if (index <= 0 || index >= way.nodes.size - 1) return
                val prev = way.nodes[index - 1]
                val next = way.nodes[index + 1]
                val c = OSMPoint(node.latLon.lon, lat2latp(node.latLon.lat))
                val p = OSMPoint(prev.latLon.lon, lat2latp(prev.latLon.lat))
                val n = OSMPoint(next.latLon.lon, lat2latp(next.latLon.lat))
                val projected = c.nearestPointOnLineSegment(p, n)
                mapData.setLatLon(LatLon(lon = projected.x, lat = latp2lat(projected.y)), node)
                owner.placePushpinForSelection(null)
            }
            EDIT_ACTION.DROP_PIN -> {}
        }
    } catch (e: Exception) {
        display.showAlert(e.message ?: "", null)
    }
    setNeedsLayout()
    owner.didUpdateObject()
}

private fun EditorMapLayer.presentCreateRelation() {
    val selectedPrimary = selectedPrimary ?: return
    fun create(feature: PresetFeature, role: String) {
        try {
            val relation = mapData.createRelation()
            var tags = feature.objectTagsUpdatedForFeature(emptyMap(), GEOMETRY.RELATION, AppEnvironment.currentRegion)
            val isMultipolygon = feature.relation?.type == app.kwi.presets.PresetRelationType.RelationType.multipolygon
            if (isMultipolygon) tags = selectedPrimary.tags + tags
            mapData.setTags(tags, relation)
            mapData.canAdd(selectedPrimary, relation, role)()
            if (isMultipolygon) mapData.setTags(emptyMap(), selectedPrimary)
            selectedNode = null
            selectedWay = null
            selectedRelation = relation
            setNeedsLayout()
            owner.didUpdateObject()
            display.showAlert(tr("Adding members:"), tr("To add another member to the relation 'long press' on the way to be added"))
        } catch (e: Exception) {
            display.showAlert(e.message ?: "", null)
        }
    }

    fun chooseRole(feature: PresetFeature, roles: List<PresetRelationMemberRole>) {
        display.presentActionSheet(
            feature.localizedName, tr("Select role"),
            roles.map { role -> AlertAction(localizedRoleLabel(role.role, feature)) { create(feature, role.role) } } +
                AlertAction(tr("Cancel"), AlertAction.Style.cancel),
        )
    }

    class RelationChoice(val feature: PresetFeature, val roles: List<PresetRelationMemberRole>)

    val choices = PresetsDatabase.shared.stdFeatures.values
        .filter { it.featureID.startsWith("type/") && it.relation != null }
        .map { RelationChoice(it, it.relation!!.initialRoles(selectedPrimary)) }
        .filter { it.roles.isNotEmpty() }

    fun choiceActions(list: List<RelationChoice>): List<AlertAction> =
        list.sortedBy { it.feature.localizedName }.map { c -> AlertAction(c.feature.localizedName) { chooseRole(c.feature, c.roles) } }

    val topLevel = ArrayList<RelationChoice>()
    val submenus = ArrayList<Pair<String, List<RelationChoice>>>()
    for ((type, list) in choices.groupBy { it.feature.relation!!.type }) {
        if (list.size <= 3) {
            topLevel.addAll(list)
        } else {
            val parent = PresetsDatabase.shared.presetFeatureForFeatureID("type/${type.name}")
            submenus.add(Pair(parent?.localizedName ?: type.name, list))
        }
    }
    val actions = choiceActions(topLevel) + submenus.sortedBy { it.first }.map { (title, list) ->
        AlertAction("$title…") {
            display.presentActionSheet(title, null, choiceActions(list) + AlertAction(tr("Cancel"), AlertAction.Style.cancel))
        }
    } + AlertAction(tr("Cancel"), AlertAction.Style.cancel)
    display.presentActionSheet(tr("Create Relation Type"), null, actions)
}

private fun EditorMapLayer.applyCloseAreaPath(path: CloseAreaHelper.ConnectingPath, way: OsmWay) {
    try {
        mapData.canCloseWay(way, path.nodes)()
        selectedWay = way
        selectedNode = null
        owner.placePushpinForSelection(null)
        setNeedsLayout()
        owner.didUpdateObject()
    } catch (e: Exception) {
        display.showAlert(e.message ?: "", null)
    }
}

/** The feature for a relation that we allow members to be added to and removed from. */
fun EditorMapLayer.editableRelationFeature(relation: OsmRelation): PresetFeature? {
    val feature = PresetsDatabase.shared.presetFeatureMatching(relation.tags, GEOMETRY.RELATION, AppEnvironment.currentRegion, includeNSI = false)
    return if (feature?.relation != null) feature else null
}

// MARK: Create node/ways

fun EditorMapLayer.longPressAtPoint(point: OSMPoint) {
    val objects = osmHitTestMultiple(point, EditorMapLayer.DefaultHitTestRadius)
    if (objects.isEmpty()) return

    val relation = selectedPrimary as? OsmRelation
    val feature = relation?.let { editableRelationFeature(it) }
    val relationType = feature?.relation
    if (relation != null && feature != null && relationType != null) {
        val choices = ArrayList<Pair<OsmBaseObject, String>>()
        for (obj in objects) {
            if (obj === relation) continue
            if (!relationType.allowDuplicateMembers && relation.members.any { it.obj === obj }) continue
            for (role in relationType.memberRoles) {
                if (!role.accepts(obj)) continue
                val max = role.maxCount
                if (max != null && relation.members(byRole = role.role).size >= max) continue
                choices.add(Pair(obj, role.role))
            }
        }
        val first = choices.firstOrNull()
        if (first != null) {
            val isSingleObject = choices.all { it.first === first.first }
            val actions = choices.map { (obj, role) ->
                val roleLabel = localizedRoleLabel(role, feature)
                AlertAction(if (isSingleObject) roleLabel else "${obj.friendlyDescription()}: $roleLabel") {
                    try {
                        mapData.canAdd(obj, relation, role)()
                        display.flashMessage(null, tr("added to relation"))
                        setNeedsLayout()
                    } catch (e: Exception) {
                        display.showAlert(tr("Error"), e.message)
                    }
                }
            } + AlertAction(tr("Cancel"), AlertAction.Style.cancel)
            display.presentActionSheet(tr("Add to relation?"), if (isSingleObject) first.first.friendlyDescription() else null, actions)
            return
        }
    }

    val actions = objects.map { obj ->
        var title = obj.friendlyDescription()
        if (!title.startsWith("(")) {
            title += when {
                obj.isNode() != null -> tr(" (node)")
                obj.isWay() != null -> tr(" (way)")
                else -> " (${obj.tags["type"] ?: tr("relation")})"
            }
        }
        AlertAction(title) {
            owner.unselectAll()
            when (obj) {
                is OsmNode -> {
                    selectedWay = objects.firstOrNull { (it as? OsmWay)?.nodes?.any { n -> n === obj } == true } as? OsmWay
                    selectedNode = obj
                }
                is OsmWay -> selectedWay = obj
                is OsmRelation -> selectedRelation = obj
            }
            owner.placePushpin(viewPort.mapTransform.screenPoint(obj, point), obj)
        }
    } + AlertAction(tr("Cancel"), AlertAction.Style.cancel)
    display.presentActionSheet(tr("Select Object"), null, actions)
}

fun EditorMapLayer.extendSelectedWay(newPoint0: OSMPoint, pinPoint: OSMPoint): Result<OSMPoint> {
    val selWay = selectedWay
    if (selWay != null && selectedNode == null) {
        // insert a new node into way at pushPin location
        val pt = viewPort.mapTransform.latLon(forScreenPoint = pinPoint)
        if (!selWay.nodes.all { it.latLon != pt }) return Result.failure(EditError.Text(""))
        val segment = selWay.segmentClosestToPoint(pt)
        return try {
            val add = canAddNode(selWay, segment + 1)
            val newNode = createNode(pinPoint)
            add(newNode)
            selectedNode = newNode
            Result.success(newPoint0)
        } catch (e: EditError) {
            Result.failure(e)
        }
    }

    val prevNode: OsmNode
    val way: OsmWay
    val selNode = selectedNode
    if (selNode != null && selWay != null && selWay.nodes.isNotEmpty() &&
        (selWay.isClosed() || (selNode !== selWay.nodes.first() && selNode !== selWay.nodes.last()))
    ) {
        prevNode = selNode
        way = createWay(prevNode)
    } else {
        prevNode = selNode ?: createNode(pinPoint)
        way = selWay ?: createWay(prevNode)
    }

    val prevIndex = way.nodes.indexOfFirst { it === prevNode }
    var nextIndex = prevIndex
    if (nextIndex == way.nodes.size - 1) nextIndex += 1
    var newPoint = newPoint0
    val prevPrevNode = if (way.nodes.size >= 2) way.nodes[way.nodes.size - 2] else null
    val prevPrevPoint = prevPrevNode?.let { viewPort.mapTransform.screenPoint(it.latLon, birdsEye = true) } ?: OSMPoint.zero

    if (hypot(pinPoint.x - newPoint.x, pinPoint.y - newPoint.y) > 10.0 &&
        (prevPrevNode == null || hypot(prevPrevPoint.x - newPoint.x, prevPrevPoint.y - newPoint.y) > 10.0)
    ) {
        // it's far enough from previous point to use
    } else {
        if (way.nodes.size < 2) {
            val vert = abs(pinPoint.x - newPoint.x) < abs(pinPoint.y - newPoint.y)
            newPoint = if (vert) {
                OSMPoint(pinPoint.x, if (abs(newPoint.y - pinPoint.y) < 30) pinPoint.y + 60 else 2 * newPoint.y - pinPoint.y)
            } else {
                OSMPoint(if (abs(newPoint.x - pinPoint.x) < 30) pinPoint.x + 60 else 2 * newPoint.x - pinPoint.x, pinPoint.y)
            }
        } else if (way.nodes.size == 2) {
            val n1 = way.nodes[1 - prevIndex]
            val p1 = viewPort.mapTransform.screenPoint(n1.latLon, birdsEye = true)
            var delta = p1 - pinPoint
            val len = hypot(delta.x, delta.y)
            if (len > 100) delta = delta * (100 / len)
            val np1 = OSMPoint(pinPoint.x - delta.y, pinPoint.y + delta.x)
            val np2 = OSMPoint(pinPoint.x + delta.y, pinPoint.y - delta.x)
            newPoint = if (np1.distanceToPoint(newPoint) < np2.distanceToPoint(newPoint)) np1 else np2
        } else {
            val n1 = if (prevIndex == 0) way.nodes[1] else way.nodes[prevIndex - 1]
            val n2 = if (prevIndex == 0) way.nodes[2] else way.nodes[prevIndex - 2]
            val p1 = viewPort.mapTransform.screenPoint(n1.latLon, birdsEye = true)
            val p2 = viewPort.mapTransform.screenPoint(n2.latLon, birdsEye = true)
            val d1 = pinPoint - p1
            val d2 = p1 - p2
            var a1 = atan2(d1.y, d1.x)
            val a2 = atan2(d2.y, d2.x)
            var dist = hypot(d1.x, d1.y)
            if ((way.nodes.size == 3 || way.nodes.size == 4) && abs((abs(a1 - a2) % PI) - PI / 2) < 0.1) {
                dist = hypot(d2.x, d2.y)
            } else if (dist > 100) {
                dist = 100.0
            }
            a1 += a1 - a2
            newPoint = OSMPoint(pinPoint.x + dist * cos(a1), pinPoint.y + dist * sin(a1))
        }
        // make sure selected point is on-screen
        val b = viewPort.screenBounds.insetBy(20.0, 20.0)
        val rc = app.kwi.util.OSMRect(b.origin.x, b.origin.y, b.size.width, b.size.height - 190)
        newPoint = OSMPoint(min(max(newPoint.x, rc.minX), rc.maxX), min(max(newPoint.y, rc.minY), rc.maxY))
    }

    if (way.nodes.size >= 2) {
        val start = if (prevIndex == 0) way.nodes.last() else way.nodes[0]
        val s = viewPort.mapTransform.screenPoint(start.latLon, birdsEye = true)
        if (hypot(s.x - newPoint.x, s.y - newPoint.y) < 3.0) {
            try {
                canAddNode(way, nextIndex)(start)
                selectedWay = way
                selectedNode = null
                return Result.success(s)
            } catch (e: EditError) {
            }
        }
    }

    val addNodeToWay = try {
        canAddNode(way, nextIndex)
    } catch (e: EditError) {
        return Result.failure(e)
    }
    val node2 = createNode(newPoint)
    selectedWay = way
    selectedNode = node2
    addNodeToWay(node2)
    return Result.success(newPoint)
}

fun EditorMapLayer.addNode(dropPoint: OSMPoint) {
    if (visibility != android.view.View.VISIBLE || owner.isOwnerHidden) {
        display.flashMessage(null, tr("Editing layer not visible"))
        return
    }
    val pushpinView = owner.pushpinView()
    if (pushpinView == null || !(selectedNode == null || selectedWay != null)) {
        owner.unselectAll()
        owner.placePushpin(dropPoint, null)
        return
    }
    fun offscreenWarning() = display.flashMessage(null, tr("Selected object is off screen"))
    val prevPointIsOffScreen = !viewPort.screenBounds.containsPoint(pushpinView.arrowPoint)
    val selWay = selectedWay
    val selNode = selectedNode
    if (selWay != null && selNode != null) {
        if (selWay.isClosed() || !(selNode === selWay.nodes.first() || selNode === selWay.nodes.last())) {
            if (prevPointIsOffScreen) return offscreenWarning()
        }
    } else if (selectedPrimary == null) {
        // just dropped a pin, so convert it into a way
    } else if (selWay != null && selNode == null) {
        if (prevPointIsOffScreen) return offscreenWarning()
    } else {
        return
    }
    extendSelectedWay(dropPoint, pushpinView.arrowPoint).fold(
        onSuccess = { owner.placePushpinForSelection(it) },
        onFailure = { e ->
            if (e is EditError.Text && e.text.isNotEmpty()) display.showAlert(tr("Can't extend way"), e.text)
        },
    )
}
