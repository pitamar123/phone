package com.standbyclock.app.media

import android.graphics.Bitmap

data class NowPlayingState(
    val isActive: Boolean = false,
    val isPlaying: Boolean = false,
    val isSpotify: Boolean = false,
    val isDemo: Boolean = false,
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

data class MediaSessionCandidate(
    val id: String,
    val packageName: String,
    val isPlaying: Boolean,
    val hasMetadata: Boolean
)

object MediaLogic {
    val SPOTIFY_PACKAGES: Set<String> = setOf(
        "com.spotify.music",
        "com.spotify.lite",
        "com.spotify.tv.android"
    )

    fun isSpotifyPackage(packageName: String?): Boolean {
        return packageName != null && SPOTIFY_PACKAGES.contains(packageName)
    }

    /**
     * Picks the best active media session:
     * 1. Playing Spotify session
     * 2. Paused Spotify session with metadata
     * 3. Playing any other media session (unless spotifyOnly is true)
     * 4. Paused any other media session with metadata (unless spotifyOnly is true)
     */
    fun selectPreferredSession(
        candidates: List<MediaSessionCandidate>,
        spotifyOnly: Boolean
    ): MediaSessionCandidate? {
        val filtered = if (spotifyOnly) {
            candidates.filter { isSpotifyPackage(it.packageName) }
        } else {
            candidates
        }
        if (filtered.isEmpty()) return null

        return filtered.firstOrNull { isSpotifyPackage(it.packageName) && it.isPlaying }
            ?: filtered.firstOrNull { isSpotifyPackage(it.packageName) && it.hasMetadata }
            ?: filtered.firstOrNull { it.isPlaying }
            ?: filtered.firstOrNull { it.hasMetadata }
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
