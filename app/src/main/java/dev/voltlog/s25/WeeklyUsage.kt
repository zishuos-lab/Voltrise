package dev.voltlog.s25

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class LevelPoint(val time: Long,val level: Int,val plugged: Int)
data class DayUsage(val used: Int = 0,val gained: Int = 0)
data class Weeks(val today: LocalDate,val days: List<DayUsage?>) {
    val todayIndex get() = today.dayOfWeek.value - 1
    val monday get() = today.minusDays(todayIndex.toLong())
    fun series(charging: Boolean) = days.map { if (charging) it?.gained else it?.used }
}

// Longer than GAP_LIMIT: a sleeping phone may write samples more than ten minutes apart
// while recording is alive, and that drain is real. The curve still breaks at GAP_LIMIT.
internal const val USAGE_LIMIT = 30 * 60_000L

// Work from actual samples. Charge, disconnect and missing intervals never count
// as use. A decrease after midnight belongs to the date of the later reading.
class WeekCounter(val today: LocalDate,val zone: ZoneId) {
    private val first = today.minusDays(6L + today.dayOfWeek.value)
    private val days = MutableList<DayUsage?>(14) { null }
    private var last: LevelPoint? = null
    var next = first.atStartOfDay(zone).toInstant().toEpochMilli() - USAGE_LIMIT
        private set

    fun append(points: List<LevelPoint>): Weeks {
        for (p in points) {
            if (p.time < next || p.level !in 0..100) continue
            val prev = last
            last = p
            next = p.time + 1
            val date = Instant.ofEpochMilli(p.time).atZone(zone).toLocalDate()
            val index = (date.toEpochDay() - first.toEpochDay()).toInt()
            if (index !in days.indices || date > today) continue
            if (prev == null || p.time - prev.time > USAGE_LIMIT) continue
            val old = days[index] ?: DayUsage()
            val delta = p.level - prev.level
            days[index] = when {
                p.plugged == 0 && prev.plugged == 0 && delta < 0 -> old.copy(used = old.used - delta)
                p.plugged != 0 && prev.plugged != 0 && delta > 0 -> old.copy(gained = old.gained + delta)
                else -> old
            }
        }
        return Weeks(today, days.toList())
    }
}
