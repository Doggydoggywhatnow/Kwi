// Port of POI/POIAllTagsViewController.swift

package app.kwi.ui.poi

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmRelation
import app.kwi.osm.OsmWay
import app.kwi.ui.BarButton
import app.kwi.ui.Cell
import app.kwi.ui.Disclosure
import app.kwi.ui.Kwi
import app.kwi.ui.NavBar
import app.kwi.ui.NavStack
import app.kwi.ui.SectionFooter
import app.kwi.ui.SectionHeader
import app.kwi.util.tr

@Composable
fun AllTagsPage(state: POIEditorState, nav: NavStack, dismiss: () -> Unit) {
    @Suppress("UNUSED_VARIABLE")
    val version = state.version
    val focusManager = LocalFocusManager.current
    val firstKeyFocus = remember { FocusRequester() }

    // Rebuilds the rows from the tags plus placeholder rows for the current feature's fields
    fun withRecommendations(rows: List<Pair<String, String>>): List<Pair<String, String>> {
        val list = rows.filter { it.first != "" && it.second != "" }.toMutableList()
        list.add(Pair("", ""))
        val newKeys = state.allPresetKeys.map { it.tagKey }.filter { it != "" }.toSet() - rows.map { it.first }.toSet()
        for (k in newKeys.sorted()) list.add(Pair(k, ""))
        return list
    }

    var rows by remember(state) {
        mutableStateOf(withRecommendations(sortedTagList(state.keyValueDict.map { Pair(it.key, it.value) })))
    }
    // reload if the tags were changed elsewhere (e.g. the feature picker)
    var lastDict by remember(state) { mutableStateOf(state.keyValueDict) }
    if (state.keyValueDict != lastDict && state.keyValueDict != keyValueDictionary(rows)) {
        lastDict = state.keyValueDict
        rows = withRecommendations(sortedTagList(state.keyValueDict.map { Pair(it.key, it.value) }))
    }
    var editingDirty by remember { mutableStateOf(false) }

    fun saveState() {
        val dict = keyValueDictionary(rows)
        lastDict = dict
        state.setTags(dict)
    }

    val sel = state.selection
    val title = when (sel) {
        is OsmNode -> tr("Node Tags")
        is OsmWay -> tr("Way Tags")
        is OsmRelation -> {
            val type = state.keyValueDict["type"]
            if (!type.isNullOrEmpty()) {
                type.replace("_", " ").split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } + " Tags"
            } else {
                tr("Relation Tags")
            }
        }
        else -> tr("All Tags")
    }
    val changed = editingDirty || state.isTagDictChanged()

    Column(Modifier.fillMaxSize()) {
        NavBar(
            title,
            left = BarButton(tr("Cancel")) {
                focusManager.clearFocus()
                dismiss()
            },
            right = listOf(
                BarButton(tr("Done"), enabled = changed, bold = true) {
                    focusManager.clearFocus()
                    saveState()
                    dismiss()
                    state.commitChanges()
                },
            ),
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            item(key = "tags-header") {
                SectionHeader(state.currentFeature?.localizedName ?: "TAGS") {
                    Icon(
                        Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        tr("POI Type"),
                        tint = Kwi.colors.link,
                        modifier = Modifier
                            .clickable { nav.push { n -> FeaturePickerPage(state, n, null) } }
                            .padding(4.dp)
                            .size(26.dp),
                    )
                }
            }
            itemsIndexed(rows, key = { i, kv -> "t$i-${kv.first}-${kv.second}" }) { index, kv ->
                SwipeToClear(
                    enabled = kv.first != "" || kv.second != "",
                    onClear = {
                        rows = rows.toMutableList().also { it.removeAt(index) }
                        saveState()
                    },
                ) {
                    KeyValueRow(
                        initialKey = kv.first,
                        initialValue = kv.second,
                        state = state,
                        allPresetKeys = state.allPresetKeys,
                        tagsForField = keyValueDictionary(rows),
                        keyFocus = if (index == 0) firstKeyFocus else null,
                        onEditingChanged = { editingDirty = true },
                        onEditingEnded = { _, k, v ->
                            rows = keyValueRowsAfterEdit(rows, index, Pair(k, v))
                            editingDirty = false
                            saveState()
                        },
                    )
                }
            }
            val relations = state.relationList
            if (relations.isNotEmpty()) {
                item(key = "rel-header") { SectionHeader(tr("Relations")) }
                itemsIndexed(relations, key = { i, r -> "r$i-${r.ident}" }) { _, relation ->
                    Cell(onClick = { state.switchSelection(relation, keyValueDictionary(rows)) }) {
                        Text("${relation.ident}", color = Kwi.colors.secondaryLabel, fontSize = 17.sp, modifier = Modifier.padding(start = 20.dp, end = 10.dp))
                        Text(relation.friendlyDescription(), color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
                        Disclosure()
                    }
                }
            }
            val relation = sel as? OsmRelation
            if (relation != null) {
                item(key = "mem-header") { SectionHeader(tr("Members")) }
                itemsIndexed(relation.members, key = { i, m -> "m$i-${m.ref}" }) { _, member ->
                    val obj = member.obj
                    val memberName = obj?.friendlyDescriptionWithDetails() ?: "${member.type.string} ${member.ref}"
                    Cell(onClick = if (obj != null) ({ state.switchSelection(obj, keyValueDictionary(rows)) }) else null) {
                        Text(member.role ?: "", color = Kwi.colors.secondaryLabel, fontSize = 17.sp, modifier = Modifier.padding(start = 20.dp, end = 10.dp))
                        Text(memberName, color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
                        if (obj != null) Disclosure()
                    }
                }
                item(key = "mem-footer") {
                    SectionFooter(tr("You can navigate to a relation member only if it is already downloaded.\nThese members are marked with '>'."))
                }
            }
            item(key = "bottom") { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
    LaunchedEffect(Unit) {
        if (state.selection == null && rows.firstOrNull()?.let { it.first == "" && it.second == "" } == true) {
            try {
                firstKeyFocus.requestFocus()
            } catch (_: Exception) {
            }
        }
    }
    @Suppress("UNUSED_EXPRESSION")
    Alignment.Center
}
