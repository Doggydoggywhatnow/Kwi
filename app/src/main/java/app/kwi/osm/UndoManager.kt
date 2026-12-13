// Port of Shared/OSMModels/UndoManager.swift

package app.kwi.osm

import app.kwi.util.MainThread
import app.kwi.util.NotificationService
import app.kwi.util.notify

class MyUndoManager {
    internal val undoStack = ArrayList<UndoAction>()
    internal val redoStack = ArrayList<UndoAction>()
    private val groupingStack = ArrayList<Int>()
    var commentList = ArrayList<UndoContext>()

    var isUndoing = false
        private set
    var isRedoing = false
        private set

    /** Set by OsmMapData immediately after creating or decoding the undo manager. */
    var mapData: OsmMapData? = null

    /**
     * Incremented each time the main thread goes idle, so that all edits performed in response
     * to a single user event share an undo group. (iOS uses a CFRunLoopObserver for this.)
     */
    var runLoopCounter = 0

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    val countUndoGroups: Int
        get() {
            var count = 0
            var group = -1
            for (action in undoStack) {
                if (action.group != group) {
                    count += 1
                    group = action.group
                }
            }
            return count
        }

    init {
        instances.add(java.lang.ref.WeakReference(this))
    }

    override fun toString(): String {
        val sb = StringBuilder("undo stack:\n")
        sb.append("   run loop = $runLoopCounter\n")
        sb.append("   group = ${groupingStack.lastOrNull() ?: -1}\n")
        for (action in undoStack) sb.append("   $action\n")
        return sb.toString()
    }

    fun count() = undoStack.size + redoStack.size

    private var changePending = false

    /** Coalesced "UndoManagerDidChange" notification, posted when idle */
    val onChange = NotificationService<MyUndoManager>()

    fun postChangeNotification() {
        if (changePending) return
        changePending = true
        MainThread.async {
            changePending = false
            onChange.notify(this)
            globalChange.notify()
        }
    }

    fun removeMostRecentRedo() {
        check(redoStack.isNotEmpty())
        val group = redoStack.last().group
        while (redoStack.isNotEmpty() && redoStack.last().group == group) redoStack.removeAt(redoStack.size - 1)
        postChangeNotification()
    }

    fun removeAllActions() {
        check(!isUndoing && !isRedoing)
        undoStack.clear()
        redoStack.clear()
        postChangeNotification()
    }

    /** Applies the inverse of all undo actions in groupIds, permanently discarding those edits. */
    fun discardGroups(groupIds: Set<Int>) {
        val mapData = mapData ?: return
        check(!isUndoing && !isRedoing)
        val affectedObjects = LinkedHashSet<OsmBaseObject>()
        for (i in undoStack.indices.reversed()) {
            val action = undoStack[i]
            if (!groupIds.contains(action.group)) continue
            action.type.apply(mapData)
            action.type.modifiesObject?.let { affectedObjects.add(it) }
        }
        undoStack.removeAll { groupIds.contains(it.group) }
        redoStack.clear()
        val liveModified = undoStack.mapNotNull { it.type.modifiesObject }.toSet()
        for (obj in affectedObjects) obj.setModified(liveModified.contains(obj))
        postChangeNotification()
    }

    /** Removes all undo actions belonging to the given groups and clears the redo stack. */
    fun removeGroups(groupIds: Set<Int>) {
        check(!isUndoing && !isRedoing)
        undoStack.removeAll { groupIds.contains(it.group) }
        redoStack.clear()
        postChangeNotification()
    }

    // MARK: - Forward-edit entry point

    /** Executes type immediately and pushes the inverse onto the appropriate stack. */
    fun apply(type: OsmEditOperation) {
        val mapData = mapData ?: return
        if (type is OsmEditOperation.Comment) commentList.add(type.context)

        // Preserve what the server sent us before the first edit changes it
        type.modifiesObject?.captureServerCopy()

        val inverseType = type.apply(mapData)
        val group = groupingStack.lastOrNull() ?: runLoopCounter
        val inverse = UndoAction(inverseType, group)

        if (isUndoing) {
            redoStack.add(inverse)
        } else if (isRedoing) {
            undoStack.add(inverse)
        } else {
            undoStack.add(inverse)
            redoStack.clear()
        }
        type.modifiesObject?.setModified(true)
        postChangeNotification()
    }

    fun doComment(comment: UndoContext) = apply(OsmEditOperation.Comment(comment))
    fun registerUndoComment(comment: UndoContext) = apply(OsmEditOperation.Comment(comment))

    private fun doActionGroup(stack: ArrayList<UndoAction>) {
        if (stack.isEmpty()) return
        val currentGroup = stack.last().group
        val affectedObjects = LinkedHashSet<OsmBaseObject>()
        while (stack.isNotEmpty() && stack.last().group == currentGroup) {
            val action = stack.removeAt(stack.size - 1)
            if (action.type is OsmEditOperation.Comment) commentList.add(action.type.context)
            val mapData = mapData ?: continue
            val inverseType = action.type.apply(mapData)
            val inverse = UndoAction(inverseType, action.group)
            if (isUndoing) redoStack.add(inverse) else undoStack.add(inverse)
            action.type.modifiesObject?.let { affectedObjects.add(it) }
        }
        if (isUndoing) {
            val liveModified = stack.mapNotNull { it.type.modifiesObject }.toSet()
            for (obj in affectedObjects) obj.setModified(liveModified.contains(obj))
        } else {
            for (obj in affectedObjects) obj.setModified(true)
        }
    }

    /** returns the oldest comment registered within the undo group */
    fun undo(): UndoContext? {
        commentList = ArrayList()
        check(!isUndoing && !isRedoing)
        isUndoing = true
        doActionGroup(undoStack)
        isUndoing = false
        postChangeNotification()
        return commentList.lastOrNull()
    }

    fun redo(): UndoContext? {
        commentList = ArrayList()
        check(!isUndoing && !isRedoing)
        isRedoing = true
        doActionGroup(redoStack)
        isRedoing = false
        postChangeNotification()
        return commentList.lastOrNull()
    }

    fun beginUndoGrouping() {
        val group = groupingStack.lastOrNull() ?: runLoopCounter
        groupingStack.add(group)
    }

    fun endUndoGrouping() {
        groupingStack.removeAt(groupingStack.size - 1)
    }

    fun objectRefs(): Set<OsmBaseObject> {
        val refs = HashSet<OsmBaseObject>()
        for (stack in listOf(undoStack, redoStack)) for (action in stack) refs.addAll(action.osmObjects)
        return refs
    }

    /**
     * Returns ConnectedObjects derived from the undo stack: groups that share any OSM object are merged
     * (transitively) into supergroups, sorted by each supergroup's minimum constituent group id.
     */
    fun connectedObjects(): List<ConnectedObjects> {
        fun needsUpload(obj: OsmBaseObject) = if (obj.deleted) obj.ident > 0 else obj.isModified

        // Step 1: collect objects touched by each group
        val groupObjects = LinkedHashMap<Int, MutableSet<OsmBaseObject>>()
        for (action in undoStack) groupObjects.getOrPut(action.group) { HashSet() }.addAll(action.osmObjects)

        // Step 1b: modified objects that don't appear in the undo stack
        mapData?.let { mapData ->
            val known = HashSet<OsmBaseObject>()
            for (s in groupObjects.values) known.addAll(s)
            val orphans = (mapData.nodes.values.filter(::needsUpload) +
                mapData.ways.values.filter(::needsUpload) +
                mapData.relations.values.filter(::needsUpload))
                .filter { !known.contains(it) }.toMutableSet<OsmBaseObject>()
            if (orphans.isNotEmpty()) groupObjects[-1] = orphans
        }
        if (groupObjects.isEmpty()) return emptyList()

        // Step 2: reverse map
        val groupsForObject = HashMap<OsmBaseObject, MutableList<Int>>()
        for ((groupId, objects) in groupObjects) {
            for (obj in objects) groupsForObject.getOrPut(obj) { ArrayList() }.add(groupId)
        }

        // Step 3: union-find
        val parent = HashMap<Int, Int>()
        for (k in groupObjects.keys) parent[k] = k
        fun find(id0: Int): Int {
            var id = id0
            while (parent[id] != id) id = parent[id]!!
            return id
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) parent[ra] = rb
        }
        for (groups in groupsForObject.values) {
            if (groups.size > 1) for (i in 1 until groups.size) union(groups[0], groups[i])
        }

        // Step 4: components
        class Component(val groupIds: MutableSet<Int> = HashSet(), val objects: MutableSet<OsmBaseObject> = HashSet())
        val components = HashMap<Int, Component>()
        for ((groupId, objects) in groupObjects) {
            val c = components.getOrPut(find(groupId)) { Component() }
            c.groupIds.add(groupId)
            c.objects.addAll(objects)
        }

        // Step 5: separate uploadable from no-ops
        val uploadable = ArrayList<Component>()
        val noOpGroupIds = HashSet<Int>()
        for (c in components.values) {
            if (c.objects.any(::needsUpload)) uploadable.add(c) else noOpGroupIds.addAll(c.groupIds)
        }
        if (noOpGroupIds.isNotEmpty() && uploadable.isNotEmpty()) {
            val mostRecent = uploadable.maxByOrNull { it.groupIds.maxOrNull() ?: 0 }!!
            mostRecent.groupIds.addAll(noOpGroupIds)
        }

        // Step 6
        return uploadable.map { ConnectedObjects(it.objects, it.groupIds) }.sortedBy { it.minGroupId }
    }

    companion object {
        /** Posted when any undo manager changes (NSNotification UndoManagerDidChangeNotification) */
        val globalChange = NotificationService<Unit>()

        private val instances = ArrayList<java.lang.ref.WeakReference<MyUndoManager>>()

        /** Called by the platform each time the main thread finishes processing an event */
        fun mainThreadDidGoIdle() {
            synchronized(instances) {
                instances.removeAll { it.get() == null }
                for (ref in instances) ref.get()?.let { it.runLoopCounter += 1 }
            }
        }
    }
}

data class ConnectedObjects(
    /** All OSM objects referenced by any action in any of the constituent groups. */
    val objects: Set<OsmBaseObject>,
    /** The original group identifiers that were merged into this supergroup. */
    val undoGroups: Set<Int>,
) {
    val minGroupId: Int get() = undoGroups.minOrNull()!!

    override fun toString(): String {
        val groups = undoGroups.sorted().joinToString(", ")
        val objs = objects.sortedBy { it.ident }.joinToString(", ") { obj ->
            when (obj) {
                is OsmNode -> "node(${obj.ident})"
                is OsmWay -> "way(${obj.ident})"
                is OsmRelation -> "relation(${obj.ident})"
                else -> "object(${obj.ident})"
            }
        }
        return "groups [$groups] → [$objs]"
    }
}
