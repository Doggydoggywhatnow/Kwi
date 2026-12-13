// Port of Shared/OSMModels/OsmMapData+TestData.swift

package app.kwi.osm

import app.kwi.util.LatLon

/** Load OSM data from a dictionary. Intended for setting up test fixtures. */
@Suppress("UNCHECKED_CAST")
fun OsmMapData.initWith(dict: Map<String, Any?>) {
    purgeHard()
    val serverData = OsmServerData()
    (dict["nodes"] as? List<Map<String, Any?>>)?.forEach { d ->
        serverData.nodes.add(
            OsmServerObject((d["id"] as Number).toLong(), 1, 0, "", 0, "",
                d["tags"] as? Map<String, String> ?: emptyMap(),
                LatLon(lon = (d["lon"] as Number).toDouble(), lat = (d["lat"] as Number).toDouble())),
        )
    }
    (dict["ways"] as? List<Map<String, Any?>>)?.forEach { d ->
        serverData.ways.add(
            OsmServerObject((d["id"] as Number).toLong(), 1, 0, "", 0, "",
                d["tags"] as? Map<String, String> ?: emptyMap(),
                (d["nodes"] as List<Number>).map { it.toLong() }),
        )
    }
    (dict["relations"] as? List<Map<String, Any?>>)?.forEach { d ->
        val members = (d["members"] as? List<Map<String, Any?>> ?: emptyList()).map { m ->
            OsmServerMember(OSM_TYPE.fromString(m["type"] as String), (m["ref"] as Number).toLong(), m["role"] as? String)
        }
        serverData.relations.add(
            OsmServerObject((d["id"] as Number).toLong(), 1, 0, "", 0, "",
                d["tags"] as? Map<String, String> ?: emptyMap(), members),
        )
    }
    merge(serverData)
}
