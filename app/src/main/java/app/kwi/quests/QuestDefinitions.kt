// Port of Quests/QuestDefinitionWithFeatures.swift and QuestDefinitionWithFilters.swift

package app.kwi.quests

import app.kwi.osm.GEOMETRY
import app.kwi.osm.OsmBaseObject
import app.kwi.presets.PresetFeature
import app.kwi.presets.PresetsDatabase

sealed interface QuestDefinition {
    val title: String
    fun makeQuestInstance(): QuestProtocol
    fun toJson(): Map<String, Any?>
}

class QuestDefinitionWithFeatures(
    val ident: String = "",
    override val title: String,
    val label: String,
    val tagKey: String,
    val includeFeatures: List<String>,
    val accepts: ((String) -> Boolean)? = null,
) : QuestDefinition {
    override fun toJson(): Map<String, Any?> = linkedMapOf(
        "title" to title,
        "label" to label,
        "tagKey" to tagKey,
        "includeFeatures" to includeFeatures,
    )

    override fun makeQuestInstance(): QuestProtocol {
        if (!QuestProtocol.isCharacter(label) && !QuestProtocol.isImage(label)) throw QuestError.illegalLabel(label)
        val features = includeFeatures.ifEmpty { featuresContaining(tagKey, more = false) }
        val include = features.map { PresetsDatabase.shared.stdFeatures[it] ?: throw QuestError.unknownFeature(it) }
        val includeFunc = predicateFor(include)
        val editKey = tagKey
        return QuestInstance(
            ident, title, label, listOf(editKey),
            appliesToObject = { obj -> obj.tags[editKey] == null && includeFunc(obj.tags) },
            acceptsValue = accepts ?: { it.isNotEmpty() },
        )
    }

    companion object {
        fun fromJson(m: Map<*, *>): QuestDefinitionWithFeatures = QuestDefinitionWithFeatures(
            title = m["title"] as? String ?: throw QuestError.malformedFilterTree,
            label = m["label"] as? String ?: throw QuestError.malformedFilterTree,
            tagKey = (m["presetKey"] as? String) ?: (m["tagKey"] as? String) ?: throw QuestError.malformedFilterTree,
            includeFeatures = (m["includeFeatures"] as? List<*>)?.map { it as String } ?: throw QuestError.malformedFilterTree,
        )

        fun predicateFor(features: List<PresetFeature>): (Map<String, String>) -> Boolean = matchFunc(features.map { it.tags })

        private fun matchFunc(featureList: List<Map<String, String>>): (Map<String, String>) -> Boolean {
            if (featureList.isEmpty()) return { false }
            val matchDict = HashMap<String, MutableList<Map<String, String>>>()
            for (f in featureList) for (key in f.keys) matchDict.getOrPut(key) { ArrayList() }.add(f)
            fun matches(candidate: Map<String, String>, feature: Map<String, String>): Boolean =
                feature.all { (k, v) -> candidate[k]?.let { it == v || v == "*" } ?: false }
            return { candidate ->
                candidate.keys.any { key -> matchDict[key]?.any { matches(candidate, it) } ?: false }
            }
        }

        fun featuresContaining(presetKey: String, more: Boolean): List<String> {
            val names = PresetsDatabase.shared.stdFeatures.values.mapNotNull {
                if (it.fieldContainingTagKey(presetKey, more) != null) it.featureID else null
            }
            if (names.isEmpty()) throw QuestError.unknownKey(presetKey)
            return names
        }
    }
}

class QuestDefinitionWithFilters(
    override val title: String,
    val label: String,
    val editKeys: List<String>,
    val filterTree: QuestFilterGroup,
    val geometry: Geometries,
) : QuestDefinition {
    data class Geometries(val point: Boolean = false, val line: Boolean = false, val area: Boolean = false, val vertex: Boolean = false) {
        fun isEmpty() = (point && line && vertex && area) || (!point && !line && !vertex && !area)
        fun toJson() = mapOf("point" to point, "line" to line, "area" to area, "vertex" to vertex)

        companion object {
            fun fromJson(m: Map<*, *>?) = if (m == null) {
                Geometries()
            } else {
                Geometries(m["point"] == true, m["line"] == true, m["area"] == true, m["vertex"] == true)
            }
        }
    }

    override fun toJson(): Map<String, Any?> = linkedMapOf(
        "title" to title,
        "label" to label,
        "editKeys" to editKeys,
        "filterTree" to filterTree.toJson(),
        "geometry" to geometry.toJson(),
    )

    override fun makeQuestInstance(): QuestProtocol {
        if (!QuestProtocol.isImage(label) && !QuestProtocol.isCharacter(label)) throw QuestError.illegalLabel(label)
        if (filterTree.children.isEmpty()) throw QuestError.noFiltersDefined
        val filterPred = filterTree.makePredicate()
        val geomPred: ((GEOMETRY) -> Boolean)? = if (geometry.isEmpty()) {
            null
        } else {
            val list = buildList {
                if (geometry.point) add(GEOMETRY.POINT)
                if (geometry.line) add(GEOMETRY.LINE)
                if (geometry.area) add(GEOMETRY.AREA)
                if (geometry.vertex) add(GEOMETRY.VERTEX)
            }
            ({ g: GEOMETRY -> list.contains(g) })
        }
        val pred: (OsmBaseObject) -> Boolean = if (geomPred != null) {
            { geomPred(it.geometry()) && filterPred(it.tags) }
        } else {
            { filterPred(it.tags) }
        }
        return QuestInstance(title, title, label, editKeys, pred) { true }
    }

    companion object {
        fun fromJson(m: Map<*, *>): QuestDefinitionWithFilters {
            val title = m["title"] as? String ?: throw QuestError.malformedFilterTree
            val label = m["label"] as? String ?: throw QuestError.malformedFilterTree
            val editKeys: List<String> = when {
                m["tagKey"] is String -> (m["tagKey"] as String).split(",")
                m["tagKeys"] is List<*> -> (m["tagKeys"] as List<*>).map { it as String }
                else -> (m["editKeys"] as? List<*>)?.map { it as String } ?: throw QuestError.malformedFilterTree
            }
            val legacy = (m["filters"] as? List<*>)?.map { QuestDefinitionFilter.fromJson(it as Map<*, *>) }
            val tree = if (m.containsKey("filterTree")) {
                try {
                    QuestFilterGroup.fromJson(m["filterTree"])
                } catch (e: Exception) {
                    legacy?.let { QuestFilterGroup.fromLegacy(it, editKeys) } ?: throw e
                }
            } else {
                QuestFilterGroup.fromLegacy(legacy ?: throw QuestError.malformedFilterTree, editKeys)
            }
            return QuestDefinitionWithFilters(title, label, editKeys, tree, Geometries.fromJson(m["geometry"] as? Map<*, *>))
        }
    }
}
