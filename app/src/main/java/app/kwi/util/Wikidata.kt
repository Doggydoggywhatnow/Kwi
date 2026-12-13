// Port of Shared/Utility/Wikidata.swift

package app.kwi.util

import org.json.JSONObject

class WikidataItem(val id: String, val label: String, val description: String?)

object Wikidata {
    private const val API_URL = "https://www.wikidata.org/w/api.php"

    fun isQID(value: String) = Regex("^Q[1-9][0-9]*$").matches(value)

    suspend fun search(text: String, language: String): List<WikidataItem> {
        val lang = language.lowercase()
        val results = searchIn(text, lang)
        if (results == null) {
            val base = lang.split("-").first()
            if (base != lang) return searchIn(text, base) ?: emptyList()
        }
        return results ?: emptyList()
    }

    private suspend fun searchIn(text: String, wikidataLanguage: String): List<WikidataItem>? {
        val url = API_URL.appendingQueryItems(
            linkedMapOf(
                "action" to "wbsearchentities",
                "format" to "json",
                "formatversion" to "2",
                "type" to "item",
                "limit" to "10",
                "search" to text,
                "language" to wikidataLanguage,
                "uselang" to wikidataLanguage,
            ),
        )
        val json = JSONObject(String(Http.data(url)))
        json.optJSONObject("error")?.let { if (it.optString("code") == "badvalue") return null }
        val results = json.optJSONArray("search") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            val r = results.optJSONObject(i) ?: return@mapNotNull null
            val id = r.optString("id").ifEmpty { return@mapNotNull null }
            WikidataItem(id, r.optString("label").ifEmpty { id }, r.optString("description").ifEmpty { null })
        }
    }
}
