// Port of Shared/Database/Database.swift and Sqlite3.swift
//
// A SQLite database storing OSM data exactly as the server sent it.

package app.kwi.db

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import app.kwi.osm.OSM_TYPE
import app.kwi.osm.OsmIdentifier
import app.kwi.osm.OsmServerMember
import app.kwi.osm.OsmServerNode
import app.kwi.osm.OsmServerObject
import app.kwi.osm.OsmServerRelation
import app.kwi.osm.OsmServerWay
import app.kwi.osm.latLon
import app.kwi.osm.members
import app.kwi.osm.nodeRefs
import app.kwi.util.ArchivePath
import app.kwi.util.LatLon
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class DatabaseError(message: String) : Exception(message) {
    companion object {
        val wayReferencedByNodeDoesNotExist = DatabaseError("DatabaseError.wayReferencedByNodeDoesNotExist")
        val relationReferencedByMemberDoesNotExist = DatabaseError("DatabaseError.relationReferencedByMemberDoesNotExist")
    }
}

class Database(name: String) : AutoCloseable {
    private val db: SQLiteDatabase
    val path: String = databasePath(name)

    init {
        File(path).parentFile?.mkdirs()
        db = SQLiteDatabase.openOrCreateDatabase(path, null)
        db.execSQL("PRAGMA foreign_keys=ON;")
    }

    override fun close() {
        db.close()
    }

    fun createTables() {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS nodes(
                IDENT INT8 unique PRIMARY KEY NOT NULL,
                USER varchar(255) NOT NULL,
                TIMESTAMP varchar(255) NOT NULL,
                VERSION INT NOT NULL,
                CHANGESET INT8 NOT NULL,
                UID INT NOT NULL,
                longitude real NOT NULL,
                latitude real NOT NULL);""",
        )
        db.execSQL(
            """create table if not exists node_tags(
                ident int8 not null,
                key varchar(255) not null,
                value varchar(255) not null,
                FOREIGN KEY(ident) REFERENCES nodes(ident) on delete cascade);""",
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS ways(
                IDENT INT8 unique PRIMARY KEY NOT NULL,
                USER varchar(255) NOT NULL,
                TIMESTAMP varchar(255) NOT NULL,
                VERSION INT NOT NULL,
                CHANGESET INT8 NOT NULL,
                UID INT NOT NULL,
                nodecount INT NOT NULL);""",
        )
        db.execSQL(
            """create table if not exists way_nodes(
                ident int8 not null,
                node_id int8 not null,
                node_index int4 not null,
                FOREIGN KEY(ident) REFERENCES ways(ident) on delete cascade);""",
        )
        db.execSQL(
            """create table if not exists way_tags(
                ident int8 not null,
                key varchar(255) not null,
                value varchar(255) not null,
                FOREIGN KEY(ident) REFERENCES ways(ident) on delete cascade);""",
        )
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS relations(
                IDENT INT8 unique PRIMARY KEY NOT NULL,
                USER varchar(255) NOT NULL,
                TIMESTAMP varchar(255) NOT NULL,
                VERSION INT NOT NULL,
                CHANGESET INT8 NOT NULL,
                UID INT NOT NULL,
                membercount INT NOT NULL);""",
        )
        db.execSQL(
            """create table if not exists relation_members(
                ident int8 not null,
                type varchar[255] not null,
                ref int8 not null,
                role varchar[255] not null,
                member_index int4 not null,
                FOREIGN KEY(ident) REFERENCES relations(ident) on delete cascade);""",
        )
        db.execSQL(
            """create table if not exists relation_tags(
                ident int8 not null,
                key varchar(255) not null,
                value varchar(255) not null,
                FOREIGN KEY(ident) REFERENCES relations(ident) on delete cascade);""",
        )
    }

    // MARK: save

    private fun saveNodes(nodes: List<OsmServerNode>) {
        if (nodes.isEmpty()) return
        val nodeStatement = db.compileStatement(
            "INSERT OR REPLACE INTO NODES (user,timestamp,version,changeset,uid,longitude,latitude,ident) VALUES (?,?,?,?,?,?,?,?);",
        )
        val tagStatement = db.compileStatement("INSERT INTO node_tags (ident,key,value) VALUES (?,?,?);")
        for (node in nodes) {
            nodeStatement.clearBindings()
            nodeStatement.bindString(1, node.user)
            nodeStatement.bindString(2, node.timestamp)
            nodeStatement.bindLong(3, node.version.toLong())
            nodeStatement.bindLong(4, node.changeset)
            nodeStatement.bindLong(5, node.uid.toLong())
            nodeStatement.bindDouble(6, node.latLon.lon)
            nodeStatement.bindDouble(7, node.latLon.lat)
            nodeStatement.bindLong(8, node.ident)
            nodeStatement.executeInsert()
            insertTags(tagStatement, node)
        }
        nodeStatement.close()
        tagStatement.close()
    }

    private fun insertTags(tagStatement: android.database.sqlite.SQLiteStatement, obj: OsmServerObject<*>) {
        for ((key, value) in obj.tags) {
            tagStatement.clearBindings()
            tagStatement.bindLong(1, obj.ident)
            tagStatement.bindString(2, key)
            tagStatement.bindString(3, value)
            tagStatement.executeInsert()
        }
    }

    private fun saveWays(ways: List<OsmServerWay>) {
        if (ways.isEmpty()) return
        val wayStatement = db.compileStatement(
            "INSERT OR REPLACE INTO ways (ident,user,timestamp,version,changeset,uid,nodecount) VALUES (?,?,?,?,?,?,?);",
        )
        val tagStatement = db.compileStatement("INSERT INTO way_tags (ident,key,value) VALUES (?,?,?);")
        val nodeStatement = db.compileStatement("INSERT INTO way_nodes (ident,node_id,node_index) VALUES (?,?,?);")
        for (way in ways) {
            wayStatement.clearBindings()
            wayStatement.bindLong(1, way.ident)
            wayStatement.bindString(2, way.user)
            wayStatement.bindString(3, way.timestamp)
            wayStatement.bindLong(4, way.version.toLong())
            wayStatement.bindLong(5, way.changeset)
            wayStatement.bindLong(6, way.uid.toLong())
            wayStatement.bindLong(7, way.nodeRefs.size.toLong())
            wayStatement.executeInsert()
            insertTags(tagStatement, way)
            for ((index, nodeRef) in way.nodeRefs.withIndex()) {
                nodeStatement.clearBindings()
                nodeStatement.bindLong(1, way.ident)
                nodeStatement.bindLong(2, nodeRef)
                nodeStatement.bindLong(3, index.toLong())
                nodeStatement.executeInsert()
            }
        }
        wayStatement.close()
        tagStatement.close()
        nodeStatement.close()
    }

    private fun saveRelations(relations: List<OsmServerRelation>) {
        if (relations.isEmpty()) return
        val baseStatement = db.compileStatement(
            "INSERT OR REPLACE INTO relations (ident,user,timestamp,version,changeset,uid,membercount) VALUES (?,?,?,?,?,?,?);",
        )
        val tagStatement = db.compileStatement("INSERT INTO relation_tags (ident,key,value) VALUES (?,?,?);")
        val memberStatement = db.compileStatement(
            "INSERT INTO relation_members (ident,type,ref,role,member_index) VALUES (?,?,?,?,?);",
        )
        for (relation in relations) {
            baseStatement.clearBindings()
            baseStatement.bindLong(1, relation.ident)
            baseStatement.bindString(2, relation.user)
            baseStatement.bindString(3, relation.timestamp)
            baseStatement.bindLong(4, relation.version.toLong())
            baseStatement.bindLong(5, relation.changeset)
            baseStatement.bindLong(6, relation.uid.toLong())
            baseStatement.bindLong(7, relation.members.size.toLong())
            baseStatement.executeInsert()
            insertTags(tagStatement, relation)
            for ((index, member) in relation.members.withIndex()) {
                memberStatement.clearBindings()
                memberStatement.bindLong(1, relation.ident)
                memberStatement.bindString(2, member.type.string)
                memberStatement.bindLong(3, member.ref)
                memberStatement.bindString(4, member.role ?: "")
                memberStatement.bindLong(5, index.toLong())
                memberStatement.executeInsert()
            }
        }
        baseStatement.close()
        tagStatement.close()
        memberStatement.close()
    }

    // MARK: delete

    private fun deleteFrom(table: String, idents: List<OsmIdentifier>) {
        if (idents.isEmpty()) return
        val st = db.compileStatement("DELETE from $table where ident=?;")
        for (ident in idents) {
            st.clearBindings()
            st.bindLong(1, ident)
            st.executeUpdateDelete()
        }
        st.close()
    }

    /** Saving is idempotent: parent rows use INSERT OR REPLACE, and the replace cascades to child tables. */
    fun save(
        saveNodes: List<OsmServerNode>,
        saveWays: List<OsmServerWay>,
        saveRelations: List<OsmServerRelation>,
        deleteNodes: List<OsmIdentifier>,
        deleteWays: List<OsmIdentifier>,
        deleteRelations: List<OsmIdentifier>,
        isUpdate: Boolean,
    ) {
        db.beginTransaction()
        try {
            if (isUpdate) {
                deleteFrom("NODES", saveNodes.map { it.ident })
                deleteFrom("WAYS", saveWays.map { it.ident })
                deleteFrom("RELATIONS", saveRelations.map { it.ident })
            }
            saveNodes(saveNodes)
            saveWays(saveWays)
            saveRelations(saveRelations)
            deleteFrom("NODES", deleteNodes)
            deleteFrom("WAYS", deleteWays)
            deleteFrom("RELATIONS", deleteRelations)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // MARK: query

    private fun queryTagTable(tableName: String): Map<OsmIdentifier, MutableMap<String, String>> {
        val dict = HashMap<OsmIdentifier, MutableMap<String, String>>()
        db.rawQuery("SELECT key,value,ident FROM $tableName", null).use { c ->
            while (c.moveToNext()) {
                val key = c.getString(0)
                val value = c.getString(1)
                val ident = c.getLong(2)
                dict.getOrPut(ident) { HashMap() }[key] = value
            }
        }
        return dict
    }

    fun queryNodes(): List<OsmServerNode> {
        val tagsDict = queryTagTable("node_tags")
        val nodes = ArrayList<OsmServerNode>()
        db.rawQuery("SELECT ident,user,timestamp,version,changeset,uid,longitude,latitude FROM nodes;", null).use { c ->
            while (c.moveToNext()) {
                val ident = c.getLong(0)
                nodes.add(
                    OsmServerObject(
                        ident = ident,
                        version = c.getInt(3),
                        changeset = c.getLong(4),
                        user = c.getString(1),
                        uid = c.getInt(5),
                        timestamp = c.getString(2),
                        tags = tagsDict[ident] ?: emptyMap(),
                        body = LatLon(lon = c.getDouble(6), lat = c.getDouble(7)),
                    ),
                )
            }
        }
        return nodes
    }

    fun queryWays(): List<OsmServerWay> {
        val tagsDict = queryTagTable("way_tags")
        class Meta(val user: String, val timestamp: String, val version: Int, val changeset: Long, val uid: Int, val refs: LongArray)
        val meta = HashMap<OsmIdentifier, Meta>()
        db.rawQuery("SELECT ident,user,timestamp,version,changeset,uid,nodecount FROM ways", null).use { c ->
            while (c.moveToNext()) {
                meta[c.getLong(0)] = Meta(c.getString(1), c.getString(2), c.getInt(3), c.getLong(4), c.getInt(5), LongArray(c.getInt(6)) { -1 })
            }
        }
        db.rawQuery("SELECT ident,node_id,node_index FROM way_nodes", null).use { c ->
            while (c.moveToNext()) {
                val m = meta[c.getLong(0)] ?: throw DatabaseError.wayReferencedByNodeDoesNotExist
                m.refs[c.getInt(2)] = c.getLong(1)
            }
        }
        return meta.map { (ident, m) ->
            OsmServerObject(ident, m.version, m.changeset, m.user, m.uid, m.timestamp, tagsDict[ident] ?: emptyMap(), m.refs.toList())
        }
    }

    fun queryRelations(): List<OsmServerRelation> {
        val tagsDict = queryTagTable("relation_tags")
        class Meta(val user: String, val timestamp: String, val version: Int, val changeset: Long, val uid: Int, val members: Array<OsmServerMember?>)
        val meta = HashMap<OsmIdentifier, Meta>()
        db.rawQuery("SELECT ident,user,timestamp,version,changeset,uid,membercount FROM relations", null).use { c ->
            while (c.moveToNext()) {
                meta[c.getLong(0)] = Meta(c.getString(1), c.getString(2), c.getInt(3), c.getLong(4), c.getInt(5), arrayOfNulls(c.getInt(6)))
            }
        }
        db.rawQuery("SELECT ident,type,ref,role,member_index FROM relation_members", null).use { c ->
            while (c.moveToNext()) {
                val m = meta[c.getLong(0)] ?: throw DatabaseError.relationReferencedByMemberDoesNotExist
                m.members[c.getInt(4)] = OsmServerMember(OSM_TYPE.fromString(c.getString(1)), c.getLong(2), c.getString(3))
            }
        }
        return meta.map { (ident, m) ->
            OsmServerObject(ident, m.version, m.changeset, m.user, m.uid, m.timestamp, tagsDict[ident] ?: emptyMap(), m.members.map { it!! })
        }
    }

    companion object {
        private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "kwi-database").apply { isDaemon = true } }

        /** Equivalent of Database.dispatchQueue.async */
        fun async(block: () -> Unit) {
            executor.execute {
                try {
                    block()
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
        }

        /** Equivalent of Database.dispatchQueue.sync */
        fun <T> sync(block: () -> T): T = executor.submit(Callable { block() }).get()

        fun databasePath(name: String): String {
            val basename = "data.sqlite3"
            val n = if (name.isEmpty()) basename else "$name.$basename"
            return ArchivePath.Sqlite(n).path()
        }

        fun delete(name: String) {
            val path = databasePath(name)
            File(path).delete()
            File("$path-journal").delete()
        }

        /** Database access may be disabled in JVM unit tests */
        var enabled = true
    }
}
