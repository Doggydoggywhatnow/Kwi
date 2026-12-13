// Port of POI/PresetValueTextField.swift and Shared/CustomViews/TristateButton.swift

package app.kwi.ui.poi

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddCircleOutline
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType as ComposeKeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.kwi.editor.Colors
import app.kwi.osm.OsmTags
import app.kwi.presets.Autocorrect
import app.kwi.presets.Capitalize
import app.kwi.presets.KeyboardType
import app.kwi.presets.PresetDisplayKey
import app.kwi.presets.PresetField
import app.kwi.presets.PresetLanguages
import app.kwi.presets.PresetTranslations
import app.kwi.presets.PresetsDatabase
import app.kwi.ui.AlertAction
import app.kwi.ui.Kwi
import app.kwi.ui.MessageDisplay
import app.kwi.util.UserPrefs
import app.kwi.util.WikiPage
import app.kwi.util.Wikidata
import app.kwi.util.tr
import app.kwi.util.trf
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Screens that accessory buttons open; installed by the modules that implement them */
object ValueFieldHooks {
    var directionPicker: ((key: String, value: String?, set: (String) -> Unit) -> Unit)? = null
    var heightPicker: ((set: (String) -> Unit) -> Unit)? = null
    var openingHoursRecognizer: ((set: (String) -> Unit) -> Unit)? = null
    var panoramaxPicker: ((photoID: String, tags: Map<String, String>, set: (String) -> Unit) -> Unit)? = null
    var hasRearCamera: () -> Boolean = { false }
    var openUrl: (String) -> Unit = {}
}

/** Keyboard settings for a key, from its preset or from the key itself */
fun keyboardOptionsFor(key: String, presetKey: PresetDisplayKey?): KeyboardOptions {
    var type = ComposeKeyboardType.Text
    var cap = KeyboardCapitalization.None
    var autocorrect = false
    if (presetKey != null) {
        cap = when (presetKey.autocapitalizationType) {
            Capitalize.none -> KeyboardCapitalization.None
            Capitalize.words -> KeyboardCapitalization.Words
            Capitalize.sentences -> KeyboardCapitalization.Sentences
            Capitalize.allCharacters -> KeyboardCapitalization.Characters
        }
        autocorrect = presetKey.autocorrectType != Autocorrect.no
        type = when (presetKey.keyboardType) {
            KeyboardType.default -> ComposeKeyboardType.Text
            KeyboardType.numbersAndPunctuation -> ComposeKeyboardType.Ascii
            KeyboardType.decimalPad -> ComposeKeyboardType.Decimal
            KeyboardType.numberPad -> ComposeKeyboardType.Number
            KeyboardType.phonePad -> ComposeKeyboardType.Phone
            KeyboardType.URL -> ComposeKeyboardType.Uri
            KeyboardType.emailAddress -> ComposeKeyboardType.Email
        }
    } else {
        when {
            key == "phone" || key == "contact:phone" || key == "fax" || key == "contact:fax" -> type = ComposeKeyboardType.Phone
            key == "maxspeed" -> type = ComposeKeyboardType.Ascii
            OsmTags.isName(key) -> cap = KeyboardCapitalization.Words
            OsmTags.isKey(key, "website") -> type = ComposeKeyboardType.Uri
            OsmTags.isFreeformText(key) -> {
                cap = KeyboardCapitalization.Sentences
                autocorrect = true
            }
        }
    }
    return KeyboardOptions(capitalization = cap, autoCorrectEnabled = autocorrect, keyboardType = type, imeAction = ImeAction.Done)
}

/** The completions offered for the value of a key */
fun valueCompletionsFor(key: String, mapTagValues: (String) -> Set<String>, update: (() -> Unit)?): Set<String> {
    if (key == "" || OsmTags.isKey(key, "wikidata") || !PresetsDatabase.shared.eligibleForAutocomplete(key)) return emptySet()
    val set = HashSet(PresetsDatabase.shared.allTagValuesForKey(key))
    set.addAll(mapTagValues(key))
    set.addAll(PresetsDatabase.shared.taginfoCache.taginfoFor(key, searchKeys = false, update = update))
    return set
}

/** Apply automatic fixups to a value the user typed */
fun fixUpValue(key: String, value0: String, presetKey: PresetDisplayKey?, allPresetKeys: List<PresetDisplayKey>, oldValue: String?): String {
    var value = value0.trim()
    if (key == "" || value == "" || value == oldValue) return value
    val fieldType = presetKey?.type
        ?: allPresetKeys.firstOrNull { it.tagKey == key }?.type
        ?: PresetsDatabase.shared.presetFields.values.firstOrNull { it.key == key || (it.keys?.contains(key) ?: false) }?.type
    (
        OsmTags.convertWikiUrlToReference(key, value)
            ?: OsmTags.stripContactPrefix(key, value)
            ?: OsmTags.convertWebsiteValueToHttps(key, value)
            ?: OsmTags.fixUpOpeningHours(fieldType, value)
        )?.let { value = it }
    return value
}

@Composable
fun SegmentedControl(items: List<String>, selected: Int?, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val c = Kwi.colors
    Row(
        modifier
            .clip(RoundedCornerShape(8.dp))
            .background(c.groupedBackground)
            .padding(2.dp),
    ) {
        items.forEachIndexed { i, s ->
            Box(
                Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (i == selected) c.cellBackground else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) { Text(s, color = c.label, fontSize = 14.sp, maxLines = 1) }
        }
    }
}

private val surveyDateFormat get() = SimpleDateFormat("yyyy-MM-dd", Locale.US)

/**
 * The value of a tag, with accessory buttons appropriate for the key.
 * displayPretty: show the localized name of preset values (Common Tags) rather than the raw value (All Tags)
 */
@Composable
fun PresetValueField(
    key: String,
    presetKey: PresetDisplayKey?,
    value: String,
    tags: Map<String, String>,
    allPresetKeys: List<PresetDisplayKey>,
    mapTagValues: (String) -> Set<String>,
    onEditing: (String) -> Unit,
    onCommit: (String) -> Unit,
    modifier: Modifier = Modifier,
    displayPretty: Boolean = true,
    placeholder: String = presetKey?.placeholder ?: "",
    osmIdent: String? = null,
    focusRequester: FocusRequester? = null,
) {
    val display = if (displayPretty && presetKey != null) presetKey.prettyNameForTagValue(value) else value
    var text by remember(key, display) { mutableStateOf(display) }
    var regexVersion by remember { mutableIntStateOf(0) }
    var completionVersion by remember { mutableIntStateOf(0) }
    val units = presetKey?.let { OsmTags.unitsFor(it.tagKey) }?.takeIf { it.size == 2 }

    fun commit(raw: String) {
        var v = raw.trim()
        if (displayPretty && presetKey != null) v = presetKey.tagValueForPrettyName(v)
        if (key != "" && v != "" && units != null && OsmTags.alphabeticPortionOf(v) == null) {
            // user didn't supply units, so get them from the preferred units
            val num = OsmTags.numericPortionOf(v)
            val pref = UserPrefs.shared.preferredUnitsForKeys.value?.get(key)
            if (num != null && pref != null && pref != "") v = "$num $pref"
        }
        v = fixUpValue(key, v, presetKey, allPresetKeys, tags[key])
        text = if (displayPretty && presetKey != null) presetKey.prettyNameForTagValue(v) else v
        onCommit(v)
    }

    fun setAndCommit(v: String) {
        text = v
        onEditing(v)
        commit(v)
    }

    // wikidata search
    val isWikidata = OsmTags.isKey(key, "wikidata")
    var wikidataResults by remember(key) { mutableStateOf<List<String>?>(null) }
    val wikidataLabels = remember(key) { mutableStateMapOf<String, Pair<String, String>>() }
    var wikidataQuery by remember(key) { mutableStateOf("") }
    if (isWikidata) {
        LaunchedEffect(wikidataQuery) {
            val q = wikidataQuery.trim()
            if (q == "" || Wikidata.isQID(q)) {
                wikidataResults = null
                return@LaunchedEffect
            }
            delay(300)
            val items = try {
                Wikidata.search(q, PresetLanguages.preferredPresetLanguageCode())
            } catch (_: Exception) {
                return@LaunchedEffect
            }
            for (item in items) {
                wikidataLabels[item.id] = Pair(item.label, listOfNotNull(item.id, item.description).joinToString(" · "))
            }
            wikidataResults = items.map { it.id }
        }
    }

    // yes/no
    val isYesNo = presetKey?.isYesNo() == true
    var yesNoIndex: Int? = null
    var hideText = false
    if (isYesNo && presetKey != null) {
        val alternateYes = presetKey.presetValues?.firstOrNull()?.tagValue
        var raw = presetKey.tagValueForPrettyName(text)
        val isCulvert = presetKey.tagKey == "tunnel" && tags["waterway"] != null && raw == "culvert"
        if (isCulvert) raw = "yes"
        yesNoIndex = when {
            alternateYes != null && alternateYes == raw -> 2
            OsmTags.isOsmBooleanTrue(raw) -> 2
            OsmTags.isOsmBooleanFalse(raw) -> 0
            else -> 1
        }
        hideText = yesNoIndex != 1
    }

    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        AutocompleteTextField(
            text = text,
            onTextChange = {
                text = it
                onEditing(it)
            },
            onCommit = { commit(it) },
            placeholder = if (hideText) "" else placeholder,
            completions = {
                valueCompletionsFor(key, mapTagValues) { completionVersion++ } +
                    (presetKey?.presetValues?.map { if (displayPretty) it.name else it.tagValue } ?: emptyList())
            },
            completionLabels = wikidataLabels,
            customCompletions = if (isWikidata) wikidataResults ?: emptyList() else null,
            onTextEdited = { if (isWikidata) wikidataQuery = it },
            keyboardOptions = keyboardOptionsFor(key, presetKey),
            textColor = if (hideText) Color.Transparent else Kwi.colors.label,
            focusRequester = focusRequester,
            modifier = Modifier.weight(1f),
        )

        // first accessory group
        val warning = run {
            @Suppress("UNUSED_EXPRESSION")
            regexVersion
            if (key != "" && text != "") {
                WikiPage.shared.valueRegex(key) { regexVersion++ }?.takeIf { !it.matches(text) }
            } else {
                null
            }
        }
        when {
            warning != null -> AccessoryIcon(Icons.Outlined.WarningAmber, Kwi.colors.orange, tr("Unexpected Format")) {
                val pattern = WikiPage.shared.valuePattern(key) ?: ""
                MessageDisplay.presentAlert(
                    tr("Unexpected Format"),
                    trf("The OpenStreetMap Wiki says values for %@ should match this pattern:\n\n%@", key, pattern),
                    listOf(
                        AlertAction(tr("OK"), AlertAction.Style.cancel),
                        AlertAction(tr("Read more on the Wiki")) { ValueFieldHooks.openUrl(WikiPage.shared.urlFor("Key:$key")) },
                    ),
                )
            }
            OsmTags.isKeySurveyDate(key) -> AccessoryIcon(Icons.Outlined.AddCircleOutline, Kwi.colors.link, null) {
                setAndCommit(surveyDateFormat.format(Date()))
            }
            (OsmTags.isKey(key, "colour") || OsmTags.isKey(key, "color")) && Colors.cssColorForColorName(text.lowercase()) != null -> {
                val col = Colors.cssColorForColorName(text.lowercase())!!
                Box(
                    Modifier
                        .padding(end = 6.dp)
                        .size(22.dp)
                        .background(Color(col.argb()))
                        .border(1.dp, Color.Black),
                )
            }
            presetKey?.type == PresetField.FieldType.schedule && ValueFieldHooks.hasRearCamera() && ValueFieldHooks.openingHoursRecognizer != null ->
                AccessoryIcon(Icons.Outlined.AddCircleOutline, Kwi.colors.link, null) {
                    ValueFieldHooks.openingHoursRecognizer?.invoke { setAndCommit(it) }
                }
            key != "" && text != "" && (
                OsmTags.isKey(key, "website") || OsmTags.isKey(key, "wikipedia") || OsmTags.isKey(key, "wikidata") ||
                    text.startsWith("http://") || text.startsWith("https://")
                ) -> Box(
                Modifier
                    .padding(end = 4.dp)
                    .clip(RoundedCornerShape(15.dp))
                    .border(2.dp, Kwi.colors.link, RoundedCornerShape(15.dp))
                    .clickable { openWebsite(key, text) }
                    .padding(horizontal = 6.dp, vertical = 3.dp),
            ) { Text("🔗", fontSize = 15.sp) }
            // second accessory group
            key == "height" && ValueFieldHooks.hasRearCamera() && ValueFieldHooks.heightPicker != null ->
                AccessoryIcon(Icons.Outlined.AddCircleOutline, Kwi.colors.link, null) {
                    ValueFieldHooks.heightPicker?.invoke { setAndCommit(it) }
                }
            isYesNo && presetKey != null -> SegmentedControl(
                listOf(PresetTranslations.shared.noForLocale, "-", PresetTranslations.shared.yesForLocale),
                yesNoIndex,
                onSelect = { i ->
                    val alternateYes = presetKey.presetValues?.firstOrNull()?.tagValue
                    var newValue: String? = when (i) {
                        0 -> "no"
                        2 -> alternateYes ?: "yes"
                        else -> null
                    }
                    if (presetKey.tagKey == "tunnel" && tags["waterway"] != null) {
                        newValue = if (newValue == "yes") "culvert" else null
                    }
                    setAndCommit(newValue ?: "")
                },
                modifier = Modifier.padding(end = 4.dp),
            )
            units != null && presetKey != null -> {
                val current = OsmTags.alphabeticPortionOf(text.ifEmpty { null })
                    ?: UserPrefs.shared.preferredUnitsForKeys.value?.get(presetKey.tagKey) ?: ""
                val sel = units.indexOfFirst { it.values.contains(current) }.takeIf { it >= 0 }
                SegmentedControl(
                    units.map { it.label },
                    sel,
                    onSelect = { i ->
                        val newUnits = units[i].values.firstOrNull()?.takeIf { it != "" }
                        OsmTags.numericPortionOf(text)?.let { number ->
                            setAndCommit(if (newUnits == null) number else "$number $newUnits")
                        }
                        val dict = HashMap(UserPrefs.shared.preferredUnitsForKeys.value ?: emptyMap())
                        if (newUnits != null) dict[presetKey.tagKey] = newUnits else dict.remove(presetKey.tagKey)
                        UserPrefs.shared.preferredUnitsForKeys.value = dict
                    },
                    modifier = Modifier.padding(end = 4.dp),
                )
            }
            OsmTags.isKey(key, "panoramax") && ValueFieldHooks.hasRearCamera() && ValueFieldHooks.panoramaxPicker != null ->
                AccessoryIcon(Icons.Outlined.CameraAlt, Kwi.colors.link, null) {
                    val photoTags = if (osmIdent != null) mapOf("osm" to osmIdent) else emptyMap()
                    ValueFieldHooks.panoramaxPicker?.invoke(text, photoTags) { setAndCommit(it) }
                }
            (key == "direction" || key == "camera:direction") && ValueFieldHooks.directionPicker != null ->
                AccessoryIcon(Icons.Outlined.AddCircleOutline, Kwi.colors.link, null) {
                    ValueFieldHooks.directionPicker?.invoke(key, text) { setAndCommit(it) }
                }
        }
    }
    @Suppress("UNUSED_EXPRESSION")
    completionVersion
}

@Composable
private fun AccessoryIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color, description: String?, onClick: () -> Unit) {
    Icon(
        icon,
        description,
        tint = tint,
        modifier = Modifier
            .padding(end = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(4.dp)
            .size(24.dp),
    )
}

private fun encodePath(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20").replace("%2F", "/")

fun openWebsite(key: String, value: String) {
    val url: String = when {
        OsmTags.isKey(key, "wikipedia") -> {
            val a = value.split(":")
            if (a.size < 2) return
            "https://${encodePath(a[0])}.wikipedia.org/wiki/" + a.drop(1).joinToString(":") { encodePath(it) }
        }
        OsmTags.isKey(key, "wikidata") -> "https://www.wikidata.org/wiki/" + encodePath(value)
        value.startsWith("http://") || value.startsWith("https://") -> value
        else -> return
    }
    try {
        java.net.URI(url.replace(" ", "%20"))
        ValueFieldHooks.openUrl(url)
    } catch (_: Exception) {
        MessageDisplay.presentAlert(tr("Invalid URL"), null, listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)))
    }
}
