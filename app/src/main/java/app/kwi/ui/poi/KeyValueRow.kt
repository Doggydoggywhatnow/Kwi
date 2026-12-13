// Port of POI/KeyValueTableCell.swift

package app.kwi.ui.poi

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.presets.PresetDisplayKey
import app.kwi.ui.Cell
import app.kwi.ui.IsSetGutter
import app.kwi.ui.Kwi
import app.kwi.util.WikiPage
import app.kwi.util.tr

@Composable
fun KeyValueRow(
    initialKey: String,
    initialValue: String,
    state: POIEditorState,
    allPresetKeys: List<PresetDisplayKey>,
    tagsForField: Map<String, String>,
    onEditingEnded: (oldKey: String, key: String, value: String) -> Unit,
    onEditingChanged: () -> Unit = {},
    keyFocus: FocusRequester? = null,
) {
    var key by remember(initialKey, initialValue) { mutableStateOf(initialKey) }
    var value by remember(initialKey, initialValue) { mutableStateOf(initialValue) }
    var priorKey by remember(initialKey, initialValue) { mutableStateOf(initialKey) }
    var infoBusy by remember { mutableStateOf(false) }
    val presetKey = allPresetKeys.firstOrNull { it.tagKey == key && key != "" }

    Cell {
        IsSetGutter(POIEditorState.isSetColor(key.trim(), value.trim()))
        AutocompleteTextField(
            text = key,
            onTextChange = {
                key = it
                onEditingChanged()
            },
            onCommit = {
                val k = it.trim()
                key = k
                onEditingEnded(priorKey, k, value.trim())
                priorKey = k
            },
            placeholder = tr("key"),
            completions = { state.allAutocompleteTagKeys },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Next),
            focusRequester = keyFocus,
            onFocus = { priorKey = key },
            modifier = Modifier.weight(0.45f).padding(start = 8.dp),
        )
        Box(Modifier.width(8.dp))
        PresetValueField(
            key = key,
            presetKey = presetKey,
            value = value,
            tags = tagsForField,
            allPresetKeys = allPresetKeys,
            mapTagValues = { state.mapView.mapData.tagValues(it) },
            onEditing = {
                value = it
                onEditingChanged()
            },
            onCommit = { v ->
                value = v
                onEditingEnded(priorKey, key.trim(), v)
                priorKey = key.trim()
            },
            displayPretty = false,
            placeholder = tr("value"),
            modifier = Modifier.weight(0.55f),
        )
        Box(
            Modifier
                .clickable(enabled = key != "" && !infoBusy) {
                    infoBusy = true
                    WikiPage.shared.pressed(key, value, state.geometry, ValueFieldHooks.openUrl) { infoBusy = false }
                }
                .padding(horizontal = 10.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (infoBusy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Text("ⓘ", color = if (key != "") Kwi.colors.link else Kwi.colors.tertiaryLabel, fontSize = 20.sp)
            }
        }
    }
}

/** Port of KeyValueTableSection.keyValueEditingEnded(): returns the updated list of rows */
fun keyValueRowsAfterEdit(tags: List<Pair<String, String>>, row: Int, kv: Pair<String, String>): List<Pair<String, String>> {
    if (row >= tags.size) return tags
    val list = tags.toMutableList()
    list[row] = kv
    if (kv.first != "" && kv.second != "") {
        // move the edited row up
        var index = (0 until row).firstOrNull { list[it].first == "" || list[it].second == "" } ?: row
        if (index < row) {
            list.removeAt(row)
            list.add(index, kv)
        }
        // if we created a row that duplicates a key elsewhere then delete the other row
        while (true) {
            val i = list.indices.firstOrNull { it != index && list[it].first == kv.first } ?: break
            list.removeAt(i)
            if (i < index) index -= 1
        }
    } else if (kv.first.isNotEmpty() || kv.second.isNotEmpty()) {
        // ensure there's a blank line either elsewhere, or create one below us
        if (list.none { it.first.isEmpty() && it.second.isEmpty() }) list.add(row + 1, Pair("", ""))
    }
    return list
}

fun keyValueDictionary(tags: List<Pair<String, String>>): Map<String, String> {
    val dict = LinkedHashMap<String, String>()
    for ((k, v) in tags) {
        val key = k.trim()
        val value = v.trim()
        if (key.isNotEmpty() && value.isNotEmpty()) dict[key] = value
    }
    return dict
}
