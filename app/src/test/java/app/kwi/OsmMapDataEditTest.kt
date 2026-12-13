// Ports of GoMapTests/ReverseWayTestCase.swift and PresetFeatureChangeCase.swift,
// plus tests of split/join/undo/archive in the Kotlin port.

package app.kwi

import app.kwi.osm.OsmMapData
import app.kwi.osm.OsmMapDataArchiver
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmXmlGenerator
import app.kwi.osm.ReverseTags
import app.kwi.osm.canJoin
import app.kwi.osm.canReverse
import app.kwi.osm.canSplitWay
import app.kwi.osm.initWith
import app.kwi.osm.OsmDownloadParser
import app.kwi.presets.PresetsDatabase
import app.kwi.presets.RegionInfoForLocation
import app.kwi.osm.GEOMETRY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OsmMapDataEditTest {
    private lateinit var mapData: OsmMapData

    @Before
    fun setUp() {
        TestSupport.setUp()
        mapData = OsmMapData()
    }

    private fun reversedWayTags(tags: Map<String, String>): Map<String, String> {
        mapData.initWith(
            mapOf(
                "nodes" to listOf(mapOf("id" to 1, "lat" to 0, "lon" to 0), mapOf("id" to 2, "lat" to 0, "lon" to 1)),
                "ways" to listOf(mapOf("id" to 10, "nodes" to listOf(1, 2), "tags" to tags)),
            ),
        )
        val way = mapData.ways[10L]!!
        mapData.canReverse(way)()
        return way.tags
    }

    @Test
    fun reverseKey() {
        assertEquals("cycleway:left", ReverseTags.reverseKey("cycleway:right"))
        assertEquals("maxspeed:backward", ReverseTags.reverseKey("maxspeed:forward"))
        assertEquals("cycleway:left:surface", ReverseTags.reverseKey("cycleway:right:surface"))
        assertEquals("maxspeed:forward:conditional", ReverseTags.reverseKey("maxspeed:backward:conditional"))
        assertEquals("highway", ReverseTags.reverseKey("highway"))
        assertEquals("red_turn:right:bicycle", ReverseTags.reverseKey("red_turn:right:bicycle"))
    }

    @Test
    fun reverseValue() {
        assertEquals("down", ReverseTags.reverseValue("incline", "up", emptyMap()))
        assertEquals("-5", ReverseTags.reverseValue("incline", "5", emptyMap()))
        assertEquals("-5", ReverseTags.reverseValue("incline", "+5", emptyMap()))
        assertEquals("5", ReverseTags.reverseValue("incline", "-5", emptyMap()))
        assertEquals("backward", ReverseTags.reverseValue("conveying", "forwards", emptyMap()))
        assertEquals("left", ReverseTags.reverseValue("sidewalk", "right", emptyMap()))
        assertEquals("yes", ReverseTags.reverseValue("oneway", "yes", emptyMap()))
        assertEquals("up", ReverseTags.reverseValue("name", "up", emptyMap()))
        assertEquals("backwards", ReverseTags.reverseValue("description", "backwards", emptyMap()))
    }

    @Test
    fun reverseWay() {
        val tags = reversedWayTags(mapOf("highway" to "residential", "cycleway:right" to "lane", "incline" to "up"))
        assertEquals("lane", tags["cycleway:left"])
        assertNull(tags["cycleway:right"])
        assertEquals("down", tags["incline"])
        val way = mapData.ways[10L]!!
        assertEquals(listOf(2L, 1L), way.nodes.map { it.ident })
        assertTrue(way.isModified)
    }

    private fun lineFixture() = mapData.initWith(
        mapOf(
            "nodes" to (1..5).map { mapOf("id" to it, "lat" to 0, "lon" to it * 0.001) },
            "ways" to listOf(mapOf("id" to 10, "nodes" to listOf(1, 2, 3, 4, 5), "tags" to mapOf("highway" to "residential"))),
        ),
    )

    @Test
    fun splitUndoRedo() {
        lineFixture()
        val way = mapData.ways[10L]!!
        val node3 = mapData.nodes[3L]!!
        val wayB = mapData.canSplitWay(way, node3)()
        assertEquals(listOf(1L, 2L, 3L), way.nodes.map { it.ident })
        assertEquals(listOf(3L, 4L, 5L), wayB.nodes.map { it.ident })
        assertEquals("residential", wayB.tags["highway"])
        assertEquals(2, node3.wayCount)
        assertTrue(mapData.canUndo())

        mapData.undo()
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), way.nodes.map { it.ident })
        assertTrue(wayB.deleted)
        assertFalse(way.isModified)

        mapData.redo()
        assertEquals(listOf(1L, 2L, 3L), way.nodes.map { it.ident })
        assertFalse(wayB.deleted)
    }

    @Test
    fun joinWays() {
        lineFixture()
        val way = mapData.ways[10L]!!
        val wayB = mapData.canSplitWay(way, mapData.nodes[3L]!!)()
        val joined = mapData.canJoin(way, mapData.nodes[3L]!!)()
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), joined.nodes.map { it.ident })
        assertTrue(wayB.deleted)
    }

    @Test
    fun xmlGenerationAndArchiveRoundTrip() {
        lineFixture()
        val node = mapData.createNode(app.kwi.util.LatLon(0.5, 0.5))
        mapData.setTags(mapOf("amenity" to "bench"), node)
        val xml = OsmXmlGenerator.createXmlFor(listOf<app.kwi.osm.OsmBaseObject>(node), "test")!!
        val s = xml.xmlString()
        assertTrue(s, s.contains("<create>"))
        assertTrue(s, s.contains("k=\"amenity\" v=\"bench\""))

        val text = OsmMapDataArchiver.encode(mapData)
        val restored = OsmMapDataArchiver.decode(text)
        val n2 = restored.nodes[node.ident]
        assertNotNull(n2)
        assertEquals("bench", n2!!.tags["amenity"])
        assertTrue(n2.isModified)
        restored.undo()
        assertTrue(n2.tags.isEmpty())
    }

    @Test
    fun parseOsmXml() {
        val xml = """<?xml version="1.0"?><osm version="0.6">
            <node id="1" lat="1.0" lon="2.0" version="3" changeset="4" timestamp="2020-01-01T00:00:00Z" user="u" uid="5"><tag k="amenity" v="cafe"/></node>
            <node id="2" lat="1.1" lon="2.1" version="1" changeset="4" timestamp="2020-01-01T00:00:00Z"/>
            <way id="10" version="1" changeset="4" timestamp="2020-01-01T00:00:00Z"><nd ref="1"/><nd ref="2"/><tag k="highway" v="path"/></way>
            <relation id="100" version="1" changeset="4" timestamp="2020-01-01T00:00:00Z"><member type="way" ref="10" role="outer"/><tag k="type" v="multipolygon"/></relation>
            </osm>"""
        val data = OsmDownloadParser().parseStream(xml.byteInputStream())
        assertEquals(2, data.nodes.size)
        assertEquals(1, data.ways.size)
        assertEquals(1, data.relations.size)
        mapData.merge(data)
        val way = mapData.ways[10L]!!
        assertEquals(2, way.nodes.size)
        assertEquals("cafe", mapData.nodes[1L]!!.tags["amenity"])
        assertEquals(listOf(mapData.relations[100L]), way.parentRelations)
    }

    @Test
    fun presetMatching() {
        val db = PresetsDatabase.shared
        val f = db.presetFeatureMatching(mapOf("amenity" to "cafe"), GEOMETRY.POINT, RegionInfoForLocation.none, includeNSI = false)
        assertEquals("amenity/cafe", f?.featureID)
        val node = OsmNode(1, 0, "", 0, 1, "", mapOf("amenity" to "cafe"))
        assertEquals("Cafe", node.friendlyDescription())
    }

    @Test
    fun testPizzaRestaurantToRestaurantRemovesCuisine() {
        val oldTags = mapOf("amenity" to "restaurant", "cuisine" to "pizza", "name" to "Mario's")
        val newFeature = PresetsDatabase.shared.presetFeatureForFeatureID("amenity/restaurant")!!
        val newTags = newFeature.objectTagsUpdatedForFeature(oldTags, GEOMETRY.POINT, RegionInfoForLocation.none)
        assertEquals("restaurant", newTags["amenity"])
        assertEquals("Mario's", newTags["name"])
        assertNull(newTags["cuisine"])
    }

    @Test
    fun testShopBakeryToShopYes() {
        val oldTags = mapOf("shop" to "bakery", "name" to "Acme Bakery")
        val newFeature = PresetsDatabase.shared.presetFeatureForFeatureID("shop/yes")!!
        val newTags = newFeature.objectTagsUpdatedForFeature(oldTags, GEOMETRY.POINT, RegionInfoForLocation.none)
        assertEquals("yes", newTags["shop"])
        assertEquals("Acme Bakery", newTags["name"])
    }

    @Test
    fun testBuildingToSchoolPreservesCompatibleTags() {
        val oldTags = mapOf("building" to "yes", "height" to "10", "roof:shape" to "flat", "name" to "Riverside School")
        val newFeature = PresetsDatabase.shared.presetFeatureForFeatureID("amenity/school")!!
        val newTags = newFeature.objectTagsUpdatedForFeature(oldTags, GEOMETRY.AREA, RegionInfoForLocation.none)
        assertEquals("school", newTags["amenity"])
        assertEquals("10", newTags["height"])
        assertEquals("flat", newTags["roof:shape"])
    }
}
