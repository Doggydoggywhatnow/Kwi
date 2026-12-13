package app.kwi

import app.kwi.map.LocationParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Port of GoMapTests/LocationURLParserTestCase.swift */
class LocationParserTest {
    @Test fun schemeThatIsNotGeo() = assertNull(LocationParser.mapLocationFromUrl("https://openstreetmap.org/"))

    @Test fun nonNumericalLatitude() = assertNull(LocationParser.mapLocationFromUrl("geo:foo,1?z=2"))

    @Test fun nonNumericalLongitude() = assertNull(LocationParser.mapLocationFromUrl("geo:1,bar?z=2"))

    @Test fun properUrl() {
        val result = LocationParser.mapLocationFromUrl("geo:1.0,2.0?z=3.0")!!
        assertEquals(1.0, result.latitude, 0.0)
        assertEquals(2.0, result.longitude, 0.0)
        assertEquals(3.0, result.zoom, 0.0)
        assertNull(result.view)
    }

    @Test fun semicolons() = assertNotNull(LocationParser.mapLocationFromUrl("geo:1,2;;;;;;;;;;;;;;;;;;;;;?z=3"))

    @Test fun nonNumericalZoom() = assertEquals(0.0, LocationParser.mapLocationFromUrl("geo:1,2?z=loremipsum")!!.zoom, 0.0)

    @Test fun missingZoom() = assertEquals(0.0, LocationParser.mapLocationFromUrl("geo:1,2")!!.zoom, 0.0)

    @Test fun openStreetMapWithMlatMlon() {
        val r1 = LocationParser.mapLocationFromUrl("https://www.openstreetmap.org/?mlat=34.3898&mlon=-119.9065&zoom=15#map=18/34.389880/-119.906166")!!
        assertEquals(34.3898, r1.latitude, 0.001)
        assertEquals(-119.9065, r1.longitude, 0.001)

        val r2 = LocationParser.mapLocationFromUrl("https://www.openstreetmap.org/?mlat=34.3898&mlon=-119.9065&zoom=15")!!
        assertEquals(34.3898, r2.latitude, 0.0001)
        assertEquals(-119.9065, r2.longitude, 0.0001)
        assertEquals(15.0, r2.zoom, 0.0)

        val r3 = LocationParser.mapLocationFromUrl("https://www.openstreetmap.org/?mlat=34.3898&mlon=-119.9065")!!
        assertEquals(0.0, r3.zoom, 0.0)
    }

    @Test fun goMapUrl() {
        val r = LocationParser.mapLocationFromUrl("https://gomaposm.com/edit?center=47.679056,-122.212559&zoom=21&view=aerial%2Beditor")!!
        assertEquals(47.679056, r.latitude, 1e-9)
        assertEquals(21.0, r.zoom, 0.0)
        assertEquals(app.kwi.map.MapViewState.EDITORAERIAL, r.view)
    }

    @Test fun coordinateFormats() {
        val nan = Double.NaN
        val cases = listOf(
            Triple("14.004° N, 44.695° E", 14.004, 44.695),
            Triple("44.695° E, 14.004° N", 14.004, 44.695),
            Triple("N26°35'36\",E106°40'44\"", 26.5933, 106.6789),
            Triple("S33°51'54\",E151°12'34\"", -33.865, 151.2094),
            Triple("E106°40'44\",N26°35'36\"", 26.5933, 106.6789),
            Triple("26°35.7'N 106°40.44'E", 26.595, 106.674),
            Triple("26°35'36\"N 106°40'44\"E", 26.5933, 106.6789),
            Triple("19°33'51.6\"N+155°56'07.7\"W", 19.5643, -155.9355),
            Triple("49° 56′ 49″ W, 41° 43′ 57″ N", 41.7325, -49.9469),
            Triple("47.75538, -122.15979", 47.75538, -122.15979),
            Triple("−33.8688, 151.2093", -33.8688, 151.2093),
            Triple("xxx 47.5°, 122.3° xxx", 47.5, 122.3),
            Triple("xxx 47.75538, -122.15979 xxx", 47.75538, -122.15979),
            Triple("47.5° N, 122.3°", nan, nan),
            Triple("47.5° S, 122.3°", nan, nan),
        )
        for ((string, lat, lon) in cases) {
            val result = LocationParser.mapLocationFrom(string)
            if (lat.isNaN()) {
                assertNull(string, result)
            } else {
                assertNotNull("Failed to parse: $string", result)
                assertEquals(string, lat, result!!.latitude, 0.0001)
                assertEquals(string, lon, result.longitude, 0.0001)
            }
        }
    }

    @Test fun osmObjectReference() {
        assertEquals(Pair(app.kwi.osm.OSM_TYPE.NODE, 4137621426L), LocationParser.osmObjectReference("https://www.openstreetmap.org/node/4137621426#map="))
        assertEquals(Pair(app.kwi.osm.OSM_TYPE.WAY, 12L), LocationParser.osmObjectReference("Way 12"))
    }
}
