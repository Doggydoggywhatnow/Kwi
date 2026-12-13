// Port of Shared/OSMModels/QuadMap.swift

package app.kwi.osm

import app.kwi.util.OSMPoint
import app.kwi.util.OSMRect
import app.kwi.util.OSMSize
import java.util.Date

class QuadMap(val rootQuad: QuadBox = QuadBox(), val encodingContentsOnSave: Boolean) {

    fun countOfObjects() = rootQuad.countOfObjects()
    fun isEmpty() = rootQuad.isEmpty()

    // MARK: Regions

    fun missingQuads(forRect: OSMRect): List<QuadBox> {
        var newRect = forRect
        val quads = ArrayList<QuadBox>()
        if (newRect.origin.x + newRect.size.width > 180) {
            val half = OSMRect(
                OSMPoint(-180.0, newRect.origin.y),
                OSMSize(newRect.origin.x + newRect.size.width - 180.0, newRect.size.height),
            )
            rootQuad.missingPieces(quads, half)
            newRect = OSMRect(newRect.origin, OSMSize(180 - newRect.origin.x, newRect.size.height))
        }
        rootQuad.missingPieces(quads, newRect)
        return quads
    }

    fun updateDownloadStatus(quad: QuadBox, success: Boolean) = quad.updateDownloadStatus(success)

    fun enumerate(block: (QuadBox) -> Unit) = rootQuad.enumerate(block)

    fun downloadCount(): Int {
        var c = 0
        enumerate { if (it.isDownloaded) c += 1 }
        return c
    }

    // MARK: Spatial

    fun addMember(member: OsmBaseObject) = rootQuad.addMember(member, member.boundingBox)

    fun removeMember(member: OsmBaseObject): Boolean = rootQuad.removeMember(member, member.boundingBox)

    fun updateMember(member: OsmBaseObject, toBox: OSMRect, fromBox: OSMRect) {
        if (fromBox == toBox) return
        val fromQuad = rootQuad.getQuadBoxContaining(member, fromBox)
        if (fromQuad != null) {
            fromQuad.removeMember(member, fromBox)
            rootQuad.addMember(member, toBox)
        } else {
            rootQuad.addMember(member, toBox)
        }
    }

    fun updateMember(member: OsmBaseObject, fromBox: OSMRect) = updateMember(member, member.boundingBox, fromBox)

    fun findObjects(inArea: OSMRect, block: (OsmBaseObject) -> Unit) = rootQuad.findObjects(inArea, block)

    fun enumerateObjects(block: (OsmBaseObject, OSMRect) -> Unit) = rootQuad.enumerateObjects(block)

    fun discardOldestQuads(fraction: Double, oldest: Date): Date? = rootQuad.discardOldestQuads(fraction, oldest)
    fun pointIsCovered(point: OSMPoint) = rootQuad.pointIsCovered(point)
    fun anyNodeIsCovered(nodeList: List<OsmNode>) = rootQuad.anyNodeIsCovered(nodeList)
    fun deleteObjects(predicate: (OsmBaseObject) -> Boolean) = rootQuad.deleteObjects(predicate)

    /** Check that every object appears exactly once in the object tree (debug only) */
    fun consistencyCheck(
        nodes: Map<OsmIdentifier, OsmNode>,
        ways: Map<OsmIdentifier, OsmWay>,
        relations: Map<OsmIdentifier, OsmRelation>,
    ): Boolean {
        val countDict = HashMap<OsmExtendedIdentifier, Int>()
        val seen = HashSet<OsmExtendedIdentifier>()
        rootQuad.enumerateObjects { obj, _ ->
            val id = obj.extendedIdentifier
            countDict[id] = (countDict[id] ?: 0) + 1
            seen.add(id)
        }
        if (countDict.values.any { it != 1 }) return false
        val all = nodes.values.filter { !it.deleted } + ways.values.filter { !it.deleted } + relations.values.filter { !it.deleted }
        return all.all { seen.contains(it.extendedIdentifier) }
    }
}
