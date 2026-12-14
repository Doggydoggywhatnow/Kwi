// Port of Shared/AppState.swift

package app.kwi.ui

import app.kwi.tiles.TileServerList

class AppState private constructor() {
    val tileServerList = TileServerList()
    val gpxTracks = app.kwi.gpx.GpxTracks()

    /** Hooks for state owned by other modules (GPX tracks) */
    val saveHooks = ArrayList<() -> Unit>()

    fun save() {
        tileServerList.save()
        gpxTracks.saveActiveTrack()
        for (h in saveHooks) h()
    }

    companion object {
        val shared: AppState by lazy { AppState() }
    }
}
