package dev.voltlog.s25

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37],qualifiers = "zh-rCN-w384dp-h1400dp-xhdpi")
class NewVersionTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.app
    private val desk get() = app.updates
    private val manager get() = app.getSystemService(NotificationManager::class.java)!!
    private val key = "0123456789abcdef0123456789abcdef"
    private fun page(version: String, key: String = this.key) =
        "<li>大小：3.2 MB</li><script>aType = 'android',\n   aKey = '$key',\n  aVersion = '$version',\n aKeyForAdSense = 'x'</script>"
    private fun release(v: String) = Release(v,"https://www.pgyer.com/app/install/$key","3.2")

    @Test fun readsTheDownloadPage() {
        val r = Release.read(page("99.1.0"))
        assertEquals(release("99.1.0"),r)
        assertEquals(r,Release.saved(r.json()))
        assertNull("the size is only for reading",Release.read(page("99.1.0").replace("MB","KB")).megabytes)
        assertEquals(Release("99.1",r.url,null),Release.saved(Release("99.1",r.url,null).json()))
        // Neither of these may end as "already the latest version".
        for (bad in listOf("<html>",page("nightly"),page("99.1.0","../../evil"),page("99.1.0").replace("aKey ","bKey ")))
            assertTrue(bad,runCatching { Release.read(bad) }.isFailure)
        assertNull(Release.saved("""{"version":"99.1","url":"https://example.org/a.apk"}"""))
        assertNull(Release.saved(null))
    }
    private val base = "https://github.com/zishuos-lab/Voltrise/releases/download"
    private val sha = "287fa22ff7e5e91bf4c0d1ed1931a9f7f1d929896e53fb32b52e8fb4e5954ffe"
    private fun answer(tag: String, url: String = "$base/$tag/Voltrise.apk", size: Long = 3301081) =
        """{"tag_name":"$tag","draft":false,"prerelease":false,"body":"text","assets":[
        {"name":"notes.txt","size":10,"browser_download_url":"$base/$tag/notes.txt","digest":null},
        {"name":"x.apk","size":$size,"digest":"sha256:$sha","browser_download_url":"$url"}]}"""

    @Test fun readsOnlyRealReleasesOfThisApp() {
        val r = Release.github(answer("v99.1.0"))!!
        assertEquals(Release("99.1.0","$base/v99.1.0/Voltrise.apk","3.1",sha),r)
        assertEquals(r,Release.saved(r.json()))
        assertTrue(r.onGitHub)
        assertFalse(release("99.1.0").onGitHub)
        assertNull("another place",Release.github(answer("v99.1.0","https://example.org/a.apk")))
        assertNull(Release.github(answer("v99.1.0","https://github.com/zishuos-lab/Voltrise.evil/releases/download/a.apk")))
        assertNull(Release.github(answer("nightly")))
        assertNull(Release.github(answer("v99.1.0",size = 900_000_000)))
        assertNull(Release.github(answer("v99.1.0").replace("\"draft\":false","\"draft\":true")))
        assertTrue(runCatching { Release.github("<html>") }.isFailure)
    }
    // null stands for a place that cannot be reached.
    private fun places(github: String?, page: String?): List<String> {
        val asked = mutableListOf<String>()
        desk.ask = { url ->
            asked += if ("github" in url) "github" else "page"
            (if ("github" in url) github else page) ?: throw java.io.IOException("offline")
        }
        return asked
    }
    @Test fun asksGitHubFirstThenTheDownloadPage() = kotlinx.coroutines.runBlocking {
        var asked = places(answer("v99.1.0"),page("99.1.0"))
        assertTrue(desk.newest()!!.onGitHub)
        assertEquals(listOf("github"),asked)
        asked = places(null,page("99.1.0"))
        assertEquals(release("99.1.0"),desk.newest())
        assertEquals(listOf("github","page"),asked)
        places(answer("v1.9.0"),page("99.1.0"))
        assertEquals("an old release does not hide the new one",release("99.1.0"),desk.newest())
        places(answer("v1.9.0"),null)
        assertEquals("GitHub alone can say that nothing is new","1.9.0",desk.newest()!!.version)
        places("<html>",null)
        assertTrue(runCatching { desk.newest() }.isFailure)
        places(null,null)
        desk.check(true)
        assertEquals(R.string.update_no_network,desk.state.value.trouble)
        assertFalse("never called the latest version",desk.state.value.checked)
    }
    private fun downloaded(first: Release, broken: Set<Boolean>): Pair<List<Boolean>,UpdateState> {
        val from = java.util.Collections.synchronizedList(mutableListOf<Boolean>())
        desk.load = { r -> from += r.onGitHub; if (r.onGitHub in broken) throw java.io.IOException("stuck") }
        desk.state.value = UpdateState(first)
        desk.download()
        ui.waitUntil(5000) { desk.state.value.step != UpdateStep.LOADING }
        return from.toList() to desk.state.value.also { desk.wanted = false }
    }
    @Test fun aStuckDownloadGoesOnFromTheOtherPlace() {
        val git = Release.github(answer("v99.1.0"))!!
        places(null,page("99.1.0"))
        var (from,s) = downloaded(git,emptySet())
        assertEquals(listOf(true),from); assertEquals(UpdateStep.READY,s.step)
        downloaded(git,setOf(true)).let { from = it.first; s = it.second }
        assertEquals(listOf(true,false),from); assertEquals(UpdateStep.READY,s.step); assertEquals(release("99.1.0"),s.release)
        downloaded(git,setOf(true,false)).let { from = it.first; s = it.second }
        assertEquals(listOf(true,false),from); assertEquals(UpdateStep.IDLE,s.step); assertEquals(R.string.update_failed,s.trouble)
        // Nothing newer on the page: it is not a replacement.
        places(null,page("1.9.0"))
        downloaded(git,setOf(true)).let { from = it.first; s = it.second }
        assertEquals(listOf(true),from); assertEquals(R.string.update_failed,s.trouble); assertEquals(git,s.release)
    }
    @Test fun comparesNumbersNotLetters() {
        assertTrue(Release.newer("1.10.0","1.9.1"))
        assertTrue(Release.newer("2.0","1.99.9"))
        assertFalse(Release.newer("1.9.1","1.10.0"))
        assertFalse(Release.newer("1.10","1.10.0"))
        assertFalse(Release.newer("1.10.0","1.10.0"))
    }
    @Test fun tellsOncePerVersion() {
        val shadow = shadowOf(manager)
        fun note(): Notification? = shadow.getNotification(Notices.UPDATE)
        desk.found(null,false)
        assertNull(note())
        shadow.setNotificationsEnabled(false)
        desk.found(release("99.0.0"),false)
        assertNull(note())
        shadow.setNotificationsEnabled(true)
        desk.found(release("99.0.0"),false)
        assertEquals("有新版本 99.0.0",note()!!.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("update",note()!!.channelId)
        val pages = shadowOf(note()!!.contentIntent).savedIntents
        assertEquals("UPDATE",pages.last().getStringExtra("screen"))
        manager.cancel(Notices.UPDATE)
        desk.found(release("99.0.0"),false)
        assertNull("the same version again",note())
        desk.found(release("99.0.1"),false)
        assertNotNull(note())
        manager.cancel(Notices.UPDATE)
        desk.found(release("99.0.2"),true)
        desk.found(release("99.0.2"),false)
        assertNull("seen on the page",note())
        // Kept for the next start, and gone once it is installed.
        desk.state.value = UpdateState()
        desk.load()
        assertEquals("99.0.2",desk.state.value.release!!.version)
        app.prefs.edit().putString("update",release(app.versionLabel()).json()).commit()
        desk.state.value = UpdateState()
        desk.load()
        assertNull(desk.state.value.release)
        assertFalse(app.prefs.contains("update"))
    }
    @Test fun looksAboutOnceADay() {
        val scheduler = app.getSystemService(android.app.job.JobScheduler::class.java)!!
        val now = System.currentTimeMillis(); val mono = SystemClock.elapsedRealtime()
        assertNotNull(scheduler.getPendingJob(UPDATE_JOB))
        assertFalse("just installed",desk.due(now,mono))
        app.prefs.edit().putLong("updateAt",now-21*3_600_000L).commit()
        assertTrue(desk.due(now,mono))
        desk.auto = false
        assertFalse(desk.due(now,mono))
        assertNull(scheduler.getPendingJob(UPDATE_JOB))
        desk.auto = true
        assertNotNull(scheduler.getPendingJob(UPDATE_JOB))
        app.prefs.edit().putLong("updateAt",now).commit()
    }
    @Test fun oneButtonAtATime() {
        ui.runOnIdle { ui.activity.setContent { VoltTheme(false) { BatteryRoot(ui.activity,Screen.UPDATE) } } }
        ui.onNodeWithText("检查新版本").assertIsEnabled()
        ui.runOnIdle { desk.state.value = UpdateState(checked = true) }
        ui.onNodeWithText("已经是最新版本").assertExists()
        ui.runOnIdle { ui.activity.installs = true; desk.state.value = UpdateState(release("99.0.0"),trouble = R.string.update_failed) }
        ui.onNodeWithText("下载中断了，请再试一次").assertExists()
        ui.onNodeWithText("打开下载页").performClick()
        assertEquals(DOWNLOAD_PAGE,shadowOf(ui.activity).nextStartedActivity.dataString)
        ui.onNodeWithText("下载并安装").assertIsEnabled()
        ui.runOnIdle { ui.activity.installs = false; desk.state.value = UpdateState(release("99.0.0")) }
        ui.onNodeWithText("有新版本 99.0.0").assertExists()
        ui.onNodeWithText("去打开开关").performClick()
        assertEquals(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,shadowOf(ui.activity).nextStartedActivity.action)
        ui.onNodeWithText("下载并安装").assertDoesNotExist()
        ui.runOnIdle { desk.state.value = UpdateState(release("99.0.0"),UpdateStep.LOADING,42) }
        ui.onNodeWithText("正在下载 42%").assertExists()
        ui.runOnIdle { desk.wanted = false; desk.state.value = UpdateState(release("99.0.0"),UpdateStep.READY) }
        ui.onNodeWithText("安装").assertIsEnabled()
        ui.runOnIdle { ui.activity.setContent { VoltTheme(false) { BatteryRoot(ui.activity,Screen.SETTINGS) } } }
        ui.onNodeWithText("有新版本 99.0.0").assertExists()
    }
    @Test fun theSystemsAnswerIsHandled() {
        val receiver = InstallReceiver()
        fun answer(status: Int, more: Intent.() -> Unit = {}) = receiver.onReceive(app,Intent().putExtra(PackageInstaller.EXTRA_STATUS,status).apply(more))
        ui.runOnIdle {
            desk.state.value = UpdateState(release("99.0.0"),UpdateStep.READY)
            answer(PackageInstaller.STATUS_FAILURE_ABORTED)
            assertEquals("the user said no",UpdateStep.READY,desk.state.value.step)
            answer(PackageInstaller.STATUS_PENDING_USER_ACTION) { putExtra(Intent.EXTRA_INTENT,Intent("ask")) }
            assertEquals("ask",shadowOf(app).nextStartedActivity.action)
            answer(PackageInstaller.STATUS_FAILURE_CONFLICT)
            assertEquals(R.string.update_not_installed,desk.state.value.trouble)
        }
    }
    // The system's message after an update can get lost, a job then starts the recorder.
    @Test fun aJobLooksAfterTheRecorderDuringAnUpdate() = ui.runOnIdle {
        val jobs = app.getSystemService(android.app.job.JobScheduler::class.java)!!
        fun waiting() = jobs.getPendingJob(AFTER_JOB)
        fun fire(tries: Int, from: Long) {
            jobs.cancel(AFTER_JOB)
            app.look(AFTER_JOB,android.os.PersistableBundle().apply { putInt("tries",tries); putLong("from",from) })
        }
        val own = app.packageManager.getPackageInfo(app.packageName,0).longVersionCode
        app.enabled = false
        app.watchUpdate()
        assertNull("switched off stays off",waiting())
        app.enabled = true
        app.watchUpdate()
        assertTrue(waiting()!!.isPersisted)
        assertEquals(own,waiting()!!.extras.getLong("from"))
        InstallReceiver().onReceive(app,Intent().putExtra(PackageInstaller.EXTRA_STATUS,PackageInstaller.STATUS_FAILURE_ABORTED))
        assertNull("the user said no",waiting())
        // Still the old version: look again later, but not for ever.
        fire(3,own); assertEquals(2,waiting()!!.extras.getInt("tries"))
        fire(1,own); assertNull(waiting())
        // The new version runs: start the recorder and stop looking.
        app.running.value = false; app.recorderStart.clear()
        while (shadowOf(app).nextStartedService != null) Unit
        fire(3,own-1)
        assertEquals(CollectorService::class.java.name,shadowOf(app).nextStartedService.component!!.className)
        assertNull(waiting())
    }
}
