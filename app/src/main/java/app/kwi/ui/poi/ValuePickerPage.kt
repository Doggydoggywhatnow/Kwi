// Port of POI/POIPresetValuePickerController.swift

package app.kwi.ui.poi

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.presets.PresetDisplayValue
import app.kwi.ui.BarButton
import app.kwi.ui.Cell
import app.kwi.ui.Checkmark
import app.kwi.ui.Icons
import app.kwi.ui.Kwi
import app.kwi.ui.NavBar
import app.kwi.ui.NavStack
import app.kwi.ui.SectionHeader
import app.kwi.util.tr

@Composable
fun ValuePickerPage(
    state: POIEditorState,
    nav: NavStack,
    title: String,
    key: String,
    presetValueList: List<PresetDisplayValue>,
    isMultiSelect: Boolean,
    onSetValue: (String) -> Unit,
) {
    val current = state.keyValueDict[key]
    val selected = remember {
        mutableStateListOf<String>().apply {
            if (current != null) {
                if (isMultiSelect) addAll(current.split(";").map { it.trim() }.filter { it.isNotEmpty() }) else add(current)
            }
        }
    }
    val px = with(LocalDensity.current) { 32.dp.roundToPx() }
    val images = remember(presetValueList) { presetValueList.associate { p -> p.tagValue to p.icon?.let { Icons.poiIcon(it, px) ?: Icons.image(it, px) } } }

    Column(Modifier.fillMaxSize()) {
        if (isMultiSelect) {
            NavBar(
                title,
                left = BarButton(tr("Cancel")) { nav.pop() },
                right = listOf(
                    BarButton(tr("Done"), bold = true) {
                        onSetValue(selected.joinToString(";"))
                        nav.pop()
                    },
                ),
            )
        } else {
            NavBar(title, onBack = { nav.pop() })
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            item { SectionHeader(null) }
            items(presetValueList, key = { it.tagValue }) { preset ->
                val name = preset.name.ifEmpty { preset.tagValue.replace("_", " ").split(" ").joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } }
                val isChecked = if (isMultiSelect) selected.contains(preset.tagValue) else current == preset.tagValue
                Cell(onClick = {
                    if (isMultiSelect) {
                        if (!selected.remove(preset.tagValue)) selected.add(preset.tagValue)
                    } else {
                        onSetValue(preset.tagValue)
                        nav.pop()
                    }
                }) {
                    val img = images[preset.tagValue]
                    if (images.values.any { it != null }) {
                        Box(Modifier.padding(start = 12.dp).height(32.dp)) {
                            img?.let { Image(it.asImageBitmap(), null) }
                        }
                    }
                    Column(Modifier.weight(1f).padding(start = 16.dp, top = 8.dp, bottom = 8.dp)) {
                        Text(name, color = Kwi.colors.label, fontSize = 17.sp)
                        val details = if (preset.name != "") preset.details else null
                        if (!details.isNullOrEmpty()) Text(details, color = Kwi.colors.secondaryLabel, fontSize = 13.sp)
                    }
                    if (isChecked) Checkmark()
                }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}
