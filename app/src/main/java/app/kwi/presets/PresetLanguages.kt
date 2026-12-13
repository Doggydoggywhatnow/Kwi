// Port of Shared/PresetsDatabase/PresetLanguages.swift

package app.kwi.presets

import app.kwi.util.Assets
import app.kwi.util.Json
import app.kwi.util.UserPrefs
import java.util.Locale

object PresetLanguages {
    val languageCodeList: List<String> by lazy {
        Assets.list("presets/translations")
            .filter { it != "coverage.json" && it.endsWith(".json") }
            .map { it.removeSuffix(".json") }
            .filter { languageNameForCode(it) != null }
            .sortedWith { a, b -> (languageNameForCode(a) ?: "").compareTo(languageNameForCode(b) ?: "", ignoreCase = true) }
    }

    /** Percent of preset strings translated for each language */
    val coverage: Map<String, Double> by lazy {
        try {
            (Json.parseToNative(Assets.string("presets/translations/coverage.json")) as Map<*, *>)
                .entries.associate { (k, v) -> k as String to (v as Number).toDouble() }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun preferredLanguageIsDefault(): Boolean = UserPrefs.shared.preferredLanguage.value == null

    /** System preferred languages, as language[-Script] codes */
    var systemLocales: () -> List<Locale> = { listOf(Locale.getDefault()) }

    fun preferredLanguageCodes(): List<String> = systemLocales().map { locale ->
        listOf(locale.language, locale.script).filter { it.isNotEmpty() }.joinToString("-")
    }

    fun preferredLanguageCode(): String = preferredLanguageCodes().firstOrNull() ?: "en"

    fun preferredPresetLanguageCode(): String {
        val code = UserPrefs.shared.preferredLanguage.value
        if (code != null && languageCodeList.contains(code)) return code
        // Bundle.preferredLocalizations equivalent
        val list = languageCodeList
        for (locale in systemLocales()) {
            val candidates = listOfNotNull(
                if (locale.script.isNotEmpty()) "${locale.language}-${locale.script}" else null,
                if (locale.country.isNotEmpty()) "${locale.language}-${locale.country}" else null,
                locale.language,
            )
            for (c in candidates) {
                list.firstOrNull { it.equals(c, ignoreCase = true) }?.let { return it }
            }
            if (locale.language == "zh") {
                val hant = locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")
                list.firstOrNull { it == (if (hant) "zh-TW" else "zh-CN") }?.let { return it }
            }
        }
        return "en"
    }

    /** code is either a language code, or null if the default is requested */
    fun setPreferredLanguageCode(code: String?) {
        UserPrefs.shared.preferredLanguage.value = code
    }

    fun languageNameForCode(code: String): String? {
        val locale = Locale.forLanguageTag(code)
        val name = locale.getDisplayName(locale)
        return if (name.isEmpty() || name == code) null else name
    }

    fun localLanguageNameForCode(code: String): String? {
        val name = Locale.forLanguageTag(code).getDisplayName(Locale.getDefault())
        return if (name.isEmpty()) null else name
    }
}
