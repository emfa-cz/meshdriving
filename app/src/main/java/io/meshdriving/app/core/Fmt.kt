package io.meshdriving.app.core

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Human formatting helpers. Everything in the UI is English. */
object Fmt {
    fun snr(v: Double?): String {
        if (v == null || v.isNaN()) return "—"
        val r = (v * 10.0).roundToInt() / 10.0
        return if (r > 0) "+%.1f dB".format(Locale.US, r) else "%.1f dB".format(Locale.US, r)
    }

    fun snrShort(v: Double?): String {
        if (v == null || v.isNaN()) return "—"
        val r = (v * 10.0).roundToInt() / 10.0
        return if (r > 0) "+%.1f".format(Locale.US, r) else "%.1f".format(Locale.US, r)
    }

    fun rssi(v: Int?): String = if (v == null) "—" else "$v dBm"

    fun relative(ts: Long?, now: Long = System.currentTimeMillis()): String {
        if (ts == null || ts <= 0) return "never"
        val d = now - ts
        if (d < 0) return "now"
        return when {
            d < 3_000 -> "now"
            d < 60_000 -> "${d / 1000}s ago"
            d < 3_600_000 -> "${d / 60_000}m ago"
            d < 86_400_000 -> "${d / 3_600_000}h ago"
            else -> "${d / 86_400_000}d ago"
        }
    }

    fun relativeShort(ts: Long?, now: Long = System.currentTimeMillis()): String {
        if (ts == null || ts <= 0) return "—"
        val d = (now - ts).coerceAtLeast(0)
        return when {
            d < 60_000 -> "${d / 1000}s"
            d < 3_600_000 -> "${d / 60_000}m"
            d < 86_400_000 -> "${d / 3_600_000}h"
            else -> "${d / 86_400_000}d"
        }
    }

    /** Compact age for table cells: "now", "12s", "3m", "2h", "4d". */
    fun ageShort(ts: Long?, now: Long = System.currentTimeMillis()): String {
        if (ts == null || ts <= 0) return "never"
        val d = now - ts
        if (d < 5_000) return "now"
        return when {
            d < 60_000 -> "${d / 1000}s"
            d < 3_600_000 -> "${d / 60_000}m"
            d < 86_400_000 -> "${d / 3_600_000}h"
            else -> "${d / 86_400_000}d"
        }
    }

    fun duration(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(Locale.US, h, m, sec) else "%d:%02d".format(Locale.US, m, sec)
    }

    fun clock(ts: Long): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(ts))

    fun clockShort(ts: Long): String = SimpleDateFormat("HH:mm", Locale.US).format(Date(ts))

    fun dateTime(ts: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ts))

    fun dateTimeSec(ts: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ts))

    fun distance(meters: Double?): String {
        if (meters == null || meters.isNaN() || meters < 0) return "—"
        return if (meters < 1000) "${meters.roundToInt()} m" else "%.1f km".format(Locale.US, meters / 1000.0)
    }

    fun coord(lat: Double?, lon: Double?): String {
        if (lat == null || lon == null) return "—"
        if (lat == 0.0 && lon == 0.0) return "—"
        return "%.5f, %.5f".format(Locale.US, lat, lon)
    }

    fun lat(lat: Double): String = "%.5f°%s".format(Locale.US, abs(lat), if (lat >= 0) "N" else "S")
    fun lon(lon: Double): String = "%.5f°%s".format(Locale.US, abs(lon), if (lon >= 0) "E" else "W")

    fun kmh(speedMps: Float?): String {
        if (speedMps == null || speedMps < 0) return "—"
        return "${(speedMps * 3.6f).roundToInt()} km/h"
    }

    fun bytes(n: Int): String = when {
        n < 1024 -> "$n B"
        n < 1024 * 1024 -> "%.1f kB".format(Locale.US, n / 1024.0)
        else -> "%.1f MB".format(Locale.US, n / (1024.0 * 1024.0))
    }

    fun battery(milliVolts: Int?): String? {
        if (milliVolts == null || milliVolts <= 0) return null
        return "%.2f V".format(Locale.US, milliVolts / 1000.0)
    }

    fun percent(v: Double): String = "${(v * 100).roundToInt()}%"

    fun shortHash(hex: String, groups: Int = 2): String {
        val clean = hex.lowercase(Locale.US)
        return if (clean.length <= groups * 2) clean else clean.take(groups * 2)
    }
}
