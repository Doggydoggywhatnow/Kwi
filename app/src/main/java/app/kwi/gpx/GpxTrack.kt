// Port of Shared/GpxTracks/GpxTrack.swift

package app.kwi.gpx

import android.location.Location
import app.kwi.util.GeoJSONFeature
import app.kwi.util.GeoJSONGeometry
import app.kwi.util.GeoJSONGeometryPoints
import app.kwi.util.LatLon
import app.kwi.util.XmlDocument
import app.kwi.util.XmlElement
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.text.SimpleDateFormat
import java.time.OffsetDateTime
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.xml.parsers.SAXParserFactory

class GpxPoint(
    val latLon: LatLon,
    val accuracy: Double,
    val elevation: Double,
    /** imported GPX files may not contain a date */
    val timestamp: Date?,
    val name: String,
    val desc: String,
) {
    companion object {
        /** Parses an ISO-8601 time such as 2024-05-01T12:34:56.789+02:00 */
        fun parseGpxTime(time: String): Date? = try {
            Date.from(OffsetDateTime.parse(time.trim()).toInstant())
        } catch (_: Exception) {
            null
        }
    }
}

class GpxError(message: String) : Exception(message) {
    companion object {
        val noData get() = GpxError("The file is not accessible")
        val fewerThanTwoPoints get() = GpxError("The GPX track must contain at least 2 points")
        val badGpxFormat get() = GpxError("Invalid GPX file format")
    }
}

class GpxTrack() {
    private var distance = 0.0
    var name: String? = null
    private var _creationDate = Date()
    val creationDate: Date get() = segments.firstOrNull()?.firstOrNull()?.timestamp ?: _creationDate

    var segments: MutableList<MutableList<GpxPoint>> = ArrayList()
        private set
    val pointCount: Int get() = segments.sumOf { it.size }
    var wayPoints: MutableList<GpxPoint> = ArrayList()
        private set

    private var geoJSONFeature: GeoJSONFeature? = null
    val geoJSON: GeoJSONFeature
        get() {
            geoJSONFeature?.let { return it }
            val valid = segments.filter { it.size >= 2 }
            val geom = when {
                valid.size == 1 -> GeoJSONGeometry(GeoJSONGeometryPoints.LineString(valid[0].map { it.latLon }))
                valid.size >= 2 -> GeoJSONGeometry(GeoJSONGeometryPoints.MultiLineString(valid.map { s -> s.map { it.latLon } }))
                else -> null
            }
            return GeoJSONFeature(name, geom, null).also { geoJSONFeature = it }
        }

    fun isEqual(track: GpxTrack): Boolean =
        name == track.name &&
            pointCount == track.pointCount &&
            segments.firstOrNull()?.firstOrNull()?.latLon == track.segments.firstOrNull()?.firstOrNull()?.latLon &&
            segments.lastOrNull()?.lastOrNull()?.latLon == track.segments.lastOrNull()?.lastOrNull()?.latLon &&
            wayPoints.size == track.wayPoints.size &&
            wayPoints.firstOrNull()?.latLon == track.wayPoints.firstOrNull()?.latLon &&
            wayPoints.lastOrNull()?.latLon == track.wayPoints.lastOrNull()?.latLon

    fun addPoint(location: Location) {
        val coordinate = LatLon(lon = location.longitude, lat = location.latitude)
        if (segments.isEmpty()) segments.add(ArrayList())
        val prev = segments.last().lastOrNull()
        if (prev != null && prev.latLon.lat == coordinate.lat && prev.latLon.lon == coordinate.lon) return
        if (prev != null) distance += coordinate.greatCircleDistance(prev.latLon)
        val pt = GpxPoint(coordinate, location.accuracy.toDouble(), location.altitude, Date(location.time), "", "")
        segments.last().add(pt)
        geoJSONFeature = null
    }

    /** Used by tests and imports */
    fun addPoint(pt: GpxPoint) {
        if (segments.isEmpty()) segments.add(ArrayList())
        segments.last().add(pt)
        geoJSONFeature = null
        distance = 0.0
    }

    fun finish() {}

    fun appendSegments(track: GpxTrack) {
        segments.addAll(track.segments)
        wayPoints.addAll(track.wayPoints)
        geoJSONFeature = null
        distance = 0.0
    }

    fun gpxXmlString(): String {
        val df = rfc3339()
        val root = XmlElement("gpx")
            .setAttribute("creator", "Kwi")
            .setAttribute("version", "1.1")
            .setAttribute("xmlns", "http://www.topografix.com/GPX/1/1")
        val meta = XmlElement("metadata")
        meta.addChild(XmlElement("time").also { it.text = df.format(creationDate) })
        root.addChild(meta)
        val trk = XmlElement("trk")
        root.addChild(trk)
        name?.let { n -> trk.addChild(XmlElement("name").also { it.text = n }) }
        for (segment in segments) {
            val seg = XmlElement("trkseg")
            trk.addChild(seg)
            for (pt in segment) {
                val e = XmlElement("trkpt").setAttribute("lat", "${pt.latLon.lat}").setAttribute("lon", "${pt.latLon.lon}")
                pt.timestamp?.let { t -> e.addChild(XmlElement("time").also { it.text = df.format(t) }) }
                e.addChild(XmlElement("ele").also { it.text = "${pt.elevation}" })
                seg.addChild(e)
            }
        }
        for (pt in wayPoints) {
            val e = XmlElement("wpt").setAttribute("lat", "${pt.latLon.lat}").setAttribute("lon", "${pt.latLon.lon}")
            if (pt.elevation != 0.0) e.addChild(XmlElement("ele").also { it.text = "${pt.elevation}" })
            pt.timestamp?.let { t -> e.addChild(XmlElement("time").also { it.text = df.format(t) }) }
            if (pt.name.isNotEmpty()) e.addChild(XmlElement("name").also { it.text = pt.name })
            if (pt.desc.isNotEmpty()) e.addChild(XmlElement("desc").also { it.text = pt.desc })
            root.addChild(e)
        }
        return XmlDocument(root).xmlString()
    }

    fun gpxXmlData(): ByteArray = gpxXmlString().toByteArray(Charsets.UTF_8)

    fun lengthInMeters(): Double {
        if (distance == 0.0) {
            for (segment in segments) {
                for (i in 1 until segment.size) distance += segment[i].latLon.greatCircleDistance(segment[i - 1].latLon)
            }
        }
        return distance
    }

    fun center(): LatLon? {
        wayPoints.firstOrNull()?.let { return it.latLon }
        val total = pointCount
        if (total == 0) return null
        var remaining = total / 2
        for (segment in segments) {
            if (remaining < segment.size) return segment[remaining].latLon
            remaining -= segment.size
        }
        return segments.lastOrNull()?.lastOrNull()?.latLon
    }

    fun fileBaseName(): String = SimpleDateFormat("yyyyMMdd_HHmmss.SSS", Locale.US).format(creationDate)
    fun fileGpxName() = fileBaseName() + ".gpx"
    fun fileTrackName() = fileBaseName() + ".track"

    /** seconds */
    fun duration(): Double {
        val start = segments.firstOrNull()?.firstOrNull()?.timestamp ?: return 0.0
        val finish = segments.lastOrNull()?.lastOrNull()?.timestamp ?: return 0.0
        return (finish.time - start.time) / 1000.0
    }

    companion object {
        fun rfc3339(): SimpleDateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }

        fun fromXmlData(data: ByteArray): GpxTrack {
            if (data.isEmpty()) throw GpxError.noData
            val handler = GpxSaxParser()
            try {
                val factory = SAXParserFactory.newInstance()
                factory.isNamespaceAware = false
                factory.newSAXParser().parse(data.inputStream(), handler)
            } catch (_: Exception) {
                throw GpxError.badGpxFormat
            }
            val total = handler.trkSegments.sumOf { it.size }
            if (handler.wayPoints.isEmpty() && total < 2) throw GpxError.fewerThanTwoPoints
            val track = GpxTrack()
            track.segments = handler.trkSegments
            track.wayPoints = handler.wayPoints
            track._creationDate = handler.metadataDate ?: handler.trkSegments.firstOrNull()?.firstOrNull()?.timestamp
                ?: handler.wayPoints.firstOrNull()?.timestamp ?: Date()
            handler.trackName?.let { track.name = it }
            return track
        }
    }
}

private class GpxSaxParser : DefaultHandler() {
    val trkSegments = ArrayList<MutableList<GpxPoint>>()
    val wayPoints = ArrayList<GpxPoint>()
    var trackName: String? = null
    var metadataDate: Date? = null

    private val stack = ArrayList<String>()
    private val textBuffer = StringBuilder()
    private var currentSegment = ArrayList<GpxPoint>()
    private var lat: Double? = null
    private var lon: Double? = null
    private var time: Date? = null
    private var elevation = 0.0
    private var name = ""
    private var desc = ""
    private var isWaypoint = false

    private fun local(n: String) = n.substringAfter(':')

    override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
        val l = local(qName)
        stack.add(l)
        textBuffer.setLength(0)
        when (l) {
            "trkseg" -> currentSegment = ArrayList()
            "trkpt", "wpt" -> {
                val la = attributes.getValue("lat")?.toDoubleOrNull()
                val lo = attributes.getValue("lon")?.toDoubleOrNull()
                if (la != null && lo != null) {
                    lat = la
                    lon = lo
                    time = null
                    elevation = 0.0
                    name = ""
                    desc = ""
                    isWaypoint = l == "wpt"
                }
            }
        }
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        textBuffer.append(ch, start, length)
    }

    override fun endElement(uri: String?, localName: String?, qName: String) {
        val l = local(qName)
        val text = textBuffer.toString().trim()
        try {
            if (lat != null && (stack.contains("trkpt") || stack.contains("wpt"))) {
                when (l) {
                    "time" -> time = GpxPoint.parseGpxTime(text)
                    "ele" -> elevation = text.toDoubleOrNull() ?: 0.0
                    "name" -> name = text
                    "desc" -> desc = text
                    "trkpt", "wpt" -> {
                        val pt = GpxPoint(LatLon(lon = lon!!, lat = lat!!), 0.0, elevation, time, name, desc)
                        if (isWaypoint) wayPoints.add(pt) else currentSegment.add(pt)
                        lat = null
                        lon = null
                    }
                }
                return
            }
            if (l == "trkseg" && currentSegment.isNotEmpty()) {
                trkSegments.add(currentSegment)
                currentSegment = ArrayList()
                return
            }
            if (l == "name" && stack.size >= 3 && stack[stack.size - 2] == "trk" && text.isNotEmpty()) {
                trackName = text
                return
            }
            if (l == "time" && stack.size >= 3 && stack[stack.size - 2] == "metadata") {
                metadataDate = GpxPoint.parseGpxTime(text)
            }
        } finally {
            stack.removeAt(stack.size - 1)
            textBuffer.setLength(0)
        }
    }
}
