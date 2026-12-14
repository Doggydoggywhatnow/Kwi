package app.kwi

import app.kwi.gpx.GpxPoint
import app.kwi.gpx.GpxTrack
import app.kwi.util.GeoJSONGeometryPoints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

/** Port of GoMapTests/GpxTrackTestCase.swift */
class GpxTrackTest {
    private fun ref(s: String) = Instant.parse(s).toEpochMilli() / 1000.0
    private fun parsed(s: String) = GpxPoint.parseGpxTime(s)!!.time / 1000.0

    @Test fun parseTimes() {
        assertEquals(ref("2024-05-01T12:34:56Z"), parsed("2024-05-01T12:34:56Z"), 0.001)
        assertEquals(ref("2024-05-01T12:34:56.789Z"), parsed("2024-05-01T12:34:56.789Z"), 0.001)
        assertEquals(ref("2026-10-03T12:00:03Z"), parsed("2026-10-03T14:00:03+02:00"), 0.001)
        assertEquals(ref("2024-07-15T13:30:00Z"), parsed("2024-07-15T08:30:00-05:00"), 0.001)
        assertEquals(ref("2026-10-03T12:00:03.123Z"), parsed("2026-10-03T14:00:03.123+02:00"), 0.001)
        assertEquals(0.0, parsed("1970-01-01T00:00:00Z"), 0.001)
        assertEquals(ref("2000-01-01T00:00:00Z"), parsed("2000-01-01T00:00:00Z"), 0.001)
        assertEquals(ref("2024-02-29T12:00:00Z"), parsed("2024-02-29T12:00:00Z"), 0.001)
        assertEquals(ref("2100-03-01T00:00:00Z"), parsed("2100-03-01T00:00:00Z"), 0.001)
        assertEquals(ref("2024-12-31T23:59:59Z"), parsed("2024-12-31T23:59:59Z"), 0.001)
    }

    @Test fun parseInvalidTimes() {
        for (s in listOf("", "not-a-date", "2024-13-01T00:00:00Z", "2024-00-01T00:00:00Z", "2024-05-01", "2024-05-01 12:34:56Z", "12:34:56Z")) {
            assertNull(s, GpxPoint.parseGpxTime(s))
        }
    }

    private val sampleGpx = """
        <?xml version="1.0" encoding="UTF-8"?>
        <gpx creator="TestApp" version="1.1" xmlns="http://www.topografix.com/GPX/1/1">
          <metadata><time>2026-10-03T14:00:03Z</time></metadata>
          <trk>
            <name>Test Track</name>
            <trkseg>
              <trkpt lat="47.12345" lon="11.98765"><time>2026-10-03T14:00:03Z</time><ele>512.5</ele></trkpt>
              <trkpt lat="47.12400" lon="11.98800"><time>2026-10-03T14:01:03Z</time><ele>515.0</ele></trkpt>
              <trkpt lat="47.12500" lon="11.98900"><time>2026-10-03T14:02:03Z</time><ele>520.0</ele></trkpt>
            </trkseg>
          </trk>
          <wpt lat="47.13000" lon="11.99000"><time>2026-10-03T14:05:00Z</time><ele>530.0</ele><name>Summit</name><desc>Nice view</desc></wpt>
        </gpx>
    """.trimIndent()

    private fun sample() = GpxTrack.fromXmlData(sampleGpx.toByteArray())
    private fun roundTrip() = GpxTrack.fromXmlData(sample().gpxXmlData())

    @Test fun importSample() {
        val t = sample()
        assertEquals(3, t.pointCount)
        assertEquals(1, t.wayPoints.size)
        assertEquals("Test Track", t.name)
        assertEquals(47.12345, t.segments[0][0].latLon.lat, 0.00001)
        assertEquals(11.98765, t.segments[0][0].latLon.lon, 0.00001)
        assertEquals(ref("2026-10-03T14:00:03Z"), t.segments[0][0].timestamp!!.time / 1000.0, 0.001)
        assertEquals(512.5, t.segments[0][0].elevation, 0.01)
        assertEquals(ref("2026-10-03T14:00:03Z"), t.creationDate.time / 1000.0, 0.001)
        val w = t.wayPoints[0]
        assertEquals(47.13, w.latLon.lat, 0.00001)
        assertEquals(530.0, w.elevation, 0.01)
        assertEquals("Summit", w.name)
        assertEquals("Nice view", w.desc)
        assertEquals(120.0, t.duration(), 0.001)
    }

    @Test fun roundTripPreservesData() {
        val t1 = sample()
        val t2 = roundTrip()
        assertEquals(t1.pointCount, t2.pointCount)
        assertEquals(t1.name, t2.name)
        for ((p1, p2) in t1.segments.flatten().zip(t2.segments.flatten())) {
            assertEquals(p1.timestamp!!.time / 1000.0, p2.timestamp!!.time / 1000.0, 1.0)
            assertEquals(p1.latLon.lat, p2.latLon.lat, 0.000001)
            assertEquals(p1.latLon.lon, p2.latLon.lon, 0.000001)
            assertEquals(p1.elevation, p2.elevation, 0.01)
        }
        assertEquals(t1.wayPoints.size, t2.wayPoints.size)
        val w1 = t1.wayPoints[0]
        val w2 = t2.wayPoints[0]
        assertEquals(w1.name, w2.name)
        assertEquals(w1.desc, w2.desc)
        assertEquals(w1.timestamp!!.time / 1000.0, w2.timestamp!!.time / 1000.0, 1.0)
        assertEquals(ref("2026-10-03T14:00:03Z"), t2.segments[0][0].timestamp!!.time / 1000.0, 1.0)
    }

    @Test fun invalidImports() {
        try {
            GpxTrack.fromXmlData(ByteArray(0))
            fail("empty data should fail")
        } catch (_: Exception) {
        }
        val single = """<gpx><trk><trkseg><trkpt lat="1" lon="2"/></trkseg></trk></gpx>"""
        try {
            GpxTrack.fromXmlData(single.toByteArray())
            fail("single point should fail")
        } catch (_: Exception) {
        }
        val waypointOnly = """<gpx><wpt lat="1" lon="2"><name>A</name></wpt></gpx>"""
        assertEquals(1, GpxTrack.fromXmlData(waypointOnly.toByteArray()).wayPoints.size)
        val noTimes = """<gpx><trk><trkseg><trkpt lat="1" lon="2"/><trkpt lat="1.1" lon="2.1"/></trkseg></trk></gpx>"""
        val t = GpxTrack.fromXmlData(noTimes.toByteArray())
        assertEquals(2, t.pointCount)
        assertNull(t.segments[0][0].timestamp)
    }

    private val twoSegments = """
        <?xml version="1.0"?>
        <gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk>
          <trkseg>
            <trkpt lat="47.0" lon="11.0"><time>2026-01-01T00:00:00Z</time></trkpt>
            <trkpt lat="47.1" lon="11.1"><time>2026-01-01T00:01:00Z</time></trkpt>
          </trkseg>
          <trkseg>
            <trkpt lat="48.0" lon="12.0"><time>2026-01-01T01:00:00Z</time></trkpt>
            <trkpt lat="48.1" lon="12.1"><time>2026-01-01T01:01:00Z</time></trkpt>
          </trkseg>
        </trk></gpx>
    """.trimIndent()

    @Test fun multipleSegments() {
        val t = GpxTrack.fromXmlData(twoSegments.toByteArray())
        assertEquals(2, t.segments.size)
        val r = GpxTrack.fromXmlData(t.gpxXmlData())
        assertEquals(2, r.segments.size)
        assertEquals(2, r.segments[1].size)
        // length doesn't include the gap between segments
        val oneSeg = t.segments[0][0].latLon.greatCircleDistance(t.segments[0][1].latLon) +
            t.segments[1][0].latLon.greatCircleDistance(t.segments[1][1].latLon)
        assertEquals(oneSeg, t.lengthInMeters(), 0.01)
        assertTrue(t.geoJSON.geometry!!.geometryPoints is GeoJSONGeometryPoints.MultiLineString)
        assertTrue(sample().geoJSON.geometry!!.geometryPoints is GeoJSONGeometryPoints.LineString)
    }

    @Test fun namespacePrefixes() {
        val gpx = """
            <?xml version="1.0"?>
            <ns1:gpx version="1.1" xmlns:ns1="http://www.topografix.com/GPX/1/1">
              <ns1:trk><ns1:trkseg>
                <ns1:trkpt lat="47.0" lon="11.0"><ns1:time>2026-01-01T12:00:00Z</ns1:time></ns1:trkpt>
                <ns1:trkpt lat="47.1" lon="11.1"><ns1:time>2026-01-01T12:01:00Z</ns1:time></ns1:trkpt>
              </ns1:trkseg></ns1:trk>
            </ns1:gpx>
        """.trimIndent()
        assertNotNull(GpxTrack.fromXmlData(gpx.toByteArray()).segments.firstOrNull())
        assertEquals(2, GpxTrack.fromXmlData(gpx.toByteArray()).pointCount)
    }
}
