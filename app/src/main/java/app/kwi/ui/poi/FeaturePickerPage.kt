// Port of POI/POIFeaturePickerViewController.swift

package app.kwi.ui.poi

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.osm.GEOMETRY
import app.kwi.presets.AppEnvironment
import app.kwi.presets.PresetCategory
import app.kwi.presets.PresetFeature
import app.kwi.presets.PresetFeatureOrCategory
import app.kwi.presets.PresetsDatabase
import app.kwi.ui.AlertAction
import app.kwi.ui.BarButton
import app.kwi.ui.Cell
import app.kwi.ui.Checkmark
import app.kwi.ui.Disclosure
import app.kwi.ui.Icons as KwiIcons
import app.kwi.ui.Kwi
import app.kwi.ui.MessageDisplay
import app.kwi.ui.NavBar
import app.kwi.ui.NavStack
import app.kwi.ui.SectionFooter
import app.kwi.ui.SectionHeader
import app.kwi.ui.SwitchCell
import app.kwi.util.UserPrefs
import app.kwi.util.tr
import app.kwi.util.trf
import java.util.Locale

object FeaturePickerLogic {
    private const val MOST_RECENT_DEFAULT_COUNT = 5
    private const val MOST_RECENT_SAVED_MAXIMUM = 100

    var mostRecentArray: List<PresetFeature> = emptyList()
        private set
    var mostRecentMaximum = MOST_RECENT_DEFAULT_COUNT

    fun loadMostRecent(geometry: GEOMETRY) {
        val max = UserPrefs.shared.mostRecentTypesMaximum.value
        mostRecentMaximum = if (max != null && max > 0) max else MOST_RECENT_DEFAULT_COUNT
        val a = UserPrefs.shared.mostRecentPrefFor(geometry).value ?: emptyList()
        mostRecentArray = a.mapNotNull { PresetsDatabase.shared.presetFeatureForFeatureID(it) }
    }

    fun updateMostRecent(feature: PresetFeature, geometry: GEOMETRY) {
        loadMostRecent(geometry)
        val list = mostRecentArray.filter { it.featureID != feature.featureID }.toMutableList()
        list.add(0, feature)
        while (list.size > MOST_RECENT_SAVED_MAXIMUM) list.removeAt(list.size - 1)
        mostRecentArray = list
        UserPrefs.shared.mostRecentPrefFor(geometry).value = list.map { it.featureID }
    }
}

@Composable
fun FeaturePickerPage(state: POIEditorState, nav: NavStack, parentCategory: PresetCategory?) {
    val geometry = state.geometry
    val focusManager = LocalFocusManager.current
    var search by rememberSaveable { mutableStateOf(state.preservedFeatureTypeSearchText ?: "") }
    var includeNSI by remember { mutableStateOf(UserPrefs.shared.includeNSISuggestionsEnabled) }
    var recentMax by remember { mutableIntStateOf(0) }
    val isTopLevel = parentCategory == null
    val region = AppEnvironment.currentRegion

    remember(geometry) { FeaturePickerLogic.loadMostRecent(geometry) }
    if (recentMax == 0) recentMax = FeaturePickerLogic.mostRecentMaximum

    // Features from parent ways' expectedVertices, used to boost them to the top of lists
    val suggestedFeatureIDs: Set<String> = remember(geometry) {
        val way = state.mapView.selections.way
        if (geometry == GEOMETRY.VERTEX && way != null) {
            PresetsDatabase.shared.presetFeatureMatching(way.tags, way.geometry(), region, includeNSI = false)
                ?.expectedVertices?.toSet() ?: emptySet()
        } else {
            emptySet()
        }
    }
    val featureList: List<PresetFeatureOrCategory> = remember(parentCategory, geometry) {
        var list = parentCategory?.members?.map { PresetFeatureOrCategory.Feature(it) }
            ?: PresetsDatabase.shared.featuresAndCategoriesForGeometry(geometry)
        if (suggestedFeatureIDs.isNotEmpty()) {
            val promoted = suggestedFeatureIDs.mapNotNull { id -> PresetsDatabase.shared.presetFeatureForFeatureID(id)?.let { PresetFeatureOrCategory.Feature(it) } }
            val rest = list.filter { !(it is PresetFeatureOrCategory.Feature && suggestedFeatureIDs.contains(it.feature.featureID)) }
            list = promoted + rest
        }
        list
    }
    val isSearching = search.isNotEmpty()
    val searchResults: List<PresetFeature> = remember(search, includeNSI) {
        if (!isSearching) {
            emptyList()
        } else {
            val results = PresetsDatabase.shared.featuresInCategory(parentCategory, search, geometry, region, includeNSI)
            if (suggestedFeatureIDs.isEmpty()) results else results.filter { suggestedFeatureIDs.contains(it.featureID) } + results.filter { !suggestedFeatureIDs.contains(it.featureID) }
        }
    }
    val currentFeature = remember(state.keyValueDict, includeNSI) {
        PresetsDatabase.shared.presetFeatureMatching(state.keyValueDict, geometry, region, includeNSI)
    }

    fun pick(feature: PresetFeature) {
        focusManager.clearFocus()
        state.setFeature(feature)
        FeaturePickerLogic.updateMostRecent(feature, geometry)
        nav.popToRoot()
    }

    fun configure() {
        val input = android.widget.EditText(MessageDisplay.activity ?: return).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(String.format(Locale.US, "%d", FeaturePickerLogic.mostRecentMaximum))
        }
        android.app.AlertDialog.Builder(MessageDisplay.activity)
            .setTitle(tr("Show Recent Items"))
            .setMessage(tr("Number of recent items to display"))
            .setView(input)
            .setPositiveButton(tr("OK")) { _, _ ->
                val count = (input.text.toString().toIntOrNull() ?: 0).coerceIn(0, 99)
                FeaturePickerLogic.mostRecentMaximum = count
                UserPrefs.shared.mostRecentTypesMaximum.value = count
                recentMax = count
            }
            .setNegativeButton(tr("Cancel"), null)
            .show()
    }

    Column(Modifier.fillMaxSize()) {
        NavBar(
            if (parentCategory != null) parentCategory.friendlyName else tr("POI Type"),
            right = if (isTopLevel) listOf(BarButton(tr("Configure")) { configure() }) else emptyList(),
            onBack = { nav.pop() },
        )
        SearchBar(search, onChange = {
            search = it
            state.preservedFeatureTypeSearchText = it.ifEmpty { null }
        }, onDone = { focusManager.clearFocus() })
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            if (isSearching) {
                item { SectionHeader(null) }
                items(searchResults, key = { "s" + it.featureID }) { f ->
                    FeatureRow(f, includeNSI, checked = f === currentFeature) { pick(f) }
                }
                item { SectionHeader(null) }
                item {
                    SwitchCell(tr("Include Chain/Brand names"), includeNSI) {
                        includeNSI = it
                        UserPrefs.shared.includeNSISuggestions.value = it
                    }
                }
            } else {
                if (isTopLevel) {
                    item { SectionHeader(tr("Most recent")) }
                    val recent = FeaturePickerLogic.mostRecentArray.take(recentMax)
                    items(recent, key = { "r" + it.featureID }) { f ->
                        FeatureRow(f, includeNSI, checked = f === currentFeature) { pick(f) }
                    }
                    item { SectionHeader(tr("All choices")) }
                } else {
                    item { SectionHeader(null) }
                }
                items(featureList, key = {
                    when (it) {
                        is PresetFeatureOrCategory.Category -> "c" + it.category.categoryID
                        is PresetFeatureOrCategory.Feature -> "f" + it.feature.featureID
                    }
                }) { item ->
                    when (item) {
                        is PresetFeatureOrCategory.Category -> CategoryRow(item.category) {
                            focusManager.clearFocus()
                            nav.push { n -> FeaturePickerPage(state, n, item.category) }
                        }
                        is PresetFeatureOrCategory.Feature -> FeatureRow(item.feature, includeNSI, checked = item.feature === currentFeature) { pick(item.feature) }
                    }
                }
                if (isTopLevel) {
                    item {
                        val code = region.country
                        val countryName = if (code.isNotEmpty()) Locale("", code.uppercase()).displayCountry else ""
                        if (code.isNotEmpty() && countryName.isNotEmpty() && countryName != code.uppercase()) {
                            SectionFooter(trf("Results for %@ (%@)", countryName, code.uppercase()))
                        }
                    }
                }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(40.dp)) }
        }
    }
}

@Composable
fun SearchBar(text: String, onChange: (String) -> Unit, onDone: () -> Unit, placeholder: String = tr("Search")) {
    val c = Kwi.colors
    Box(Modifier.fillMaxWidth().background(c.navBar).padding(horizontal = 8.dp, vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(c.groupedBackground).padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Search, null, tint = c.secondaryLabel, modifier = Modifier.size(20.dp))
            BasicTextField(
                value = text,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = c.label, fontSize = 17.sp),
                cursorBrush = SolidColor(c.link),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onDone() }),
                modifier = Modifier.weight(1f).padding(start = 6.dp),
                decorationBox = { inner ->
                    Box {
                        if (text.isEmpty()) Text(placeholder, color = c.placeholder, fontSize = 17.sp)
                        inner()
                    }
                },
            )
        }
    }
}

@Composable
private fun CategoryRow(category: PresetCategory, onClick: () -> Unit) {
    val px = with(LocalDensity.current) { 28.dp.roundToPx() }
    val icon = remember(category) { KwiIcons.poiIcon(category.iconName, px) }
    Cell(onClick = onClick) {
        Box(Modifier.padding(start = 16.dp, end = 12.dp).size(28.dp)) {
            icon?.let { Image(it.asImageBitmap(), null, colorFilter = ColorFilter.tint(Kwi.colors.label)) }
        }
        Text(category.friendlyName, color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.weight(1f))
        Disclosure()
    }
}

@Composable
private fun FeatureRow(feature: PresetFeature, includeNSI: Boolean, checked: Boolean, onClick: () -> Unit) {
    var description by remember(feature) { mutableStateOf<String?>(null) }
    val desc = remember(feature) { feature.wikiDescription { description = it } }
    Cell(onClick = onClick) {
        Box(Modifier.padding(start = 12.dp, end = 10.dp).size(36.dp), contentAlignment = Alignment.Center) {
            FeatureIcon(if (includeNSI || !feature.nsiSuggestion) feature else null, 32)
        }
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(
                if (includeNSI && feature.nsiSuggestion) "☆ " + feature.friendlyName() else feature.friendlyName(),
                color = Kwi.colors.label,
                fontSize = 17.sp,
            )
            val details = description ?: desc ?: feature.summary()
            if (!details.isNullOrEmpty()) Text(details, color = Kwi.colors.secondaryLabel, fontSize = 13.sp, maxLines = 3)
        }
        if (checked) Checkmark()
    }
    @Suppress("UNUSED_EXPRESSION")
    AlertAction::class
}
