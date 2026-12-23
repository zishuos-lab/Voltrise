package dev.voltlog.s25

import java.time.Instant
import java.time.ZoneId

data class Drain(val uid: Int, val names: String, val mah: Double)
data class Counters(val since: Long, val apps: List<Drain>)
data class Daily(
    val start: Long, val end: Long, val epoch: Long, val last: List<Drain>,
    val totals: List<Drain>, val resets: Int, val day: String
) {
    companion object {
        fun dayOf(t: Long, zone: ZoneId = ZoneId.systemDefault()): String =
            Instant.ofEpochMilli(t).atZone(zone).toLocalDate().toString() + "/" + zone.id

        fun add(old: Daily?, snapshot: Counters, now: Long, zone: ZoneId = ZoneId.systemDefault()): Daily {
            val day = dayOf(now, zone)
            val prev = old?.takeIf { it.day == day && now >= it.end }
            val reset = prev != null && prev.epoch != snapshot.since
            val epochToday = snapshot.since in 1L..now && dayOf(snapshot.since, zone) == day
            val baseline = if (prev == null && epochToday) snapshot.since else prev?.start ?: now
            val totals = prev?.totals.orEmpty().associateBy { it.uid }.toMutableMap()
            val last = if (reset) mutableMapOf() else prev?.last.orEmpty().associateBy { it.uid }.toMutableMap()
            for (d in snapshot.apps) {
                val before = last[d.uid]
                val difference = when {
                    prev == null -> if (epochToday) d.mah else 0.0
                    reset -> if (epochToday && snapshot.since >= prev.end) d.mah else 0.0
                    before == null -> d.mah
                    else -> (d.mah - before.mah).coerceAtLeast(0.0)
                }
                if (difference > 0) totals[d.uid] = d.copy(mah = (totals[d.uid]?.mah ?: 0.0) + difference)
                // Do not repeatedly count rounding noise when an estimate decreases.
                if (before == null || before.mah <= d.mah) last[d.uid] = d
            }
            return Daily(baseline, now, snapshot.since, last.values.toList(),
                totals.values.sortedByDescending { it.mah }, (prev?.resets ?: 0) + if (reset) 1 else 0, day)
        }
    }
}

// Android checkin CSV, consumed as a stream inside the UserService. Only per-UID mAh leaves it.
object UsageParser {
    fun parse(lines: Sequence<String>): Counters {
        val names = mutableMapOf<Int,MutableSet<String>>()
        val values = mutableMapOf<Int,Double>()
        var since = 0L
        for (line in lines) {
            if (",pwi," !in line && ",uid," !in line && ",bt," !in line) continue
            val f = line.split(',',limit=12)
            if (f.size < 6) continue
            when {
                f[3] == "uid" && f[2] == "i" -> {
                    val uid = f[4].toIntOrNull() ?: continue
                    names.getOrPut(uid) { linkedSetOf() }.add(f[5].trim().trim('"'))
                }
                f[3] == "bt" && f[2] == "l" -> since = f.getOrNull(9)?.toLongOrNull() ?: 0
                f[3] == "pwi" && f[2] == "l" && f[4] == "uid" -> {
                    val id = f[1].toIntOrNull() ?: continue
                    val mah = f[5].trim().toDoubleOrNull() ?: continue
                    if (id % 100000 in 10000..19999 && mah.isFinite() && mah >= 0) values[id] = mah
                }
            }
        }
        require(since > 0 && values.isNotEmpty()) { "no bt / pwi records in this firmware" }
        return Counters(since, values.map { (id, value) ->
            Drain(id, (names[id] ?: names[id % 100000]).orEmpty().take(4).joinToString(" + "), value)
        })
    }
}
