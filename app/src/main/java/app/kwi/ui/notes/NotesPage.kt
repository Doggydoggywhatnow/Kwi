// Port of Notes/NotesTableViewController.swift

package app.kwi.ui.notes

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.map.MapViewOverlays
import app.kwi.markers.MapMarkerDatabase
import app.kwi.markers.OsmNoteMarker
import app.kwi.osm.OSM_SERVER
import app.kwi.osm.OsmNote
import app.kwi.ui.AlertAction
import app.kwi.ui.BarButton
import app.kwi.ui.Cell
import app.kwi.ui.Kwi
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.ui.Modals
import app.kwi.ui.NavBar
import app.kwi.ui.SectionHeader
import app.kwi.ui.TextCell
import app.kwi.ui.poi.ValueFieldHooks
import app.kwi.util.tr
import app.kwi.util.trf
import kotlinx.coroutines.launch

fun presentNote(mainView: MainViewController, note: OsmNoteMarker) {
    Modals.present { dismiss -> NotesPage(mainView, note, dismiss) }
}

@Composable
fun NotesPage(mainView: MainViewController, initial: OsmNoteMarker, dismiss: () -> Unit) {
    var note by remember { mutableStateOf(initial) }
    var newComment by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val hasComments = note.comments.isNotEmpty()

    fun share() {
        val url = OSM_SERVER.serverURL + "note/${note.noteId}"
        val activity = MessageDisplay.activity ?: return
        activity.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }, null))
    }

    fun submit(resolves: Boolean) {
        focusManager.clearFocus()
        val text = newComment.trim()
        busy = true
        mainView.viewState.overlayMask = mainView.viewState.overlayMask or MapViewOverlays.NOTES
        mainView.updateMapMarkers(including0 = MapMarkerDatabase.Set.notes)
        scope.launch {
            try {
                note = mainView.mapMarkersView.upload(note, if (resolves) OsmNote.UploadAction.close else OsmNote.UploadAction.comment, text)
                mainView.mapMarkersView.removeMarkers { (it as? OsmNoteMarker)?.shouldHide() ?: false }
                mainView.mapMarkersView.updateMapMarkerButtonPositions()
                busy = false
                dismiss()
            } catch (e: Exception) {
                busy = false
                MessageDisplay.presentAlert(tr("Error"), e.message ?: e.toString(), listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)))
            }
        }
    }

    fun directions() {
        val activity = MessageDisplay.activity ?: return
        val uri = Uri.parse("google.navigation:q=${note.latLon.lat},${note.latLon.lon}")
        val intent = Intent(Intent.ACTION_VIEW, uri)
        try {
            activity.startActivity(intent)
        } catch (_: Exception) {
            activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${note.latLon.lat},${note.latLon.lon}?q=${note.latLon.lat},${note.latLon.lon}(OSM Note)")))
        }
    }

    Column(Modifier.fillMaxSize()) {
        NavBar(
            if (note.noteId != 0L) trf("Note #%@", note.noteId.toString()) else tr("Note"),
            left = BarButton(tr("Cancel"), enabled = !busy) { dismiss() },
            right = listOf(BarButton(tr("Share"), enabled = hasComments) { share() }),
        )
        LazyColumn(Modifier.weight(1f).imePadding()) {
            if (hasComments) {
                item { SectionHeader(tr("Note History")) }
                items(note.comments) { c ->
                    val anonymous = c.user == ""
                    Cell {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(c.date, color = Kwi.colors.secondaryLabel, fontSize = 13.sp)
                                Text(
                                    if (anonymous) "anonymous" else c.user,
                                    color = if (anonymous) Kwi.colors.secondaryLabel else Kwi.colors.link,
                                    fontSize = 13.sp,
                                    modifier = Modifier.clickable(enabled = !anonymous) {
                                        ValueFieldHooks.openUrl(OSM_SERVER.serverURL + "user/" + Uri.encode(c.user))
                                    },
                                )
                                Text(c.action, color = Kwi.colors.secondaryLabel, fontSize = 13.sp)
                            }
                            if (c.text.isNotEmpty()) {
                                Text(
                                    c.text,
                                    color = Kwi.colors.label,
                                    fontSize = 16.sp,
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(5.dp)).border(1.dp, Kwi.colors.label, RoundedCornerShape(5.dp)).padding(6.dp),
                                )
                            }
                        }
                    }
                }
            }
            item { SectionHeader(tr("Update")) }
            item {
                Cell {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("New comment:"), color = Kwi.colors.label, fontSize = 15.sp)
                        BasicTextField(
                            value = newComment,
                            onValueChange = { newComment = it },
                            textStyle = TextStyle(color = Kwi.colors.label, fontSize = 16.sp),
                            cursorBrush = SolidColor(Kwi.colors.link),
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 90.dp)
                                .clip(RoundedCornerShape(5.dp))
                                .border(1.dp, Kwi.colors.label, RoundedCornerShape(5.dp))
                                .background(Kwi.colors.cellBackground)
                                .padding(6.dp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            val canComment = !busy && (!hasComments || newComment.trim().isNotEmpty())
                            Text(
                                tr("Comment"),
                                color = if (canComment) Kwi.colors.link else Kwi.colors.tertiaryLabel,
                                fontSize = 17.sp,
                                modifier = Modifier.clickable(enabled = canComment) { submit(false) }.padding(vertical = 6.dp),
                            )
                            if (hasComments) {
                                Text(
                                    tr("Comment & Resolve"),
                                    color = if (!busy) Kwi.colors.link else Kwi.colors.tertiaryLabel,
                                    fontSize = 17.sp,
                                    modifier = Modifier.clickable(enabled = !busy) { submit(true) }.padding(vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
            item { TextCell(tr("Get Directions"), titleColor = Kwi.colors.link) { directions() } }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(80.dp)) }
        }
    }
}
