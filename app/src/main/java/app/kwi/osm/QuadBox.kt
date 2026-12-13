// Port of Shared/OSMModels/QuadBox.swift
//
// Dates are stored as seconds since 1970 (Swift used seconds since 2001).

package app.kwi.osm

import app.kwi.util.OSMPoint
import app.kwi.util.OSMRect
import java.util.Date

private const val MinRectSize = 360.0 / (1 shl 18).toDouble()
private val MAP_RECT = OSMRect(-180.0, -90.0, 360.0, 180.0)
private const val MAX_MEMBERS_PER_LEVEL = 40
private const val MAX_DEPTH = 26

private enum class QUAD_ENUM(val rawValue: Int) {
    SE(0), SW(1), NE(2), NW(3);

    companion object {
        fun fromRaw(raw: Int) = entries[raw]
    }
}

fun nowSeconds(): Double = System.currentTimeMillis() / 1000.0

class QuadBox private constructor(val rect: OSMRect, var parent: QuadBox?) {
    constructor() : this(MAP_RECT, null)

    var children: Array<QuadBox?> = arrayOfNulls(4)

    /** this quad successfully downloaded all of its data, so we don't need to track children anymore */
    var isDownloaded = false
    var downloadDate = 0.0

    /** this quad is currently being downloaded */
    var busy = false
    var isSplit = false

    /** member is used only for spatial */
    var members = ArrayList<OsmBaseObject>()

    fun reset() {
        children = arrayOfNulls(4)
        isDownloaded = false
        busy = false
        isSplit = false
        downloadDate = 0.0
        members = ArrayList()
    }

    fun hasChildren() = children.any { it != null }

    fun enumerateWithBlock(block: (QuadBox) -> Unit) {
        block(this)
        for (child in children) child?.enumerateWithBlock(block)
    }

    fun quadForRect(target: OSMRect): QuadBox {
        for (child in children) {
            if (child != null && child.rect.containsRect(target)) return child.quadForRect(target)
        }
        return this
    }

    // MARK: Region

    fun missingPieces(missing: MutableList<QuadBox>, needed: OSMRect) {
        if (isDownloaded || busy) return
        if (rect.size.width <= MinRectSize) {
            busy = true
            missing.add(this)
            return
        }
        if (needed.containsRect(rect) && !hasChildren()) {
            busy = true
            missing.add(this)
            return
        }
        for (child in QUAD_ENUM.entries) {
            val rc = ChildRect(child, rect)
            if (needed.intersectsRect(rc)) {
                if (children[child.rawValue] == null) children[child.rawValue] = QuadBox(rc, this)
                children[child.rawValue]!!.missingPieces(missing, needed)
            }
        }
    }

    /** This runs after we attempted to download a quad. */
    fun updateDownloadStatus(success: Boolean) {
        val parent = parent
        if (parent != null && parent.isDownloaded) {
            busy = false
            if (countBusy() == 0) delete()
            return
        }
        busy = false
        if (success) {
            downloadDate = nowSeconds()
            isDownloaded = true
            children = arrayOfNulls(4)
            if (parent != null) {
                val childrenComplete = parent.children.all { it?.isDownloaded ?: false }
                if (childrenComplete) parent.isDownloaded = true
            }
        }
    }

    /** Delete ourself from the quad tree */
    private fun delete() {
        parent?.let { p ->
            val index = p.children.indexOfFirst { it === this }
            if (index >= 0) p.children[index] = null
            parent = null
        }
        children = arrayOfNulls(4)
    }

    fun enumerate(block: (QuadBox) -> Unit) = enumerateWithBlock(block)

    fun countOfObjects(): Int {
        var count = 0
        enumerateWithBlock { count += it.members.size }
        return count
    }

    fun isEmpty() = members.isEmpty() && children.all { it == null }

    fun countBusy(): Int {
        var c = if (busy) 1 else 0
        for (child in children) if (child != null) c += child.countBusy()
        return c
    }

    private fun childForRect(member: OSMRect): QUAD_ENUM? {
        val midX = rect.origin.x + rect.size.width * 0.5
        val midY = rect.origin.y + rect.size.height * 0.5
        var west = false
        var north = false
        if (member.origin.x < midX) {
            if (member.origin.x + member.size.width >= midX) return null
            west = true
        }
        if (member.origin.y < midY) {
            if (member.origin.y + member.size.height >= midY) return null
            north = true
        }
        val raw = ((if (north) 1 else 0) shl 1) or (if (west) 1 else 0)
        return QUAD_ENUM.fromRaw(raw)
    }

    // spatial specific

    private fun addMember(member: OsmBaseObject, bbox: OSMRect, depth: Int) {
        if (!isSplit && (depth >= MAX_DEPTH || members.size < MAX_MEMBERS_PER_LEVEL)) {
            members.add(member)
            return
        }
        if (!isSplit) {
            isSplit = true
            val childList = members
            members = ArrayList()
            for (c in childList) addMember(c, c.boundingBox, depth)
        }
        val index = childForRect(bbox)
        if (index != null) {
            if (children[index.rawValue] == null) {
                children[index.rawValue] = QuadBox(ChildRect(index, rect), this)
            }
            children[index.rawValue]!!.addMember(member, bbox, depth + 1)
        } else {
            if (members.any { it === member }) return
            members.add(member)
        }
    }

    fun addMember(member: OsmBaseObject, bbox: OSMRect) = addMember(member, bbox, 0)

    fun removeMember(member: OsmBaseObject, bbox: OSMRect): Boolean {
        val index = members.indexOfFirst { it === member }
        if (index >= 0) {
            members.removeAt(index)
            return true
        }
        for (child in QUAD_ENUM.entries) {
            val c = children[child.rawValue] ?: continue
            val rc = ChildRect(child, rect)
            if (bbox.intersectsRect(rc)) {
                if (c.removeMember(member, bbox)) return true
            }
        }
        return false
    }

    fun getQuadBoxContaining(member: OsmBaseObject, bbox: OSMRect): QuadBox? {
        if (members.any { it === member }) return this
        for (child in QUAD_ENUM.entries) {
            val rc = ChildRect(child, rect)
            if (bbox.intersectsRect(rc)) {
                return children[child.rawValue]?.getQuadBoxContaining(member, bbox)
            }
        }
        return null
    }

    fun findObjects(inArea: OSMRect, block: (OsmBaseObject) -> Unit) {
        val stack = ArrayList<QuadBox>(32)
        stack.add(this)
        while (stack.isNotEmpty()) {
            val q = stack.removeAt(stack.size - 1)
            for (obj in q.members) {
                if (obj.boundingBox.intersectsRect(inArea)) block(obj)
            }
            for (child in q.children) {
                if (child != null && inArea.intersectsRect(child.rect)) stack.add(child)
            }
        }
    }

    fun enumerateObjects(block: (OsmBaseObject, OSMRect) -> Unit) {
        for (obj in members) block(obj, rect)
        for (child in children) child?.enumerateObjects(block)
    }

    // MARK: discard

    private fun discardQuadsOlderThan(referenceDate: Double): Boolean {
        if (busy) return false
        if (downloadDate != 0.0 && downloadDate < referenceDate) {
            var ancestor = parent
            while (ancestor != null && ancestor.isDownloaded) {
                ancestor.isDownloaded = false
                ancestor = ancestor.parent
            }
            delete()
            return true
        } else {
            var childRemoved = false
            for (child in children.toList()) {
                if (child != null && child.discardQuadsOlderThan(referenceDate)) childRemoved = true
            }
            if (childRemoved && !isDownloaded && downloadDate == 0.0 && !hasChildren() && parent != null) {
                delete()
            }
            return childRemoved
        }
    }

    fun discardQuadsOlderThanDate(date: Date): Boolean = discardQuadsOlderThan(date.time / 1000.0)

    /** Discard the oldest "fraction" of quads, or quads older than oldestDate, whichever is more. */
    fun discardOldestQuads(fraction: Double, oldest: Date): Date? {
        var oldestSecs = oldest.time / 1000.0
        if (fraction > 0.0) {
            val list = ArrayList<QuadBox>()
            enumerateWithBlock { if (it.downloadDate > 0.0) list.add(it) }
            if (list.isEmpty()) return null
            list.sortBy { it.downloadDate }
            val index = (list.size * fraction).toInt()
            if (index < list.size) {
                val fractionDate = list[index].downloadDate
                if (fractionDate > oldestSecs) oldestSecs = fractionDate
            }
        }
        return if (discardQuadsOlderThan(oldestSecs)) Date((oldestSecs * 1000).toLong()) else null
    }

    fun pointIsCovered(point: OSMPoint): Boolean {
        if (downloadDate != 0.0) return true
        val c = childForPoint(point)
        val child = children[c.rawValue]
        return child != null && child.pointIsCovered(point)
    }

    /** if any node is covered then return true (don't delete object). Should only be called on root quad. */
    fun anyNodeIsCovered(nodeList: List<OsmNode>): Boolean {
        var quad = this
        nodeLoop@ for (node in nodeList) {
            val point = node.location()
            while (!quad.rect.containsPoint(point) && quad.parent != null) quad = quad.parent!!
            while (quad.downloadDate == 0.0) {
                val c = quad.childForPoint(point)
                val child = quad.children[c.rawValue] ?: continue@nodeLoop
                quad = child
            }
            return true
        }
        return false
    }

    fun deleteObjects(predicate: (OsmBaseObject) -> Boolean) {
        members.removeAll { predicate(it) }
        for (child in children) child?.deleteObjects(predicate)
    }

    private fun childForPoint(member: OSMPoint): QUAD_ENUM {
        val west = member.x < rect.origin.x + rect.size.width * 0.5
        val north = member.y < rect.origin.y + rect.size.height * 0.5
        val raw = ((if (north) 1 else 0) shl 1) or (if (west) 1 else 0)
        return QUAD_ENUM.fromRaw(raw)
    }

    // MARK: Archive support

    /** Serialize the region tree (not spatial members) */
    fun toArchive(): Map<String, Any?> = mapOf(
        "rect" to listOf(rect.origin.x, rect.origin.y, rect.size.width, rect.size.height),
        "whole" to isDownloaded,
        "split" to isSplit,
        "date" to downloadDate,
        "children" to children.map { it?.toArchive() },
    )

    companion object {
        private fun ChildRect(child: QUAD_ENUM, parent: OSMRect): OSMRect {
            val w = parent.size.width * 0.5
            val h = parent.size.height * 0.5
            return when (child) {
                QUAD_ENUM.NW -> OSMRect(parent.origin.x, parent.origin.y, w, h)
                QUAD_ENUM.SW -> OSMRect(parent.origin.x, parent.origin.y + h, w, h)
                QUAD_ENUM.SE -> OSMRect(parent.origin.x + w, parent.origin.y + h, w, h)
                QUAD_ENUM.NE -> OSMRect(parent.origin.x + w, parent.origin.y, w, h)
            }
        }

        @Suppress("UNCHECKED_CAST")
        fun fromArchive(m: Map<String, Any?>, parent: QuadBox? = null): QuadBox? {
            val r = (m["rect"] as? List<Any?>)?.map { (it as Number).toDouble() } ?: return null
            val q = QuadBox(OSMRect(r[0], r[1], r[2], r[3]), parent)
            q.isDownloaded = m["whole"] as? Boolean ?: false
            q.isSplit = m["split"] as? Boolean ?: false
            q.downloadDate = (m["date"] as? Number)?.toDouble() ?: 0.0
            val ch = m["children"] as? List<Any?>
            if (ch != null) {
                for (i in 0 until minOf(4, ch.size)) {
                    val cm = ch[i] as? Map<String, Any?> ?: continue
                    q.children[i] = fromArchive(cm, q)
                }
            }
            if (q.isDownloaded && q.downloadDate == 0.0) q.downloadDate = nowSeconds()
            return q
        }
    }
}
