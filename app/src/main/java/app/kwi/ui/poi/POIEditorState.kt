// Port of POI/POITabBarController.swift: the state shared by the tabs of the tag editor

package app.kwi.ui.poi

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kwi.osm.GEOMETRY
import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmMember
import app.kwi.osm.OsmRelation
import app.kwi.presets.AppEnvironment
import app.kwi.presets.PresetDisplayForFeature
import app.kwi.presets.PresetDisplayKey
import app.kwi.presets.PresetFeature
import app.kwi.presets.PresetsDatabase
import app.kwi.ui.AlertAction
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.util.UserPrefs
import app.kwi.util.tr

enum class POITab(val rawValue: Int) { commonTags(0), allTags(1), attributes(2), relations(3) }

class POIEditorState(val mainView: MainViewController) {
    val mapView get() = mainView.mapView
    val selection: OsmBaseObject? = mapView.selectedPrimary
    val relationList: List<OsmRelation> = selection?.parentRelations ?: emptyList()

    /** Incremented whenever anything changes that should cause the UI to refresh */
    var version by mutableIntStateOf(0)
        private set

    var keyValueDict: Map<String, String> by mutableStateOf(selection?.tags ?: emptyMap())
        private set

    /** Members the user removed from the selected relation. Like tags, they aren't applied until we commit. */
    var removedMembers: Set<OsmMember> by mutableStateOf(emptySet())

    var preservedFeatureTypeSearchText: String? = null
    var allAutocompleteTagKeys: List<String> = emptyList()
        private set

    private var pickedFeature: PresetFeature? = null
    private var cachedFeature: PresetFeature? = null
    private var featureNeedsMatching = true
    private var cachedPresets: PresetDisplayForFeature? = null

    val geometry: GEOMETRY get() = selection?.geometry() ?: GEOMETRY.POINT

    val tabs: List<POITab> = buildList {
        add(POITab.commonTags)
        add(POITab.allTags)
        if (selection != null) add(POITab.attributes)
        if (selection != null && (selection is OsmRelation || relationList.isNotEmpty())) add(POITab.relations)
    }

    var selectedTab: POITab by mutableStateOf(
        tabs.firstOrNull { it.rawValue == UserPrefs.shared.poiTabIndex.value } ?: POITab.commonTags,
    )

    fun selectTab(tab: POITab) {
        selectedTab = tab
        UserPrefs.shared.poiTabIndex.value = tab.rawValue
    }

    init {
        rebuildAutocompleteTagKeys()
    }

    fun setTags(tags: Map<String, String>) {
        if (tags != keyValueDict) {
            keyValueDict = tags
            featureNeedsMatching = true
            cachedPresets = null
            version++
        }
    }

    /** The user's pick while its tags still match, otherwise the best match for the current tags. */
    val currentFeature: PresetFeature?
        get() {
            if (!featureNeedsMatching) return cachedFeature
            featureNeedsMatching = false
            val location = AppEnvironment.currentRegion
            val picked = pickedFeature
            if (picked != null && picked.matchObjectTagsScore(keyValueDict, geometry, location) > 0) {
                cachedFeature = picked
            } else {
                pickedFeature = null
                cachedFeature = PresetsDatabase.shared.presetFeatureMatching(keyValueDict, geometry, location, includeNSI = true)
            }
            return cachedFeature
        }

    /** Records a feature picked by the user and rewrites the tags for it. */
    fun setFeature(feature: PresetFeature) {
        setTags(feature.objectTagsUpdatedForFeature(keyValueDict, geometry, AppEnvironment.currentRegion))
        pickedFeature = feature
        cachedFeature = feature
        featureNeedsMatching = false
        cachedPresets = null
        version++
    }

    /** The fields for currentFeature, given the current tags. */
    val presetDisplay: PresetDisplayForFeature
        get() {
            cachedPresets?.let { return it }
            val presets = PresetDisplayForFeature(currentFeature, keyValueDict, geometry) {
                // Called when results from TagInfo return, which may be much later.
                cachedPresets = null
                version++
            }
            cachedPresets = presets
            return presets
        }

    val allPresetKeys: List<PresetDisplayKey> get() = presetDisplay.allPresetKeys()

    private fun rebuildAutocompleteTagKeys() {
        val keys = HashSet(PresetsDatabase.shared.allTagKeys())
        keys.addAll(mapView.mapData.tagKeys())
        keys.addAll(PresetsDatabase.shared.taginfoCache.popularKeys(500) { rebuildAutocompleteTagKeys() })
        allAutocompleteTagKeys = keys.toList()
    }

    fun setFeatureKey(key: String, value: String?) {
        if (key == "") return
        val d = HashMap(keyValueDict)
        if (!value.isNullOrEmpty()) d[key] = value else d.remove(key)
        setTags(d)
    }

    fun commitChanges() {
        val relation = selection as? OsmRelation
        if (relation != null && removedMembers.isNotEmpty()) {
            val members = relation.members.filter { !removedMembers.contains(it) }
            mapView.mapData.updateMembersUnsafe(members, relation)
            mapView.editorLayer.setNeedsLayout()
        }
        // don't add a "set tags" undo step if only the members changed
        if (keyValueDict != selection?.tags) {
            mapView.setTagsForCurrentObject(keyValueDict)
        }
    }

    /** Whether there are changes to save */
    fun isTagDictChanged(newDictionary: Map<String, String> = keyValueDict): Boolean {
        if (removedMembers.isNotEmpty()) return true
        val tags = mapView.selectedPrimary?.tags ?: return newDictionary.isNotEmpty() // a brand new object
        return newDictionary != tags
    }

    /** Requested by the UI to dismiss the editor and reopen on a different object */
    var onSwitchSelection: (() -> Unit)? = null

    /** Dismiss and reopen on a different object, such as a parent relation or a relation member. */
    fun switchSelection(obj: OsmBaseObject, currentTags: Map<String, String>) {
        if (isTagDictChanged(currentTags)) {
            MessageDisplay.presentAlert(
                tr("Object modified"),
                tr("You must save or discard changes to the current object before editing its associated relation"),
                listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)),
            )
            return
        }
        val mapView = mapView
        val pin = mapView.pushPin
        if (pin == null) {
            mapView.selectObject(obj)
        } else {
            val transform = mapView.viewPort.mapTransform
            val latLon1 = transform.latLon(forScreenPoint = pin.arrowPoint)
            val latLon = obj.latLonOnObject(latLon1)
            val newPoint = transform.screenPoint(forLatLon = latLon, birdsEye = true)
            mapView.selectObject(obj)
            if (mapView.viewPort.screenBounds.containsPoint(newPoint)) {
                mapView.placePushpin(newPoint, obj)
            }
        }
        mapView.refreshPushpinText()
        onSwitchSelection?.invoke()
    }

    companion object {
        val isSetHighlight = androidx.compose.ui.graphics.Color(0xFF007AFF)
        val isSetDeprecated = androidx.compose.ui.graphics.Color(0xFFFF9500)
        val isSetDiscarded = androidx.compose.ui.graphics.Color(0xFFFF3B30)

        /** The gutter color: null if key or value is empty, red if discarded, orange if deprecated, blue otherwise. */
        fun isSetColor(key: String, value: String): androidx.compose.ui.graphics.Color? {
            if (key.isEmpty() || value.isEmpty()) return null
            if (PresetsDatabase.shared.discarded.shouldDiscard(key, value)) return isSetDiscarded
            if (PresetsDatabase.shared.deprecations.contains(key, value)) return isSetDeprecated
            return isSetHighlight
        }
    }
}
