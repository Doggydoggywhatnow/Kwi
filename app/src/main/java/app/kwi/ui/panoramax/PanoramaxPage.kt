// Port of Panoramax/PanoramaxViewController.swift and Shared/PhotoCapture.swift

package app.kwi.ui.panoramax

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import app.kwi.location.LocationProvider
import app.kwi.panoramax.PanoramaxServer
import app.kwi.ui.AlertAction
import app.kwi.ui.BarButton
import app.kwi.ui.Kwi
import app.kwi.ui.MessageDisplay
import app.kwi.ui.Modals
import app.kwi.ui.NavBar
import app.kwi.ui.gpx.DocumentPicker
import app.kwi.ui.measure.CameraPermission
import app.kwi.ui.measure.CameraSession
import app.kwi.ui.settings.OsmUser
import app.kwi.util.Http
import app.kwi.util.UrlSessionError
import app.kwi.util.appendingPathComponent
import app.kwi.util.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

private fun formatted(date: Date) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(date)

fun presentPanoramax(photoID: String, tags: Map<String, String>, onPhoto: (String) -> Unit) {
    Modals.present { dismiss -> PanoramaxPage(PanoramaxServer.shared, photoID, tags, onPhoto, dismiss) }
}

/** Shows the server's login page and resumes once the redirect is reached */
private suspend fun authorize(server: PanoramaxServer) = suspendCancellableCoroutine { cont ->
    var modal: app.kwi.ui.Modal? = null
    modal = Modals.present { dismiss ->
        PanoramaxWebPage(server.loginUrl(), onRedirect = {
            dismiss()
            if (cont.isActive) cont.resume(Unit)
        }, onClose = {
            dismiss()
            if (cont.isActive) cont.cancel()
        })
    }
    cont.invokeOnCancellation { modal?.let { Modals.dismiss(it) } }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PanoramaxWebPage(url: String, onRedirect: () -> Unit, onClose: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        NavBar("Panoramax", left = BarButton(tr("Done")) { onClose() })
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (request.url.toString().startsWith(PanoramaxServer.REDIRECT_URI)) {
                                CookieManager.getInstance().flush()
                                onRedirect()
                                return true
                            }
                            return false
                        }
                    }
                    loadUrl(url)
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    }
}

@Composable
fun PanoramaxPage(server: PanoramaxServer, initialPhotoID: String, tags: Map<String, String>, onPhoto: (String) -> Unit, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var photo by remember { mutableStateOf<ImageBitmap?>(null) }
    var user by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var uploadJob by remember { mutableStateOf<Job?>(null) }
    var capturing by remember { mutableStateOf(false) }

    LaunchedEffect(initialPhotoID) {
        if (initialPhotoID.isEmpty()) return@LaunchedEffect
        busy = true
        val urls = listOf("https://api.panoramax.xyz/api/pictures/$initialPhotoID/sd.jpg", server.serverURL.appendingPathComponent("api/pictures/$initialPhotoID/sd.jpg"))
        for (u in urls) {
            val data = try {
                Http.data(u)
            } catch (_: Exception) {
                continue
            }
            BitmapFactory.decodeByteArray(data, 0, data.size)?.let { photo = it.asImageBitmap() }
            break
        }
        val meta = PanoramaxServer.fetchMetadata("https://api.panoramax.xyz/api/search?ids=$initialPhotoID")
            ?: PanoramaxServer.fetchMetadata(server.serverURL.trimEnd('/') + "/api/search?ids=$initialPhotoID")
        if (meta != null) {
            user = meta.first ?: ""
            date = meta.second?.let { formatted(it) } ?: ""
        } else {
            user = tr("Photo not available")
        }
        busy = false
    }

    fun upload(data: ByteArray, captureDate: Date) {
        val name = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(captureDate) + ".jpg"
        uploadJob = scope.launch {
            busy = true
            try {
                val id = try {
                    server.uploadAndEnqueue(data, name, captureDate, tags)
                } catch (e: UrlSessionError) {
                    if (e.statusCode != 401) throw e
                    authorize(server)
                    server.uploadAndEnqueue(data, name, captureDate, tags)
                }
                BitmapFactory.decodeByteArray(data, 0, data.size)?.let { photo = it.asImageBitmap() }
                date = formatted(captureDate)
                user = OsmUser.name ?: ""
                onPhoto(id)
            } catch (_: kotlinx.coroutines.CancellationException) {
            } catch (e: Exception) {
                MessageDisplay.presentAlert(
                    tr("Upload Failed"), e.message ?: e.toString(),
                    listOf(AlertAction(tr("Retry")) { upload(data, captureDate) }, AlertAction(tr("Cancel"), AlertAction.Style.cancel)),
                )
            } finally {
                busy = false
                uploadJob = null
            }
        }
    }

    fun chooseExisting() {
        DocumentPicker.open?.invoke(arrayOf("image/jpeg")) { uris ->
            val uri = uris.firstOrNull() ?: return@invoke
            val data = try {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (_: Exception) {
                null
            } ?: return@invoke MessageDisplay.showAlert(tr("Error"), PanoramaxError_jpeg())
            val exif = ExifInterface(data.inputStream())
            if (exif.latLong == null) {
                MessageDisplay.presentAlert(
                    tr("No Location Data"),
                    tr("The photo does not contain location data. Panoramax requires that uploaded photos contain location data."),
                    listOf(AlertAction(tr("OK"), AlertAction.Style.cancel)),
                )
                return@invoke
            }
            val captured = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)?.let {
                try {
                    SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(it)
                } catch (_: Exception) {
                    null
                }
            } ?: Date()
            upload(data, captured)
        }
    }

    fun capture() {
        MessageDisplay.presentActionSheet(
            null, null,
            listOf(
                AlertAction(tr("Take New Photo")) {
                    CameraPermission.withCamera(context, onDenied = {}) { capturing = true }
                },
                AlertAction(tr("Choose Existing Photo")) { chooseExisting() },
                AlertAction(tr("Cancel"), AlertAction.Style.cancel),
            ),
        )
    }

    if (capturing) {
        PhotoCapturePage(onCancel = { capturing = false }) { data ->
            capturing = false
            upload(data, Date())
        }
        return
    }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Panoramax", color = Kwi.colors.label, fontSize = 22.sp, modifier = Modifier.padding(bottom = 12.dp))
        Box(
            Modifier.fillMaxWidth().aspectRatio(4f / 3f).clip(RoundedCornerShape(5.dp)).border(2.dp, Color.Black, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center,
        ) {
            val p = photo
            if (p != null) {
                Image(p, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            } else {
                Icon(Icons.Outlined.Image, null, tint = Kwi.colors.link, modifier = Modifier.size(120.dp))
            }
            if (busy) CircularProgressIndicator(color = Color.Blue)
        }
        Text(user, color = Kwi.colors.label, fontSize = 17.sp, modifier = Modifier.padding(top = 8.dp))
        Text(date, color = Kwi.colors.secondaryLabel, fontSize = 15.sp)
        Row(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.Explore, "Panoramax", tint = Kwi.colors.label,
                modifier = Modifier.clip(RoundedCornerShape(5.dp)).border(1.dp, Color.Black, RoundedCornerShape(5.dp)).clickable {
                    Modals.present { d -> PanoramaxWebPage(server.serverURL, onRedirect = {}, onClose = d) }
                }.padding(10.dp).size(32.dp),
            )
            Icon(
                Icons.Outlined.CameraAlt, tr("Take New Photo"), tint = if (busy) Kwi.colors.tertiaryLabel else Kwi.colors.link,
                modifier = Modifier.clickable(enabled = !busy) { capture() }.padding(10.dp).size(56.dp),
            )
            Text(
                if (uploadJob != null) tr("Cancel") else tr("Done"),
                color = Kwi.colors.link,
                fontSize = 17.sp,
                modifier = Modifier.clickable {
                    val job = uploadJob
                    if (job == null) {
                        dismiss()
                    } else {
                        MessageDisplay.presentAlert(
                            tr("Cancel Upload?"), null,
                            listOf(
                                AlertAction(tr("Cancel"), AlertAction.Style.destructive) {
                                    job.cancel()
                                    dismiss()
                                },
                                AlertAction(tr("Continue Upload"), AlertAction.Style.cancel),
                            ),
                        )
                    }
                }.padding(12.dp),
            )
        }
    }
}

private fun PanoramaxError_jpeg() = app.kwi.panoramax.PanoramaxError.jpegConversionFailed.message ?: ""

/** Takes a photo with the rear camera, tagging it with the current GPS location; port of PhotoCapture.swift */
@Composable
fun PhotoCapturePage(onCancel: () -> Unit, onAccept: (ByteArray) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember { PreviewView(context) }
    val session = remember { CameraSession(context, lifecycleOwner, previewView) }
    var taking by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        session.start(withCapture = true)
        onDispose { session.stop() }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ previewView }, Modifier.fillMaxSize())
        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(tr("Cancel"), color = Color.White, fontSize = 17.sp, modifier = Modifier.clickable(onClick = onCancel).padding(12.dp))
            Box(
                Modifier.size(72.dp).clip(CircleShape).background(if (taking) Color.Gray else Color.White).clickable(enabled = !taking) {
                    val capture = session.imageCapture ?: return@clickable
                    taking = true
                    val file = File(context.cacheDir, "panoramax_capture.jpg")
                    val metadata = ImageCapture.Metadata().apply { location = LocationProvider.shared.currentLocation }
                    val options = ImageCapture.OutputFileOptions.Builder(file).setMetadata(metadata).build()
                    capture.takePicture(options, ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                            scope.launch {
                                val data = withContext(Dispatchers.IO) { file.readBytes() }
                                file.delete()
                                taking = false
                                onAccept(data)
                            }
                        }

                        override fun onError(e: ImageCaptureException) {
                            taking = false
                            MessageDisplay.showAlert(tr("Error"), e.message ?: e.toString())
                        }
                    })
                },
            )
            Box(Modifier.size(60.dp))
        }
    }
}
