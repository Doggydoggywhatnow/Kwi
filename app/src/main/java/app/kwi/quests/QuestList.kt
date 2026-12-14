// Port of Quests/QuestList.swift

package app.kwi.quests

import app.kwi.osm.OsmNode
import app.kwi.osm.OsmWay
import app.kwi.presets.PresetsDatabase
import app.kwi.util.Json
import app.kwi.util.Pref
import app.kwi.util.UserPrefs
import app.kwi.util.tr
import java.util.Date
import java.util.UUID

class QuestUserList(val list: MutableList<QuestDefinition> = ArrayList()) {
    fun toJson(): Map<String, Any?> = linkedMapOf(
        "featureQuestList" to list.filterIsInstance<QuestDefinitionWithFeatures>().map { it.toJson() },
        "filterQuestList" to list.filterIsInstance<QuestDefinitionWithFilters>().map { it.toJson() },
    )

    fun asJsonString(): String = Json.stringify(toJson())

    fun save(pref: Pref<ByteArray>) {
        pref.value = asJsonString().toByteArray()
    }

    companion object {
        /** Parses a user list, a bare array of feature quests, or a single quest */
        fun fromJsonData(data: ByteArray): QuestUserList {
            val root = Json.parseToNative(String(data))
            if (root is List<*>) {
                return QuestUserList(root.map { QuestDefinitionWithFeatures.fromJson(it as Map<*, *>) }.toMutableList())
            }
            val m = root as? Map<*, *> ?: throw QuestError.malformedFilterTree
            if (m.containsKey("featureQuestList") || m.containsKey("filterQuestList")) {
                val simple = (m["featureQuestList"] as? List<*>)?.mapNotNull {
                    try {
                        QuestDefinitionWithFeatures.fromJson(it as Map<*, *>)
                    } catch (_: Exception) {
                        null
                    }
                } ?: emptyList()
                val advanced = (m["filterQuestList"] as? List<*>)?.mapNotNull {
                    try {
                        QuestDefinitionWithFilters.fromJson(it as Map<*, *>)
                    } catch (_: Exception) {
                        null
                    }
                } ?: emptyList()
                return QuestUserList((simple + advanced).toMutableList())
            }
            // a single quest
            val single: QuestDefinition = if (m.containsKey("includeFeatures")) QuestDefinitionWithFeatures.fromJson(m) else QuestDefinitionWithFilters.fromJson(m)
            return QuestUserList(mutableListOf(single))
        }

        fun fromPrefs(pref: Pref<ByteArray>): QuestUserList = try {
            pref.value?.let { fromJsonData(it) } ?: QuestUserList()
        } catch (_: Exception) {
            QuestUserList()
        }
    }
}

class QuestList private constructor() {
    private val builtinList: List<QuestProtocol>
    var userQuests: QuestUserList
        private set
    var list: MutableList<QuestProtocol>
        private set
    private var enabled = HashMap<String, Boolean>()

    init {
        builtinList = try {
            makeBuiltins()
        } catch (e: Exception) {
            println("Quest initialization error: $e")
            emptyList()
        }
        list = builtinList.toMutableList()
        userQuests = QuestUserList()
        loadPrefs()
        list.addAll(userQuests.list.mapNotNull {
            try {
                it.makeQuestInstance()
            } catch (_: Exception) {
                null
            }
        })
        sortList()
    }

    private fun makeBuiltins(): List<QuestProtocol> {
        val phonePredicate = predicateForKey("phone", more = false)
        val websitePredicate = predicateForKey("website", more = false)
        val surfaceOk: (String?) -> Boolean = { it == null || it == "paved" || it == "unpaved" }
        return listOf(
            QuestInstance("__BuildingType", tr("Add Building Type"), "ic_quest_building", listOf("building"), { it.tags["building"] == "yes" }) { true },
            QuestInstance("__CrossingMarkings", tr("Add Crossing Markings"), "ic_quest_pedestrian_crossing", listOf("crossing:markings"), { obj ->
                fun common(tags: Map<String, String>) = tags["crossing:markings"] == null && tags["crossing"] != "unmarked"
                val tags = obj.tags
                when {
                    obj is OsmNode && tags["highway"] == "crossing" && tags["foot"] != "no" -> common(tags)
                    obj is OsmWay -> {
                        val highway = tags["highway"]
                        if ((highway == "footway" || highway == "path" || highway == "cycleway") && tags[highway] == "crossing") common(tags) else false
                    }
                    else -> false
                }
            }) { true },
            QuestInstance("__HighwaySurface", tr("Add Highway Surface"), "ic_quest_way_surface", listOf("surface"), { obj ->
                obj is OsmWay && obj.tags["highway"] in setOf("primary", "secondary", "tertiary", "unclassified", "residential", "living_street", "service", "track") &&
                    surfaceOk(obj.tags["surface"])
            }) { true },
            QuestDefinitionWithFeatures("__OpeningHours", tr("Add Opening Hours"), "ic_quest_opening_hours", "opening_hours", emptyList()).makeQuestInstance(),
            QuestInstance("__PanoramaxPhoto", tr("Add Panoramax Photo"), "ic_quest_panoramax", listOf("panoramax"), { obj ->
                websitePredicate(obj.tags) && obj.tags["panoramax"] == null
            }) { v ->
                try {
                    UUID.fromString(v)
                    true
                } catch (_: Exception) {
                    false
                }
            },
            QuestInstance("__ParkingLotTYpe", tr("Add Parking Type"), "ic_quest_parking", listOf("parking"), { it.tags["amenity"] == "parking" && it.tags["parking"] == null }) { true },
            QuestInstance("__TelephoneNumber", tr("Add Telephone Number"), "ic_quest_phone", listOf("phone"), { obj ->
                val tags = obj.tags
                phonePredicate(tags) && tags["phone"] == null && tags["contact:phone"] == null
            }) { text -> text.count { it.isDigit() } > 5 },
            QuestInstance("__SidewalkSurface", tr("Add Sidewalk Surface"), "ic_quest_sidewalk", listOf("surface"), { obj ->
                obj is OsmWay && obj.tags["highway"] in setOf("footway", "path", "pedestrian") && surfaceOk(obj.tags["surface"])
            }) { true },
            QuestInstance("__SpeedLimit", tr("Add Speed Limit"), "ic_quest_max_speed", listOf("maxspeed"), { obj ->
                val highway = obj.tags["highway"]
                obj is OsmWay && highway != null && obj.tags["maxspeed"] == null && obj.tags["maxspeed:forward"] == null &&
                    obj.tags["maxspeed:backward"] == null &&
                    highway in setOf("motorway", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential", "living_street")
            }) { v ->
                val s = app.kwi.util.Scanner(v)
                s.scanInt() != null || s.scanString("none") != null
            },
            QuestInstance("__Website", tr("Add Website"), "🌐", listOf("website"), { obj ->
                val tags = obj.tags
                websitePredicate(tags) && tags["website"] == null && tags["contact:website"] == null
            }) { text ->
                try {
                    java.net.URI(text)
                    true
                } catch (_: Exception) {
                    false
                }
            },
            resurveyQuest(2.0),
        )
    }

    private fun resurveyQuest(ageInYears: Double): QuestProtocol {
        val ageMillis = (ageInYears * 365.25 * 24 * 3600 * 1000).toLong()
        val dateString = app.kwi.osm.OsmBaseObject.rfc3339DateFormatter().format(Date(System.currentTimeMillis() - ageMillis))
        val shopPredicate = predicateForKey("phone", more = true)
        return QuestInstance(
            "__needsSurvey", tr("Needs Survey"), "ic_quest_check", listOf("check_date", "name", "phone", "opening_hours"),
            { obj -> !(obj.timestamp >= dateString || obj.isModified) && shopPredicate(obj.tags) },
        ) { true }
    }

    fun sortList() {
        list.sortWith { a, b ->
            val au = isUserQuest(a)
            val bu = isUserQuest(b)
            if (au != bu) {
                if (bu) -1 else 1
            } else {
                a.title.compareTo(b.title, ignoreCase = true)
            }
        }
    }

    fun loadPrefs() {
        enabled = HashMap(UserPrefs.shared.questTypeEnabledDict.value ?: emptyMap())
        if (UserPrefs.shared.questUserDefinedListV2.value != null) {
            userQuests = QuestUserList.fromPrefs(UserPrefs.shared.questUserDefinedListV2)
        } else {
            userQuests = QuestUserList.fromPrefs(UserPrefs.shared.questUserDefinedListV1)
            if (userQuests.list.isNotEmpty()) saveQuestList()
        }
    }

    private fun saveEnabledDict() {
        UserPrefs.shared.questTypeEnabledDict.value = enabled.toMap()
    }

    private fun saveQuestList() = userQuests.save(UserPrefs.shared.questUserDefinedListV2)

    fun addUserQuest(quest: QuestDefinition, replacing: QuestDefinition?) {
        val def = quest.makeQuestInstance()
        if (replacing != null) {
            userQuests.list.removeAll { it.title == replacing.title }
            list.removeAll { it.title == replacing.title }
        }
        userQuests.list.removeAll { it.title == quest.title }
        list.removeAll { it.title == quest.title }
        userQuests.list.add(quest)
        list.add(def)
        userQuests.list.sortBy { it.title }
        sortList()
        saveQuestList()
    }

    fun remove(index: Int) {
        val item = list.removeAt(index)
        userQuests.list.removeAll { it.title == item.title }
        enabled.remove(item.ident)
        saveEnabledDict()
        saveQuestList()
    }

    fun questsForObject(obj: app.kwi.osm.OsmBaseObject): List<QuestProtocol> = list.filter { isEnabled(it) && it.appliesTo(obj) }

    fun setEnabled(quest: QuestProtocol, isEnabled: Boolean) {
        enabled[quest.ident] = isEnabled
        saveEnabledDict()
    }

    fun isEnabled(quest: QuestProtocol) = enabled[quest.ident] ?: true
    fun isUserQuest(quest: QuestProtocol) = !quest.ident.startsWith("__")

    fun importQuests(text: String, replaceAll: Boolean = false) {
        val newQuests = QuestUserList.fromJsonData(text.toByteArray())
        if (replaceAll) {
            list.removeAll { isUserQuest(it) }
            userQuests.list.clear()
        }
        for (q in newQuests.list) addUserQuest(q, null)
    }

    fun exportQuests(): String = org.json.JSONObject(Json.stringify(userQuests.toJson())).toString(2).replace("\\/", "/")

    fun userDefinition(quest: QuestProtocol): QuestDefinition? = userQuests.list.firstOrNull { it.title == quest.title }

    companion object {
        val shared: QuestList by lazy { QuestList() }

        fun predicateForKey(key: String, more: Boolean): (Map<String, String>) -> Boolean {
            val featureStrings = QuestDefinitionWithFeatures.featuresContaining(key, more)
            val features = featureStrings.mapNotNull { PresetsDatabase.shared.stdFeatures[it] }
            return QuestDefinitionWithFeatures.predicateFor(features)
        }
    }
}
