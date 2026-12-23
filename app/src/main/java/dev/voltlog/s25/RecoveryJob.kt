package dev.voltlog.s25

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Intent
import android.os.PersistableBundle
import android.os.SystemClock

internal const val RECOVERY_JOB = 162
internal const val RECOVERY_PERIOD = 15 * 60_000L // the shortest the system allows
internal const val AFTER_JOB = 163
internal const val AFTER_DELAY = 30_000L
internal const val AFTER_TRIES = 20

internal fun VoltApp.syncRecovery() {
    runCatching {
        val scheduler = getSystemService(JobScheduler::class.java) ?: return
        if (!enabled) scheduler.cancel(RECOVERY_JOB)
        else if (scheduler.getPendingJob(RECOVERY_JOB)?.intervalMillis != RECOVERY_PERIOD) {
            val task = JobInfo.Builder(RECOVERY_JOB,ComponentName(this,RecoveryJob::class.java))
                .setPeriodic(RECOVERY_PERIOD).setPersisted(true).build()
            scheduler.schedule(task)
        }
    }
}

// When the app is open while it is updated, the system closes it, starts it again and closes it once
// more, and its message that the update is done can get lost on the way. Jobs outlive an update, so
// one looks after the recorder until the new version runs. The user may take minutes to confirm.
internal fun VoltApp.watchUpdate(tries: Int = AFTER_TRIES) {
    if (!enabled || tries <= 0) return
    runCatching {
        getSystemService(JobScheduler::class.java)?.schedule(JobInfo.Builder(AFTER_JOB,ComponentName(this,RecoveryJob::class.java))
            .setMinimumLatency(AFTER_DELAY).setOverrideDeadline(2*AFTER_DELAY).setPersisted(true)
            .setExtras(PersistableBundle().apply { putInt("tries",tries); putLong("from",ownVersion()) }).build())
    }
}
internal fun VoltApp.look(job: Int, extras: PersistableBundle) {
    restoreRecorder()
    if (job == AFTER_JOB && extras.getLong("from") == ownVersion()) watchUpdate(extras.getInt("tries")-1)
}
internal fun VoltApp.stopWatching() { runCatching { getSystemService(JobScheduler::class.java)?.cancel(AFTER_JOB) } }
private fun VoltApp.ownVersion() = packageManager.getPackageInfo(packageName,0).longVersionCode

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
        (application as VoltApp).look(params.jobId,params.extras)
        return false
    }
    override fun onStopJob(params: JobParameters) = false
}
