// Port of Shared/PresetsDatabase/PresetsDatabase.swift and PresetsDisplay/PresetsDatabase+Display.swift

package app.kwi.presets

import app.kwi.osm.GEOMETRY
import app.kwi.osm.OsmTags
import app.kwi.util.Assets
import app.kwi.util.Background
import app.kwi.util.GeoJSONFeatureCollection
import app.kwi.util.GeoJSONGeometry
import app.kwi.util.Json
import app.kwi.util.MainThread
import org.json.JSONObject

sealed class PresetFeatureOrCategory {
    class Category(val category: PresetCategory) : PresetFeatureOrCategory()
    class Feature(val feature: PresetFeature) : PresetFeatureOrCategory()
}

enum class KeyboardType { default, numbersAndPunctuation, decimalPad, numberPad, phonePad, URL, emailAddress }
enum class Capitalize { none, words, sentences, allCharacters }
enum class Autocorrect { default, no, yes }

class PresetsDatabase private constructor() {
    /** these map a FeatureID to a feature */
    val stdFeatures: HashMap<String, PresetFeature>
    var nsiFeatures: Map<String, PresetFeature> = emptyMap()
        private set

    /** these map a tag key to a list of features that require that key */
    val stdFeatureIndex: Map<String, List<PresetFeature>>
    var nsiFeatureIndex: Map<String, List<PresetFeature>>
        private set
    var nsiGeoJson: Map<String, GeoJSONGeometry> = emptyMap()
        private set

    val presetAddressFormats: List<PresetAddressFormat>
    val presetDefaults: Map<GEOMETRY, List<String>>
    val presetCategories: Map<String, PresetCategory>
    val presetFields: Map<String, PresetField>
    val deprecations: DeprecatedTags
    val discarded: DiscardedTags

    val taginfoCache: TagInfo by lazy { TagInfo() }

    val allTagKeysCache: Set<String> by lazy {
        val set = HashSet<String>()
        for (field in presetFields.values) set.addAll(field.allKeys)
        for (feature in stdFeatures.values) set.addAll(feature.tags.keys)
        set.addAll(listOf("official_name", "alt_name", "short_name", "old_name", "reg_name", "nat_name", "loc_name"))
        set
    }

    /** Called when NSI data finishes loading */
    var onNsiLoaded: (() -> Unit)? = null

    init {
        val t0 = System.currentTimeMillis()
        @Suppress("UNCHECKED_CAST")
        val defaults = Json.parseToNative(String(dataForFile("preset_defaults.json"))) as Map<String, List<String>>
        presetDefaults = defaults.entries.associate { (k, v) -> GEOMETRY.fromRaw(k)!! to v }

        val fieldsJson = JSONObject(String(dataForFile("fields.json")))
        val fields = HashMap<String, PresetField>()
        for (k in fieldsJson.keys()) {
            val f = PresetField(k, Json.toMap(fieldsJson.getJSONObject(k)))
            if (f.usage != "changeset") fields[k] = f
        }
        presetFields = fields

        deprecations = DeprecatedTags(dataForFile("deprecated.json"))
        discarded = DiscardedTags(dataForFile("discarded.json"))
        presetAddressFormats = PresetAddressFormat.listFrom(dataForFile("address_formats.json"))

        val presetsJson = JSONObject(String(dataForFile("presets.json")))
        val presets = HashMap<String, PresetFeature>()
        for (k in presetsJson.keys()) {
            PresetFeature.fromJson(k, Json.toMap(presetsJson.getJSONObject(k)), isNSI = false)?.let { presets[k] = it }
        }
        stdFeatures = presets
        stdFeatureIndex = buildTagIndex(listOf(stdFeatures), stdFeatures)

        val catJson = JSONObject(String(dataForFile("preset_categories.json")))
        val cats = HashMap<String, PresetCategory>()
        for (k in catJson.keys()) cats[k] = PresetCategory(k, Json.toMap(catJson.getJSONObject(k)), presets)
        presetCategories = cats

        nsiFeatureIndex = stdFeatureIndex
        println("PresetsDatabase decode = ${(System.currentTimeMillis() - t0) / 1000.0}")
    }

    /** Loads custom features and NSI asynchronously. Called once after `shared` is created. */
    private fun startAsyncLoads() {
        MainThread.async {
            CustomFeatureList.restore()?.let { insertCustomFeatures(it.list) }
            Background.async {
                try {
                    val t0 = System.currentTimeMillis()
                    val root = JSONObject(String(dataForFile("nsi_presets.json")))
                    val nsi = root.getJSONObject("nsi")
                    val nsiPresets = HashMap<String, PresetFeature>()
                    for (path in nsi.keys()) {
                        val parentFeature = stdFeatureForNSIPath(path)
                        if (parentFeature == null) {
                            println("NSI path '$path' has no matching standard preset")
                            continue
                        }
                        val items = nsi.getJSONObject(path).getJSONArray("items")
                        for (i in 0 until items.length()) {
                            val p = PresetFeature.fromNSI(path, Json.toMap(items.getJSONObject(i)), parentFeature)
                            nsiPresets[p.featureID] = p
                        }
                    }
                    val nsiIndex = buildTagIndex(listOf(stdFeatures, nsiPresets), stdFeatures)
                    MainThread.async {
                        nsiFeatures = nsiPresets
                        nsiFeatureIndex = nsiIndex
                        localCacheDirty = true
                        onNsiLoaded?.invoke()
                    }
                    println("NSI decode = ${(System.currentTimeMillis() - t0) / 1000.0}")
                } catch (e: Throwable) {
                    println("NSI load failed: $e")
                }
            }
        }
        Background.async {
            try {
                val geoJson = GeoJSONFeatureCollection.parse(dataForFile("nsi_geojson.json"))
                val dict = HashMap<String, GeoJSONGeometry>()
                for (f in geoJson.features) {
                    val name = f.id ?: continue
                    dict[name] = f.geometry ?: continue
                }
                MainThread.async {
                    nsiGeoJson = dict
                    localCacheDirty = true
                }
            } catch (e: Throwable) {
                println("NSI geojson load failed: $e")
            }
        }
    }

    fun insertCustomFeatures(features: List<CustomFeature>) {
        stdFeatures.entries.removeAll { it.value is CustomFeature }
        for (f in features) stdFeatures[f.featureID] = f
        localCacheDirty = true
    }

    // Cache features in the local region to speed up searches
    private var localRegion = RegionInfoForLocation.none
    var localCacheDirty = false
    private var stdLocal: List<PresetFeature> = emptyList()
    private var nsiLocal: List<PresetFeature> = emptyList()

    fun enumeratePresetsAndNsiIn(region: RegionInfoForLocation, includeNSI: Boolean, block: (PresetFeature) -> Unit) {
        if (region != localRegion || localCacheDirty) {
            localRegion = region
            localCacheDirty = false
            stdLocal = stdFeatures.values.filter { it.searchable && it.locationSet.overlaps(region) }
            nsiLocal = nsiFeatures.values.filter { it.searchable && it.locationSet.overlaps(region) }
        }
        for (v in stdLocal) block(v)
        if (includeNSI) for (v in nsiLocal) block(v)
    }

    /** go up the feature tree and return the first instance of the requested field value */
    fun inheritedValueOfFeature(featureID: String?, fieldGetter: (PresetFeature) -> Any?): Any? {
        var id = featureID
        while (id != null) {
            val feature = presetFeatureForFeatureID(id)
            if (feature != null) fieldGetter(feature)?.let { return it }
            id = PresetFeature.parentIDofID(id)
        }
        return null
    }

    fun presetFeatureForFeatureID(featureID: String): PresetFeature? = stdFeatures[featureID] ?: nsiFeatures[featureID]

    /** Given an NSI tree-prefixed path or featureID, find the closest matching standard preset */
    fun stdFeatureForNSIPath(nsiPath: String): PresetFeature? {
        val slash = nsiPath.indexOf('/')
        var presetID: String? = if (slash >= 0) nsiPath.substring(slash + 1) else ""
        while (presetID != null) {
            stdFeatures[presetID]?.let { return it }
            presetID = PresetFeature.parentIDofID(presetID)
        }
        return null
    }

    /** Returns the address format for the given country code, falling back to the default format. */
    fun addressFormat(countryCode: String): PresetAddressFormat {
        val code = countryCode.lowercase()
        presetAddressFormats.firstOrNull { it.countryCodes?.contains(code) == true }?.let { return it }
        return presetAddressFormats.firstOrNull { it.countryCodes == null } ?: presetAddressFormats[0]
    }

    fun presetFeatureMatching(
        tags: Map<String, String>?,
        geometry: GEOMETRY?,
        location: RegionInfoForLocation,
        includeNSI: Boolean,
        withPresetKey: String? = null,
        ignoringCustomFeatures: Boolean = false,
    ): PresetFeature? {
        val objectTags = tags ?: return null
        var bestFeature: PresetFeature? = null
        var bestScore = 0.0
        val index = if (includeNSI) nsiFeatureIndex else stdFeatureIndex
        val keys = objectTags.keys + listOf("")
        for (key in keys) {
            val list = index[key] ?: continue
            for (feature in list) {
                if (ignoringCustomFeatures && feature is CustomFeature) continue
                var score = feature.matchObjectTagsScore(objectTags, geometry, location)
                if (score <= 0) continue
                if (!feature.searchable) score *= 0.999
                if (score >= bestScore) {
                    if (withPresetKey != null && feature.fieldContainingTagKey(withPresetKey, more = true) == null) continue
                    if (score == bestScore && feature.featureID > bestFeature!!.featureID) continue
                    bestScore = score
                    bestFeature = feature
                }
            }
        }
        // Fallback: if addr: tags are present but nothing specific matched, use the Address preset
        if ((bestFeature == null || bestFeature.isGeneric()) && objectTags.keys.any { it.startsWith("addr:") }) {
            val addressFeature = stdFeatures["address"]
            if (addressFeature != null && (geometry == null || addressFeature.geometry.contains(geometry))) {
                bestFeature = addressFeature
            }
        }
        return bestFeature
    }

    fun featuresMatchingSearchText(
        searchText: String?,
        geometry: GEOMETRY,
        location: RegionInfoForLocation,
        includeNSI: Boolean,
    ): List<Pair<PresetFeature, Int>> {
        val list = ArrayList<Pair<PresetFeature, Int>>()
        enumeratePresetsAndNsiIn(location, includeNSI) { feature ->
            feature.matchesSearchText(searchText, geometry)?.let { list.add(Pair(feature, it)) }
        }
        return list
    }

    // MARK: Display extension

    fun featuresAndCategoriesForGeometry(geometry: GEOMETRY): List<PresetFeatureOrCategory> =
        featuresAndCategoriesForMemberList(presetDefaults[geometry] ?: emptyList())

    fun featuresInCategory(
        category: PresetCategory?,
        searchText: String,
        geometry: GEOMETRY,
        location: RegionInfoForLocation,
        includeNSI: Boolean,
    ): List<PresetFeature> {
        val list: List<Pair<PresetFeature, Int>> = if (category != null) {
            category.members.mapNotNull { f -> f.matchesSearchText(searchText, geometry)?.let { Pair(f, it) } }
        } else {
            featuresMatchingSearchText(searchText, geometry, location, includeNSI)
        }
        return list.sortedWith { o1, o2 ->
            if (o1.second != o2.second) return@sortedWith o2.second.compareTo(o1.second)
            val f1 = o1.first
            val f2 = o2.first
            val diff = (if (f1.nsiSuggestion) 1 else 0) - (if (f2.nsiSuggestion) 1 else 0)
            if (diff != 0) return@sortedWith diff
            if (f1.nsiSuggestion) {
                val b1 = f1.featureID.startsWith("brands/")
                val b2 = f2.featureID.startsWith("brands/")
                if (b1 != b2) return@sortedWith if (b1) -1 else 1
            }
            f1.friendlyName().compareTo(f2.friendlyName(), ignoreCase = true)
        }.map { it.first }
    }

    fun allTagKeys(): Set<String> = allTagKeysCache

    fun allTagValuesForKey(key: String): Set<String> {
        val set = HashSet<String>()
        for (field in presetFields.values) {
            val list = field.options ?: continue
            if (field.key == key || field.keys?.contains(key) == true) set.addAll(list)
        }
        for (feature in stdFeatures.values) feature.tags[key]?.let { set.add(it) }
        set.remove("*")
        return set
    }

    private val allFeatureKeysSet: Set<String> by lazy {
        stdFeatures.values.map { it.featureID.substringBefore('/') }.toSet()
    }

    fun allFeatureKeys(): Set<String> = allFeatureKeysSet

    fun eligibleForAutocomplete(key: String): Boolean {
        if (autocompleteIgnoreList.contains(key)) return false
        for (suffix in autocompleteIgnoreList) {
            if (key.endsWith(suffix) && key.dropLast(suffix.length).endsWith(":")) return false
        }
        return true
    }

    fun featuresAndCategoriesForMemberList(memberList: List<String>): List<PresetFeatureOrCategory> =
        memberList.mapNotNull { featureID ->
            val cat = presetCategories[featureID]
            if (featureID.startsWith("category-") && cat != null) {
                PresetFeatureOrCategory.Category(cat)
            } else {
                presetFeatureForFeatureID(featureID)?.let { PresetFeatureOrCategory.Feature(it) }
            }
        }

    private fun commonPrefixOfMultiKeys(options: List<String>): String {
        if (options.isEmpty()) return ""
        val index = options[0].lastIndexOf(':')
        if (index < 0) return ""
        val prefix = options[0].substring(0, index + 1)
        for (s in options.drop(1)) if (!s.startsWith(prefix)) return ""
        return prefix
    }

    /** a list of keys with yes/no values */
    fun multiComboWith(
        label: String,
        keys: List<String>,
        options: List<String>,
        localizedOptions: Map<String, PresetTranslations.Option>?,
        defaultValue: String?,
    ): PresetDisplayGroup {
        val prefix = commonPrefixOfMultiKeys(options)
        val tags = keys.indices.map { i ->
            val name = localizedOptions?.get(options[i])?.title ?: OsmTags.PrettyTag(options[i].drop(prefix.length))
            PresetKeyOrGroup.Key(
                yesNoPresetKeyWith(name, PresetField.FieldType.check, keys[i], null, defaultValue, null),
            )
        }
        val group = PresetDisplayGroup(label, tags, isDrillDown = true, usesBoth = false)
        return PresetDisplayGroup(null, listOf(PresetKeyOrGroup.Group(group)), isDrillDown = true, usesBoth = false)
    }

    /** a preset value with a supplied list of potential values */
    fun comboWith(
        localizedLabel: String,
        type: PresetField.FieldType,
        key: String,
        options: List<List<String>>,
        localizedOptions: Map<String, PresetTranslations.Option>?,
        icons: Map<String, String>?,
        defaultValue: String?,
        placeholder: String?,
    ): PresetDisplayKey {
        val presetValues = options.flatten().map { value ->
            val opt = localizedOptions?.get(value)
            PresetDisplayValue(opt?.title ?: OsmTags.PrettyTag(value), opt?.description, icons?.get(value), value)
        }
        return PresetDisplayKey(
            localizedLabel, type, key, defaultValue, placeholder,
            KeyboardType.default, Capitalize.none, Autocorrect.no, presetValues,
        )
    }

    /** a yes/no preset */
    fun yesNoPresetKeyWith(
        label: String,
        type: PresetField.FieldType,
        key: String,
        options: List<String>?,
        defaultValue: String?,
        placeholder: String?,
    ): PresetDisplayKey {
        val valueNo = "no"
        val valueYes = if (type == PresetField.FieldType.defaultCheck && options != null && options.size == 2 && options[0] == "undefined") {
            options[1]
        } else {
            "yes"
        }
        val presetValues = listOf(
            PresetDisplayValue(PresetTranslations.shared.yesForLocale, null, null, valueYes),
            PresetDisplayValue(PresetTranslations.shared.noForLocale, null, null, valueNo),
        )
        return PresetDisplayKey(label, type, key, defaultValue, placeholder, KeyboardType.default, Capitalize.none, Autocorrect.no, presetValues)
    }

    fun presetGroupForField(
        fieldName: String,
        objectTags: Map<String, String>,
        geometry: GEOMETRY,
        countryCode: String,
        ignore: List<String>,
        update: (() -> Unit)?,
    ): PresetDisplayGroup? {
        val field = presetFields[fieldName] ?: return null
        field.geometry?.let { if (!it.contains(geometry.rawValue)) return null }
        field.prerequisiteTag?.let { if (!it.isSatisfied(objectTags)) return null }
        field.locationSet?.let { if (!it.contains(countryCode)) return null }

        val key = field.key ?: fieldName
        val label = field.localizedLabel ?: OsmTags.PrettyTag(key)

        when (field.type) {
            PresetField.FieldType.featureType -> return null

            PresetField.FieldType.defaultCheck, PresetField.FieldType.check, PresetField.FieldType.onewayCheck -> {
                val tag = yesNoPresetKeyWith(label, field.type, key, field.options, field.defaultValue, field.localizedPlaceholder)
                return PresetDisplayGroup(null, listOf(PresetKeyOrGroup.Key(tag)), usesBoth = false)
            }

            PresetField.FieldType.radio, PresetField.FieldType.structureRadio, PresetField.FieldType.manyCombo, PresetField.FieldType.multiCombo -> {
                val isMultiCombo = field.type == PresetField.FieldType.multiCombo
                var options = field.options
                if (options == null) {
                    options = taginfoCache.taginfoFor(key, searchKeys = isMultiCombo, update = update)
                } else if (isMultiCombo) {
                    options = options.map { key + it }
                }
                if (isMultiCombo || field.keys != null) {
                    val keys = (if (isMultiCombo) options else field.keys) ?: emptyList()
                    if (keys.size == 1) {
                        val option = options.first()
                        val name = field.localizedOptions?.get(option)?.title ?: OsmTags.PrettyTag(option)
                        val tag = yesNoPresetKeyWith(name, PresetField.FieldType.check, keys.first(), null, field.defaultValue, field.localizedPlaceholder)
                        return PresetDisplayGroup(null, listOf(PresetKeyOrGroup.Key(tag)), usesBoth = false)
                    }
                    return multiComboWith(label, keys, options, field.localizedOptions, field.defaultValue)
                } else {
                    val tag = comboWith(label, field.type, key, listOf(options), field.localizedOptions, field.icons,
                        field.defaultValue, field.localizedPlaceholder)
                    return PresetDisplayGroup(null, listOf(PresetKeyOrGroup.Key(tag)), usesBoth = false)
                }
            }

            PresetField.FieldType.combo, PresetField.FieldType.semiCombo, PresetField.FieldType.networkCombo, PresetField.FieldType.typeCombo, PresetField.FieldType.colour -> {
                if (field.type == PresetField.FieldType.typeCombo && ignore.contains(key)) return null
                val options = field.options ?: emptyList()
                val options2 = taginfoCache.taginfoFor(key, searchKeys = false, update = update).filter { !options.contains(it) }.sorted()
                val tag = comboWith(label, field.type, key, listOf(options, options2), field.localizedOptions, field.icons,
                    field.defaultValue, field.localizedPlaceholder)
                return PresetDisplayGroup(null, listOf(PresetKeyOrGroup.Key(tag)), usesBoth = false)
            }

            PresetField.FieldType.access, PresetField.FieldType.directionalCombo -> {
                val types = field.types ?: emptyMap()
                val localizedOptions = field.localizedOptions ?: emptyMap()
                val options = field.options ?: emptyList()
                val tagList = (field.keys ?: emptyList()).map { k ->
                    PresetKeyOrGroup.Key(
                        comboWith(types[k] ?: OsmTags.PrettyTag(k), field.type, k, listOf(options), localizedOptions, field.icons,
                            field.defaultValue, field.localizedPlaceholder),
                    )
                }
                return PresetDisplayGroup(label, tagList, usesBoth = field.type == PresetField.FieldType.directionalCombo)
            }

            PresetField.FieldType.address -> {
                val numericFields = setOf("block_number", "conscriptionnumber", "floor", "housenumber", "postcode", "unit")
                val format = addressFormat(countryCode)
                val keysForCountry = format.addressKeys.flatten().flatMap { it.split("+") }
                val labels = field.labels
                val placeholders = field.placeholders
                val addrs = keysForCountry.map { addressKey ->
                    val placeholder = labels?.get(addressKey) ?: placeholders?.get(addressKey)
                    val name = if (placeholder != null && placeholder != "123") placeholder else OsmTags.PrettyTag(addressKey)
                    val keyboard = if (numericFields.contains(addressKey)) KeyboardType.numbersAndPunctuation else KeyboardType.default
                    PresetKeyOrGroup.Key(
                        PresetDisplayKey(name, field.type, "$key:$addressKey", field.defaultValue, placeholder,
                            keyboard, Capitalize.words, Autocorrect.no, null),
                    )
                }
                return PresetDisplayGroup(label, addrs, usesBoth = false)
            }

            PresetField.FieldType.text, PresetField.FieldType.number, PresetField.FieldType.integer, PresetField.FieldType.email, PresetField.FieldType.identifier, PresetField.FieldType.textarea, PresetField.FieldType.schedule,
            PresetField.FieldType.tel, PresetField.FieldType.url, PresetField.FieldType.roadheight, PresetField.FieldType.roadspeed, PresetField.FieldType.wikipedia, PresetField.FieldType.wikidata, PresetField.FieldType.date,
            -> {
                var keyboard = KeyboardType.default
                var capitalize = Capitalize.none
                var autocorrect = Autocorrect.no
                when (field.type) {
                    PresetField.FieldType.number, PresetField.FieldType.integer, PresetField.FieldType.roadheight, PresetField.FieldType.roadspeed, PresetField.FieldType.date -> keyboard = KeyboardType.numbersAndPunctuation
                    PresetField.FieldType.tel -> keyboard = KeyboardType.phonePad
                    PresetField.FieldType.url -> keyboard = KeyboardType.URL
                    PresetField.FieldType.email -> keyboard = KeyboardType.emailAddress
                    PresetField.FieldType.textarea -> {
                        capitalize = Capitalize.sentences
                        autocorrect = Autocorrect.yes
                    }
                    PresetField.FieldType.text -> when (field.key) {
                        "architect", "artist_name", "branch", "brand", "destination", "flag:name", "from", "network",
                        "operator", "protection_title", "subject", "to",
                        -> {
                            capitalize = Capitalize.words
                            autocorrect = Autocorrect.default
                        }
                    }
                    else -> {}
                }
                val tag = PresetDisplayKey(label, field.type, key, field.defaultValue, field.localizedPlaceholder,
                    keyboard, capitalize, autocorrect, null)
                return PresetDisplayGroup(null, listOf(PresetKeyOrGroup.Key(tag)), usesBoth = false)
            }

            PresetField.FieldType.localized, PresetField.FieldType.restrictions -> return null
        }
    }

    companion object {
        val shared: PresetsDatabase by lazy {
            val db = PresetsDatabase()
            db.startAsyncLoads()
            db
        }

        fun dataForFile(file: String): ByteArray = Assets.data("presets/$file")

        /** basePresets is always the regular presets; inputList is either regular presets, or both presets and NSI */
        private fun buildTagIndex(
            inputList: List<Map<String, PresetFeature>>,
            basePresets: Map<String, PresetFeature>,
        ): Map<String, List<PresetFeature>> {
            val keys = basePresets.keys.map { it.substringBefore('/') }.toSet()
            val tagIndex = HashMap<String, MutableList<PresetFeature>>()
            for (list in inputList) {
                for (feature in list.values) {
                    var added = false
                    for (key in feature.tags.keys) {
                        if (keys.contains(key)) {
                            tagIndex.getOrPut(key) { ArrayList() }.add(feature)
                            added = true
                        }
                    }
                    if (!added) tagIndex.getOrPut("") { ArrayList() }.add(feature)
                }
            }
            return tagIndex
        }

        private val autocompleteIgnoreList = setOf(
            "capacity", "depth", "ele", "height", "housenumber", "lanes", "maxspeed", "maxweight", "scale",
            "step_count", "unit", "width",
        )
    }
}
