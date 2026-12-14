// Port of Shared/Utility/UserFileList.swift

package app.kwi.overlays

import app.kwi.util.ArchivePath
import app.kwi.util.GeoJSONFeatureCollection
import app.kwi.util.Pref
import app.kwi.util.UserPrefs
import java.io.File

class UserFileList(private val prefsKey: Pref<Map<String, Boolean>>, private val archiveKey: ArchivePath) {
    class Entry(val file: File, var visible: Boolean)

    private val list = ArrayList<Entry>()

    init {
        val prefDict = prefsKey.value ?: emptyMap()
        archiveKey.file().listFiles()?.sortedBy { it.name }?.forEach {
            list.add(Entry(it, prefDict[it.name] ?: true))
        }
    }

    val entries: List<Entry> get() = list
    val count get() = list.size
    operator fun get(i: Int) = list[i]
    fun visible(): List<File> = list.filter { it.visible }.map { it.file }

    private fun savePrefs() {
        prefsKey.value = list.associate { it.file.name to it.visible }
    }

    fun toggleVisible(index: Int) {
        if (index !in list.indices) return
        list[index].visible = !list[index].visible
        savePrefs()
    }

    fun remove(index: Int) {
        if (index !in list.indices) return
        list.removeAt(index).file.delete()
        savePrefs()
    }

    fun add(name: String, data: ByteArray) {
        val dir = archiveKey.file()
        dir.mkdirs()
        val file = File(dir, name)
        file.writeBytes(data)
        list.removeAll { it.file.name == name }
        list.add(Entry(file, true))
        savePrefs()
    }

    fun move(from: Int, to: Int) {
        val item = list.removeAt(from)
        list.add(to, item)
        savePrefs()
    }

    companion object {
        val geoJsonList: UserFileList by lazy { UserFileList(UserPrefs.shared.geoJsonFileList, ArchivePath.GeoJSONs) }
    }
}

/** Loads visible GeoJSON files and provides their geometries; port of DataOverlayLayer.swift */
object DataOverlays {
    private val loaded = HashMap<File, GeoJSONFeatureCollection>()

    fun visibleCollections(): List<GeoJSONFeatureCollection> {
        val current = UserFileList.geoJsonList.visible().toSet()
        loaded.keys.retainAll(current)
        for (f in current) {
            if (!loaded.containsKey(f)) {
                try {
                    loaded[f] = GeoJSONFeatureCollection.parse(f.readBytes())
                } catch (e: Exception) {
                    println("$e")
                }
            }
        }
        return loaded.values.toList()
    }

    fun prettyProperties(p: Map<String, Any?>?): String = try {
        org.json.JSONObject(p ?: emptyMap<String, Any?>()).toString(2)
    } catch (_: Exception) {
        p.toString()
    }
}
