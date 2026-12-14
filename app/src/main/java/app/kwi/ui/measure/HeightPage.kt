// Port of Height/HeightViewController.swift

package app.kwi.ui.measure

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.kwi.location.LocationProvider
import app.kwi.map.lat2latp
import app.kwi.ui.AlertAction
import app.kwi.ui.GPS_STATE
import app.kwi.ui.MainViewController
import app.kwi.ui.MessageDisplay
import app.kwi.ui.Modals
import app.kwi.util.LatLon
import app.kwi.util.OSMPoint
import app.kwi.util.tr
import app.kwi.util.trf
import java.util.Locale
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.round
import kotlin.math.tan

private const val INSET_PERCENT = 0.15

fun presentHeight(mainView: MainViewController, set: (String) -> Unit) {
    if (mainView.gpsState == GPS_STATE.NONE) {
        MessageDisplay.presentAlert(tr("Error"), tr("This action requires GPS to be turned on"), listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)))
        return
    }
    CameraPermission.withCamera(mainView.context, onDenied = {
        MessageDisplay.showAlert(tr("Error"), tr("In order to measure height, please enable camera access in the app's settings."))
    }) {
        Modals.present { dismiss -> HeightPage(mainView, { set(it); dismiss() }, dismiss) }
    }
}

private fun distanceString(num: Double): String =
    if (kotlin.math.abs(num) < 10) String.format(Locale.getDefault(), "%.1f", num) else String.format(Locale.getDefault(), "%.0f", num)

/** Distance (meters), its error, and bearing from the user to the selected object */
private fun distanceToObject(mainView: MainViewController): Triple<Double, Double, Double>? {
    val user = LocationProvider.shared.currentLocation ?: return null
    val mapView = mainView.mapView
    val points: List<LatLon> = mapView.selectedPrimary?.nodeSet()?.map { it.latLon }
        ?: mapView.pushPin?.let { listOf(mapView.viewPort.mapTransform.latLon(forScreenPoint = it.arrowPoint)) }
        ?: return null
    val userPt = LatLon(lon = user.longitude, lat = user.latitude)
    var dist = Double.MAX_VALUE
    var bearing = 0.0
    for (p in points) {
        val d = userPt.greatCircleDistance(p)
        if (d < dist) {
            dist = d
            val dir = OSMPoint(lat2latp(p.lat) - lat2latp(userPt.lat), p.lon - userPt.lon)
            bearing = atan2(dir.y, dir.x)
        }
    }
    return Triple(dist, user.accuracy.toDouble(), bearing)
}

@Composable
fun HeightPage(mainView: MainViewController, onSet: (String) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val session = remember { CameraSession(context, lifecycleOwner, previewView) }
    var fov by remember { mutableDoubleStateOf(Math.toRadians(58.5)) }
    var canZoom by remember { mutableStateOf(false) }
    var maxZoom by remember { mutableDoubleStateOf(1.0) }
    var totalZoom by remember { mutableDoubleStateOf(1.0) }
    var pitch by remember { mutableDoubleStateOf(0.0) }
    var scrollPosition by remember { mutableDoubleStateOf(20.0) }

    DisposableEffect(Unit) {
        session.start { cam ->
            fov = session.verticalFieldOfView()
            maxZoom = (cam.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f).toDouble()
            canZoom = maxZoom >= 10.0
        }
        val sm = context.getSystemService(android.content.Context.SENSOR_SERVICE) as SensorManager
        val r = FloatArray(9)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(r, e.values)
                // elevation of the camera axis (device -Z) above the horizon
                pitch = asin((-r[8]).toDouble().coerceIn(-1.0, 1.0))
            }

            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME) }
        onDispose {
            sm.unregisterListener(listener)
            session.stop()
        }
    }

    val result = distanceToObject(mainView)
    if (result == null) {
        onCancel()
        return
    }
    val (dist, distError, _) = result
    var currentHeight = ""

    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(canZoom) {
            detectTransformGestures { _, pan, zoom, _ ->
                if (canZoom) {
                    totalZoom = (totalZoom * zoom).coerceIn(1.0, maxZoom)
                    session.camera?.cameraControl?.setZoomRatio(totalZoom.toFloat())
                } else {
                    scrollPosition -= pan.y / density
                }
            }
        },
    ) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            val d = density
            val h = size.height / d
            val w = size.width / d
            val dist2 = (h / 2) / tan(fov / 2)
            if (canZoom) {
                val inset = ceil(h * INSET_PERCENT).toFloat()
                val margin = 30f
                val green = Color.Green
                val sw = 2 * d
                drawLine(green, Offset(0f, inset * d), Offset(size.width, inset * d), sw)
                drawLine(green, Offset(0f, (h - inset).toFloat() * d), Offset(size.width, (h - inset).toFloat() * d), sw)
                drawLine(green, Offset(margin * d, (inset + 2) * d), Offset(margin * d, (h - inset - 2).toFloat() * d), sw)
                drawLine(green, Offset((margin - 10) * d, (inset + 20) * d), Offset(margin * d, (inset + 2) * d), sw)
                drawLine(green, Offset(margin * d, (inset + 2) * d), Offset((margin + 10) * d, (inset + 20) * d), sw)
                drawLine(green, Offset((margin - 10) * d, (h - inset - 20).toFloat() * d), Offset(margin * d, (h - inset - 2).toFloat() * d), sw)
                drawLine(green, Offset(margin * d, (h - inset - 2).toFloat() * d), Offset((margin + 10) * d, (h - inset - 20).toFloat() * d), sw)
            } else {
                val userHeight = tan(fov / 2 - pitch) * dist
                val maxHeight = dist * tan(fov / 2 + pitch) + dist * tan(fov / 2 - pitch)
                var increment = 0.1
                var scale = 1
                while (maxHeight / increment > 10) {
                    when (scale) {
                        1 -> { scale = 2; increment *= 2 }
                        2 -> { scale = 5; increment *= 2.5 }
                        else -> { scale = 1; increment *= 2 }
                    }
                }
                val scrollHeight = scrollPosition * dist / dist2
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = 17 * d
                    color = android.graphics.Color.BLACK
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
                val bg = android.graphics.Paint().apply { color = android.graphics.Color.argb(128, 255, 255, 255) }
                for (div in -20 until 30) {
                    val height = div * increment * 0.5 + scrollHeight
                    val angle = atan2(height - userHeight, dist)
                    val delta = tan(angle - pitch) * dist2
                    val pixels = round(h / 2 - delta)
                    if (pixels > h || pixels < 0) continue
                    var labelWidth = 0f
                    if (div % 2 == 0) {
                        val text = trf("%@ meters", distanceString(height - scrollHeight))
                        val tw = paint.measureText(text) + 10 * d
                        val y = (pixels * d).toFloat()
                        drawContext.canvas.nativeCanvas.drawRect(0f, y - 12 * d, tw, y + 12 * d, bg)
                        drawContext.canvas.nativeCanvas.drawText(text, 5 * d, y + 6 * d, paint)
                        labelWidth = tw
                    }
                    val isZero = div == 0
                    drawLine(
                        if (isZero) Color.Green else Color.White,
                        Offset(labelWidth, (pixels * d).toFloat()),
                        Offset(w.toFloat() * d, (pixels * d).toFloat()),
                        (if (isZero) 2 else 1) * d,
                        pathEffect = if (div % 2 != 0) PathEffect.dashPathEffect(floatArrayOf(5 * d, 4 * d)) else null,
                    )
                }
            }
        }
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Label(trf("Distance: %1\$@ ± %2\$@ meters", distanceString(dist), distanceString(distError)), Color(0.4f, 0.4f, 1f, 0.75f))
                if (canZoom) {
                    val rcH = previewView.height / previewView.resources.displayMetrics.density.toDouble()
                    val dist2 = (rcH / 2) / tan(fov / 2)
                    val half = rcH / 2 * (1 - INSET_PERCENT) / totalZoom
                    val height1 = dist * tan(pitch - atan2(half, dist2))
                    val height2 = dist * tan(pitch + atan2(half, dist2))
                    val height = height2 - height1
                    currentHeight = distanceString(height)
                    Label(trf("Height: %1\$@ ± %2\$@ meters", currentHeight, distanceString(height * distError / dist)), Color(0f, 0f, 1f, 0.75f))
                }
            }
            Row(Modifier.align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                OutlinedButton(tr("Cancel"), onCancel)
                OutlinedButton(tr("Set Height")) {
                    if (canZoom) {
                        onSet(currentHeight)
                    } else {
                        askForHeight(onSet)
                    }
                }
            }
        }
    }
}

private fun askForHeight(onSet: (String) -> Unit) {
    val activity = MessageDisplay.activity ?: return
    val field = android.widget.EditText(activity).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL }
    android.app.AlertDialog.Builder(activity)
        .setTitle(tr("Set Height Tag"))
        .setMessage(tr("meters"))
        .setView(field)
        .setNegativeButton(tr("Cancel"), null)
        .setPositiveButton(tr("Set")) { _, _ -> onSet(field.text.toString().trim()) }
        .show()
}

@Composable
private fun Label(text: String, bg: Color) {
    Text(text, color = Color.White, fontSize = 17.sp, modifier = Modifier.padding(4.dp).clip(RoundedCornerShape(5.dp)).background(bg).padding(8.dp, 4.dp))
}

@Composable
private fun OutlinedButton(title: String, onClick: () -> Unit) {
    Text(
        title,
        color = Color.White,
        fontSize = 17.sp,
        modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(Color.Black).border(1.dp, Color.White, RoundedCornerShape(5.dp))
            .clickable(onClick = onClick).padding(16.dp, 10.dp),
    )
}
