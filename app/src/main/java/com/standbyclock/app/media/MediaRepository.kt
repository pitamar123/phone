package com.standbyclock.app.media

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

interface MediaControlBridge {
    fun togglePlayPause()
    fun skipNext()
    fun skipPrevious()
}

object MediaRepository {
    private val _liveState = MutableStateFlow(NowPlayingState())
    private val _demoEnabled = MutableStateFlow(false)
    private val _state = MutableStateFlow(NowPlayingState())
    val nowPlaying: StateFlow<NowPlayingState> = _state.asStateFlow()
    val demoEnabled: StateFlow<Boolean> = _demoEnabled.asStateFlow()

    @Volatile
    private var controlBridge: MediaControlBridge? = null

    fun setControlBridge(bridge: MediaControlBridge?) {
        controlBridge = bridge
    }

    fun liveStateValue(): NowPlayingState = _liveState.value

    fun updateLiveState(state: NowPlayingState) {
        _liveState.value = state
        if (!_demoEnabled.value) {
            _state.value = state
        }
    }

    fun setDemoEnabled(enabled: Boolean) {
        _demoEnabled.value = enabled
        _state.value = if (enabled) {
            createDemoTrack(isPlaying = true)
        } else {
            _liveState.value
        }
    }

    fun togglePlayPause() {
        if (_demoEnabled.value) {
            val current = _state.value
            val now = SystemClock.elapsedRealtime()
            _state.value = current.copy(
                isPlaying = !current.isPlaying,
                positionMs = current.estimatedPositionMs(now),
                positionUpdateElapsedMs = now
            )
            return
        }
        controlBridge?.togglePlayPause()
    }

    fun skipNext() {
        if (_demoEnabled.value) {
            val nextTrack = if (_state.value.title == "R U Mine?") {
                createDemoTrack(
                    title = "Do I Wanna Know?",
                    artist = "Arctic Monkeys",
                    album = "AM",
                    durationMs = 272_000L,
                    positionMs = 64_000L,
                    isPlaying = true
                )
            } else {
                createDemoTrack(isPlaying = true)
            }
            _state.value = nextTrack
            return
        }
        controlBridge?.skipNext()
    }

    fun skipPrevious() {
        if (_demoEnabled.value) {
            _state.value = createDemoTrack(isPlaying = true)
            return
        }
        controlBridge?.skipPrevious()
    }

    private fun createDemoTrack(
        title: String = "R U Mine?",
        artist: String = "Arctic Monkeys",
        album: String = "AM",
        durationMs: Long = 201_000L,
        positionMs: Long = 74_000L,
        isPlaying: Boolean = true
    ): NowPlayingState {
        return NowPlayingState(
            isActive = true,
            isPlaying = isPlaying,
            isSpotify = true,
            isDemo = true,
            packageName = "com.spotify.music",
            title = title,
            artist = artist,
            album = album,
            albumArt = null,
            accentPrimary = 0xFF00DCFF.toInt(),
            accentSecondary = 0xFF1ED760.toInt(),
            durationMs = durationMs,
            positionMs = positionMs,
            positionUpdateElapsedMs = SystemClock.elapsedRealtime(),
            playbackSpeed = 1f
        )
    }
}
