package com.soniclog.acoustics.util

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

object FormatUtils {

    private val shortDateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)

    fun formatDb(value: Double, decimals: Int = 1): String {
        if (!value.isFinite()) return "--"
        return String.format(Locale.US, "%.${decimals}f", value)
    }

    fun formatFreq(hz: Double): String {
        if (!hz.isFinite() || hz <= 0.0) return "-- Hz"
        return if (hz >= 1000.0) {
            String.format(Locale.US, "%.2f kHz", hz / 1000.0)
        } else {
            String.format(Locale.US, "%.1f Hz", hz)
        }
    }

    fun formatSafeHours(hours: Double): String {
        if (!hours.isFinite() || hours > 24.0) return ">24h"
        if (hours <= 0.0) return "0m (LIMIT)"
        val totalMinutes = (hours * 60.0).roundToInt()
        val h = totalMinutes / 60
        val m = totalMinutes % 60
        return when {
            h > 0 -> "${h}h ${m}m"
            totalMinutes >= 1 -> "${m}m"
            else -> "${(hours * 3600.0).roundToInt()}s"
        }
    }

    fun formatDurationSec(seconds: Double): String {
        val total = seconds.toLong().coerceAtLeast(0L)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%02d:%02d", m, s)
        }
    }

    fun formatTimestamp(epochMs: Long): String =
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(shortDateFmt)
}
