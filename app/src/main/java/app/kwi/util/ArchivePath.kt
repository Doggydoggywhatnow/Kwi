// Port of Shared/Utility/ArchivePath.swift

package app.kwi.util

import java.io.File

sealed class ArchivePath {
    // folders
    object AppDataFolder : ArchivePath()
    object GeoJSONs : ArchivePath()
    object GpxPoints : ArchivePath()
    data class WebCache(val name: String) : ArchivePath()

    // files
    object AerialProviders : ArchivePath()
    object MapMarkerIgnoreList : ArchivePath()
    object OsmDataArchive : ArchivePath()
    data class Sqlite(val name: String) : ArchivePath()
    object TagInfo : ArchivePath()

    fun path(): String = file().path

    fun file(): File = when (this) {
        AppDataFolder -> folder(File(documentsDir, "appData"))
        GeoJSONs -> folder(File(documentsDir, "geoJSON"))
        GpxPoints -> folder(File(documentsDir, "gpxPoints"))
        is WebCache -> folder(File(cachesDir, name))
        AerialProviders -> File(AppDataFolder.file(), "Aerial Providers.json")
        MapMarkerIgnoreList -> File(AppDataFolder.file(), "mapMarkerIgnoreList.json")
        OsmDataArchive -> File(AppDataFolder.file(), "user_edits.kwi.json")
        is Sqlite -> File(AppDataFolder.file(), name)
        TagInfo -> File(AppDataFolder.file(), "tagInfo_cache.json")
    }

    private fun folder(f: File): File {
        f.mkdirs()
        return f
    }

    companion object {
        /** Set by KwiApplication: Context.filesDir */
        var documentsDir: File = File(System.getProperty("java.io.tmpdir"), "kwi-docs")

        /** Set by KwiApplication: Context.cacheDir */
        var cachesDir: File = File(System.getProperty("java.io.tmpdir"), "kwi-cache")
    }
}
