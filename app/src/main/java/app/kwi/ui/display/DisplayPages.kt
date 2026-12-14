// Port of DisplaySettings/DisplayViewController.swift, AerialTileServerListViewController.swift,
// BasemapTileServerListViewController.swift, TileServerEditViewController.swift,
// FilterObjectsViewController.swift and ClearCacheViewController.swift

package app.kwi.ui.display

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.editor.EditorFilters
import app.kwi.editor.EditorMapLayer
import app.kwi.map.MapViewOverlays
import app.kwi.map.MapViewState
import app.kwi.map.contains
import app.kwi.osm.OSM_SERVER
import app.kwi.tiles.TileServer
import app.kwi.ui.AlertAction
import app.kwi.ui.AppState
import app.kwi.ui.BarButton
import app.kwi.ui.Cell
import app.kwi.ui.Disclosure
import app.kwi.ui.Kwi
import app.kwi.ui.MainViewButtonLayout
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
import app.kwi.ui.poi.SwipeToClear
import app.kwi.util.WikiPage
import app.kwi.util.tr
import app.kwi.util.trf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat

/** Pages owned by other modules (GPX tracks, data overlays, quests), installed when those load */
object DisplayHooks {
    var gpxPage: (@Composable (NavStack, MainViewController) -> Unit)? = null
    var dataOverlaysPage: (@Composable (NavStack, MainViewController) -> Unit)? = null
    var questsPage: (@Composable (NavStack, MainViewController) -> Unit)? = null
}

fun presentDisplaySettings(mainView: MainViewController) {
    Modals.presentNav { nav, dismiss -> DisplayPage(mainView, nav, dismiss) }
}

@Composable
private fun SwitchDisclosureCell(title: String, checked: Boolean, onChange: (Boolean) -> Unit, onOpen: (() -> Unit)?) {
    Cell(onClick = onOpen) {
        Text(title, color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.weight(1f).padding(start = 20.dp, top = 10.dp, bottom = 10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Kwi.colors.green, checkedThumbColor = Color.White),
            modifier = Modifier.padding(end = if (onOpen != null) 4.dp else 16.dp),
        )
        if (onOpen != null) Disclosure()
    }
}

@Composable
fun DisplayPage(mainView: MainViewController, nav: NavStack, dismiss: () -> Unit) {
    val settings = mainView.settings
    val viewState = mainView.viewState
    var state by remember { mutableStateOf(viewState.state) }
    var notes by remember { mutableStateOf(viewState.overlayMask.contains(MapViewOverlays.NOTES)) }
    var quests by remember { mutableStateOf(viewState.overlayMask.contains(MapViewOverlays.QUESTS)) }
    var dataOverlay by remember { mutableStateOf(mainView.displayDataOverlayLayers) }
    var gpx by remember { mutableStateOf(settings.displayGpxTracks.value) }
    var turnRestrictions by remember { mutableStateOf(settings.enableTurnRestriction.value) }
    var objectFilters by remember { mutableStateOf(mainView.mapView.editorLayer.objectFilters.enableObjectFilters) }
    var rotation by remember { mutableStateOf(settings.enableRotation.value) }
    var layout by remember { mutableStateOf(settings.buttonLayout.value) }
    var refresh by remember { mutableIntStateOf(0) }

    fun applyChanges() {
        viewState.state = state
        mainView.setAerialTileServer(AppState.shared.tileServerList.currentServer)
        viewState.overlayMask = (if (notes) MapViewOverlays.NOTES else 0) or
            (if (quests) MapViewOverlays.QUESTS else 0) or
            (if (dataOverlay) MapViewOverlays.DATAOVERLAY else 0)
        settings.enableRotation.value = rotation
        settings.displayGpxTracks.value = gpx
        mainView.displayDataOverlayLayers = dataOverlay
        settings.enableTurnRestriction.value = turnRestrictions
        mainView.mapView.editorLayer.setNeedsLayout()
    }
    DisposableEffect(Unit) { onDispose { applyChanges() } }
    @Suppress("UNUSED_EXPRESSION")
    refresh

    fun selectBackground(s: MapViewState) {
        state = s
        dismiss()
    }

    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Display"), right = listOf(BarButton(tr("Done"), bold = true) { dismiss() }))
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("Background")) }
            item { TextCell(tr("Editor with Aerial"), checked = state == MapViewState.EDITORAERIAL) { selectBackground(MapViewState.EDITORAERIAL) } }
            item { TextCell(tr("Editor only"), checked = state == MapViewState.EDITOR) { selectBackground(MapViewState.EDITOR) } }
            item {
                BackgroundServerCell(tr("Aerial only"), AppState.shared.tileServerList.currentServer.name, state == MapViewState.AERIAL,
                    onSelect = { selectBackground(MapViewState.AERIAL) },
                    onServer = { nav.push { n -> AerialListPage(mainView, n) { refresh++; dismiss() } } })
            }
            item {
                BackgroundServerCell(tr("Basemap only"), mainView.basemapServer.name, state == MapViewState.BASEMAP,
                    onSelect = { selectBackground(MapViewState.BASEMAP) },
                    onServer = { nav.push { n -> BasemapListPage(mainView, n) { state = MapViewState.BASEMAP; dismiss() } } })
            }
            item { SectionHeader(tr("Reset")) }
            item { TextCell(tr("Clear Cache"), disclosure = true) { nav.push { n -> ClearCachePage(mainView, n, dismiss) } } }
            item { SectionHeader(tr("Overlays")) }
            item {
                SwitchDisclosureCell(tr("GPX Tracks"), gpx, {
                    gpx = it
                    settings.displayGpxTracks.value = it
                }, DisplayHooks.gpxPage?.let { p -> { nav.push { n -> p(n, mainView) } } })
            }
            item {
                SwitchDisclosureCell(tr("Data Overlays"), dataOverlay, {
                    dataOverlay = it
                    mainView.displayDataOverlayLayers = it
                }, DisplayHooks.dataOverlaysPage?.let { p -> { nav.push { n -> p(n, mainView) } } })
            }
            item {
                SwitchDisclosureCell(tr("Quests"), quests, { quests = it }, DisplayHooks.questsPage?.let { p -> { nav.push { n -> p(n, mainView) } } })
            }
            item { SwitchCell(tr("Notes and Fixmes"), notes) { notes = it } }
            item { SwitchCell(tr("Turn Restrictions"), turnRestrictions) { turnRestrictions = it } }
            item { SectionHeader(tr("Filter Objects")) }
            item {
                SwitchDisclosureCell(tr("Object Filters"), objectFilters, {
                    objectFilters = it
                    mainView.mapView.editorLayer.objectFilters.enableObjectFilters = it
                }) { nav.push { n -> FilterObjectsPage(mainView, n) } }
            }
            item { SectionHeader(tr("Interactions")) }
            item {
                Cell {
                    Text(tr("Position + Button on "), color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.weight(1f).padding(start = 20.dp, top = 10.dp, bottom = 10.dp))
                    Text(
                        if (layout == MainViewButtonLayout.buttonsOnLeft) tr("Left") else tr("Right"),
                        color = Kwi.colors.link,
                        fontSize = 17.sp,
                        modifier = Modifier
                            .clickable {
                                MessageDisplay.presentAlert(
                                    tr("+ Button Position"),
                                    tr("The + button can be positioned on either the left or right side of the screen"),
                                    listOf(
                                        AlertAction(tr("Left side")) {
                                            settings.buttonLayout.value = MainViewButtonLayout.buttonsOnLeft
                                            layout = MainViewButtonLayout.buttonsOnLeft
                                        },
                                        AlertAction(tr("Right side")) {
                                            settings.buttonLayout.value = MainViewButtonLayout.buttonsOnRight
                                            layout = MainViewButtonLayout.buttonsOnRight
                                        },
                                    ),
                                )
                            }
                            .padding(16.dp, 10.dp),
                    )
                }
            }
            item { SwitchCell(tr("Map Rotation"), rotation) { rotation = it } }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}

@Composable
private fun BackgroundServerCell(title: String, server: String, checked: Boolean, onSelect: () -> Unit, onServer: () -> Unit) {
    Cell(onClick = onSelect) {
        Text(title, color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.padding(start = 20.dp, top = 10.dp, bottom = 10.dp))
        Text(
            server,
            color = Kwi.colors.link,
            fontSize = 15.sp,
            maxLines = 1,
            modifier = Modifier.weight(1f).clickable(onClick = onServer).padding(horizontal = 12.dp, vertical = 10.dp),
        )
        if (checked) app.kwi.ui.Checkmark() else androidx.compose.foundation.layout.Spacer(Modifier.width(32.dp))
    }
}

private fun serverDetails(s: TileServer): String {
    var url = if (s.isMaxar()) "" else s.url
    url = url.removePrefix("https://").removePrefix("http://")
    val start = s.startDate
    val end = s.endDate
    return when {
        start != null && end != null && start != end -> trf("vintage %@ - %@", start, end)
        start != null || end != null -> trf("vintage %@", start ?: end)
        else -> url
    }
}

@Composable
fun AerialListPage(mainView: MainViewController, nav: NavStack, onSelected: () -> Unit) {
    val list = AppState.shared.tileServerList
    val regional = remember { list.allServices(mainView.viewPort.screenCenterLatLon(), overlay = false) }
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) { onDispose { mainView.setAerialTileServer(list.currentServer) } }
    @Suppress("UNUSED_EXPRESSION")
    version

    fun select(s: TileServer) {
        list.currentServer = s
        mainView.setAerialTileServer(s)
        if (mainView.viewState.state == MapViewState.EDITOR || mainView.viewState.state == MapViewState.BASEMAP) {
            mainView.viewState.state = MapViewState.AERIAL
        }
        onSelected()
    }

    @Composable
    fun row(s: TileServer, onEdit: (() -> Unit)?) {
        var title = s.name
        if (s.best) title = "☆$title"
        if (s == list.currentServer) title = "✔ $title"
        TextCell(title, subtitle = serverDetails(s), disclosure = onEdit != null) { select(s) }
    }

    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Aerial Imagery"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("Standard imagery")) }
            for (s in list.builtinServers()) item { row(s, null) }
            item { SectionHeader(tr("User-defined imagery")) }
            val user = list.userDefinedServices().toList()
            itemsIndexed(user, key = { i, s -> "$i-${s.identifier}-$version" }) { index, s ->
                SwipeToClear(onClear = {
                    list.removeUserDefinedService(index)
                    list.save()
                    version++
                }) {
                    Cell(onClick = { select(s) }) {
                        Column(Modifier.weight(1f).padding(start = 20.dp, top = 8.dp, bottom = 8.dp)) {
                            var title = s.name
                            if (s == list.currentServer) title = "✔ $title"
                            Text(title, color = Kwi.colors.label, fontSize = 17.sp)
                            Text(serverDetails(s), color = Kwi.colors.secondaryLabel, fontSize = 13.sp, maxLines = 1)
                        }
                        Text(
                            "ⓘ",
                            color = Kwi.colors.link,
                            fontSize = 20.sp,
                            modifier = Modifier.clickable {
                                nav.push { n ->
                                    TileServerEditPage(n, s) { new ->
                                        list.removeUserDefinedService(index)
                                        list.addUserDefinedService(new, index)
                                        list.save()
                                        version++
                                        select(new)
                                    }
                                }
                            }.padding(14.dp),
                        )
                    }
                }
            }
            item {
                TextCell(tr("Add New"), titleColor = Kwi.colors.link) {
                    nav.push { n ->
                        TileServerEditPage(n, null) { new ->
                            list.addUserDefinedService(new, list.userDefinedServices().size)
                            list.save()
                            version++
                            select(new)
                        }
                    }
                }
            }
            item { SectionHeader(tr("Additional imagery")) }
            for (s in regional) item { row(s, null) }
            item {
                list.lastDownloadDate?.let {
                    SectionFooter(trf("Last updated %@", DateFormat.getDateInstance(DateFormat.MEDIUM).format(it)))
                }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}

@Composable
fun BasemapListPage(mainView: MainViewController, nav: NavStack, onSelected: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Basemap"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("Standard imagery")) }
            for (s in MainViewController.BasemapServerList) {
                item {
                    var title = s.name
                    if (s.best) title = "☆$title"
                    if (s == mainView.basemapServer) title = "✔ $title"
                    TextCell(title) {
                        mainView.basemapServer = s
                        mainView.viewState.state = MapViewState.BASEMAP
                        onSelected()
                    }
                }
            }
        }
    }
}

private const val TMS_PROJECTION_NAME = "(TMS)"

@Composable
fun TileServerEditPage(nav: NavStack, server: TileServer?, completion: (TileServer) -> Unit) {
    var name by remember { mutableStateOf(server?.name ?: "") }
    var url by remember { mutableStateOf(if (server?.isMaxar() == true) "" else server?.url ?: "") }
    var zoom by remember { mutableStateOf("${server?.maxZoom ?: 0}") }
    var projection by remember { mutableStateOf(server?.wmsProjection?.ifEmpty { null } ?: TMS_PROJECTION_NAME) }
    val allowed = name.trim().isNotEmpty() && url.isNotEmpty() && !OSM_SERVER.isBannedURL(url)

    fun done() {
        var u = url.trim().replace("%7B", "{").replace("%7D", "}")
        val n = name.trim()
        if (n.isEmpty() || OSM_SERVER.isBannedURL(u)) return
        val proj = if (projection == TMS_PROJECTION_NAME) "" else projection
        completion(
            TileServer(
                name = n, identifier = u, url = u, best = false, overlay = false, apiKey = "",
                maxZoom = zoom.toIntOrNull() ?: 0, roundZoomUp = true, startDate = null, endDate = null,
                wmsProjection = proj, geoJSON = null, attribString = "", attributionIconString = null,
                attributionUrl = "", isVector = false,
            ),
        )
        nav.pop()
    }

    Column(Modifier.fillMaxSize()) {
        NavBar(
            tr("Aerial Provider"),
            left = BarButton(tr("Cancel")) { nav.pop() },
            right = listOf(BarButton(tr("Done"), enabled = allowed, bold = true) { done() }),
        )
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("Friendly Name")) }
            item { Cell { PlainTextField(name, { name = it }, tr("Name"), Modifier.weight(1f).padding(start = 20.dp)) } }
            item { SectionHeader(tr("Template URL of the tile server")) }
            item { Cell { PlainTextField(url, { url = it }, tr("URL"), Modifier.weight(1f).padding(start = 20.dp)) } }
            item {
                Cell {
                    Text(tr("Max Zoom"), color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.padding(start = 20.dp).width(110.dp))
                    PlainTextField(zoom, { zoom = it.filter { c -> c.isDigit() } }, "20", Modifier.weight(1f))
                }
            }
            item { SectionFooter(tr("A TMS URL with {x}, {y} and {z} placeholders, or a WMS URL")) }
            item { SectionHeader(tr("WMS Projection")) }
            item {
                TextCell(tr("Projection"), detail = projection, disclosure = true) {
                    MessageDisplay.presentActionSheet(
                        tr("Projection"), null,
                        (listOf(TMS_PROJECTION_NAME) + TileServer.supportedProjections).map { p -> AlertAction(p) { projection = p } } +
                            AlertAction(tr("Cancel"), AlertAction.Style.cancel),
                    )
                }
            }
            item { SectionFooter(tr("If specifying a WMS URL you must also provide the projection used")) }
        }
    }
}

@Composable
fun FilterObjectsPage(mainView: MainViewController, nav: NavStack) {
    val f = mainView.mapView.editorLayer.objectFilters
    var levels by remember { mutableStateOf(f.showLevelRange) }
    var level by remember { mutableStateOf(f.showLevel) }
    val switches = remember {
        mutableListOf(
            Triple("Points", f.showPoints) { v: Boolean -> f.showPoints = v },
            Triple("Traffic Roads", f.showTrafficRoads) { v: Boolean -> f.showTrafficRoads = v },
            Triple("Service Roads", f.showServiceRoads) { v: Boolean -> f.showServiceRoads = v },
            Triple("Paths", f.showPaths) { v: Boolean -> f.showPaths = v },
            Triple("Buildings", f.showBuildings) { v: Boolean -> f.showBuildings = v },
            Triple("Landuse", f.showLanduse) { v: Boolean -> f.showLanduse = v },
            Triple("Boundaries", f.showBoundaries) { v: Boolean -> f.showBoundaries = v },
            Triple("Water Features", f.showWater) { v: Boolean -> f.showWater = v },
            Triple("Rail Features", f.showRail) { v: Boolean -> f.showRail = v },
            Triple("Power Features", f.showPower) { v: Boolean -> f.showPower = v },
            Triple("Past/Future", f.showPastFuture) { v: Boolean -> f.showPastFuture = v },
            Triple("Others", f.showOthers) { v: Boolean -> f.showOthers = v },
        )
    }
    val values = remember { androidx.compose.runtime.mutableStateListOf(*switches.map { it.second }.toTypedArray()) }
    DisposableEffect(Unit) {
        onDispose {
            f.showLevelRange = levels
            f.showLevel = level
            switches.forEachIndexed { i, s -> s.third(values[i]) }
        }
    }
    val levelsValid = (EditorFilters.levels(levels) ?: emptyList()).isNotEmpty()
    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Show Objects"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(null) }
            item {
                Cell {
                    Text(tr("Building Level"), color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.padding(start = 20.dp, end = 8.dp))
                    androidx.compose.foundation.text.BasicTextField(
                        value = levels,
                        onValueChange = { levels = it },
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(color = if (levelsValid) Kwi.colors.label else Kwi.colors.red, fontSize = 17.sp),
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = level,
                        onCheckedChange = { level = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = Kwi.colors.green, checkedThumbColor = Color.White),
                        modifier = Modifier.padding(end = 16.dp),
                    )
                }
            }
            for ((i, s) in switches.withIndex()) {
                item { SwitchCell(tr(s.first), values[i]) { values[i] = it } }
            }
        }
    }
}

private fun dirSize(dir: File): Pair<Long, Int> {
    var size = 0L
    var count = 0
    dir.walkTopDown().filter { it.isFile }.forEach {
        size += it.length()
        count++
    }
    return Pair(size, count)
}

@Composable
fun ClearCachePage(mainView: MainViewController, nav: NavStack, dismiss: () -> Unit) {
    val settings = mainView.settings
    var automatic by remember { mutableStateOf(settings.enableAutomaticCacheManagement) }
    var basemapSize by remember { mutableStateOf(tr("computing size...")) }
    var cacheSize by remember { mutableStateOf(tr("computing size...")) }
    val mapData = mainView.mapView.mapData
    val hasModified = remember { mapData.hasDataAwaitingUpload() }
    DisposableEffect(Unit) { onDispose { settings.enableAutomaticCacheManagement = automatic } }
    LaunchedEffect(Unit) {
        val (bs, bc) = withContext(Dispatchers.IO) { mainView.basemapLayer?.getDiskCacheSize() ?: Pair(0L, 0) }
        basemapSize = trf("%.2f MB, %ld files", bs / (1024.0 * 1024.0), bc)
        val (cs, cc) = withContext(Dispatchers.IO) { dirSize(mainView.context.cacheDir) }
        cacheSize = trf("%.2f MB, %ld files", cs / (1024.0 * 1024.0), cc)
    }

    fun refreshAfterPurge() {
        mainView.mapView.placePushpinForSelection()
        mainView.updateMapMarkers()
    }

    fun delete(row: Int) {
        when (row) {
            0 -> {
                if (hasModified) {
                    MessageDisplay.presentAlert(
                        tr("Warning"),
                        tr("You have made changes that have not yet been uploaded to the server. Clearing the cache will cause those changes to be lost."),
                        listOf(
                            AlertAction(tr("Cancel"), AlertAction.Style.cancel) { nav.pop() },
                            AlertAction(tr("Purge"), AlertAction.Style.destructive) {
                                mainView.mapView.purgeCachedData(EditorMapLayer.MapDataPurgeStyle.hard)
                                refreshAfterPurge()
                                nav.pop()
                            },
                        ),
                    )
                    return
                }
                mainView.mapView.purgeCachedData(EditorMapLayer.MapDataPurgeStyle.hard)
                refreshAfterPurge()
            }
            1 -> mainView.basemapLayer?.purgeTileCache()
            2 -> {
                mainView.context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                mainView.aerialLayer.purgeTileCache()
                WikiPage.shared.resetCache()
            }
        }
        dismiss()
    }

    @Composable
    fun row(i: Int, title: String, details: String, size: String, color: Color) {
        Cell {
            Column(Modifier.weight(1f).padding(start = 20.dp, top = 8.dp, bottom = 8.dp)) {
                Text(title, color = Kwi.colors.label, fontSize = 17.sp)
                Text(details, color = Kwi.colors.secondaryLabel, fontSize = 13.sp)
                Text(size, color = Kwi.colors.secondaryLabel, fontSize = 13.sp)
            }
            Icon(Icons.Outlined.Delete, null, tint = color, modifier = Modifier.clickable { delete(i) }.padding(14.dp).size(26.dp))
        }
    }

    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Clear Cache"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("Cache Management")) }
            item { SwitchCell(tr("Automatic"), automatic) { automatic = it } }
            item { SectionFooter(tr("Go Map!! will automatically discard old data to optimize performance.").replace("Go Map!!", "Kwi")) }
            item { SectionHeader(tr("Discard & Refresh")) }
            item {
                val count = mapData.nodeCount() + mapData.wayCount() + mapData.relationCount()
                row(0, tr("OSM Data"), tr("Downloaded nodes, ways and relations, and any edits you have made."), trf("%ld objects", count), if (hasModified) Kwi.colors.red else Kwi.colors.link)
            }
            item { row(1, tr("Map Tiles"), tr("All map tiles for the currently selected base map (Mapnik, Americana, etc)."), basemapSize, Kwi.colors.link) }
            item { row(2, tr("Caches"), tr("All cached data including aerial imagery tiles, TagInfo and Wiki data, etc."), cacheSize, Kwi.colors.link) }
        }
    }
}
