// Port of Panoramax/PanoramaxServer.swift

package app.kwi.panoramax

import android.webkit.CookieManager
import app.kwi.KwiApplication
import app.kwi.util.Http
import app.kwi.util.HttpRequest
import app.kwi.util.Json
import app.kwi.util.UrlSessionError
import app.kwi.util.UserPrefs
import app.kwi.util.appendingPathComponent
import app.kwi.util.appendingQueryItems
import app.kwi.util.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class PanoramaxError(message: String) : Exception(message) {
    companion object {
        val invalidUploadSetResponse get() = PanoramaxError("Invalid response when creating upload set")
        val invalidPhotoUploadResponse get() = PanoramaxError("Invalid response when uploading photo")
        val jpegConversionFailed get() = PanoramaxError(tr("The selected photo could not be converted to JPEG. Only JPEG images can be uploaded to Panoramax."))
    }
}

class PanoramaxServer(val serverURL: String) {
    class PendingUpload(val uploadSetID: String, val photoID: String, val tags: Map<String, String>)

    private var processing: Job? = null

    init {
        if (pending().isNotEmpty()) startProcessingQueue()
    }

    // MARK: pending tag uploads, persisted across launches

    private fun pending(): List<PendingUpload> = try {
        val data = UserPrefs.shared.panoramaxPendingUploads.value ?: return emptyList()
        val a = JSONArray(String(data))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val tags = o.getJSONObject("tags")
            PendingUpload(o.getString("uploadSetID"), o.getString("photoID"), tags.keys().asSequence().associateWith { tags.getString(it) })
        }
    } catch (_: Exception) {
        emptyList()
    }

    private fun savePending(list: List<PendingUpload>) {
        val a = JSONArray()
        for (p in list) a.put(JSONObject().put("uploadSetID", p.uploadSetID).put("photoID", p.photoID).put("tags", JSONObject(p.tags)))
        UserPrefs.shared.panoramaxPendingUploads.value = a.toString().toByteArray()
    }

    // MARK: authentication

    /** The URL that starts a login in a web view; the server sets a session cookie, then redirects to REDIRECT_URI */
    fun loginUrl(): String = serverURL.appendingPathComponent("api/auth/login").appendingQueryItems(linkedMapOf("next_url" to REDIRECT_URI))

    private fun request(url: String, method: String = "GET"): HttpRequest {
        val r = HttpRequest(url).setUserAgent()
        r.method = method
        try {
            CookieManager.getInstance().getCookie(serverURL)?.let { r.headers["Cookie"] = it }
        } catch (_: Exception) {
        }
        return r
    }

    // MARK: uploading

    suspend fun createUploadSet(title: String): String {
        val r = request(serverURL.appendingPathComponent("api/upload_sets"), "POST")
        r.headers["Content-Type"] = "application/json"
        r.body = JSONObject().put("title", title).put("estimated_nb_files", 1).toString().toByteArray()
        val json = try {
            JSONObject(String(Http.data(r)))
        } catch (e: UrlSessionError) {
            throw e
        } catch (_: Exception) {
            throw PanoramaxError.invalidUploadSetResponse
        }
        return json.optString("id").ifEmpty { throw PanoramaxError.invalidUploadSetResponse }
    }

    suspend fun uploadPhoto(set: String, data: ByteArray, name: String, date: Date): String {
        val r = request(serverURL.appendingPathComponent("api/upload_sets/$set/files"), "POST")
        val boundary = "Boundary-" + UUID.randomUUID().toString()
        r.headers["Content-Type"] = "multipart/form-data; boundary=$boundary"
        val body = ByteArrayOutputStream()
        fun w(s: String) = body.write(s.toByteArray(Charsets.UTF_8))
        w("--$boundary\r\n")
        w("Content-Disposition: form-data; name=\"file\"; filename=\"$name\"\r\n")
        w("Content-Type: application/octet-stream\r\n\r\n")
        body.write(data)
        w("\r\n--$boundary\r\n")
        w("Content-Disposition: form-data; name=\"override_capture_time\"\r\n\r\n")
        w(SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(date) + "\r\n")
        w("--$boundary--\r\n")
        r.body = body.toByteArray()
        val json = try {
            JSONObject(String(Http.data(r)))
        } catch (e: UrlSessionError) {
            throw e
        } catch (_: Exception) {
            throw PanoramaxError.invalidPhotoUploadResponse
        }
        return json.optString("picture_id").ifEmpty { throw PanoramaxError.invalidPhotoUploadResponse }
    }

    private suspend fun completeUploadSet(id: String) {
        Http.data(request(serverURL.appendingPathComponent("api/upload_sets/$id/complete"), "POST"))
    }

    suspend fun uploadAndEnqueue(imageData: ByteArray, name: String, date: Date, tags: Map<String, String>): String {
        val setID = createUploadSet("${KwiApplication.appName} photo")
        val photoID = uploadPhoto(setID, imageData, name, date)
        completeUploadSet(setID)
        if (tags.isNotEmpty()) {
            savePending(pending() + PendingUpload(setID, photoID, tags))
            startProcessingQueue()
        }
        return photoID
    }

    suspend fun uploadSemanticTags(collectionID: String, photoID: String?, tags: Map<String, String>) {
        val path = if (photoID != null) "api/collections/$collectionID/items/$photoID" else "api/collections/$collectionID"
        val r = request(serverURL.appendingPathComponent(path), "PATCH")
        r.headers["Content-Type"] = "application/json"
        val semantics = JSONArray()
        for ((k, v) in tags) semantics.put(JSONObject().put("key", k).put("value", v))
        r.body = JSONObject().put("semantics", semantics).toString().toByteArray()
        Http.data(r)
    }

    private suspend fun fetchCollectionID(uploadSetID: String): String? {
        val json = JSONObject(String(Http.data(request(serverURL.appendingPathComponent("api/upload_sets/$uploadSetID")))))
        return json.optJSONArray("associated_collections")?.optJSONObject(0)?.optString("id")?.ifEmpty { null }
    }

    private fun startProcessingQueue() {
        if (processing?.isActive == true) return
        processing = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) {
                val uploads = pending()
                if (uploads.isEmpty()) break
                for (u in uploads) {
                    try {
                        val collection = fetchCollectionID(u.uploadSetID) ?: continue
                        uploadSemanticTags(collection, u.photoID, u.tags)
                        savePending(pending().filter { it.uploadSetID != u.uploadSetID })
                    } catch (e: Exception) {
                        println("panoramax: $e")
                    }
                }
                if (pending().isEmpty()) break
                delay(10_000)
            }
        }
    }

    companion object {
        const val REDIRECT_URI = "kwi://panoramax/callback"
        val shared: PanoramaxServer by lazy { PanoramaxServer("https://panoramax.openstreetmap.fr") }

        /** Metadata for an existing photo: photographer's name and capture date */
        suspend fun fetchMetadata(url: String): Pair<String?, Date?>? = try {
            val json = JSONObject(Http.string(url))
            val f = json.optJSONArray("features")?.optJSONObject(0) ?: return null
            val name = f.optJSONArray("providers")?.optJSONObject(0)?.optString("name")?.ifEmpty { null }
            val date = f.optJSONObject("properties")?.optString("datetime")?.let {
                try {
                    Date.from(java.time.OffsetDateTime.parse(it).toInstant())
                } catch (_: Exception) {
                    null
                }
            }
            if (name == null && date == null) null else Pair(name, date)
        } catch (_: Exception) {
            null
        }
    }
}

@Suppress("unused")
private val unusedJson = Json
