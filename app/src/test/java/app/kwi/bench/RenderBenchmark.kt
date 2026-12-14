package app.kwi.bench

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import app.kwi.MainActivity
import app.kwi.osm.OsmDownloadParser
import app.kwi.util.LatLon
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import java.io.File

/**
 * Times the work done per frame while panning the map over real OSM data.
 * JVM timings differ from a phone, but the relative cost of each step shows where time goes.
 * Only runs with -Pkwi.bench=/path/to/area.osm
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-xxhdpi")
class RenderBenchmark {
    private val file: String? = System.getProperty("kwi.bench")

    @Before
    fun setUp() = assumeTrue(file != null)

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))

    private inline fun time(label: String, n: Int, block: (Int) -> Unit) {
        repeat(3) { block(it) } // warm up
        val t0 = System.nanoTime()
        for (i in 0 until n) block(i)
        val ms = (System.nanoTime() - t0) / 1e6 / n
        println("BENCH %-34s %8.2f ms".format(label, ms))
    }

    private fun <T> profile(label: String, block: () -> T): T {
        val target = Thread.currentThread()
        val counts = HashMap<String, Int>()
        var samples = 0
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val sampler = Thread {
            while (running.get()) {
                val st = target.stackTrace
                samples++
                val seen = HashSet<String>()
                for (f in st) {
                    val k = f.className.substringAfterLast('.') + "." + f.methodName
                    if (seen.add(k)) counts[k] = (counts[k] ?: 0) + 1
                }
                Thread.sleep(2)
            }
        }
        sampler.start()
        val t0 = System.nanoTime()
        val r = block()
        println("BENCH %-34s %8.2f ms".format(label, (System.nanoTime() - t0) / 1e6))
        running.set(false)
        sampler.join()
        counts.entries.sortedByDescending { it.value }.take(45).forEach {
            println("PROF %s %5.1f%% %s".format(label, 100.0 * it.value / samples, it.key))
        }
        return r
    }

    @Test
    fun panFrames() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            repeat(5) { idle() }
            scenario.onActivity { activity ->
                val vc = activity.mainView
                var t0 = System.nanoTime()
                val data = OsmDownloadParser().parseStream(File(file!!).inputStream())
                println("BENCH %-34s %8.2f ms".format("parse download (once)", (System.nanoTime() - t0) / 1e6))
                profile("merge") { vc.mapView.mapData.merge(data) }
                vc.viewPort.centerOn2(LatLon(lon = -122.3340, lat = 47.6060), zoom = 18.5, rotation = 0.0)
                val editor = vc.mapView.editorLayer
                editor.setNeedsLayout()
                editor.layoutIfNeeded()
                println("BENCH shown objects: ${editor.shownObjects.size}, view ${editor.width}x${editor.height}")

                val bmp = Bitmap.createBitmap(editor.width, editor.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bmp)
                val n = 20
                val center = vc.viewPort.screenCenterPoint()

                time("pan: transform listeners", n) { i ->
                    vc.viewPort.adjustOrigin(app.kwi.util.OSMPoint(if (i % 2 == 0) 3.0 else -3.0, 0.0))
                }
                time("layout: getObjectsToDisplay", n) {
                    editor.setNeedsLayout()
                    editor.layoutIfNeeded()
                }
                time("editor draw (cached shapes)", n) { editor.renderer.draw(canvas) }
                // sample the stack while shapes are rebuilt to see where the time goes
                val target = Thread.currentThread()
                val counts = HashMap<String, Int>()
                var samples = 0
                val running = java.util.concurrent.atomic.AtomicBoolean(true)
                val sampler = Thread {
                    while (running.get()) {
                        val st = target.stackTrace
                        samples++
                        val seen = HashSet<String>()
                        for (f in st) {
                            if (!f.className.startsWith("app.kwi")) continue
                            val k = f.className.substringAfterLast('.') + "." + f.methodName
                            if (seen.add(k)) counts[k] = (counts[k] ?: 0) + 1
                        }
                        Thread.sleep(5)
                    }
                }
                sampler.start()
                time("editor draw (shapes rebuilt)", 5) {
                    for (o in editor.shownObjects) o.shapeLayers = null
                    editor.renderer.draw(canvas)
                }
                running.set(false)
                sampler.join()
                counts.entries.sortedByDescending { it.value }.take(40).forEach {
                    println("PROF %5.1f%% %s".format(100.0 * it.value / samples, it.key))
                }
                time("whole map layers view draw", n) { vc.mapLayersView.draw(canvas) }
                time("pinch zoom frame", n) { i ->
                    vc.viewPort.adjustZoom(if (i % 2 == 0) 1.02 else 1 / 1.02, center)
                    editor.layoutIfNeeded()
                    vc.mapLayersView.draw(canvas)
                }
            }
        }
    }
}
