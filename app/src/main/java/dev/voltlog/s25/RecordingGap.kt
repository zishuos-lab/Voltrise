package dev.voltlog.s25

import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

internal const val GAP_LIMIT = 10 * 60_000L
internal const val DAY_MS = 86_400_000L

internal enum class StopReason(val detail: String, val prompt: Boolean = false) {
    SYSTEM("系统为了省电或腾出内存，关掉了 Voltrise",true),
    UNKNOWN("记录中断过",true),
    ERROR("Voltrise 出错停止过",true),
    // Android reports a force stop and clearing recent apps alike, so do not claim which.
    USER("Voltrise 被停止过，可能是清理了后台",true),
    REBOOT("关机期间没有记录")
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
        hours == 0L -> "$minutes 分钟"
        minutes % 60 == 0L -> "$hours 小时"
        else -> "$hours 小时 ${minutes % 60} 分钟"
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
    val lock = "（可选）打开最近任务，下拉或长按 Voltrise 卡片，点锁形图标。"
    return when {
        "samsung" in names -> BackgroundGuide("永不自动休眠的应用",listOf(
            "打开系统「设置」，点「电池」。",
            "点「后台使用限制」，再点「永不自动休眠的应用」。",
            "点 ＋ 添加「Voltrise」。"
        ),true)
        "honor" in names || "huawei" in names -> BackgroundGuide("启动管理",listOf(
            "打开系统「设置」，搜索「启动管理」。",
            "找到 Voltrise，关掉「自动管理」。",
            "打开「允许自启动」「允许关联启动」「允许后台活动」。",lock
        ))
        else -> BackgroundGuide("自启动和后台运行",listOf(
            "打开系统「设置」，搜索「自启动」，允许 Voltrise 自启动。",
            "再搜索「后台」或「耗电」，把 Voltrise 设为允许后台运行或不限制。",lock
        ))
    }
}
