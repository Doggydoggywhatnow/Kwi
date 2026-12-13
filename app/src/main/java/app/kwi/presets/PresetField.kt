// Port of Shared/PresetsDatabase/PresetField.swift

package app.kwi.presets

class PresetField(val identifier: String, json: Map<String, Any?>) {

    @Suppress("EnumEntryName")
    enum class FieldType {
        // Special case for the Type field, not part of id-tagging-schema.
        featureType,

        // booleans
        check, defaultCheck, onewayCheck,

        // lists of presets
        radio, structureRadio, manyCombo, multiCombo,

        // multiple choice
        combo, semiCombo, networkCombo, typeCombo, colour,

        // custom
        access, directionalCombo, address, schedule,

        // free form text
        text, number, integer, email, identifier, textarea, tel, url, roadheight, roadspeed, wikipedia, wikidata, date,

        localized, restrictions;

        companion object {
            fun from(s: String): FieldType? = entries.firstOrNull { it.name == s }
        }
    }

    sealed class PrerequisiteTag {
        data class KeyExists(val key: String) : PrerequisiteTag()
        data class KeyValue(val key: String, val value: String) : PrerequisiteTag()
        data class KeyValueNot(val key: String, val valueNot: String) : PrerequisiteTag()
        data class KeyValues(val key: String, val values: List<String>) : PrerequisiteTag()
        data class KeyValuesNot(val key: String, val valuesNot: List<String>) : PrerequisiteTag()
        data class KeyNot(val key: String) : PrerequisiteTag()

        fun isSatisfied(tags: Map<String, String>): Boolean = when (this) {
            is KeyExists -> tags[key] != null
            is KeyValue -> tags[key] == value
            is KeyValueNot -> tags[key] != valueNot
            is KeyValues -> tags[key]?.let { values.contains(it) } ?: false
            is KeyValuesNot -> tags[key]?.let { !valuesNot.contains(it) } ?: true
            is KeyNot -> tags[key] == null
        }

        companion object {
            @Suppress("UNCHECKED_CAST")
            fun from(m: Map<String, Any?>?): PrerequisiteTag? {
                if (m == null) return null
                val key = m["key"] as? String
                if (key != null) {
                    (m["value"] as? String)?.let { return KeyValue(key, it) }
                    (m["valueNot"] as? String)?.let { return KeyValueNot(key, it) }
                    (m["values"] as? List<String>)?.let { return KeyValues(key, it) }
                    (m["valuesNot"] as? List<String>)?.let { return KeyValuesNot(key, it) }
                    return KeyExists(key)
                }
                (m["keyNot"] as? String)?.let { return KeyNot(it) }
                throw IllegalArgumentException("bad preset prerequisiteTag")
            }
        }
    }

    val type: FieldType
    val key: String?
    val keys: List<String>?
    val defaultValue: String?
    val options: List<String>?
    val autoSuggestions: Boolean
    val customValues: Boolean
    val snakeCase: Boolean
    val allowDuplicates: Boolean
    val minValue: Double?
    val maxValue: Double?
    val increment: Double
    val replacement: String?
    val reference: Map<String, String>?
    private val iconsRaw: Map<String, String>?
    val universal: Boolean
    val caseSensitive: Boolean

    // preconditions
    val geometry: List<String>?
    val prerequisiteTag: PrerequisiteTag?
    val locationSet: LocationSet?

    // restrictions
    val urlFormat: String?
    val pattern: String?
    val usage: String?

    private val fieldCrossRefs: Map<String, String>

    init {
        val typeName = json["type"] as String
        type = FieldType.from(typeName) ?: throw IllegalArgumentException("Unknown field type: '$typeName'")
        key = json["key"] as? String
        @Suppress("UNCHECKED_CAST")
        keys = json["keys"] as? List<String>
        defaultValue = json["default"] as? String
        @Suppress("UNCHECKED_CAST")
        options = (json["options"] as? List<Any?>)?.map { it.toString() }
        autoSuggestions = json["autoSuggestions"] as? Boolean ?: true
        customValues = json["customValues"] as? Boolean ?: true
        snakeCase = json["snake_case"] as? Boolean ?: true
        allowDuplicates = json["allowDuplicates"] as? Boolean ?: false
        minValue = (json["minValue"] as? Number)?.toDouble()
        maxValue = (json["maxValue"] as? Number)?.toDouble()
        increment = (json["increment"] as? Number)?.toDouble() ?: 1.0
        replacement = json["replacement"] as? String
        @Suppress("UNCHECKED_CAST")
        reference = json["reference"] as? Map<String, String>
        @Suppress("UNCHECKED_CAST")
        iconsRaw = json["icons"] as? Map<String, String>
        universal = json["universal"] as? Boolean ?: false
        caseSensitive = json["caseSensitive"] as? Boolean ?: false
        @Suppress("UNCHECKED_CAST")
        geometry = json["geometry"] as? List<String>
        @Suppress("UNCHECKED_CAST")
        prerequisiteTag = PrerequisiteTag.from(json["prerequisiteTag"] as? Map<String, Any?>)
        locationSet = json["locationSet"]?.let { LocationSet.fromJson(it) }
        urlFormat = json["urlFormat"] as? String
        pattern = json["pattern"] as? String
        usage = json["usage"] as? String

        val refs = HashMap<String, String>()
        for (refKey in listOf("label", "placeholder", "placeholders", "labels", "stringsCrossReference", "iconsCrossReference")) {
            val v = json[refKey] as? String ?: continue
            if (v.startsWith("{") && v.endsWith("}")) refs[refKey] = v.substring(1, v.length - 1)
        }
        fieldCrossRefs = refs
    }

    val icons: Map<String, String>? get() = crossRef("iconsCrossReference").iconsRaw

    // localizable strings
    val localizedLabel: String? get() = PresetTranslations.shared.label(crossRef("label"))
    val localizedPlaceholder: String? get() = PresetTranslations.shared.placeholder(crossRef("placeholder"))
    val placeholders: Map<String, String>? get() = PresetTranslations.shared.placeholders(crossRef("placeholders"))
    val labels: Map<String, String>? get() = PresetTranslations.shared.labels(crossRef("labels"))
    val localizedOptions: Map<String, PresetTranslations.Option>?
        get() = PresetTranslations.shared.options(crossRef("stringsCrossReference"))
    val types: Map<String, String>? get() = PresetTranslations.shared.types(crossRef("stringsCrossReference"))

    /** Follows the "{field_name}" cross-reference chain for a given property name. */
    fun crossRef(property: String): PresetField {
        var field = this
        while (true) {
            val refId = field.fieldCrossRefs[property] ?: break
            val newField = PresetsDatabase.shared.presetFields[refId] ?: break
            if (newField === this) break
            field = newField
        }
        return field
    }

    val allKeys: List<String>
        get() {
            val k = keys
            return if (k != null) {
                if (key != null) k + key else k
            } else if (key != null) {
                listOf(key)
            } else {
                emptyList()
            }
        }

    override fun toString() = key ?: keys?.joinToString(",") ?: identifier
}
