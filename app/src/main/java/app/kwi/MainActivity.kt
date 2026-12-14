package app.kwi

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.kwi.location.LocationProvider
import app.kwi.map.LocationParser
import app.kwi.osm.OsmServer
import app.kwi.ui.MainScreenActions
import app.kwi.ui.MainScreenOverlay
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.ui.Navigator
import app.kwi.util.LatLon
import app.kwi.util.tr
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity(), Navigator {
    lateinit var mainView: MainViewController
        private set

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result.values.any { it }) {
            mainView.gpsState = app.kwi.ui.GPS_STATE.LOCATION
        } else {
            MessageDisplay.showAlert(
                tr("Location Services Disabled"),
                tr("To use location services you must enable location permission for Kwi in the system settings."),
            )
        }
    }

    private var cameraCallback: ((Boolean) -> Unit)? = null
    private val cameraPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val cb = cameraCallback
        cameraCallback = null
        cb?.invoke(granted)
    }

    private var mediaLocationCallback: (() -> Unit)? = null
    private val mediaLocationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val cb = mediaLocationCallback
        mediaLocationCallback = null
        if (granted) cb?.invoke()
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private var documentCallback: ((List<Uri>) -> Unit)? = null
    private val openDocuments = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val cb = documentCallback
        documentCallback = null
        if (uris.isNotEmpty()) cb?.invoke(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        current = this
        MessageDisplay.activity = this

        LocationProvider.shared.attach(applicationContext)
        LocationProvider.shared.hasPermission = {
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
        LocationProvider.shared.requestPermission = { requestLocationPermission() }

        mainView = MainViewController(this)
        mainView.navigator = this
        mainView.backgroundTrackingHook = { on ->
            if (on) {
                if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    // the recording notification is optional: the service runs either way
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                app.kwi.location.GpxRecordingService.start(this)
            } else {
                app.kwi.location.GpxRecordingService.stop(this)
            }
        }
        app.kwi.ui.poi.ValueFieldHooks.openUrl = { openUrl(it) }
        app.kwi.ui.measure.CameraPermission.request = { cb ->
            cameraCallback = cb
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
        app.kwi.ui.poi.ValueFieldHooks.openingHoursRecognizer = { set -> app.kwi.ui.measure.presentOpeningHoursRecognizer(this, set) }
        app.kwi.ui.poi.ValueFieldHooks.panoramaxPicker = { photoID, tags, set -> app.kwi.ui.panoramax.presentPanoramax(photoID, tags, set) }
        app.kwi.ui.poi.ValueFieldHooks.heightPicker = { set -> app.kwi.ui.measure.presentHeight(mainView, set) }
        app.kwi.ui.poi.ValueFieldHooks.directionPicker = { key, value, set -> app.kwi.ui.measure.presentDirection(key, value, set) }
        app.kwi.ui.poi.ValueFieldHooks.hasRearCamera = { packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
        mainView.setup()
        app.kwi.ui.gpx.DocumentPicker.open = { types, cb ->
            documentCallback = cb
            openDocuments.launch(types)
        }
        app.kwi.ui.display.DisplayHooks.gpxPage = { nav, mv -> app.kwi.ui.gpx.GpxPage(nav, mv) }
        app.kwi.ui.display.DisplayHooks.dataOverlaysPage = { nav, mv -> app.kwi.ui.overlays.DataOverlaysPage(nav, mv) }
        app.kwi.ui.display.DisplayHooks.questsPage = { nav, mv -> app.kwi.ui.quests.QuestChooserPage(nav, mv) }
        mainView.questSolverPresenter = { marker, obj -> app.kwi.ui.quests.presentQuestSolver(mainView, marker, obj) }
        openUrlHooks.add { uri -> openGpxFile(uri) }
        openUrlHooks.add { uri -> openGeoJsonFile(uri) }
        mainView.mapLayersView.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            if (v.width > 0 && v.height > 0) mainView.didAppear()
        }

        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                androidx.compose.runtime.CompositionLocalProvider(app.kwi.ui.LocalKwiColors provides app.kwi.ui.kwiColorsForSystem()) {
                    Box(Modifier.fillMaxSize()) {
                        AndroidView(factory = { mainView.mapLayersView }, modifier = Modifier.fillMaxSize())
                        MainScreenOverlay(mainView, screenActions)
                        app.kwi.ui.ModalHost()
                    }
                }
            }
        }
        handleIntent(intent)
    }

    /** Actions for buttons that open other screens; filled in as those screens are ported */
    var screenActions = MainScreenActions(
        settings = { app.kwi.ui.settings.presentSettings(mainView) },
        upload = { app.kwi.ui.upload.presentUpload(mainView) },
        display = { app.kwi.ui.display.presentDisplaySettings(mainView) },
        search = { app.kwi.ui.search.presentSearch(mainView) },
    )

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val share = ShareHandler(
            this,
            moveTo = { loc ->
                mainView.mapView.removePin()
                mainView.mapLayersView.post { mainView.moveToLocation(loc) }
            },
            openGpx = { data -> openGpxData(data, "") },
            requestMediaLocation = { retry ->
                mediaLocationCallback = retry
                mediaLocationPermission.launch(Manifest.permission.ACCESS_MEDIA_LOCATION)
            },
        )
        if (share.handle(intent)) return
        val uri = intent.data ?: return
        val str = uri.toString()
        if (uri.scheme == "kwi" && uri.host == "oauth") {
            OsmServer.current.oAuth2?.redirectHandler(str)
            return
        }
        // kwi://?gpxurl=<url>: download and open a GPX track (gomaposm://?gpxurl= in GoMap)
        if (uri.scheme == "kwi") {
            val gpxUrl = try { uri.getQueryParameter("gpxurl") } catch (_: Exception) { null }
            if (gpxUrl != null && (gpxUrl.startsWith("https://") || gpxUrl.startsWith("http://"))) {
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                    val data = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        try { java.net.URL(gpxUrl).readBytes() } catch (_: Exception) { null }
                    }
                    if (data == null || !openGpxData(data, "")) {
                        MessageDisplay.showAlert(tr("The URL content isn't recognized."), null)
                    }
                }
                return
            }
        }
        openUrlHooks.firstOrNull { it(uri) }?.let { return }
        LocationParser.mapLocationFromUrl(str)?.let { loc ->
            mainView.mapView.removePin()
            mainView.moveToLocation(loc)
        }
    }

    /** Import a GeoJSON file opened from another app */
    private fun openGeoJsonFile(uri: Uri): Boolean {
        if (uri.scheme != "content" && uri.scheme != "file") return false
        val before = app.kwi.overlays.UserFileList.geoJsonList.count
        app.kwi.ui.overlays.importGeoJson(listOf(uri))
        if (app.kwi.overlays.UserFileList.geoJsonList.count == before) return false
        mainView.displayDataOverlayLayers = true
        mainView.viewState.overlayMask = mainView.viewState.overlayMask or app.kwi.map.MapViewOverlays.DATAOVERLAY
        return true
    }

    /** Import a GPX file opened from another app */
    private fun openGpxFile(uri: Uri): Boolean {
        if (uri.scheme != "content" && uri.scheme != "file") return false
        val data = try {
            contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return false
        } catch (_: Exception) {
            return false
        }
        return openGpxData(data, uri.lastPathSegment?.substringAfterLast('/') ?: "")
    }

    private fun openGpxData(data: ByteArray, name: String): Boolean {
        val track = try {
            app.kwi.gpx.GpxTrack.fromXmlData(data)
        } catch (_: Exception) {
            return false
        }
        if (name.isNotEmpty()) track.name = name
        val added = app.kwi.ui.AppState.shared.gpxTracks.addGPX(track)
        mainView.settings.displayGpxTracks.value = true
        added.center()?.let { center ->
            mainView.mapLayersView.post { mainView.centerOn(center, metersWide = null, orientNorth = true) }
        }
        return true
    }

    /** Handlers for incoming files (GPX, GeoJSON) installed by other modules. Return true if handled. */
    val openUrlHooks = ArrayList<(Uri) -> Boolean>()

    override fun onStart() {
        super.onStart()
        LocationProvider.shared.enterForeground()
        mainView.onStart()
    }

    override fun onPause() {
        super.onPause()
        mainView.save()
    }

    override fun onStop() {
        super.onStop()
        LocationProvider.shared.enterBackground()
        mainView.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) {
            // Turn off GPS so we gracefully end the GPX track (applicationWillTerminate)
            mainView.gpsState = app.kwi.ui.GPS_STATE.NONE
        }
        if (current === this) current = null
        if (MessageDisplay.activity === this) MessageDisplay.activity = null
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) mainView.mapView.didReceiveMemoryWarning()
    }

    // MARK: Navigator


    override fun presentTagEditor() {
        app.kwi.ui.poi.presentPOIEditor(mainView)
    }


    private fun notAvailable() = MessageDisplay.flashMessage(null, tr("Not available"))

    override fun openUrl(url: String) {
        try {
            CustomTabsIntent.Builder().build().launchUrl(this, Uri.parse(url))
        } catch (_: Exception) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    override fun requestLocationPermission() {
        locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    companion object {
        var current: MainActivity? = null
            private set
    }
}
