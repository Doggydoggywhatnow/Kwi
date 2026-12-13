// Equivalent of NSLocalizedString / String.localizedStringWithFormat.
//
// Translations come from Go Map!!'s .xcstrings catalogs, converted by
// tools/convert_xcstrings.py into assets/l10n/<lang>.json, keyed by English text.

package app.kwi.util

import org.json.JSONObject
import java.util.Locale

object Localization {
    /** Loads a raw asset file by path, installed by KwiApplication. Null in unit tests. */
    var assetLoader: ((String) -> ByteArray?)? = null

    @Volatile
    private var table: Map<String, String>? = null
    private var tableLanguage: String? = null

    /** Language code override (UserPrefs.preferredLanguage is for presets; this follows the system). */
    fun currentLanguageCandidates(): List<String> {
        val locale = Locale.getDefault()
        val lang = locale.language
        val script = locale.script
        val country = locale.country
        val list = ArrayList<String>()
        if (lang == "zh") {
            if (script == "Hant" || country == "TW" || country == "HK" || country == "MO") {
                if (country == "HK") list.add("zh-Hant-HK")
                list.add("zh-Hant")
            } else {
                list.add("zh-Hans")
            }
        }
        if (country.isNotEmpty()) list.add("$lang-$country")
        if (lang == "nb" || lang == "no") list.add("nb-NO")
        list.add(lang)
        return list
    }

    private fun load(): Map<String, String> {
        val candidates = currentLanguageCandidates()
        val key = candidates.joinToString(",")
        table?.let { if (tableLanguage == key) return it }
        val loader = assetLoader
        var result: Map<String, String> = emptyMap()
        if (loader != null) {
            for (lang in candidates) {
                val data = loader("l10n/$lang.json") ?: continue
                val o = JSONObject(String(data, Charsets.UTF_8))
                val m = HashMap<String, String>(o.length())
                for (k in o.keys()) m[k] = o.getString(k)
                result = m
                break
            }
        }
        table = result
        tableLanguage = key
        return result
    }

    fun string(key: String): String = load()[key] ?: key

    fun plural(key: String, count: Long): String {
        val t = load()
        if (count == 1L) t[key + "\u0000one"]?.let { return it }
        return t[key] ?: key
    }

    /** Convert an iOS format string (%@, %ld, %1$@ ...) to a java.util.Formatter string */
    fun javaFormat(fmt: String): String =
        fmt.replace(Regex("%(\\d+\\$)?(l{1,2}|h|q|z|t|j)?([@dDuUixXoOfeEgGcsSaA%])")) { m ->
            val pos = m.groupValues[1]
            val conv = m.groupValues[3]
            when (conv) {
                "%" -> "%%"
                "@", "S" -> "%${pos}s"
                "D", "u", "U", "i" -> "%${pos}d"
                "O" -> "%${pos}o"
                else -> "%$pos$conv"
            }
        }

    fun format(fmt: String, vararg args: Any?): String = try {
        String.format(javaFormat(fmt), *args.map { a ->
            when (a) {
                is Int -> a.toLong()
                else -> a
            }
        }.toTypedArray())
    } catch (e: Exception) {
        fmt
    }
}

/** NSLocalizedString(key, comment:) */
fun tr(key: String): String = Localization.string(key)

/** String.localizedStringWithFormat(NSLocalizedString(key), args...) */
fun trf(key: String, vararg args: Any?): String {
    val n = args.firstOrNull { it is Int || it is Long }
    val fmt = if (n != null) Localization.plural(key, (n as Number).toLong()) else Localization.string(key)
    return Localization.format(fmt, *args)
}
