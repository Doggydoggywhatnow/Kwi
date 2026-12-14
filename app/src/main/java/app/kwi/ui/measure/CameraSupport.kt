// Camera access shared by the height, opening hours and Panoramax tools

package app.kwi.ui.measure

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner

object CameraPermission {
    /** Requests the camera permission; installed by MainActivity */
    var request: ((granted: (Boolean) -> Unit) -> Unit)? = null

    fun isGranted(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    /** Calls onGranted once the camera may be used, asking the user if necessary */
    fun withCamera(context: Context, onDenied: () -> Unit = {}, onGranted: () -> Unit) {
        if (isGranted(context)) {
            onGranted()
            return
        }
        val r = request ?: return onDenied()
        r { ok -> if (ok) onGranted() else onDenied() }
    }
}

/** Binds the rear camera to a PreviewView, with optional image capture and analysis use cases */
class CameraSession(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView,
) {
    var camera: Camera? = null
        private set
    var imageCapture: ImageCapture? = null
        private set
    private var provider: ProcessCameraProvider? = null

    fun start(withCapture: Boolean = false, analyzer: ImageAnalysis.Analyzer? = null, onStarted: (Camera) -> Unit = {}) {
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            val p = future.get()
            provider = p
            val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
            val useCases = arrayListOf<androidx.camera.core.UseCase>(preview)
            if (withCapture) {
                imageCapture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build().also { useCases.add(it) }
            }
            if (analyzer != null) {
                val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                analysis.setAnalyzer(ContextCompat.getMainExecutor(context), analyzer)
                useCases.add(analysis)
            }
            try {
                p.unbindAll()
                val cam = p.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, *useCases.toTypedArray())
                camera = cam
                onStarted(cam)
            } catch (e: Exception) {
                println("camera: $e")
            }
        }, ContextCompat.getMainExecutor(context))
    }

    fun stop() {
        provider?.unbindAll()
        camera = null
    }

    /** Vertical field of view (in portrait) of the active camera, in radians */
    @androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    fun verticalFieldOfView(): Double {
        val info = camera?.cameraInfo ?: return Math.toRadians(58.5)
        return try {
            val c2 = androidx.camera.camera2.interop.Camera2CameraInfo.from(info)
            val size = c2.getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
            val focal = c2.getCameraCharacteristic(android.hardware.camera2.CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
            if (size == null || focal == null || focal <= 0f) {
                Math.toRadians(58.5)
            } else {
                // the sensor's long side is vertical when the phone is held upright
                2 * kotlin.math.atan(maxOf(size.width, size.height) / (2.0 * focal))
            }
        } catch (_: Exception) {
            Math.toRadians(58.5)
        }
    }
}
