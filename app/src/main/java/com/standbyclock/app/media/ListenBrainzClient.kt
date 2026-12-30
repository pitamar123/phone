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
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

object ListenBrainzParser {
    data class ParsedListen(
        val title: String,
        val artist: String,
        val album: String,
        val spotifyTrackId: String,
        val caaReleaseMbid: String,
        val caaId: Long,
        val durationMs: Long,
        val isPlayingNow: Boolean
    )

    fun parseResponse(jsonText: String, playingNowEndpoint: Boolean): ParsedListen? {
        if (jsonText.isBlank()) return null
        val root = JSONObject(jsonText)
        val payload = root.optJSONObject("payload") ?: return null
        val listens = payload.optJSONArray("listens") ?: return null
        if (listens.length() == 0) return null
        val first = listens.optJSONObject(0) ?: return null
        val meta = first.optJSONObject("track_metadata") ?: return null

        val title = meta.optString("track_name").orEmpty()
        val artist = meta.optString("artist_name").orEmpty()
        if (title.isBlank()) return null
        val album = meta.optString("release_name").orEmpty()

        val addInfo = meta.optJSONObject("additional_info")
        val rawSpotify = addInfo?.optString("spotify_id").orEmpty()
            .ifBlank { addInfo?.optString("origin_url").orEmpty() }
            .ifBlank { addInfo?.optString("spotify_track_uri").orEmpty() }
        val spotifyId = MediaLogic.extractSpotifyTrackId(rawSpotify).orEmpty()

        val durMs = addInfo?.optLong("duration_ms", 0L)?.takeIf { it > 0L }
            ?: addInfo?.optLong("duration", 0L)?.let { MediaLogic.normalizeDurationMs(it) }
            ?: 0L

        val mbidMap = meta.optJSONObject("mbid_mapping")
        val caaReleaseMbid = mbidMap?.optString("caa_release_mbid").orEmpty()
            .ifBlank { mbidMap?.optString("release_mbid").orEmpty() }
        val caaId = mbidMap?.optLong("caa_id", 0L) ?: 0L

        val isPlaying = playingNowEndpoint &&
            (payload.optBoolean("playing_now", false) || first.optBoolean("playing_now", false))

        return ParsedListen(
            title = title,
            artist = artist,
            album = album,
            spotifyTrackId = spotifyId,
            caaReleaseMbid = caaReleaseMbid,
            caaId = caaId,
            durationMs = durMs,
            isPlayingNow = isPlaying
        )
    }

    fun buildPlayingNowUrl(username: String): String {
        val enc = URLEncoder.encode(username.trim(), "UTF-8")
        return "https://api.listenbrainz.org/1/user/$enc/playing-now"
    }

    fun buildRecentListensUrl(username: String): String {
        val enc = URLEncoder.encode(username.trim(), "UTF-8")
        return "https://api.listenbrainz.org/1/user/$enc/listens?count=1"
    }
}

/**
 * 100% Free, keyless Spotify sync via ListenBrainz (no Spotify Premium, no API key needed!).
 * Users link Spotify once at https://listenbrainz.org/settings/music-services/details/
 * and simply enter their ListenBrainz username here.
 *
 * Polls `/playing-now` and falls back to `/listens?count=1` so the card ALWAYS shows
 * either the currently playing song (from Brave / PC / phone / any device) or the last song played.
 * Fetches high-res album artwork via Spotify oEmbed -> Cover Art Archive -> iTunes Search fallback.
 */
object ListenBrainzClient {

    private const val PREFS_LB = "standby_listenbrainz"
    private const val KEY_USERNAME = "username"
    private const val POLL_INTERVAL_SEC = 5L

    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeObservers = AtomicInteger(0)
    private var pollTask: ScheduledFuture<*>? = null
    private var appContext: Context? = null

    private val _username = MutableStateFlow("")
    val username: StateFlow<String> = _username.asStateFlow()

    private val _syncStatus = MutableStateFlow(SpotifySyncStatus())
    val syncStatus: StateFlow<SpotifySyncStatus> = _syncStatus.asStateFlow()

    private data class CachedArt(val bitmap: Bitmap, val primary: Int, val secondary: Int)
    private val artCache = object : LruCache<String, CachedArt>(24) {}

    fun init(context: Context) {
        appContext = context.applicationContext
        val saved = prefs(context).getString(KEY_USERNAME, "").orEmpty().trim()
        _username.value = saved
    }

    fun setUsername(context: Context, rawUsername: String) {
        val cleaned = rawUsername.trim()
            .removePrefix("https://listenbrainz.org/user/")
            .removePrefix("http://listenbrainz.org/user/")
            .trim('/')
        appContext = context.applicationContext
        prefs(context).edit().putString(KEY_USERNAME, cleaned).apply()
        _username.value = cleaned
        if (cleaned.isNotBlank()) {
            _syncStatus.value = SpotifySyncStatus("Connecting to ListenBrainz ($cleaned)…", isError = false)
            triggerImmediateRefresh()
        } else {
            _syncStatus.value = SpotifySyncStatus()
        }
    }

    fun isConfigured(context: Context): Boolean {
        val u = _username.value.ifBlank {
            prefs(context).getString(KEY_USERNAME, "").orEmpty().trim()
        }
        return u.isNotBlank()
    }

    fun startPolling(context: Context) {
        init(context)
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
            _syncStatus.value = SpotifySyncStatus("ListenBrainz error: ${t.message}", isError = true)
        }
    }

    private fun pollOnce(context: Context) {
        val user = prefs(context).getString(KEY_USERNAME, "").orEmpty().trim()
        if (user.isBlank()) {
            _syncStatus.value = SpotifySyncStatus()
            return
        }

        val nowElapsed = SystemClock.elapsedRealtime()
        var parsed: ListenBrainzParser.ParsedListen? = null

        // 1. Check currently playing track
        val playingResp = httpGet(ListenBrainzParser.buildPlayingNowUrl(user))
        if (playingResp == null) {
            _syncStatus.value = SpotifySyncStatus("No internet connection — retrying…", isError = true)
            return
        }
        if (playingResp.first == 404) {
            _syncStatus.value = SpotifySyncStatus("User \"$user\" not found on ListenBrainz", isError = true)
            return
        }
        if (playingResp.first == 200) {
            parsed = ListenBrainzParser.parseResponse(playingResp.second, playingNowEndpoint = true)
        }

        // 2. Fallback to the last played track
        if (parsed == null) {
            val recentResp = httpGet(ListenBrainzParser.buildRecentListensUrl(user))
            if (recentResp != null && recentResp.first == 200) {
                parsed = ListenBrainzParser.parseResponse(recentResp.second, playingNowEndpoint = false)
            } else if (recentResp != null && recentResp.first == 404) {
                _syncStatus.value = SpotifySyncStatus("User \"$user\" not found on ListenBrainz", isError = true)
                return
            }
        }

        if (parsed == null) {
            _syncStatus.value = SpotifySyncStatus(
                "No Spotify listens yet on \"$user\" — link Spotify in ListenBrainz Settings & play a song",
                isError = false
            )
            return
        }

        val artKey = parsed.spotifyTrackId.ifBlank { "${parsed.artist}|${parsed.title}".lowercase() }
        val art = fetchArtworkWithFallback(artKey, parsed)

        val currentLive = MediaRepository.liveStateValue()
        val sameSongPlaying = currentLive.title == parsed.title &&
            currentLive.artist == parsed.artist &&
            currentLive.isPlaying && parsed.isPlayingNow

        val state = NowPlayingState(
            isActive = true,
            isPlaying = parsed.isPlayingNow,
            isLastPlayed = !parsed.isPlayingNow,
            isSpotify = true,
            isDemo = false,
            isConnectedToSpotifyApi = true,
            deviceName = "",
            trackId = parsed.spotifyTrackId,
            packageName = "listenbrainz",
            title = parsed.title,
            artist = parsed.artist,
            album = parsed.album,
            artworkUrl = artKey,
            albumArt = art?.bitmap,
            accentPrimary = art?.primary,
            accentSecondary = art?.secondary,
            durationMs = parsed.durationMs,
            positionMs = if (sameSongPlaying) currentLive.estimatedPositionMs(nowElapsed) else 0L,
            positionUpdateElapsedMs = nowElapsed,
            playbackSpeed = 1f
        )

        _syncStatus.value = SpotifySyncStatus(
            if (parsed.isPlayingNow) "Live via ListenBrainz: ${parsed.title}"
            else "Last played via ListenBrainz: ${parsed.title}",
            isError = false
        )

        mainHandler.post {
            MediaRepository.updateLiveState(state)
        }
    }

    private fun fetchArtworkWithFallback(
        cacheKey: String,
        track: ListenBrainzParser.ParsedListen
    ): CachedArt? {
        artCache.get(cacheKey)?.let { cached ->
            if (!cached.bitmap.isRecycled) return cached
        }

        // Tier 1: Official Spotify oEmbed (if Spotify track ID is available)
        if (track.spotifyTrackId.isNotBlank()) {
            val oEmbed = httpGet(MediaLogic.buildOEmbedUrl(track.spotifyTrackId))
            if (oEmbed != null && oEmbed.first == 200) {
                val thumbUrl = try {
                    JSONObject(oEmbed.second).optString("thumbnail_url")
                } catch (_: Exception) {
                    ""
                }
                if (thumbUrl.isNotBlank()) {
                    downloadAndCacheArt(cacheKey, thumbUrl)?.let { return it }
                }
            }
        }

        // Tier 2: MusicBrainz Cover Art Archive (if ListenBrainz resolved caa_release_mbid)
        if (track.caaReleaseMbid.isNotBlank() && track.caaId > 0L) {
            val caaUrl = "https://coverartarchive.org/release/${track.caaReleaseMbid}/${track.caaId}-500.jpg"
            downloadAndCacheArt(cacheKey, caaUrl)?.let { return it }
        }

        // Tier 3: Free keyless iTunes Search API (600x600 official album artwork)
        val query = URLEncoder.encode("${track.artist} ${track.title}".trim(), "UTF-8")
        val itunesResp = httpGet("https://itunes.apple.com/search?term=$query&entity=song&limit=1")
        if (itunesResp != null && itunesResp.first == 200) {
            val artUrl = try {
                val results = JSONObject(itunesResp.second).optJSONArray("results")
                val raw = results?.optJSONObject(0)?.optString("artworkUrl100").orEmpty()
                raw.replace("100x100bb", "600x600bb")
            } catch (_: Exception) {
                ""
            }
            if (artUrl.isNotBlank()) {
                downloadAndCacheArt(cacheKey, artUrl)?.let { return it }
            }
        }

        return null
    }

    private fun downloadAndCacheArt(cacheKey: String, imageUrl: String): CachedArt? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(imageUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                instanceFollowRedirects = true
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
                CachedArt(bmp, primary, secondary).also { artCache.put(cacheKey, it) }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpGet(urlStr: String): Pair<Int, String>? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 7000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "StandByClockAndroid/1.3.0")
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            code to body
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_LB, Context.MODE_PRIVATE)
}
