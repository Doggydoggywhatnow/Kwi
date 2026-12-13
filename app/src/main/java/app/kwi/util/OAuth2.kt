// Port of Shared/Utility/OAuth2.swift

package app.kwi.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import kotlin.random.Random

class OAuthError(message: String) : Exception(message) {
    companion object {
        fun errorMessage(m: String) = OAuthError("OAuth error: $m")
        fun badRedirectUrl(u: String) = OAuthError("OAuth error: bad redirect URL")
        val stateMismatch = OAuthError("OAuth error: state mismatch")
        val missingInformation = OAuthError("OAuth error: missing information")
    }
}

class OAuth2(
    val serverURL: String,
    val basePath: String,
    val authPath: String,
    val client_id: String,
    val scope: String,
) {
    private var state = ""
    var authorizationHeader: Pair<String, String>? = null
        private set

    val keychainIdentifier: String
        get() {
            val id = "OAuth_access_token"
            val host = URI(serverURL).host
            return if (host == "www.openstreetmap.org") id else "$id:$host"
        }

    init {
        KeyChain.getStringForIdentifier(keychainIdentifier)?.let { setAuthorizationToken(it) }
    }

    private fun setAuthorizationToken(token: String) {
        authorizationHeader = Pair("Authorization", "Bearer $token")
        KeyChain.setString(token, keychainIdentifier)
    }

    fun isAuthorized() = authorizationHeader != null

    fun removeAuthorization() {
        KeyChain.deleteString(keychainIdentifier)
        authorizationHeader = null
    }

    private fun url(path: String, dict: Map<String, String>): String =
        serverURL.appendingPathComponent(basePath).appendingPathComponent(path).appendingQueryItems(dict)

    private var authCallback: ((Result<Unit>) -> Unit)? = null

    fun doCallback(result: Result<Unit>) {
        MainThread.async {
            if (result.isFailure) removeAuthorization()
            authCallback?.invoke(result)
            authCallback = null
        }
    }

    /**
     * Opens the browser page asking the user for login info. The platform supplies
     * `openUrl` (a Custom Tab on Android).
     */
    fun requestAccessFromUser(openUrl: (String) -> Unit, onComplete: (Result<Unit>) -> Unit) {
        authCallback = onComplete
        state = "${Random.nextInt(0, 1000_000000)}-${Random.nextInt(0, 1000_000000)}"
        val url = url(
            authPath,
            mapOf(
                "client_id" to client_id,
                "redirect_uri" to redirect_uri,
                "response_type" to "code",
                "scope" to scope,
                "state" to state,
            ),
        )
        openUrl(url)
    }

    /** Once the user responds to the browser popup the application is invoked with the redirect URL */
    fun redirectHandler(url: String) {
        val query = try {
            URI(url).rawQuery ?: ""
        } catch (e: Exception) {
            doCallback(Result.failure(OAuthError.badRedirectUrl(url)))
            return
        }
        val items = query.split("&").filter { it.isNotEmpty() }.associate {
            val k = it.substringBefore('=')
            val v = URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
            k to v
        }
        val code = items["code"]
        val state = items["state"]
        if (code == null || state == null) {
            val message = items["error_description"]?.replace("+", " ") ?: items["error"] ?: "Unknown error during redirect"
            doCallback(Result.failure(OAuthError.errorMessage(message)))
            return
        }
        if (state != this.state) {
            doCallback(Result.failure(OAuthError.stateMismatch))
            return
        }
        getAccessToken(code)
    }

    private fun getAccessToken(code: String) {
        val url = url(
            "token",
            mapOf(
                "client_id" to client_id,
                "redirect_uri" to redirect_uri,
                "grant_type" to "authorization_code",
                "code" to code,
            ),
        )
        val request = HttpRequest(url).setUserAgent()
        request.method = "POST"
        request.headers["Content-Type"] = "application/x-www-form-urlencoded"
        request.body = ByteArray(0)
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val data = Http.data(request)
                val json = JSONObject(String(data, Charsets.UTF_8))
                val token = json.optString("access_token", "")
                if (token.isNotEmpty()) {
                    MainThread.async {
                        setAuthorizationToken(token)
                        doCallback(Result.success(Unit))
                    }
                } else {
                    doCallback(Result.failure(OAuthError.errorMessage("Unknown error parsing json")))
                }
            } catch (e: Exception) {
                doCallback(Result.failure(e))
            }
        }
    }

    /** Returns a request with authorization headers set correctly */
    fun urlRequest(url: String): HttpRequest? {
        val header = authorizationHeader ?: return null
        val request = HttpRequest(url)
        request.headers[header.first] = header.second
        return request
    }

    /** If everything is working correctly this function will succeed in getting user details. */
    suspend fun getUserDetails(): Map<String, Any?> = withContext(Dispatchers.IO) {
        val url = serverURL.appendingPathComponent("api/0.6/user/details.json")
        val request = urlRequest(url)?.setUserAgent() ?: throw OAuthError.missingInformation
        val data = Http.data(request)
        val dict = Json.parseToNative(String(data, Charsets.UTF_8)) as? Map<*, *> ?: throw OAuthError.missingInformation
        @Suppress("UNCHECKED_CAST")
        dict["user"] as? Map<String, Any?> ?: throw OAuthError.missingInformation
    }

    companion object {
        const val redirect_uri = "kwi://oauth/callback"
    }
}
