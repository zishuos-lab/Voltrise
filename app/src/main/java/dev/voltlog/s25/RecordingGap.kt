package dev.voltlog.s25

import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

internal const val GAP_LIMIT = 10 * 60_000L
internal const val DAY_MS = 86_400_000L

internal enum class StopReason(private val words: Int, val prompt: Boolean = false) {
    SYSTEM(R.string.stop_system,true),
    UNKNOWN(R.string.stop_unknown,true),
    ERROR(R.string.stop_error,true),
    // Android reports a force stop and clearing recent apps alike, so do not claim which.
    USER(R.string.stop_user,true),
    REBOOT(R.string.stop_reboot);
    val detail get() = tr(words)
}

internal data class RecordingGap(val start: Long, val end: Long, val reason: StopReason)
internal data class ExitEvent(val time: Long, val reason: StopReason?, val update: Boolean = false)

// Wall time labels the chart. Elapsed time includes deep sleep and detects clock edits.
// Only a restored, still-open session is evidence that monitoring was meant to continue.
internal fun recordingGap(
    last: Long, lastElapsed: Long, now: Long, elapsed: Long, restored: Boolean,
    stoppedAt: Long = 0, updatedAt: Long = 0, sameBoot: Boolean? = null,
    exits: List<ExitEvent> = emptyList()
): RecordingGap? {
    if (!restored || last <= 0 || now - last <= GAP_LIMIT || stoppedAt in last..now) return null
    val bootTime = now - elapsed
    val rebooted = sameBoot == false || (sameBoot == null && lastElapsed > elapsed && bootTime > last)
    if (!rebooted && (elapsed - lastElapsed <= GAP_LIMIT ||
            abs((now - last) - (elapsed - lastElapsed)) > 120_000)) return null
    // The first exit after the last sample matters. A later package replacement may
    // actually be what restored a recorder that had already been killed.
    val exit = exits.filter { it.time in last..now }.minByOrNull { it.time }
    if (exit?.update == true || (updatedAt in (last+1)..now &&
            (exit == null || exit.time >= updatedAt || exit.reason == null))) return null
    val reason = if (rebooted) StopReason.REBOOT else exit?.reason ?: StopReason.UNKNOWN
    return RecordingGap(last,now,reason)
}

internal fun retainedGaps(items: List<RecordingGap>, now: Long) =
    items.filter { it.start < it.end && it.end > now - 30 * DAY_MS && it.end <= now }
        .distinctBy { it.start }.sortedBy { it.end }.takeLast(50)

internal fun missingOn(date: LocalDate, zone: ZoneId, items: List<RecordingGap>): Long {
    val from = date.atStartOfDay(zone).toInstant().toEpochMilli()
    val until = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    return items.sumOf { (minOf(until,it.end) - maxOf(from,it.start)).coerceAtLeast(0) }
}

internal fun missingTime(ms: Long): String {
    val minutes = (ms + 59_999) / 60_000
    val hours = minutes / 60
    return when {
        hours == 0L -> tr(R.string.long_min,minutes)
        minutes % 60 == 0L -> tr(R.string.long_h,hours)
        else -> tr(R.string.long_h_min,hours,minutes % 60)
    }
}

internal fun recentDays(install: Long, now: Long) =
    (((now - install).coerceAtLeast(1) - 1) / DAY_MS + 1).coerceAtMost(7)

internal fun shouldPrompt(gap: RecordingGap, now: Long, shownAt: Long, shownEnd: Long): Boolean =
    gap.reason.prompt && gap.end > shownEnd && now >= gap.end &&
        (shownAt == 0L || (now - shownAt >= DAY_MS && gap.end > shownAt))

internal data class BackgroundGuide(val title: String, val steps: List<String>, val samsung: Boolean = false)

internal fun backgroundGuide(manufacturer: String, brand: String): BackgroundGuide {
    val names = setOf(manufacturer.trim().lowercase(),brand.trim().lowercase())
    val lock = tr(R.string.guide_lock)
    return when {
        "samsung" in names -> BackgroundGuide(tr(R.string.guide_samsung),listOf(
            tr(R.string.guide_samsung_1),
            tr(R.string.guide_samsung_2),
            tr(R.string.guide_samsung_3)
        ),true)
        "honor" in names || "huawei" in names -> BackgroundGuide(tr(R.string.guide_honor),listOf(
            tr(R.string.guide_honor_1),
            tr(R.string.guide_honor_2),
            tr(R.string.guide_honor_3),lock
        ))
        else -> BackgroundGuide(tr(R.string.guide_other),listOf(
            tr(R.string.guide_other_1),
            tr(R.string.guide_other_2),lock
        ))
    }
}
