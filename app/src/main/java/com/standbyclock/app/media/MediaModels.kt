package com.standbyclock.app.media

import android.graphics.Bitmap

data class NowPlayingState(
    val isActive: Boolean = false,
    val isPlaying: Boolean = false,
    val isSpotify: Boolean = false,
    val isDemo: Boolean = false,
    val trackId: String = "",
    val packageName: String = "",
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val albumArt: Bitmap? = null,
    val accentPrimary: Int? = null,
    val accentSecondary: Int? = null,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val positionUpdateElapsedMs: Long = 0L,
    val playbackSpeed: Float = 1f
) {
    fun estimatedPositionMs(nowElapsedMs: Long): Long {
        return MediaLogic.computeEstimatedPositionMs(
            positionMs = positionMs,
            durationMs = durationMs,
            isPlaying = isPlaying,
            playbackSpeed = playbackSpeed,
            lastUpdateElapsedMs = positionUpdateElapsedMs,
            nowElapsedMs = nowElapsedMs
        )
    }

    fun progressFraction(nowElapsedMs: Long): Float {
        if (durationMs <= 0L) return 0f
        return (estimatedPositionMs(nowElapsedMs).toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }
}

object MediaLogic {
    private val TRACK_URI_REGEX = Regex("""spotify:track:([A-Za-z0-9]{15,32})""")
    private val TRACK_URL_REGEX = Regex("""open\.spotify\.com/track/([A-Za-z0-9]{15,32})""")
    private val RAW_ID_REGEX = Regex("""^[A-Za-z0-9]{20,24}$""")

    fun extractSpotifyTrackId(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        TRACK_URI_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        TRACK_URL_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        if (RAW_ID_REGEX.matches(trimmed)) return trimmed
        return null
    }

    fun buildOEmbedUrl(trackId: String): String {
        return "https://open.spotify.com/oembed?url=https%3A%2F%2Fopen.spotify.com%2Ftrack%2F$trackId"
    }

    /**
     * Spotify broadcasts `length` in milliseconds in newer versions and seconds in older docs.
     * Values in 1..3600 (1 second to 60 minutes) are converted to milliseconds; larger values
     * are treated as milliseconds directly.
     */
    fun normalizeDurationMs(rawLength: Long): Long {
        if (rawLength <= 0L) return 0L
        return if (rawLength in 1L..3_600L) rawLength * 1000L else rawLength
    }

    fun computeEstimatedPositionMs(
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float,
        lastUpdateElapsedMs: Long,
        nowElapsedMs: Long
    ): Long {
        val base = positionMs.coerceAtLeast(0L)
        val estimated = if (isPlaying && lastUpdateElapsedMs > 0L && nowElapsedMs >= lastUpdateElapsedMs) {
            val delta = ((nowElapsedMs - lastUpdateElapsedMs) * playbackSpeed.coerceAtLeast(0f)).toLong()
            base + delta
        } else {
            base
        }
        return if (durationMs > 0L) estimated.coerceIn(0L, durationMs) else estimated
    }

    fun formatDuration(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return "%d:%02d".format(minutes, seconds)
    }
}
