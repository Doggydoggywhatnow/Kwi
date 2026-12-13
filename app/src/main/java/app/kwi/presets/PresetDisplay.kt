// Ports of Shared/PresetsDisplay: PresetDisplayGroup, PresetDisplayKey, PresetDisplayValue,
// PresetDisplayKeyUserDefined, PresetDisplayForFeature

package app.kwi.presets

import app.kwi.osm.GEOMETRY
import app.kwi.osm.OsmTags
import app.kwi.util.Json
import app.kwi.util.UserPrefs
import app.kwi.util.tr
import java.text.Collator

sealed class PresetKeyOrGroup {
    class Key(val key: PresetDisplayKey) : PresetKeyOrGroup()
    class Group(val group: PresetDisplayGroup) : PresetKeyOrGroup()

    fun flattenedPresets(): List<PresetDisplayKey> = when (this) {
        is Key -> listOf(key)
        is Group -> group.presetKeys.flatMap { it.flattenedPresets() }
    }
}

class PresetDisplayGroup(
    /** e.g. Address */
    val name: String?,
    val presetKeys: List<PresetKeyOrGroup>,
    val isDrillDown: Boolean = false,
    /** a special group that supports things like left/right/both */
    val usesBoth: Boolean,
) {
    companion object {
        fun merger(p1: PresetDisplayGroup, p2: PresetDisplayGroup, sort: Boolean): PresetDisplayGroup {
            var list = p1.presetKeys + p2.presetKeys
            if (sort) {
                list = list.sortedBy { (it as? PresetKeyOrGroup.Key)?.key?.name ?: "" }
            }
            return PresetDisplayGroup(p1.name, list, usesBoth = p1.usesBoth)
        }
    }

    override fun toString(): String {
        val sb = StringBuilder("${name ?: "<unknown>"}:\n")
        for (k in presetKeys) {
            when (k) {
                is PresetKeyOrGroup.Key -> sb.append("   ${k.key}\n")
                is PresetKeyOrGroup.Group -> sb.append("   ${k.group}\n")
            }
        }
        return sb.toString()
    }

    fun multiComboSummary(dict: Map<String, String>?, isPlaceholder: Boolean): String {
        var summary = ""
        for (p in presetKeys) {
            val preset = (p as? PresetKeyOrGroup.Key)?.key
            val values = preset?.presetValues
            if (preset != null && values != null && values.size == 2 && values[0].tagValue == "yes" && values[1].tagValue == "no") {
                val v = if (isPlaceholder) "yes" else dict?.get(preset.tagKey)
                if (v != null && OsmTags.isOsmBooleanTrue(v)) {
                    summary = if (summary.isEmpty()) preset.name else "$summary, ${preset.name}"
                }
            } else {
                return ""
            }
        }
        return summary
    }
}

class PresetDisplayValue(name: String?, val details: String?, val icon: String?, val tagValue: String) {
    val name: String = name ?: OsmTags.PrettyTag(tagValue)

    override fun toString() = "PresetValue \"${if (name.isEmpty()) tagValue else name}\""

    fun toJson() = mapOf("name" to name, "tagValue" to tagValue)

    companion object {
        fun fromJson(m: Map<*, *>) = PresetDisplayValue(m["name"] as String, null, null, m["tagValue"] as String)
    }
}

open class PresetDisplayKey(
    /** name of the preset, e.g. Hours */
    val name: String,
    /** the type of value, e.g. "roadspeed" */
    val type: PresetField.FieldType,
    /** the key being set, e.g. opening_hours */
    val tagKey: String,
    val defaultValue: String?,
    placeholder: String?,
    val keyboardType: KeyboardType,
    val autocapitalizationType: Capitalize,
    val autocorrectType: Autocorrect,
    presetValues: List<PresetDisplayValue>?,
) {
    /** placeholder text in the text field */
    val placeholder: String = placeholder ?: placeholderForPresets(presetValues) ?: PresetTranslations.shared.unknownForLocale

    /** array of potential values, or null if it's free-form text */
    val presetValues: List<PresetDisplayValue>? = presetValues?.filter {
        !PresetsDatabase.shared.deprecations.contains(tagKey, it.tagValue)
    }

    fun prettyNameForTagValue(value: String): String = presetValues?.firstOrNull { it.tagValue == value }?.name ?: value

    fun tagValueForPrettyName(value: String): String {
        val collator = Collator.getInstance().apply { strength = Collator.PRIMARY }
        return presetValues?.firstOrNull { collator.compare(it.name, value) == 0 }?.tagValue ?: value
    }

    fun isYesNo(): Boolean = when (type) {
        PresetField.FieldType.defaultCheck, PresetField.FieldType.check, PresetField.FieldType.onewayCheck -> true
        else -> false
    }

    override fun toString() = "$tagKey: $name"

    open fun toJson(): MutableMap<String, Any?> = linkedMapOf(
        "name" to name,
        "tagKey" to tagKey,
        "presetList" to (presetValues?.map { it.toJson() } ?: emptyList<Any>()),
        "presetType" to type.name,
    )

    companion object {
        fun placeholderForPresets(presets: List<PresetDisplayValue>?): String? {
            if (presets == null || presets.size <= 1) return null
            val sb = StringBuilder()
            for (i in 0 until minOf(3, presets.size)) {
                val p = presets[i]
                if (p.name.length >= 20) continue
                if (sb.isNotEmpty()) sb.append(", ")
                sb.append(p.name)
            }
            sb.append("...")
            return sb.toString()
        }
    }
}

class PresetDisplayKeyUserDefined(
    /** "" if not used */
    val appliesToKey: String,
    /** "" if not used */
    val appliesToValue: String,
    name: String,
    type: PresetField.FieldType,
    tagKey: String,
    placeholder: String?,
    keyboard: KeyboardType,
    capitalize: Capitalize,
    autocorrect: Autocorrect,
    presetValues: List<PresetDisplayValue>,
) : PresetDisplayKey(name, type, tagKey, null, placeholder, keyboard, capitalize, autocorrect, presetValues) {

    override fun toJson(): MutableMap<String, Any?> = super.toJson().apply {
        put("appliesToKey", appliesToKey)
        put("appliesToValue", appliesToValue)
    }

    companion object {
        fun fromJson(m: Map<*, *>): PresetDisplayKeyUserDefined {
            val values = (m["presetList"] as? List<*>)?.map { PresetDisplayValue.fromJson(it as Map<*, *>) } ?: emptyList()
            val type = (m["presetType"] as? String)?.let { PresetField.FieldType.from(it) }
                ?: if (values.isNotEmpty()) PresetField.FieldType.combo else PresetField.FieldType.text
            return PresetDisplayKeyUserDefined(
                m["appliesToKey"] as? String ?: "",
                m["appliesToValue"] as? String ?: "",
                m["name"] as String,
                type,
                m["tagKey"] as String,
                null,
                KeyboardType.default,
                Capitalize.none,
                Autocorrect.no,
                values,
            )
        }
    }
}

class PresetKeyUserDefinedList private constructor() {
    var list: MutableList<PresetDisplayKeyUserDefined> = load(UserPrefs.shared.userDefinedPresetKeys.value) ?: mutableListOf()
        private set

    init {
        UserPrefs.shared.userDefinedPresetKeys.onChange.subscribe(this) { pref ->
            load(pref.value)?.let { list = it }
        }
    }

    private fun load(data: ByteArray?): MutableList<PresetDisplayKeyUserDefined>? = try {
        if (data == null) null else {
            (Json.parseToNative(String(data)) as List<*>).map { PresetDisplayKeyUserDefined.fromJson(it as Map<*, *>) }.toMutableList()
        }
    } catch (e: Exception) {
        null
    }

    fun save() {
        UserPrefs.shared.userDefinedPresetKeys.value = Json.stringify(list.map { it.toJson() }).toByteArray()
    }

    fun addPreset(preset: PresetDisplayKeyUserDefined, atIndex: Int) = list.add(atIndex, preset)
    fun removePresetAtIndex(index: Int) = list.removeAt(index)

    companion object {
        val shared: PresetKeyUserDefinedList by lazy { PresetKeyUserDefinedList() }
    }
}

class PresetDisplayForFeature(
    /** feature == null if a new object */
    feature: PresetFeature?,
    objectTags: Map<String, String>,
    geometry: GEOMETRY,
    update: (() -> Unit)?,
) {
    val featureName: String = feature?.localizedName ?: ""
    val sectionList = ArrayList<PresetDisplayGroup>()

    fun forEachPresetKey(closure: (PresetDisplayKey) -> Unit) {
        fun each(g: PresetKeyOrGroup) {
            when (g) {
                is PresetKeyOrGroup.Group -> g.group.presetKeys.forEach { each(it) }
                is PresetKeyOrGroup.Key -> closure(g.key)
            }
        }
        for (section in sectionList) for (g in section.presetKeys) each(g)
    }

    fun allPresetKeys(): List<PresetDisplayKey> {
        val list = ArrayList<PresetDisplayKey>()
        forEachPresetKey { list.add(it) }
        return list
    }

    fun sectionCount() = sectionList.size
    fun tagsInSection(index: Int) = sectionList[index].presetKeys.size
    fun presetAtSection(section: Int, row: Int) = sectionList[section].presetKeys[row]

    private fun addPresetsForFieldNames(
        fields: List<String>,
        sort: Boolean,
        objectTags: Map<String, String>,
        geometry: GEOMETRY,
        ignore: List<String>,
        dupSet: MutableSet<String>,
        update: (() -> Unit)?,
    ) {
        for (field in fields) {
            if (!dupSet.add(field)) continue
            val group = PresetsDatabase.shared.presetGroupForField(
                field, objectTags, geometry, AppEnvironment.currentRegion.country, ignore, update,
            ) ?: continue
            // if both this group and the previous don't have a name then merge them
            if ((group.name == null || group.isDrillDown) && sectionList.size > 1) {
                val prev = sectionList.last()
                if (prev.name == null) {
                    sectionList[sectionList.size - 1] = PresetDisplayGroup.merger(prev, group, sort)
                    continue
                }
            }
            sectionList.add(group)
        }
    }

    init {
        // Always start with Type and Name
        val typeTag = PresetDisplayKey(
            tr("Type"), PresetField.FieldType.featureType, "", null, "",
            KeyboardType.default, Capitalize.none, Autocorrect.no, null,
        )
        val nameField = PresetsDatabase.shared.presetFields["name"]
        val nameTag = PresetDisplayKey(
            nameField?.localizedLabel ?: "Name", PresetField.FieldType.text, "name", null, nameField?.localizedPlaceholder,
            KeyboardType.default, Capitalize.words, Autocorrect.no, null,
        )
        sectionList.add(PresetDisplayGroup("Type", listOf(PresetKeyOrGroup.Key(typeTag), PresetKeyOrGroup.Key(nameTag)), usesBoth = false))

        // Add user-defined presets
        val customGroup = ArrayList<PresetKeyOrGroup>()
        for (custom in PresetKeyUserDefinedList.shared.list) {
            if (custom.appliesToKey == "") {
                // accept all
            } else {
                val v = objectTags[custom.appliesToKey] ?: continue
                if (!(custom.appliesToValue == "" || v == custom.appliesToValue)) continue
            }
            customGroup.add(PresetKeyOrGroup.Key(custom))
        }
        if (customGroup.isNotEmpty()) sectionList.add(PresetDisplayGroup(null, customGroup, usesBoth = false))

        if (feature != null) {
            val dupSet = HashSet<String>()
            val ignoreTags = feature.tags.keys.toList()
            addPresetsForFieldNames(fieldsFor(feature.featureID) { it.fields }, false, objectTags, geometry, ignoreTags, dupSet, update)
            // Create a break between the common items and the rare items
            sectionList.add(PresetDisplayGroup(null, emptyList(), usesBoth = false))
            addPresetsForFieldNames(fieldsFor(feature.featureID) { it.moreFields }, false, objectTags, geometry, ignoreTags, dupSet, update)
            // Create a break before universal items
            sectionList.add(PresetDisplayGroup(null, emptyList(), usesBoth = false))
            val uni = PresetsDatabase.shared.presetFields.filter { it.value.universal }.keys.toList()
            addPresetsForFieldNames(uni, true, objectTags, geometry, ignoreTags, dupSet, update)
        }
    }

    companion object {
        fun fieldsFor(featureID: String, fieldGetter: (PresetFeature) -> List<String>?): List<String> {
            @Suppress("UNCHECKED_CAST")
            val fields = PresetsDatabase.shared.inheritedValueOfFeature(featureID, fieldGetter) as? List<String> ?: return emptyList()
            val list = ArrayList<String>()
            for (field in fields) {
                if (field.startsWith("{") && field.endsWith("}")) {
                    list.addAll(fieldsFor(field.substring(1, field.length - 1), fieldGetter))
                } else {
                    list.add(field)
                }
            }
            return list
        }
    }
}
