package com.standbyclock.app.media

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executors

/**
 * Pure PKCE & OAuth URL helpers (JVM unit-testable).
 */
object SpotifyPkce {
    const val REDIRECT_URI = "standbyclock://callback"
    const val SCOPES = "user-read-currently-playing user-read-playback-state user-read-recently-played user-modify-playback-state"
    private const val VERIFIER_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"

    fun generateCodeVerifier(length: Int = 64): String {
        val random = SecureRandom()
        val sb = StringBuilder(length)
        repeat(length) {
            sb.append(VERIFIER_CHARS[random.nextInt(VERIFIER_CHARS.length)])
        }
        return sb.toString()
    }

    fun generateCodeChallenge(codeVerifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(codeVerifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun buildAuthorizeUrl(clientId: String, codeChallenge: String, state: String): String {
        fun enc(v: String) = URLEncoder.encode(v, "UTF-8")
        return "https://accounts.spotify.com/authorize" +
            "?client_id=${enc(clientId.trim())}" +
            "&response_type=code" +
            "&redirect_uri=${enc(REDIRECT_URI)}" +
            "&code_challenge_method=S256" +
            "&code_challenge=${enc(codeChallenge)}" +
            "&state=${enc(state)}" +
            "&scope=${enc(SCOPES)}"
    }
}

data class SpotifyAuthStatus(
    val clientId: String = "",
    val isConnected: Boolean = false,
    val lastError: String? = null
)

/**
 * Manages Spotify OAuth 2.0 Authorization Code with PKCE (zero client secret needed).
 * Opens Spotify login in Brave or any browser, handles `standbyclock://callback`,
 * stores refresh token securely in private SharedPreferences, and auto-refreshes access tokens.
 */
object SpotifyAuthManager {

    private const val PREFS_AUTH = "standby_spotify_oauth"
    private const val KEY_CLIENT_ID = "client_id"
    private const val KEY_ACCESS_TOKEN = "access_token"
    private const val KEY_REFRESH_TOKEN = "refresh_token"
    private const val KEY_EXPIRES_AT = "expires_at_ms"
    private const val KEY_PENDING_VERIFIER = "pending_verifier"
    private const val KEY_PENDING_STATE = "pending_state"

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _status = MutableStateFlow(SpotifyAuthStatus())
    val status: StateFlow<SpotifyAuthStatus> = _status.asStateFlow()

    fun init(context: Context) {
        val p = prefs(context)
        val cid = p.getString(KEY_CLIENT_ID, "").orEmpty()
        val hasRefresh = !p.getString(KEY_REFRESH_TOKEN, "").isNullOrBlank() ||
            !p.getString(KEY_ACCESS_TOKEN, "").isNullOrBlank()
        _status.value = SpotifyAuthStatus(
            clientId = cid,
            isConnected = cid.isNotBlank() && hasRefresh,
            lastError = null
        )
    }

    fun getClientId(context: Context): String {
        return prefs(context).getString(KEY_CLIENT_ID, "").orEmpty()
    }

    fun saveClientId(context: Context, clientId: String) {
        val cleaned = clientId.trim()
        prefs(context).edit().putString(KEY_CLIENT_ID, cleaned).apply()
        _status.value = _status.value.copy(clientId = cleaned, lastError = null)
    }

    fun isConnected(context: Context): Boolean {
        val p = prefs(context)
        val cid = p.getString(KEY_CLIENT_ID, "").orEmpty()
        val token = p.getString(KEY_REFRESH_TOKEN, "").orEmpty()
            .ifBlank { p.getString(KEY_ACCESS_TOKEN, "").orEmpty() }
        return cid.isNotBlank() && token.isNotBlank()
    }

    fun startAuthorizationUrl(context: Context, clientId: String): String {
        val cleaned = clientId.trim()
        val verifier = SpotifyPkce.generateCodeVerifier()
        val state = SpotifyPkce.generateCodeVerifier(24)
        val challenge = SpotifyPkce.generateCodeChallenge(verifier)
        prefs(context).edit()
            .putString(KEY_CLIENT_ID, cleaned)
            .putString(KEY_PENDING_VERIFIER, verifier)
            .putString(KEY_PENDING_STATE, state)
            .apply()
        _status.value = _status.value.copy(clientId = cleaned, lastError = null)
        return SpotifyPkce.buildAuthorizeUrl(cleaned, challenge, state)
    }

    fun handleRedirectUri(
        context: Context,
        uri: Uri,
        onResult: (success: Boolean, message: String) -> Unit
    ) {
        if (uri.scheme != "standbyclock" || uri.host != "callback") return

        val error = uri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            _status.value = _status.value.copy(lastError = "Spotify login cancelled ($error)")
            onResult(false, "Spotify login cancelled ($error)")
            return
        }

        val code = uri.getQueryParameter("code")
        val returnedState = uri.getQueryParameter("state")
        val p = prefs(context)
        val expectedState = p.getString(KEY_PENDING_STATE, "")
        val verifier = p.getString(KEY_PENDING_VERIFIER, "")
        val clientId = p.getString(KEY_CLIENT_ID, "").orEmpty()

        if (code.isNullOrBlank() || verifier.isNullOrBlank() || clientId.isBlank()) {
            _status.value = _status.value.copy(lastError = "Missing authorization code")
            onResult(false, "Missing authorization code")
            return
        }
        if (!expectedState.isNullOrBlank() && returnedState != expectedState) {
            _status.value = _status.value.copy(lastError = "OAuth state mismatch")
            onResult(false, "OAuth state mismatch — please try again")
            return
        }

        val appCtx = context.applicationContext
        executor.execute {
            val result = postTokenRequest(
                mapOf(
                    "client_id" to clientId,
                    "grant_type" to "authorization_code",
                    "code" to code,
                    "redirect_uri" to SpotifyPkce.REDIRECT_URI,
                    "code_verifier" to verifier
                )
            )
            if (result != null) {
                saveTokens(appCtx, result)
                mainHandler.post {
                    _status.value = SpotifyAuthStatus(
                        clientId = clientId,
                        isConnected = true,
                        lastError = null
                    )
                    onResult(true, "Connected to Spotify!")
                }
            } else {
                mainHandler.post {
                    _status.value = _status.value.copy(
                        isConnected = false,
                        lastError = "Token exchange failed — check Client ID & Redirect URI"
                    )
                    onResult(false, "Token exchange failed — check your Client ID and Redirect URI (standbyclock://callback)")
                }
            }
        }
    }

    /**
     * Synchronously returns a valid access token (must be called on a background thread),
     * automatically refreshing via the saved refresh token when needed.
     */
    @Synchronized
    fun getValidAccessTokenBlocking(context: Context, forceRefresh: Boolean = false): String? {
        val p = prefs(context)
        val clientId = p.getString(KEY_CLIENT_ID, "").orEmpty()
        val access = p.getString(KEY_ACCESS_TOKEN, "").orEmpty()
        val refresh = p.getString(KEY_REFRESH_TOKEN, "").orEmpty()
        val expiresAt = p.getLong(KEY_EXPIRES_AT, 0L)

        if (clientId.isBlank()) return null

        val now = System.currentTimeMillis()
        if (!forceRefresh && access.isNotBlank() && now < expiresAt - 90_000L) {
            return access
        }
        if (refresh.isBlank()) {
            return access.takeIf { it.isNotBlank() }
        }

        val refreshed = postTokenRequest(
            mapOf(
                "client_id" to clientId,
                "grant_type" to "refresh_token",
                "refresh_token" to refresh
            )
        ) ?: return null

        saveTokens(context, refreshed, fallbackRefresh = refresh)
        return prefs(context).getString(KEY_ACCESS_TOKEN, null)
    }

    fun disconnect(context: Context) {
        val cid = getClientId(context)
        prefs(context).edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_EXPIRES_AT)
            .remove(KEY_PENDING_VERIFIER)
            .remove(KEY_PENDING_STATE)
            .apply()
        _status.value = SpotifyAuthStatus(clientId = cid, isConnected = false, lastError = null)
    }

    private fun saveTokens(context: Context, json: JSONObject, fallbackRefresh: String? = null) {
        val access = json.optString("access_token")
        val refresh = json.optString("refresh_token").ifBlank { fallbackRefresh.orEmpty() }
        val expiresInSec = json.optLong("expires_in", 3600L)
        val expiresAt = System.currentTimeMillis() + expiresInSec * 1000L
        prefs(context).edit()
            .putString(KEY_ACCESS_TOKEN, access)
            .putString(KEY_REFRESH_TOKEN, refresh)
            .putLong(KEY_EXPIRES_AT, expiresAt)
            .remove(KEY_PENDING_VERIFIER)
            .remove(KEY_PENDING_STATE)
            .apply()
    }

    private fun postTokenRequest(params: Map<String, String>): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            val body = params.entries.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }
            conn = (URL("https://accounts.spotify.com/api/token").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode in 200..299) {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                JSONObject(text)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_AUTH, Context.MODE_PRIVATE)
}
