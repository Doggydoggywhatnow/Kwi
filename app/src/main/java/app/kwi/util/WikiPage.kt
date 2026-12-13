// Port of Shared/Utility/WikiPage.swift

package app.kwi.util

import app.kwi.presets.PresetDisplayForFeature
import app.kwi.presets.PresetLanguages
import app.kwi.presets.PresetsDatabase
import app.kwi.ui.AlertAction
import app.kwi.ui.MessageDisplay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class WikiPage private constructor() {
    private fun wikiPageTitleLanguageFor(code: String): String {
        if (code == "") return ""
        val special = mapOf(
            "en" to "", "de" to "DE:", "es" to "ES:", "fr" to "FR:", "it" to "IT:", "ja" to "JA:",
            "nl" to "NL:", "ru" to "RU:", "zh-CN" to "Zh-hans:", "zh-HK" to "Zh-hant:", "zh-TW" to "Zh-hant:",
        )
        special[code]?.let { return it }
        return code.take(1).uppercase() + code.drop(1).lowercase() + ":"
    }

    private fun wikiLanguageCodeFor(code: String): String {
        val special = mapOf("zh-CN" to "zh-hans", "zh-HK" to "zh-hant", "zh-TW" to "zh-hant")
        return special[code] ?: code.lowercase()
    }

    private suspend fun ifUrlExists(url: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.requestMethod = "HEAD"
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", Http.appUserAgentString)
            val code = conn.responseCode
            conn.disconnect()
            code == 200 || code == 301 || code == 302
        } catch (_: Exception) {
            false
        }
    }

    private fun encodedTag(tag: String): String = URLEncoder.encode(tag, "UTF-8").replace("+", "%20")

    fun urlFor(pageTitle: String): String = "https://wiki.openstreetmap.org/wiki/" + pageTitle.replace(" ", "_")

    suspend fun bestWikiPage(tagKey0: String, tagValue0: String, language0: String): String? {
        val language = wikiPageTitleLanguageFor(language0)
        val tagKey = encodedTag(tagKey0)
        val tagValue = encodedTag(tagValue0)
        val pageList = ArrayList<String>()
        pageList.add("${language}Tag:$tagKey=$tagValue")
        if (language != "") pageList.add("Tag:$tagKey=$tagValue")
        pageList.add("${language}Key:$tagKey")
        if (language != "") pageList.add("Key:$tagKey")
        val base = "https://wiki.openstreetmap.org/wiki/"
        val exists = coroutineScope { pageList.map { p -> async { ifUrlExists(base + p) } }.awaitAll() }
        return pageList.indices.firstOrNull { exists[it] }?.let { base + pageList[it] }
    }

    private class KeyValueDescription(val description: String, val imagePath: String, val pageTitle: String)

    class KeyValueMetadata(
        val key: String,
        val value: String,
        val pageTitle: String,
        val description: String,
        val imagePath: String,
    )

    private val descriptionCache = PersistentWebCache<KeyValueDescription>("wikiTagStore", 10_000_000, 14.0)

    private class TagValueRegex(val regex: Regex?, val pattern: String?)

    private val valueFormatCache = PersistentWebCache<TagValueRegex>("wikiValueFormatStore", 1_000_000, 14.0)

    fun resetCache() {
        descriptionCache.removeAllObjects()
        valueFormatCache.removeAllObjects()
    }

    /** Returns the P13 value-format regex for key, as declared on the OSM wiki */
    fun valueRegex(key: String, update: () -> Unit): Regex? = valueFormatEntry(key, update)?.regex

    /** The pattern as written on the wiki (without the anchors we add) */
    fun valuePattern(key: String): String? = valueFormatCache.peek(key)?.pattern

    private fun valueFormatEntry(key: String, update: () -> Unit): TagValueRegex? = valueFormatCache.obj(
        key,
        fallbackURL = {
            "https://wiki.openstreetmap.org/w/api.php".appendingQueryItems(
                linkedMapOf(
                    "action" to "wbgetentities",
                    "sites" to "wiki",
                    "titles" to "Key:" + key.replace("_", " "),
                    "props" to "claims|sitelinks",
                    "format" to "json",
                ),
            )
        },
        objectForData = { data ->
            try {
                val json = JSONObject(String(data))
                val entities = json.optJSONObject("entities")
                val entity = entity(entities, "Key:")
                val pattern = entity?.let { valueFor("P13", it, "") }
                if (pattern == null) {
                    TagValueRegex(null, null)
                } else {
                    try {
                        TagValueRegex(Regex("^($pattern)$"), pattern)
                    } catch (_: Exception) {
                        TagValueRegex(null, null)
                    }
                }
            } catch (_: Exception) {
                null
            }
        },
        completion = { r -> if (r.getOrNull()?.regex != null) update() },
    )

    private fun propertyListFor(property: String, entity: JSONObject): JSONArray? =
        entity.optJSONObject("claims")?.optJSONArray(property)

    private fun valueFor(property: String, entity: JSONObject, langQID: String): String? {
        val list = propertyListFor(property, entity) ?: return null
        val items = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
        val locale = items.firstOrNull {
            val p26 = it.optJSONObject("qualifiers")?.optJSONArray("P26")
            val id = p26?.optJSONObject(0)?.optJSONObject("datavalue")?.optJSONObject("value")?.optString("id")
            id != null && id == langQID
        }
        val preferred = items.firstOrNull { it.optString("rank") == "preferred" } ?: items.firstOrNull()
        val best = locale ?: preferred ?: return null
        val v = best.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.opt("value")
        return v as? String
    }

    private fun valuesForP31(entity: JSONObject): Map<String, String>? {
        val list = propertyListFor("P31", entity) ?: return null
        val result = HashMap<String, String>()
        for (i in 0 until list.length()) {
            val v = list.optJSONObject(i)?.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optJSONObject("value") ?: continue
            val language = v.optString("language").ifEmpty { null } ?: continue
            val text = v.optString("text").ifEmpty { null } ?: continue
            result[language] = text
        }
        return result
    }

    private fun entity(entities: JSONObject?, titlePrefix: String): JSONObject? {
        entities ?: return null
        for (k in entities.keys()) {
            val q = entities.optJSONObject(k) ?: continue
            val title = q.optJSONObject("sitelinks")?.optJSONObject("wiki")?.optString("title") ?: continue
            if (title.startsWith(titlePrefix)) return q
        }
        return null
    }

    private fun descriptionForJson(data: ByteArray, language: String, imageWidth: Int): KeyValueDescription? {
        val json = try {
            JSONObject(String(data))
        } catch (_: Exception) {
            return null
        }
        val entities = json.optJSONObject("entities") ?: return null
        val langWiki = wikiLanguageCodeFor(language)
        val langQID = entity(entities, "Locale:")?.optString("id") ?: ""
        val entity = entity(entities, "Tag:") ?: entity(entities, "Key:") ?: return null
        var description = ""
        entity.optJSONObject("descriptions")?.let { d ->
            val dict = d.optJSONObject(langWiki) ?: d.optJSONObject("en")
            description = dict?.optString("value") ?: ""
        }
        var imageName = ""
        var imagePath = ""
        valueFor("P4", entity, langQID)?.let {
            imageName = encodedTag(it)
            imagePath = "https://commons.wikimedia.org/w/index.php"
        }
        if (imageName == "") {
            valueFor("P28", entity, langQID)?.let {
                imageName = encodedTag(it)
                imagePath = "https://wiki.openstreetmap.org/w/index.php"
            }
        }
        if (imagePath != "") imagePath = "$imagePath?title=Special:Redirect/file/$imageName&width=$imageWidth"
        val pageTitles = valuesForP31(entity) ?: emptyMap()
        val pageTitle = pageTitles[langWiki] ?: pageTitles["en"] ?: ""
        if (description == "" && imagePath == "" && pageTitle == "") return null
        return KeyValueDescription(description, imagePath, pageTitle)
    }

    fun wikiDataFor(key: String, value: String, language: String, imageWidth: Int, update: (KeyValueMetadata?) -> Unit): KeyValueMetadata? {
        val meta = descriptionCache.obj(
            "$language:$key=$value",
            fallbackURL = {
                val titles = ArrayList<String>()
                titles.add("Key:$key")
                if (value != "") titles.add("Tag:$key=$value")
                val otherLang = wikiLanguageCodeFor(language)
                val languages = if (otherLang == "") listOf("en") else listOf(otherLang, "en")
                if (otherLang != "") titles.add("Locale:$otherLang")
                "https://wiki.openstreetmap.org/w/api.php".appendingQueryItems(
                    linkedMapOf(
                        "action" to "wbgetentities",
                        "sites" to "wiki",
                        "titles" to titles.joinToString("|") { it.replace("_", " ") },
                        "languages" to languages.joinToString("|") { it.replace("_", " ") },
                        "format" to "json",
                    ),
                )
            },
            objectForData = { descriptionForJson(it, language, imageWidth) },
            completion = { r ->
                val d = r.getOrNull()
                if (d == null || d.description == "") update(null) else update(KeyValueMetadata(key, value, d.pageTitle, d.description, d.imagePath))
            },
        ) ?: return null
        return KeyValueMetadata(key, value, meta.pageTitle, meta.description, meta.imagePath)
    }

    /** The user pressed the info button for a key/value pair */
    fun pressed(key: String, value: String, geometry: app.kwi.osm.GEOMETRY, openUrl: (String) -> Unit, done: () -> Unit = {}) {
        if (key.isEmpty()) {
            done()
            return
        }
        val region = app.kwi.presets.AppEnvironment.currentRegion
        val feature = PresetsDatabase.shared.presetFeatureMatching(mapOf(key to value), geometry, region, includeNSI = false)
        val featureName: String? = if (feature != null && feature.tags.isNotEmpty()) {
            feature.localizedName
        } else {
            val all = PresetDisplayForFeature(feature, mapOf(key to value), geometry, null)
            all.allPresetKeys().firstOrNull { it.tagKey == key }?.name
        }

        fun openBest() {
            val lang = PresetLanguages.preferredLanguageCode()
            CoroutineScope(Dispatchers.Main).launch {
                bestWikiPage(key, value, lang)?.let(openUrl)
            }
        }

        fun showPopup(description: String?, wikiPageTitle: String?) {
            done()
            if (description != null) {
                val tag = "$key=${value.ifEmpty { "*" }}"
                MessageDisplay.presentAlert(
                    featureName ?: "",
                    "$tag\n\n$description",
                    listOf(
                        AlertAction(tr("OK"), AlertAction.Style.cancel),
                        AlertAction(tr("Read more on the Wiki")) {
                            if (!wikiPageTitle.isNullOrEmpty()) openUrl(urlFor(wikiPageTitle)) else openBest()
                        },
                    ),
                )
            } else {
                openBest()
            }
        }

        val languageCode = PresetLanguages.preferredLanguageCode()
        wikiDataFor(key, value, languageCode, 24) { data -> showPopup(data?.description, data?.pageTitle) }
            ?.let { showPopup(it.description, it.pageTitle) }
    }

    companion object {
        val shared = WikiPage()
    }
}
