package com.example.ui.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Formatting helpers preserving UTC epoch storage while rendering in user TimeZone and Locale.
 */
object TimeFormat {

    fun formatDurationMs(durationMs: Long): String {
        val safeSeconds = (durationMs.coerceAtLeast(0L) / 1000L)
        val hours = safeSeconds / 3600L
        val minutes = (safeSeconds % 3600L) / 60L
        val seconds = safeSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun formatEpochDate(
        epochUtcMs: Long,
        pattern: String = "dd MMM yyyy",
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        if (epochUtcMs <= 0L) return ""
        val formatter = SimpleDateFormat(pattern, locale).apply {
            this.timeZone = timeZone
        }
        return formatter.format(Date(epochUtcMs))
    }

    fun formatEpochDateTime(
        epochUtcMs: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        return formatEpochDate(
            epochUtcMs = epochUtcMs,
            pattern = "dd MMM yyyy, HH:mm",
            timeZone = timeZone,
            locale = locale,
        )
    }

    fun formatRelativeShort(
        epochUtcMs: Long,
        nowUtcMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.getDefault(),
    ): String {
        if (epochUtcMs <= 0L) return ""
        val diffMs = (nowUtcMs - epochUtcMs).coerceAtLeast(0L)
        val minutes = diffMs / 60_000L
        val hours = diffMs / 3_600_000L
        val days = diffMs / 86_400_000L
        return when {
            minutes < 1L -> "Ahora"
            minutes < 60L -> "Hace ${minutes}m"
            hours < 24L -> "Hace ${hours}h"
            days < 7L -> "Hace ${days}d"
            else -> formatEpochDate(epochUtcMs, "dd MMM", timeZone, locale)
        }
    }
}
