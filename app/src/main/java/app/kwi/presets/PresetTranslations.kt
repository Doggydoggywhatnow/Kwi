// Port of Shared/PresetsDatabase/PresetTranslations.swift

package app.kwi.presets

import app.kwi.util.Assets
import app.kwi.util.removingDuplicatedItems
import app.kwi.util.tr
import org.json.JSONObject

class PresetTranslations private constructor() {
    private val languageDict = HashMap<String, JSONObject?>() // language -> "presets" object
    var yesForLocale = "Yes"
        private set
    var noForLocale = "No"
        private set
    var unknownForLocale = "Unknown"
        private set

    var languageCodes: List<String> = emptyList()
        private set

    class Option(val title: String?, val description: String?)

    fun setLanguage(code: String) {
        languageCodes = if (code.contains("-")) {
            listOf(code, code.substringBefore("-"), "en").removingDuplicatedItems().distinct()
        } else {
            listOf(code, "en").distinct()
        }
        for (lang in languageCodes) {
            if (languageDict.containsKey(lang)) continue
            val data = Assets.dataOrNull("presets/translations/$lang.json")
            if (data == null) {
                languageDict[lang] = null
                continue
            }
            val root = JSONObject(String(data, Charsets.UTF_8))
            for (k in root.keys()) languageDict[k] = root.getJSONObject(k).optJSONObject("presets")
            if (!languageDict.containsKey(lang)) languageDict[lang] = null
        }
        yesForLocale = firstString { fields(it)?.optJSONObject("internet_access")?.optJSONObject("options")?.let { o -> optionTitle(o.opt("yes")) } } ?: "Yes"
        noForLocale = firstString { fields(it)?.optJSONObject("internet_access")?.optJSONObject("options")?.let { o -> optionTitle(o.opt("no")) } } ?: "No"
        unknownForLocale = tr("Unknown")
    }

    private fun optionTitle(v: Any?): String? = when (v) {
        is String -> v
        is JSONObject -> v.optString("title", "").ifEmpty { null }
        else -> null
    }

    private fun presets(lang: String): JSONObject? = languageDict[lang]
    private fun fields(lang: String): JSONObject? = presets(lang)?.optJSONObject("fields")

    private fun firstString(get: (String) -> String?): String? {
        for (l in languageCodes) get(l)?.let { return it }
        return null
    }

    private fun stringMap(o: JSONObject?): Map<String, String>? {
        if (o == null) return null
        val m = LinkedHashMap<String, String>()
        for (k in o.keys()) m[k] = o.optString(k)
        return m
    }

    private fun field(lang: String, field: PresetField): JSONObject? = fields(lang)?.optJSONObject(field.identifier)

    fun name(category: PresetCategory): String? = firstString {
        presets(it)?.optJSONObject("categories")?.optJSONObject(category.categoryID)?.optString("name", "")?.ifEmpty { null }
    }

    fun name(feature: PresetFeature): String? = firstString {
        presets(it)?.optJSONObject("presets")?.optJSONObject(feature.featureID)?.optString("name", "")?.ifEmpty { null }
    }

    fun terms(feature: PresetFeature): List<String>? {
        for (l in languageCodes) {
            val t = presets(l)?.optJSONObject("presets")?.optJSONObject(feature.featureID)?.opt("terms") ?: continue
            return when (t) {
                is String -> t.split(",").map { it.trim() }
                is org.json.JSONArray -> List(t.length()) { t.getString(it) }
                else -> null
            }
        }
        return null
    }

    fun relationRoleLabel(feature: PresetFeature, role: String): String? = firstString {
        presets(it)?.optJSONObject("presets")?.optJSONObject(feature.featureID)?.optJSONObject("relation")
            ?.optJSONObject("role_labels")?.optString(role, "")?.ifEmpty { null }
    }

    fun label(field: PresetField): String? = firstString { field(it, field)?.optString("label", "")?.ifEmpty { null } }
    fun placeholder(field: PresetField): String? = firstString { field(it, field)?.optString("placeholder", "")?.ifEmpty { null } }

    fun placeholders(field: PresetField): Map<String, String>? {
        for (l in languageCodes) stringMap(field(l, field)?.optJSONObject("placeholders"))?.let { return it }
        return null
    }

    fun labels(field: PresetField): Map<String, String>? {
        for (l in languageCodes) stringMap(field(l, field)?.optJSONObject("labels"))?.let { return it }
        return null
    }

    fun options(field: PresetField): Map<String, Option>? {
        for (l in languageCodes) {
            val o = field(l, field)?.optJSONObject("options") ?: continue
            val m = LinkedHashMap<String, Option>()
            for (k in o.keys()) {
                when (val v = o.get(k)) {
                    is String -> m[k] = Option(v, null)
                    is JSONObject -> m[k] = Option(v.optString("title", "").ifEmpty { null }, v.optString("description", "").ifEmpty { null })
                }
            }
            return m
        }
        return null
    }

    fun types(field: PresetField): Map<String, String>? {
        for (l in languageCodes) stringMap(field(l, field)?.optJSONObject("types"))?.let { return it }
        return null
    }

    companion object {
        val shared: PresetTranslations by lazy {
            val me = PresetTranslations()
            me.setLanguage(PresetLanguages.preferredPresetLanguageCode())
            me
        }
    }
}
