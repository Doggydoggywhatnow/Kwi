// Port of App/MainViewController.swift (non-UI logic; the buttons are drawn by MainScreen.kt)

package app.kwi.ui

import android.content.Context
import android.location.Location
import android.view.View
import android.widget.FrameLayout
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import app.kwi.editor.EDIT_ACTION
import app.kwi.location.LocationProvider
import app.kwi.map.CrossHairsView
import app.kwi.map.DisplayLink
import app.kwi.map.LocationBallView
import app.kwi.map.MapGestureDelegate
import app.kwi.map.MapLayersView
import app.kwi.map.MapLocation
import app.kwi.map.MapView
import app.kwi.map.MapViewOverlays
import app.kwi.map.MapViewPort
import app.kwi.map.MapViewState
import app.kwi.map.ViewPortRotationStyle
import app.kwi.map.contains
import app.kwi.osm.MapViewProgress
import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmMapDataHooks
import app.kwi.presets.AppEnvironment
import app.kwi.presets.CountryCoder
import app.kwi.tiles.MercatorTileLayer
import app.kwi.tiles.TileServer
import app.kwi.util.LatLon
import app.kwi.util.MainThread
import app.kwi.util.Notify
import app.kwi.util.NotificationService
import app.kwi.util.OSMPoint
import app.kwi.util.UserPrefs
import app.kwi.util.notify
import app.kwi.util.tr
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

enum class MainViewButtonLayout { buttonsOnLeft, buttonsOnRight }

enum class GPS_STATE { NONE, LOCATION, HEADING }

class ViewStateAndOverlays {
    val onChange = NotificationService<Unit>()

    var state: MapViewState = UserPrefs.shared.mapViewState.value?.let { MapViewState.entries.getOrNull(it) } ?: MapViewState.EDITORAERIAL
        set(value) {
            if (field != value) {
                field = value
                onChange.notify()
                UserPrefs.shared.mapViewState.value = value.ordinal
            }
        }

    var overlayMask: Int = UserPrefs.shared.mapViewOverlays.value ?: 0
        set(value) {
            if (field != value) {
                field = value
                onChange.notify()
                UserPrefs.shared.mapViewOverlays.value = value
            }
        }

    /** Initial value is true since viewPort transform initial value is identity */
    var zoomedOut = true
        set(value) {
            if (field != value) {
                field = value
                onChange.notify()
            }
        }

    /** When zoomed out the user's preferred state is overridden */
    val effectiveState: MapViewState
        get() = when {
            zoomedOut && state == MapViewState.EDITOR -> MapViewState.BASEMAP
            zoomedOut && state == MapViewState.EDITORAERIAL -> MapViewState.AERIAL
            else -> state
        }

    val effectiveOverlays: Int
        get() = if (zoomedOut && state == MapViewState.EDITORAERIAL) overlayMask or MapViewOverlays.LOCATOR else overlayMask
}

class DisplaySettings {
    val enableRotation = Notify(UserPrefs.shared.mapViewEnableRotation.value ?: true).also { n ->
        n.subscribe(this) { UserPrefs.shared.mapViewEnableRotation.value = it }
    }
    val enableBirdsEye = Notify(UserPrefs.shared.mapViewEnableBirdsEye.value ?: false).also { n ->
        n.subscribe(this) { UserPrefs.shared.mapViewEnableBirdsEye.value = it }
    }
    var enableAutomaticCacheManagement: Boolean = UserPrefs.shared.automaticCacheManagement.value ?: true
        set(v) {
            field = v
            UserPrefs.shared.automaticCacheManagement.value = v
        }
    val displayGpxTracks = Notify(UserPrefs.shared.mapViewEnableBreadCrumb.value ?: false).also { n ->
        n.subscribe(this) { UserPrefs.shared.mapViewEnableBreadCrumb.value = it }
    }
    val buttonLayout = Notify(
        UserPrefs.shared.mapViewButtonLayout.value?.let { MainViewButtonLayout.entries.getOrNull(it) } ?: MainViewButtonLayout.buttonsOnRight,
    ).also { n -> n.subscribe(this) { UserPrefs.shared.mapViewButtonLayout.value = it.ordinal } }
    val enableTurnRestriction = Notify(UserPrefs.shared.mapViewEnableTurnRestriction.value ?: false).also { n ->
        n.subscribe(this) { UserPrefs.shared.mapViewEnableTurnRestriction.value = it }
    }
    val tileOverlaySelections = Notify(UserPrefs.shared.tileOverlaySelections.value ?: emptyList()).also { n ->
        n.subscribe(this) { UserPrefs.shared.tileOverlaySelections.value = it }
    }
    val showModifiedObjectHalo = Notify(UserPrefs.shared.showModifiedObjectHalo.value ?: false).also { n ->
        n.subscribe(this) { UserPrefs.shared.showModifiedObjectHalo.value = it }
    }
}

/** Screens and dialogs the main view controller can present (implemented by MainActivity) */
interface Navigator {
    fun presentTagEditor()
    fun openUrl(url: String)
    fun requestLocationPermission()
}

class MainViewController(val context: Context) : MapViewProgress, MapGestureDelegate {
    val settings = DisplaySettings()
    val viewState = ViewStateAndOverlays()
    val viewPort = MapViewPort()
    var isInitialized = false
        private set
    var navigator: Navigator? = null

    /** The user's general vicinity; only updated after moving a large distance */
    var currentRegion = AppEnvironment.currentRegion
        private set(value) {
            field = value
            AppEnvironment.currentRegion = value
            value.saveToUserPrefs()
        }

    // MARK: Compose-observable state for MainScreen

    val undoEnabled = mutableStateOf(false)
    val redoEnabled = mutableStateOf(false)
    val undoRedoVisible = mutableStateOf(false)
    val uploadCount = mutableIntStateOf(0)
    val progressActiveState = mutableStateOf(false)
    val zoomInToEditVisible = mutableStateOf(false)
    val addNodeVisible = mutableStateOf(true)
    val aerialAlignmentVisible = mutableStateOf(false)
    val aerialAlignmentText = mutableStateOf("(0,0)")
    val dPadVisible = mutableStateOf(false)
    val aerialAttribution = mutableStateOf<Pair<String?, String>?>(null)
    val gpsStateValue = mutableStateOf(GPS_STATE.NONE)
    val centerOnGPSVisible = mutableStateOf(false)
    val editToolbarActions = mutableStateOf<List<EDIT_ACTION>>(emptyList())
    val editToolbarVisible = mutableStateOf(false)
    val rulerText = mutableStateOf("")
    val compassAngle = mutableStateOf(0.0)
    val flashMessage = mutableStateOf<String?>(null)
    val buttonLayoutState = mutableStateOf(settings.buttonLayout.value)
    val rotateObjectActive = mutableStateOf(false)
    val magnifyingGlassVisible = mutableStateOf(false)
    val magnifyingGlassPoint = mutableStateOf(OSMPoint.zero)
    var safeAreaTop = 0.0

    // MARK: Views

    val mapLayersView = MapLayersView(context, viewPort)
    lateinit var aerialLayer: MercatorTileLayer
        private set
    var basemapLayer: MercatorTileLayer? = null
        private set
    /** Set instead of basemapLayer when the basemap is a vector style */
    var basemapVectorView: app.kwi.tiles.MapLibreVectorTilesView? = null
        private set
    private val basemapView: View? get() = basemapLayer ?: basemapVectorView
    private var isStarted = false
    lateinit var locatorLayer: MercatorTileLayer
        private set
    private val overlayLayers = ArrayList<MercatorTileLayer>()
    lateinit var mapView: MapView
        private set
    private lateinit var crossHairs: CrossHairsView
    lateinit var locationBallView: LocationBallView
        private set

    private val lp get() = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)

    var basemapServer: TileServer
        get() {
            val ident = UserPrefs.shared.currentBasemapSelection.value
            return BasemapServerList.firstOrNull { it.identifier == ident } ?: BasemapServerList.first()
        }
        set(value) {
            basemapLayer?.let { mapLayersView.removeView(it) }
            basemapLayer = null
            basemapVectorView?.let {
                mapLayersView.removeView(it)
                it.destroy()
            }
            basemapVectorView = null
            if (value.isVector) {
                val view = app.kwi.tiles.MapLibreVectorTilesView.create(context, viewPort, value)
                // place at bottom so everything else is drawn above it
                mapLayersView.addView(view, 0, lp)
                if (isStarted) view.lifecycleStart()
                basemapVectorView = view
            } else {
                val layer = MercatorTileLayer(context, viewPort, this)
                layer.tileServer = value
                layer.supportDarkMode = true
                layer.darkMode = isDarkMode()
                layer.onError = { s, e -> MessageDisplay.presentError(s.name, e, flash = true) }
                mapLayersView.addView(layer, mapLayersView.indexOfChild(aerialLayer) + 1, lp)
                basemapLayer = layer
            }
            basemapView?.visibility = if (viewState.effectiveState == MapViewState.BASEMAP) View.VISIBLE else View.INVISIBLE
            UserPrefs.shared.currentBasemapSelection.value = value.identifier
        }

    /** Forwarded from the activity: vector basemaps render only while started */
    fun onStart() {
        isStarted = true
        basemapVectorView?.lifecycleStart()
    }

    fun onStop() {
        isStarted = false
        basemapVectorView?.lifecycleStop()
    }

    fun purgeBasemapCache() {
        basemapLayer?.purgeTileCache()
        basemapVectorView?.purgeTileCache()
    }

    fun basemapDiskCacheSize(): Pair<Long, Int> =
        basemapLayer?.getDiskCacheSize() ?: basemapVectorView?.getDiskCacheSize() ?: Pair(0L, 0)

    var displayDataOverlayLayers = UserPrefs.shared.mapViewEnableDataOverlay.value ?: false
        set(value) {
            field = value
            UserPrefs.shared.mapViewEnableDataOverlay.value = value
            if (::dataOverlayLayer.isInitialized) {
                dataOverlayLayer.visibility = if (value) View.VISIBLE else View.INVISIBLE
                dataOverlayLayer.setNeedsLayout()
            }
            updateTileOverlayLayers(viewPort.screenCenterLatLon())
        }

    private fun isDarkMode(): Boolean =
        (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    fun setup() {
        mapLayersView.gestureDelegate = this
        mapLayersView.enableBirdsEye = { settings.enableBirdsEye.value }
        mapLayersView.enableRotation = { settings.enableRotation.value && mapView.isRotateObjectMode == null }

        // aerial imagery
        aerialLayer = MercatorTileLayer(context, viewPort, this)
        aerialLayer.tileServer = AppState.shared.tileServerList.currentServer
        aerialLayer.visibility = View.INVISIBLE
        aerialLayer.onError = { s, e -> MessageDisplay.presentError(s.name, e, flash = true) }
        mapLayersView.addView(aerialLayer, lp)

        // basemap
        basemapServer = basemapServer
        basemapView?.visibility = View.INVISIBLE

        // locator overlay
        locatorLayer = MercatorTileLayer(context, viewPort, this)
        locatorLayer.tileServer = AppState.shared.tileServerList.mapboxLocator
        locatorLayer.visibility = View.INVISIBLE
        mapLayersView.addView(locatorLayer, lp)

        // editor
        mapView = MapView(this, mapLayersView)
        setupMapMarkers()
        setupGpx()
        setupDataOverlays()
        mapLayersView.pushPinHitTest = { pt ->
            (mapView.pushPin?.let { it.visibility == View.VISIBLE && it.hits(pt) } ?: false) || mapMarkersView.markerAt(pt) != null
        }
        app.kwi.ui.search.SearchHooks.noteLocation = { id -> app.kwi.osm.OsmNote.download(id).latLon }

        crossHairs = CrossHairsView(context)
        mapLayersView.addView(crossHairs, lp)

        locationBallView = LocationBallView(context, viewPort)
        locationBallView.visibility = View.INVISIBLE
        mapLayersView.addView(locationBallView, lp)

        OsmMapDataHooks.periodicSave = { save() }
        OsmMapDataHooks.discardStaleData = { mapView.discardStaleData() }

        updateUndoRedoButtonState()
        updateUploadButtonState()
        mapView.mapData.addChangeCallback(this) {
            updateUndoRedoButtonState()
            updateUploadButtonState()
        }

        settings.enableBirdsEye.subscribe(this) { enable ->
            if (!enable) viewPort.rotateBirdsEye(-viewPort.mapTransform.birdsEyeRotation)
        }
        settings.enableRotation.subscribe(this) { enable ->
            if (!enable) viewPort.rotate(-viewPort.mapTransform.rotation(), viewPort.screenCenterPoint(), ViewPortRotationStyle.largeShift)
        }
        settings.buttonLayout.subscribe(this) { buttonLayoutState.value = it }
        settings.tileOverlaySelections.subscribe(this) { updateTileOverlayLayers(viewPort.screenCenterLatLon()) }

        LocationProvider.shared.onChangeLocation.subscribe(this) { location ->
            gpsLocationUpdated(location)
            locationBallView.updateGpsLocation(location)
        }
        LocationProvider.shared.onChangeHeading.subscribe(this) { h -> headingChanged(h.heading, h.accuracy) }

        viewState.onChange.subscribe(this) { viewStateDidChange() }
        AppState.shared.tileServerList.onChange.subscribe(this) { promptForBetterBackgroundImagery() }

        viewPort.mapTransform.onChange.subscribe(this) {
            updateCurrentRegionForLocationUsingCountryCoder()
            checkForChangedTileOverlayLayers()
            promptForBetterBackgroundImagery()
            updateMapMarkers()
            compassAngle.value = viewPort.mapTransform.rotation()
            updateRuler()
        }

        MessageDisplay.flashHandler = { title, message ->
            val text = if (title != null) "$title\n$message" else message
            flashMessage.value = text
            MainThread.asyncAfter(if (text.length > 60) 3.0 else 1.5) {
                if (flashMessage.value == text) flashMessage.value = null
            }
        }
        updateAerialAttributionButton()
    }

    /** Called once the layout has a size (viewDidAppear) */
    fun didAppear() {
        if (isInitialized) return
        isInitialized = true
        if (!viewPort.loadFromUserDefaults()) {
            viewPort.mapTransform.transform = app.kwi.util.OSMTransform.identity
            gpsState = GPS_STATE.LOCATION
        }
        viewStateDidChange()
        promptForBetterBackgroundImagery()
        updateRuler()
        mapView.editorLayer.updateMapLocation()
    }

    fun save() {
        if (!isInitialized) return
        viewPort.saveToUserDefaults()
        AppState.shared.save()
        mapView.mapData.archiveModifiedData()
    }

    // MARK: Button state updates

    fun updateUndoRedoButtonState() {
        undoEnabled.value = mapView.mapData.canUndo()
        redoEnabled.value = mapView.mapData.canRedo()
        undoRedoVisible.value = !mapView.isHidden && (undoEnabled.value || redoEnabled.value)
    }

    fun updateUploadButtonState() {
        uploadCount.intValue = mapView.mapData.modificationCount()
    }

    fun editToolbarChanged() {
        editToolbarActions.value = mapView.editControlActions
        editToolbarVisible.value = mapView.editToolbarVisible
    }

    private fun updateRuler() {
        // the ruler is 120 points wide at the bottom-left of the screen
        val b = viewPort.screenBounds
        val y = b.maxY - 65
        val left = OSMPoint(b.minX + 12, y)
        val right = OSMPoint(b.minX + 12 + 120, y)
        rulerMeters = viewPort.mapTransform.meters(left, right)
        rulerText.value = app.kwi.util.UnitFormatter.stringFor(rulerMeters, rulerUnits)
    }

    private var rulerMeters = 0.0
    private var rulerUnits = if (app.kwi.util.UnitFormatter.usesMetricSystem) app.kwi.util.UnitType.metric else app.kwi.util.UnitType.imperial

    fun toggleRulerUnits() {
        rulerUnits = if (rulerUnits == app.kwi.util.UnitType.metric) app.kwi.util.UnitType.imperial else app.kwi.util.UnitType.metric
        updateRuler()
    }

    // MARK: Gestures (MapGestureDelegate)

    var userOverrodeLocationPosition = false
        set(value) {
            field = value
            centerOnGPSVisible.value = value && gpsState != GPS_STATE.NONE
        }

    var plusButtonTimestamp = 0.0

    fun cancelPanInertia() = DisplayLink.shared.remove(DisplayLink.AnimationId.screenPanningInertia)

    override fun gestureTouchDown() = cancelPanInertia()

    override fun gesturePanBegan() {
        userOverrodeLocationPosition = true
        cancelPanInertia()
    }

    override fun gesturePan(delta: OSMPoint) {
        userOverrodeLocationPosition = true
        viewPort.adjustOrigin(delta)
    }

    override fun gesturePanEnded(velocity: OSMPoint) {
        if (hypot(velocity.x, velocity.y) < 100.0) return
        val startTime = DisplayLink.now()
        val duration = 0.5
        val link = DisplayLink.shared
        link.add(DisplayLink.AnimationId.screenPanningInertia) {
            val t = (DisplayLink.now() - startTime) / duration
            if (t >= 1.0) {
                link.remove(DisplayLink.AnimationId.screenPanningInertia)
            } else {
                val dt = link.duration
                viewPort.adjustOrigin(OSMPoint((1 - t) * velocity.x * dt, (1 - t) * velocity.y * dt))
            }
        }
    }

    override fun gesturePinch(scale: Double, center: OSMPoint) {
        if (mapView.isRotateObjectMode != null) return
        cancelPanInertia()
        viewPort.adjustZoom(scale, center)
    }

    override fun gestureRotate(angle: Double, center: OSMPoint) {
        if (!settings.enableRotation.value || mapView.isRotateObjectMode != null) return
        viewPort.rotate(angle, center, ViewPortRotationStyle.none)
        if (gpsState == GPS_STATE.HEADING) gpsState = GPS_STATE.LOCATION
    }

    override fun gestureRotateEnded() = updateMapMarkers()

    override fun gestureTap(point: OSMPoint) = mapView.handleTap(point)

    override fun gestureLongPress(point: OSMPoint) = mapView.handleLongPress(point)

    override fun gestureTapAndDragBegan() = mapView.handleTapAndDragBegan()

    override fun gestureTapAndDrag(deltaY: Double) = mapView.handleTapAndDragChanged(deltaY)

    override fun gestureBirdsEye(deltaY: Double) {
        viewPort.rotateBirdsEye(-deltaY / 40 / 180 * PI)
    }

    // MARK: + button

    fun plusButtonDown() {
        plusButtonTimestamp = DisplayLink.now()
    }

    fun plusButtonUp(inside: Boolean) {
        if (DisplayLink.now() - plusButtonTimestamp < 0.5 && inside) {
            mapView.addNode(viewPort.screenCenterPoint())
        }
        plusButtonTimestamp = 0.0
    }

    fun displayButtonLongPress() {
        val tileServerList = AppState.shared.tileServerList
        val actions = ArrayList<AlertAction>()
        for (service in tileServerList.recentlyUsed()) {
            actions.add(
                AlertAction(service.name) {
                    tileServerList.currentServer = service
                    setAerialTileServer(service)
                    if (viewState.state == MapViewState.EDITOR || viewState.state == MapViewState.BASEMAP) viewState.state = MapViewState.EDITORAERIAL
                },
            )
        }
        val prefix = "🌐 "
        val editorOnly = AlertAction(prefix + tr("Editor only")) { viewState.state = MapViewState.EDITOR }
        val aerialOnly = AlertAction(prefix + tr("Aerial only")) { viewState.state = MapViewState.AERIAL }
        val editorAerial = AlertAction(prefix + tr("Editor with Aerial")) { viewState.state = MapViewState.EDITORAERIAL }
        when (viewState.state) {
            MapViewState.EDITOR -> actions.addAll(listOf(editorAerial, aerialOnly))
            MapViewState.EDITORAERIAL -> actions.addAll(listOf(editorOnly, aerialOnly))
            MapViewState.AERIAL -> actions.addAll(listOf(editorAerial, editorOnly))
            MapViewState.BASEMAP -> actions.addAll(listOf(editorAerial, editorOnly, aerialOnly))
        }
        actions.add(AlertAction(tr("Cancel"), AlertAction.Style.cancel))
        MessageDisplay.presentActionSheet(tr("Recent Aerial Imagery"), null, actions)
    }

    // MARK: GPS and Location-based updates

    private var isFirstGpsUpdate = true

    var gpsState: GPS_STATE = GPS_STATE.NONE
        set(value) {
            val old = field
            if (value != GPS_STATE.NONE) {
                if (!LocationProvider.shared.start()) {
                    field = GPS_STATE.NONE
                    gpsStateValue.value = GPS_STATE.NONE
                    return
                }
            }
            field = value
            if (value == GPS_STATE.NONE) {
                centerOnGPSVisible.value = false
                LocationProvider.shared.stop()
                locationBallView.visibility = View.INVISIBLE
                gpsTrackingHook?.invoke(false)
                mapLayersView.keepScreenOn = false
            } else {
                if (old == GPS_STATE.NONE) isFirstGpsUpdate = true
                userOverrodeLocationPosition = false
                locationBallView.visibility = View.VISIBLE
                mapLayersView.keepScreenOn = true
                if (old == GPS_STATE.NONE) gpsTrackingHook?.invoke(true)
            }
            gpsStateValue.value = value
            if ((old == GPS_STATE.NONE) != (value == GPS_STATE.NONE)) updateBackgroundTracking()
        }

    /** Called with true while a GPX track should keep recording in the background (starts the foreground service) */
    var backgroundTrackingHook: ((Boolean) -> Unit)? = null
    private val backgroundTrackingObserver = Any()

    /** Port of LocationProvider.backgroundCollectionSettingChanged */
    fun updateBackgroundTracking() {
        val allow = AppState.shared.gpxTracks.recordTracksInBackground && settings.displayGpxTracks.value
        LocationProvider.shared.allowsBackgroundLocationUpdates = allow
        backgroundTrackingHook?.invoke(allow && gpsState != GPS_STATE.NONE)
    }

    /** Called when GPS turns on/off so GPX tracks can start/stop recording */
    var gpsTrackingHook: ((Boolean) -> Unit)? = null

    /** Called with every GPS location (GPX track recording) */
    var gpsLocationHook: ((Location) -> Unit)? = null

    fun headingChanged(heading: Double, accuracy: Double) {
        val screenAngle = viewPort.mapTransform.rotation()
        if (gpsState == GPS_STATE.HEADING) {
            viewPort.rotate(-(heading + screenAngle), viewPort.screenCenterPoint(), ViewPortRotationStyle.smallShift)
        }
        locationBallView.headingAccuracy = accuracy
        locationBallView.heading = heading
        locationBallView.showHeading = true
    }

    private fun gpsLocationUpdated(newLocation: Location) {
        gpsLocationHook?.invoke(newLocation)
        val latLon = LatLon(lon = newLocation.longitude, lat = newLocation.latitude)
        if (!userOverrodeLocationPosition) {
            if (isFirstGpsUpdate) {
                isFirstGpsUpdate = false
                viewPort.centerOn2(latLon, metersWide = 20.0, orientNorth = gpsState != GPS_STATE.HEADING)
            } else {
                viewPort.centerOn2(latLon, zoom = null, rotation = null)
            }
        }
        locationBallView.updateLocation(latLon)
    }

    fun moveToLocation(location: MapLocation) {
        val zoom = if (location.zoom > 0) location.zoom else 21.0
        centerOn(LatLon(lon = location.longitude, lat = location.latitude), zoom = zoom, rotation = location.direction * PI / 180.0)
        location.view?.let { viewState.state = it }
    }

    /** center without changing zoom or rotation */
    fun centerOn(latLon: LatLon, zoom: Double?, rotation: Double?) {
        userOverrodeLocationPosition = true
        if (gpsState == GPS_STATE.HEADING) gpsState = GPS_STATE.LOCATION
        viewPort.centerOn2(latLon, zoom, rotation)
    }

    /** Centers on a location specified by the user, where zoom and orientation is expected to change. */
    fun centerOn(latLon: LatLon, metersWide: Double?, orientNorth: Boolean) {
        userOverrodeLocationPosition = true
        if (gpsState == GPS_STATE.HEADING) gpsState = GPS_STATE.LOCATION
        viewPort.centerOn2(latLon, metersWide, orientNorth)
    }

    private fun updateCurrentRegionForLocationUsingCountryCoder() {
        val latLon = viewPort.screenCenterLatLon()
        if (latLon.greatCircleDistance(currentRegion.latLon) < 10 * 1000) return
        currentRegion = CountryCoder.shared.regionInfoFor(latLon)
    }

    private fun checkForChangedTileOverlayLayers() {
        val latLon = viewPort.screenCenterLatLon()
        val prev = LatLon.fromPlist(UserPrefs.shared.latestOverlayCheckLatLon.value)
        if (prev != null && latLon.greatCircleDistance(prev) < 10 * 1000) return
        updateTileOverlayLayers(latLon)
        UserPrefs.shared.latestOverlayCheckLatLon.value = latLon.plist
    }

    private fun promptForBetterBackgroundImagery() {
        if (aerialLayer.visibility != View.VISIBLE) return
        val latLon = viewPort.screenCenterLatLon()
        val prev = LatLon.fromPlist(UserPrefs.shared.latestAerialCheckLatLon.value)
        if (prev != null && latLon.greatCircleDistance(prev) < 10000) return
        val tileServerList = AppState.shared.tileServerList
        val current = tileServerList.currentServer
        if (!current.coversLocation(latLon)) {
            val best = tileServerList.bestService(latLon) ?: tileServerList.builtinServers()[0]
            tileServerList.currentServer = best
            setAerialTileServer(best)
        } else if (viewPort.mapTransform.zoom() < 15) {
            return
        } else if (!current.best && current.isGlobalImagery() && !tileServerList.userDefinedServices().contains(current)) {
            val best = tileServerList.bestService(latLon)
            if (best != null) {
                var message = tr("Better background imagery is available for your location. Would you like to change to it?")
                message += "\n\n" + best.name
                MessageDisplay.presentAlert(
                    tr("Better imagery available"), message,
                    listOf(
                        AlertAction(tr("Ignore"), AlertAction.Style.cancel),
                        AlertAction(tr("Change")) {
                            AppState.shared.tileServerList.currentServer = best
                            setAerialTileServer(best)
                        },
                    ),
                )
            }
        }
        UserPrefs.shared.latestAerialCheckLatLon.value = latLon.plist
    }

    // MARK: Button actions

    fun toggleLocationButton() {
        gpsState = when (gpsState) {
            GPS_STATE.NONE -> if (abs(viewPort.mapTransform.rotation()) < 0.0001) GPS_STATE.LOCATION else GPS_STATE.HEADING
            else -> GPS_STATE.NONE
        }
    }

    fun compassPressed() {
        when (gpsState) {
            GPS_STATE.NONE -> viewPort.rotateToHeading(0.0)
            GPS_STATE.HEADING -> {
                gpsState = GPS_STATE.LOCATION
                viewPort.rotateToHeading(0.0)
            }
            GPS_STATE.LOCATION -> {
                gpsState = GPS_STATE.HEADING
                LocationProvider.shared.currentHeading?.let { viewPort.rotateToHeading(it.heading) }
            }
        }
    }

    fun centerOnGPS() {
        val location = LocationProvider.shared.currentLocation ?: return
        userOverrodeLocationPosition = false
        viewPort.centerOn2(LatLon(lon = location.longitude, lat = location.latitude), zoom = null, rotation = null)
    }

    fun viewStateDidChange() {
        locatorLayer.visibility = if (!viewState.effectiveOverlays.contains(MapViewOverlays.LOCATOR) || locatorLayer.tileServer.apiKey == "") View.INVISIBLE else View.VISIBLE
        aerialAlignmentVisible.value = false
        dPadVisible.value = false
        when (viewState.effectiveState) {
            MapViewState.EDITOR -> {
                mapView.isHidden = false
                aerialLayer.visibility = View.INVISIBLE
                basemapView?.visibility = View.INVISIBLE
            }
            MapViewState.EDITORAERIAL -> {
                aerialLayer.tileServer = AppState.shared.tileServerList.currentServer
                mapView.isHidden = false
                aerialLayer.visibility = View.VISIBLE
                basemapView?.visibility = View.INVISIBLE
                aerialAlignmentVisible.value = true
            }
            MapViewState.AERIAL -> {
                aerialLayer.tileServer = AppState.shared.tileServerList.currentServer
                mapView.isHidden = true
                aerialLayer.visibility = View.VISIBLE
                basemapView?.visibility = View.INVISIBLE
            }
            MapViewState.BASEMAP -> {
                mapView.isHidden = true
                aerialLayer.visibility = View.INVISIBLE
                basemapView?.visibility = View.VISIBLE
            }
        }
        zoomInToEditVisible.value = (viewState.state == MapViewState.EDITOR || viewState.state == MapViewState.EDITORAERIAL) && viewState.zoomedOut
        noNameLayer()?.visibility = if (mapView.isHidden) View.VISIBLE else View.INVISIBLE
        updateUndoRedoButtonState()
        updateAerialAttributionButton()
        updateUploadButtonState()
        addNodeVisible.value = !mapView.isHidden
        updateMapMarkers()
        mapView.whiteText = viewState.effectiveState == MapViewState.EDITORAERIAL
        editToolbarChanged()
        viewStateHooks.forEach { it() }
    }

    /** Additional observers of view state (GPX layer, markers) */
    val viewStateHooks = ArrayList<() -> Unit>()

    fun openHelp() {
        navigator?.openUrl("https://wiki.openstreetmap.org/w/index.php?title=Go_Map!!&mobileaction=toggle_view_mobile")
    }

    fun requestAerialServiceAttribution() {
        val aerial = aerialLayer.tileServer
        if (aerial.attributionUrl.isNotEmpty()) navigator?.openUrl(aerial.attributionUrl)
    }

    // MARK: Aerial imagery alignment

    fun aerialAlignmentPressed() {
        dPadVisible.value = !dPadVisible.value
    }

    fun updateAerialAlignmentButton() {
        val offset = aerialLayer.imageryOffsetMeters
        aerialAlignmentText.value = if (offset == OSMPoint.zero) "(0,0)" else String.format("(%.1f,%.1f)", offset.x, offset.y)
    }

    fun dPadPress(shift: OSMPoint) {
        val scale = 0.5
        val r = viewPort.mapTransform.rotation()
        val dx = (shift.x * kotlin.math.cos(r) - shift.y * kotlin.math.sin(r)) * scale
        val dy = (shift.x * kotlin.math.sin(r) + shift.y * kotlin.math.cos(r)) * scale
        aerialLayer.imageryOffsetMeters = aerialLayer.imageryOffsetMeters + OSMPoint(dx, dy)
        updateAerialAlignmentButton()
    }

    fun dPadReset() {
        aerialLayer.imageryOffsetMeters = OSMPoint.zero
        updateAerialAlignmentButton()
    }

    // MARK: Other stuff

    fun setAerialTileServer(service: TileServer) {
        if (service != aerialLayer.tileServer) {
            aerialLayer.tileServer = service
            updateAerialAttributionButton()
            aerialLayer.imageryOffsetMeters = OSMPoint.zero
            updateAerialAlignmentButton()
        }
    }

    fun updateAerialAttributionButton() {
        val service = aerialLayer.tileServer
        val hidden = aerialLayer.visibility != View.VISIBLE || service.attributionString.isEmpty() && service.attributionIconString == null
        aerialAttribution.value = if (hidden) null else Pair(service.attributionIconString, service.attributionString)
    }

    // MARK: Tile overlays

    fun noNameLayer(): MercatorTileLayer? = overlayLayers.firstOrNull { it.tileServer === TileServer.noName }

    fun noNameLayerActive() = noNameLayer() != null

    fun updateTileOverlayLayers(latLon: LatLon) {
        val overlaysIdList = settings.tileOverlaySelections.value
        val it = overlayLayers.iterator()
        while (it.hasNext()) {
            val layer = it.next()
            val server = layer.tileServer
            if (displayDataOverlayLayers && overlaysIdList.contains(server.identifier) && server.coversLocation(latLon)) continue
            mapLayersView.removeView(layer)
            it.remove()
        }
        if (displayDataOverlayLayers) {
            for (ident in overlaysIdList) {
                if (overlayLayers.any { l -> l.tileServer.identifier == ident }) continue
                val tileServer = AppState.shared.tileServerList.serviceWithIdentifier(ident)
                if (tileServer == null) {
                    settings.tileOverlaySelections.value = overlaysIdList.filter { s -> s != ident }
                    continue
                }
                if (!tileServer.coversLocation(latLon)) continue
                val layer = MercatorTileLayer(context, viewPort, this)
                layer.tileServer = tileServer
                overlayLayers.add(layer)
                mapLayersView.addView(layer, mapLayersView.indexOfChild(mapView.editorLayer), lp)
            }
        }
        mapView.editorLayer.clearCachedProperties()
    }

    // MARK: Map markers

    lateinit var mapMarkersView: app.kwi.markers.MapMarkersView
        private set

    fun updateMapMarkers(delay: Double = 0.0, including0: Int = 0) {
        if (!::mapMarkersView.isInitialized) return
        val d = maxOf(delay, 0.5)
        var including = including0
        val S = app.kwi.markers.MapMarkerDatabase.Set
        if (including == 0) {
            if (viewState.overlayMask.contains(MapViewOverlays.NOTES)) including = including or S.notes or S.fixme
            if (viewState.overlayMask.contains(MapViewOverlays.QUESTS)) including = including or S.quest
            if (settings.displayGpxTracks.value) including = including or S.gpx
            if (displayDataOverlayLayers) including = including or S.geojson
        } else if (!viewState.overlayMask.contains(MapViewOverlays.QUESTS)) {
            including = including and S.quest.inv()
        }
        mapMarkersView.updateRegion(d, mapView.mapData, including)
    }

    fun updateMapMarkerButtonPositions() {
        if (::mapMarkersView.isInitialized) mapMarkersView.updateMapMarkerButtonPositions()
    }

    fun didSelectObject(obj: OsmBaseObject?) {
        if (::mapMarkersView.isInitialized) mapMarkersView.didSelectObject(obj)
    }

    /** Quest markers open the quest solver; installed by the quests module */
    var questSolverPresenter: ((app.kwi.markers.QuestMarker, OsmBaseObject) -> Unit)? = null

    private fun mapMarkerPressed(marker: app.kwi.markers.MapMarker) {
        val o = marker.obj
        if (o != null && !mapView.isHidden) {
            val pt = o.latLonOnObject(marker.latLon)
            val point = viewPort.mapTransform.screenPoint(forLatLon = pt, birdsEye = true)
            mapView.selectObject(o, point)
        }
        when (marker) {
            is app.kwi.markers.OsmNoteMarker -> app.kwi.ui.notes.presentNote(this, marker)
            is app.kwi.markers.FixmeMarker -> {
                if (mapView.isHidden) {
                    o?.let { MessageDisplay.presentAlert(it.friendlyDescription(), app.kwi.markers.FixmeMarker.fixmeTag(it) ?: "", listOf(AlertAction("OK"))) }
                } else {
                    presentTagEditor()
                }
            }
            is app.kwi.markers.QuestMarker -> {
                if (mapView.isHidden || o == null) {
                    MessageDisplay.presentAlert(o?.friendlyDescription() ?: "", marker.quest.title, listOf(AlertAction("OK")))
                } else {
                    questSolverPresenter?.invoke(marker, o) ?: presentTagEditor()
                }
            }
            is app.kwi.markers.GeoJsonMarker -> MessageDisplay.presentAlert("GeoJSON", marker.description, listOf(AlertAction("OK")))
            is app.kwi.markers.WayPointMarker -> MessageDisplay.presentAlert("Waypoint", marker.description, listOf(AlertAction("OK")))
        }
    }

    lateinit var gpxLayer: app.kwi.map.DrawingLayer
        private set
    lateinit var dataOverlayLayer: app.kwi.map.DrawingLayer
        private set

    private fun setupDataOverlays() {
        dataOverlayLayer = app.kwi.map.DrawingLayer(context, viewPort)
        dataOverlayLayer.geojsonData = {
            app.kwi.overlays.DataOverlays.visibleCollections().flatMap { fc ->
                fc.features.mapNotNull { f -> f.geometry?.let { app.kwi.map.OverlayData(it, android.graphics.Color.CYAN, f.properties) } }
            }
        }
        dataOverlayLayer.visibility = if (displayDataOverlayLayers) View.VISIBLE else View.INVISIBLE
        // below the editor layer
        mapLayersView.addView(dataOverlayLayer, mapLayersView.indexOfChild(mapView.editorLayer), lp)
        app.kwi.markers.MapMarkerSources.geojsonPoints = {
            if (!displayDataOverlayLayers) {
                emptyList()
            } else {
                app.kwi.overlays.DataOverlays.visibleCollections().flatMap { fc ->
                    fc.features.mapNotNull { f ->
                        val p = f.geometry?.geometryPoints as? app.kwi.util.GeoJSONGeometryPoints.Point ?: return@mapNotNull null
                        if (f.properties == null) return@mapNotNull null
                        Pair(p.point, app.kwi.overlays.DataOverlays.prettyProperties(f.properties))
                    }
                }
            }
        }
    }

    private fun setupGpx() {
        val tracks = AppState.shared.gpxTracks
        gpxLayer = app.kwi.map.DrawingLayer(context, viewPort)
        gpxLayer.geojsonData = {
            tracks.allTracks().mapNotNull { t ->
                val geom = t.geoJSON.geometry ?: return@mapNotNull null
                val color = if (t === tracks.selectedTrack) android.graphics.Color.RED else android.graphics.Color.rgb(255, 99, 249)
                app.kwi.map.OverlayData(geom, color)
            }
        }
        gpxLayer.visibility = if (settings.displayGpxTracks.value) View.VISIBLE else View.INVISIBLE
        mapLayersView.addView(gpxLayer, mapLayersView.indexOfChild(mapView.editorLayer) + 1, lp)
        tracks.onChangeTracks.subscribe(this) {
            gpxLayer.setNeedsLayout()
            updateMapMarkers(including0 = app.kwi.markers.MapMarkerDatabase.Set.gpx)
        }
        tracks.onChangeCurrent.subscribe(this) { gpxLayer.setNeedsLayout() }
        settings.displayGpxTracks.subscribe(this) { show ->
            gpxLayer.visibility = if (show) View.VISIBLE else View.INVISIBLE
            updateMapMarkers()
        }
        app.kwi.markers.MapMarkerSources.gpxWaypoints = {
            tracks.allTracks().flatMap { t -> t.wayPoints.map { Triple(it.latLon, it.name, it.desc) } }
        }
        gpsTrackingHook = { on ->
            if (on) tracks.startNewTrack(false) else tracks.endActiveTrack(false)
        }
        gpsLocationHook = { loc -> if (tracks.activeTrack != null) tracks.addPoint(loc) }
        tracks.onChangeBackgroundSetting.subscribe(backgroundTrackingObserver) { updateBackgroundTracking() }
        settings.displayGpxTracks.subscribe(backgroundTrackingObserver) { updateBackgroundTracking() }
        updateBackgroundTracking()
    }

    private fun setupMapMarkers() {
        mapMarkersView = app.kwi.markers.MapMarkersView(context, viewPort)
        mapMarkersView.database.progress = this
        mapMarkersView.database.questsEnabled = { viewState.overlayMask.contains(MapViewOverlays.QUESTS) }
        mapMarkersView.database.notesEnabled = { viewState.overlayMask.contains(MapViewOverlays.NOTES) }
        mapMarkersView.onMarkerPress = { mapMarkerPressed(it) }
        app.kwi.markers.MapMarkerSources.questsForObject = { app.kwi.quests.QuestList.shared.questsForObject(it) }
        mapLayersView.addView(mapMarkersView, mapLayersView.indexOfChild(mapView.editorLayer) + 1, lp)
    }

    // MARK: Presentation

    fun presentTagEditor() = navigator?.presentTagEditor() ?: Unit
    fun presentTurnRestrictions(node: app.kwi.osm.OsmNode?) {
        node?.let { app.kwi.ui.turnrestrictions.presentTurnRestrictions(this, it) }
    }
    fun presentNewNote(latLon: LatLon) = app.kwi.ui.notes.presentNote(this, app.kwi.markers.OsmNoteMarker(latLon))

    fun magnifyingGlassSource(point: OSMPoint) {
        magnifyingGlassPoint.value = point
        magnifyingGlassVisible.value = aerialLayer.visibility == View.VISIBLE
    }

    // MARK: MapViewProgress

    private val progressActive = AtomicInteger(0)

    override fun progressIncrement(amount: Int) {
        if (progressActive.addAndGet(amount) > 0) MainThread.run { progressActiveState.value = true }
    }

    override fun progressDecrement() {
        if (progressActive.decrementAndGet() <= 0) {
            progressActive.set(0)
            MainThread.run { progressActiveState.value = false }
        }
    }

    companion object {
        val BasemapServerList: List<TileServer> = listOf(TileServer.mapnik, TileServer.humanitarian, TileServer.americana)
            .sortedWith { a, b -> if (a.best == b.best) a.name.compareTo(b.name, ignoreCase = true) else if (a.best) -1 else 1 }
    }
}
