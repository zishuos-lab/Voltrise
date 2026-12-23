package dev.voltlog.s25

import android.app.*
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.IntentCompat
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

// New versions come from the public releases on GitHub. Where GitHub cannot be reached, or has nothing newer,
// the app's public download page is asked, which also opens in mainland China. Both are only read, without
// any key. Nothing is downloaded until the user asks for it, and nothing is installed without the system's
// own question.

internal const val UPDATE_JOB = 1100
private const val HOUR = 3_600_000L
private const val LATEST = "https://api.github.com/repos/zishuos-lab/Voltrise/releases/latest"
private const val GITHUB_FILES = "https://github.com/zishuos-lab/Voltrise/releases/download/"
internal const val DOWNLOAD_PAGE = "https://www.pgyer.com/voltrise"
private const val FILES = "https://www.pgyer.com/app/install/"
private const val MAX_BYTES = 80L * 1024 * 1024
// Slower than this after a quarter of a minute, the other place is worth a try.
private const val SLOW_BYTES = 20L * 1024

// The size is only what the page says, for reading. Whether the file is genuine is decided by its signature.
data class Release(val version: String, val url: String, val megabytes: String?, val sha: String? = null) {
    val onGitHub get() = url.startsWith(GITHUB_FILES)
    fun json() = JSONObject().put("version",version).put("url",url).put("megabytes",megabytes).put("sha",sha).toString()
    companion object {
        fun saved(text: String?) = runCatching {
            val d = JSONObject(text!!)
            Release(d.getString("version"),d.getString("url"),d.optString("megabytes").ifEmpty { null },d.optString("sha").ifEmpty { null })
        }.getOrNull()?.takeIf { it.onGitHub || it.url.startsWith(FILES) }
        // What GitHub says about the newest release. Null when there is nothing to install in it.
        fun github(text: String): Release? {
            val d = JSONObject(text)
            if (d.optBoolean("draft") || d.optBoolean("prerelease")) return null
            val version = Regex("v?(\\d{1,4}(?:\\.\\d{1,4}){1,3})").matchEntire(d.getString("tag_name"))?.groupValues?.get(1) ?: return null
            val files = d.getJSONArray("assets")
            for (i in 0 until files.length()) {
                val a = files.getJSONObject(i)
                val url = a.getString("browser_download_url")
                val size = a.getLong("size")
                if (!url.startsWith(GITHUB_FILES) || !url.endsWith(".apk") || size !in 1..MAX_BYTES) continue
                return Release(version,url,(size/1048576.0).f(),Regex("sha256:([0-9a-f]{64})").matchEntire(a.optString("digest"))?.groupValues?.get(1))
            }
            return null
        }
        // The page carries both values for its own install button. A page without them is not an answer:
        // it must never be taken for "already the latest version".
        fun read(page: String): Release {
            fun value(name: String, form: String) = Regex("\\b$name\\s*=\\s*'($form)'").find(page)?.groupValues?.get(1)
            val version = value("aVersion","\\d{1,4}(?:\\.\\d{1,4}){1,3}")
            val key = value("aKey","[0-9a-f]{32}")
            if (version == null || key == null) throw IOException("no version on the page")
            return Release(version,FILES+key,Regex("(\\d{1,3}(?:\\.\\d{1,2})?) ?MB\\b").find(page)?.groupValues?.get(1))
        }
        fun newer(a: String, b: String): Boolean {
            fun parts(v: String) = v.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
            val x = parts(a); val y = parts(b)
            for (i in 0 until maxOf(x.size,y.size)) (x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }).let { if (it != 0) return it > 0 }
            return false
        }
    }
}

enum class UpdateStep { IDLE, CHECKING, LOADING, READY }
data class UpdateState(val release: Release? = null, val step: UpdateStep = UpdateStep.IDLE, val percent: Int = 0,
    val trouble: Int? = null, val checked: Boolean = false)

private class BadFile : Exception()

class UpdateDesk(private val app: VoltApp, private val scope: CoroutineScope) {
    val state = MutableStateFlow(UpdateState())
    // The user asked for it, so the system's question may come as soon as the file is complete.
    @Volatile var wanted = false
    private var tried = -HOUR
    internal var ask: suspend (String) -> String = OpenMeteo::get
    internal var load: suspend (Release) -> Unit = { fetch(it); if (!genuine()) throw BadFile() }
    private val file get() = File(app.cacheDir,"update.apk")
    var auto: Boolean
        get() = app.prefs.getBoolean("autoUpdate",true)
        set(v) { app.prefs.edit().putBoolean("autoUpdate",v).apply(); schedule() }

    fun load() {
        val saved = Release.saved(app.prefs.getString("update",null))
        if (saved != null && Release.newer(saved.version,app.versionLabel())) state.value = UpdateState(saved)
        else if (saved != null) {
            // This version is installed by now.
            app.prefs.edit().remove("update").apply()
            app.getSystemService(NotificationManager::class.java)?.cancel(Notices.UPDATE)
            scope.launch(Dispatchers.IO) { file.delete() }
        }
        if (!app.prefs.contains("updateAt")) app.prefs.edit().putLong("updateAt",System.currentTimeMillis()).apply()
        schedule()
    }
    fun schedule() {
        runCatching {
            val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
            if (!auto) scheduler.cancel(UPDATE_JOB)
            else if (scheduler.getPendingJob(UPDATE_JOB) == null) scheduler.schedule(
                JobInfo.Builder(UPDATE_JOB,ComponentName(app,UpdateJob::class.java)).setPeriodic(6*HOUR).setPersisted(true).build())
        }
    }
    // About once a day. A failed attempt is repeated an hour later at the earliest.
    internal fun due(now: Long, mono: Long) = auto && mono - tried >= HOUR &&
        now - app.prefs.getLong("updateAt",now) !in 0 until 20*HOUR
    fun checkIfDue() = if (due(System.currentTimeMillis(),SystemClock.elapsedRealtime())) scope.launch { check(false) } else null

    suspend fun check(asked: Boolean) {
        if (state.value.step != UpdateStep.IDLE) return
        tried = SystemClock.elapsedRealtime()
        state.value = state.value.copy(step = UpdateStep.CHECKING,trouble = null)
        try {
            found(newest(),asked)
        } catch (e: CancellationException) {
            state.value = state.value.copy(step = UpdateStep.IDLE)
            throw e
        } catch (e: Exception) {
            Log.w("Voltrise","update check",e)
            state.value = state.value.copy(step = UpdateStep.IDLE,trouble = if (asked) R.string.update_no_network else null)
        }
    }
    private suspend fun <T> attempt(what: String, block: suspend () -> T): Result<T> = try { Result.success(block()) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { Log.w("Voltrise",what,e); Result.failure(e) }
    // GitHub first. An old release there must not hide a newer version on the download page.
    internal suspend fun newest(): Release? {
        val first = attempt("GitHub check") { Release.github(ask(LATEST)) }
        first.getOrNull()?.let { if (Release.newer(it.version,app.versionLabel())) return it }
        val second = attempt("download page check") { Release.read(ask(DOWNLOAD_PAGE)) }
        return if (second.isSuccess) second.getOrThrow() else first.getOrThrow()
    }
    // GitHub often answers in mainland China while its files do not arrive. Then the same version is
    // taken from the download page, and only if that has nothing to offer either, the first failure counts.
    private suspend fun loadFromEither(r: Release) {
        val e = attempt("update download") { load(r) }.exceptionOrNull() ?: return
        val other = if (!r.onGitHub) null else attempt("download page") { Release.read(ask(DOWNLOAD_PAGE)) }.getOrNull()
        if (other == null || !Release.newer(other.version,app.versionLabel())) throw e
        app.prefs.edit().putString("update",other.json()).apply()
        state.value = state.value.copy(release = other,percent = 0)
        load(other)
    }
    internal fun found(latest: Release?, asked: Boolean) {
        val new = latest?.takeIf { Release.newer(it.version,app.versionLabel()) }
        app.prefs.edit().putLong("updateAt",System.currentTimeMillis()).putString("update",new?.json()).apply()
        state.value = UpdateState(new,checked = true)
        if (new == null || app.prefs.getString("updateTold",null) == new.version) return
        // Once per version. Whoever is looking at the update page already knows.
        if (asked || updateNotice(app,new)) app.prefs.edit().putString("updateTold",new.version).apply()
    }

    fun download() {
        val r = state.value.release ?: return
        if (state.value.step != UpdateStep.IDLE) return
        wanted = true
        state.value = state.value.copy(step = UpdateStep.LOADING,percent = 0,trouble = null)
        scope.launch {
            val trouble = try {
                withContext(Dispatchers.IO) { loadFromEither(r) }
                null
            } catch (e: CancellationException) { throw e }
            catch (e: BadFile) { R.string.update_refused }
            catch (e: Exception) {
                Log.w("Voltrise","update download",e)
                R.string.update_failed
            }
            if (trouble != null) withContext(Dispatchers.IO) { file.delete() }
            state.value = state.value.copy(step = if (trouble == null) UpdateStep.READY else UpdateStep.IDLE,trouble = trouble)
        }
    }
    private suspend fun fetch(r: Release) = coroutineScope {
        val c = URL(r.url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15000
            c.readTimeout = 20000
            c.setRequestProperty("User-Agent","VoltLog")
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            // Anything but a file means the page asks for something first. The browser can answer that.
            if (c.contentType.orEmpty().startsWith("text/")) throw IOException("a page instead of the file")
            val size = c.contentLengthLong
            if (size > MAX_BYTES) throw BadFile()
            val sum = MessageDigest.getInstance("SHA-256")
            val started = SystemClock.elapsedRealtime()
            var n = 0L
            file.outputStream().use { out ->
                c.inputStream.use { input ->
                    val buffer = ByteArray(64*1024)
                    while (true) {
                        ensureActive()
                        val k = input.read(buffer)
                        if (k < 0) break
                        n += k
                        if (n > MAX_BYTES) throw BadFile()
                        out.write(buffer,0,k)
                        sum.update(buffer,0,k)
                        val seconds = (SystemClock.elapsedRealtime()-started)/1000
                        if (r.onGitHub && seconds >= 15 && n < seconds*SLOW_BYTES) throw IOException("too slow")
                        val percent = if (size > 0) (n*100/size).toInt() else 0
                        if (percent != state.value.percent) state.value = state.value.copy(percent = percent)
                    }
                }
            }
            if (size >= 0 && n != size) throw IOException("incomplete")
            if (r.sha != null && sum.digest().joinToString("") { "%02x".format(it) } != r.sha) throw BadFile()
        } finally { c.disconnect() }
    }
    // The same app, newer, and signed with the same key. The system checks the key once more.
    private fun genuine(): Boolean {
        val pm = app.packageManager
        val new = pm.getPackageArchiveInfo(file.path,PackageManager.GET_SIGNING_CERTIFICATES) ?: return false
        val own = pm.getPackageInfo(app.packageName,PackageManager.GET_SIGNING_CERTIFICATES)
        fun keys(p: PackageInfo) = p.signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()
        return new.packageName == app.packageName && new.longVersionCode > own.longVersionCode && keys(new).isNotEmpty() && keys(new) == keys(own)
    }

    fun install() {
        if (state.value.step != UpdateStep.READY) return
        wanted = false
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { hand() }.onFailure { Log.w("Voltrise","update install",it) }.isSuccess }
            if (!ok) failed()
        }
    }
    internal fun failed() { state.value = state.value.copy(step = UpdateStep.IDLE,trouble = R.string.update_not_installed) }
    private fun hand() {
        val installer = app.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(file.length())
            setInstallReason(PackageManager.INSTALL_REASON_USER)
        })
        installer.openSession(id).use { s ->
            s.openWrite("voltrise",0,file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            app.watchUpdate()
            // The system fills in its answer, so this one has to be changeable. It names its receiver.
            s.commit(PendingIntent.getBroadcast(app,3,Intent(app,InstallReceiver::class.java),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT).intentSender)
        }
    }
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as VoltApp
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> runCatching {
                val question = requireNotNull(IntentCompat.getParcelableExtra(intent,Intent.EXTRA_INTENT,Intent::class.java))
                context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { app.updates.failed() }
            PackageInstaller.STATUS_SUCCESS -> {}
            PackageInstaller.STATUS_FAILURE_ABORTED -> app.stopWatching() // The user said no.
            else -> {
                Log.w("Voltrise","install " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE))
                app.stopWatching()
                app.updates.failed()
            }
        }
    }
}

class UpdateJob : JobService() {
    private var work: Job? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val job = (application as VoltApp).updates.checkIfDue() ?: return false
        work = job
        job.invokeOnCompletion { jobFinished(params,false) }
        return true
    }
    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }
}

internal fun updateChannel(context: Context) = context.getSystemService(NotificationManager::class.java)
    ?.createNotificationChannel(NotificationChannel("update",tr(R.string.channel_update),NotificationManager.IMPORTANCE_DEFAULT))

// False when the phone does not let it through, so that it is tried again another day.
internal fun updateNotice(context: Context, r: Release): Boolean {
    val manager = context.getSystemService(NotificationManager::class.java) ?: return false
    updateChannel(context)
    if (!manager.areNotificationsEnabled() || manager.getNotificationChannel("update")?.importance == NotificationManager.IMPORTANCE_NONE) return false
    val open = PendingIntent.getActivities(context,4,arrayOf(
        Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        Intent(context,DetailsActivity::class.java).putExtra("screen",Screen.UPDATE.name)),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    manager.notify(Notices.UPDATE,Notification.Builder(context,"update").setSmallIcon(R.drawable.ic_stat).setContentIntent(open)
        .setColor(android.graphics.Color.rgb(20,163,184)).setAutoCancel(true).setCategory(Notification.CATEGORY_RECOMMENDATION)
        .setContentTitle(tr(R.string.update_found,r.version)).setContentText(tr(R.string.update_notice)).build())
    return true
}
