// Port of Shared/OSMModels/OsmDownloader.swift

package app.kwi.osm

import app.kwi.presets.PresetsDatabase
import app.kwi.util.Http
import app.kwi.util.HttpRequest
import app.kwi.util.LatLon
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import javax.xml.parsers.SAXParserFactory

class OsmDownloadParserError(message: String) : Exception(message)

class OsmDownloadParser : DefaultHandler() {
    private var buildingType: String? = null
    private var currentAttributeDict: Map<String, String> = emptyMap()
    private var currentTags = HashMap<String, String>()
    private var currentNodeRefs = ArrayList<OsmIdentifier>()
    private var currentMembers = ArrayList<OsmServerMember>()

    var result = OsmServerData()
        private set

    private fun attrs(a: Attributes): Map<String, String> {
        val m = HashMap<String, String>(a.length)
        for (i in 0 until a.length) m[a.getQName(i)] = a.getValue(i)
        return m
    }

    override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
        when (qName) {
            "node", "way", "relation" -> {
                buildingType = qName
                currentAttributeDict = attrs(attributes)
                currentTags = HashMap()
                currentNodeRefs = ArrayList()
                currentMembers = ArrayList()
            }
            "tag" -> {
                val key = attributes.getValue("k")
                val value = attributes.getValue("v")
                if (key == null || value == null) throw OsmDownloadParserError("missingKeyValInTag")
                if (!PresetsDatabase.shared.discarded.shouldDiscard(key, value)) currentTags[key] = value
            }
            "nd" -> {
                val ref = attributes.getValue("ref")?.toLongOrNull()
                if (buildingType != "way" || ref == null) throw OsmDownloadParserError("bad node ref ID")
                currentNodeRefs.add(ref)
            }
            "member" -> {
                val ref = attributes.getValue("ref")?.toLongOrNull()
                val type = try {
                    attributes.getValue("type")?.let { OSM_TYPE.fromString(it) }
                } catch (e: Exception) {
                    null
                }
                if (buildingType != "relation" || ref == null || type == null) throw OsmDownloadParserError("badRelationRefID")
                currentMembers.add(OsmServerMember(type, ref, attributes.getValue("role")))
            }
            "osm" -> {
                val version = attributes.getValue("version")
                if (version != "0.6") throw OsmDownloadParserError("unsupportedOsmApiVersion(${version ?: "nil"})")
            }
        }
    }

    private fun header(elementName: String): Triple<Int, Long, Long> {
        val d = currentAttributeDict
        val version = d["version"]?.toIntOrNull()
        val changeset = d["changeset"]?.toLongOrNull()
        val ident = d["id"]?.toLongOrNull()
        if (version == null || changeset == null || ident == null || d["timestamp"] == null) {
            throw OsmDownloadParserError("badXmlDict($elementName)")
        }
        return Triple(version, changeset, ident)
    }

    override fun endElement(uri: String?, localName: String?, qName: String) {
        val d = currentAttributeDict
        when (qName) {
            "node" -> {
                val lat = d["lat"]?.toDoubleOrNull()
                val lon = d["lon"]?.toDoubleOrNull()
                if (lat == null || lon == null) throw OsmDownloadParserError("badXmlDict($qName)")
                val (version, changeset, ident) = header(qName)
                result.nodes.add(
                    OsmServerObject(ident, version, changeset, d["user"] ?: "", d["uid"]?.toIntOrNull() ?: 0,
                        d["timestamp"]!!, currentTags, LatLon(lon = lon, lat = lat)),
                )
                buildingType = null
            }
            "way" -> {
                val (version, changeset, ident) = header(qName)
                result.ways.add(
                    OsmServerObject(ident, version, changeset, d["user"] ?: "", d["uid"]?.toIntOrNull() ?: 0,
                        d["timestamp"]!!, currentTags, currentNodeRefs.toList()),
                )
                buildingType = null
            }
            "relation" -> {
                val (version, changeset, ident) = header(qName)
                result.relations.add(
                    OsmServerObject(ident, version, changeset, d["user"] ?: "", d["uid"]?.toIntOrNull() ?: 0,
                        d["timestamp"]!!, currentTags, currentMembers.toList()),
                )
                buildingType = null
            }
        }
    }

    fun parseStream(stream: InputStream): OsmServerData {
        result = OsmServerData()
        stream.use {
            SAXParserFactory.newInstance().newSAXParser().parse(it, this)
        }
        return result
    }
}

object OsmDownloader {
    /** http://wiki.openstreetmap.org/wiki/API_v0.6#Retrieving_map_data_by_bounding_box */
    suspend fun osmData(url: String): OsmServerData {
        val request = HttpRequest(url).setUserAgent()
        request.headers["Accept"] = "application/xml, text/xml"
        val data = Http.data(request)
        return OsmDownloadParser().parseStream(data.inputStream())
    }
}
