package org.secondthought.skippingpebbles.data

import java.util.Locale

object Format {
    fun duration(sec: Long): String {
        val h = sec / 3600
        val m = (sec / 60) % 60
        val s = sec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.US, "%d:%02d", m, s)
    }

    fun pace(secPerUnit: Long): String =
        if (secPerUnit <= 0 || secPerUnit >= 100 * 60) "--:--" else duration(secPerUnit)

    fun distance(meters: Double, units: Units): String =
        String.format(Locale.US, "%.2f", meters / units.meters)

    /** Spoken forms for TTS. */
    fun spokenDuration(sec: Long): String {
        val h = sec / 3600
        val m = (sec / 60) % 60
        val s = sec % 60
        val parts = mutableListOf<String>()
        if (h > 0) parts += "$h ${if (h == 1L) "hour" else "hours"}"
        if (m > 0) parts += "$m ${if (m == 1L) "minute" else "minutes"}"
        if (s > 0 || parts.isEmpty()) parts += "$s ${if (s == 1L) "second" else "seconds"}"
        return parts.joinToString(" ")
    }

    fun spokenDistance(meters: Double, units: Units): String {
        val num = String.format(Locale.US, "%.2f", meters / units.meters).removeSuffix(".00")
        val one = num == "1"
        val word = if (units == Units.MILES) (if (one) "mile" else "miles") else (if (one) "kilometer" else "kilometers")
        return "$num $word"
    }

    fun spokenPace(secPerUnit: Long, units: Units): String {
        if (secPerUnit <= 0 || secPerUnit >= 100 * 60) return "unknown"
        val per = if (units == Units.MILES) "per mile" else "per kilometer"
        return "${spokenDuration(secPerUnit)} $per"
    }
}
