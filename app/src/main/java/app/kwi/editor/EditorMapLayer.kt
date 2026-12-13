// Port of Shared/EditorLayer/EditorMapLayer.swift and EditorMapLayer+HitTest.swift
//
// The editor layer draws OSM objects (see EditorDraw.kt) and implements selection,
// hit testing and editing (EditorMapLayerEdit.kt).

package app.kwi.editor

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import app.kwi.map.MapTransform
import app.kwi.map.MapViewPort
import app.kwi.osm.MapDataError
import app.kwi.osm.MapViewProgress
import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmMapData
import app.kwi.osm.OsmMapDataHooks
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmRelation
import app.kwi.osm.OsmWay
import app.kwi.osm.Selections
import app.kwi.osm.TRISTATE
import app.kwi.osm.UndoContext
import app.kwi.osm.direction
import app.kwi.osm.NodeDirection
import app.kwi.presets.AppEnvironment
import app.kwi.presets.PresetsDatabase
import app.kwi.ui.AlertAction
import app.kwi.ui.MessageDisplay
import app.kwi.util.LatLon
import app.kwi.util.MainThread
import app.kwi.util.OSMPoint
import app.kwi.util.OSMSize
import app.kwi.util.tr
import kotlin.math.hypot

/** The view that hosts us (MapView). */
interface EditorMapLayerOwner {
    fun pushpinView(): app.kwi.map.PushPinView?
    fun removePin()
    fun placePushpin(at: OSMPoint, obj: OsmBaseObject?)
    fun placePushpinForSelection(at: OSMPoint? = null)
    fun unselectAll()
    val isOwnerHidden: Boolean

    // boolean options chosen by owner
    fun useTurnRestrictions(): Boolean
    fun useAutomaticCacheManagement(): Boolean
    fun useNoNameRoadHalo(): Boolean
    fun useModifiedObjectHalo(): Boolean

    // editing actions handled by owner
    fun presentTagEditor()
    fun presentEditActionSheet()
    fun presentTurnRestrictionEditor()
    fun startObjectRotation()
    fun addNote()

    /** Present the tag merge UI; completion receives the resolved tags or null if cancelled */
    fun presentTagMerge(current: Map<String, String>, incoming: Map<String, String>, objectName: String, source: app.kwi.ui.TagMergeSource, completion: (Map<String, String>?) -> Unit)

    fun didUpdateObject()
    fun selectionDidChange()
    fun didDownloadData()
}

enum class EDIT_ACTION {
    // used by edit toolbar:
    EDITTAGS, ADDNOTE, DELETE, MORE,

    // used for More... action sheet edits:
    SPLIT, RECTANGULARIZE, STRAIGHTEN, REVERSE, DUPLICATE, ROTATE, JOIN, DISCONNECT, EXTRACTNODE,
    CIRCULARIZE, COPYTAGS, PASTETAGS, RESTRICT, CREATE_RELATION, CLOSE_AREA, ALIGN_NODE,

    // used by context menu only:
    DROP_PIN;

    /** Localized names of edit actions, and the name of an icon (SF symbol name, mapped by the UI) */
    fun actionTitle(contextMenu: Boolean = true): Pair<String, String> = when (this) {
        ADDNOTE -> Pair(if (contextMenu) tr("Add Note…") else tr("Add Note"), "note.text.badge.plus")
        ALIGN_NODE -> Pair(tr("Align Node"), "arrow.up.to.line.alt")
        DROP_PIN -> Pair(tr("Add Node"), "plus")
        CIRCULARIZE -> Pair(tr("Make Circular"), "circle")
        CLOSE_AREA -> Pair(tr("Close Area"), "arrow.triangle.turn.up.right.circle")
        COPYTAGS -> Pair(tr("Copy Tags"), "doc.on.doc")
        CREATE_RELATION -> Pair(tr("Create Relation"), "link.badge.plus")
        DELETE -> Pair(tr("Delete"), "trash")
        DISCONNECT -> Pair(tr("Disconnect"), "arrowtriangle.left.and.line.vertical.and.arrowtriangle.right")
        DUPLICATE -> Pair(tr("Duplicate"), "plus.rectangle.on.rectangle")
        EDITTAGS -> Pair(tr("Tags"), "square.and.pencil")
        EXTRACTNODE -> Pair(tr("Extract Node"), "tray.and.arrow.up")
        JOIN -> Pair(tr("Join"), "arrow.merge")
        MORE -> Pair(tr("More..."), "line.3.horizontal")
        PASTETAGS -> Pair(if (contextMenu) tr("Paste Tags") else tr("Paste"), "doc.on.clipboard")
        RECTANGULARIZE -> Pair(tr("Make Rectangular"), "rectangle")
        REVERSE -> Pair(tr("Reverse"), "arrow.left.arrow.right")
        RESTRICT -> Pair(if (contextMenu) tr("Turn Restrictions") else tr("Restrict"), "nosign")
        ROTATE -> Pair(tr("Rotate"), "arrow.clockwise")
        SPLIT -> Pair(tr("Split"), "scissors")
        STRAIGHTEN -> Pair(tr("Straighten"), "line.diagonal")
    }
}

@SuppressLint("ViewConstructor")
class EditorMapLayer(
    context: Context,
    val owner: EditorMapLayerOwner,
    val viewPort: MapViewPort,
    val progress: MapViewProgress,
) : View(context) {

    val display = MessageDisplay
    val highwayScale = 2.0
    var shownObjects: List<OsmBaseObject> = emptyList()
    var fadingOutSet: MutableList<OsmBaseObject> = ArrayList()

    class DragState(var startPoint: LatLon, var didMove: Boolean, var confirmDrag: Boolean)

    val dragState = DragState(LatLon.zero, false, false)

    /** Active while rotating a node's direction / camera:direction tag (not geometry). */
    class NodeDirectionState(val key: String, val initialDirection: NodeDirection)

    var nodeDirectionRotation: NodeDirectionState? = null

    fun canRotateSelectedNode(): Boolean {
        val node = selectedNode ?: return false
        return selectedWay == null && selectedRelation == null && rotatableDirectionTagKeyFor(node) != null
    }

    fun rotatableDirectionTagKeyFor(node: OsmNode): String? {
        node.direction?.let { return it.first }
        val feature = PresetsDatabase.shared.presetFeatureMatching(
            node.tags, node.geometry(), AppEnvironment.currentRegion, includeNSI = false,
        ) ?: return null
        for (key in listOf("direction", "camera:direction")) {
            if (feature.fieldContainingTagKey(key, more = true) != null) return key
        }
        return null
    }

    val objectFilters = EditorFilters()

    var whiteText = false
        set(value) {
            if (field != value) {
                field = value
                resetDisplayLayers()
            }
        }

    val mapData: OsmMapData

    /** don't flash message about undo */
    var silentUndo = false

    /** marching-ants highlight; set to null to stop */
    var currentBlink: BlinkOverlay? = null
        set(value) {
            field = value
            if (value == null) connectionBlinkTarget = null
            updateBlinkAnimation()
            invalidate()
        }

    var connectionBlinkTarget: Pair<OsmBaseObject, Int>? = null

    /** Helpers for closing a way into an area */
    var closeAreaHelper: CloseAreaHelper? = null
    var closeAreaBlinks: List<BlinkOverlay> = emptyList()
        set(value) {
            field = value
            updateBlinkAnimation()
            invalidate()
        }

    /** Indicates that enough objects are on-screen that we might have to hide some objects */
    var atVisibleObjectLimit = false
        private set

    /** Set by MapView when the main view has been initialized */
    var isMainViewInitialized: () -> Boolean = { true }

    val renderer = EditorDraw(this)

    init {
        var alert: Pair<String, String>? = null
        var md: OsmMapData
        val t0 = System.currentTimeMillis()
        try {
            md = OsmMapData.withArchivedData()
            val t = (System.currentTimeMillis() - t0) / 1000.0
            if (owner.useAutomaticCacheManagement()) {
                md.discardStaleData()
            } else if (t > 5.0) {
                alert = Pair(
                    tr("Cache size warning"),
                    tr("Your OSM data cache is getting large, which may lead to slow startup and shutdown times.\n\nYou may want to clear the cache (under Display settings) to improve performance."),
                )
            }
        } catch (e: Exception) {
            md = OsmMapData()
            md.purgeHard()
            if (e !== MapDataError.archiveDoesNotExist) {
                println("Database error: $e")
                alert = Pair(
                    tr("Database error"),
                    tr("Something went wrong while attempting to restore your data. Any pending changes have been lost. Sorry."),
                )
            }
        }
        mapData = md
        alert?.let { (title, message) -> MainThread.asyncAfter(0.5) { display.showAlert(title, message) } }

        objectFilters.onChange.subscribe(this) { mapData.clearCachedProperties(); setNeedsLayout() }
        whiteText = true

        viewPort.mapTransform.onChange.subscribe(this) { updateMapLocation() }

        mapData.undoContextForComment = { comment ->
            UndoContext(comment, viewPort.mapTransform.transform, owner.pushpinView()?.arrowPoint, selections)
        }
        mapData.undoCommentCallback = { undo, ctx ->
            if (!silentUndo) {
                viewPort.mapTransform.transform = ctx.mapTransform
                val title = if (undo) tr("Undo") else tr("Redo")
                selections = ctx.selections
                if (selectedNode?.deleted == true) selectedNode = null
                if (selectedWay?.deleted == true) selectedWay = null
                if (selectedRelation?.deleted == true) selectedRelation = null
                val pushpin = ctx.pushpinPoint
                val primary = selectedPrimary
                if (pushpin != null && primary != null) {
                    val loc = viewPort.mapTransform.latLon(forScreenPoint = pushpin)
                    val pos = primary.latLonOnObject(loc)
                    owner.placePushpin(viewPort.mapTransform.screenPoint(pos, birdsEye = true), primary)
                } else {
                    owner.removePin()
                }
                display.flashMessage(null, "$title ${ctx.comment}")
            }
        }
        OsmMapDataHooks.shownObjects = { shownObjects }
        setWillNotDraw(false)
    }

    /** Schedules a redraw (setNeedsLayout on iOS) */
    fun setNeedsLayout() {
        layoutDirty = true
        invalidate()
    }

    private var layoutDirty = true

    // MARK: Map data

    fun clearCachedProperties() {
        mapData.clearCachedProperties()
        setNeedsLayout()
    }

    /** Clean up display state after discardStaleData() trims objects from the cache. */
    fun cleanupAfterCacheTrim() {
        shownObjects = emptyList()
        fadingOutSet.clear()
        connectionBlinkTarget = null
        setNeedsLayout()
    }

    enum class MapDataPurgeStyle { hard, soft }

    fun purgeCachedData(style: MapDataPurgeStyle) {
        owner.unselectAll()
        when (style) {
            MapDataPurgeStyle.hard -> mapData.purgeHard()
            MapDataPurgeStyle.soft -> mapData.purgeSoft()
        }
        shownObjects = emptyList()
        fadingOutSet.clear()
        setNeedsLayout()
        updateMapLocation()
    }

    fun updateMapLocation() {
        if (visibility != VISIBLE || owner.isOwnerHidden || !isMainViewInitialized()) return
        if (viewPort.mapTransform.transform.a == 1.0) return // identity, we haven't been initialized yet
        val box = viewPort.boundingLatLonForScreen()
        if (box.size.height <= 0 || box.size.width <= 0) return
        mapData.downloadMissingData(box, progress) { error ->
            if (error != null) {
                MainThread.async {
                    if (visibility == VISIBLE && !owner.isOwnerHidden) display.presentError(null, error, flash = true)
                }
            } else {
                setNeedsLayout()
                owner.didDownloadData()
            }
        }
        setNeedsLayout()
    }

    // MARK: Common drawing helpers

    fun defaultColor(obj: OsmBaseObject): RGBAColor? {
        val tags = obj.tags
        return when {
            tags["shop"] != null -> shopColor
            tags["amenity"] != null || tags["building"] != null || tags["leisure"] != null -> amenityColor
            tags["tourism"] != null || tags["transport"] != null -> tourismColor
            tags["medical"] != null -> medicalColor
            tags["name"] != null -> poiColor
            tags["natural"] == "tree" -> treeColor
            obj is OsmNode && tags["highway"] == "stop" -> stopColor
            tags["natural"] == "spring" -> springColor
            else -> null
        }
    }

    fun resetDisplayLayers() {
        mapData.enumerateObjects { it.shapeLayers = null }
        setNeedsLayout()
    }

    // MARK: Select objects

    fun getVisibleObjects(): MutableList<OsmBaseObject> {
        val box = viewPort.boundingLatLonForScreen()
        val a = ArrayList<OsmBaseObject>(4000)
        mapData.enumerateObjects(box) { obj ->
            var show = obj.isShown
            if (show == TRISTATE.UNKNOWN) {
                if (!obj.deleted) {
                    if (obj is OsmNode) {
                        if (obj.wayCount == 0 || obj.hasInterestingTags() || (owner.useModifiedObjectHalo() && obj.isModified)) {
                            show = TRISTATE.YES
                        }
                    } else {
                        show = TRISTATE.YES
                    }
                }
                obj.isShown = if (show == TRISTATE.YES) TRISTATE.YES else TRISTATE.NO
            }
            if (show == TRISTATE.YES) a.add(obj)
        }
        return a
    }

    fun filterObjects(objects: MutableList<OsmBaseObject>) {
        val predicate = objectFilters.predicateForFilters()
        objects.retainAll { predicate(it) }
        val add = ArrayList<OsmBaseObject>()
        val remove = ArrayList<OsmBaseObject>()
        val objSet = objects.toHashSet()
        for (obj in objects) {
            if (obj is OsmRelation && obj.isMultipolygon()) {
                for (o in obj.allMemberObjects()) if (o is OsmWay) add.add(o)
            }
            if (obj is OsmWay && obj.parentRelations.isNotEmpty() && !obj.hasInterestingTags()) {
                var hidden = true
                for (parent in obj.parentRelations) {
                    if (!(parent.isMultipolygon() || parent.isBoundary()) || objSet.contains(parent)) {
                        hidden = false
                        break
                    }
                }
                if (hidden) remove.add(obj)
            }
        }
        val removeSet = remove.toHashSet()
        objects.removeAll { removeSet.contains(it) }
        objects.addAll(add)
    }

    fun getObjectsToDisplay(): List<OsmBaseObject> {
        var objectLimit = 300
        var objects: MutableList<OsmBaseObject> = getVisibleObjects()
        atVisibleObjectLimit = objects.size >= objectLimit
        if (objectFilters.enableObjectFilters) filterObjects(objects)
        if (viewPort.mapTransform.zoom() < 21.0) {
            objects = RenderInfo.sortByPriority(objects, objectLimit).toMutableList()
        }
        // sometimes there are way too many address nodes that clog up the view, so limit those items specifically
        objectLimit = objects.size
        var addressCount = 0
        while (addressCount < objectLimit) {
            val obj = objects[objectLimit - addressCount - 1]
            if (!obj.renderInfo.isAddressPoint) break
            addressCount += 1
        }
        if (addressCount > 50) {
            objects = objects.subList(0, objectLimit - addressCount).toMutableList()
        }
        return objects
    }

    /** Recompute the display list (layoutSublayersSafe on iOS) */
    fun layoutIfNeeded() {
        if (!layoutDirty) return
        layoutDirty = false
        shownObjects = getObjectsToDisplay() + fadingOutSet
    }

    // MARK: Highlighting and Selection

    var selections: Selections
        get() = Selections(selectedNode, selectedWay, selectedRelation)
        set(value) {
            selectedNode = value.node
            selectedWay = value.way
            selectedRelation = value.relation
        }

    val selectedPrimary: OsmBaseObject? get() = selectedNode ?: selectedWay ?: selectedRelation

    var selectedNode: OsmNode? = null
        set(value) {
            if (field !== value) {
                field = value
                setNeedsLayout()
                owner.selectionDidChange()
            }
        }

    var selectedWay: OsmWay? = null
        set(value) {
            if (field !== value) {
                field = value
                setNeedsLayout()
                owner.selectionDidChange()
            }
        }

    var selectedRelation: OsmRelation? = null
        set(value) {
            if (field !== value) {
                field = value
                setNeedsLayout()
                owner.selectionDidChange()
            }
        }

    // MARK: Blink animation

    private fun updateBlinkAnimation() {
        val link = app.kwi.map.DisplayLink.shared
        if (currentBlink != null || closeAreaBlinks.isNotEmpty()) {
            link.add(app.kwi.map.DisplayLink.AnimationId.blink) { invalidate() }
        } else {
            link.remove(app.kwi.map.DisplayLink.AnimationId.blink)
        }
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        if (owner.isOwnerHidden) return
        layoutIfNeeded()
        renderer.draw(canvas)
    }

    // MARK: Hit Testing

    // default hit test when clicking on the map, or drag-connecting
    fun osmHitTest(
        point: OSMPoint,
        radius: Double,
        isDragConnect: Boolean,
        ignoreList: Collection<OsmBaseObject>,
        segmentOut: IntArray? = null,
    ): OsmBaseObject? {
        if (visibility != VISIBLE) return null
        var bestDist = 1_000000.0
        val best = LinkedHashMap<OsmBaseObject, Int>()
        osmHitTestEnumerate(point, radius, viewPort, shownObjects, isDragConnect, ignoreList) { obj, dist, segment ->
            if (dist < bestDist) {
                bestDist = dist
                best.clear()
                best[obj] = segment
            } else if (dist == bestDist) {
                best[obj] = segment
            }
        }
        if (bestDist > 1.0) return null
        var pick: OsmBaseObject? = null
        if (isDragConnect) {
            pick = best.keys.firstOrNull { it.isRelation() == null }
        } else {
            val relation = selectedRelation
            if (relation != null) {
                pick = relation.members.mapNotNull { it.obj }.firstOrNull { best.containsKey(it) }
            }
            if (pick == null && selectedPrimary == null) {
                pick = best.keys.firstOrNull { it.isRelation() != null }
            }
        }
        if (pick == null) pick = best.keys.first()
        segmentOut?.set(0, best[pick] ?: 0)
        return pick
    }

    /** return all nearby objects */
    fun osmHitTestMultiple(point: OSMPoint, radius: Double): List<OsmBaseObject> {
        val objectSet = LinkedHashSet<OsmBaseObject>()
        osmHitTestEnumerate(point, radius, viewPort, shownObjects, true, emptyList()) { obj, _, _ -> objectSet.add(obj) }
        return objectSet.sortedWith { o1, o2 ->
            val diff1 = (if (o1.hasInterestingTags()) 1 else 0) - (if (o2.hasInterestingTags()) 1 else 0)
            if (diff1 != 0) return@sortedWith -diff1
            fun rank(o: OsmBaseObject) = if (o is OsmRelation) 1 else if (o is OsmWay) 2 else 0
            val diff = rank(o1) - rank(o2)
            if (diff != 0) return@sortedWith diff
            o1.ident.compareTo(o2.ident)
        }
    }

    /** drill down to a node in the currently selected way */
    fun osmHitTestNodeInSelectedWay(point: OSMPoint, radius: Double): OsmNode? {
        val way = selectedWay ?: return null
        var hit: OsmNode? = null
        var bestDist = 1_000000.0
        osmHitTestEnumerate(point, radius, viewPort, way.nodes, true, emptyList()) { obj, dist, _ ->
            if (dist < bestDist) {
                bestDist = dist
                hit = obj as OsmNode
            }
        }
        return if (bestDist <= 1.0) hit else null
    }

    companion object {
        /** how close to an object do we need to tap to select it */
        const val DefaultHitTestRadius = 10.0

        /** how close to an object do we need to drag a node to connect to it */
        const val DragConnectHitTestRadius = DefaultHitTestRadius * 0.6

        val shopColor = RGBAColor(0xAC / 255.0, 0x39 / 255.0, 0xAC / 255.0, 1.0)
        val treeColor = RGBAColor(18 / 255.0, 122 / 255.0, 56 / 255.0, 1.0)
        val amenityColor = RGBAColor(0x73 / 255.0, 0x4A / 255.0, 0x08 / 255.0, 1.0)
        val tourismColor = RGBAColor(0x00 / 255.0, 0x92 / 255.0, 0xDA / 255.0, 1.0)
        val medicalColor = RGBAColor(0xDA / 255.0, 0x00 / 255.0, 0x92 / 255.0, 1.0)
        val poiColor = RGBAColor.blue
        val stopColor = RGBAColor(196 / 255.0, 4 / 255.0, 4 / 255.0, 1.0)
        val springColor = RGBAColor(0.4, 0.4, 1.0, 1.0)

        private fun hitTestLineSegment(point: LatLon, maxDegrees: OSMSize, coord1: LatLon, coord2: LatLon): Double {
            val line1 = OSMPoint((coord1.lon - point.lon) / maxDegrees.width, (coord1.lat - point.lat) / maxDegrees.height)
            val line2 = OSMPoint((coord2.lon - point.lon) / maxDegrees.width, (coord2.lat - point.lat) / maxDegrees.height)
            return OSMPoint.zero.distanceToLineSegment(line1, line2)
        }

        private fun hitTestWay(way: OsmWay, location: LatLon, maxDegrees: OSMSize, segment: IntArray): Double {
            var previous = LatLon.zero
            var seg = -1
            var bestDist = 1_000000.0
            for (node in way.nodes) {
                if (seg >= 0) {
                    val dist = hitTestLineSegment(location, maxDegrees, node.latLon, previous)
                    if (dist < bestDist) {
                        bestDist = dist
                        segment[0] = seg
                    }
                }
                seg += 1
                previous = node.latLon
            }
            return bestDist
        }

        private fun hitTestNode(node: OsmNode, location: LatLon, maxDegrees: OSMSize): Double =
            hypot((location.lon - node.latLon.lon) / maxDegrees.width, (location.lat - node.latLon.lat) / maxDegrees.height)

        /** distance is in units of the hit test radius */
        fun osmHitTestEnumerate(
            point: OSMPoint,
            radius: Double,
            viewPort: MapViewPort,
            objects: List<OsmBaseObject>,
            testNodes: Boolean,
            ignoreList: Collection<OsmBaseObject>,
            block: (OsmBaseObject, Double, Int) -> Unit,
        ) {
            val ignore = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<OsmBaseObject, Boolean>())
            ignore.addAll(ignoreList)
            val location = viewPort.mapTransform.latLon(forScreenPoint = point)
            val ppd = viewPort.pixelsPerDegree()
            val maxDegrees = OSMSize(radius / ppd.width, radius / ppd.height)
            val NODE_BIAS = 0.5
            val parentRelations = LinkedHashSet<OsmRelation>()
            val seg = IntArray(1)
            for (obj in objects) {
                if (obj.deleted) continue
                when (obj) {
                    is OsmNode -> {
                        if (!ignore.contains(obj) && (testNodes || obj.wayCount == 0)) {
                            val dist = hitTestNode(obj, location, maxDegrees) * NODE_BIAS
                            if (dist <= 1.0) {
                                block(obj, dist, 0)
                                parentRelations.addAll(obj.parentRelations)
                            }
                        }
                    }
                    is OsmWay -> {
                        if (!ignore.contains(obj)) {
                            seg[0] = 0
                            val distToWay = hitTestWay(obj, location, maxDegrees, seg)
                            if (distToWay <= 1.0) {
                                block(obj, distToWay, seg[0])
                                parentRelations.addAll(obj.parentRelations)
                            }
                        }
                        if (testNodes) {
                            for (node in obj.nodes) {
                                if (ignore.contains(node)) continue
                                val dist = hitTestNode(node, location, maxDegrees) * NODE_BIAS
                                if (dist < 1.0) {
                                    block(node, dist, 0)
                                    parentRelations.addAll(node.parentRelations)
                                }
                            }
                        }
                    }
                    is OsmRelation -> {
                        if (obj.isMultipolygon() && !ignore.contains(obj)) {
                            var bestDist = 10000.0
                            for (member in obj.members) {
                                val way = member.obj as? OsmWay ?: continue
                                if (ignore.contains(way)) continue
                                if (member.role == "inner" || member.role == "outer") {
                                    val dist = hitTestWay(way, location, maxDegrees, seg)
                                    if (dist < bestDist) bestDist = dist
                                }
                            }
                            if (bestDist <= 1.0) block(obj, bestDist, 0)
                        }
                    }
                }
            }
            for (relation in parentRelations) block(relation, 1.0, 0)
        }
    }
}

/** Show an alert built from actions (UIAlertController presented by EditorMapLayer.presentAlert) */
fun EditorMapLayer.presentActions(title: String?, message: String?, actions: List<AlertAction>, sheet: Boolean) {
    if (sheet) display.presentActionSheet(title, message, actions) else display.presentAlert(title, message, actions)
}

