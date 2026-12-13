// Port of GoMapTests/OsmNode_DirectionTestCase.swift

package app.kwi

import app.kwi.osm.OsmNode
import app.kwi.osm.direction
import app.kwi.util.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class OsmNodeDirectionTest {
    @Before
    fun setUp() = TestSupport.setUp()

    private fun makeNode(tags: Map<String, String> = emptyMap()) =
        OsmNode(1, 0, "", 0, -1, "", tags, LatLon.zero)

    @Test
    fun tests() {
        assertNull(makeNode().direction)
        assertEquals(42, makeNode(mapOf("direction" to "42")).direction?.second?.start)
        assertEquals(42, makeNode(mapOf("camera:direction" to "42")).direction?.second?.start)
        assertEquals("direction", makeNode(mapOf("direction" to "90", "camera:direction" to "180")).direction?.first)
        assertEquals("camera:direction", makeNode(mapOf("camera:direction" to "45")).direction?.first)
        assertNull(makeNode(mapOf("highway" to "stop", "direction" to "forward")).direction)
        assertEquals("95", makeNode(mapOf("direction" to "10")).direction?.second?.with(95)?.valueString())
        assertEquals("0-30", makeNode(mapOf("direction" to "90-120")).direction?.second?.with(0)?.valueString())
        for ((k, v) in mapOf("N" to 0, "NE" to 45, "E" to 90, "SE" to 135, "S" to 180, "SW" to 225, "W" to 270, "NW" to 315)) {
            assertEquals(v, makeNode(mapOf("camera:direction" to k)).direction?.second?.start)
        }
    }
}
