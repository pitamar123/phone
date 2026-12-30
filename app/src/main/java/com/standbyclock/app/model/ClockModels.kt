package com.standbyclock.app.model

import kotlin.math.cos
import kotlin.math.sin

enum class ClockTheme(
    val id: String,
    val label: String,
    val primaryColor: Int,
    val secondaryColor: Int,
    val tertiaryColor: Int,
    val colonColor: Int,
    val accentColor: Int
) {
    OCEAN(
        id = "ocean",
        label = "Ocean Cyan",
        primaryColor = 0xFF00DCFF.toInt(),
        secondaryColor = 0xFF0068FF.toInt(),
        tertiaryColor = 0xFF00D4FF.toInt(),
        colonColor = 0xFFD4F7FF.toInt(),
        accentColor = 0xFF00D8FF.toInt()
    ),
    SUNSET(
        id = "sunset",
        label = "Sunset",
        primaryColor = 0xFFFF6B35.toInt(),
        secondaryColor = 0xFFFFB800.toInt(),
        tertiaryColor = 0xFFFF4D6D.toInt(),
        colonColor = 0xFFFFF0C8.toInt(),
        accentColor = 0xFFFF8C42.toInt()
    ),
    NEON_BERRY(
        id = "neon_berry",
        label = "Neon Berry",
        primaryColor = 0xFFFF2E93.toInt(),
        secondaryColor = 0xFF7B2FFF.toInt(),
        tertiaryColor = 0xFFFF5EC4.toInt(),
        colonColor = 0xFFFFD8F2.toInt(),
        accentColor = 0xFFFF2E93.toInt()
    ),
    SPOTIFY_MINT(
        id = "spotify_mint",
        label = "Spotify Mint",
        primaryColor = 0xFF1ED760.toInt(),
        secondaryColor = 0xFF00A6A6.toInt(),
        tertiaryColor = 0xFF34E89E.toInt(),
        colonColor = 0xFFD9FFE6.toInt(),
        accentColor = 0xFF1ED760.toInt()
    ),
    ALBUM_ADAPTIVE(
        id = "album_adaptive",
        label = "Album Sync",
        primaryColor = 0xFF00DCFF.toInt(),
        secondaryColor = 0xFF0068FF.toInt(),
        tertiaryColor = 0xFF00D4FF.toInt(),
        colonColor = 0xFFD4F7FF.toInt(),
        accentColor = 0xFF1ED760.toInt()
    ),
    NIGHT_RED(
        id = "night_red",
        label = "Night Red",
        primaryColor = 0xFFD92626.toInt(),
        secondaryColor = 0xFF9E1111.toInt(),
        tertiaryColor = 0xFFE53935.toInt(),
        colonColor = 0xFFFF8A80.toInt(),
        accentColor = 0xFFFF453A.toInt()
    );

    companion object {
        fun fromId(id: String?): ClockTheme = entries.firstOrNull { it.id == id } ?: OCEAN

        fun next(current: ClockTheme): ClockTheme {
            val all = entries
            return all[(all.indexOf(current) + 1) % all.size]
        }
    }
}

enum class ClockFontStyle(val id: String, val label: String) {
    BUBBLE("bubble", "Bubble"),
    PLAYFUL("playful", "Playful"),
    ROUNDED("rounded", "Rounded");

    companion object {
        fun fromId(id: String?): ClockFontStyle = entries.firstOrNull { it.id == id } ?: BUBBLE

        fun next(current: ClockFontStyle): ClockFontStyle {
            val all = entries
            return all[(all.indexOf(current) + 1) % all.size]
        }
    }
}

enum class DisplayLayoutMode(val id: String, val label: String) {
    AUTO_SPLIT("auto_split", "Auto Split"),
    SPOTIFY_FOCUS("spotify_focus", "Spotify Focus"),
    CLOCK_ONLY("clock_only", "Clock Only");

    companion object {
        fun fromId(id: String?): DisplayLayoutMode = entries.firstOrNull { it.id == id } ?: AUTO_SPLIT

        fun next(current: DisplayLayoutMode): DisplayLayoutMode {
            val all = entries
            return all[(all.indexOf(current) + 1) % all.size]
        }
    }
}

data class StandByConfig(
    val theme: ClockTheme = ClockTheme.OCEAN,
    val fontStyle: ClockFontStyle = ClockFontStyle.BUBBLE,
    val layoutMode: DisplayLayoutMode = DisplayLayoutMode.AUTO_SPLIT,
    val use24Hour: Boolean = false,
    val nightDimEnabled: Boolean = false,
    val autoLaunchOnCharge: Boolean = false,
    val autoCloseOnUnplug: Boolean = true,
    val spotifyOnly: Boolean = false,
    val burnInProtection: Boolean = true,
    val showBatteryBadge: Boolean = true
)

data class ClockTimeParts(
    val hourText: String,
    val minuteText: String,
    val amPm: String
)

data class ResolvedClockPalette(
    val digitColors: List<Int>,
    val colonColor: Int
)

object ClockFormatter {

    fun formatTime(hourOfDay: Int, minute: Int, use24Hour: Boolean): ClockTimeParts {
        val safeHour = ((hourOfDay % 24) + 24) % 24
        val safeMinute = ((minute % 60) + 60) % 60
        val minuteStr = safeMinute.toString().padStart(2, '0')
        if (use24Hour) {
            return ClockTimeParts(
                hourText = safeHour.toString().padStart(2, '0'),
                minuteText = minuteStr,
                amPm = ""
            )
        }
        val hour12 = when {
            safeHour == 0 -> 12
            safeHour > 12 -> safeHour - 12
            else -> safeHour
        }
        val amPm = if (safeHour < 12) "AM" else "PM"
        return ClockTimeParts(
            hourText = hour12.toString(),
            minuteText = minuteStr,
            amPm = amPm
        )
    }

    fun formatAlarmTime(hourOfDay: Int, minute: Int, use24Hour: Boolean): String {
        val parts = formatTime(hourOfDay, minute, use24Hour)
        return if (use24Hour) {
            "${parts.hourText}:${parts.minuteText}"
        } else {
            "${parts.hourText}:${parts.minuteText} ${parts.amPm}"
        }
    }

    fun resolvePalette(
        theme: ClockTheme,
        albumPrimary: Int?,
        albumSecondary: Int?
    ): ResolvedClockPalette {
        if (theme == ClockTheme.ALBUM_ADAPTIVE && albumPrimary != null) {
            val secondary = albumSecondary ?: theme.secondaryColor
            val colon = blendTowardWhite(albumPrimary, 0.72f)
            return ResolvedClockPalette(
                digitColors = listOf(albumPrimary, secondary, albumPrimary, secondary),
                colonColor = colon
            )
        }
        return ResolvedClockPalette(
            digitColors = listOf(
                theme.primaryColor,
                theme.secondaryColor,
                theme.tertiaryColor,
                theme.secondaryColor
            ),
            colonColor = theme.colonColor
        )
    }

    fun blendTowardWhite(argb: Int, factor: Float): Int {
        val clamped = factor.coerceIn(0f, 1f)
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val nr = (r + (255 - r) * clamped).toInt().coerceIn(0, 255)
        val ng = (g + (255 - g) * clamped).toInt().coerceIn(0, 255)
        val nb = (b + (255 - b) * clamped).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
    }

    fun computeBurnInShift(stepIndex: Int, maxShiftPx: Float): Pair<Float, Float> {
        if (maxShiftPx <= 0f) return 0f to 0f
        val angle = stepIndex * 0.6180339887 * 2.0 * Math.PI
        val dx = (cos(angle) * maxShiftPx).toFloat()
        val dy = (sin(angle * 0.73) * maxShiftPx * 0.65).toFloat()
        return dx to dy
    }
}
