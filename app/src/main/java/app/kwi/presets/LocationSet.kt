// Port of Shared/PresetsDatabase/LocationSet.swift

package app.kwi.presets

import app.kwi.util.LatLon

class LocationSet(val include: List<LocationEntry>, val exclude: List<LocationEntry>) {

    sealed class LocationEntry {
        object World : LocationEntry()
        data class Region(val region: String) : LocationEntry()
        data class GeoJson(val name: String) : LocationEntry()
        data class LatLonRadius(val latLon: LatLon, val radius: Double) : LocationEntry()

        fun matches(countryCode: String): Boolean = when (this) {
            World -> true
            is Region -> region.equals(countryCode, ignoreCase = true)
            else -> false
        }

        fun matches(mapViewRegion: RegionInfoForLocation): Boolean = when (this) {
            World -> true
            is Region -> mapViewRegion.regions.contains(region)
            is GeoJson -> PresetsDatabase.shared.nsiGeoJson[name]?.contains(mapViewRegion.latLon) == true
            is LatLonRadius -> latLon.greatCircleDistance(mapViewRegion.latLon) <= radius
        }

        companion object {
            fun from(value: Any?): LocationEntry = when (value) {
                is String -> when {
                    value == "001" || value == "Planet" -> World
                    value.endsWith(".geojson") -> GeoJson(value)
                    else -> Region(value.lowercase())
                }
                is List<*> -> {
                    val n = value.map { (it as Number).toDouble() }
                    when (n.size) {
                        2 -> LatLonRadius(LatLon(lon = n[0], lat = n[1]), 25000.0)
                        3 -> LatLonRadius(LatLon(lon = n[0], lat = n[1]), n[2])
                        else -> throw IllegalArgumentException("Expected 2 or 3 coordinates")
                    }
                }
                else -> throw IllegalArgumentException("bad location entry")
            }
        }
    }

    fun contains(countryCode: String): Boolean {
        if (include.isNotEmpty() && !include.any { it.matches(countryCode) }) return false
        if (exclude.any { it.matches(countryCode) }) return false
        return true
    }

    fun overlaps(location: RegionInfoForLocation): Boolean {
        if (include.isEmpty() && exclude.isEmpty()) return true
        if (include.isNotEmpty() && !include.any { it.matches(location) }) return false
        if (exclude.any { it.matches(location) }) return false
        return true
    }

    companion object {
        val empty = LocationSet(emptyList(), emptyList())

        fun fromJson(json: Any?): LocationSet {
            val m = json as? Map<*, *> ?: return empty
            val inc = (m["include"] as? List<*>)?.map { LocationEntry.from(it) } ?: emptyList()
            val exc = (m["exclude"] as? List<*>)?.map { LocationEntry.from(it) } ?: emptyList()
            return LocationSet(inc, exc)
        }
    }
}
