package io.github.ray.greatpowers.shared.data

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

// java.util, not java.time: the app supports API 24, and java.time needs API 26 without desugaring.
internal actual fun localTimeLabel(year: Int, month: Int, day: Int, hour: Int, minute: Int, zoneId: String?): String {
    val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.ROOT).apply {
        clear()
        set(year, month - 1, day, hour, minute, 0)
    }
    val zone = if (zoneId != null) TimeZone.getTimeZone(zoneId) else TimeZone.getDefault()
    val local = Calendar.getInstance(zone, Locale.ROOT).apply { timeInMillis = utc.timeInMillis }
    fun two(n: Int) = n.toString().padStart(2, '0')
    return "${two(local.get(Calendar.DAY_OF_MONTH))}.${two(local.get(Calendar.MONTH) + 1)}.${local.get(Calendar.YEAR)} " +
        "${two(local.get(Calendar.HOUR_OF_DAY))}:${two(local.get(Calendar.MINUTE))}"
}
