// Port of Settings/*.swift and Settings.storyboard

package app.kwi.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.KwiApplication
import app.kwi.osm.OSM_SERVER
import app.kwi.osm.OsmServer
import app.kwi.presets.PresetLanguages
import app.kwi.presets.PresetTranslations
import app.kwi.tiles.MercatorTileLayer
import app.kwi.tiles.TileToQuadKey
import app.kwi.ui.AlertAction
import app.kwi.ui.BarButton
import app.kwi.ui.Cell
import app.kwi.ui.Kwi
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.ui.Modals
import app.kwi.ui.NavBar
import app.kwi.ui.NavStack
import app.kwi.ui.SectionFooter
import app.kwi.ui.SectionHeader
import app.kwi.ui.SwitchCell
import app.kwi.ui.TextCell
import app.kwi.ui.poi.PlainTextField
import app.kwi.ui.poi.ValueFieldHooks
import app.kwi.util.UserPrefs
import app.kwi.util.tr
import app.kwi.util.trf
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ceil
import kotlin.math.PI

private fun openUrl(url: String) = ValueFieldHooks.openUrl(url)

fun presentSettings(mainView: MainViewController) {
    Modals.presentNav { nav, dismiss -> SettingsPage(mainView, nav, dismiss) }
}

/** The OSM user name, cached in preferences */
object OsmUser {
    var name: String?
        get() = UserPrefs.shared.userName.value
        set(v) {
            UserPrefs.shared.userName.value = v
        }

    suspend fun fetchDetails(): Map<String, Any?>? = try {
        OSM_SERVER.oAuth2?.getUserDetails()
    } catch (_: Exception) {
        null
    }
}

@Composable
fun SettingsPage(mainView: MainViewController, nav: NavStack, dismiss: () -> Unit) {
    var userName by remember { mutableStateOf(OsmUser.name ?: "") }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(version) {
        if (OsmUser.name == null && OSM_SERVER.oAuth2?.isAuthorized() == true) {
            val dict = OsmUser.fetchDetails()
            val name = dict?.get("display_name") as? String
            if (name != null) OsmUser.name = name
            userName = name ?: tr("<unknown>")
        } else {
            userName = OsmUser.name ?: ""
        }
    }
    @Suppress("UNUSED_EXPRESSION")
    version
    val language = PresetLanguages.localLanguageNameForCode(PresetLanguages.preferredPresetLanguageCode()) ?: ""
    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Settings"), right = listOf(BarButton(tr("Done"), bold = true) { dismiss() }))
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("Credentials")) }
            item {
                TextCell(tr("OpenStreetMap Login"), detail = userName, disclosure = true) {
                    if (OSM_SERVER.oAuth2?.isAuthorized() == true) {
                        nav.push { n -> AccountInfoPage(n) { version++ } }
                    } else {
                        nav.push { n -> LoginPage(n) { version++ } }
                    }
                }
            }
            item { SectionHeader(tr("Presets Language")) }
            item { TextCell(tr("Presets Language"), detail = language, disclosure = true) { nav.push { n -> LanguagePage(mainView, n) } } }
            item { SectionHeader(tr("Miscellaneous")) }
            item { TextCell(tr("Contact Us"), disclosure = true) { nav.push { n -> ContactUsPage(n) } } }
            item { TextCell(tr("Nearby Mappers"), disclosure = true) { nav.push { n -> NearbyMappersPage(mainView, n) } } }
            item { TextCell(tr("Prepare for Offline"), disclosure = true) { nav.push { n -> OfflinePage(mainView, n) } } }
            item { SectionHeader(tr("Advanced")) }
            item { TextCell(tr("Advanced Settings"), disclosure = true) { nav.push { n -> AdvancedSettingsPage(mainView, n) } } }
        }
    }
}

/** Start the OAuth login flow; onSuccess is called once the user has logged in */
fun loginWithOAuth(onSuccess: () -> Unit) {
    val oAuth = OSM_SERVER.oAuth2
    if (oAuth == null) {
        MessageDisplay.showAlert(tr("Bad login"), "OAuth client ID not configured for ${OSM_SERVER.fullName}")
        return
    }
    oAuth.requestAccessFromUser(openUrl = { openUrl(it) }) { result ->
        result.fold(
            onSuccess = {
                OsmUser.name = null
                MessageDisplay.presentAlert(tr("Login successful"), null, listOf(AlertAction(tr("OK"), AlertAction.Style.cancel) { onSuccess() }))
            },
            onFailure = { e ->
                MessageDisplay.presentAlert(tr("Bad login"), e.message, listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)))
            },
        )
    }
}

@Composable
fun LoginPage(nav: NavStack, onLogin: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Login"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("OpenStreetMap account")) }
            item {
                TextCell(tr("Sign In"), titleColor = Kwi.colors.link) {
                    loginWithOAuth {
                        onLogin()
                        nav.popToRoot()
                    }
                }
            }
            item {
                SectionFooter(tr("In order to upload changes to the map you need a user name and password registered at openstreetmap.org. "))
            }
            item { SectionHeader(tr("I don't have an account")) }
            item { TextCell(tr("Register new account"), titleColor = Kwi.colors.link) { openUrl(OSM_SERVER.serverURL + "user/new") } }
        }
    }
}

@Composable
fun AccountInfoPage(nav: NavStack, onChange: () -> Unit) {
    var name by remember { mutableStateOf(OsmUser.name ?: "-") }
    var changesets by remember { mutableStateOf("-") }
    var busy by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(refresh) {
        busy = true
        val dict = OsmUser.fetchDetails()
        busy = false
        if (dict != null) {
            (dict["display_name"] as? String)?.let {
                OsmUser.name = it
                name = it
            }
            ((dict["changesets"] as? Map<*, *>)?.get("count") as? Number)?.let { changesets = "${it.toLong()}" }
        } else {
            MessageDisplay.presentAlert(tr("Bad login"), tr("Not found"), listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)))
        }
    }
    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Account Info"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("OpenStreetMap account")) }
            item {
                TextCell(tr("Name"), detail = name, disclosure = name != "-") {
                    if (name != "-") openUrl(OSM_SERVER.serverURL + "user/" + java.net.URLEncoder.encode(name, "UTF-8").replace("+", "%20"))
                }
            }
            item { TextCell(tr("Changesets"), detail = changesets) }
            item { SectionHeader(null) }
            item {
                Cell(onClick = if (busy) null else ({ refresh++ })) {
                    Text(tr("Refresh Account"), color = Kwi.colors.link, fontSize = 17.sp, modifier = Modifier.weight(1f).padding(start = 20.dp))
                    if (busy) CircularProgressIndicator(Modifier.padding(end = 16.dp).size(20.dp), strokeWidth = 2.dp)
                }
            }
            item {
                TextCell(tr("Sign Out"), titleColor = Kwi.colors.red) {
                    OSM_SERVER.oAuth2?.removeAuthorization()
                    OsmUser.name = null
                    onChange()
                    nav.popToRoot()
                }
            }
        }
    }
}

@Composable
fun LanguagePage(mainView: MainViewController, nav: NavStack) {
    var version by remember { mutableIntStateOf(0) }
    @Suppress("UNUSED_EXPRESSION")
    version
    fun select(code: String?) {
        PresetLanguages.setPreferredLanguageCode(code)
        try {
            PresetTranslations.shared.setLanguage(PresetLanguages.preferredPresetLanguageCode())
        } catch (_: Exception) {
        }
        mainView.mapView.refreshPushpinText()
        version++
    }
    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Presets Language"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionFooter(tr("Select the language used for Presets. Other app content will use your default language.")) }
            item { SectionHeader(null) }
            item { TextCell(tr("Automatic"), checked = PresetLanguages.preferredLanguageIsDefault()) { select(null) } }
            items(PresetLanguages.languageCodeList) { code ->
                val pct = PresetLanguages.coverage[code] ?: 0.0
                val detail = (PresetLanguages.localLanguageNameForCode(code) ?: code) + " (" + String.format(Locale.US, "%.0f", pct) + "%)"
                TextCell(
                    PresetLanguages.languageNameForCode(code) ?: code,
                    subtitle = detail,
                    checked = !PresetLanguages.preferredLanguageIsDefault() && code == PresetLanguages.preferredPresetLanguageCode(),
                ) { select(code) }
            }
        }
    }
}

const val KWI_SOURCE_URL = "https://github.com/Doggydoggywhatnow/Kwi"

@Composable
fun ContactUsPage(nav: NavStack) {
    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Contact Us"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("About Us")) }
            item { TextCell(tr("Credits"), disclosure = true) { nav.push { n -> CreditsPage(n) } } }
            item { SectionHeader(tr("Bug Reports & Suggestions")) }
            item { TextCell(tr("GitHub - Issues & Source Code"), disclosure = true) { openUrl("$KWI_SOURCE_URL/issues") } }
            item { SectionFooter("${KwiApplication.appName} ${KwiApplication.appVersion} (${app.kwi.BuildConfig.VERSION_CODE})") }
        }
    }
}

@Composable
fun CreditsPage(nav: NavStack) {
    val year = Calendar.getInstance().get(Calendar.YEAR)
    val text = """
        Kwi is an Android port of Go Map!!
        Go Map!! is Copyright © 2012-$year Bryce Cogswell, and is distributed under the ISC license.
        Source code: $KWI_SOURCE_URL

        OpenStreetMap data is licensed under the Open Data Commons Open Database License (ODbL):
        https://www.openstreetmap.org/copyright

        Bing aerial imagery copyright Microsoft and its suppliers:
        https://www.microsoft.com/maps/product/terms.html, https://www.microsoft.com/maps/assets/docs/terms.aspx

        Mapbox aerial imagery copyright Mapbox and its suppliers: https://www.mapbox.com/tos

        SVG rendering by AndroidSVG:
        https://bigbadaboom.github.io/androidsvg/

        Map icons by SJJB:
        http://www.sjjb.co.uk/mapicons

        Other icons by Glyphish:
        http://glyphish.com
    """.trimIndent()
    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Credits"), onBack = { nav.pop() })
        Text(
            text,
            color = Kwi.colors.label,
            fontSize = 15.sp,
            modifier = Modifier
                .padding(16.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Kwi.colors.cellBackground)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
        )
    }
}

@Composable
fun NearbyMappersPage(mainView: MainViewController, nav: NavStack) {
    val mappers = remember {
        val rect = mainView.viewPort.boundingLatLonForScreen()
        mainView.mapView.mapData.userStatistics(rect).sortedByDescending { it.lastEdit }
    }
    LaunchedEffect(Unit) {
        if (mappers.isEmpty()) {
            MessageDisplay.presentAlert(
                tr("No Data"),
                tr("Ensure the editor view is visible and displays objects in the local area"),
                listOf(AlertAction(tr("OK")) { nav.pop() }),
            )
        }
    }
    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Nearby Mappers"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(null) }
            items(mappers) { stats ->
                val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(stats.lastEdit)
                TextCell(stats.user, subtitle = trf("%ld edits, last active %@", stats.editCount, date)) {
                    openUrl(OSM_SERVER.serverURL + "user/" + java.net.URLEncoder.encode(stats.user, "UTF-8").replace("+", "%20"))
                }
            }
        }
    }
}

/** Tiles for zoom levels current..current+2 covering the map rect, not already cached */
fun allTilesIntersecting(layer: MercatorTileLayer, rect: app.kwi.util.OSMRect): List<String> {
    val currentSet = layer.currentTiles().toHashSet()
    val minZoom = minOf(layer.zoomLevel(), layer.maxZoom())
    val maxZoom = minOf(layer.zoomLevel() + 2, layer.maxZoom())
    val needed = ArrayList<String>()
    for (zoomLevel in minZoom..maxZoom) {
        val zoom = (1 shl zoomLevel).toDouble() / 256.0
        val north = floor(rect.origin.y * zoom).toInt()
        val west = floor(rect.origin.x * zoom).toInt()
        val south = ceil((rect.origin.y + rect.size.height) * zoom).toInt()
        val east = ceil((rect.origin.x + rect.size.width) * zoom).toInt()
        if (west < 0 || west >= east || north < 0 || north >= south) continue
        for (x in west until east) for (y in north until south) {
            val key = TileToQuadKey(x, y, zoomLevel)
            if (!currentSet.contains(key)) needed.add(key)
        }
    }
    return needed
}

private class OfflineCellState(val layer: MercatorTileLayer?) {
    val tiles = mutableStateListOf<String>()
    var ready by mutableStateOf(false)
    var running by mutableStateOf(false)
}

@Composable
fun OfflinePage(mainView: MainViewController, nav: NavStack) {
    val scope = rememberCoroutineScope()
    val cells = remember { listOf(OfflineCellState(mainView.aerialLayer), OfflineCellState(mainView.basemapLayer)) }
    val rect = remember { mainView.viewPort.boundingMapRectForScreen() }
    LaunchedEffect(Unit) {
        for (c in cells) {
            val layer = c.layer ?: continue
            val list = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { allTilesIntersecting(layer, rect) }
            c.tiles.addAll(list)
            c.ready = true
        }
    }
    DisposableEffect(Unit) { onDispose { cells.forEach { it.running = false } } }

    fun downloadNext(c: OfflineCellState) {
        if (!c.running) return
        val key = c.tiles.removeLastOrNull()
        if (key == null) {
            c.running = false
            return
        }
        c.layer?.downloadTile(key) { scope.launch { downloadNext(c) } }
    }

    val zoom = mainView.viewPort.mapTransform.zoom()
    val minZ = floor(zoom).toInt()
    val maxZ = minZ + 2
    val lat = mainView.viewPort.screenCenterLatLon().lat
    val metersPerPixel = 156543.03392 * cos(lat * PI / 180) / (1 shl maxZ)
    val resolution = if (metersPerPixel >= 1.0) String.format(Locale.US, "%.1f m/pixel", metersPerPixel) else String.format(Locale.US, "%.0f cm/pixel", metersPerPixel * 100)
    val anyRunning = cells.any { it.running }

    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Prepare for Offline"), onBack = if (anyRunning) null else ({ nav.pop() }))
        LazyColumn(Modifier.weight(1f)) {
            item {
                SectionFooter(
                    trf(
                        "Current zoom: %@. Download zoom %@–%@ (%@ at zoom %@).",
                        String.format(Locale.US, "%.1f", zoom), "$minZ", "$maxZ", resolution, "$maxZ",
                    ),
                )
            }
            item { SectionHeader(tr("Download zoomed tiles")) }
            for ((i, c) in cells.withIndex()) {
                item {
                    Cell {
                        Column(Modifier.weight(1f).padding(start = 20.dp, top = 8.dp, bottom = 8.dp)) {
                            Text(if (i == 0) tr("Aerial Tiles") else tr("Basemap Tiles"), color = Kwi.colors.label, fontSize = 17.sp)
                            Text(
                                if (c.ready) trf("%lu tiles needed", c.tiles.size) else "",
                                color = Kwi.colors.secondaryLabel,
                                fontSize = 13.sp,
                            )
                        }
                        if (c.running || !c.ready) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text(
                            if (c.running) tr("Stop") else tr("Start"),
                            color = if (c.ready && c.tiles.isNotEmpty()) Kwi.colors.link else Kwi.colors.tertiaryLabel,
                            fontSize = 17.sp,
                            modifier = Modifier
                                .clickable(enabled = c.ready && c.tiles.isNotEmpty()) {
                                    c.running = !c.running
                                    if (c.running) downloadNext(c)
                                }
                                .padding(16.dp),
                        )
                    }
                }
            }
        }
    }
    androidx.activity.compose.BackHandler(enabled = anyRunning) {}
}

@Composable
fun AdvancedSettingsPage(mainView: MainViewController, nav: NavStack) {
    var hostname by remember { mutableStateOf(OSM_SERVER.apiURL) }
    var maxFps by remember { mutableStateOf(UserPrefs.shared.maximizeFrameRate.value ?: false) }
    DisposableEffect(Unit) {
        onDispose {
            OsmServer.current = OsmServer.serverForUrl(hostname) ?: OsmServer.serverList.first()
            mainView.mapView.unselectAll()
            mainView.mapView.editorLayer.setNeedsLayout()
        }
    }
    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Advanced Settings"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("OpenStreetMap Server")) }
            item {
                Cell {
                    PlainTextField(hostname, { hostname = it }, "https://api.openstreetmap.org/", Modifier.weight(1f).padding(start = 20.dp))
                    Text(
                        "🔽",
                        fontSize = 18.sp,
                        modifier = Modifier
                            .clickable {
                                MessageDisplay.presentActionSheet(
                                    null, null,
                                    OsmServer.serverList.map { s ->
                                        AlertAction(s.fullName) { hostname = OsmServer.serverNameCanonicalized(s.apiURL) }
                                    } + AlertAction(tr("Cancel"), AlertAction.Style.cancel),
                                )
                            }
                            .padding(12.dp),
                    )
                }
            }
            item { SectionFooter(tr("Select a server if you would like to edit data located on an alternate OSM server.")) }
            item { SectionHeader(tr("Developer settings")) }
            item {
                SwitchCell(tr("Maximize FPS"), maxFps, subtitle = tr("Enables > 60 FPS")) {
                    maxFps = it
                    UserPrefs.shared.maximizeFrameRate.value = it
                }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}
