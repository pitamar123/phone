package com.standbyclock.app

import com.standbyclock.app.media.MediaLogic
import com.standbyclock.app.media.SpotifyPkce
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
    fun pkceChallengeAndAuthorizeUrl_areValid() {
        val verifier = SpotifyPkce.generateCodeVerifier(64)
        assertEquals(64, verifier.length)
        val challenge = SpotifyPkce.generateCodeChallenge(verifier)
        assertTrue(challenge.length in 40..50)
        assertFalse(challenge.contains("="))
        assertFalse(challenge.contains("+"))
        assertFalse(challenge.contains("/"))

        val url = SpotifyPkce.buildAuthorizeUrl("abc123clientid", challenge, "state42")
        assertTrue(url.startsWith("https://accounts.spotify.com/authorize?"))
        assertTrue(url.contains("client_id=abc123clientid"))
        assertTrue(url.contains("code_challenge_method=S256"))
        assertTrue(url.contains("standbyclock%3A%2F%2Fcallback"))
        assertTrue(url.contains("user-read-recently-played"))
    }

    @Test
    fun listenBrainzUrls_encodeUsernameCleanly() {
        assertEquals(
            "https://api.listenbrainz.org/1/user/my_user/playing-now",
            com.standbyclock.app.media.ListenBrainzParser.buildPlayingNowUrl(" my_user ")
        )
        assertEquals(
            "https://api.listenbrainz.org/1/user/my_user/listens?count=1",
            com.standbyclock.app.media.ListenBrainzParser.buildRecentListensUrl("my_user")
        )
    }

    @Test
    fun normalizeDurationMs_handlesSecondsAndMilliseconds() {
        assertEquals(201_000L, MediaLogic.normalizeDurationMs(201L))
        assertEquals(201_000L, MediaLogic.normalizeDurationMs(201_000L))
        assertEquals(0L, MediaLogic.normalizeDurationMs(-5L))
        assertEquals(
            "https://open.spotify.com/oembed?url=https%3A%2F%2Fopen.spotify.com%2Ftrack%2F2AT8iROs4FQueDv2c8q2Uk",
            MediaLogic.buildOEmbedUrl("2AT8iROs4FQueDv2c8q2Uk")
        )
    }

    @Test
    fun extractSpotifyTrackId_handlesUriUrlAndRawId() {
        assertEquals(
            "2AT8iROs4FQueDv2c8q2Uk",
            MediaLogic.extractSpotifyTrackId("spotify:track:2AT8iROs4FQueDv2c8q2Uk")
        )
        assertNull(MediaLogic.extractSpotifyTrackId(""))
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
        assertEquals("3:21", MediaLogic.formatDuration(201_000L))
    }
}
