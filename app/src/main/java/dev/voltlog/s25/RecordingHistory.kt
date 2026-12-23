package dev.voltlog.s25

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.SharedPreferences
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray

internal fun exitEvent(time: Long, code: Int) = ExitEvent(time,when (code) {
    ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_SIGNALED,
    ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE, ApplicationExitInfo.REASON_FREEZER -> StopReason.SYSTEM
    ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
    ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> StopReason.ERROR
    ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> StopReason.USER
    else -> null
},code == ApplicationExitInfo.REASON_PACKAGE_UPDATED)

internal fun VoltApp.bootNumber() = runCatching {
    Settings.Global.getInt(contentResolver,Settings.Global.BOOT_COUNT)
}.getOrNull()

// Called on the recorder's IO worker only, once on restoration. Do not store exit descriptions.
internal fun VoltApp.findGap(previous: Session, raw: Raw, boot: Int?): RecordingGap? {
    if (raw.time - previous.last <= GAP_LIMIT) return null
    val exits = runCatching {
        getSystemService(ActivityManager::class.java)?.getHistoricalProcessExitReasons(packageName,0,0)
            ?.filter { it.processName == (applicationInfo.processName ?: packageName) && it.timestamp in previous.last..raw.time }
            ?.map { exitEvent(it.timestamp,it.reason) }
    }.getOrNull().orEmpty()
    val updated = runCatching { packageManager.getPackageInfo(packageName,0).lastUpdateTime }.getOrDefault(0L)
    val oldBoot = prefs.getInt("recordingBoot",-1)
    return recordingGap(previous.last,previous.mono,raw.time,raw.mono,restored=true,
        stoppedAt=prefs.getLong("recordingStopped",0),updatedAt=updated,
        sameBoot=if (oldBoot >= 0 && boot != null) oldBoot == boot else null,exits=exits)
}

internal class RecordingHistory(private val prefs: SharedPreferences, now: Long = System.currentTimeMillis()) {
    private val saved = MutableStateFlow<List<RecordingGap>>(emptyList())
    val gaps = saved.asStateFlow()

    init {
        val data = runCatching { JSONArray(prefs.getString("recordingGaps","[]")) }.getOrDefault(JSONArray())
        val rows = (0 until data.length()).mapNotNull { i ->
            runCatching {
                val row = data.getJSONArray(i)
                RecordingGap(row.getLong(0),row.getLong(1),StopReason.valueOf(row.getString(2)))
            }.getOrNull()
        }
        saved.value = retainedGaps(rows,now)
        if (saved.value.size != data.length()) write(saved.value)
    }

    private fun write(items: List<RecordingGap>) {
        val array = JSONArray()
        items.forEach { array.put(JSONArray().put(it.start).put(it.end).put(it.reason.name)) }
        prefs.edit().putString("recordingGaps",array.toString()).apply()
        saved.value = items
    }

    @Synchronized fun record(gap: RecordingGap) = write(retainedGaps(saved.value + gap,gap.end))

    @Synchronized fun prune(now: Long) {
        val kept = retainedGaps(saved.value,now)
        if (kept != saved.value) write(kept)
    }

    // Reserve a prompt only when Home is visible, never when the background job runs.
    @Synchronized fun claim(now: Long): RecordingGap? {
        val gap = saved.value.lastOrNull { it.reason.prompt } ?: return null
        if (!shouldPrompt(gap,now,prefs.getLong("gapShownAt",0),prefs.getLong("gapShownEnd",0))) return null
        prefs.edit().putLong("gapShownAt",now).putLong("gapShownEnd",gap.end).apply()
        return gap
    }
}
