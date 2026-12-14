package app.kwi

import app.kwi.osm.OsmBaseObject
import app.kwi.osm.OsmNode
import app.kwi.osm.OsmWay
import app.kwi.quests.QuestDefinitionWithFilters
import app.kwi.quests.QuestFilterCondition
import app.kwi.quests.QuestFilterCondition.Operator
import app.kwi.quests.QuestFilterGroup
import app.kwi.quests.QuestFilterNode
import app.kwi.quests.QuestFilterOperator
import app.kwi.quests.QuestProtocol
import app.kwi.util.Json
import app.kwi.util.LatLon
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Port of GoMapTests/QuestFilterTestCase.swift */
class QuestFilterTest {
    private fun node(tags: Map<String, String> = emptyMap()) =
        OsmNode(1, 0, "", 0, OsmBaseObject.nextUnusedIdentifier(), "", tags, LatLon.zero)

    private fun way(tags: Map<String, String> = emptyMap()) =
        OsmWay(1, 0, "", 0, OsmBaseObject.nextUnusedIdentifier(), "", tags)

    private fun cond(key: String, op: Operator, value: String = "") = QuestFilterNode.Condition(QuestFilterCondition(key, op, value))
    private fun group(op: QuestFilterOperator, vararg children: QuestFilterNode) = QuestFilterGroup(op, children.toMutableList())

    private fun quest(tree: QuestFilterGroup, geometry: QuestDefinitionWithFilters.Geometries = QuestDefinitionWithFilters.Geometries()): QuestProtocol =
        QuestDefinitionWithFilters("Test Quest", "Q", listOf("name"), tree, geometry).makeQuestInstance()

    private fun questFromJson(json: String): QuestProtocol =
        QuestDefinitionWithFilters.fromJson(Json.parseToNative(json) as Map<*, *>).makeQuestInstance()

    private fun assertThrows(block: () -> Unit) {
        try {
            block()
            fail("expected exception")
        } catch (_: Exception) {
        }
    }

    @Test fun equalsCondition() {
        val q = quest(group(QuestFilterOperator.and, cond("highway", Operator.equals, "residential")))
        assertTrue(q.appliesTo(node(mapOf("highway" to "residential"))))
        assertFalse(q.appliesTo(node(mapOf("highway" to "primary"))))
        assertFalse(q.appliesTo(node()))
    }

    @Test fun notEquals() {
        val q = quest(group(QuestFilterOperator.and, cond("highway", Operator.exists), cond("highway", Operator.notEquals, "motorway")))
        assertTrue(q.appliesTo(node(mapOf("highway" to "residential"))))
        assertFalse(q.appliesTo(node(mapOf("highway" to "motorway"))))
    }

    @Test fun existsAndMissing() {
        val e = quest(group(QuestFilterOperator.and, cond("highway", Operator.exists)))
        assertTrue(e.appliesTo(node(mapOf("highway" to "motorway"))))
        assertFalse(e.appliesTo(node(mapOf("amenity" to "cafe"))))
        val m = quest(group(QuestFilterOperator.and, cond("surface", Operator.missing)))
        assertTrue(m.appliesTo(node()))
        assertFalse(m.appliesTo(node(mapOf("surface" to "asphalt"))))
    }

    @Test fun andOrNested() {
        val and = quest(group(QuestFilterOperator.and, cond("highway", Operator.exists), cond("surface", Operator.missing)))
        assertTrue(and.appliesTo(node(mapOf("highway" to "residential"))))
        assertFalse(and.appliesTo(node(mapOf("highway" to "residential", "surface" to "asphalt"))))
        val or = quest(group(QuestFilterOperator.or, cond("highway", Operator.equals, "primary"), cond("highway", Operator.equals, "secondary")))
        assertTrue(or.appliesTo(node(mapOf("highway" to "secondary"))))
        assertFalse(or.appliesTo(node(mapOf("highway" to "tertiary"))))
        val nested = quest(
            group(
                QuestFilterOperator.and,
                cond("highway", Operator.exists),
                QuestFilterNode.Group(group(QuestFilterOperator.or, cond("surface", Operator.missing), cond("lanes", Operator.missing))),
            ),
        )
        assertTrue(nested.appliesTo(node(mapOf("highway" to "primary", "lanes" to "2"))))
        assertFalse(nested.appliesTo(node(mapOf("highway" to "primary", "surface" to "asphalt", "lanes" to "2"))))
    }

    @Test fun emptyGroups() {
        val emptyAnd = quest(group(QuestFilterOperator.and, cond("highway", Operator.exists), QuestFilterNode.Group(group(QuestFilterOperator.and))))
        assertTrue(emptyAnd.appliesTo(node(mapOf("highway" to "residential"))))
        val emptyOr = quest(group(QuestFilterOperator.and, cond("highway", Operator.exists), QuestFilterNode.Group(group(QuestFilterOperator.or))))
        assertFalse(emptyOr.appliesTo(node(mapOf("highway" to "residential"))))
    }

    @Test fun invalidDefinitionsThrow() {
        assertThrows { quest(group(QuestFilterOperator.and, cond("", Operator.exists))) }
        assertThrows { quest(group(QuestFilterOperator.and, cond("highway", Operator.equals, ""))) }
        assertThrows { quest(group(QuestFilterOperator.and)) }
        assertThrows {
            QuestDefinitionWithFilters("Bad", "too long", listOf("name"), group(QuestFilterOperator.and, cond("highway", Operator.exists)), QuestDefinitionWithFilters.Geometries())
                .makeQuestInstance()
        }
    }

    @Test fun geometry() {
        val tree = group(QuestFilterOperator.and, cond("amenity", Operator.equals, "restaurant"))
        val point = quest(tree, QuestDefinitionWithFilters.Geometries(point = true))
        assertTrue(point.appliesTo(node(mapOf("amenity" to "restaurant"))))
        assertFalse(point.appliesTo(way(mapOf("amenity" to "restaurant"))))
        val all = quest(tree, QuestDefinitionWithFilters.Geometries(true, true, true, true))
        assertTrue(all.appliesTo(way(mapOf("amenity" to "restaurant"))))
        val none = quest(tree)
        assertTrue(none.appliesTo(way(mapOf("amenity" to "restaurant"))))
    }

    @Test fun json() {
        val simple = questFromJson("""{"title":"Add Surface","label":"Q","editKeys":["surface"],"filterTree":{"and":[{"exists":"highway"},{"missing":"surface"}]}}""")
        assertTrue(simple.appliesTo(node(mapOf("highway" to "residential"))))
        assertFalse(simple.appliesTo(node()))
        val eqNe = questFromJson("""{"title":"Fix Road","label":"Q","editKeys":["surface"],"filterTree":{"and":[{"=":["highway","residential"]},{"≠":["surface","asphalt"]}]}}""")
        assertTrue(eqNe.appliesTo(node(mapOf("highway" to "residential", "surface" to "gravel"))))
        assertFalse(eqNe.appliesTo(node(mapOf("highway" to "residential", "surface" to "asphalt"))))
        val geom = questFromJson("""{"title":"Add Cuisine","label":"Q","editKeys":["cuisine"],"filterTree":{"and":[{"=":["amenity","restaurant"]}]},"geometry":{"point":true,"line":false,"area":false,"vertex":false}}""")
        assertFalse(geom.appliesTo(way(mapOf("amenity" to "restaurant"))))
    }

    @Test fun legacyJson() {
        val flat = questFromJson(
            """{"title":"Add Surface","label":"Q","editKeys":["surface"],"filters":[
            {"tagKey":"highway","tagValue":"*","relation":"=","included":"include"},
            {"tagKey":"surface","tagValue":"","relation":"=","included":"include"}]}""",
        )
        assertTrue(flat.appliesTo(node(mapOf("highway" to "residential"))))
        assertFalse(flat.appliesTo(node(mapOf("highway" to "residential", "surface" to "asphalt"))))
        val orGroup = questFromJson(
            """{"title":"Fix Highway","label":"Q","editKeys":["surface"],"filters":[
            {"tagKey":"highway","tagValue":"primary","relation":"=","included":"include"},
            {"tagKey":"highway","tagValue":"secondary","relation":"=","included":"include"}]}""",
        )
        assertTrue(orGroup.appliesTo(node(mapOf("highway" to "secondary"))))
        assertFalse(orGroup.appliesTo(node(mapOf("highway" to "tertiary"))))
        val exclude = questFromJson(
            """{"title":"Non-motorway","label":"Q","editKeys":["surface"],"filters":[
            {"tagKey":"highway","tagValue":"*","relation":"=","included":"include"},
            {"tagKey":"highway","tagValue":"motorway","relation":"=","included":"exclude"}]}""",
        )
        assertTrue(exclude.appliesTo(node(mapOf("highway" to "residential"))))
        assertFalse(exclude.appliesTo(node(mapOf("highway" to "motorway"))))
        assertFalse(exclude.appliesTo(node()))
    }

    @Test fun roundTrip() {
        val tree = group(
            QuestFilterOperator.and,
            cond("highway", Operator.equals, "residential"),
            QuestFilterNode.Group(group(QuestFilterOperator.or, cond("surface", Operator.missing), cond("lanes", Operator.missing))),
        )
        val original = QuestDefinitionWithFilters("Test", "Q", listOf("surface"), tree, QuestDefinitionWithFilters.Geometries(point = true))
        val json = Json.stringify(original.toJson())
        val decoded = QuestDefinitionWithFilters.fromJson(Json.parseToNative(json) as Map<*, *>).makeQuestInstance()
        assertTrue(decoded.appliesTo(node(mapOf("highway" to "residential"))))
        assertFalse(decoded.appliesTo(node(mapOf("highway" to "residential", "surface" to "asphalt", "lanes" to "2"))))
        assertFalse(decoded.appliesTo(node(mapOf("highway" to "primary"))))
    }

    @Test fun validation() {
        assertEquals(
            QuestFilterGroup.Problem.neverMatches,
            group(QuestFilterOperator.and, cond("a", Operator.equals, "1"), cond("a", Operator.equals, "2")).problem,
        )
        assertEquals(
            QuestFilterGroup.Problem.alwaysMatches,
            group(QuestFilterOperator.or, cond("a", Operator.exists), cond("a", Operator.missing)).problem,
        )
        assertEquals(null, group(QuestFilterOperator.and, cond("a", Operator.exists), cond("b", Operator.missing)).problem)
    }
}
