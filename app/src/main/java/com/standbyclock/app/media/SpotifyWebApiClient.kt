package com.standbyclock.app.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import androidx.palette.graphics.Palette
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure JSON parser for Spotify Web API `/v1/me/player`, `/v1/me/player/currently-playing`,
 * and `/v1/me/player/recently-played`.
 */
object SpotifyApiParser {
    data class ParsedTrack(
        val trackId: String,
        val title: String,
        val artist: String,
        val album: String,
        val artworkUrl: String,
        val durationMs: Long,
        val positionMs: Long,
        val isPlaying: Boolean,
        val isLastPlayed: Boolean,
        val deviceName: String
    )

    fun parsePlayerResponse(jsonText: String): ParsedTrack? {
        if (jsonText.isBlank()) return null
        val root = JSONObject(jsonText)
        val item = root.optJSONObject("item") ?: return null
        val isPlaying = root.optBoolean("is_playing", false)
        val progressMs = root.optLong("progress_ms", 0L)
        val deviceName = root.optJSONObject("device")?.optString("name").orEmpty()
        return parseItemObject(
            item = item,
            positionMs = progressMs,
            isPlaying = isPlaying,
            isLastPlayed = false,
            deviceName = deviceName
        )
    }

    fun parseRecentlyPlayedResponse(jsonText: String): ParsedTrack? {
        if (jsonText.isBlank()) return null
        val root = JSONObject(jsonText)
        val items = root.optJSONArray("items") ?: return null
        if (items.length() == 0) return null
        val first = items.optJSONObject(0) ?: return null
        val track = first.optJSONObject("track") ?: return null
        return parseItemObject(
            item = track,
            positionMs = 0L,
            isPlaying = false,
            isLastPlayed = true,
            deviceName = ""
        )
    }

    fun extractErrorMessage(body: String): String {
        if (body.isBlank()) return ""
        return try {
            val obj = JSONObject(body)
            val errObj = obj.optJSONObject("error")
            errObj?.optString("message")
                ?: obj.optString("error_description")
                ?: body.take(80)
        } catch (_: Exception) {
            body.trim().take(80)
        }
    }

    private fun parseItemObject(
        item: JSONObject,
        positionMs: Long,
        isPlaying: Boolean,
        isLastPlayed: Boolean,
        deviceName: String
    ): ParsedTrack? {
        val title = item.optString("name").orEmpty()
        if (title.isBlank()) return null

        val trackId = item.optString("id").orEmpty()
        val durationMs = item.optLong("duration_ms", 0L)

        val artistsArr = item.optJSONArray("artists")
        val artist = if (artistsArr != null && artistsArr.length() > 0) {
            (0 until artistsArr.length())
                .mapNotNull { artistsArr.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotBlank() } }
                .joinToString(", ")
        } else {
            item.optJSONObject("show")?.optString("publisher").orEmpty()
        }

        val albumObj = item.optJSONObject("album")
        val albumName = albumObj?.optString("name")
            ?: item.optJSONObject("show")?.optString("name")
            ?: ""

        val imagesArr = albumObj?.optJSONArray("images") ?: item.optJSONArray("images")
        val artworkUrl = if (imagesArr != null && imagesArr.length() > 0) {
            imagesArr.optJSONObject(0)?.optString("url").orEmpty()
        } else {
            ""
        }

        return ParsedTrack(
            trackId = trackId,
            title = title,
            artist = artist,
            album = albumName,
            artworkUrl = artworkUrl,
            durationMs = durationMs,
            positionMs = positionMs,
            isPlaying = isPlaying,
            isLastPlayed = isLastPlayed,
            deviceName = deviceName
        )
    }
}

data class SpotifySyncStatus(
    val message: String = "",
    val isError: Boolean = false
)

/**
 * Polls Spotify Web API across ALL devices (Brave browser, PC, phone, smart speakers):
 * 1. `/v1/me/player`
 * 2. `/v1/me/player/currently-playing`
 * 3. `/v1/me/player/recently-played?limit=1` (always shows the last song played!)
 * Never dies on exceptions, retries once on 401 token expiry, and surfaces clear status/error messages.
 */
object SpotifyWebApiClient {

    private const val PREFS_LAST = "standby_last_api_track"
    private const val POLL_INTERVAL_SEC = 4L

    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeObservers = AtomicInteger(0)
    private var pollTask: ScheduledFuture<*>? = null
    private var appContext: Context? = null

    private val _syncStatus = MutableStateFlow(SpotifySyncStatus())
    val syncStatus: StateFlow<SpotifySyncStatus> = _syncStatus.asStateFlow()

    private data class CachedArt(val bitmap: Bitmap, val primary: Int, val secondary: Int)
    private val artCache = object : LruCache<String, CachedArt>(20) {}

    fun startPolling(context: Context) {
        appContext = context.applicationContext
        SpotifyAuthManager.init(appCtx())
        restoreCachedTrack(appCtx())

        if (SpotifyAuthManager.isConnected(appCtx())) {
            MediaRepository.setControlBridge(webApiControlBridge)
        }

        if (activeObservers.incrementAndGet() == 1) {
            schedulePolling()
        } else {
            triggerImmediateRefresh()
        }
    }

    fun stopPolling() {
        val remaining = activeObservers.decrementAndGet().coerceAtLeast(0)
        if (remaining == 0) {
            pollTask?.cancel(false)
            pollTask = null
        }
    }

    fun triggerImmediateRefresh() {
        val ctx = appContext ?: return
        scheduler.execute { pollOnceSafe(ctx) }
    }

    private fun appCtx(): Context = appContext!!

    private fun schedulePolling() {
        pollTask?.cancel(false)
        val ctx = appContext ?: return
        pollTask = scheduler.scheduleWithFixedDelay(
            { pollOnceSafe(ctx) },
            0L,
            POLL_INTERVAL_SEC,
            TimeUnit.SECONDS
        )
    }

    private fun pollOnceSafe(context: Context) {
        try {
            pollOnce(context)
        } catch (t: Throwable) {
            publishStatus("Sync error: ${t.message ?: t.javaClass.simpleName}", isError = true)
        }
    }

    private fun pollOnce(context: Context) {
        if (!SpotifyAuthManager.isConnected(context)) {
            publishStatus("", isError = false)
            return
        }
        MediaRepository.setControlBridge(webApiControlBridge)

        var token = SpotifyAuthManager.getValidAccessTokenBlocking(context)
        if (token.isNullOrBlank()) {
            publishStatus("Session expired — tap to Reconnect Spotify", isError = true)
            return
        }

        val nowElapsed = SystemClock.elapsedRealtime()

        // 1. Check /v1/me/player (includes device name & live playback)
        var playerResp = apiGet("https://api.spotify.com/v1/me/player?additional_types=track,episode", token)
        if (playerResp?.first == 401) {
            val refreshed = SpotifyAuthManager.getValidAccessTokenBlocking(context, forceRefresh = true)
            if (!refreshed.isNullOrBlank()) {
                token = refreshed
                playerResp = apiGet("https://api.spotify.com/v1/me/player?additional_types=track,episode", token)
            }
        }

        var parsed: SpotifyApiParser.ParsedTrack? = null
        var lastErrorStatus: Pair<Int, String>? = null

        if (playerResp != null) {
            if (playerResp.first == 200 && playerResp.second.isNotBlank()) {
                parsed = SpotifyApiParser.parsePlayerResponse(playerResp.second)
            } else if (playerResp.first >= 400) {
                lastErrorStatus = playerResp.first to SpotifyApiParser.extractErrorMessage(playerResp.second)
            }
        }

        // 2. Try dedicated /v1/me/player/currently-playing endpoint
        if (parsed == null) {
            val currentResp = apiGet(
                "https://api.spotify.com/v1/me/player/currently-playing?additional_types=track,episode",
                token
            )
            if (currentResp != null) {
                if (currentResp.first == 200 && currentResp.second.isNotBlank()) {
                    parsed = SpotifyApiParser.parsePlayerResponse(currentResp.second)
                } else if (currentResp.first >= 400) {
                    lastErrorStatus = currentResp.first to SpotifyApiParser.extractErrorMessage(currentResp.second)
                }
            }
        }

        // 3. Fallback to /v1/me/player/recently-played?limit=1 for the LAST played song
        if (parsed == null) {
            val recentResp = apiGet("https://api.spotify.com/v1/me/player/recently-played?limit=1", token)
            if (recentResp != null) {
                if (recentResp.first == 200 && recentResp.second.isNotBlank()) {
                    parsed = SpotifyApiParser.parseRecentlyPlayedResponse(recentResp.second)
                } else if (recentResp.first >= 400) {
                    lastErrorStatus = recentResp.first to SpotifyApiParser.extractErrorMessage(recentResp.second)
                }
            }
        }

        if (parsed == null) {
            val msg = when {
                playerResp == null -> "No internet connection — retrying…"
                lastErrorStatus?.first == 403 -> {
                    val detail = lastErrorStatus.second.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    "Spotify 403$detail — Add your email in Dashboard → User Management & ensure Spotify Premium"
                }
                lastErrorStatus?.first == 401 -> "Spotify 401 — Tap to Reconnect Spotify"
                lastErrorStatus?.first == 429 -> "Spotify rate limit (429) — retrying shortly…"
                lastErrorStatus != null -> "Spotify HTTP ${lastErrorStatus.first}: ${lastErrorStatus.second}"
                else -> "No recent Spotify song yet — play a song in Brave"
            }
            publishStatus(msg, isError = lastErrorStatus != null)
            return
        }

        val artResult = if (parsed.artworkUrl.isNotBlank()) {
            loadOrCacheArtwork(parsed.artworkUrl)
        } else {
            null
        }

        val state = NowPlayingState(
            isActive = true,
            isPlaying = parsed.isPlaying,
            isLastPlayed = parsed.isLastPlayed,
            isSpotify = true,
            isDemo = false,
            isConnectedToSpotifyApi = true,
            deviceName = parsed.deviceName,
            trackId = parsed.trackId,
            packageName = "spotify.web.api",
            title = parsed.title,
            artist = parsed.artist,
            album = parsed.album,
            artworkUrl = parsed.artworkUrl,
            albumArt = artResult?.bitmap,
            accentPrimary = artResult?.primary,
            accentSecondary = artResult?.secondary,
            durationMs = parsed.durationMs,
            positionMs = parsed.positionMs,
            positionUpdateElapsedMs = nowElapsed,
            playbackSpeed = 1f
        )

        persistTrack(context, parsed)
        publishStatus(
            if (parsed.isPlaying) "Live: ${parsed.title}" else "Last played: ${parsed.title}",
            isError = false
        )
        mainHandler.post {
            MediaRepository.updateLiveState(state)
        }
    }

    private fun publishStatus(message: String, isError: Boolean) {
        _syncStatus.value = SpotifySyncStatus(message = message, isError = isError)
    }

    private val webApiControlBridge = object : MediaControlBridge {
        override fun togglePlayPause() {
            val ctx = appContext ?: return
            val currentlyPlaying = MediaRepository.liveStateValue().isPlaying
            scheduler.execute {
                val token = SpotifyAuthManager.getValidAccessTokenBlocking(ctx) ?: return@execute
                val endpoint = if (currentlyPlaying) {
                    "https://api.spotify.com/v1/me/player/pause"
                } else {
                    "https://api.spotify.com/v1/me/player/play"
                }
                apiCommand("PUT", endpoint, token)
                Thread.sleep(350L)
                pollOnceSafe(ctx)
            }
        }

        override fun skipNext() {
            val ctx = appContext ?: return
            scheduler.execute {
                val token = SpotifyAuthManager.getValidAccessTokenBlocking(ctx) ?: return@execute
                apiCommand("POST", "https://api.spotify.com/v1/me/player/next", token)
                Thread.sleep(450L)
                pollOnceSafe(ctx)
            }
        }

        override fun skipPrevious() {
            val ctx = appContext ?: return
            scheduler.execute {
                val token = SpotifyAuthManager.getValidAccessTokenBlocking(ctx) ?: return@execute
                apiCommand("POST", "https://api.spotify.com/v1/me/player/previous", token)
                Thread.sleep(450L)
                pollOnceSafe(ctx)
            }
        }
    }

    private fun loadOrCacheArtwork(urlStr: String): CachedArt? {
        artCache.get(urlStr)?.let { cached ->
            if (!cached.bitmap.isRecycled) return cached
        }
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                requestMethod = "GET"
            }
            if (conn.responseCode in 200..299) {
                val bmp = conn.inputStream.use { BitmapFactory.decodeStream(it) } ?: return null
                val palette = Palette.from(bmp).maximumColorCount(12).generate()
                val primary = palette.getVibrantColor(
                    palette.getLightVibrantColor(
                        palette.getDominantColor(0xFF00DCFF.toInt())
                    )
                )
                val secondary = palette.getDarkVibrantColor(
                    palette.getMutedColor(0xFF0068FF.toInt())
                )
                CachedArt(bmp, primary, secondary).also { artCache.put(urlStr, it) }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun apiGet(urlStr: String, token: String): Pair<Int, String>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                requestMethod = "GET"
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = if (code != 204 && stream != null) {
                stream.bufferedReader().use { it.readText() }
            } else {
                ""
            }
            code to body
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun apiCommand(method: String, urlStr: String, token: String): Int {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                requestMethod = method
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Length", "0")
                doOutput = true
            }
            conn.outputStream.use { /* empty body */ }
            conn.responseCode
        } catch (_: Exception) {
            -1
        } finally {
            conn?.disconnect()
        }
    }

    private fun persistTrack(context: Context, track: SpotifyApiParser.ParsedTrack) {
        context.getSharedPreferences(PREFS_LAST, Context.MODE_PRIVATE).edit()
            .putString("track_id", track.trackId)
            .putString("title", track.title)
            .putString("artist", track.artist)
            .putString("album", track.album)
            .putString("artwork_url", track.artworkUrl)
            .putLong("duration", track.durationMs)
            .apply()
    }

    private fun restoreCachedTrack(context: Context) {
        if (MediaRepository.liveStateValue().isActive) return
        val prefs = context.getSharedPreferences(PREFS_LAST, Context.MODE_PRIVATE)
        val title = prefs.getString("title", "").orEmpty()
        if (title.isBlank()) return
        val artUrl = prefs.getString("artwork_url", "").orEmpty()
        val cachedState = NowPlayingState(
            isActive = true,
            isPlaying = false,
            isLastPlayed = true,
            isSpotify = true,
            isConnectedToSpotifyApi = SpotifyAuthManager.isConnected(context),
            trackId = prefs.getString("track_id", "").orEmpty(),
            title = title,
            artist = prefs.getString("artist", "").orEmpty(),
            album = prefs.getString("album", "").orEmpty(),
            artworkUrl = artUrl,
            durationMs = prefs.getLong("duration", 0L)
        )
        MediaRepository.updateLiveState(cachedState)
        if (artUrl.isNotBlank()) {
            scheduler.execute {
                val art = loadOrCacheArtwork(artUrl) ?: return@execute
                mainHandler.post {
                    val live = MediaRepository.liveStateValue()
                    if (live.artworkUrl == artUrl && live.albumArt == null) {
                        MediaRepository.updateLiveState(
                            live.copy(
                                albumArt = art.bitmap,
                                accentPrimary = art.primary,
                                accentSecondary = art.secondary
                            )
                        )
                    }
                }
            }
        }
    }
}
