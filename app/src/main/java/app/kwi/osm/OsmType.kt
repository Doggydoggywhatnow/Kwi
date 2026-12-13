// Port of Shared/OSMModels/OsmType.swift

package app.kwi.osm

class OsmObjectError(message: String) : Exception(message) {
    companion object {
        val invalidRelationMemberType = OsmObjectError("invalidRelationMemberType")
        val invalidObjectType = OsmObjectError("invalidObjectType")
    }
}

enum class OSM_TYPE(val rawValue: Int) {
    NODE(1),
    WAY(2),
    RELATION(3);

    val string: String
        get() = when (this) {
            NODE -> "node"
            WAY -> "way"
            RELATION -> "relation"
        }

    override fun toString() = string

    companion object {
        fun fromRaw(raw: Int): OSM_TYPE? = entries.firstOrNull { it.rawValue == raw }
        fun fromString(string: String): OSM_TYPE = when (string) {
            "node" -> NODE
            "way" -> WAY
            "relation" -> RELATION
            else -> throw OsmObjectError.invalidObjectType
        }
    }
}

enum class ONEWAY(val rawValue: Int) { BACKWARD(-1), NONE(0), FORWARD(1) }

enum class TRISTATE { UNKNOWN, YES, NO }

const val PATH_SCALING = 256 * 256.0

typealias OsmIdentifier = Long

@JvmInline
value class OsmExtendedIdentifier private constructor(private val rawValue: Long) {
    constructor(type: OSM_TYPE, ident: OsmIdentifier) :
        this((ident shl typeWidth) or (type.rawValue.toLong() and typeMask))

    val type: OSM_TYPE get() = OSM_TYPE.fromRaw((rawValue and typeMask).toInt())!!
    val ident: OsmIdentifier get() = rawValue shr typeWidth

    val debugDescription: String get() = "${type.string}-$ident"

    companion object {
        private const val typeWidth = 2
        private const val typeMask = (1L shl typeWidth) - 1
    }
}

enum class GEOMETRY(val rawValue: String) {
    POINT("point"),
    LINE("line"),
    AREA("area"), // closed way or multipolygon
    VERTEX("vertex"),
    RELATION("relation"); // typically route relation

    companion object {
        fun fromRaw(s: String): GEOMETRY? = entries.firstOrNull { it.rawValue == s }
    }
}
