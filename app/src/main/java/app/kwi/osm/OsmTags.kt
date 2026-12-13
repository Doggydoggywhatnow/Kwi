// Port of Shared/OSMModels/OsmTags.swift

package app.kwi.osm

import app.kwi.presets.PresetField
import app.kwi.util.tr
import java.net.URI

object OsmTags {
    private val PrettyTagExpr = Regex("^[abcdefghijklmnopqrstuvwxyz_:;]+$")

    fun PrettyTag(tag: String): String {
        if (PrettyTagExpr.matches(tag)) {
            return tag.replace("_", " ").split(" ").joinToString(" ") { w ->
                w.lowercase().replaceFirstChar { it.uppercase() }
            }
        }
        return tag
    }

    fun isOsmBooleanTrue(value: String?) = value == "true" || value == "yes" || value == "1"
    fun isOsmBooleanFalse(value: String?) = value == "false" || value == "no" || value == "0"

    fun isKey(key: String, variantOf: String): Boolean =
        key == variantOf || key.endsWith(":$variantOf") || key.startsWith("$variantOf:")

    fun isFixme(key: String) = isKey(key, "fixme") || isKey(key, "FIXME")

    fun isFreeformText(key: String) =
        isKey(key, "note") || isKey(key, "comment") || isKey(key, "description") ||
            isFixme(key) || isKey(key, "inscription") || isKey(key, "source")

    fun isName(key: String) = when (key) {
        "name", "alt_name", "old_name" -> true
        else -> key.startsWith("name:")
    }

    private val surveyDateSynonyms = setOf(
        "survey_date", "survey:date", "survey", "lastcheck", "last_checked", "updated", "checked_exists:date",
    )

    fun isKeySurveyDate(key: String): Boolean =
        surveyDateSynonyms.contains(key) || isKey(key, "check_date")

    val tagsToAutomaticallyStrip = setOf(
        "tiger:upload_uuid", "tiger:tlid", "tiger:source", "tiger:separated",
        "geobase:datasetName", "geobase:uuid", "sub_sea:type", "odbl", "odbl:note",
        "yh:LINE_NAME", "yh:LINE_NUM", "yh:STRUCTURE", "yh:TOTYUMONO", "yh:TYPE", "yh:WIDTH_RANK",
    )

    fun IsInterestingKey(key: String): Boolean {
        if (key == "attribution" || key == "created_by" || key == "source" || key == "odbl" ||
            key.startsWith("tiger:") || key.startsWith("source:") || key.startsWith("source_ref") ||
            tagsToAutomaticallyStrip.contains(key)
        ) {
            return false
        }
        return true
    }

    fun StringTruncatedTo255(s: String): String {
        // Swift counts grapheme clusters; code points are a close approximation
        return if (s.codePointCount(0, s.length) < 256) s
        else s.substring(0, s.offsetByCodePoints(0, 255))
    }

    fun DictWithTagsTruncatedTo255(tags: Map<String, String>): Map<String, String> {
        val newDict = HashMap<String, String>(tags.size)
        for ((k, v) in tags) newDict[StringTruncatedTo255(k)] = StringTruncatedTo255(v)
        return newDict
    }

    sealed class MergeOutcome {
        object Identical : MergeOutcome()
        data class Trivial(val tags: Map<String, String>) : MergeOutcome()
        data class Merged(val tags: Map<String, String>) : MergeOutcome()
        object Conflicted : MergeOutcome()
    }

    fun mergeTags(current: Map<String, String>, incoming: Map<String, String>): MergeOutcome {
        if (current == incoming) return MergeOutcome.Identical
        if (current.isEmpty()) return MergeOutcome.Trivial(incoming)
        if (incoming.isEmpty()) return MergeOutcome.Trivial(current)
        val merged = HashMap(current)
        var hasInterestingDifference = false
        for ((key, incomingValue) in incoming) {
            val currentValue = merged[key]
            if (currentValue == null) {
                merged[key] = incomingValue
                if (IsInterestingKey(key)) hasInterestingDifference = true
            } else if (currentValue == incomingValue) {
                // same
            } else if (IsInterestingKey(key)) {
                return MergeOutcome.Conflicted
            }
        }
        return if (hasInterestingDifference) MergeOutcome.Merged(merged) else MergeOutcome.Trivial(merged)
    }

    private val wikipediaUrl = Regex("^https?://([^.]*)(\\.m)?\\.wikipedia\\.org/wiki/([^/]+)$")
    private val wikidataUrl = Regex("^https?://(www|m)\\.wikidata\\.org/wiki/([^/]+)$")

    fun convertWikiUrlToReference(key: String, url: String): String? {
        if (key.startsWith("wikipedia") || key.endsWith(":wikipedia")) {
            val m = wikipediaUrl.matchEntire(url) ?: return null
            val languageCode = m.groupValues[1]
            val pageName = m.groupValues[3]
            if (languageCode.length == 2 && pageName.isNotEmpty()) return "$languageCode:$pageName"
        } else if (key.startsWith("wikidata") || key.endsWith(":wikidata")) {
            val m = wikidataUrl.matchEntire(url) ?: return null
            val pageName = m.groupValues[2]
            if (pageName.isNotEmpty()) return pageName
        }
        return null
    }

    fun stripContactPrefix(key: String, value: String): String? {
        val mailto = "mailto:"
        val tel = "tel:"
        if (isKey(key, "email") && value.startsWith(mailto)) return value.substring(mailto.length)
        if ((isKey(key, "phone") || isKey(key, "fax")) && value.startsWith(tel)) return value.substring(tel.length)
        return null
    }

    fun convertWebsiteValueToHttps(key: String, url: String): String? {
        if (!isKey(key, "website")) return null
        if (url.startsWith("http://") || url.startsWith("https://")) return null
        if (url.contains("://")) return null
        return "https://$url"
    }

    fun fixUpOpeningHours(type: PresetField.FieldType?, value: String): String? {
        if (type != PresetField.FieldType.schedule) return null
        val pieces = value.split("\"").toMutableList()
        var i = 0
        while (i < pieces.size) {
            pieces[i] = fixUpOpeningHoursUnquoted(pieces[i])
            i += 2
        }
        return pieces.joinToString("\"")
    }

    private val openingHoursMonths =
        listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
    private val openingHoursKeywords: Map<String, String> =
        (openingHoursMonths + listOf(
            "Mo", "Tu", "We", "Th", "Fr", "Sa", "Su", "PH", "SH",
            "off", "closed", "open", "unknown", "week",
            "sunrise", "sunset", "dawn", "dusk", "easter",
        )).associateBy { it.lowercase() }

    private fun fixUpOpeningHoursUnquoted(text: String): String {
        val tokens = ArrayList<String>()
        val word = StringBuilder()
        for (c in text) {
            if (c.isWhitespace() || c == ',' || c == ';') {
                if (word.isNotEmpty()) {
                    tokens.add(word.toString())
                    word.clear()
                }
                if (!c.isWhitespace()) tokens.add(c.toString())
            } else {
                word.append(c)
            }
        }
        if (word.isNotEmpty()) tokens.add(word.toString())

        val result = StringBuilder()
        var lastSep: String? = null
        var lastWord = ""
        var lastWordIsDate = false
        var lastWordIsTime = false
        for (token in tokens) {
            if (token == "," || token == ";") {
                result.append(token)
                lastSep = token
                continue
            }
            var w = fixOpeningHoursKeywordCase(token)
            val isDate = lastSep != ";" &&
                (isOpeningHoursDateSelector(lastWord) || (lastSep == "," && lastWordIsDate))
            var isTime = false
            if (!isDate) {
                val time = fixOpeningHoursTimeRange(w)
                if (time != null) {
                    w = time
                    isTime = true
                }
            }
            when (lastSep) {
                null -> {}
                "," -> if (lastWordIsTime && w.firstOrNull()?.isLetter() == true) result.append(" ")
                else -> result.append(" ")
            }
            result.append(w)
            lastSep = " "
            lastWord = w
            lastWordIsDate = isDate
            lastWordIsTime = isTime
        }
        if (result.isEmpty()) return if (text.isEmpty()) "" else " "
        val lead = if (text.first().isWhitespace()) " " else ""
        val trail = if (text.last().isWhitespace()) " " else ""
        return lead + result + trail
    }

    private fun fixOpeningHoursKeywordCase(word: String): String {
        val result = StringBuilder()
        val letters = StringBuilder()
        fun flush() {
            val l = letters.toString()
            result.append(openingHoursKeywords[l.lowercase()] ?: l)
            letters.clear()
        }
        for (c in word) {
            if (c.isLetter()) letters.append(c) else {
                flush()
                result.append(c)
            }
        }
        flush()
        return result.toString()
    }

    private fun isOpeningHoursDateSelector(word: String): Boolean {
        if (word == "week") return true
        val parts = word.split("-")
        val last = parts.lastOrNull() ?: return false
        if (!openingHoursMonths.contains(last)) return false
        return parts.size == 1 || parts[parts.size - 2].lastOrNull()?.isDigit() == true
    }

    private fun fixOpeningHoursTimeRange(word0: String): String? {
        var word = word0
        var suffix = ""
        if (word.endsWith("+")) {
            word = word.dropLast(1)
            suffix = "+"
        }
        val parts = word.split("-")
        if (parts.size > 2) return null
        val times = ArrayList<String>()
        for (part in parts) {
            val a = part.split(":")
            if (a.size > 2) return null
            if (!a.all { s -> s.isNotEmpty() && s.length <= 2 && s.all { it in '0'..'9' } }) return null
            val hour = a[0].toIntOrNull() ?: return null
            if (hour > 24) return null
            val min = if (a.size == 2) a[1].toInt() else 0
            if (!(a.size == 1 || (a[1].length == 2 && min < 60))) return null
            times.add(String.format("%02d:%02d", hour, min))
        }
        return times.joinToString("-") + suffix
    }

    fun numericPortionOf(text: String?): String? {
        val number = text?.split(" ")?.filter { it.isNotEmpty() }?.firstOrNull { it.toDoubleOrNull() != null }
        return if (number.isNullOrEmpty()) null else number
    }

    fun alphabeticPortionOf(text: String?): String? {
        val alphaList = text?.split(" ")?.filter { it != "" && it.toDoubleOrNull() == null } ?: return null
        return if (alphaList.isNotEmpty()) alphaList.joinToString(" ") else null
    }

    data class UnitValue(val label: String, val values: List<String>)

    fun unitsFor(key: String): List<UnitValue>? = when (key) {
        "distance" -> listOf(
            UnitValue(tr("km"), listOf("", "km")),
            UnitValue(tr("mi"), listOf("mi")),
        )
        "ele", "height", "maxheight", "building:height", "roof:height", "width", "maxwidth", "length", "maxlength" ->
            listOf(
                UnitValue(tr("m"), listOf("", "m")),
                UnitValue(tr("ft"), listOf("ft")),
            )
        "maxspeed", "maxspeed:forward", "maxspeed:backward" -> listOf(
            UnitValue(tr("km/h"), listOf("")),
            UnitValue(tr("mph"), listOf("mph")),
        )
        "maxweight" -> listOf(
            UnitValue(tr("t"), listOf("", "t")),
            UnitValue(tr("lbs"), listOf("lbs")),
            UnitValue(tr("kg"), listOf("kg")),
            UnitValue(tr("st"), listOf("st")),
            UnitValue(tr("lt"), listOf("lt")),
        )
        else -> null
    }

    fun stringForTags(tags: Map<String, String>): String = tags.entries.joinToString("") { "${it.key}=${it.value}\n" }

    private val keyRegex = Regex("^[a-zA-Z0-9_:-]+$")

    fun tagsForString(text: String): Map<String, String>? {
        val result = LinkedHashMap<String, String>()
        for (line in text.split("\n").filter { it.isNotEmpty() }) {
            if (line.trim().isEmpty()) continue
            val idx = line.indexOf('=')
            // Swift split omits empty subsequences, so "=x" or "x=" yields fewer than 2 parts
            if (idx <= 0 || idx == line.length - 1) return null
            var k = line.substring(0, idx)
            var v = line.substring(idx + 1)
            if (k.endsWith(" ") && v.startsWith(" ")) {
                k = k.dropLast(1)
                v = v.drop(1)
            }
            result[k] = v
        }

        fun isFakeKeyValuePaste(string: String): Boolean = try {
            val u = URI(string.trim())
            u.scheme != null && u.host != null
        } catch (e: Exception) {
            false
        }

        if (result.isEmpty() ||
            !result.keys.all { it.isNotEmpty() && it.length < 256 } ||
            !result.values.all { it.isNotEmpty() && it.length < 256 } ||
            !result.keys.all { keyRegex.matches(it) } ||
            !result.keys.all { it.first().isLetter() || it.first().isDigit() } ||
            !result.values.all { it == it.trim() } ||
            isFakeKeyValuePaste(text)
        ) {
            return null
        }
        return result
    }
}
