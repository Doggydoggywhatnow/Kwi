// Port of Shared/PresetsDatabase/PresetFeature.swift

package app.kwi.presets

import app.kwi.osm.GEOMETRY
import app.kwi.osm.OsmBaseObject
import java.text.Normalizer

class PresetRelationMemberRole(dict: Map<String, Any?>) {
    val role: String = dict["role"] as String
    val geometry: List<GEOMETRY> = (dict["geometry"] as? List<*>)?.map { GEOMETRY.fromRaw(it as String)!! } ?: emptyList()
    val minCount: Int? = (dict["min"] as? Number)?.toInt()
    val maxCount: Int? = (dict["max"] as? Number)?.toInt()

    @Suppress("UNCHECKED_CAST")
    val matchTags: List<Map<String, String>>? = dict["matchTags"] as? List<Map<String, String>>

    /** Whether an object has the geometry and tags expected for this role */
    fun accepts(obj: OsmBaseObject): Boolean {
        if (geometry.isNotEmpty() && !geometry.contains(obj.geometry())) return false
        val mt = matchTags ?: return true
        return mt.any { d -> d.all { (k, v) -> obj.tags[k]?.let { v == "*" || v == it } ?: false } }
    }

    override fun toString(): String {
        val parts = mutableListOf("role=\"$role\"")
        if (geometry.isNotEmpty()) parts.add("geometry=[${geometry.joinToString(",") { it.rawValue }}]")
        minCount?.let { parts.add("min=$it") }
        maxCount?.let { parts.add("max=$it") }
        return parts.joinToString(" ")
    }
}

class PresetRelationType(dict: Map<String, Any?>) {
    enum class RelationType { boundary, destination_sign, multipolygon, restriction, site, waterway }

    val type: RelationType = RelationType.valueOf(dict["reference"] as String)
    val allowDuplicateMembers: Boolean = dict["allowDuplicateMembers"] as? Boolean ?: false

    @Suppress("UNCHECKED_CAST")
    val memberRoles: List<PresetRelationMemberRole> =
        (dict["members"] as? List<Map<String, Any?>>)?.map { PresetRelationMemberRole(it) } ?: emptyList()

    /** The roles an object can have as the first member of a new relation. */
    fun initialRoles(obj: OsmBaseObject): List<PresetRelationMemberRole> {
        val required = memberRoles.filter { (it.minCount ?: 0) > 0 }
        return (if (required.isEmpty()) memberRoles else required).filter { it.accepts(obj) }
    }

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun from(json: Any?): PresetRelationType? = (json as? Map<String, Any?>)?.let {
            try {
                PresetRelationType(it)
            } catch (e: Exception) {
                null
            }
        }
    }
}

open class PresetFeature(
    val _addTags: Map<String, String>?,
    /** an alias is a localizable alternative to 'name' */
    val aliases: List<String>,
    val expectedVerticesWithRedirect: List<String>?,
    val featureID: String,
    val fieldsWithRedirect: List<String>?,
    val geometry: List<GEOMETRY>,
    /** icon on the map */
    val iconName: String?,
    val locationSet: LocationSet,
    val matchScore: Double,
    val moreFieldsWithRedirect: List<String>?,
    val nameWithRedirect: String,
    /** is from NSI */
    val nsiSuggestion: Boolean,
    val reference: Map<String, String>?,
    val relation: PresetRelationType?,
    val _removeTags: Map<String, String>?,
    /** ID of a preset that should be used instead of this one */
    val replacement: String?,
    val searchable: Boolean,
    val tags: Map<String, String>,
    val terms: List<String>,
) {
    val addTags: Map<String, String> get() = _addTags ?: tags
    val removeTags: Map<String, String> get() = _removeTags ?: addTags

    override fun toString() = featureID

    val localizedName: String
        get() {
            var feature = this
            var guard = 0
            while (feature.nameWithRedirect.startsWith("{") && feature.nameWithRedirect.endsWith("}") && guard++ < 10) {
                val redirect = feature.nameWithRedirect.substring(1, feature.nameWithRedirect.length - 1)
                feature = PresetsDatabase.shared.presetFeatureForFeatureID(redirect) ?: break
            }
            return PresetTranslations.shared.name(feature) ?: feature.nameWithRedirect
        }

    fun localizedRelationRoleLabel(role: String): String? = PresetTranslations.shared.relationRoleLabel(this, role)

    private fun resolveRedirects(list: List<String>?, get: (PresetFeature) -> List<String>?): List<String>? {
        if (list == null) return null
        return list.flatMap {
            if (it.startsWith("{") && it.endsWith("}")) {
                val redirect = it.substring(1, it.length - 1)
                val preset = PresetsDatabase.shared.presetFeatureForFeatureID(redirect)
                if (preset == null) {
                    println("bad preset redirect: $redirect")
                    emptyList()
                } else {
                    get(preset) ?: emptyList()
                }
            } else {
                listOf(it)
            }
        }
    }

    /** Returns null (not empty) when unspecified, so inheritedValueOfFeature can walk up the parent chain. */
    val fields: List<String>? get() = resolveRedirects(fieldsWithRedirect) { it.fields }
    val moreFields: List<String>? get() = resolveRedirects(moreFieldsWithRedirect) { it.moreFields }

    /** Preset IDs expected as vertices of this feature, most common first. */
    val expectedVertices: List<String> get() = resolveRedirects(expectedVerticesWithRedirect) { it.expectedVertices } ?: emptyList()

    fun isGeneric(): Boolean = tags.isEmpty()

    fun friendlyName(): String = localizedName

    fun summary(): String? {
        if (nsiSuggestion) return PresetsDatabase.shared.stdFeatureForNSIPath(featureID)?.localizedName
        val parentID = parentIDofID(featureID)
        return PresetsDatabase.shared.inheritedValueOfFeature(parentID) { it.localizedName } as? String
    }

    fun objectTagsUpdatedForFeature(tags0: Map<String, String>, geometry: GEOMETRY, location: RegionInfoForLocation): Map<String, String> {
        val tags = HashMap(tags0)
        if (this is CustomFeature) {
            val baseFeature = PresetsDatabase.shared.presetFeatureMatching(
                this.tags, geometry, location, includeNSI = false, ignoringCustomFeatures = true,
            )
            if (baseFeature != null && baseFeature.tags.isEmpty()) {
                // Our custom feature is not a specialization of a preset feature, so merge tags
                tags.putAll(this.tags)
                return tags
            }
        }
        val oldFeature = PresetsDatabase.shared.presetFeatureMatching(tags, geometry, location, includeNSI = true)
        if (oldFeature != null) {
            if (oldFeature.featureID.startsWith("$featureID/")) {
                val removals = oldFeature.addTags.keys - addTags.keys
                for (key in removals) tags.remove(key)
            }
            val newKeys = allKeysForAllPresets(more = true).toSet()
            val reducedTags = tags.filterKeys { newKeys.contains(it) }
            var compatibilityScore = oldFeature.matchObjectTagsScore(reducedTags, geometry, location)
            if (compatibilityScore == 0.0) {
                var ancestorID = oldFeature.featureID
                while (compatibilityScore == 0.0) {
                    val lastSlash = ancestorID.lastIndexOf('/')
                    if (lastSlash < 0) break
                    ancestorID = ancestorID.substring(0, lastSlash)
                    PresetsDatabase.shared.presetFeatureForFeatureID(ancestorID)?.let {
                        compatibilityScore = it.matchObjectTagsScore(reducedTags, geometry, location)
                    }
                }
            }
            if (compatibilityScore == 0.0) {
                val oldKeys = oldFeature.allKeysForAllPresets(more = true)
                val removeKeys = oldKeys.toSet().minus(newKeys).filter { !it.startsWith("addr:") }
                for (key in removeKeys) tags.remove(key)
            }
        }

        // add new feature tags
        for ((key, value) in addTags) {
            if (value == "*") {
                if (tags[key] == null) tags[key] = "yes"
            } else {
                tags[key] = value
            }
        }
        // add default values of new feature fields
        for ((key, value) in defaultValuesForGeometry(geometry)) {
            if (tags[key] == null) tags[key] = value
        }
        // add area=yes if it is implied
        if (PresetArea.shared.needsAreaKey(tags, geometry, this)) tags["area"] = "yes"
        // remove any empty values
        return tags.filterValues { it != "" }
    }

    /** Return the PresetField that references the provided tag key. */
    fun fieldContainingTagKey(key: String, more: Boolean): PresetField? {
        val allFields = (fields ?: emptyList()) + (if (more) moreFields ?: emptyList() else emptyList())
        for (fieldName in allFields) {
            val field = PresetsDatabase.shared.presetFields[fieldName] ?: continue
            if (field.key == key || field.keys?.contains(key) == true) return field
        }
        return null
    }

    fun matchesSearchText(searchText: String?, geometry: GEOMETRY): Int? {
        if (searchText == null) return null
        if (!this.geometry.contains(geometry)) return null
        scoreForTextCompare(4, localizedName, searchText)?.let { return it }
        for (term in terms) scoreForTextCompare(2, term, searchText)?.let { return it }
        if (nsiSuggestion) return null
        for (alias in aliases) scoreForTextCompare(3, alias, searchText)?.let { return it }
        scoreForTextCompare(1, featureID, searchText)?.let { return it }
        return null
    }

    fun matchObjectTagsScore(objectTags: Map<String, String>, geometry: GEOMETRY?, location: RegionInfoForLocation): Double {
        if (geometry != null && (!this.geometry.contains(geometry) || !locationSet.overlaps(location))) return 0.0
        var totalScore = 1.0
        val seen = HashSet<String>()
        for ((key, value) in tags) {
            seen.add(key)
            val v = objectTags[key] ?: return 0.0
            if (value == v) {
                totalScore += matchScore
            } else if (value == "*") {
                totalScore += matchScore / 2
            } else {
                return 0.0
            }
        }
        _addTags?.let { add ->
            for ((key, v) in add) {
                if (!seen.contains(key) && objectTags[key] == v) totalScore += matchScore
            }
        }
        return totalScore
    }

    fun defaultValuesForGeometry(geometry: GEOMETRY): Map<String, String> {
        val result = HashMap<String, String>()
        for (fieldName in PresetDisplayForFeature.fieldsFor(featureID) { it.fields }) {
            val field = PresetsDatabase.shared.presetFields[fieldName] ?: continue
            val key = field.key ?: continue
            val def = field.defaultValue ?: continue
            val geom = field.geometry ?: continue
            if (geom.contains(geometry.rawValue)) result[key] = def
        }
        return result
    }

    fun allKeysForAllPresets(more: Boolean): List<String> {
        val f1 = PresetDisplayForFeature.fieldsFor(featureID) { it.fields }
        val f2 = if (more) PresetDisplayForFeature.fieldsFor(featureID) { it.moreFields } else emptyList()
        val k1 = f1.flatMap { PresetsDatabase.shared.presetFields[it]?.allKeys ?: emptyList() }
        val k2 = f2.flatMap { PresetsDatabase.shared.presetFields[it]?.allKeys ?: emptyList() }
        return tags.keys.toList() + k1 + k2
    }

    private var cachedWikiDescriptionLoaded = false
    private var cachedWikiDescription: String? = null

    fun wikiDescription(update: (String) -> Unit): String? {
        if (nsiSuggestion) return null
        if (cachedWikiDescriptionLoaded) return cachedWikiDescription
        cachedWikiDescriptionLoaded = true
        val key: String
        val value: String
        val ref = reference
        if (ref != null) {
            key = ref["key"] ?: return null
            value = ref["value"] ?: ""
        } else if (tags.size == 1) {
            val kv = tags.entries.first()
            key = kv.key
            value = kv.value
        } else {
            return null
        }
        val result = WikiDescriptions.provider(key, value) { desc ->
            cachedWikiDescription = desc
            update(desc)
        }
        cachedWikiDescription = result
        return result
    }

    companion object {
        fun fromJson(featureID: String, jsonDict: Map<String, Any?>, isNSI: Boolean): PresetFeature? {
            @Suppress("UNCHECKED_CAST")
            val tags = jsonDict["tags"] as? Map<String, String> ?: return null
            @Suppress("UNCHECKED_CAST")
            return PresetFeature(
                _addTags = jsonDict["addTags"] as? Map<String, String>,
                aliases = (jsonDict["aliases"] as? String)?.split("\n") ?: emptyList(),
                expectedVerticesWithRedirect = (jsonDict["related"] as? Map<String, Any?>)?.get("expectedVertices") as? List<String>,
                featureID = featureID,
                fieldsWithRedirect = jsonDict["fields"] as? List<String>,
                geometry = (jsonDict["geometry"] as List<String>).mapNotNull { GEOMETRY.fromRaw(it) },
                iconName = jsonDict["icon"] as? String,
                locationSet = LocationSet.fromJson(jsonDict["locationSet"]),
                matchScore = (jsonDict["matchScore"] as? Number)?.toDouble() ?: 1.0,
                moreFieldsWithRedirect = jsonDict["moreFields"] as? List<String>,
                nameWithRedirect = jsonDict["name"] as? String ?: featureID,
                nsiSuggestion = isNSI,
                reference = jsonDict["reference"] as? Map<String, String>,
                relation = PresetRelationType.from(jsonDict["relation"]),
                _removeTags = jsonDict["removeTags"] as? Map<String, String>,
                replacement = jsonDict["replacement"] as? String,
                searchable = jsonDict["searchable"] as? Boolean ?: true,
                tags = tags,
                terms = when (val t = jsonDict["terms"]) {
                    is String -> t.split(",")
                    is List<*> -> t.map { it.toString() }
                    else -> (jsonDict["matchNames"] as? List<String>) ?: emptyList()
                },
            )
        }

        /** NSI v8.0 item with its containing path; parentFeature is the matching standard preset */
        fun fromNSI(path: String, item: Map<String, Any?>, parentFeature: PresetFeature): PresetFeature {
            @Suppress("UNCHECKED_CAST")
            return PresetFeature(
                _addTags = null,
                aliases = emptyList(),
                expectedVerticesWithRedirect = parentFeature.expectedVerticesWithRedirect,
                featureID = "$path/${item["id"]}",
                fieldsWithRedirect = parentFeature.fieldsWithRedirect,
                geometry = parentFeature.geometry,
                iconName = item["icon"] as? String ?: parentFeature.iconName,
                locationSet = item["locationSet"]?.let { LocationSet.fromJson(it) } ?: LocationSet.empty,
                matchScore = (item["matchScore"] as? Number)?.toDouble() ?: 2.0,
                moreFieldsWithRedirect = parentFeature.moreFieldsWithRedirect,
                nameWithRedirect = item["displayName"] as String,
                nsiSuggestion = true,
                reference = null,
                relation = null,
                _removeTags = null,
                replacement = null,
                searchable = true,
                tags = item["tags"] as Map<String, String>,
                terms = (item["matchNames"] as? List<String>) ?: emptyList(),
            )
        }

        /** "highway/residential" returns "highway" */
        fun parentIDofID(featureID: String): String? {
            val i = featureID.lastIndexOf('/')
            return if (i >= 0) featureID.substring(0, i) else null
        }

        private fun fold(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()

        /** base: name=4, alias=3, term=2, featureId=1 */
        private fun scoreForTextCompare(base: Int, text: String, search: String): Int? {
            val t = fold(text)
            val s = fold(search)
            val index = t.indexOf(s)
            if (index < 0) return null
            if (index == 0) return 10 * base + 5
            if (t[index - 1].isWhitespace()) return 10 * base
            return base
        }
    }
}

/** Hook for wiki descriptions of features (implemented by WikiPage/TagInfo) */
object WikiDescriptions {
    var provider: (key: String, value: String, update: (String) -> Unit) -> String? = { key, value, update ->
        TagInfo.wikiInfoFor(key, value, update)
        null
    }
}

/** A feature defined by the user. Port of CustomFeature in POI/CustomFeatureController.swift */
class CustomFeature private constructor(
    featureID: String,
    name: String,
    geometry: List<GEOMETRY>,
    tags: Map<String, String>,
    implied: PresetFeature?,
) : PresetFeature(
    _addTags = null,
    aliases = emptyList(),
    expectedVerticesWithRedirect = implied?.expectedVerticesWithRedirect,
    featureID = featureID,
    fieldsWithRedirect = implied?.fieldsWithRedirect ?: emptyList(),
    geometry = geometry,
    iconName = "CustomFeature",
    locationSet = LocationSet.empty,
    matchScore = implied?.matchScore ?: 1.0,
    moreFieldsWithRedirect = implied?.moreFieldsWithRedirect,
    nameWithRedirect = name,
    nsiSuggestion = false,
    reference = null,
    relation = null,
    _removeTags = null,
    replacement = null,
    searchable = true,
    tags = tags,
    terms = emptyList(),
) {
    constructor(featureID: String, name: String, geometry: List<GEOMETRY>, tags: Map<String, String>) : this(
        featureID, name, geometry, tags,
        PresetsDatabase.shared.presetFeatureMatching(tags, geometry.first(), AppEnvironment.currentRegion, includeNSI = false),
    )

    fun toJson(): Map<String, Any?> = mapOf(
        "featureID" to featureID,
        "name" to localizedName,
        "geometry" to geometry.map { it.rawValue },
        "tags" to tags,
    )

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun fromJson(m: Map<String, Any?>): CustomFeature = CustomFeature(
            m["featureID"] as String,
            m["name"] as String,
            (m["geometry"] as List<String>).mapNotNull { GEOMETRY.fromRaw(it) },
            m["tags"] as Map<String, String>,
        )
    }
}

class CustomFeatureList(list: List<CustomFeature> = emptyList()) {
    val list: MutableList<CustomFeature> = list.toMutableList()

    fun addFeature(feature: CustomFeature, atIndex: Int) = list.add(atIndex, feature)
    fun removeFeatureAtIndex(row: Int) = list.removeAt(row)

    fun save() {
        val json = app.kwi.util.Json.stringify(mapOf("list" to list.map { it.toJson() }))
        app.kwi.util.UserPrefs.shared.userDefinedFeatures.value = json.toByteArray()
    }

    companion object {
        @Suppress("UNCHECKED_CAST")
        fun restore(): CustomFeatureList? = try {
            val data = app.kwi.util.UserPrefs.shared.userDefinedFeatures.value ?: return null
            val m = app.kwi.util.Json.parseToNative(String(data)) as Map<String, Any?>
            CustomFeatureList((m["list"] as List<Map<String, Any?>>).map { CustomFeature.fromJson(it) })
        } catch (e: Exception) {
            null
        }
    }
}
