package dev.voltlog.s25

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock

internal const val RECOVERY_JOB = 162
internal const val RECOVERY_PERIOD = 30 * 60_000L

internal fun VoltApp.syncRecovery() {
    runCatching {
        val scheduler = getSystemService(JobScheduler::class.java) ?: return
        if (!enabled) scheduler.cancel(RECOVERY_JOB)
        else if (scheduler.getPendingJob(RECOVERY_JOB) == null) {
            val task = JobInfo.Builder(RECOVERY_JOB,ComponentName(this,RecoveryJob::class.java))
                .setPeriodic(RECOVERY_PERIOD).setPersisted(true).build()
            scheduler.schedule(task)
        }
    }
}

// All callers run on the main thread. Coalesce starts until onCreate or timeout.
// A refused background start never disables monitoring or queues another attempt.
internal class RecorderStart {
    private var requested: Long? = null
    fun clear() { requested = null }
    fun request(enabled: Boolean, running: Boolean, now: Long, launch: () -> Unit): Boolean {
        if (!enabled || running || requested?.let { now - it in 0L..9999L } == true) return false
        requested = now
        return try {
            launch()
            true
        } catch (_: IllegalStateException) {
            // Includes ForegroundServiceStartNotAllowedException.
            clear()
            false
        } catch (_: SecurityException) {
            clear()
            false
        }
    }
}

internal fun VoltApp.restoreRecorder() {
    if (!enabled || running.value) return
    recorderStart.request(enabled,running.value,SystemClock.elapsedRealtime()) {
        try {
            checkNotNull(startForegroundService(Intent(this,CollectorService::class.java)))
        } catch (e: RuntimeException) {
            issue.value = tr(R.string.blocked)
            throw IllegalStateException(e)
        }
    }
}

class RecoveryJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        (application as VoltApp).restoreRecorder()
        return false
    }
    override fun onStopJob(params: JobParameters) = false
}
