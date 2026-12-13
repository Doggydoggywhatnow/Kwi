// Ports of DeprecatedTags.swift, DiscardedTags.swift, PresetAddressFormat.swift, PresetCategory.swift

package app.kwi.presets

import app.kwi.util.Json

class DeprecatedTags(data: ByteArray) {
    class Entry(val old: Map<String, String>, val replace: Map<String, String>?)

    val entries: List<Entry>

    init {
        val list = Json.parseToNative(String(data, Charsets.UTF_8)) as List<*>
        entries = list.mapNotNull { e ->
            val m = e as Map<*, *>
            @Suppress("UNCHECKED_CAST")
            val old = m["old"] as Map<String, String>
            @Suppress("UNCHECKED_CAST")
            val rep = m["replace"] as? Map<String, String>
            if (old.size == 1) Entry(old, rep) else null
        }
    }

    fun contains(key: String, value: String): Boolean = entries.any {
        val oldValue = it.old[key] ?: return@any false
        oldValue == "*" || oldValue == value
    }
}

class DiscardedTags(data: ByteArray) {
    /** null value means "always" */
    private val entries: Map<String, Set<String>?>

    init {
        val m = Json.parseToNative(String(data, Charsets.UTF_8)) as Map<*, *>
        entries = m.entries.associate { (k, v) ->
            k as String to if (v is Boolean) null else (v as Map<*, *>).keys.map { it as String }.toSet()
        }
    }

    fun shouldDiscard(key: String, value: String): Boolean {
        if (!entries.containsKey(key)) return false
        val values = entries[key] ?: return true
        return values.contains(value)
    }
}

class PresetAddressFormat(val countryCodes: List<String>?, val addressKeys: List<List<String>>) {
    /** Formats a short street-level address from the given tags. */
    fun formattedStreetAddress(tags: Map<String, String>): String? {
        val parts = ArrayList<String>()
        for (row in addressKeys) {
            for (key in row) {
                for (alt in key.split("+")) {
                    val isolated = streetLevelKeys[alt] ?: continue
                    val value = tags["addr:$alt"]
                    if (value.isNullOrEmpty()) continue
                    if (isolated) parts.add("⁨$value⁩") else parts.add(value)
                    break
                }
            }
        }
        return if (parts.isEmpty()) null else parts.joinToString(" ")
    }

    companion object {
        /** Bool value indicates whether the key is "isolated" (mixed-script, e.g. "5A") */
        private val streetLevelKeys = mapOf(
            "housename" to false,
            "housenumber" to true,
            "street" to false,
            "place" to false,
            "unit" to true,
            "block_number" to true,
            "floor" to true,
            "conscriptionnumber" to true,
        )

        @Suppress("UNCHECKED_CAST")
        fun listFrom(data: ByteArray): List<PresetAddressFormat> {
            val list = Json.parseToNative(String(data, Charsets.UTF_8)) as List<Any?>
            return list.map { e ->
                val m = e as Map<String, Any?>
                PresetAddressFormat(m["countryCodes"] as? List<String>, m["format"] as List<List<String>>)
            }
        }
    }
}

class PresetCategory(val categoryID: String, json: Any?, presets: Map<String, PresetFeature>) {
    val iconName: String
    val members: List<PresetFeature>

    init {
        val dict = json as Map<*, *>
        iconName = dict["icon"] as String
        members = (dict["members"] as List<*>).mapNotNull { presets[it as String] }
    }

    val friendlyName: String get() = PresetTranslations.shared.name(this) ?: categoryID
}
