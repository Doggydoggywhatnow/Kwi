// Port of URLSession+Extension.swift, URL+Extension.swift, DownloadThreadPool.swift
//
// Thin blocking HTTP layer on HttpURLConnection, wrapped in coroutines.

package app.kwi.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class UrlSessionError(val statusCode: Int, val text: String) : Exception(
    when (statusCode) {
        410 -> "The object no longer exists"
        -1 -> "UrlSessionError.missingResponse"
        else -> "Server returned status $statusCode: $text"
    },
)

class HttpRequest(var url: String) {
    var method: String = "GET"
    val headers = LinkedHashMap<String, String>()
    var body: ByteArray? = null
    var timeoutMillis: Int = 60_000

    fun setUserAgent(): HttpRequest {
        headers["User-Agent"] = Http.appUserAgentString
        return this
    }

    fun setReferrer(): HttpRequest {
        val host = try {
            URL(url).host
        } catch (e: Exception) {
            null
        }
        if (host?.endsWith(".mapbox.com") == true) headers["Referer"] = "https://www.openstreetmap.org/"
        return this
    }
}

object Http {
    var appName = "Kwi"
    var appVersion = "0.1"
    var systemDescription = "Android"

    val appUserAgentString: String
        get() = "$appName/$appVersion ($systemDescription; compatible with JOSM)"

    val inProgress = AtomicInteger(0)

    /** Perform a request on the calling thread. Throws UrlSessionError on non-2xx. */
    fun dataBlocking(request: HttpRequest): ByteArray {
        val conn = URL(request.url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = request.method
            conn.connectTimeout = request.timeoutMillis
            conn.readTimeout = request.timeoutMillis
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("Accept-Encoding", "gzip")
            for ((k, v) in request.headers) conn.setRequestProperty(k, v)
            val body = request.body
            if (body != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream: InputStream? = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.use { readAll(maybeGunzip(it, conn.contentEncoding)) } ?: ByteArray(0)
            if (code !in 200..299) {
                val text = if (raw.isEmpty()) (conn.responseMessage ?: "HTTP $code")
                else {
                    val s = String(raw, Charsets.UTF_8)
                    val ct = conn.contentType ?: ""
                    if (ct.lowercase().contains("text/html")) s.replace(Regex("<[^>]*>"), " ").replace(Regex("\\s+"), " ").trim() else s
                }
                throw UrlSessionError(code, text)
            }
            return raw
        } finally {
            conn.disconnect()
        }
    }

    private fun maybeGunzip(s: InputStream, encoding: String?): InputStream =
        if (encoding?.equals("gzip", true) == true) GZIPInputStream(s) else s

    fun readAll(s: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        s.copyTo(out)
        return out.toByteArray()
    }

    suspend fun data(request: HttpRequest): ByteArray = withContext(Dispatchers.IO) {
        inProgress.incrementAndGet()
        try {
            dataBlocking(request)
        } finally {
            inProgress.decrementAndGet()
        }
    }

    suspend fun data(url: String): ByteArray = data(HttpRequest(url).setUserAgent().setReferrer())

    suspend fun string(url: String): String = String(data(url), Charsets.UTF_8)
}

/** Equivalent of URL.appendingPathComponent */
fun String.appendingPathComponent(component: String): String {
    val base = if (endsWith("/")) this else "$this/"
    return base + component.trimStart('/')
}

/** Equivalent of URL.appendingQueryItems: replaces any existing query */
fun String.appendingQueryItems(items: Map<String, String>): String {
    val base = substringBefore('?')
    if (items.isEmpty()) return base
    val q = items.entries.joinToString("&") { (k, v) ->
        URLEncoder.encode(k, "UTF-8").replace("+", "%20") + "=" + URLEncoder.encode(v, "UTF-8").replace("+", "%20")
    }
    return "$base?$q"
}

fun ByteArray.gzipped(): ByteArray {
    val out = ByteArrayOutputStream()
    GZIPOutputStream(out).use { it.write(this) }
    return out.toByteArray()
}

fun ByteArray.gunzipped(): ByteArray = GZIPInputStream(this.inputStream()).use { Http.readAll(it) }
