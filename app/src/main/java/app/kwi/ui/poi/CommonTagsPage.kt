// Port of POI/POICommonTagsViewController.swift

package app.kwi.ui.poi

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.osm.OsmTags
import app.kwi.presets.PresetDisplayGroup
import app.kwi.presets.PresetDisplayKey
import app.kwi.presets.PresetField
import app.kwi.presets.PresetKeyOrGroup
import app.kwi.presets.nsiLogo
import app.kwi.ui.BarButton
import app.kwi.ui.Cell
import app.kwi.ui.Disclosure
import app.kwi.ui.Icons
import app.kwi.ui.IsSetGutter
import app.kwi.ui.Kwi
import app.kwi.ui.NavBar
import app.kwi.ui.NavStack
import app.kwi.ui.SectionHeader
import app.kwi.ui.TextCell
import app.kwi.util.tr

/** Compute the ":both" key for a group like sidewalk:left/sidewalk:right */
fun bothKeyFor(group: PresetDisplayGroup): String? {
    val allKeys = group.presetKeys.mapNotNull { (it as? PresetKeyOrGroup.Key)?.key?.tagKey }
    val split = allKeys.map { it.split(":") }
    val count = split.firstOrNull()?.size ?: 0
    if (split.size < 2 || !split.all { it.size == count }) return null
    return (0 until count).joinToString(":") { i ->
        val values = split.map { it[i] }
        if (values.drop(1).all { it == values.first() }) values.first() else "both"
    }
}

class CommonTagsLogic(val state: POIEditorState) {
    fun updateTagDictLow(value: String, key: String) {
        if (key == "") return
        state.setFeatureKey(key, value)
    }

    /** Update all values associated with a group that supports :both */
    private fun setBothValues(group: PresetDisplayGroup, presetKey: PresetDisplayKey, value: String): Boolean {
        if (!group.usesBoth) return false
        val bothKey = bothKeyFor(group) ?: return false
        val tagDict = state.keyValueDict
        val keys = group.presetKeys.mapNotNull { (it as? PresetKeyOrGroup.Key)?.key }
        val allSameValue = group.presetKeys.all {
            val k = (it as? PresetKeyOrGroup.Key)?.key ?: return@all false
            k === presetKey || (tagDict[k.tagKey] ?: tagDict[bothKey]) == value
        }
        if (allSameValue) {
            for (k in keys) updateTagDictLow("", k.tagKey)
            updateTagDictLow(value, bothKey)
        } else {
            updateTagDictLow("", bothKey)
            tagDict[bothKey]?.let { bothValue -> for (k in keys) updateTagDictLow(bothValue, k.tagKey) }
            updateTagDictLow(value, presetKey.tagKey)
        }
        return true
    }

    fun updateTagDict(value: String, key: String, group: PresetDisplayGroup?, presetKey: PresetDisplayKey?) {
        if (group != null && presetKey != null && setBothValues(group, presetKey, value)) return
        updateTagDictLow(value, key)
    }

    /** Tags not covered by the presets */
    fun extraTags(): List<Pair<String, String>> {
        val all = state.presetDisplay.allPresetKeys().map { it.tagKey }.toMutableList()
        val feature = state.currentFeature
        if (feature != null && all.firstOrNull() == "") {
            all.removeAt(0)
            all.addAll(feature.addTags.keys)
        }
        val dict = state.keyValueDict
        val extraKeys = dict.keys.filter { !all.contains(it) }
        return sortedTagList(extraKeys.map { Pair(it, dict[it]!!) })
    }
}

/** Sort tags alphabetically, with tiger: and gnis: tags last, followed by a blank row */
fun sortedTagList(values: List<Pair<String, String>>): List<Pair<String, String>> {
    val sorted = values.sortedWith { a, b ->
        val t1 = a.first.startsWith("tiger:") || a.first.startsWith("gnis:")
        val t2 = b.first.startsWith("tiger:") || b.first.startsWith("gnis:")
        if (t1 == t2) a.first.compareTo(b.first) else if (t1) 1 else -1
    }
    return sorted + Pair("", "")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeToClear(enabled: Boolean = true, onClear: () -> Unit, content: @Composable () -> Unit) {
    if (!enabled) {
        content()
        return
    }
    val swipe = rememberSwipeToDismissBoxState(
        confirmValueChange = {
            if (it == SwipeToDismissBoxValue.EndToStart) onClear()
            false
        },
    )
    SwipeToDismissBox(
        state = swipe,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(Modifier.fillMaxSize().background(Kwi.colors.red), contentAlignment = Alignment.CenterEnd) {
                Text(tr("Delete"), color = Color.White, modifier = Modifier.padding(end = 20.dp), fontSize = 17.sp)
            }
        },
    ) { content() }
}

@Composable
fun FeatureIcon(feature: app.kwi.presets.PresetFeature?, sizeDp: Int = 40) {
    val px = with(LocalDensity.current) { sizeDp.dp.roundToPx() }
    var logoVersion by remember { mutableIntStateOf(0) }
    val logo = remember(feature, logoVersion) { feature?.nsiLogo { logoVersion++ } }
    val icon = remember(feature) { feature?.iconName?.let { Icons.poiIcon(it, px) } }
    when {
        logo != null -> Image(logo.asImageBitmap(), null, modifier = Modifier.size(sizeDp.dp))
        icon != null -> Image(icon.asImageBitmap(), null, modifier = Modifier.size(sizeDp.dp), colorFilter = ColorFilter.tint(Kwi.colors.label))
    }
}

@Composable
fun CommonTagsPage(
    state: POIEditorState,
    nav: NavStack,
    dismiss: () -> Unit,
    drillDownGroup: PresetDisplayGroup? = null,
) {
    @Suppress("UNUSED_VARIABLE")
    val version = state.version
    val logic = remember(state) { CommonTagsLogic(state) }
    val allPresets = state.presetDisplay
    val dict = state.keyValueDict
    val changed = state.isTagDictChanged()
    val focusManager = LocalFocusManager.current
    val nameFocus = remember { FocusRequester() }
    var didAutoOpen by rememberSaveable { mutableStateOf(false) }

    fun done() {
        focusManager.clearFocus()
        dismiss()
        state.commitChanges()
    }

    // if this is a brand new node go straight to the Type picker
    LaunchedEffect(Unit) {
        if (drillDownGroup == null && !didAutoOpen) {
            didAutoOpen = true
            if ((state.selection?.ident ?: 0) <= 0 && state.keyValueDict.isEmpty()) {
                nav.push { n -> FeaturePickerPage(state, n, null) }
            }
        }
    }
    // after picking shop/amenity for a new object, focus the name field
    val focusName = drillDownGroup == null && state.isTagDictChanged() && dict.size == 1 &&
        (dict["shop"] != null || dict["amenity"] != null) && dict["name"] == null

    // record the most recent features
    LaunchedEffect(state.currentFeature) {
        state.currentFeature?.takeIf { it.tags.isNotEmpty() }?.let { FeaturePickerLogic.updateMostRecent(it, state.geometry) }
    }

    Column(Modifier.fillMaxSize()) {
        if (drillDownGroup != null) {
            NavBar(drillDownGroup.name ?: "", right = listOf(BarButton(tr("Done"), enabled = changed, bold = true) { done() }), onBack = { nav.pop() })
        } else {
            NavBar(
                tr("Common tags"),
                left = BarButton(tr("Cancel")) { dismiss() },
                right = listOf(BarButton(tr("Done"), enabled = changed, bold = true) { done() }),
            )
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            val sections: List<Pair<PresetDisplayGroup?, List<PresetKeyOrGroup>>> =
                if (drillDownGroup != null) listOf(Pair(drillDownGroup, drillDownGroup.presetKeys))
                else allPresets.sectionList.map { Pair(it, it.presetKeys) }
            sections.forEachIndexed { sectionIndex, (group, rows) ->
                item(key = "h$sectionIndex") { SectionHeader(group?.name?.ifEmpty { null }) }
                itemsIndexed(rows, key = { i, r -> "s$sectionIndex-$i-" + rowKey(r) }) { _, row ->
                    when (row) {
                        is PresetKeyOrGroup.Key -> {
                            val presetKey = row.key
                            if (presetKey.tagKey == "" && drillDownGroup == null) {
                                FeatureTypeRow(state, presetKey) { nav.push { n -> FeaturePickerPage(state, n, null) } }
                            } else {
                                SwipeToClear(onClear = { logic.updateTagDict("", presetKey.tagKey, group, presetKey) }) {
                                    PresetKeyRow(
                                        state, logic, presetKey, group,
                                        focusRequester = if (presetKey.tagKey == "name") nameFocus else null,
                                        onPick = {
                                            var name = presetKey.name
                                            if (!group?.name.isNullOrEmpty()) name = group!!.name + " - " + name
                                            nav.push { n ->
                                                ValuePickerPage(
                                                    state, n, name, presetKey.tagKey, presetKey.presetValues ?: emptyList(),
                                                    isMultiSelect = presetKey.type == PresetField.FieldType.semiCombo,
                                                ) { v -> logic.updateTagDict(v, presetKey.tagKey, group, presetKey) }
                                            }
                                        },
                                    )
                                }
                            }
                        }
                        is PresetKeyOrGroup.Group -> {
                            val g = row.group
                            SwipeToClear(onClear = { for (p in row.flattenedPresets()) logic.updateTagDict("", p.tagKey, null, null) }) {
                                val summary = g.multiComboSummary(dict, isPlaceholder = false)
                                Cell(onClick = { nav.push { n -> CommonTagsPage(state, n, dismiss, g) } }) {
                                    IsSetGutter(if (summary == "") null else POIEditorState.isSetHighlight)
                                    FieldLabel(g.name ?: "")
                                    Text(
                                        summary.ifEmpty { g.multiComboSummary(null, isPlaceholder = true) },
                                        color = if (summary == "") Kwi.colors.placeholder else Kwi.colors.label,
                                        fontSize = 17.sp,
                                        maxLines = 2,
                                        modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                                    )
                                    Disclosure()
                                }
                            }
                        }
                    }
                }
            }
            if (drillDownGroup == null) {
                // extra tags
                item(key = "extra-header") { SectionHeader(null) }
                val extra = logic.extraTags()
                itemsIndexed(extra, key = { i, kv -> "x$i-${kv.first}" }) { _, kv ->
                    SwipeToClear(enabled = kv.first != "", onClear = { logic.updateTagDict("", kv.first, null, null) }) {
                        KeyValueRow(
                            initialKey = kv.first,
                            initialValue = kv.second,
                            state = state,
                            allPresetKeys = allPresets.allPresetKeys(),
                            tagsForField = dict,
                            onEditingEnded = { oldKey, k, v ->
                                if (k != oldKey && oldKey != "") logic.updateTagDict("", oldKey, null, null)
                                logic.updateTagDict(v, k, null, null)
                            },
                        )
                    }
                }
                // customization
                item(key = "custom-header") { SectionHeader(null) }
                item(key = "custom-features") {
                    TextCell(tr("Custom Features"), titleColor = Kwi.colors.link) { nav.push { n -> CustomFeatureListPage(n) } }
                }
                item(key = "custom-fields") {
                    TextCell(tr("Custom Fields"), titleColor = Kwi.colors.link) { nav.push { n -> CustomFieldListPage(n) } }
                }
                item(key = "bottom") { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
            }
        }
    }
    LaunchedEffect(focusName) {
        if (focusName) {
            try {
                nameFocus.requestFocus()
            } catch (_: Exception) {
            }
        }
    }
}

private fun rowKey(r: PresetKeyOrGroup): String = when (r) {
    is PresetKeyOrGroup.Key -> "k:" + r.key.tagKey
    is PresetKeyOrGroup.Group -> "g:" + r.group.name
}

@Composable
fun FieldLabel(text: String) {
    Text(
        text,
        color = Kwi.colors.label,
        fontSize = 17.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        modifier = Modifier.padding(start = 13.dp, end = 6.dp, top = 10.dp, bottom = 10.dp).widthIn(min = 120.dp, max = 155.dp),
    )
}

@Composable
private fun FeatureTypeRow(state: POIEditorState, presetKey: PresetDisplayKey, onClick: () -> Unit) {
    val feature = state.currentFeature
    Cell(onClick = onClick) {
        IsSetGutter(if ((feature?.addTags?.size ?: 0) > 0) POIEditorState.isSetHighlight else null)
        FieldLabel(presetKey.name.ifEmpty { tr("Type") })
        Text(state.presetDisplay.featureName, color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.weight(1f))
        FeatureIcon(feature)
        Disclosure()
    }
}

@Composable
private fun PresetKeyRow(
    state: POIEditorState,
    logic: CommonTagsLogic,
    presetKey: PresetDisplayKey,
    group: PresetDisplayGroup?,
    focusRequester: FocusRequester?,
    onPick: () -> Unit,
) {
    val dict = state.keyValueDict
    var value = dict[presetKey.tagKey]
    // Special case for groups that use ":both"
    if (value == null && group != null && group.usesBoth) {
        bothKeyFor(group)?.let { value = dict[it] }
    }
    var editing by remember(presetKey.tagKey, value) { mutableStateOf<String?>(null) }
    val gutter = if (editing != null) {
        if (editing == "") null else POIEditorState.isSetHighlight
    } else {
        POIEditorState.isSetColor(presetKey.tagKey, dict[presetKey.tagKey] ?: "")
    }

    if (presetKey.type == PresetField.FieldType.textarea) {
        Cell {
            IsSetGutter(gutter)
            Column(Modifier.weight(1f)) {
                FieldLabel(presetKey.name)
                TextAreaField(
                    value ?: "",
                    presetKey.placeholder,
                    onEditing = { editing = it },
                    onCommit = { v0 ->
                        var v = v0.trim()
                        val old = dict[presetKey.tagKey] ?: ""
                        if (v != old) v = OsmTags.fixUpOpeningHours(presetKey.type, v) ?: v
                        logic.updateTagDict(v, presetKey.tagKey, group, presetKey)
                    },
                )
            }
        }
        return
    }

    val hasPicker = !presetKey.isYesNo() && !presetKey.presetValues.isNullOrEmpty()
    Cell {
        IsSetGutter(gutter)
        FieldLabel(presetKey.name)
        PresetValueField(
            key = presetKey.tagKey,
            presetKey = presetKey,
            value = value ?: "",
            tags = dict,
            allPresetKeys = state.allPresetKeys,
            mapTagValues = { state.mapView.mapData.tagValues(it) },
            onEditing = { editing = it },
            onCommit = { v -> logic.updateTagDict(v, presetKey.tagKey, group, presetKey) },
            osmIdent = state.selection?.let { "${it.extendedIdentifier.type.string}/${it.ident}" },
            focusRequester = focusRequester,
            modifier = Modifier.weight(1f).padding(end = if (hasPicker) 0.dp else 5.dp),
        )
        if (hasPicker) {
            Box(Modifier.clickable(onClick = onPick).padding(start = 4.dp, top = 10.dp, bottom = 10.dp)) { Disclosure() }
        }
    }
}

@Composable
fun TextAreaField(value: String, placeholder: String, onEditing: (String) -> Unit, onCommit: (String) -> Unit) {
    var text by remember(value) { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    BasicTextField(
        value = text,
        onValueChange = {
            if (it.length <= MAX_TAG_LENGTH && !it.contains('\n')) {
                text = it
                onEditing(it)
            } else if (it.contains('\n')) {
                focusManager.clearFocus()
            }
        },
        textStyle = TextStyle(color = Kwi.colors.label, fontSize = 17.sp),
        cursorBrush = SolidColor(Kwi.colors.link),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = true, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(start = 13.dp, end = 10.dp, bottom = 10.dp)
            .onFocusChanged {
                if (it.isFocused) {
                    focused = true
                } else if (focused) {
                    focused = false
                    onCommit(text)
                }
            },
        decorationBox = { inner ->
            Box {
                if (text.isEmpty()) Text(placeholder, color = Kwi.colors.placeholder, fontSize = 17.sp)
                inner()
            }
        },
    )
}

@Composable
fun Spacer7() = Box(Modifier.width(7.dp))
