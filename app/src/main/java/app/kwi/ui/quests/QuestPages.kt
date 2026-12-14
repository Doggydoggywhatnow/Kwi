// Port of Quests/QuestChooserController.swift, QuestBuilderController.swift,
// AdvancedQuestBuilder.swift and AdvancedQuestBuilderFilterRow.swift

package app.kwi.ui.quests

import android.widget.EditText
import android.widget.LinearLayout
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.markers.MapMarkerDatabase
import app.kwi.markers.QuestMarker
import app.kwi.presets.PresetFeature
import app.kwi.presets.PresetsDatabase
import app.kwi.quests.QuestDefinitionWithFeatures
import app.kwi.quests.QuestDefinitionWithFilters
import app.kwi.quests.QuestFilterCondition
import app.kwi.quests.QuestFilterGroup
import app.kwi.quests.QuestFilterNode
import app.kwi.quests.QuestFilterOperator
import app.kwi.quests.QuestList
import app.kwi.quests.QuestProtocol
import app.kwi.ui.AlertAction
import app.kwi.ui.BarButton
import app.kwi.ui.Cell
import app.kwi.ui.Disclosure
import app.kwi.ui.Icons as KwiIcons
import app.kwi.ui.Kwi
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.ui.NavBar
import app.kwi.ui.NavStack
import app.kwi.ui.SectionFooter
import app.kwi.ui.SectionHeader
import app.kwi.ui.TextCell
import app.kwi.ui.poi.PlainTextField
import app.kwi.ui.poi.SegmentedControl
import app.kwi.ui.poi.SwipeToClear
import app.kwi.util.tr
import app.kwi.util.trf

@Composable
fun QuestLabel(label: String, sizeDp: Int = 28) {
    if (QuestProtocol.isImage(label)) {
        val px = with(LocalDensity.current) { sizeDp.dp.roundToPx() }
        val bmp = remember(label) { KwiIcons.questIcon(label, px) }
        Box(Modifier.size(sizeDp.dp)) { bmp?.let { Image(it.asImageBitmap(), null) } }
    } else {
        Text(label, fontSize = (sizeDp * 0.75).sp, modifier = Modifier.width(sizeDp.dp))
    }
}

private fun questDefinitionError(e: Exception) {
    MessageDisplay.presentAlert(tr("Quest Definition Error"), e.message ?: e.toString(), listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)))
}

@Composable
fun QuestChooserPage(nav: NavStack, mainView: MainViewController) {
    val list = QuestList.shared
    var version by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) { onDispose { mainView.updateMapMarkers(including0 = MapMarkerDatabase.Set.quest) } }
    @Suppress("UNUSED_EXPRESSION")
    version

    fun refreshMarkers() {
        mainView.mapMarkersView.reset()
        mainView.updateMapMarkers(including0 = MapMarkerDatabase.Set.quest)
    }

    fun openSimple(q: QuestDefinitionWithFeatures?) = nav.push { n -> SimpleQuestBuilderPage(n, q) { version++; refreshMarkers() } }
    fun openAdvanced(q: QuestDefinitionWithFilters?) {
        val data = q ?: QuestDefinitionWithFilters(
            tr("Add Cuisine"), "🍽️", listOf("cuisine"),
            QuestFilterGroup(
                QuestFilterOperator.and,
                mutableListOf(
                    QuestFilterNode.Condition(QuestFilterCondition("amenity", QuestFilterCondition.Operator.equals, "restaurant")),
                    QuestFilterNode.Condition(QuestFilterCondition("cuisine", QuestFilterCondition.Operator.missing)),
                ),
            ),
            QuestDefinitionWithFilters.Geometries(),
        )
        nav.push { n ->
            AdvancedQuestBuilderPage(n, data) { newQuest ->
                try {
                    list.addUserQuest(newQuest, q)
                    version++
                    refreshMarkers()
                    true
                } catch (e: Exception) {
                    questDefinitionError(e)
                    false
                }
            }
        }
    }

    fun importQuests() {
        val activity = MessageDisplay.activity ?: return
        val field = EditText(activity).apply { hint = "JSON" }
        val replace = android.widget.CheckBox(activity).apply { text = tr("Replace all existing quests") }
        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
            addView(field)
            addView(replace)
        }
        android.app.AlertDialog.Builder(activity)
            .setTitle(tr("Import Quests"))
            .setMessage(tr("Paste the JSON for your quests into the field below"))
            .setView(layout)
            .setNegativeButton(tr("Cancel"), null)
            .setPositiveButton(tr("Import")) { _, _ ->
                try {
                    list.importQuests(field.text.toString(), replace.isChecked)
                    version++
                    refreshMarkers()
                    MessageDisplay.presentAlert(tr("Success"), tr("Quests were imported successfully."), listOf(AlertAction(tr("OK"))))
                } catch (e: Exception) {
                    MessageDisplay.presentAlert(tr("Import Error"), trf("An error occured while importing: %@", e.message ?: e.toString()), listOf(AlertAction(tr("OK"))))
                }
            }
            .show()
    }

    fun exportQuests() {
        try {
            MessageDisplay.clipboardText = list.exportQuests()
            MessageDisplay.presentAlert(
                tr("Copied"),
                tr("A copy of all user-defined quests has been copied to the clipboard in JSON format. You can paste it somewhere to keep a copy or send it to someone else."),
                listOf(AlertAction(tr("OK"))),
            )
        } catch (e: Exception) {
            MessageDisplay.presentAlert(tr("Error"), trf("An error occured while exporting: %@", e.message ?: e.toString()), listOf(AlertAction(tr("OK"))))
        }
    }

    Column(Modifier.fillMaxSize()) {
        NavBar(tr("Select Quests"), onBack = { nav.pop() })
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(null) }
            for ((index, quest) in list.list.toList().withIndex()) {
                item(key = "q-${quest.ident}-$version") {
                    val isUser = list.isUserQuest(quest)
                    var enabled by remember { mutableStateOf(list.isEnabled(quest)) }
                    SwipeToClear(enabled = isUser, onClear = {
                        list.remove(index)
                        mainView.mapMarkersView.removeMarkers { (it as? QuestMarker)?.quest?.ident == quest.ident }
                        version++
                    }) {
                        Cell(onClick = if (isUser) ({
                            when (val def = list.userDefinition(quest)) {
                                is QuestDefinitionWithFeatures -> openSimple(def)
                                is QuestDefinitionWithFilters -> openAdvanced(def)
                                null -> {}
                            }
                        }) else null) {
                            Box(Modifier.padding(start = 16.dp, end = 12.dp)) { QuestLabel(quest.label) }
                            Text(quest.title, color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.weight(1f).padding(vertical = 10.dp))
                            Switch(
                                checked = enabled,
                                onCheckedChange = { on ->
                                    enabled = on
                                    list.setEnabled(quest, on)
                                    if (!on) mainView.mapMarkersView.removeMarkers { (it as? QuestMarker)?.quest?.ident == quest.ident }
                                },
                                colors = SwitchDefaults.colors(checkedTrackColor = Kwi.colors.green, checkedThumbColor = Color.White),
                                modifier = Modifier.padding(end = if (isUser) 4.dp else 16.dp),
                            )
                            if (isUser) Disclosure()
                        }
                    }
                }
            }
            item { TextCell(tr("Build a New Quest"), titleColor = Kwi.colors.link, disclosure = true) { openSimple(null) } }
            item { TextCell(tr("Advanced Quest Builder"), titleColor = Kwi.colors.link, disclosure = true) { openAdvanced(null) } }
            item {
                Cell {
                    Text(tr("Import"), color = Kwi.colors.link, fontSize = 17.sp, modifier = Modifier.weight(1f).clickable { importQuests() }.padding(20.dp, 10.dp))
                    Text(tr("Export"), color = Kwi.colors.link, fontSize = 17.sp, modifier = Modifier.clickable { exportQuests() }.padding(20.dp, 10.dp))
                }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}

private class FeaturesForKeys(val primary: Map<String, List<PresetFeature>>, val all: Map<String, List<PresetFeature>>)

private val featuresForKeys: FeaturesForKeys by lazy {
    fun add(dict: HashMap<String, MutableList<PresetFeature>>, feature: PresetFeature, fields: List<String>) {
        for (fieldName in fields) {
            val field = PresetsDatabase.shared.presetFields[fieldName] ?: continue
            for (key in field.allKeys) dict.getOrPut(key) { ArrayList() }.add(feature)
        }
    }
    val primary = HashMap<String, MutableList<PresetFeature>>()
    for (f in PresetsDatabase.shared.stdFeatures.values) add(primary, f, f.fields ?: emptyList())
    val all = HashMap<String, MutableList<PresetFeature>>()
    for ((k, v) in primary) all[k] = ArrayList(v)
    for (f in PresetsDatabase.shared.stdFeatures.values) add(all, f, f.moreFields ?: emptyList())
    FeaturesForKeys(primary, all)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SimpleQuestBuilderPage(nav: NavStack, quest: QuestDefinitionWithFeatures?, onSaved: () -> Unit) {
    var name by remember { mutableStateOf(quest?.title ?: "") }
    var label by remember { mutableStateOf(quest?.label ?: "") }
    var tagKey by remember { mutableStateOf(quest?.tagKey ?: "cuisine") }
    var useAll by remember { mutableStateOf(false) }
    val chosen = remember {
        mutableStateListOf<Pair<String, String>>().apply {
            quest?.includeFeatures?.forEach { id -> add(Pair(PresetsDatabase.shared.stdFeatures[id]?.localizedName ?: id, id)) }
        }
    }
    var keyMenu by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var initialized by remember { mutableStateOf(quest != null) }

    fun available(): List<PresetFeature> =
        ((if (useAll) featuresForKeys.all[tagKey] else featuresForKeys.primary[tagKey]) ?: emptyList()).sortedBy { it.localizedName }

    fun chooseFeatures(all: Boolean) {
        useAll = all
        chosen.clear()
        chosen.addAll(available().map { Pair(it.localizedName, it.featureID) })
    }

    fun keyChanged() {
        val primaryCount = featuresForKeys.primary[tagKey]?.size ?: 0
        val allCount = featuresForKeys.all[tagKey]?.size ?: 0
        chooseFeatures(primaryCount < 5 && allCount > primaryCount)
    }
    if (!initialized) {
        initialized = true
        keyChanged()
    }

    val canSave = name.trim().isNotEmpty() && label.trim().let { QuestProtocol.isCharacter(it) || QuestProtocol.isImage(it) }

    Column(Modifier.fillMaxSize()) {
        NavBar(
            tr("Quest Editor"),
            left = BarButton(tr("Cancel")) { nav.pop() },
            right = listOf(
                BarButton(tr("Save"), enabled = canSave, bold = true) {
                    try {
                        val q = QuestDefinitionWithFeatures(title = name.trim(), label = label.trim(), tagKey = tagKey, includeFeatures = chosen.map { it.second })
                        QuestList.shared.addUserQuest(q, quest)
                        onSaved()
                        nav.pop()
                    } catch (e: Exception) {
                        questDefinitionError(e)
                    }
                },
            ),
        )
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("Build Your Own Quest")) }
            item { SectionFooter(tr("Use this page to design your own quest.")) }
            item { SectionFooter(tr("Provide a title for your quest: This is best written as an action to perform like \"Add Cuisine\":")) }
            item { Cell { PlainTextField(name, { name = it }, "Add Cuisine", Modifier.weight(1f).padding(start = 20.dp), KeyboardCapitalization.Words) } }
            item {
                Cell {
                    Text(tr("Label"), color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.padding(start = 20.dp).width(90.dp))
                    PlainTextField(label, { label = it }, "🍽️", Modifier.weight(1f))
                }
            }
            item { SectionFooter(tr("What key will you be setting with this quest? This is a tag key such as \"surface\" or \"cuisine\":")) }
            item {
                Cell(onClick = { keyMenu = true }) {
                    Text(tagKey, color = Kwi.colors.link, fontSize = 17.sp, modifier = Modifier.weight(1f).padding(20.dp, 10.dp))
                    Disclosure()
                    DropdownMenu(expanded = keyMenu, onDismissRequest = { keyMenu = false }, modifier = Modifier.heightIn(max = 400.dp)) {
                        for (k in featuresForKeys.all.keys.sorted()) {
                            DropdownMenuItem(text = { Text(k) }, onClick = {
                                keyMenu = false
                                tagKey = k
                                keyChanged()
                            })
                        }
                    }
                }
            }
            item { SectionHeader(null) }
            item {
                Cell {
                    SegmentedControl(listOf(tr("Primary"), tr("All")), if (useAll) 1 else 0, { chooseFeatures(it == 1) }, Modifier.padding(start = 20.dp, top = 8.dp, bottom = 8.dp))
                    androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                    Text(
                        tr("Remove All"),
                        color = if (chosen.isNotEmpty()) Kwi.colors.link else Kwi.colors.tertiaryLabel,
                        fontSize = 15.sp,
                        modifier = Modifier.clickable(enabled = chosen.isNotEmpty()) { chosen.clear() }.padding(10.dp),
                    )
                    Box {
                        Icon(Icons.Filled.Add, null, tint = Kwi.colors.link, modifier = Modifier.clickable { addMenu = true }.padding(10.dp).size(22.dp))
                        DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }, modifier = Modifier.heightIn(max = 400.dp)) {
                            for (f in available()) {
                                DropdownMenuItem(text = { Text(f.localizedName) }, onClick = {
                                    addMenu = false
                                    if (chosen.none { it.second == f.featureID }) {
                                        chosen.add(Pair(f.localizedName, f.featureID))
                                        chosen.sortBy { it.first }
                                    }
                                })
                            }
                        }
                    }
                }
            }
            item {
                Cell {
                    FlowRow(
                        Modifier.fillMaxWidth().padding(12.dp).border(1.dp, Color.Gray, RoundedCornerShape(5.dp)).padding(6.dp).heightIn(min = 25.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (c in chosen.toList()) {
                            Row(
                                Modifier.clip(RoundedCornerShape(5.dp)).background(Kwi.colors.groupedBackground).padding(start = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(c.first, color = Kwi.colors.label, fontSize = 14.sp)
                                Icon(Icons.Filled.Close, null, tint = Kwi.colors.secondaryLabel, modifier = Modifier.clickable { chosen.remove(c) }.padding(6.dp).size(14.dp))
                            }
                        }
                    }
                }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}

private class FilterRow(val depth: Int, val group: QuestFilterGroup?, val condition: QuestFilterCondition?) {
    /** Groups at depth 0 can't be deleted */
    val deletableId: String? get() = condition?.id ?: if (depth == 0) null else group?.id
}

private fun displayRows(g: QuestFilterGroup, depth: Int = 0, out: MutableList<FilterRow> = ArrayList()): List<FilterRow> {
    out.add(FilterRow(depth, g, null))
    for (c in g.children) {
        when (c) {
            is QuestFilterNode.Condition -> out.add(FilterRow(depth + 1, null, c.condition))
            is QuestFilterNode.Group -> displayRows(c.group, depth + 1, out)
        }
    }
    return out
}

@Composable
fun AdvancedQuestBuilderPage(nav: NavStack, initial: QuestDefinitionWithFilters, onSave: (QuestDefinitionWithFilters) -> Boolean) {
    var title by remember { mutableStateOf(initial.title) }
    var label by remember { mutableStateOf(initial.label) }
    val editKeys = remember { mutableStateListOf(*initial.editKeys.toTypedArray()).apply { if (isEmpty()) add("") } }
    var tree by remember { mutableStateOf(initial.filterTree.deepCopy()) }
    var treeVersion by remember { mutableIntStateOf(0) }
    var geom by remember { mutableStateOf(initial.geometry) }
    @Suppress("UNUSED_EXPRESSION")
    treeVersion

    fun changed() {
        treeVersion++
    }

    val conditions = tree.allConditions
    val complete = title.isNotBlank() && label.isNotBlank() && editKeys.isNotEmpty() && editKeys.none { it.isBlank() } &&
        conditions.isNotEmpty() && conditions.none { it.key.isBlank() || (it.op.takesValue && it.value.isBlank()) }

    Column(Modifier.fillMaxSize()) {
        NavBar(
            tr("Advanced Quest Builder"),
            left = BarButton(tr("Cancel")) { nav.pop() },
            right = listOf(
                BarButton(tr("Save"), enabled = complete, bold = true) {
                    tree.trimWhitespace()
                    val q = QuestDefinitionWithFilters(title.trim(), label.trim(), editKeys.map { it.trim() }.filter { it.isNotEmpty() }, tree, geom)
                    if (onSave(q)) nav.pop()
                },
            ),
        )
        LazyColumn(Modifier.weight(1f)) {
            item { SectionHeader(tr("Name")) }
            item { SectionFooter(tr("What is the name of this quest? This is best written in the form of an action like 'Add Cuisine':")) }
            item { Cell { PlainTextField(title, { title = it }, tr("Add Cuisine"), Modifier.weight(1f).padding(start = 20.dp), KeyboardCapitalization.Words) } }
            item { SectionHeader(tr("Icon")) }
            item { SectionFooter(tr("Provide a single-character symbol (emoji or unicode character) to identify this quest:")) }
            item { Cell { PlainTextField(label, { label = it }, "🍽️", Modifier.weight(1f).padding(start = 20.dp)) } }
            item { SectionHeader(tr("Keys")) }
            item { SectionFooter(tr("What tag key is modified by this quest?")) }
            for (i in editKeys.indices) {
                item(key = "k$i") {
                    SwipeToClear(enabled = editKeys.size > 1, onClear = { editKeys.removeAt(i) }) {
                        Cell {
                            PlainTextField(editKeys[i], { editKeys[i] = it }, "cuisine", Modifier.weight(1f).padding(start = 20.dp))
                            if (i == editKeys.size - 1) {
                                Icon(
                                    Icons.Filled.Add, null,
                                    tint = if (editKeys[i].isBlank()) Kwi.colors.tertiaryLabel else Kwi.colors.link,
                                    modifier = Modifier.clickable(enabled = editKeys[i].isNotBlank()) { editKeys.add("") }.padding(12.dp).size(22.dp),
                                )
                            }
                        }
                    }
                }
            }
            item {
                SectionHeader(tr("Filter")) {
                    Text(
                        tr("Clear All"),
                        color = Kwi.colors.link,
                        fontSize = 15.sp,
                        modifier = Modifier.clickable {
                            tree = QuestFilterGroup(QuestFilterOperator.and, mutableListOf(QuestFilterNode.Condition(QuestFilterCondition("", QuestFilterCondition.Operator.equals))))
                            changed()
                        },
                    )
                }
            }
            item {
                SectionFooter(tr("Add a row for each condition an object must match. Tap AND/OR to change how a group's rows combine, and + to add a condition or nested group of conditions."))
            }
            for (row in displayRows(tree)) {
                item(key = "f-" + (row.group?.id ?: row.condition!!.id) + "-$treeVersion") {
                    SwipeToClear(enabled = row.deletableId != null, onClear = {
                        row.deletableId?.let { tree.removeNode(it) }
                        changed()
                    }) {
                        if (row.group != null) {
                            GroupHeaderRow(row.depth, row.group, onSetOperator = { op ->
                                tree.setOperator(op, row.group.id)
                                changed()
                            }, onAddCondition = { op ->
                                tree.append(QuestFilterNode.Condition(QuestFilterCondition("", op)), row.group.id)
                                changed()
                            }, onAddGroup = {
                                val parentOp = tree.group(row.group.id)?.op ?: QuestFilterOperator.and
                                tree.append(
                                    QuestFilterNode.Group(QuestFilterGroup(parentOp.toggled, mutableListOf(QuestFilterNode.Condition(QuestFilterCondition("", QuestFilterCondition.Operator.equals))))),
                                    row.group.id,
                                )
                                changed()
                            })
                        } else {
                            ConditionRow(row.depth, row.condition!!) { c ->
                                tree.replaceCondition(c)
                                changed()
                            }
                        }
                    }
                }
            }
            if (tree.children.isNotEmpty()) {
                item { SectionFooter(tree.expressionText) }
            }
            item { SectionHeader(tr("Geometry")) }
            item { SectionFooter(tr("What types of objects does this quest apply to?")) }
            item {
                Cell {
                    Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        @Composable
                        fun toggle(title: String, on: Boolean, flip: () -> Unit) {
                            Text(
                                title,
                                color = if (on) Color.White else Kwi.colors.link,
                                fontSize = 15.sp,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) Kwi.colors.link else Kwi.colors.groupedBackground)
                                    .clickable(onClick = flip).padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                        toggle(tr("Point"), geom.point) { geom = geom.copy(point = !geom.point) }
                        toggle(tr("Line"), geom.line) { geom = geom.copy(line = !geom.line) }
                        toggle(tr("Area"), geom.area) { geom = geom.copy(area = !geom.area) }
                        toggle(tr("Vertex"), geom.vertex) { geom = geom.copy(vertex = !geom.vertex) }
                    }
                }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}

@Composable
private fun GroupHeaderRow(
    depth: Int,
    group: QuestFilterGroup,
    onSetOperator: (QuestFilterOperator) -> Unit,
    onAddCondition: (QuestFilterCondition.Operator) -> Unit,
    onAddGroup: () -> Unit,
) {
    var opMenu by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    Cell(showSeparator = false) {
        androidx.compose.foundation.layout.Spacer(Modifier.width((20 + depth * 28).dp))
        Box {
            Text(
                group.op.localizedTitle,
                color = Kwi.colors.link,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(Kwi.colors.groupedBackground).clickable { opMenu = true }.padding(8.dp, 4.dp),
            )
            DropdownMenu(expanded = opMenu, onDismissRequest = { opMenu = false }) {
                for (op in QuestFilterOperator.entries) {
                    DropdownMenuItem(text = { Text(op.localizedTitle) }, onClick = {
                        opMenu = false
                        onSetOperator(op)
                    })
                }
            }
        }
        Box {
            Icon(Icons.Filled.Add, null, tint = Kwi.colors.link, modifier = Modifier.clickable { addMenu = true }.padding(8.dp).size(20.dp))
            DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                DropdownMenuItem(text = { Text(tr("Key = value")) }, onClick = { addMenu = false; onAddCondition(QuestFilterCondition.Operator.equals) })
                DropdownMenuItem(text = { Text(tr("Key ≠ value")) }, onClick = { addMenu = false; onAddCondition(QuestFilterCondition.Operator.notEquals) })
                DropdownMenuItem(text = { Text(tr("Key exists")) }, onClick = { addMenu = false; onAddCondition(QuestFilterCondition.Operator.exists) })
                DropdownMenuItem(text = { Text(tr("Key missing")) }, onClick = { addMenu = false; onAddCondition(QuestFilterCondition.Operator.missing) })
                DropdownMenuItem(text = { Text(tr("AND/OR group")) }, onClick = { addMenu = false; onAddGroup() })
            }
        }
        group.problem?.let { p ->
            Icon(Icons.Filled.Warning, null, tint = Kwi.colors.orange, modifier = Modifier.padding(start = 4.dp).size(14.dp))
            Text(p.localizedDescription, color = Kwi.colors.orange, fontSize = 12.sp, modifier = Modifier.padding(start = 4.dp))
        }
    }
}

@Composable
private fun ConditionRow(depth: Int, condition: QuestFilterCondition, onChange: (QuestFilterCondition) -> Unit) {
    var key by remember(condition.id) { mutableStateOf(condition.key) }
    var value by remember(condition.id) { mutableStateOf(condition.value) }
    var opMenu by remember { mutableStateOf(false) }
    Cell(showSeparator = false) {
        androidx.compose.foundation.layout.Spacer(Modifier.width((20 + depth * 28).dp))
        Box(Modifier.weight(1f).border(1.dp, Kwi.colors.separator, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp)) {
            PlainTextField(key, {
                key = it
                condition.key = it
            }, "key")
        }
        Box {
            Text(condition.op.localizedTitle, color = Kwi.colors.link, fontSize = 17.sp, modifier = Modifier.clickable { opMenu = true }.padding(10.dp))
            DropdownMenu(expanded = opMenu, onDismissRequest = { opMenu = false }) {
                for (op in QuestFilterCondition.Operator.entries) {
                    DropdownMenuItem(text = { Text(op.localizedTitle) }, onClick = {
                        opMenu = false
                        onChange(condition.copy(key = key, value = value, op = op))
                    })
                }
            }
        }
        if (condition.op.takesValue) {
            Box(Modifier.weight(1f).padding(end = 16.dp).border(1.dp, Kwi.colors.separator, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp)) {
                PlainTextField(value, {
                    value = it
                    condition.value = it
                }, "value")
            }
        } else {
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        }
    }
}
