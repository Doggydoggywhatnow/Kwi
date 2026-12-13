// Port of POI/CustomFeatureListViewController.swift, CustomFeatureController.swift,
// CustomFieldListViewController.swift and CustomFieldController.swift

package app.kwi.ui.poi

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.osm.GEOMETRY
import app.kwi.presets.AppEnvironment
import app.kwi.presets.Autocorrect
import app.kwi.presets.Capitalize
import app.kwi.presets.CustomFeature
import app.kwi.presets.CustomFeatureList
import app.kwi.presets.KeyboardType
import app.kwi.presets.PresetDisplayKeyUserDefined
import app.kwi.presets.PresetDisplayValue
import app.kwi.presets.PresetField
import app.kwi.presets.PresetKeyUserDefinedList
import app.kwi.presets.PresetsDatabase
import app.kwi.ui.BarButton
import app.kwi.ui.Cell
import app.kwi.ui.Disclosure
import app.kwi.ui.Kwi
import app.kwi.ui.NavBar
import app.kwi.ui.NavStack
import app.kwi.ui.SectionFooter
import app.kwi.ui.SectionHeader
import app.kwi.ui.SwitchCell
import app.kwi.ui.TextCell
import app.kwi.util.tr
import java.util.UUID

@Composable
fun PlainTextField(
    text: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
) {
    BasicTextField(
        value = text,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(color = Kwi.colors.label, fontSize = 17.sp),
        cursorBrush = SolidColor(Kwi.colors.link),
        keyboardOptions = KeyboardOptions(capitalization = capitalization, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        modifier = modifier.padding(vertical = 11.dp),
        decorationBox = { inner ->
            Box {
                if (text.isEmpty()) Text(placeholder, color = Kwi.colors.placeholder, fontSize = 17.sp, maxLines = 1)
                inner()
            }
        },
    )
}

@Composable
private fun LabeledField(label: String, text: String, placeholder: String, capitalization: KeyboardCapitalization = KeyboardCapitalization.None, onChange: (String) -> Unit) {
    Cell {
        Text(label, color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.padding(start = 20.dp).width(110.dp))
        PlainTextField(text, onChange, placeholder, Modifier.weight(1f).padding(end = 16.dp), capitalization)
    }
}

@Composable
fun CustomFeatureListPage(nav: NavStack) {
    val features = remember { CustomFeatureList.restore() ?: CustomFeatureList() }
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        onDispose {
            features.save()
            PresetsDatabase.shared.insertCustomFeatures(features.list)
        }
    }
    @Suppress("UNUSED_EXPRESSION")
    version
    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Custom Features"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item {
                SectionFooter(
                    tr("Define your own custom features with unique tag combinations to quickly add special types of objects. These can be searched for in Common Tags."),
                )
            }
            item { SectionHeader(null) }
            itemsIndexed(features.list.toList(), key = { i, f -> "$i-${f.featureID}-$version" }) { index, f ->
                SwipeToClear(onClear = {
                    features.removeFeatureAtIndex(index)
                    version++
                }) {
                    TextCell(f.localizedName, disclosure = true) {
                        nav.push { n ->
                            CustomFeaturePage(n, f) { newFeature ->
                                features.removeFeatureAtIndex(index)
                                features.addFeature(newFeature, index)
                                version++
                            }
                        }
                    }
                }
            }
            item {
                TextCell(tr("Add New"), titleColor = Kwi.colors.link, disclosure = true) {
                    nav.push { n ->
                        CustomFeaturePage(n, null) { newFeature ->
                            features.addFeature(newFeature, features.list.size)
                            version++
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CustomFeaturePage(nav: NavStack, feature: CustomFeature?, completion: (CustomFeature) -> Unit) {
    val featureID = remember { feature?.featureID ?: ("user-" + UUID.randomUUID().toString().uppercase()) }
    var name by remember { mutableStateOf(feature?.localizedName ?: "") }
    val geom = remember { mutableStateListOf<GEOMETRY>().apply { addAll(feature?.geometry ?: listOf(GEOMETRY.POINT)) } }
    val tagFields = remember {
        mutableStateListOf<String>().apply {
            val tags = feature?.tags?.entries?.toList() ?: emptyList()
            for (i in 0 until 7) {
                add(tags.getOrNull(i)?.key ?: "")
                add(tags.getOrNull(i)?.value ?: "")
            }
        }
    }
    fun tags(): Map<String, String> {
        val d = LinkedHashMap<String, String>()
        for (i in 0 until 7) {
            val k = tagFields[2 * i].trim()
            val v = tagFields[2 * i + 1].trim()
            if (k.isNotEmpty() && v.isNotEmpty()) d[k] = v
        }
        return d
    }
    val tags = tags()
    val enabled = name.trim().isNotEmpty() && geom.isNotEmpty() && tags.isNotEmpty()
    val implied = geom.firstOrNull()?.let {
        PresetsDatabase.shared.presetFeatureMatching(tags, it, AppEnvironment.currentRegion, includeNSI = false)
    }?.takeIf { it.tags.isNotEmpty() }

    Column(Modifier.fillMaxSize()) {
        NavBar(
            tr("Custom Feature"),
            left = BarButton(tr("Cancel")) { nav.pop() },
            right = listOf(
                BarButton(tr("Done"), enabled = enabled, bold = true) {
                    completion(CustomFeature(featureID, name.trim(), geom.toList(), tags))
                    nav.pop()
                },
            ),
        )
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(null) }
            item { LabeledField(tr("Name"), name, "Oak Tree", KeyboardCapitalization.Words) { name = it } }
            item {
                Cell {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((g, label) in listOf(GEOMETRY.POINT to "Point", GEOMETRY.LINE to "Line", GEOMETRY.AREA to "Area", GEOMETRY.VERTEX to "Vertex")) {
                            val on = geom.contains(g)
                            Text(
                                tr(label),
                                color = if (on) androidx.compose.ui.graphics.Color.White else Kwi.colors.link,
                                fontSize = 15.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (on) Kwi.colors.link else Kwi.colors.groupedBackground)
                                    .clickable { if (on) geom.remove(g) else geom.add(g) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
            item {
                Cell {
                    Text(tr("Feature type:"), color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.padding(start = 20.dp, end = 8.dp))
                    Text(
                        implied?.localizedName ?: tr("No match"),
                        color = if (implied != null) Kwi.colors.label else Kwi.colors.secondaryLabel,
                        fontSize = 17.sp,
                    )
                }
            }
            item { SectionHeader(tr("Feature Tags")) }
            val placeholders = listOf("natural" to "tree", "genus" to "Quercus", "genus:en" to "Oak", "leaf_type" to "broadleaved")
            for (i in 0 until 7) {
                item {
                    Cell {
                        val ph = placeholders.getOrNull(i) ?: ("key" to "value")
                        PlainTextField(tagFields[2 * i], { tagFields[2 * i] = it }, ph.first, Modifier.weight(1f).padding(start = 20.dp))
                        PlainTextField(tagFields[2 * i + 1], { tagFields[2 * i + 1] = it }, ph.second, Modifier.weight(1f).padding(end = 16.dp))
                    }
                }
            }
            item { SectionFooter(tr("Tags to add when selecting this feature.")) }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}

@Composable
fun CustomFieldListPage(nav: NavStack) {
    val fields = PresetKeyUserDefinedList.shared
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) { onDispose { fields.save() } }
    @Suppress("UNUSED_EXPRESSION")
    version
    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Custom Fields"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item {
                SectionFooter(tr("You can define custom fields for presets. A field is a single key/value pair associated with a feature."))
            }
            item { SectionHeader(null) }
            itemsIndexed(fields.list.toList(), key = { i, f -> "$i-${f.tagKey}-$version" }) { index, f ->
                SwipeToClear(onClear = {
                    fields.removePresetAtIndex(index)
                    version++
                }) {
                    TextCell(f.name, disclosure = true) {
                        nav.push { n ->
                            CustomFieldPage(n, f) { p ->
                                fields.removePresetAtIndex(index)
                                fields.addPreset(p, index)
                                version++
                            }
                        }
                    }
                }
            }
            item {
                TextCell(tr("Add New"), titleColor = Kwi.colors.link, disclosure = true) {
                    nav.push { n ->
                        CustomFieldPage(n, null) { p ->
                            fields.addPreset(p, fields.list.size)
                            version++
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CustomFieldPage(nav: NavStack, field: PresetDisplayKeyUserDefined?, completion: (PresetDisplayKeyUserDefined) -> Unit) {
    var name by remember { mutableStateOf(field?.name ?: "") }
    var appliesToKey by remember { mutableStateOf(field?.appliesToKey ?: "") }
    var appliesToValue by remember { mutableStateOf(field?.appliesToValue ?: "") }
    var key by remember { mutableStateOf(field?.tagKey ?: "") }
    var semi by remember { mutableStateOf(field?.type == PresetField.FieldType.semiCombo) }
    val values = remember {
        mutableStateListOf<String>().apply { for (i in 0 until 12) add(field?.presetValues?.getOrNull(i)?.tagValue ?: "") }
    }
    val enabled = name.isNotEmpty() && key.isNotEmpty()

    fun done() {
        val n = name.trim()
        val k = key.trim()
        if (n.isEmpty() || k.isEmpty()) return
        val presetValues = values.map { it.trim() }.filter { it != "" }.map { PresetDisplayValue(null, null, null, it) }
        val type = when {
            presetValues.isEmpty() -> PresetField.FieldType.text
            presetValues.size >= 2 && semi -> PresetField.FieldType.semiCombo
            else -> PresetField.FieldType.combo
        }
        completion(
            PresetDisplayKeyUserDefined(
                appliesToKey.trim(), appliesToValue.trim(), n, type, k, null,
                KeyboardType.default, Capitalize.none, Autocorrect.no, presetValues,
            ),
        )
        nav.pop()
    }

    Column(Modifier.fillMaxSize()) {
        NavBar(
            tr("Custom Field"),
            left = BarButton(tr("Cancel")) { nav.pop() },
            right = listOf(BarButton(tr("Done"), enabled = enabled, bold = true) { done() }),
        )
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("Field Name")) }
            item { LabeledField(tr("Name"), name, "Dogs Allowed", KeyboardCapitalization.Words) { name = it } }
            item { SectionHeader(tr("Applies To")) }
            item { LabeledField(tr("Key"), appliesToKey, "leisure") { appliesToKey = it } }
            item { LabeledField(tr("Value"), appliesToValue, "park") { appliesToValue = it } }
            item {
                SectionFooter(tr("The preset will be available when editing objects matching this key/value combination. Leave either blank for wildcard."))
            }
            item { SectionHeader(tr("Preset Key")) }
            item { LabeledField(tr("Key"), key, "dog") { key = it } }
            item { SwitchCell(tr("Uses semi-colon seperated values (e.g. pizza;kebab for cuisine)"), semi) { semi = it } }
            item { SectionHeader(tr("Preset values")) }
            val placeholders = listOf("yes", "no", "designated", "clean", "leashed")
            for (i in 0 until 12) {
                item { LabeledField(tr("Value ${i + 1}"), values[i], placeholders.getOrNull(i) ?: "") { values[i] = it } }
            }
            item { SectionFooter(tr("The possible values for the preset")) }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
    @Suppress("UNUSED_EXPRESSION")
    Alignment.Center
}
