// Port of Quests/QuestFilterNode.swift and QuestFilterValidation.swift

package app.kwi.quests

import app.kwi.util.tr
import java.util.UUID

enum class QuestFilterOperator(val rawValue: String, val jsonKey: String) {
    and("AND", "and"),
    or("OR", "or");

    val toggled get() = if (this == and) or else and
    val localizedTitle get() = tr(rawValue)
}

data class QuestFilterCondition(
    var key: String,
    var op: Operator,
    var value: String = "",
    val id: String = UUID.randomUUID().toString(),
) {
    enum class Operator {
        equals, notEquals, exists, missing;

        val takesValue get() = this == equals || this == notEquals
        val localizedTitle: String
            get() = when (this) {
                equals -> "="
                notEquals -> "≠"
                exists -> tr("exists")
                missing -> tr("missing")
            }
    }

    fun makePredicate(): (Map<String, String>) -> Boolean {
        val k = key.trim()
        if (k.isEmpty()) throw QuestError.emptyKeyString
        val v = value.trim()
        return when (op) {
            Operator.exists -> { tags -> tags[k] != null }
            Operator.missing -> { tags -> tags[k] == null }
            Operator.equals -> {
                if (v.isEmpty()) throw QuestError.emptyValueString
                ({ tags -> tags[k] == v })
            }
            Operator.notEquals -> {
                if (v.isEmpty()) throw QuestError.emptyValueString
                ({ tags -> tags[k] != v })
            }
        }
    }

    val expressionText: String
        get() {
            val k = key.trim().ifEmpty { "?" }
            return if (op.takesValue) "$k${op.localizedTitle}${value.trim().ifEmpty { "?" }}" else "$k ${op.localizedTitle}"
        }

    companion object {
        /** Converts a filter from the legacy flat filter list */
        fun fromLegacy(f: QuestDefinitionFilter): QuestFilterCondition = when {
            (f.relation == QuestDefinitionFilter.Relation.equal && f.tagValue == "") ||
                (f.relation == QuestDefinitionFilter.Relation.notEqual && f.tagValue == "*") -> QuestFilterCondition(f.tagKey, Operator.missing)
            (f.relation == QuestDefinitionFilter.Relation.equal && f.tagValue == "*") ||
                (f.relation == QuestDefinitionFilter.Relation.notEqual && f.tagValue == "") -> QuestFilterCondition(f.tagKey, Operator.exists)
            f.relation == QuestDefinitionFilter.Relation.equal -> QuestFilterCondition(f.tagKey, Operator.equals, f.tagValue)
            else -> QuestFilterCondition(f.tagKey, Operator.notEquals, f.tagValue)
        }
    }
}

sealed class QuestFilterNode {
    abstract val id: String

    data class Condition(val condition: QuestFilterCondition) : QuestFilterNode() {
        override val id get() = condition.id
    }

    data class Group(val group: QuestFilterGroup) : QuestFilterNode() {
        override val id get() = group.id
    }

    fun toJson(): Map<String, Any?> = when (this) {
        is Group -> mapOf(group.op.jsonKey to group.children.map { it.toJson() })
        is Condition -> when (condition.op) {
            QuestFilterCondition.Operator.exists -> mapOf("exists" to condition.key)
            QuestFilterCondition.Operator.missing -> mapOf("missing" to condition.key)
            QuestFilterCondition.Operator.equals -> mapOf("=" to listOf(condition.key, condition.value))
            QuestFilterCondition.Operator.notEquals -> mapOf("≠" to listOf(condition.key, condition.value))
        }
    }

    companion object {
        fun fromJson(json: Any?): QuestFilterNode {
            val m = json as? Map<*, *> ?: throw QuestError.malformedFilterTree
            if (m.size != 1) throw QuestError.malformedFilterTree
            val (key, value) = m.entries.first()
            return when (key) {
                "and", "or" -> {
                    val list = value as? List<*> ?: throw QuestError.malformedFilterTree
                    Group(QuestFilterGroup(if (key == "and") QuestFilterOperator.and else QuestFilterOperator.or, list.map { fromJson(it) }.toMutableList()))
                }
                "exists" -> Condition(QuestFilterCondition(value as? String ?: throw QuestError.malformedFilterTree, QuestFilterCondition.Operator.exists))
                "missing" -> Condition(QuestFilterCondition(value as? String ?: throw QuestError.malformedFilterTree, QuestFilterCondition.Operator.missing))
                "=", "≠", "!=" -> {
                    val pair = (value as? List<*>)?.map { it as? String ?: throw QuestError.malformedFilterTree } ?: throw QuestError.malformedFilterTree
                    if (pair.size != 2) throw QuestError.malformedFilterTree
                    Condition(
                        QuestFilterCondition(
                            pair[0],
                            if (key == "=") QuestFilterCondition.Operator.equals else QuestFilterCondition.Operator.notEquals,
                            pair[1],
                        ),
                    )
                }
                else -> throw QuestError.malformedFilterTree
            }
        }
    }
}

data class QuestFilterGroup(
    var op: QuestFilterOperator,
    var children: MutableList<QuestFilterNode> = ArrayList(),
    val id: String = UUID.randomUUID().toString(),
) {
    val allConditions: List<QuestFilterCondition>
        get() = children.flatMap {
            when (it) {
                is QuestFilterNode.Condition -> listOf(it.condition)
                is QuestFilterNode.Group -> it.group.allConditions
            }
        }

    fun group(withID: String): QuestFilterGroup? {
        if (withID == id) return this
        for (c in children) if (c is QuestFilterNode.Group) c.group.group(withID)?.let { return it }
        return null
    }

    fun condition(withID: String): QuestFilterCondition? {
        for (c in children) {
            when (c) {
                is QuestFilterNode.Condition -> if (c.condition.id == withID) return c.condition
                is QuestFilterNode.Group -> c.group.condition(withID)?.let { return it }
            }
        }
        return null
    }

    fun replaceCondition(condition: QuestFilterCondition): Boolean {
        for (i in children.indices) {
            when (val c = children[i]) {
                is QuestFilterNode.Condition -> if (c.condition.id == condition.id) {
                    children[i] = QuestFilterNode.Condition(condition)
                    return true
                }
                is QuestFilterNode.Group -> if (c.group.replaceCondition(condition)) return true
            }
        }
        return false
    }

    fun removeNode(withID: String): Boolean {
        val index = children.indexOfFirst { it.id == withID }
        if (index >= 0) {
            children.removeAt(index)
            return true
        }
        for (i in children.indices) {
            val c = children[i] as? QuestFilterNode.Group ?: continue
            if (c.group.removeNode(withID)) {
                if (c.group.children.isEmpty()) children.removeAt(i)
                return true
            }
        }
        return false
    }

    fun append(node: QuestFilterNode, toGroupWithID: String): Boolean {
        if (toGroupWithID == id) {
            children.add(node)
            return true
        }
        for (c in children) if (c is QuestFilterNode.Group && c.group.append(node, toGroupWithID)) return true
        return false
    }

    fun setOperator(newOp: QuestFilterOperator, forGroupWithID: String): Boolean {
        if (forGroupWithID == id) {
            op = newOp
            return true
        }
        for (c in children) if (c is QuestFilterNode.Group && c.group.setOperator(newOp, forGroupWithID)) return true
        return false
    }

    fun deepCopy(): QuestFilterGroup = QuestFilterGroup(
        op,
        children.map {
            when (it) {
                is QuestFilterNode.Condition -> QuestFilterNode.Condition(it.condition.copy())
                is QuestFilterNode.Group -> QuestFilterNode.Group(it.group.deepCopy())
            }
        }.toMutableList(),
        id,
    )

    fun makePredicate(): (Map<String, String>) -> Boolean {
        val predicates = children.map {
            when (it) {
                is QuestFilterNode.Condition -> it.condition.makePredicate()
                is QuestFilterNode.Group -> it.group.makePredicate()
            }
        }
        return when (op) {
            QuestFilterOperator.and -> { tags -> predicates.all { it(tags) } }
            QuestFilterOperator.or -> { tags -> predicates.any { it(tags) } }
        }
    }

    fun trimWhitespace() {
        for (c in children) {
            when (c) {
                is QuestFilterNode.Condition -> {
                    c.condition.key = c.condition.key.trim()
                    c.condition.value = c.condition.value.trim()
                }
                is QuestFilterNode.Group -> c.group.trimWhitespace()
            }
        }
    }

    val expressionText: String
        get() = children.mapNotNull {
            when (it) {
                is QuestFilterNode.Condition -> it.condition.expressionText
                is QuestFilterNode.Group -> {
                    if (it.group.children.isEmpty()) {
                        null
                    } else {
                        val t = it.group.expressionText
                        if (it.group.children.size > 1) "($t)" else t
                    }
                }
            }
        }.joinToString(" ${op.localizedTitle} ")

    fun toJson(): Map<String, Any?> = QuestFilterNode.Group(this).toJson()

    // MARK: Validation

    enum class Problem {
        neverMatches, alwaysMatches;

        val localizedDescription: String get() = if (this == neverMatches) tr("Never matches") else tr("Always matches")
    }

    private sealed class Constraint {
        data class Equals(val v: String) : Constraint()
        data class NotEquals(val v: String) : Constraint()
        object Present : Constraint()
        object Missing : Constraint()

        companion object {
            fun from(c: QuestFilterCondition): Constraint? {
                val v = c.value.trim()
                return when (c.op) {
                    QuestFilterCondition.Operator.equals -> if (v.isEmpty()) null else Equals(v)
                    QuestFilterCondition.Operator.notEquals -> if (v.isEmpty()) null else NotEquals(v)
                    QuestFilterCondition.Operator.exists -> Present
                    QuestFilterCondition.Operator.missing -> Missing
                }
            }

            fun contradictory(a: Constraint, b: Constraint): Boolean = when {
                a is Equals && b is Equals -> a.v != b.v
                a is Equals && b is NotEquals -> a.v == b.v
                a is NotEquals && b is Equals -> a.v == b.v
                (a is Equals && b is Missing) || (a is Missing && b is Equals) -> true
                (a is Present && b is Missing) || (a is Missing && b is Present) -> true
                else -> false
            }

            fun exhaustive(a: Constraint, b: Constraint): Boolean = when {
                a is NotEquals && b is NotEquals -> a.v != b.v
                a is Equals && b is NotEquals -> a.v == b.v
                a is NotEquals && b is Equals -> a.v == b.v
                (a is NotEquals && b is Present) || (a is Present && b is NotEquals) -> true
                (a is Present && b is Missing) || (a is Missing && b is Present) -> true
                else -> false
            }
        }
    }

    val problem: Problem?
        get() {
            val conditions = children.mapNotNull { child ->
                val c = (child as? QuestFilterNode.Condition)?.condition ?: return@mapNotNull null
                val key = c.key.trim()
                if (key.isEmpty()) return@mapNotNull null
                val constraint = Constraint.from(c) ?: return@mapNotNull null
                Pair(key, constraint)
            }
            for (i in conditions.indices) {
                for (j in i + 1 until conditions.size) {
                    if (conditions[i].first != conditions[j].first) continue
                    val a = conditions[i].second
                    val b = conditions[j].second
                    when (op) {
                        QuestFilterOperator.and -> if (Constraint.contradictory(a, b)) return Problem.neverMatches
                        QuestFilterOperator.or -> if (Constraint.exhaustive(a, b)) return Problem.alwaysMatches
                    }
                }
            }
            return null
        }

    companion object {
        fun fromJson(json: Any?): QuestFilterGroup =
            (QuestFilterNode.fromJson(json) as? QuestFilterNode.Group)?.group ?: throw QuestError.malformedFilterTree

        /** Converts the legacy flat filter list into a tree */
        fun fromLegacy(filters: List<QuestDefinitionFilter>, editKeys: List<String>): QuestFilterGroup {
            val normalized = filters.map { f ->
                if (f.included == QuestDefinitionFilter.Included.include) {
                    f
                } else {
                    QuestDefinitionFilter(
                        f.tagKey, f.tagValue,
                        if (f.relation == QuestDefinitionFilter.Relation.equal) QuestDefinitionFilter.Relation.notEqual else QuestDefinitionFilter.Relation.equal,
                        QuestDefinitionFilter.Included.include,
                    )
                }
            }
            val buckets = ArrayList<Pair<String?, MutableList<QuestDefinitionFilter>>>() // null = standalone
            for (f in normalized) {
                val bucket: String? = when (f.relation) {
                    QuestDefinitionFilter.Relation.equal -> if (f.tagValue == "" && editKeys.contains(f.tagKey)) "\u0000missingEditKey" else "key:" + f.tagKey
                    QuestDefinitionFilter.Relation.notEqual -> null
                }
                val existing = if (bucket != null) buckets.firstOrNull { it.first == bucket } else null
                if (existing != null) existing.second.add(f) else buckets.add(Pair(bucket, mutableListOf(f)))
            }
            val children = buckets.map { (_, items) ->
                val conditions = items.map { QuestFilterNode.Condition(QuestFilterCondition.fromLegacy(it)) }
                if (conditions.size == 1) conditions[0] else QuestFilterNode.Group(QuestFilterGroup(QuestFilterOperator.or, conditions.toMutableList()))
            }
            return QuestFilterGroup(QuestFilterOperator.and, children.toMutableList())
        }
    }
}

/** A filter in the legacy flat format */
class QuestDefinitionFilter(val tagKey: String, val tagValue: String, val relation: Relation, val included: Included) {
    enum class Relation(val rawValue: String) { equal("="), notEqual("≠") }
    enum class Included { include, exclude }

    companion object {
        fun fromJson(m: Map<*, *>): QuestDefinitionFilter = QuestDefinitionFilter(
            m["tagKey"] as? String ?: "",
            m["tagValue"] as? String ?: "",
            if (m["relation"] == "≠") Relation.notEqual else Relation.equal,
            if (m["included"] == "exclude") Included.exclude else Included.include,
        )
    }
}
