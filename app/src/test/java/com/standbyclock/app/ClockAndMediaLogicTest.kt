package com.standbyclock.app

import com.standbyclock.app.media.MediaLogic
import com.standbyclock.app.media.MediaSessionCandidate
import com.standbyclock.app.model.ClockFormatter
import com.standbyclock.app.model.ClockTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ClockAndMediaLogicTest {

    @Test
    fun formatTime_12HourHandlesMidnightNoonAndAfternoon() {
        val midnight = ClockFormatter.formatTime(0, 5, use24Hour = false)
        assertEquals("12", midnight.hourText)
        assertEquals("05", midnight.minuteText)
        assertEquals("AM", midnight.amPm)

        val noon = ClockFormatter.formatTime(12, 0, use24Hour = false)
        assertEquals("12", noon.hourText)
        assertEquals("00", noon.minuteText)
        assertEquals("PM", noon.amPm)

        val afternoon = ClockFormatter.formatTime(15, 25, use24Hour = false)
        assertEquals("3", afternoon.hourText)
        assertEquals("25", afternoon.minuteText)
        assertEquals("PM", afternoon.amPm)
    }

    @Test
    fun formatTime_24HourPadsHoursAndMinutes() {
        val morning = ClockFormatter.formatTime(8, 3, use24Hour = true)
        assertEquals("08", morning.hourText)
        assertEquals("03", morning.minuteText)
        assertEquals("", morning.amPm)
        assertEquals("8:00 AM", ClockFormatter.formatAlarmTime(8, 0, use24Hour = false))
        assertEquals("08:00", ClockFormatter.formatAlarmTime(8, 0, use24Hour = true))
    }

    @Test
    fun resolvePalette_usesAlbumColorsWhenAdaptiveThemeSelected() {
        val palette = ClockFormatter.resolvePalette(
            theme = ClockTheme.ALBUM_ADAPTIVE,
            albumPrimary = 0xFF11AA22.toInt(),
            albumSecondary = 0xFF334455.toInt()
        )
        assertEquals(0xFF11AA22.toInt(), palette.digitColors[0])
        assertEquals(0xFF334455.toInt(), palette.digitColors[1])

        val fallback = ClockFormatter.resolvePalette(
            theme = ClockTheme.ALBUM_ADAPTIVE,
            albumPrimary = null,
            albumSecondary = null
        )
        assertEquals(ClockTheme.ALBUM_ADAPTIVE.primaryColor, fallback.digitColors[0])
    }

    @Test
    fun burnInShift_staysWithinMaxBounds() {
        val maxPx = 12f
        for (step in 0..120) {
            val (dx, dy) = ClockFormatter.computeBurnInShift(step, maxPx)
            assertTrue(abs(dx) <= maxPx + 0.01f)
            assertTrue(abs(dy) <= maxPx + 0.01f)
        }
    }

    @Test
    fun selectPreferredSession_prioritizesSpotifyOverOtherPlayers() {
        val youtube = MediaSessionCandidate("yt", "com.google.android.youtube", isPlaying = true, hasMetadata = true)
        val spotifyPaused = MediaSessionCandidate("sp1", "com.spotify.music", isPlaying = false, hasMetadata = true)
        val spotifyPlaying = MediaSessionCandidate("sp2", "com.spotify.music", isPlaying = true, hasMetadata = true)

        assertEquals(
            "sp2",
            MediaLogic.selectPreferredSession(listOf(youtube, spotifyPaused, spotifyPlaying), spotifyOnly = false)?.id
        )
        assertEquals(
            "sp1",
            MediaLogic.selectPreferredSession(listOf(youtube, spotifyPaused), spotifyOnly = false)?.id
        )
        assertEquals(
            "yt",
            MediaLogic.selectPreferredSession(listOf(youtube), spotifyOnly = false)?.id
        )
        assertNull(
            MediaLogic.selectPreferredSession(listOf(youtube), spotifyOnly = true)
        )
    }

    @Test
    fun spotifyPackageDetection_recognizesMainAndLite() {
        assertTrue(MediaLogic.isSpotifyPackage("com.spotify.music"))
        assertTrue(MediaLogic.isSpotifyPackage("com.spotify.lite"))
        assertFalse(MediaLogic.isSpotifyPackage("com.apple.android.music"))
    }

    @Test
    fun computeEstimatedPosition_interpolatesAndClampsToDuration() {
        val playing = MediaLogic.computeEstimatedPositionMs(
            positionMs = 10_000L,
            durationMs = 60_000L,
            isPlaying = true,
            playbackSpeed = 1f,
            lastUpdateElapsedMs = 1_000L,
            nowElapsedMs = 6_000L
        )
        assertEquals(15_000L, playing)

        val clamped = MediaLogic.computeEstimatedPositionMs(
            positionMs = 58_000L,
            durationMs = 60_000L,
            isPlaying = true,
            playbackSpeed = 1f,
            lastUpdateElapsedMs = 1_000L,
            nowElapsedMs = 20_000L
        )
        assertEquals(60_000L, clamped)

        val paused = MediaLogic.computeEstimatedPositionMs(
            positionMs = 10_000L,
            durationMs = 60_000L,
            isPlaying = false,
            playbackSpeed = 1f,
            lastUpdateElapsedMs = 1_000L,
            nowElapsedMs = 20_000L
        )
        assertEquals(10_000L, paused)

        assertEquals("3:21", MediaLogic.formatDuration(201_000L))
    }
}
