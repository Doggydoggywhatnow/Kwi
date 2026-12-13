// Port of Shared/MapView.swift
//
// MapView owns the editor layer and the pushpin, both of which are child views of MapLayersView.

package app.kwi.map

import android.view.View
import android.widget.FrameLayout
import app.kwi.editor.EDIT_ACTION
import app.kwi.editor.EditorFilters
import app.kwi.editor.EditorMapLayer
import app.kwi.editor.EditorMapLayerOwner
import app.kwi.editor.addNode
import app.kwi.editor.canPasteTags
import app.kwi.editor.dragBegin
import app.kwi.editor.dragContinue
import app.kwi.editor.dragFinish
import app.kwi.editor.editActionsAvailable
import app.kwi.editor.longPressAtPoint
import app.kwi.editor.performEdit
import app.kwi.editor.prepareNodeRotation
import app.kwi.editor.redo
import app.kwi.editor.rotateBegin
import app.kwi.editor.rotateContinue
import app.kwi.editor.rotateFinish
import app.kwi.editor.selectObjectAtPoint
import app.kwi.editor.setTagsForCurrentObject
import app.kwi.editor.undo
import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmMapData
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmRelation
import app.kwi.osm.OsmWay
import app.kwi.osm.Selections
import app.kwi.tiles.TileServer
import app.kwi.ui.AlertAction
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.util.LatLon
import app.kwi.util.OSMPoint
import app.kwi.util.tr

data class MapLocation(
    val longitude: Double,
    val latitude: Double,
    val zoom: Double = 0.0,
    /** degrees clockwise from north */
    val direction: Double = 0.0,
    val view: MapViewState? = null,
)

class MapView(val mainView: MainViewController, val layers: MapLayersView) : EditorMapLayerOwner {
    val viewPort: MapViewPort get() = mainView.viewPort
    val context get() = layers.context

    /** Non-null while rotating an object: the rotation center */
    var isRotateObjectMode: LatLon? = null

    val editorLayer: EditorMapLayer = EditorMapLayer(context, this, viewPort, mainView)

    var pushPin: PushPinView? = null
        private set
    var pushPinIsOnscreen = false

    /** The actions in the edit toolbar, observed by the UI */
    var editControlActions: List<EDIT_ACTION> = emptyList()
        private set

    var isHidden = false
        set(value) {
            val old = field
            field = value
            editorLayer.visibility = if (value) View.INVISIBLE else View.VISIBLE
            pushPin?.visibility = if (value) View.INVISIBLE else View.VISIBLE
            if (old && !value && mainView.isInitialized) {
                editorLayer.updateMapLocation()
                pushPin?.let { if (!viewPort.screenBounds.containsPoint(it.arrowPoint)) unselectAll() }
            }
            mainView.editToolbarChanged()
        }

    override val isOwnerHidden: Boolean get() = isHidden

    init {
        layers.addView(editorLayer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        editorLayer.isMainViewInitialized = { mainView.isInitialized }
        viewPort.mapTransform.onChange.subscribe(this) { mapTransformDidChange() }

        fun checkForOverlayChange() {
            val overlaysEnabled = mainView.viewState.overlayMask.contains(MapViewOverlays.DATAOVERLAY)
            val noNameEnabled = mainView.settings.tileOverlaySelections.value.contains(TileServer.noName.identifier)
            if ((overlaysEnabled && noNameEnabled) != useNoNameRoadHalo() ||
                (overlaysEnabled && mainView.settings.showModifiedObjectHalo.value) != useModifiedObjectHalo()
            ) {
                editorLayer.clearCachedProperties()
            }
        }
        mainView.settings.tileOverlaySelections.subscribe(this) { checkForOverlayChange() }
        mainView.viewState.onChange.subscribe(this) { checkForOverlayChange() }
        mainView.settings.showModifiedObjectHalo.subscribe(this) { editorLayer.clearCachedProperties() }
        mainView.settings.enableTurnRestriction.subscribe(this) { editorLayer.clearCachedProperties() }
    }

    val mapData: OsmMapData get() = editorLayer.mapData
    val selectedPrimary: OsmBaseObject? get() = editorLayer.selectedPrimary
    val objectFilters: EditorFilters get() = editorLayer.objectFilters
    val selections: Selections get() = editorLayer.selections
    val shownObjects: List<OsmBaseObject> get() = editorLayer.shownObjects
    var whiteText: Boolean
        get() = editorLayer.whiteText
        set(v) {
            editorLayer.whiteText = v
        }

    fun setTagsForCurrentObject(tags: Map<String, String>) = editorLayer.setTagsForCurrentObject(tags)
    fun purgeCachedData(style: EditorMapLayer.MapDataPurgeStyle) = editorLayer.purgeCachedData(style)
    fun canPasteTags() = editorLayer.canPasteTags()

    fun didReceiveMemoryWarning() {
        editorLayer.purgeCachedData(EditorMapLayer.MapDataPurgeStyle.soft)
        editorLayer.mapData.archiveModifiedData()
    }

    // MARK: ViewPort changed

    fun mapTransformDidChange() {
        updateIsZoomedOut()
        val pin = pushPin ?: return
        val isInside = viewPort.screenBounds.containsPoint(pin.arrowPoint)
        if (pushPinIsOnscreen && !isInside && !pin.isDragging) {
            layers.performHapticFeedback(android.view.HapticFeedbackConstants.REJECT)
        }
        pushPinIsOnscreen = isInside
    }

    fun updateIsZoomedOut() {
        val area = app.kwi.util.visibleEarthAreaAt(viewPort.mapTransform.zoom())
        var isZoomedOut = area > 2.0 * 1000 * 1000
        if (!isHidden && editorLayer.shownObjects.isNotEmpty() && !editorLayer.atVisibleObjectLimit && area < 1000.0 * 1000 * 1000) {
            isZoomedOut = false
        }
        mainView.viewState.zoomedOut = isZoomedOut
    }

    // MARK: Rotate object

    fun endObjectRotation() {
        if (isRotateObjectMode == null) return
        isRotateObjectMode = null
        placePushpinForSelection()
        editorLayer.dragState.confirmDrag = false
        mainView.rotateObjectActive.value = false
    }

    override fun startObjectRotation() {
        endObjectRotation()
        val center = editorLayer.selectedNode?.latLon ?: editorLayer.selectedWay?.centerPoint() ?: editorLayer.selectedRelation?.centerPoint() ?: return
        if (editorLayer.canRotateSelectedNode()) editorLayer.prepareNodeRotation()
        isRotateObjectMode = center
        editorLayer.rotateBegin()
        removePin()
        mainView.rotateObjectActive.value = true
    }

    /** Called by the rotation overlay */
    fun rotateObject(delta: Double) {
        val center = isRotateObjectMode ?: return
        editorLayer.rotateContinue(delta, center)
    }

    fun finishObjectRotation() {
        editorLayer.rotateFinish()
        endObjectRotation()
    }

    // MARK: Discard stale data

    fun discardStaleData() {
        if (!mainView.settings.enableAutomaticCacheManagement) return
        val s = editorLayer.selections
        val protected = listOfNotNull<OsmBaseObject>(s.node, s.way, s.relation).toSet()
        if (editorLayer.mapData.discardStaleData(protectedObjects = protected)) {
            editorLayer.cleanupAfterCacheTrim()
            MessageDisplay.flashMessage(null, tr("Cache trimmed"))
            editorLayer.updateMapLocation()
        }
    }

    // MARK: Undo/Redo

    fun undo() {
        if (isHidden) {
            MessageDisplay.flashMessage(null, tr("Editing layer not visible"))
            return
        }
        if (pushPin != null && editorLayer.selectedPrimary == null) {
            removePin()
            return
        }
        removePin()
        editorLayer.undo()
    }

    fun redo() {
        if (isHidden) {
            MessageDisplay.flashMessage(null, tr("Editing layer not visible"))
            return
        }
        removePin()
        editorLayer.redo()
    }

    fun copy() = editorLayer.performEdit(EDIT_ACTION.COPYTAGS)
    fun paste() = editorLayer.performEdit(EDIT_ACTION.PASTETAGS)
    fun delete() = editorLayer.performEdit(EDIT_ACTION.DELETE)

    // show/hide edit control based on selection
    fun updateEditControl() {
        val show = pushPin != null || editorLayer.selectedPrimary != null
        if (show) {
            val primary = editorLayer.selectedPrimary
            editControlActions = if (primary == null) {
                listOf(EDIT_ACTION.EDITTAGS, EDIT_ACTION.ADDNOTE, EDIT_ACTION.PASTETAGS)
            } else {
                val relation = primary.isRelation()
                if (relation != null) {
                    when {
                        relation.isRestriction() -> listOf(EDIT_ACTION.EDITTAGS, EDIT_ACTION.PASTETAGS, EDIT_ACTION.RESTRICT)
                        relation.isMultipolygon() -> listOf(EDIT_ACTION.EDITTAGS, EDIT_ACTION.PASTETAGS, EDIT_ACTION.MORE)
                        else -> listOf(EDIT_ACTION.EDITTAGS, EDIT_ACTION.PASTETAGS)
                    }
                } else {
                    listOf(EDIT_ACTION.EDITTAGS, EDIT_ACTION.PASTETAGS, EDIT_ACTION.DELETE, EDIT_ACTION.MORE)
                }
            }
        } else {
            editControlActions = emptyList()
        }
        mainView.editToolbarChanged()
    }

    val editToolbarVisible: Boolean get() = (pushPin != null || editorLayer.selectedPrimary != null) && !isHidden

    fun performEdit(action: EDIT_ACTION) = editorLayer.performEdit(action)

    override fun presentEditActionSheet() {
        val actionList = editorLayer.editActionsAvailable()
        if (actionList.isEmpty()) return
        val actions = actionList.map { a -> AlertAction(a.actionTitle().first) { editorLayer.performEdit(a) } } +
            AlertAction(tr("Cancel"), AlertAction.Style.cancel)
        MessageDisplay.presentActionSheet(null, null, actions)
    }

    override fun presentTagEditor() = mainView.presentTagEditor()

    override fun presentTurnRestrictionEditor() {
        val selectedPrimary = editorLayer.selectedPrimary ?: return
        val pin = pushPin ?: return

        fun showRestrictionEditor() {
            mainView.userOverrodeLocationPosition = true
            // scroll view so intersection stays visible in the top half of the screen
            val pt = pin.arrowPoint
            viewPort.adjustOrigin(OSMPoint(-pt.x, -viewPort.screenSize.height / 4 - pt.y))
            mainView.presentTurnRestrictions(editorLayer.selectedNode)
        }

        fun restrictionEditWarning(viaNode: OsmNode?) {
            var warn = false
            for (relation in viaNode?.parentRelations ?: emptyList()) {
                if (relation.isRestriction()) {
                    val type = relation.tags["type"]
                    if (type?.startsWith("restriction:") == true || relation.tags["except"] != null) warn = true
                }
            }
            if (warn) {
                MessageDisplay.presentAlert(
                    "Unsupported turn restriction type",
                    "One or more turn restrictions connected to this node have extended properties that will not be displayed.\n\nModififying these restrictions may destroy important information.",
                    listOf(
                        AlertAction(tr("Edit restrictions"), AlertAction.Style.destructive) { showRestrictionEditor() },
                        AlertAction(tr("Cancel"), AlertAction.Style.cancel),
                    ),
                )
            } else {
                showRestrictionEditor()
            }
        }

        if (selectedPrimary is OsmRelation) {
            val fromWay = selectedPrimary.member(byRole = "from")?.obj as? OsmWay
            val viaNode = selectedPrimary.member(byRole = "via")?.obj as? OsmNode
            if (viaNode == null) {
                MessageDisplay.showAlert(
                    tr("Unsupported turn restriction type"),
                    tr("This app does not yet support editing turn restrictions without a node as the 'via' member"),
                )
                return
            }
            editorLayer.selectedWay = fromWay
            editorLayer.selectedNode = viaNode
            placePushpinForSelection()
            restrictionEditWarning(viaNode)
        } else if (selectedPrimary is OsmNode) {
            restrictionEditWarning(editorLayer.selectedNode)
        }
    }

    // MARK: PushPin

    fun selectObject(obj: OsmBaseObject?, point: OSMPoint? = null) {
        editorLayer.selectedNode = obj as? OsmNode
        editorLayer.selectedWay = obj as? OsmWay
        editorLayer.selectedRelation = obj as? OsmRelation
        if (obj is OsmNode) editorLayer.mapData.waysContaining(obj).firstOrNull()?.let { editorLayer.selectedWay = it }
        placePushpinForSelection(point)
    }

    override fun unselectAll() {
        editorLayer.selectedNode = null
        editorLayer.selectedWay = null
        editorLayer.selectedRelation = null
        tapAndDragSelections = null
        removePin()
    }

    override fun placePushpinForSelection(at: OSMPoint?) {
        val selection = editorLayer.selectedPrimary
        if (selection == null) {
            removePin()
            return
        }
        when (mainView.viewState.state) {
            MapViewState.AERIAL, MapViewState.BASEMAP -> mainView.viewState.state = MapViewState.EDITORAERIAL
            else -> {}
        }
        val loc = if (at != null) selection.latLonOnObject(viewPort.mapTransform.latLon(forScreenPoint = at)) else selection.selectionPoint()
        val point = viewPort.mapTransform.screenPoint(loc, birdsEye = true)
        placePushpin(point, selection)
        if (mainView.viewState.zoomedOut) {
            mainView.centerOn(loc, metersWide = 30.0, orientNorth = false)
        } else if (!viewPort.screenBounds.containsPoint(pushPin!!.arrowPoint)) {
            mainView.centerOn(loc, zoom = null, rotation = null)
        }
    }

    override fun removePin() {
        pushPin?.let { layers.removeView(it) }
        pushPin = null
        updateEditControl()
        mainView.magnifyingGlassVisible.value = false
    }

    /** Called by the pushpin while the user is dragging it */
    fun onPushPinDrag(pin: PushPinView, state: DragState, obj: OsmBaseObject?, dx: Double, dy: Double) {
        when (state) {
            DragState.ended, DragState.cancelled -> {
                DisplayLink.shared.remove(DisplayLink.AnimationId.pinDragScroll)
                val isRotate = isRotateObjectMode != null
                if (isRotate) endObjectRotation()
                editorLayer.currentBlink = null
                if (obj != null) editorLayer.dragFinish(obj, isRotate)
                mainView.magnifyingGlassVisible.value = false
            }
            DragState.began, DragState.changed -> {
                if (state == DragState.began && obj != null) {
                    editorLayer.dragBegin(OSMPoint(pin.arrowPoint.x - dx, pin.arrowPoint.y - dy))
                }
                fun dragObjectToPushpin() {
                    if (obj != null) editorLayer.dragContinue(obj, pin.arrowPoint, isRotateObjectMode)
                }
                val minDistanceSide = 40.0
                val minDistanceTop = minDistanceSide + mainView.safeAreaTop
                val minDistanceBottom = minDistanceSide + 120.0
                val arrow = pin.arrowPoint
                val screen = viewPort.screenBounds
                val scrollSpeed = 10.0
                var scrollx = 0.0
                var scrolly = 0.0
                if (arrow.x < screen.minX + minDistanceSide) scrollx = -scrollSpeed
                else if (arrow.x > screen.maxX - minDistanceSide) scrollx = scrollSpeed
                if (arrow.y < screen.minY + minDistanceTop) scrolly = -scrollSpeed
                else if (arrow.y > screen.maxY - minDistanceBottom) scrolly = scrollSpeed
                if (scrollx != 0.0 || scrolly != 0.0) {
                    val v = (arrow - viewPort.screenCenterPoint()).unitVector()
                    scrollx = scrollSpeed * v.x
                    scrolly = scrollSpeed * v.y
                    var prevTime = DisplayLink.now()
                    DisplayLink.shared.add(DisplayLink.AnimationId.pinDragScroll) {
                        val now = DisplayLink.now()
                        val duration = now - prevTime
                        prevTime = now
                        val sx = scrollx * duration * 60.0
                        val sy = scrolly * duration * 60.0
                        viewPort.adjustOrigin(OSMPoint(-sx, -sy))
                        val newArrowPoint = pin.arrowPoint.withOffset(sx, sy)
                        pin.location = viewPort.mapTransform.latLon(forScreenPoint = newArrowPoint)
                        dragObjectToPushpin()
                        mainView.magnifyingGlassSource(pin.arrowPoint)
                    }
                } else {
                    DisplayLink.shared.remove(DisplayLink.AnimationId.pinDragScroll)
                }
                dragObjectToPushpin()
                mainView.magnifyingGlassSource(arrow)
            }
        }
    }

    override fun placePushpin(at: OSMPoint, obj: OsmBaseObject?) {
        removePin()
        editorLayer.dragState.confirmDrag = false
        val pin = PushPinView(context, viewPort)
        pushPin = pin
        refreshPushpinText()
        layers.addView(pin, layers.indexOfChild(editorLayer) + 1, FrameLayout.LayoutParams(10, 10))
        pin.location = viewPort.mapTransform.latLon(forScreenPoint = at)
        pin.visibility = if (isHidden) View.INVISIBLE else View.VISIBLE
        val weakObj = java.lang.ref.WeakReference(obj)
        pin.dragCallback = { p, state, dx, dy -> onPushPinDrag(p, state, weakObj.get(), dx, dy) }
        if (obj == null) {
            val b = viewPort.screenBounds
            pin.post { pin.animateMove(OSMPoint(b.maxX, b.minY)) }
            pin.showPlaceholder = true
            mainView.magnifyingGlassSource(pin.arrowPoint)
        }
        updateEditControl()
    }

    fun refreshPushpinText() {
        val d = editorLayer.selectedPrimary?.friendlyDescriptionWithFeature()
        pushPin?.texts = if (d != null) listOfNotNull(d.first, d.second) else listOf(tr("(new object)"))
    }

    // MARK: Gestures

    var tapAndDragSelections: Selections? = null
    var tapAndDragPushpinLatLon: LatLon? = null

    fun handleTapAndDragBegan() {
        val s = tapAndDragSelections ?: return
        editorLayer.selections = s
        val ll = tapAndDragPushpinLatLon
        if (ll != null) placePushpinForSelection(viewPort.mapTransform.screenPoint(ll, birdsEye = true)) else removePin()
        tapAndDragSelections = null
    }

    fun handleTapAndDragChanged(deltaY: Double) {
        val scale = 1.0 - deltaY * 0.01
        viewPort.adjustZoom(scale, viewPort.screenCenterPoint())
    }

    /** Invoked to select an object on the screen */
    fun handleTap(point: OSMPoint) {
        tapAndDragSelections = editorLayer.selections
        tapAndDragPushpinLatLon = pushPin?.let { viewPort.mapTransform.latLon(forScreenPoint = it.arrowPoint) }
        if (mainView.plusButtonTimestamp != 0.0) {
            editorLayer.addNode(point)
        } else {
            editorLayer.selectObjectAtPoint(point)
        }
    }

    /** long press on map allows selection of various objects near the location */
    fun handleLongPress(point: OSMPoint) {
        if (!isHidden) editorLayer.longPressAtPoint(point)
    }

    /** Equivalent to holding + and tapping */
    fun addNode(location: OSMPoint) = editorLayer.addNode(location)

    // MARK: EditorMapLayerOwner

    override fun pushpinView() = pushPin
    override fun useTurnRestrictions() = mainView.settings.enableTurnRestriction.value
    override fun useNoNameRoadHalo() = mainView.noNameLayerActive()
    override fun useModifiedObjectHalo() = mainView.displayDataOverlayLayers && mainView.settings.showModifiedObjectHalo.value
    override fun useAutomaticCacheManagement() = mainView.settings.enableAutomaticCacheManagement

    override fun didUpdateObject() {
        refreshPushpinText()
        mainView.updateMapMarkerButtonPositions()
    }

    override fun didDownloadData() = mainView.updateMapMarkers()

    override fun selectionDidChange() {
        updateEditControl()
        mainView.didSelectObject(editorLayer.selectedPrimary)
    }

    override fun addNote() {
        val pin = pushPin ?: return
        val pos = viewPort.mapTransform.latLon(forScreenPoint = pin.arrowPoint)
        mainView.presentNewNote(pos)
        removePin()
    }

    override fun presentTagMerge(current: Map<String, String>, incoming: Map<String, String>, objectName: String, source: app.kwi.ui.TagMergeSource, completion: (Map<String, String>?) -> Unit) {
        app.kwi.ui.presentTagMerge(current, incoming, objectName, source, completion)
    }
}
