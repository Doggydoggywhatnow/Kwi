// Port of Shared/Location/LocationProvider.swift using android.location + rotation sensor

package app.kwi.location

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.view.Surface
import android.view.WindowManager
import app.kwi.util.NotificationService
import kotlin.math.PI

class LocationProvider private constructor() : LocationListener, SensorEventListener {
    class Heading(val heading: Double, val accuracy: Double)

    var currentLocation: Location? = null
        private set(value) {
            field = value
            value?.let { onChangeLocation.notify(it) }
        }

    var currentHeading: Heading? = null
        private set(value) {
            field = value
            value?.let { onChangeHeading.notify(it) }
        }

    val onChangeHeading = NotificationService<Heading>()
    val onChangeLocation = NotificationService<Location>()

    /** Ask the platform for permission; returns false if permission must be requested first */
    var hasPermission: () -> Boolean = { false }
    var requestPermission: () -> Unit = {}

    private var context: Context? = null
    private var running = false

    /**
     * When true location updates continue while the app is in the background (a GPX track is being
     * recorded by GpxRecordingService); otherwise they pause until the app returns, as on iOS.
     */
    var allowsBackgroundLocationUpdates = false
    private var inBackground = false
    private var updatesPaused = false

    fun attach(context: Context) {
        this.context = context.applicationContext
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        context ?: return false
        if (!hasPermission()) {
            requestPermission()
            return false
        }
        if (running) return true
        running = true
        if (inBackground && !allowsBackgroundLocationUpdates) {
            updatesPaused = true
        } else {
            requestUpdates()
        }
        startHeading()
        return true
    }

    @SuppressLint("MissingPermission")
    private fun requestUpdates() {
        val ctx = context ?: return
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                if (lm.allProviders.contains(provider)) {
                    lm.requestLocationUpdates(provider, 1000L, 0f, this)
                    lm.getLastKnownLocation(provider)?.let { if (currentLocation == null) onLocationChanged(it) }
                }
            } catch (e: Exception) {
            }
        }
    }

    private fun removeUpdates() {
        val ctx = context ?: return
        (ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager).removeUpdates(this)
    }

    fun stop() {
        context ?: return
        if (!running) return
        running = false
        if (!updatesPaused) removeUpdates()
        updatesPaused = false
        stopHeading()
    }

    /** The app is no longer visible */
    fun enterBackground() {
        inBackground = true
        if (running && !allowsBackgroundLocationUpdates && !updatesPaused) {
            removeUpdates()
            updatesPaused = true
        }
        pauseHeadingSensor()
    }

    /** The app is visible again */
    fun enterForeground() {
        inBackground = false
        if (updatesPaused) {
            updatesPaused = false
            if (running && hasPermission()) requestUpdates()
        }
        resumeHeadingSensor()
    }

    private var headingClients = 0

    /** Whether this device has a sensor that can provide a compass heading */
    val isHeadingAvailable: Boolean
        get() = (context?.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null

    /** Heading updates, independent of location updates; calls must be balanced by stopHeading() */
    fun startHeading() {
        context ?: return
        headingClients += 1
        if (headingClients == 1 && !inBackground) registerHeadingSensor()
    }

    fun stopHeading() {
        context ?: return
        if (headingClients == 0) return
        headingClients -= 1
        if (headingClients == 0) unregisterHeadingSensor()
    }

    private fun registerHeadingSensor() {
        val sm = context?.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    private fun unregisterHeadingSensor() {
        (context?.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.unregisterListener(this)
    }

    // the compass isn't needed while nothing is visible
    private fun pauseHeadingSensor() {
        if (headingClients > 0) unregisterHeadingSensor()
    }

    private fun resumeHeadingSensor() {
        if (headingClients > 0) registerHeadingSensor()
    }

    override fun onLocationChanged(location: Location) {
        // prefer GPS fixes over network ones that are less accurate
        val cur = currentLocation
        if (cur != null && location.provider == LocationManager.NETWORK_PROVIDER && cur.provider == LocationManager.GPS_PROVIDER &&
            location.time - cur.time < 10_000
        ) {
            return
        }
        currentLocation = location
    }

    @Deprecated("Deprecated in Java")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    override fun onProviderEnabled(provider: String) {}
    override fun onProviderDisabled(provider: String) {}

    private val rotationMatrix = FloatArray(9)
    private val remapped = FloatArray(9)
    private val orientation = FloatArray(3)
    private var headingAccuracy = 15.0 * PI / 180

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        val ctx = context ?: return
        @Suppress("DEPRECATION")
        val rotation = (ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
        val (ax, ay) = when (rotation) {
            Surface.ROTATION_90 -> Pair(SensorManager.AXIS_Y, SensorManager.AXIS_MINUS_X)
            Surface.ROTATION_180 -> Pair(SensorManager.AXIS_MINUS_X, SensorManager.AXIS_MINUS_Y)
            Surface.ROTATION_270 -> Pair(SensorManager.AXIS_MINUS_Y, SensorManager.AXIS_X)
            else -> Pair(SensorManager.AXIS_X, SensorManager.AXIS_Y)
        }
        SensorManager.remapCoordinateSystem(rotationMatrix, ax, ay, remapped)
        SensorManager.getOrientation(remapped, orientation)
        var heading = orientation[0].toDouble() // radians, magnetic north
        currentLocation?.let { loc ->
            val field = android.hardware.GeomagneticField(loc.latitude.toFloat(), loc.longitude.toFloat(), loc.altitude.toFloat(), System.currentTimeMillis())
            heading += field.declination * PI / 180
        }
        if (event.values.size > 4 && event.values[4] >= 0) headingAccuracy = event.values[4].toDouble()
        val prev = currentHeading
        if (prev == null || kotlin.math.abs(prev.heading - heading) > 0.01) {
            currentHeading = Heading(heading, headingAccuracy)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        headingAccuracy = when (accuracy) {
            SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> 10.0
            SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> 20.0
            else -> 45.0
        } * PI / 180
    }

    companion object {
        val shared = LocationProvider()
    }
}
