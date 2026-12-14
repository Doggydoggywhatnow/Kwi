// Port of Shared/GpxTracks/GpxTracks.swift

package app.kwi.gpx

import android.location.Location
import app.kwi.util.ArchivePath
import app.kwi.util.NotificationService
import app.kwi.util.UserPrefs
import app.kwi.util.notify
import java.io.File
import java.util.Date

class GpxTracks {
    private var stabilizingCount = 0
    val onChangeTracks = NotificationService<Unit>()
    val onChangeCurrent = NotificationService<Unit>()

    /** Whether the app is in the foreground; affects how often the active track is saved */
    var isAppActive: () -> Boolean = { true }

    var uploadedTracks: Map<String, Boolean> = (UserPrefs.shared.gpxUploadedGpxTracks.value ?: emptyMap())
        .mapKeys { if (it.key.endsWith(".track")) it.key.dropLast(6) else it.key }
        .mapValues { it.value != 0.0 }
        private set(v) {
            field = v
            UserPrefs.shared.gpxUploadedGpxTracks.value = v.mapValues { if (it.value) 1.0 else 0.0 }
            onChangeTracks.notify()
        }

    private var nonGpxTracks = ArrayList<GpxTrack>()

    private var _saved: List<GpxTrack>? = null
    var savedTracks: List<GpxTrack>
        get() = _saved ?: consolidateTrackFiles(loadSavedTracks()).also { _saved = it }
        private set(v) {
            _saved = v
            onChangeTracks.notify()
        }

    var activeTrack: GpxTrack? = null
        private set(v) {
            field = v
            onChangeCurrent.notify()
        }

    var selectedTrack: GpxTrack? = null
        set(v) {
            field = v
            onChangeCurrent.notify()
        }

    val activeTrackTotalPointCount: Int get() = nonGpxTracks.sumOf { it.pointCount } + (activeTrack?.pointCount ?: 0)
    val activeTrackStartDate: Date? get() = nonGpxTracks.lastOrNull()?.creationDate ?: activeTrack?.creationDate

    fun startNewTrack(continuingCurrentTrack: Boolean) {
        if (activeTrack != null) endActiveTrack(continuingCurrentTrack)
        activeTrack = GpxTrack()
        stabilizingCount = 0
        selectedTrack = activeTrack
    }

    fun endActiveTrack(continuingCurrentTrack: Boolean) {
        val track = activeTrack ?: return
        track.finish()
        if (track.pointCount > 1) savedTracks = listOf(track) + savedTracks
        save(track)
        nonGpxTracks.add(0, track)
        activeTrack = null
        selectedTrack = null
        if (!continuingCurrentTrack) savedTracks = consolidateTrackFiles(savedTracks)
    }

    private fun save(track: GpxTrack) {
        if (track.pointCount >= 2 || track.wayPoints.isNotEmpty()) {
            try {
                val dir = saveDirectory()
                dir.mkdirs()
                File(dir, track.fileTrackName()).writeBytes(track.gpxXmlData())
            } catch (e: Exception) {
                println("$e")
            }
        }
    }

    fun saveActiveTrack() {
        activeTrack?.let { save(it) }
    }

    private fun deleteFile(track: GpxTrack) {
        val dir = saveDirectory()
        File(dir, track.fileBaseName() + ".track").delete()
        File(dir, track.fileBaseName() + ".gpx").delete()
        val key = track.name ?: track.fileBaseName()
        if (uploadedTracks.containsKey(key)) uploadedTracks = uploadedTracks - key
    }

    fun delete(track: GpxTrack) {
        deleteFile(track)
        savedTracks = savedTracks.filter { it !== track }
    }

    fun markTrackUploaded(track: GpxTrack) {
        uploadedTracks = uploadedTracks + ((track.name ?: track.fileBaseName()) to true)
    }

    fun isUploaded(track: GpxTrack) = uploadedTracks[track.name ?: track.fileBaseName()] == true

    fun trimTracksOlderThan(date: Date) {
        while (true) {
            val track = savedTracks.lastOrNull() ?: break
            if (date.time - track.creationDate.time > 0) delete(track) else break
        }
        onChangeTracks.notify()
    }

    fun totalPointCount(): Int = (activeTrack?.pointCount ?: 0) + savedTracks.sumOf { it.pointCount }

    fun addPoint(location: Location) {
        val track = activeTrack ?: return
        stabilizingCount += 1
        if (stabilizingCount >= 5) {
            // ok
        } else if (stabilizingCount == 1) {
            return
        } else if (location.accuracy > 10.0) {
            return
        }
        track.addPoint(location)
        val saveInterval = if (isAppActive()) 30 else 180
        if (track.pointCount % saveInterval == 0) saveActiveTrack()
        if (track.pointCount >= 3600) {
            endActiveTrack(true)
            startNewTrack(true)
            stabilizingCount = 100
            addPoint(location)
        }
        onChangeCurrent.notify()
    }

    fun allTracks(): List<GpxTrack> = listOfNotNull(activeTrack) + savedTracks

    fun saveDirectory(): File = ArchivePath.GpxPoints.file()

    var expirationDays: Int
        get() = UserPrefs.shared.gpxTracksExpireAfterDays.value ?: DEFAULT_EXPIRATION_DAYS
        set(v) {
            UserPrefs.shared.gpxTracksExpireAfterDays.value = v
        }

    var recordTracksInBackground: Boolean
        get() = UserPrefs.shared.gpxRecordsTracksInBackground.value ?: false
        set(v) {
            UserPrefs.shared.gpxRecordsTracksInBackground.value = v
            onChangeBackgroundSetting.notify(v)
        }

    /** Port of the CollectGpxTracksInBackgroundChanged notification */
    val onChangeBackgroundSetting = app.kwi.util.NotificationService<Boolean>()

    private fun loadSavedTracks(): List<GpxTrack> {
        val deleteBefore = if (expirationDays == 0) Long.MIN_VALUE else System.currentTimeMillis() - expirationDays * 24L * 3600 * 1000
        val files = saveDirectory().listFiles()?.filter { it.name.endsWith(".gpx") || it.name.endsWith(".track") } ?: emptyList()
        nonGpxTracks = ArrayList()
        val tracks = ArrayList<GpxTrack>()
        for (f in files) {
            val track = try {
                GpxTrack.fromXmlData(f.readBytes())
            } catch (_: Exception) {
                continue
            }
            if (track.creationDate.time < deleteBefore) {
                f.delete()
                continue
            }
            if (f.name.endsWith(".track")) nonGpxTracks.add(track)
            tracks.add(track)
        }
        tracks.sortByDescending { it.creationDate }
        nonGpxTracks.sortByDescending { it.creationDate }
        return tracks
    }

    /** Merge consecutive .track files (from recording sessions split by app restarts) into .gpx files */
    private fun consolidateTrackFiles(tracks: List<GpxTrack>): List<GpxTrack> {
        if (nonGpxTracks.isEmpty()) return tracks
        val maxGapMillis = 5_000L
        val dir = saveDirectory()
        var current = nonGpxTracks.last()
        val merged = ArrayList<GpxTrack>()
        for (newer in nonGpxTracks.asReversed().drop(1)) {
            val currentLast = current.segments.lastOrNull()?.lastOrNull()?.timestamp
            val newerFirst = newer.segments.firstOrNull()?.firstOrNull()?.timestamp
            if (currentLast != null && newerFirst != null && newerFirst.time - currentLast.time < maxGapMillis) {
                current.appendSegments(newer)
            } else {
                merged.add(current)
                current = newer
            }
        }
        merged.add(current)
        for (t in merged) {
            try {
                File(dir, t.fileGpxName()).writeBytes(t.gpxXmlData())
            } catch (_: Exception) {
            }
        }
        for (t in nonGpxTracks) File(dir, t.fileTrackName()).delete()
        val nonGpxSet = nonGpxTracks.toHashSet()
        nonGpxTracks = ArrayList()
        return (tracks.filter { !nonGpxSet.contains(it) } + merged).sortedByDescending { it.creationDate }
    }

    fun getDiskCacheSize(): Pair<Long, Int> {
        val files = saveDirectory().listFiles() ?: emptyArray()
        var size = 0L
        for (f in files) if (f.name.endsWith(".track") || f.name.endsWith(".gpx")) size += (f.length() + 511) and (-512L)
        return Pair(size, files.size + if (activeTrack != null) 1 else 0)
    }

    fun purgeTileCache() {
        val active = activeTrack != null
        val stable = stabilizingCount
        endActiveTrack(false)
        val dir = saveDirectory()
        dir.deleteRecursively()
        dir.mkdirs()
        _saved = emptyList()
        if (active) {
            startNewTrack(false)
            stabilizingCount = stable
        }
        onChangeTracks.notify()
        onChangeCurrent.notify()
    }

    fun addGPX(track: GpxTrack): GpxTrack {
        savedTracks.firstOrNull { track.isEqual(it) }?.let { return it }
        savedTracks = (savedTracks + track).sortedByDescending { it.creationDate }
        save(track)
        selectedTrack = track
        return track
    }

    fun loadGpxTrack(data: ByteArray, name: String): GpxTrack {
        val t = GpxTrack.fromXmlData(data)
        if (name != "") t.name = name
        return addGPX(t)
    }

    companion object {
        const val DEFAULT_EXPIRATION_DAYS = 7
    }
}
