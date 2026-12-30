package com.standbyclock.app.media

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.palette.graphics.Palette
import com.standbyclock.app.data.StandByPreferences
import java.util.concurrent.Executors

/**
 * Listens to active Android MediaSessions via NotificationListenerService so Spotify
 * (and optionally any active media player) displays live track title, artist, album artwork,
 * progress, and playback controls with zero API keys or login required.
 */
class SpotifyMediaListenerService : NotificationListenerService() {

    private var mediaSessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val paletteExecutor = Executors.newSingleThreadExecutor()
    private var lastArtHash: Int = 0
    private var cachedPrimaryColor: Int? = null
    private var cachedSecondaryColor: Int? = null

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            mainHandler.post { handleControllersChanged(controllers.orEmpty()) }
        }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            mainHandler.post { publishCurrentControllerState() }
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            mainHandler.post { publishCurrentControllerState() }
        }

        override fun onSessionDestroyed() {
            mainHandler.post { refreshActiveSessions() }
        }
    }

    private val controlBridge = object : MediaControlBridge {
        override fun togglePlayPause() {
            val controller = activeController ?: return
            val state = controller.playbackState?.state
            if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                controller.transportControls.pause()
            } else {
                controller.transportControls.play()
            }
        }

        override fun skipNext() {
            activeController?.transportControls?.skipToNext()
        }

        override fun skipPrevious() {
            activeController?.transportControls?.skipToPrevious()
        }
    }

    override fun onCreate() {
        super.onCreate()
        StandByPreferences.init(this)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        MediaRepository.setControlBridge(controlBridge)
        try {
            val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            mediaSessionManager = manager
            val component = ComponentName(this, SpotifyMediaListenerService::class.java)
            manager.addOnActiveSessionsChangedListener(sessionsChangedListener, component)
            refreshActiveSessions()
        } catch (_: SecurityException) {
            // Permission may have been revoked mid-flight
        }
    }

    override fun onListenerDisconnected() {
        cleanupSessionListener()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        cleanupSessionListener()
        paletteExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (MediaLogic.isSpotifyPackage(sbn.packageName) ||
            sbn.notification.category == Notification.CATEGORY_TRANSPORT
        ) {
            mainHandler.post { refreshActiveSessions() }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (MediaLogic.isSpotifyPackage(sbn.packageName) ||
            sbn.packageName == activeController?.packageName
        ) {
            mainHandler.post { refreshActiveSessions() }
        }
    }

    private fun cleanupSessionListener() {
        try {
            activeController?.unregisterCallback(controllerCallback)
        } catch (_: Exception) {
        }
        activeController = null
        try {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        } catch (_: Exception) {
        }
        MediaRepository.setControlBridge(null)
    }

    private fun refreshActiveSessions() {
        val manager = mediaSessionManager ?: return
        try {
            val component = ComponentName(this, SpotifyMediaListenerService::class.java)
            val controllers = manager.getActiveSessions(component)
            handleControllersChanged(controllers)
        } catch (_: SecurityException) {
            MediaRepository.updateLiveState(NowPlayingState())
        }
    }

    private fun handleControllersChanged(controllers: List<MediaController>) {
        val spotifyOnly = StandByPreferences.config.value.spotifyOnly
        val candidateMap = LinkedHashMap<String, MediaController>()
        val candidates = controllers.mapIndexed { index, controller ->
            val id = "${controller.packageName}#$index"
            candidateMap[id] = controller
            val state = controller.playbackState?.state
            val playing = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING
            val title = controller.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)
            MediaSessionCandidate(
                id = id,
                packageName = controller.packageName.orEmpty(),
                isPlaying = playing,
                hasMetadata = !title.isNullOrBlank()
            )
        }

        val chosen = MediaLogic.selectPreferredSession(candidates, spotifyOnly)
        val chosenController = chosen?.let { candidateMap[it.id] }

        if (activeController?.sessionToken != chosenController?.sessionToken) {
            try {
                activeController?.unregisterCallback(controllerCallback)
            } catch (_: Exception) {
            }
            activeController = chosenController
            try {
                activeController?.registerCallback(controllerCallback, mainHandler)
            } catch (_: Exception) {
            }
        }

        publishCurrentControllerState()
    }

    private fun publishCurrentControllerState() {
        val controller = activeController
        if (controller == null) {
            MediaRepository.updateLiveState(NowPlayingState())
            return
        }

        val metadata = controller.metadata
        val playback = controller.playbackState
        val title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: ""
        val album = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
        val duration = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L

        val stateCode = playback?.state ?: PlaybackState.STATE_NONE
        val isPlaying = stateCode == PlaybackState.STATE_PLAYING ||
            stateCode == PlaybackState.STATE_BUFFERING
        val isActive = title.isNotBlank() &&
            stateCode != PlaybackState.STATE_STOPPED &&
            stateCode != PlaybackState.STATE_NONE

        if (!isActive) {
            MediaRepository.updateLiveState(NowPlayingState())
            return
        }

        val artBitmap = extractAlbumArt(metadata, controller.packageName)
        val artHash = computeBitmapSignature(artBitmap)

        val currentState = NowPlayingState(
            isActive = true,
            isPlaying = isPlaying,
            isSpotify = MediaLogic.isSpotifyPackage(controller.packageName),
            isDemo = false,
            packageName = controller.packageName.orEmpty(),
            title = title,
            artist = artist,
            album = album,
            albumArt = artBitmap,
            accentPrimary = if (artHash == lastArtHash) cachedPrimaryColor else null,
            accentSecondary = if (artHash == lastArtHash) cachedSecondaryColor else null,
            durationMs = duration,
            positionMs = playback?.position ?: 0L,
            positionUpdateElapsedMs = playback?.lastPositionUpdateTime ?: 0L,
            playbackSpeed = playback?.playbackSpeed ?: 1f
        )

        MediaRepository.updateLiveState(currentState)

        if (artBitmap != null && artHash != lastArtHash) {
            lastArtHash = artHash
            extractPaletteAsync(artBitmap, artHash)
        } else if (artBitmap == null) {
            lastArtHash = 0
            cachedPrimaryColor = null
            cachedSecondaryColor = null
        }
    }

    private fun extractAlbumArt(metadata: MediaMetadata?, packageName: String?): Bitmap? {
        val fromMeta = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: metadata?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (fromMeta != null && !fromMeta.isRecycled) return fromMeta

        // Fallback: check active notification's large icon for this media package
        if (packageName.isNullOrBlank()) return null
        return try {
            val matching = activeNotifications?.firstOrNull { it.packageName == packageName }
            val largeIcon: Icon? = matching?.notification?.getLargeIcon()
            val drawable = largeIcon?.loadDrawable(this) ?: return null
            if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
                drawable.bitmap
            } else {
                val w = drawable.intrinsicWidth.coerceIn(64, 512)
                val h = drawable.intrinsicHeight.coerceIn(64, 512)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                drawable.setBounds(0, 0, w, h)
                drawable.draw(c)
                bmp
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun computeBitmapSignature(bitmap: Bitmap?): Int {
        if (bitmap == null || bitmap.isRecycled) return 0
        val w = bitmap.width
        val h = bitmap.height
        val center = if (w > 2 && h > 2) bitmap.getPixel(w / 2, h / 2) else 0
        val corner = if (w > 2 && h > 2) bitmap.getPixel(w / 4, h / 4) else 0
        return (w * 31 + h) * 31 + center * 17 + corner
    }

    private fun extractPaletteAsync(bitmap: Bitmap, expectedHash: Int) {
        if (bitmap.isRecycled) return
        val copy = try {
            bitmap.copy(Bitmap.Config.ARGB_8888, false)
        } catch (_: Exception) {
            return
        }
        paletteExecutor.execute {
            try {
                val palette = Palette.from(copy).maximumColorCount(12).generate()
                val primary = palette.getVibrantColor(
                    palette.getLightVibrantColor(
                        palette.getDominantColor(0xFF00DCFF.toInt())
                    )
                )
                val secondary = palette.getDarkVibrantColor(
                    palette.getMutedColor(0xFF0068FF.toInt())
                )
                copy.recycle()
                mainHandler.post {
                    if (lastArtHash == expectedHash) {
                        cachedPrimaryColor = primary
                        cachedSecondaryColor = secondary
                        val live = MediaRepository.nowPlaying.value
                        if (!live.isDemo && live.isActive) {
                            MediaRepository.updateLiveState(
                                live.copy(
                                    accentPrimary = primary,
                                    accentSecondary = secondary
                                )
                            )
                        }
                    }
                }
            } catch (_: Exception) {
                if (!copy.isRecycled) copy.recycle()
            }
        }
    }

    companion object {
        fun isNotificationAccessEnabled(context: Context): Boolean {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ) ?: return false
            val target = ComponentName(context, SpotifyMediaListenerService::class.java).flattenToString()
            return flat.split(":").any {
                it.equals(target, ignoreCase = true) ||
                    it.contains(context.packageName, ignoreCase = true)
            }
        }
    }
}
