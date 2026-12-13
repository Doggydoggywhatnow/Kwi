// Port of Shared/EditorLayer/EditorFilters.swift

package app.kwi.editor

import app.kwi.osm.GEOMETRY
import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmRelation
import app.kwi.osm.OsmWay
import app.kwi.util.NotificationService
import app.kwi.util.Pref
import app.kwi.util.UserPrefs
import app.kwi.util.notify

class EditorFilters {
    val onChange = NotificationService<Unit>()
    private val prefs = UserPrefs.shared

    private fun save(pref: Pref<Boolean>, value: Boolean) {
        pref.value = value
        onChange.notify()
    }

    var enableObjectFilters = prefs.editor_enableObjectFilters.value ?: false
        set(v) {
            field = v
            UserPrefs.shared.editor_enableObjectFilters.value = v
            onChange.notify()
        }
    var showLevel = prefs.editor_showLevel.value ?: true
        set(v) { field = v; save(prefs.editor_showLevel, v) }
    var showPoints = prefs.editor_showPoints.value ?: true
        set(v) { field = v; save(prefs.editor_showPoints, v) }
    var showTrafficRoads = prefs.editor_showTrafficRoads.value ?: true
        set(v) { field = v; save(prefs.editor_showTrafficRoads, v) }
    var showServiceRoads = prefs.editor_showServiceRoads.value ?: true
        set(v) { field = v; save(prefs.editor_showServiceRoads, v) }
    var showPaths = prefs.editor_showPaths.value ?: true
        set(v) { field = v; save(prefs.editor_showPaths, v) }
    var showBuildings = prefs.editor_showBuildings.value ?: true
        set(v) { field = v; save(prefs.editor_showBuildings, v) }
    var showLanduse = prefs.editor_showLanduse.value ?: true
        set(v) { field = v; save(prefs.editor_showLanduse, v) }
    var showBoundaries = prefs.editor_showBoundaries.value ?: true
        set(v) { field = v; save(prefs.editor_showBoundaries, v) }
    var showWater = prefs.editor_showWater.value ?: true
        set(v) { field = v; save(prefs.editor_showWater, v) }
    var showRail = prefs.editor_showRail.value ?: true
        set(v) { field = v; save(prefs.editor_showRail, v) }
    var showPower = prefs.editor_showPower.value ?: true
        set(v) { field = v; save(prefs.editor_showPower, v) }
    var showPastFuture = prefs.editor_showPastFuture.value ?: true
        set(v) { field = v; save(prefs.editor_showPastFuture, v) }
    var showOthers = prefs.editor_showOthers.value ?: true
        set(v) { field = v; save(prefs.editor_showOthers, v) }

    /** range of levels for building level */
    var showLevelRange = prefs.editor_showLevelRange.value ?: ""
        set(v) {
            field = v
            UserPrefs.shared.editor_showLevelRange.value = v
            onChange.notify()
        }

    private val traffic_roads = setOf(
        "motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link", "secondary",
        "secondary_link", "tertiary", "tertiary_link", "residential", "unclassified", "living_street",
    )
    private val service_roads = setOf("service", "road", "track")
    private val paths = setOf("path", "footway", "cycleway", "bridleway", "steps", "pedestrian", "corridor")
    private val past_futures = setOf(
        "proposed", "planned", "construction", "disused", "abandoned", "was",
        "dismantled", "razed", "demolished", "destroyed", "removed", "obliterated", "intermittent",
    )
    private val past_futures_whitelist = mapOf("craft" to "construction", "company" to "construction")
    private val parking_buildings = setOf("multi-storey", "sheds", "carports", "garage_boxes")
    private val natural_water = setOf("water", "coastline", "bay")
    private val landuse_water = setOf("pond", "basin", "reservoir", "salt_pond")
    private val landuse_amenity = setOf(
        "bicycle_parking", "college", "grave_yard", "hospital", "marketplace", "motorcycle_parking",
        "parking", "place_of_worship", "prison", "school", "university",
    )

    fun predicateForFilters(): (OsmBaseObject) -> Boolean {
        var predLevel: ((OsmBaseObject) -> Boolean)? = null
        val levelFilter = if (showLevel) levels(showLevelRange) else null
        if (levelFilter != null && levelFilter.isNotEmpty()) {
            predLevel = { obj ->
                val objectLevel = obj.tags["level"]
                if (objectLevel == null) {
                    true
                } else {
                    val floorSet = if (objectLevel.contains(";")) objectLevel.split(";") else null
                    val floor = if (floorSet == null) objectLevel.toDoubleOrNull() ?: 0.0 else 0.0
                    levelFilter.any { range ->
                        if (range.size == 1) {
                            floorSet?.any { (it.toDoubleOrNull() ?: 0.0) == range[0] } ?: (floor == range[0])
                        } else {
                            floorSet?.any { (it.toDoubleOrNull() ?: 0.0) in range[0]..range[1] } ?: (floor in range[0]..range[1])
                        }
                    }
                }
            }
        }

        fun isRoadOrPath(h: String?) = h != null && (traffic_roads.contains(h) || service_roads.contains(h) || paths.contains(h))
        val predPoints = { o: OsmBaseObject -> (o as? OsmNode)?.wayCount == 0 }
        val predTrafficRoads = { o: OsmBaseObject -> o.tags["highway"]?.let { o is OsmWay && traffic_roads.contains(it) } ?: false }
        val predServiceRoads = { o: OsmBaseObject -> o.tags["highway"]?.let { o is OsmWay && service_roads.contains(it) } ?: false }
        val predPaths = { o: OsmBaseObject -> o.tags["highway"]?.let { o is OsmWay && paths.contains(it) } ?: false }
        val predBuildings = { o: OsmBaseObject ->
            val b = o.tags["building"]
            (b != null && b != "no") || (o.tags["parking"]?.let { parking_buildings.contains(it) } ?: false) ||
                o.tags["building:part"] != null || o.tags["amenity"] == "shelter"
        }
        val predWater = { o: OsmBaseObject ->
            (o.tags["natural"]?.let { natural_water.contains(it) } ?: false) ||
                (o.tags["landuse"]?.let { landuse_water.contains(it) } ?: false) || o.tags["waterway"] != null
        }
        val predLanduse = { o: OsmBaseObject ->
            if (o.geometry() != GEOMETRY.AREA) {
                false
            } else {
                val has = (o.tags["amenity"]?.let { landuse_amenity.contains(it) } ?: false) ||
                    o.tags["landuse"] != null || o.tags["leisure"] != null || o.tags["natural"] != null
                has && !predBuildings(o) && o.tags["building:part"] == null && o.tags["indoor"] == null &&
                    o.tags["piste:type"] == null && !predWater(o)
            }
        }
        val predBoundaries = { o: OsmBaseObject ->
            val has = (o is OsmWay && o.tags["boundary"] != null) || (o is OsmRelation && o.tags["type"] == "boundary")
            has && !isRoadOrPath(o.tags["highway"]) && o.tags["waterway"] == null && o.tags["railway"] == null &&
                o.tags["landuse"] == null && o.tags["natural"] == null && o.tags["building"] == null && o.tags["power"] == null
        }
        val predRail = { o: OsmBaseObject ->
            if (o.tags["railway"] != null || o.tags["landuse"] == "railway") !isRoadOrPath(o.tags["highway"]) else false
        }
        val predPower = { o: OsmBaseObject -> o.tags["power"] != null }
        val predPastFuture = { o: OsmBaseObject ->
            if (isRoadOrPath(o.tags["highway"])) {
                false
            } else {
                o.tags.any { (key, value) ->
                    (past_futures.contains(value) && past_futures_whitelist[key] != value) ||
                        key.split(":").let { parts -> parts.size > 1 && past_futures.contains(parts[0]) }
                }
            }
        }

        return { obj ->
            if (obj.isModified) {
                true
            } else if (predLevel != null && !predLevel(obj)) {
                false
            } else {
                var matchAny = false
                fun match(pred: (OsmBaseObject) -> Boolean, show: Boolean): Boolean {
                    if (show || showOthers) {
                        val m = pred(obj)
                        if (m && show) return true
                        matchAny = matchAny || m
                    }
                    return false
                }
                if (match(predPoints, showPoints) || match(predTrafficRoads, showTrafficRoads) ||
                    match(predServiceRoads, showServiceRoads) || match(predPaths, showPaths) ||
                    match(predPastFuture, showPastFuture) || match(predBuildings, showBuildings) ||
                    match(predLanduse, showLanduse) || match(predBoundaries, showBoundaries) ||
                    match(predWater, showWater) || match(predRail, showRail) || match(predPower, showPower)
                ) {
                    true
                } else if (showOthers && !matchAny) {
                    !(obj is OsmWay && obj.parentRelations.size == 1 && obj.parentRelations[0].isMultipolygon())
                } else {
                    false
                }
            }
        }
    }

    companion object {
        /** Port of FilterObjectsViewController.levels(for:) */
        fun levels(text: String?): List<List<Double>>? {
            if (text == null) return null
            val list = ArrayList<List<Double>>()
            for (part in text.split(",").filter { it.isNotEmpty() }) {
                val trimmed = part.trim()
                if (trimmed.isEmpty()) return null
                val bounds = trimmed.split("..")
                when (bounds.size) {
                    1 -> list.add(listOf(trimmed.toDoubleOrNull() ?: return null))
                    2 -> {
                        val lo = bounds[0].trim().toDoubleOrNull() ?: return null
                        val hi = bounds[1].trim().toDoubleOrNull() ?: return null
                        list.add(listOf(lo, hi))
                    }
                    else -> return null
                }
            }
            return list
        }
    }
}
