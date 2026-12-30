package com.standbyclock.app.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import androidx.palette.graphics.Palette
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Fetches official album artwork for Spotify tracks via Spotify's keyless public oEmbed endpoint
 * (https://open.spotify.com/oembed) and extracts vibrant accent colors with AndroidX Palette.
 * Requires zero API keys, zero OAuth login, and zero sensitive Android permissions.
 */
object SpotifyArtworkFetcher {

    data class ArtworkResult(
        val bitmap: Bitmap,
        val primaryColor: Int,
        val secondaryColor: Int
    )

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<String, ArtworkResult>(16) {}
    @Volatile
    private var inFlightTrackId: String? = null

    fun fetchForTrack(trackId: String, onLoaded: (ArtworkResult) -> Unit) {
        if (trackId.isBlank()) return
        cache.get(trackId)?.let { cached ->
            if (!cached.bitmap.isRecycled) {
                mainHandler.post { onLoaded(cached) }
                return
            }
        }
        if (inFlightTrackId == trackId) return
        inFlightTrackId = trackId

        executor.execute {
            try {
                val oEmbedJson = httpGetString(MediaLogic.buildOEmbedUrl(trackId)) ?: return@execute
                val thumbnailUrl = JSONObject(oEmbedJson).optString("thumbnail_url")
                if (thumbnailUrl.isNullOrBlank()) return@execute

                val bitmap = httpGetBitmap(thumbnailUrl) ?: return@execute
                val palette = Palette.from(bitmap).maximumColorCount(12).generate()
                val primary = palette.getVibrantColor(
                    palette.getLightVibrantColor(
                        palette.getDominantColor(0xFF00DCFF.toInt())
                    )
                )
                val secondary = palette.getDarkVibrantColor(
                    palette.getMutedColor(0xFF0068FF.toInt())
                )
                val result = ArtworkResult(bitmap, primary, secondary)
                cache.put(trackId, result)
                mainHandler.post { onLoaded(result) }
            } catch (_: Exception) {
                // Offline or transient network error — fallback waveform art stays visible
            } finally {
                if (inFlightTrackId == trackId) {
                    inFlightTrackId = null
                }
            }
        }
    }

    private fun httpGetString(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpGetBitmap(urlStr: String): Bitmap? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                requestMethod = "GET"
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.use { BitmapFactory.decodeStream(it) }
            } else {
                null
            }
        } finally {
            conn?.disconnect()
        }
    }
}
