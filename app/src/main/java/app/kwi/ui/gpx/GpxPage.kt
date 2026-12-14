// Port of DisplaySettings/GpxViewController.swift and GpxConfigureViewController.swift

package app.kwi.ui.gpx

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.KwiApplication
import app.kwi.gpx.GpxTrack
import app.kwi.osm.OSM_SERVER
import app.kwi.ui.AlertAction
import app.kwi.ui.AppState
import app.kwi.ui.Cell
import app.kwi.ui.Checkmark
import app.kwi.ui.Kwi
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.ui.NavBar
import app.kwi.ui.NavStack
import app.kwi.ui.SectionFooter
import app.kwi.ui.SectionHeader
import app.kwi.ui.SwitchCell
import app.kwi.ui.TextCell
import app.kwi.ui.poi.SwipeToClear
import app.kwi.util.Http
import app.kwi.util.appendingPathComponent
import app.kwi.util.tr
import app.kwi.util.trf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Locale

/** Opens the system file picker; installed by MainActivity */
object DocumentPicker {
    var open: ((mimeTypes: Array<String>, callback: (List<Uri>) -> Unit) -> Unit)? = null
}

private fun trackDetails(t: GpxTrack): String =
    if (t.wayPoints.isNotEmpty()) {
        trf("%ld meters, %ld points, %ld waypoints", t.lengthInMeters().toInt(), t.pointCount, t.wayPoints.size)
    } else {
        trf("%ld meters, %ld points", t.lengthInMeters().toInt(), t.pointCount)
    }

private fun durationString(t: GpxTrack): String {
    val d = Math.round(t.duration()).toInt()
    return String.format(Locale.US, "%d:%02d:%02d", d / 3600, d / 60 % 60, d % 60)
}

suspend fun uploadGpxToOsm(track: GpxTrack) {
    val url = OSM_SERVER.apiURL.appendingPathComponent("api/0.6/gpx/create")
    val request = OSM_SERVER.oAuth2?.urlRequest(url) ?: throw Exception(tr("You must be logged in to upload GPX tracks"))
    request.setUserAgent()
    val boundary = "----------------------------d10f7aa230e8"
    request.method = "POST"
    request.headers["Content-Type"] = "multipart/form-data; boundary=$boundary"
    request.headers["Connection"] = "close"
    val fileDate = SimpleDateFormat("yyyy_MM_dd__HH_mm_ss", Locale.US).format(track.creationDate)
    val friendly = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(track.creationDate)
    val body = StringBuilder()
    body.append("--$boundary\r\n")
    body.append("Content-Disposition: form-data; name=\"file\"; filename=\"Kwi__$fileDate.gpx\"\r\n")
    body.append("Content-Type: application/octet-stream\r\n\r\n")
    body.append(track.gpxXmlString())
    body.append("\r\n--$boundary\r\n")
    body.append("Content-Disposition: form-data; name=\"description\"\r\n\r\n")
    body.append("${KwiApplication.appName} $friendly")
    body.append("\r\n--$boundary\r\n")
    body.append("Content-Disposition: form-data; name=\"tags\"\r\n\r\n")
    body.append(KwiApplication.appName)
    body.append("\r\n--$boundary\r\n")
    body.append("Content-Disposition: form-data; name=\"public\"\r\n\r\n1")
    body.append("\r\n--$boundary\r\n")
    body.append("Content-Disposition: form-data; name=\"visibility\"\r\n\r\nidentifiable")
    body.append("\r\n--$boundary--\r\n")
    request.body = body.toString().toByteArray(Charsets.UTF_8)
    Http.data(request)
}

@Composable
fun GpxPage(nav: NavStack, mainView: MainViewController) {
    val tracks = AppState.shared.gpxTracks
    var version by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    var background by remember { mutableStateOf(tracks.recordTracksInBackground) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            if (tracks.activeTrack != null) tick++
        }
    }
    @Suppress("UNUSED_EXPRESSION")
    version
    @Suppress("UNUSED_EXPRESSION")
    tick

    fun select(t: GpxTrack) {
        tracks.selectedTrack = t
        t.center()?.let { mainView.centerOn(it, metersWide = null, orientNorth = true) }
        mainView.settings.displayGpxTracks.value = true
        app.kwi.ui.Modals.dismissAll()
    }

    fun share(t: GpxTrack) {
        MessageDisplay.presentActionSheet(
            tr("Share"), null,
            listOf(
                AlertAction(tr("Upload to OSM")) {
                    MessageDisplay.flashMessage(tr("Uploading GPX..."), tr("Please wait"))
                    CoroutineScope(Dispatchers.Main).launch {
                        try {
                            uploadGpxToOsm(t)
                            tracks.markTrackUploaded(t)
                            version++
                            MessageDisplay.presentAlert(tr("GPX Upload Complete"), null, listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)))
                        } catch (e: Exception) {
                            MessageDisplay.presentAlert(tr("GPX Upload Failed"), e.message ?: e.toString(), listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)))
                        }
                    }
                },
                AlertAction(tr("Share")) {
                    val activity = MessageDisplay.activity ?: return@AlertAction
                    val dir = File(activity.cacheDir, "share").apply { mkdirs() }
                    val file = File(dir, "${KwiApplication.appName} ${SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(t.creationDate)}.gpx")
                    file.writeText(t.gpxXmlString())
                    val uri = androidx.core.content.FileProvider.getUriForFile(activity, activity.packageName + ".fileprovider", file)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/gpx+xml"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    activity.startActivity(Intent.createChooser(intent, null))
                    tracks.markTrackUploaded(t)
                    version++
                },
                AlertAction(tr("Cancel"), AlertAction.Style.cancel),
            ),
        )
    }

    fun importGpx() {
        DocumentPicker.open?.invoke(arrayOf("application/gpx+xml", "application/octet-stream", "text/xml", "*/*")) { uris ->
            val activity = MessageDisplay.activity ?: return@invoke
            for (uri in uris) {
                try {
                    val data = activity.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: continue
                    val name = uri.lastPathSegment?.substringAfterLast('/') ?: ""
                    tracks.loadGpxTrack(data, name)
                } catch (e: Exception) {
                    MessageDisplay.showAlert(tr("Import GPX"), e.message ?: e.toString())
                }
            }
            version++
        }
    }

    @Composable
    fun TrackRow(t: GpxTrack) {
        val start = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(t.creationDate)
        Cell(onClick = { select(t) }) {
            Column(Modifier.weight(1f).padding(start = 20.dp, top = 8.dp, bottom = 8.dp)) {
                Text(t.name ?: start, color = Kwi.colors.label, fontSize = 17.sp)
                Text(durationString(t), color = Kwi.colors.secondaryLabel, fontSize = 13.sp)
                Text(trackDetails(t), color = Kwi.colors.secondaryLabel, fontSize = 13.sp)
            }
            if (tracks.isUploaded(t)) {
                Text("✔", color = Kwi.colors.link, fontSize = 20.sp, modifier = Modifier.clickable { share(t) }.padding(16.dp))
            } else {
                Icon(Icons.Outlined.IosShare, tr("Share"), tint = Kwi.colors.link, modifier = Modifier.clickable { share(t) }.padding(14.dp).size(24.dp))
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        NavBar(tr("GPX Tracks"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("Configure")) }
            item {
                val days = tracks.expirationDays
                TextCell(
                    tr("Delete tracks after:"),
                    detail = if (days <= 0) tr("Never") else trf("%ld Days", days),
                    disclosure = true,
                ) {
                    nav.push { n ->
                        GpxExpirationPage(n, tracks.expirationDays) { pick ->
                            tracks.expirationDays = pick
                            if (pick > 0) tracks.trimTracksOlderThan(java.util.Date(System.currentTimeMillis() - pick * 24L * 3600 * 1000))
                            version++
                        }
                    }
                }
            }
            item {
                SwitchCell(tr("Collect in background:"), background) {
                    background = it
                    tracks.recordTracksInBackground = it
                }
            }
            item { SectionHeader(tr("Current Track")) }
            item {
                val active = tracks.activeTrack
                if (active == null) TextCell(tr("No active track")) else TrackRow(active)
            }
            item { SectionFooter(tr("A GPX Track records your path as you travel along a road or trail")) }
            item { SectionHeader(tr("Previous Tracks")) }
            items(tracks.savedTracks.toList(), key = { "${it.fileBaseName()}-${it.name}-$version" }) { t ->
                SwipeToClear(onClear = {
                    tracks.delete(t)
                    version++
                }) { TrackRow(t) }
            }
            item {
                Cell(onClick = { importGpx() }) {
                    Text(tr("Import GPX"), color = Kwi.colors.link, fontSize = 17.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp))
                }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}

@Composable
fun GpxExpirationPage(nav: NavStack, current: Int, completion: (Int) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Configure GPX Tracks"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionFooter(tr("GPX Tracks you record or download will be automatically deleted after:")) }
            item { SectionHeader(null) }
            items((0 until 100).toList()) { row ->
                val title = when (row) {
                    0 -> tr("Never")
                    1 -> tr("1 Day")
                    else -> trf("%ld Days", row)
                }
                Cell(onClick = {
                    completion(row)
                    nav.pop()
                }) {
                    Text(title, color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.weight(1f).padding(start = 20.dp, top = 10.dp, bottom = 10.dp))
                    if (row == current) Checkmark()
                }
            }
        }
    }
}
