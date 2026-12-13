// Port of Shared/PresetsDatabase/CountryCoder.swift

package app.kwi.presets

import app.kwi.util.Assets
import app.kwi.util.GeoJSONGeometry
import app.kwi.util.Json
import app.kwi.util.LatLon
import app.kwi.util.LatLonPath
import app.kwi.util.OSMPoint
import app.kwi.util.UserPrefs
import org.json.JSONArray
import org.json.JSONObject

private class CountryCoderRegion(
    country: String?,
    iso1A2: String?,
    iso1A3: String?,
    val iso1N3: String?,
    val m49: String?,
    wikidata: String?,
    aliases: List<String>,
    val callingCodes: List<String>,
    groups: List<String>,
    val path: LatLonPath?,
) {
    val country = country?.lowercase()
    val iso1A2 = iso1A2?.lowercase()
    val iso1A3 = iso1A3?.lowercase()
    val wikidata = wikidata?.lowercase()
    val aliases = aliases.map { it.lowercase() }
    val groups = groups.map { it.lowercase() }

    fun addSynonyms(list: MutableList<String>) {
        iso1A2?.let { list.add(it) }
        iso1A3?.let { list.add(it) }
        m49?.let { list.add(it) }
        iso1N3?.let { list.add(it) }
        wikidata?.let { list.add(it) }
        list.addAll(aliases)
    }
}

data class RegionInfoForLocation(
    val latLon: LatLon,
    val country: String,
    val regions: List<String>,
    val callingCodes: List<String>,
) {
    fun saveToUserPrefs() {
        val o = JSONObject()
        o.put("lat", latLon.lat)
        o.put("lon", latLon.lon)
        o.put("country", country)
        o.put("regions", JSONArray(regions))
        o.put("callingCodes", JSONArray(callingCodes))
        UserPrefs.shared.currentRegion.value = o.toString().toByteArray()
    }

    companion object {
        val none = RegionInfoForLocation(LatLon(0.0, 0.0), "", emptyList(), emptyList())

        fun fromUserPrefs(): RegionInfoForLocation? = try {
            val data = UserPrefs.shared.currentRegion.value ?: return null
            val o = JSONObject(String(data))
            val r = o.getJSONArray("regions")
            val c = o.getJSONArray("callingCodes")
            RegionInfoForLocation(
                LatLon(lon = o.getDouble("lon"), lat = o.getDouble("lat")),
                o.getString("country"),
                List(r.length()) { r.getString(it) },
                List(c.length()) { c.getString(it) },
            )
        } catch (e: Exception) {
            null
        }
    }
}

/** Equivalent of AppDelegate.shared.mainView.currentRegion: updated as the map moves */
object AppEnvironment {
    @Volatile
    var currentRegion: RegionInfoForLocation = RegionInfoForLocation.fromUserPrefs() ?: RegionInfoForLocation.none
}

class CountryCoder private constructor() {
    private val allCountryCoderRegions: List<CountryCoderRegion>
    private val regionToCountryCoderDict: Map<String, CountryCoderRegion>

    init {
        @Suppress("UNCHECKED_CAST")
        val json = Json.parseToNative(Assets.string("presets/borders.json")) as Map<String, Any?>
        check(json["type"] == "FeatureCollection")
        val regions = ArrayList<CountryCoderRegion>()
        for (f in json["features"] as List<Any?>) {
            val feature = f as Map<String, Any?>
            val p = feature["properties"] as Map<String, Any?>
            val geom = (feature["geometry"] as? Map<String, Any?>)?.let {
                try {
                    GeoJSONGeometry(it)
                } catch (e: Exception) {
                    null
                }
            }
            regions.add(
                CountryCoderRegion(
                    country = p["country"] as? String,
                    iso1A2 = p["iso1A2"] as? String,
                    iso1A3 = p["iso1A3"] as? String,
                    iso1N3 = p["iso1N3"] as? String,
                    m49 = p["m49"] as? String,
                    wikidata = p["wikidata"] as? String,
                    aliases = (p["aliases"] as? List<String>) ?: emptyList(),
                    callingCodes = (p["callingCodes"] as? List<String>) ?: emptyList(),
                    groups = (p["groups"] as? List<String>) ?: emptyList(),
                    path = geom?.latLonBezierPath,
                ),
            )
        }
        allCountryCoderRegions = regions
        val dict = HashMap<String, CountryCoderRegion>()
        for (r in regions) {
            r.iso1A2?.let { dict[it] = r }
            r.iso1A3?.let { dict[it] = r }
            r.iso1N3?.let { dict[it] = r }
            r.m49?.let { dict[it] = r }
            r.wikidata?.let { dict[it] = r }
        }
        regionToCountryCoderDict = dict
    }

    private fun regionsAt(loc: LatLon): List<CountryCoderRegion> {
        val list = ArrayList<CountryCoderRegion>()
        val pt = OSMPoint(loc)
        for (region in allCountryCoderRegions) {
            val path = region.path ?: continue
            if (path.contains(pt)) list.add(region)
        }
        val countryCode = list.firstOrNull { it.country != null }?.country
        regionToCountryCoderDict[countryCode]?.let { list.add(it) }
        for (region in list.toList()) {
            for (group in region.groups) regionToCountryCoderDict[group]?.let { list.add(it) }
        }
        return list
    }

    private fun callingCodes(regions: List<String>): List<String> =
        regions.mapNotNull { regionToCountryCoderDict[it] }.firstOrNull { it.callingCodes.isNotEmpty() }?.callingCodes ?: emptyList()

    fun regionInfoFor(latLon: LatLon): RegionInfoForLocation {
        val regions = regionsAt(latLon)
        val country = regions.firstOrNull { it.country != null }?.country
            ?: regions.firstOrNull { it.iso1A2 != null }?.iso1A2 ?: ""
        val regionStrings = ArrayList<String>()
        for (r in regions) r.addSynonyms(regionStrings)
        return RegionInfoForLocation(latLon, country, regionStrings, callingCodes(regionStrings))
    }

    companion object {
        val shared: CountryCoder by lazy { CountryCoder() }
    }
}
