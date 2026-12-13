// Port of Shared/PresetsDatabase/PresetArea.swift

package app.kwi.presets

import app.kwi.osm.GEOMETRY
import app.kwi.osm.OsmTags
import app.kwi.osm.OsmWay

class PresetArea(presets: Map<String, PresetFeature>) {
    val osmAreaKeys: Map<String, Set<String>>

    init {
        // The ignore list is for keys that imply lines. (We always add area=yes for exceptions)
        val ignore = setOf("barrier", "highway", "footway", "railway", "junction", "traffic_calming", "type")
        val areaKeys = HashMap<String, MutableSet<String>>()
        // keeplist
        for (preset in presets.values) {
            if (preset.tags.size != 1) continue
            val key = preset.tags.keys.first()
            if (ignore.contains(key)) continue
            if (preset.geometry.contains(GEOMETRY.AREA)) areaKeys[key] = HashSet()
        }
        // discardlist
        for (preset in presets.values) {
            for ((key, value) in preset.addTags) {
                if (areaKeys[key] != null && preset.geometry.contains(GEOMETRY.LINE) && value != "*") {
                    areaKeys[key]!!.add(value)
                }
            }
        }
        osmAreaKeys = areaKeys
    }

    fun isArea(way: OsmWay): Boolean {
        val value = way.tags["area"]
        if (value != null) {
            if (OsmTags.isOsmBooleanTrue(value)) return true
            if (OsmTags.isOsmBooleanFalse(value)) return false
        }
        if (!way.isClosed()) return false
        if (way.tags.isEmpty()) return true
        for ((key, v) in way.tags) {
            val area = osmAreaKeys[key]
            if (area != null && !area.contains(v)) return true
            if (osmAreaKeysExceptions[key]?.contains(v) == true) return true
        }
        return false
    }

    /** Add area=yes if necessary. */
    fun needsAreaKey(tags: Map<String, String>, geometry: GEOMETRY, feature: PresetFeature): Boolean {
        if (geometry != GEOMETRY.AREA || feature.addTags["area"] != null) return false
        for ((k, v) in feature.addTags) {
            if (!feature.geometry.contains(GEOMETRY.LINE) && osmAreaKeys[k] != null) return false
            if (osmAreaKeysExceptions[k]?.contains(v) == true) return false
        }
        return true
    }

    companion object {
        val shared: PresetArea by lazy { PresetArea(PresetsDatabase.shared.stdFeatures) }

        private val osmAreaKeysExceptions = mapOf(
            "highway" to setOf("elevator", "rest_area", "services"),
            "public_transport" to setOf("platform"),
            "railway" to setOf("platform", "roundhouse", "station", "traverser", "turntable", "wash"),
            "traffic_calming" to setOf("island"),
            "waterway" to setOf("dam"),
        )
    }
}
