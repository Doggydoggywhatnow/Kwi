// Port of GoMap's PhotoShare/ShareViewController.swift (Copyright (c) 2012 Bryce Cogswell, ISC License).
// On iOS this is a share extension that relaunches the app with a location URL; on Android Kwi
// is itself the share target, so the shared item is resolved and the map moved directly.

package app.kwi

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import app.kwi.map.LocationParser
import app.kwi.map.MapLocation
import app.kwi.ui.MessageDisplay
import app.kwi.util.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

class ShareHandler(
    private val context: Context,
    private val moveTo: (MapLocation) -> Unit,
    private val openGpx: (ByteArray) -> Unit,
    /** Asks for ACCESS_MEDIA_LOCATION, without which Android strips GPS data from photos */
    private val requestMediaLocation: (retry: () -> Unit) -> Unit,
) {
    /** Returns true if the intent was a share */
    fun handle(intent: Intent): Boolean {
        if (intent.action != Intent.ACTION_SEND) return false
        val type = intent.type ?: ""
        if (type.startsWith("image/")) {
            val uri = streamUri(intent) ?: return notFound(null)
            handleImage(uri)
        } else {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return notFound(null)
            val url = extractUrl(text) ?: return notFound(null)
            CoroutineScope(Dispatchers.Main).launch { handleUrl(url) }
        }
        return true
    }

    @Suppress("DEPRECATION")
    private fun streamUri(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }

    private fun handleImage(uri: Uri, mayAskPermission: Boolean = true) {
        val mediaStore = uri.authority == MediaStore.AUTHORITY
        val hasMediaLocation = Build.VERSION.SDK_INT < 29 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
        val readUri = if (mediaStore && hasMediaLocation && Build.VERSION.SDK_INT >= 29) {
            try { MediaStore.setRequireOriginal(uri) } catch (_: Exception) { uri }
        } else {
            uri
        }
        val loc = try {
            context.contentResolver.openInputStream(readUri)?.use { stream ->
                val exif = ExifInterface(stream)
                val latLon = exif.latLong ?: return@use null
                val direction = exif.getAttributeDouble(ExifInterface.TAG_GPS_IMG_DIRECTION, 0.0)
                MapLocation(longitude = latLon[1], latitude = latLon[0], direction = direction)
            }
        } catch (_: Exception) {
            null
        }
        if (loc != null) {
            moveTo(loc)
        } else if (mediaStore && !hasMediaLocation && mayAskPermission) {
            requestMediaLocation { handleImage(uri, mayAskPermission = false) }
        } else {
            notFound(tr("Unfortunately the selected image does not contain location information."))
        }
    }

    private suspend fun handleUrl(url: String) {
        val (finalUrl, contentType) = resolve(url) ?: run {
            notFound(null)
            return
        }
        LocationParser.mapLocationFromUrl(finalUrl)?.let {
            moveTo(it)
            return
        }
        val isGoogle = LocationParser.isGoogleMapsRedirect(finalUrl) { loc ->
            if (loc != null) moveTo(loc) else notFound(null)
        }
        if (isGoogle) return
        if (contentType?.substringBefore(';')?.trim() == "application/gpx+xml") {
            val data = withContext(Dispatchers.IO) {
                try {
                    URL(finalUrl).readBytes()
                } catch (_: Exception) {
                    null
                }
            }
            if (data != null) {
                openGpx(data)
                return
            }
        }
        notFound(null)
    }

    private fun notFound(text: String?): Boolean {
        MessageDisplay.showAlert(text ?: tr("The URL content isn't recognized."), null)
        return true
    }

    companion object {
        private val urlRegex = Regex("""https?://[^\s<>"]+""")

        /** The first http(s) URL in shared text */
        fun extractUrl(text: String): String? = urlRegex.find(text)?.value?.trimEnd('.', ',', ')', ';')

        /** Follows redirects, returning the final URL and its content type */
        suspend fun resolve(url: String): Pair<String, String?>? = withContext(Dispatchers.IO) {
            try {
                var current = url
                repeat(10) {
                    val conn = URL(current).openConnection() as HttpURLConnection
                    conn.instanceFollowRedirects = false
                    conn.requestMethod = "HEAD"
                    val code = conn.responseCode
                    val location = conn.getHeaderField("Location")
                    val type = conn.contentType
                    conn.disconnect()
                    if (code in 300..399 && location != null) {
                        current = URL(URL(current), location).toString()
                    } else {
                        return@withContext Pair(current, type)
                    }
                }
                Pair(current, null)
            } catch (_: Exception) {
                null
            }
        }
    }
}
