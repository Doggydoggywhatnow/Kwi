// Port of Quests/QuestSolverController.swift

package app.kwi.ui.quests

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.markers.MapMarkerIgnoreReason
import app.kwi.markers.QuestMarker
import app.kwi.osm.OsmBaseObject
import app.kwi.presets.AppEnvironment
import app.kwi.presets.PresetDisplayForFeature
import app.kwi.presets.PresetDisplayKey
import app.kwi.presets.PresetsDatabase
import app.kwi.ui.AlertAction
import app.kwi.ui.BarButton
import app.kwi.ui.Cell
import app.kwi.ui.Checkmark
import app.kwi.ui.Icons
import app.kwi.ui.Kwi
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.ui.Modals
import app.kwi.ui.NavBar
import app.kwi.ui.SectionHeader
import app.kwi.ui.TextCell
import app.kwi.ui.poi.PresetValueField
import app.kwi.util.tr

fun presentQuestSolver(mainView: MainViewController, marker: QuestMarker, obj: OsmBaseObject) {
    Modals.present { dismiss -> QuestSolverPage(mainView, marker, obj, dismiss) }
}

@Composable
fun QuestSolverPage(mainView: MainViewController, marker: QuestMarker, obj: OsmBaseObject, dismiss: () -> Unit) {
    val quest = marker.quest
    val editKeys = quest.editKeys
    val focusManager = LocalFocusManager.current
    var presetVersion by remember { mutableIntStateOf(0) }
    val feature = remember {
        PresetsDatabase.shared.presetFeatureMatching(obj.tags, null, AppEnvironment.currentRegion, includeNSI = false, withPresetKey = editKeys.firstOrNull())
    }
    val presetKeys: List<PresetDisplayKey?> = remember(presetVersion) {
        val presets = PresetDisplayForFeature(feature, obj.tags, obj.geometry()) { presetVersion++ }
        val all = presets.allPresetKeys()
        editKeys.map { k -> all.firstOrNull { it.tagKey == k } }
    }
    // typed text and selected preset value for each key
    val typed = remember { mutableStateMapOf<String, String>().apply { for (k in editKeys) obj.tags[k]?.let { put(k, it) } } }
    val selected = remember { mutableStateMapOf<String, String>() }
    var canSave by remember { mutableStateOf(false) }

    fun cancel() {
        dismiss()
        mainView.mapView.unselectAll()
        mainView.updateMapMarkers(including0 = app.kwi.markers.MapMarkerDatabase.Set.quest)
    }

    fun save() {
        focusManager.clearFocus()
        val tags = HashMap(mainView.mapView.selectedPrimary?.tags ?: return)
        for (k in editKeys) {
            val t = typed[k]
            val s = selected[k]
            if (s != null) tags[k] = s else if (!t.isNullOrEmpty()) tags[k] = t
        }
        mainView.mapView.setTagsForCurrentObject(tags)
        dismiss()
        mainView.updateMapMarkers(including0 = app.kwi.markers.MapMarkerDatabase.Set.quest)
    }

    fun openTagEditor() {
        if (canSave) {
            MessageDisplay.presentAlert(
                tr("Save or discard your changes"), null,
                listOf(
                    AlertAction(tr("Save")) {
                        save()
                        mainView.presentTagEditor()
                    },
                    AlertAction(tr("Discard")) {
                        dismiss()
                        mainView.presentTagEditor()
                    },
                    AlertAction(tr("Cancel"), AlertAction.Style.cancel),
                ),
            )
            return
        }
        dismiss()
        mainView.presentTagEditor()
    }

    val px = with(LocalDensity.current) { 40.dp.roundToPx() }

    Column(Modifier.fillMaxSize()) {
        NavBar(
            tr("Quest"),
            left = BarButton(tr("Cancel")) { cancel() },
            right = listOf(BarButton(tr("Save"), enabled = canSave, bold = true) { save() }),
        )
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(null) }
            item {
                Cell {
                    Text(
                        obj.friendlyDescription(),
                        color = Kwi.colors.label,
                        fontSize = 22.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                }
            }
            item {
                Cell { Text(quest.title, color = Kwi.colors.label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(20.dp, 10.dp)) }
            }
            editKeys.forEachIndexed { i, key ->
                val presetKey = presetKeys.getOrNull(i)
                item { SectionHeader(key) }
                val values = presetKey?.presetValues
                val showList = values != null && values.size >= 2 && !presetKey.isYesNo()
                if (showList) {
                    for (pv in values!!) {
                        item {
                            val isSel = selected[key] == pv.tagValue || (selected[key] == null && typed[key] == pv.tagValue && obj.tags[key] == pv.tagValue)
                            Cell(onClick = {
                                if (selected[key] == pv.tagValue) selected.remove(key) else selected[key] = pv.tagValue
                                canSave = selected.isNotEmpty()
                            }) {
                                val icon = pv.icon?.let { Icons.poiIcon(it, px) }
                                if (icon != null) {
                                    Box(Modifier.padding(start = 12.dp).size(40.dp)) {
                                        Image(icon.asImageBitmap(), null, colorFilter = ColorFilter.tint(Kwi.colors.label))
                                    }
                                }
                                Text(pv.name, color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.weight(1f).padding(start = 20.dp, top = 10.dp, bottom = 10.dp))
                                if (isSel) Checkmark()
                            }
                        }
                    }
                }
                item {
                    Cell {
                        PresetValueField(
                            key = key,
                            presetKey = presetKey,
                            value = typed[key] ?: "",
                            tags = obj.tags,
                            allPresetKeys = presetKeys.filterNotNull(),
                            mapTagValues = { mainView.mapView.mapData.tagValues(it) },
                            onEditing = { v ->
                                typed[key] = v
                                selected.remove(key)
                                canSave = quest.accepts(v)
                            },
                            onCommit = { v ->
                                typed[key] = v
                                canSave = quest.accepts(v) || selected.isNotEmpty()
                            },
                            displayPretty = false,
                            modifier = Modifier.weight(1f).padding(start = 20.dp, end = 8.dp),
                        )
                    }
                }
            }
            item { SectionHeader(null) }
            item {
                TextCell(tr("Ignore"), titleColor = Kwi.colors.link) {
                    MessageDisplay.presentActionSheet(
                        null, null,
                        listOf(
                            AlertAction(tr("Ignore")) {
                                marker.ignorable?.ignore(marker, MapMarkerIgnoreReason.userRequest)
                                cancel()
                            },
                            AlertAction(tr("Ignore this session")) {
                                marker.ignorable?.ignore(marker, MapMarkerIgnoreReason.userRequestUntil(System.currentTimeMillis() + 3600_000))
                                cancel()
                            },
                            AlertAction(tr("Cancel"), AlertAction.Style.cancel),
                        ),
                    )
                }
            }
            item { TextCell(tr("Open Tag Editor"), titleColor = Kwi.colors.link) { openTagEditor() } }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}
