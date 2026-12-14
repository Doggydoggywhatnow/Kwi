// Port of Quests/QuestDefinition.swift

package app.kwi.quests

import app.kwi.osm.OsmBaseObject
import app.kwi.util.trf
import app.kwi.util.tr

interface QuestProtocol {
    /** Uniquely identifies the quest */
    val ident: String

    /** Localized instructions on what action to take */
    val title: String

    /** The emoji/character/image used on the quest pin */
    val label: String

    /** The keys the user is being asked to set */
    val editKeys: List<String>
    fun appliesTo(obj: OsmBaseObject): Boolean
    fun accepts(tagValue: String): Boolean

    companion object {
        fun isImage(label: String) = label.startsWith("ic_quest_")
        fun isCharacter(label: String) = label.codePointCount(0, label.length) == 1
    }
}

class QuestInstance(
    override val ident: String,
    override val title: String,
    override val label: String,
    override val editKeys: List<String>,
    val appliesToObject: (OsmBaseObject) -> Boolean,
    val acceptsValue: (String) -> Boolean,
) : QuestProtocol {
    override fun appliesTo(obj: OsmBaseObject) = appliesToObject(obj)
    override fun accepts(tagValue: String) = acceptsValue(tagValue)
}

class QuestError(message: String) : Exception(message) {
    companion object {
        fun unknownKey(text: String) = QuestError(trf("The tag key '%@' is not referenced by any features", text))
        fun unknownFeature(text: String) = QuestError(trf("The feature '%@' does not exist", text))
        fun illegalLabel(text: String) = QuestError(trf("The quest label '%@' must be a single character", text))
        val noFiltersDefined get() = QuestError(tr("No filters are defined for the quest"))
        val emptyKeyString get() = QuestError(tr("Empty tag key is not permitted"))
        val emptyValueString get() = QuestError(tr("Empty tag value is not permitted"))
        val malformedFilterTree get() = QuestError(tr("The quest filter is malformed"))
    }
}
