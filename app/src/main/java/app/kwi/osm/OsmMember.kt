// Port of Shared/OSMModels/OsmMember.swift

package app.kwi.osm

class OsmMember(val type: OSM_TYPE, val ref: OsmIdentifier, val role: String?) {
    var obj: OsmBaseObject? = null
        private set

    constructor(serverMember: OsmServerMember) : this(serverMember.type, serverMember.ref, serverMember.role)

    constructor(obj: OsmBaseObject, role: String?) : this(obj.osmType, obj.ident, role) {
        this.obj = obj
    }

    override fun toString() = "OsmMember role=${role ?: ""}; type=$type; ref=$ref;"

    fun deresolveRef() {
        obj = null
    }

    fun resolveRef(to: OsmBaseObject) {
        check(ref == to.ident)
        obj = to
    }

    fun isNode() = type == OSM_TYPE.NODE
    fun isWay() = type == OSM_TYPE.WAY
    fun isRelation() = type == OSM_TYPE.RELATION
}
