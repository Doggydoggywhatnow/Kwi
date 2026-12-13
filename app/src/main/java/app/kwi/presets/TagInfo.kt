// Port of Shared/PresetsDatabase/TagInfo.swift

package app.kwi.presets

import app.kwi.osm.OSM_SERVER
import app.kwi.util.ArchivePath
import app.kwi.util.Background
import app.kwi.util.Http
import app.kwi.util.HttpRequest
import app.kwi.util.Json
import app.kwi.util.MainThread
import app.kwi.util.appendingPathComponent
import app.kwi.util.urlQueryEncoded
import org.json.JSONArray
import org.json.JSONObject

class TagInfo {
    private class Result(val date: Long, val result: List<String>)

    private val taginfoCache: HashMap<String, Result> = load()

    private fun save() {
        try {
            val o = JSONObject()
            for ((k, v) in taginfoCache) o.put(k, JSONObject().put("date", v.date).put("result", JSONArray(v.result)))
            ArchivePath.TagInfo.file().writeText(o.toString())
        } catch (e: Exception) {
            println(e)
        }
    }

    private fun load(): HashMap<String, Result> = try {
        val o = JSONObject(ArchivePath.TagInfo.file().readText())
        val m = HashMap<String, Result>()
        for (k in o.keys()) {
            val r = o.getJSONObject(k)
            val a = r.getJSONArray("result")
            m[k] = Result(r.getLong("date"), List(a.length()) { a.getString(it) })
        }
        m
    } catch (e: Exception) {
        HashMap()
    }

    /** search the taginfo database, return cached data immediately, and call update later if it isn't */
    fun taginfoFor(key: String, searchKeys: Boolean, update: (() -> Unit)?): List<String> {
        val cacheKey = key + if (searchKeys) ":K" else ":V"
        val cached = taginfoCache[cacheKey]
        val date = cached?.date ?: 0L
        if (update != null && System.currentTimeMillis() - date > 30L * 24 * 60 * 60 * 1000) {
            taginfoCache[cacheKey] = Result(System.currentTimeMillis(), emptyList())
            taginfoFor(key, searchKeys) { result ->
                taginfoCache[cacheKey] = Result(System.currentTimeMillis(), result)
                update()
                save()
            }
        }
        return cached?.result ?: emptyList()
    }

    /** Fetch the most popular tag keys from taginfo. */
    fun popularKeys(count: Int, update: (() -> Unit)?): List<String> {
        val cacheKey = "popularKeys:$count"
        val cached = taginfoCache[cacheKey]
        val date = cached?.date ?: 0L
        if (update != null && System.currentTimeMillis() - date > 30L * 24 * 60 * 60 * 1000) {
            taginfoCache[cacheKey] = Result(System.currentTimeMillis(), emptyList())
            Background.async {
                try {
                    val url = OSM_SERVER.taginfoUrl.appendingPathComponent("api/4/") +
                        "keys/all?page=1&rp=$count&sortname=count_all&sortorder=desc"
                    val json = JSONObject(String(Http.dataBlocking(HttpRequest(url).setUserAgent())))
                    val data = json.getJSONArray("data")
                    val keys = (0 until data.length()).mapNotNull { data.getJSONObject(it).optString("key", "").ifEmpty { null } }
                    MainThread.async {
                        taginfoCache[cacheKey] = Result(System.currentTimeMillis(), keys)
                        update()
                        save()
                    }
                } catch (e: Exception) {
                }
            }
        }
        return cached?.result ?: emptyList()
    }

    companion object {
        /** search the taginfo database */
        fun taginfoFor(key: String, searchKeys: Boolean, update: (List<String>) -> Unit) {
            Background.async {
                try {
                    val cleanKey = if (searchKeys) key.trim(':') else key
                    val base = OSM_SERVER.taginfoUrl.appendingPathComponent("api/4/")
                    val url = base + if (searchKeys) {
                        "keys/all?query=${cleanKey.urlQueryEncoded()}&page=1&rp=25&sortname=count_all&sortorder=desc"
                    } else {
                        "key/values?key=${cleanKey.urlQueryEncoded()}&page=1&rp=25&sortname=count_all&sortorder=desc"
                    }
                    val json = Json.parseToNative(String(Http.dataBlocking(HttpRequest(url).setUserAgent()))) as? Map<*, *>
                    val results = (json?.get("data") as? List<*>)?.mapNotNull { it as? Map<*, *> } ?: emptyList()
                    val resultList = ArrayList<String>()
                    if (searchKeys) {
                        val totalCount = results.sumOf { (it["count_all"] as? Number)?.toLong() ?: 0L }
                        val minCount = if (totalCount > 100000) 1000 else totalCount / 100
                        for (v in results) {
                            val inWiki = (v["in_wiki"] as? Number)?.toInt() == 1 || v["in_wiki"] == true
                            if (!inWiki && ((v["count_all"] as? Number)?.toLong() ?: 0L) < minCount) continue
                            val k = v["key"] as? String ?: continue
                            if (k.startsWith(key) && k.length > key.length) resultList.add(k)
                        }
                    } else {
                        for (v in results) {
                            val fraction = (v["fraction"] as? Number)?.toDouble() ?: continue
                            if (fraction < 0.001) continue
                            resultList.add(v["value"] as? String ?: continue)
                        }
                    }
                    if (resultList.isNotEmpty()) MainThread.async { update(resultList) }
                } catch (e: Exception) {
                }
            }
        }

        /** search the taginfo database for wiki descriptions */
        fun wikiInfoFor(key: String, value: String, update: (String) -> Unit) {
            Background.async {
                try {
                    val base = OSM_SERVER.taginfoUrl.appendingPathComponent("api/4/")
                    val url = if (value == "") {
                        base + "key/wiki_pages?key=${key.urlQueryEncoded()}"
                    } else {
                        base + "tag/wiki_pages?key=${key.urlQueryEncoded()}&value=${value.urlQueryEncoded()}"
                    }
                    val json = Json.parseToNative(String(Http.dataBlocking(HttpRequest(url).setUserAgent()))) as? Map<*, *>
                    val results = (json?.get("data") as? List<*>)?.mapNotNull { it as? Map<*, *> } ?: emptyList()
                    for (lang in listOf(PresetLanguages.preferredPresetLanguageCode()) + PresetLanguages.preferredLanguageCodes()) {
                        val wiki = results.firstOrNull { it["lang"] == lang } ?: continue
                        val description = wiki["description"] as? String ?: continue
                        MainThread.async { update(description) }
                    }
                } catch (e: Exception) {
                }
            }
        }
    }
}
