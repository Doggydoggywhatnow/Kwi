package app.kwi.screenshots

import android.os.Looper
import androidx.test.core.app.ActivityScenario
import app.kwi.MainActivity
import app.kwi.presets.PresetsDatabase
import app.kwi.ui.Modals
import app.kwi.ui.poi.POIEditor
import app.kwi.ui.poi.POIEditorState
import app.kwi.ui.poi.POITab
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/**
 * Boots the app under Robolectric and saves screenshots to app/build/screenshots.
 * Only runs when gradle is given -Pkwi.screenshots, since it downloads a large Android runtime.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class ScreenshotTest {
    private val dir: String? = System.getProperty("kwi.screenshots")

    @Before
    fun setUp() = assumeTrue(dir != null)

    private fun idle(times: Int = 5) {
        repeat(times) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))
        }
    }

    private fun shot(name: String) = captureScreenRoboImage("$dir/$name.png")

    @Test
    fun mainScreenAndTagEditor() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            idle(10)
            shot("01_main")

            lateinit var state: POIEditorState
            scenario.onActivity { activity ->
                state = POIEditorState(activity.mainView)
                Modals.present { dismiss -> POIEditor(state, dismiss) }
            }
            idle()
            shot("02_feature_picker")

            scenario.onActivity {
                val cafe = PresetsDatabase.shared.presetFeatureForFeatureID("amenity/cafe")!!
                state.setFeature(cafe)
                state.setFeatureKey("name", "Corner Coffee")
                state.setFeatureKey("opening_hours", "Mo-Fr 07:00-17:00")
                state.setFeatureKey("outdoor_seating", "yes")
                state.setFeatureKey("cuisine", "coffee_shop")
                Modals.dismissAll()
                Modals.present { dismiss -> POIEditor(state, dismiss) }
                state.selectTab(POITab.commonTags)
            }
            idle()
            shot("03_common_tags")

            scenario.onActivity { state.selectTab(POITab.allTags) }
            idle()
            shot("04_all_tags")

            // screens reached from the main toolbar
            scenario.onActivity { activity ->
                Modals.dismissAll()
                val mapData = activity.mainView.mapView.mapData
                val node = mapData.createNode(app.kwi.util.LatLon(lon = -122.3321, lat = 47.6062))
                mapData.setTags(mapOf("amenity" to "cafe", "name" to "Corner Coffee"), node)
                app.kwi.ui.settings.presentSettings(activity.mainView)
            }
            idle()
            shot("05_settings")

            scenario.onActivity { activity ->
                Modals.dismissAll()
                app.kwi.ui.display.presentDisplaySettings(activity.mainView)
            }
            idle()
            shot("06_display")

            scenario.onActivity { activity ->
                Modals.dismissAll()
                app.kwi.ui.upload.presentUpload(activity.mainView)
            }
            idle()
            shot("07_upload")

            scenario.onActivity { activity ->
                Modals.dismissAll()
                app.kwi.ui.search.presentSearch(activity.mainView)
            }
            idle()
            shot("08_search")

            scenario.onActivity { activity ->
                Modals.dismissAll()
                val mv = activity.mainView
                Modals.presentNav { nav, _ -> app.kwi.ui.quests.QuestChooserPage(nav, mv) }
            }
            idle()
            shot("09_quests")

            scenario.onActivity { activity ->
                Modals.dismissAll()
                val mv = activity.mainView
                val mapData = mv.mapView.mapData
                val node = mapData.createNode(app.kwi.util.LatLon(lon = -122.3322, lat = 47.6063))
                mapData.setTags(mapOf("amenity" to "parking"), node)
                val quest = app.kwi.quests.QuestList.shared.list.first { it.ident == "__ParkingLotTYpe" }
                val marker = app.kwi.markers.QuestMarker.create(node, quest, mv.mapMarkersView.database)!!
                mv.mapView.selectObject(node)
                app.kwi.ui.quests.presentQuestSolver(mv, marker, node)
            }
            idle()
            shot("10_quest_solver")

            scenario.onActivity { activity ->
                Modals.dismissAll()
                val mv = activity.mainView
                Modals.presentNav { nav, _ -> app.kwi.ui.gpx.GpxPage(nav, mv) }
            }
            idle()
            shot("11_gpx")

            scenario.onActivity { activity ->
                Modals.dismissAll()
                val mv = activity.mainView
                Modals.presentNav { nav, _ -> app.kwi.ui.overlays.DataOverlaysPage(nav, mv) }
            }
            idle()
            shot("12_data_overlays")

            scenario.onActivity { activity ->
                Modals.dismissAll()
                val mv = activity.mainView
                app.kwi.ui.notes.presentNote(mv, app.kwi.markers.OsmNoteMarker(app.kwi.util.LatLon(lon = -122.3, lat = 47.6)))
            }
            idle()
            shot("13_new_note")

            // rotate-object overlay and the magnifying glass shown while dragging the pushpin
            scenario.onActivity { activity ->
                Modals.dismissAll()
                val mv = activity.mainView
                val mapData = mv.mapView.mapData
                val n1 = mapData.createNode(app.kwi.util.LatLon(lon = -122.33215, lat = 47.60615))
                val n2 = mapData.createNode(app.kwi.util.LatLon(lon = -122.33205, lat = 47.60615))
                val n3 = mapData.createNode(app.kwi.util.LatLon(lon = -122.33205, lat = 47.60625))
                val way = mapData.createWay()
                for ((i, n) in listOf(n1, n2, n3, n1).withIndex()) mapData.addNodeUnsafe(n, way, i)
                mapData.setTags(mapOf("building" to "yes"), way)
                mv.mapView.selectObject(way)
                mv.mapView.startObjectRotation()
                mv.magnifyingGlassPoint.value = app.kwi.util.OSMPoint(-150.0, -300.0)
                mv.magnifyingGlassVisible.value = true
            }
            idle()
            shot("14_rotate_magnifier")
        }
    }
}
