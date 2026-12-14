// Port of Nominatim/NominatimViewController.swift

package app.kwi.ui.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.map.LocationParser
import app.kwi.osm.OSM_SERVER
import app.kwi.osm.OSM_TYPE
import app.kwi.osm.OsmDownloader
import app.kwi.osm.latLon
import app.kwi.presets.PresetLanguages
import app.kwi.ui.AlertAction
import app.kwi.ui.Cell
import app.kwi.ui.Kwi
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.ui.Modals
import app.kwi.ui.SectionHeader
import app.kwi.ui.poi.SearchBar
import app.kwi.util.Http
import app.kwi.util.LatLon
import app.kwi.util.MostRecentlyUsed
import app.kwi.util.OSMRect
import app.kwi.util.UnitFormatter
import app.kwi.util.UserPrefs
import app.kwi.util.appendingPathComponent
import app.kwi.util.appendingQueryItems
import app.kwi.util.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray

class NominatimResult(
    val osmType: String?,
    val osmId: Long?,
    val boundingBox: List<String>,
    val displayName: String,
    val clazz: String?,
    val type: String?,
) {
    val featureType: String?
        get() = when {
            clazz != null && type != null -> "$clazz=$type"
            clazz != null -> clazz
            else -> type
        }

    val latLon: LatLon?
        get() {
            val box = boundingBox.mapNotNull { it.toDoubleOrNull() }
            if (box.size != 4) return null
            return LatLon(lon = (box[2] + box[3]) / 2, lat = (box[0] + box[1]) / 2)
        }

    companion object {
        fun parseList(json: String): List<NominatimResult> = try {
            val a = JSONArray(json)
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val bb = o.optJSONArray("boundingbox")
                NominatimResult(
                    o.optString("osm_type").ifEmpty { null },
                    if (o.has("osm_id")) o.optLong("osm_id") else null,
                    if (bb != null) (0 until bb.length()).map { bb.optString(it) } else emptyList(),
                    o.optString("display_name"),
                    o.optString("class").ifEmpty { null },
                    o.optString("type").ifEmpty { null },
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/** Downloads a note and returns its location; installed by the notes module */
object SearchHooks {
    var noteLocation: (suspend (Long) -> LatLon)? = null
}

fun presentSearch(mainView: MainViewController) {
    Modals.present { dismiss -> SearchPage(mainView, dismiss) }
}

fun nominatimSearchURL(query: String, lang: String, viewBox: OSMRect): String {
    val minHalfSize = 0.2
    val cx = viewBox.origin.x + viewBox.size.width / 2
    val cy = viewBox.origin.y + viewBox.size.height / 2
    val left = minOf(viewBox.origin.x, cx - minHalfSize)
    val bottom = minOf(viewBox.origin.y, cy - minHalfSize)
    val right = maxOf(viewBox.origin.x + viewBox.size.width, cx + minHalfSize)
    val top = maxOf(viewBox.origin.y + viewBox.size.height, cy + minHalfSize)
    return OSM_SERVER.nominatimUrl.appendingPathComponent("search").appendingQueryItems(
        linkedMapOf(
            "q" to query,
            "format" to "json",
            "limit" to "50",
            "accept-language" to lang,
            "viewbox" to "$left,$top,$right,$bottom",
        ),
    )
}

fun osmNoteId(string: String): Long? {
    Regex("/note/(\\d+)").find(string)?.let { return it.groupValues[1].toLongOrNull() }
    return Regex("(?i)\\bnote\\s+(\\d+)\\b").find(string)?.groupValues?.get(1)?.toLongOrNull()
}

@Composable
fun SearchPage(mainView: MainViewController, dismiss: () -> Unit) {
    val history = remember { MostRecentlyUsed(20, UserPrefs.shared.searchHistory) }
    var text by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<NominatimResult>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val center = mainView.viewPort.screenCenterLatLon()

    fun noResults(e: Throwable? = null) {
        MessageDisplay.presentAlert(tr("No results found"), e?.message ?: "", listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)))
    }

    fun jumpTo(lat: Double, lon: Double, zoom: Double?) {
        val latLon = LatLon(lon = lon, lat = lat)
        if (zoom != null && zoom > 1 && zoom < 24) {
            mainView.centerOn(latLon, zoom = zoom, rotation = 0.0)
        } else {
            mainView.centerOn(latLon, metersWide = 50.0, orientNorth = true)
        }
        dismiss()
    }

    fun parsedAsOsmObjectRef(string: String): Boolean {
        val (type, ident) = LocationParser.osmObjectReference(string) ?: return false
        busy = true
        var url = OSM_SERVER.apiURL.appendingPathComponent("api/0.6/${type.string}/$ident")
        if (type != OSM_TYPE.NODE) url = url.appendingPathComponent("full")
        scope.launch {
            try {
                val data = OsmDownloader.osmData(url)
                busy = false
                val node = data.nodes.firstOrNull()
                if (node == null) noResults() else jumpTo(node.latLon.lat, node.latLon.lon, null)
            } catch (e: Exception) {
                busy = false
                noResults(e)
            }
        }
        return true
    }

    fun parsedAsOsmNote(string: String): Boolean {
        val id = osmNoteId(string) ?: return false
        val hook = SearchHooks.noteLocation ?: return false
        busy = true
        scope.launch {
            try {
                val loc = hook(id)
                history.updateWith("note $id")
                busy = false
                jumpTo(loc.lat, loc.lon, null)
            } catch (e: Exception) {
                busy = false
                noResults(e)
            }
        }
        return true
    }

    fun parsedAsGoogleLink(string: String): Boolean {
        val handled = LocationParser.isGoogleMapsRedirect(string) { loc ->
            busy = false
            if (loc != null) {
                history.updateWith("${loc.latitude},${loc.longitude}")
                jumpTo(loc.latitude, loc.longitude, loc.zoom)
            } else {
                noResults()
            }
        }
        if (handled) busy = true
        return handled
    }

    fun parsedAsLatLon(string: String): Boolean {
        val loc = LocationParser.mapLocationFrom(string) ?: return false
        history.updateWith("${loc.latitude},${loc.longitude}")
        jumpTo(loc.latitude, loc.longitude, if (loc.zoom > 0.0) loc.zoom else null)
        return true
    }

    fun searchButton() {
        focusManager.clearFocus()
        val s = text
        if (s.isEmpty()) return
        if (parsedAsOsmNote(s) || parsedAsGoogleLink(s) || parsedAsLatLon(s)) return
        if (parsedAsOsmObjectRef(s)) history.updateWith(s)
    }

    LaunchedEffect(text) {
        if (text.isEmpty()) {
            results = emptyList()
            busy = false
            return@LaunchedEffect
        }
        results = emptyList()
        busy = true
        delay(300)
        val url = nominatimSearchURL(text, PresetLanguages.preferredLanguageCode(), mainView.viewPort.boundingLatLonForScreen())
        val json = try {
            Http.string(url)
        } catch (_: Exception) {
            busy = false
            return@LaunchedEffect
        }
        results = NominatimResult.parseList(json).sortedBy { it.latLon?.greatCircleDistance(center) ?: Double.POSITIVE_INFINITY }
        busy = false
    }
    LaunchedEffect(Unit) {
        try {
            focus.requestFocus()
        } catch (_: Exception) {
        }
    }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).focusRequester(focus)) {
                SearchBar(text, onChange = { text = it }, onDone = { searchButton() })
            }
            Text(tr("Cancel"), color = Kwi.colors.link, fontSize = 17.sp, modifier = Modifier.clickable { dismiss() }.padding(horizontal = 10.dp, vertical = 12.dp))
        }
        Box(Modifier.weight(1f).imePadding()) {
            LazyColumn(Modifier.fillMaxSize()) {
                item { SectionHeader(null) }
                if (text.isEmpty()) {
                    items(history.items.toList()) { h ->
                        Cell(onClick = {
                            text = h
                            searchButton()
                        }) { Text(h, color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.padding(start = 20.dp, top = 10.dp, bottom = 10.dp)) }
                    }
                } else {
                    items(results) { r ->
                        Cell(onClick = {
                            history.updateWith(text)
                            val type = r.osmType
                            val id = r.osmId
                            if (type != null && id != null && parsedAsOsmObjectRef("$type $id")) return@Cell
                            r.latLon?.let { jumpTo(it.lat, it.lon, null) }
                        }) {
                            Column(Modifier.weight(1f).padding(start = 20.dp, top = 8.dp, bottom = 8.dp, end = 8.dp)) {
                                Text(r.displayName, color = Kwi.colors.label, fontSize = 17.sp)
                                val dist = r.latLon?.greatCircleDistance(center)
                                if (dist != null) Text(UnitFormatter.stringFor(dist), color = Kwi.colors.secondaryLabel, fontSize = 13.sp)
                            }
                            r.featureType?.let { Text(it, color = Kwi.colors.secondaryLabel, fontSize = 13.sp, modifier = Modifier.padding(end = 16.dp)) }
                        }
                    }
                }
            }
            if (busy) CircularProgressIndicator(Modifier.align(Alignment.TopCenter).padding(top = 40.dp).size(36.dp))
        }
    }
}
