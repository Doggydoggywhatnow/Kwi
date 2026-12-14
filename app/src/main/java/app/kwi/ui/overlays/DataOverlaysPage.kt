// Port of DataOverlays/DataOverlaysController.swift

package app.kwi.ui.overlays

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.overlays.UserFileList
import app.kwi.ui.AppState
import app.kwi.ui.Cell
import app.kwi.ui.Kwi
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.ui.Modals
import app.kwi.ui.NavBar
import app.kwi.ui.NavStack
import app.kwi.ui.SectionHeader
import app.kwi.ui.gpx.DocumentPicker
import app.kwi.ui.poi.SwipeToClear
import app.kwi.util.GeoJSONFeatureCollection
import app.kwi.util.tr

@Composable
private fun ToggleRow(title: String, on: Boolean, onClick: (() -> Unit)? = null, onToggle: (Boolean) -> Unit) {
    Cell(onClick = onClick) {
        Text(title, color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.weight(1f).padding(start = 20.dp, top = 10.dp, bottom = 10.dp))
        Switch(
            checked = on,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(checkedTrackColor = Kwi.colors.green, checkedThumbColor = Color.White),
            modifier = Modifier.padding(end = 16.dp),
        )
    }
}

/** Imports GeoJSON files into the user's overlay list */
fun importGeoJson(uris: List<android.net.Uri>) {
    val activity = MessageDisplay.activity ?: return
    for (uri in uris) {
        try {
            val data = activity.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: continue
            GeoJSONFeatureCollection.parse(data) // validate
            var name = uri.lastPathSegment?.substringAfterLast('/') ?: "overlay"
            if (!name.contains('.')) name += ".geojson"
            UserFileList.geoJsonList.add(name, data)
        } catch (e: Exception) {
            MessageDisplay.showAlert(tr("GeoJSON"), e.message ?: e.toString())
        }
    }
}

@Composable
fun DataOverlaysPage(nav: NavStack, mainView: MainViewController) {
    val list = UserFileList.geoJsonList
    var version by remember { mutableIntStateOf(0) }
    val overlayList = remember { AppState.shared.tileServerList.allServices(mainView.viewPort.screenCenterLatLon(), overlay = true) }
    var selections by remember { mutableStateOf(mainView.settings.tileOverlaySelections.value) }
    var halo by remember { mutableStateOf(mainView.settings.showModifiedObjectHalo.value) }
    DisposableEffect(Unit) { onDispose { mainView.dataOverlayLayer.setNeedsLayout() } }
    @Suppress("UNUSED_EXPRESSION")
    version

    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Data Overlays"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("GeoJSON")) }
            for (i in 0 until list.count) {
                val entry = list[i]
                item(key = "g$i-${entry.file.name}-$version") {
                    SwipeToClear(onClear = {
                        list.remove(i)
                        version++
                        mainView.dataOverlayLayer.setNeedsLayout()
                    }) {
                        ToggleRow(entry.file.name, entry.visible, onClick = {
                            try {
                                val fc = GeoJSONFeatureCollection.parse(entry.file.readBytes())
                                fc.firstPoint()?.let { ll ->
                                    Modals.dismissAll()
                                    mainView.centerOn(ll, metersWide = null, orientNorth = true)
                                }
                            } catch (_: Exception) {
                            }
                        }) {
                            list.toggleVisible(i)
                            version++
                            mainView.dataOverlayLayer.setNeedsLayout()
                            mainView.updateMapMarkers()
                        }
                    }
                }
            }
            item {
                Cell(onClick = {
                    DocumentPicker.open?.invoke(arrayOf("application/geo+json", "application/json", "*/*")) { uris ->
                        importGeoJson(uris)
                        version++
                        mainView.dataOverlayLayer.setNeedsLayout()
                    }
                }) {
                    Text(tr("Import"), color = Kwi.colors.link, fontSize = 17.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp))
                }
            }
            item { SectionHeader(tr("Predefined")) }
            item {
                ToggleRow(tr("Modified Objects"), halo) {
                    halo = it
                    mainView.settings.showModifiedObjectHalo.value = it
                }
            }
            for (server in overlayList) {
                item(key = "s-${server.identifier}") {
                    ToggleRow(server.name, selections.contains(server.identifier)) { on ->
                        selections = if (on) selections + server.identifier else selections.filter { it != server.identifier }
                        mainView.settings.tileOverlaySelections.value = selections
                    }
                }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}
