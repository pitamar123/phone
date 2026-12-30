package com.standbyclock.app.media

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import androidx.core.content.ContextCompat

/**
 * Receives official Spotify Android broadcasts (`com.spotify.music.metadatachanged` and
 * `com.spotify.music.playbackstatechanged`) enabled via Spotify -> Settings -> Device Broadcast Status.
 * Works with ZERO sensitive Android permissions (no NotificationListenerService required).
 */
class SpotifyBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        SpotifyBroadcastManager.handleIntent(context.applicationContext, intent)
    }
}

object SpotifyBroadcastManager {

    const val ACTION_SPOTIFY_METADATA = "com.spotify.music.metadatachanged"
    const val ACTION_SPOTIFY_PLAYBACK = "com.spotify.music.playbackstatechanged"
    const val ACTION_SPOTIFY_LEGACY_META = "com.spotify.mobile.android.metadatachanged"
    const val ACTION_SPOTIFY_LEGACY_PLAYBACK = "com.spotify.mobile.android.playbackstatechanged"
    const val ACTION_ANDROID_META = "com.android.music.metachanged"
    const val ACTION_ANDROID_PLAYSTATE = "com.android.music.playstatechanged"

    private const val PREFS_TRACK = "standby_last_spotify_track"
    private var receiverRegistered = false
    private val dynamicReceiver = SpotifyBroadcastReceiver()

    fun register(context: Context) {
        val appCtx = context.applicationContext
        restoreCachedTrackIfRecent(appCtx)

        MediaRepository.setControlBridge(createAudioKeyControlBridge(appCtx))

        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_SPOTIFY_METADATA)
            addAction(ACTION_SPOTIFY_PLAYBACK)
            addAction(ACTION_SPOTIFY_LEGACY_META)
            addAction(ACTION_SPOTIFY_LEGACY_PLAYBACK)
            addAction(ACTION_ANDROID_META)
            addAction(ACTION_ANDROID_PLAYSTATE)
        }
        ContextCompat.registerReceiver(
            appCtx,
            dynamicReceiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )
        receiverRegistered = true
    }

    fun handleIntent(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val nowElapsed = SystemClock.elapsedRealtime()
        val current = MediaRepository.liveStateValue()

        when (action) {
            ACTION_SPOTIFY_METADATA, ACTION_SPOTIFY_LEGACY_META, ACTION_ANDROID_META -> {
                val rawId = intent.getStringExtra("id")
                val trackId = MediaLogic.extractSpotifyTrackId(rawId).orEmpty()
                val title = intent.getStringExtra("track").orEmpty()
                val artist = intent.getStringExtra("artist").orEmpty()
                val album = intent.getStringExtra("album").orEmpty()

                if (title.isBlank() && artist.isBlank()) return

                val rawLen = extractLongExtra(intent, "length", 0L)
                val durationMs = MediaLogic.normalizeDurationMs(rawLen)
                val isSpotify = action.startsWith("com.spotify") || trackId.isNotBlank()
                val keepArt = trackId.isNotBlank() && trackId == current.trackId

                val updated = current.copy(
                    isActive = true,
                    isPlaying = if (intent.hasExtra("playing")) {
                        intent.getBooleanExtra("playing", true)
                    } else {
                        true
                    },
                    isSpotify = isSpotify,
                    isDemo = false,
                    trackId = trackId,
                    packageName = if (isSpotify) "com.spotify.music" else "",
                    title = title,
                    artist = artist,
                    album = album,
                    albumArt = if (keepArt) current.albumArt else null,
                    accentPrimary = if (keepArt) current.accentPrimary else null,
                    accentSecondary = if (keepArt) current.accentSecondary else null,
                    durationMs = if (durationMs > 0L) durationMs else current.durationMs,
                    positionMs = 0L,
                    positionUpdateElapsedMs = nowElapsed,
                    playbackSpeed = 1f
                )
                MediaRepository.updateLiveState(updated)
                persistTrack(context, updated)

                if (trackId.isNotBlank() && !keepArt) {
                    loadArtworkForTrack(trackId)
                }
            }

            ACTION_SPOTIFY_PLAYBACK, ACTION_SPOTIFY_LEGACY_PLAYBACK, ACTION_ANDROID_PLAYSTATE -> {
                val playing = intent.getBooleanExtra("playing", false)
                val posMs = extractLongExtra(intent, "playbackPosition", current.estimatedPositionMs(nowElapsed))
                val updated = if (current.isActive) {
                    current.copy(
                        isPlaying = playing,
                        positionMs = posMs.coerceAtLeast(0L),
                        positionUpdateElapsedMs = nowElapsed
                    )
                } else {
                    current
                }
                if (updated.isActive) {
                    MediaRepository.updateLiveState(updated)
                    persistTrack(context, updated)
                }
            }
        }
    }

    private fun loadArtworkForTrack(trackId: String) {
        SpotifyArtworkFetcher.fetchForTrack(trackId) { result ->
            val live = MediaRepository.liveStateValue()
            if (live.trackId == trackId && live.isActive) {
                MediaRepository.updateLiveState(
                    live.copy(
                        albumArt = result.bitmap,
                        accentPrimary = result.primaryColor,
                        accentSecondary = result.secondaryColor
                    )
                )
            }
        }
    }

    private fun extractLongExtra(intent: Intent, key: String, fallback: Long): Long {
        val extras = intent.extras ?: return fallback
        @Suppress("DEPRECATION")
        return when (val v = extras.get(key)) {
            is Long -> v
            is Int -> v.toLong()
            is Double -> v.toLong()
            is Float -> v.toLong()
            is String -> v.toLongOrNull() ?: fallback
            else -> fallback
        }
    }

    private fun persistTrack(context: Context, state: NowPlayingState) {
        context.getSharedPreferences(PREFS_TRACK, Context.MODE_PRIVATE).edit()
            .putString("track_id", state.trackId)
            .putString("title", state.title)
            .putString("artist", state.artist)
            .putString("album", state.album)
            .putLong("duration", state.durationMs)
            .putLong("position", state.positionMs)
            .putBoolean("playing", state.isPlaying)
            .putBoolean("spotify", state.isSpotify)
            .putLong("saved_wall_ms", System.currentTimeMillis())
            .apply()
    }

    private fun restoreCachedTrackIfRecent(context: Context) {
        if (MediaRepository.liveStateValue().isActive) return
        val prefs = context.getSharedPreferences(PREFS_TRACK, Context.MODE_PRIVATE)
        val savedAt = prefs.getLong("saved_wall_ms", 0L)
        val ageMs = System.currentTimeMillis() - savedAt
        // Only restore if received within the last 2 hours
        if (savedAt <= 0L || ageMs !in 0L..(2 * 60 * 60 * 1000L)) return

        val title = prefs.getString("title", "").orEmpty()
        if (title.isBlank()) return
        val trackId = prefs.getString("track_id", "").orEmpty()
        val wasPlaying = prefs.getBoolean("playing", false)
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val isActuallyPlaying = wasPlaying && (audioManager?.isMusicActive == true)

        val restored = NowPlayingState(
            isActive = true,
            isPlaying = isActuallyPlaying,
            isSpotify = prefs.getBoolean("spotify", true),
            isDemo = false,
            trackId = trackId,
            packageName = "com.spotify.music",
            title = title,
            artist = prefs.getString("artist", "").orEmpty(),
            album = prefs.getString("album", "").orEmpty(),
            durationMs = prefs.getLong("duration", 0L),
            positionMs = prefs.getLong("position", 0L),
            positionUpdateElapsedMs = SystemClock.elapsedRealtime()
        )
        MediaRepository.updateLiveState(restored)
        if (trackId.isNotBlank()) {
            loadArtworkForTrack(trackId)
        }
    }

    private fun createAudioKeyControlBridge(context: Context): MediaControlBridge {
        return object : MediaControlBridge {
            override fun togglePlayPause() = sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            override fun skipNext() = sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
            override fun skipPrevious() = sendMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        }
    }

    private fun sendMediaKey(context: Context, keyCode: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }
}
