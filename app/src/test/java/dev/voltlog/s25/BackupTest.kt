package dev.voltlog.s25

import android.app.NotificationManager
import android.os.Build
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE) // measures real text
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37],qualifiers = "zh-rCN-w360dp-h740dp-xxhdpi")
class BackupTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.app
    private val now = System.currentTimeMillis()
    private val hour = 3600_000L

    private fun charge(start: Long, hours: Int = 1, closed: Boolean = true) = Session(start,1,40,2_000_000,
        start + hours*hour,777,80,3_900_000,1234.5,true,38.25,span=hours*hour,screenTime=60_000,netIntegral=1900.125,
        covered=hours*hour-5,verified=hours*hour-9,countChanges=40,mode=Mode.SUPER,basis=Basis.BROADCAST,evidenceWatts=25.0,
        peakW=22.75,closed=closed,estimatedCapacity=if (closed) 4875.5 else null,notified=true,
        signals="1/3/true/1/38=$hour;2////=5")
    private fun point(t: Long, level: Int = 50) = Point(t,level,-350.5,31.5,3900,0,-350500,2_500_000)
    private fun file(sessions: List<Session> = emptyList(), points: List<Point> = emptyList(),
                     model: String = Build.MODEL, brand: String = Build.MANUFACTURER, names: Map<String,Taught> = emptyMap()) =
        BackupFile(brand,model,null,names,sessions,points)
    private fun bytes(f: BackupFile) = ByteArrayOutputStream().also { out ->
        runBlocking { BackupFormat.write(out,"test",now,f) { add -> f.points.chunked(2).forEach { add(it) } } }
    }.toByteArray()
    private fun read(b: ByteArray) = BackupFormat.read(ByteArrayInputStream(b),now)
    private fun zip(text: String) = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(text.toByteArray()) } }.toByteArray()
    private fun refused(b: ByteArray) = try { read(b); null } catch (e: BackupProblem) { e.message }

    @Test fun everyFieldSurvivesTheFile() {
        val empty = Session(now-9*hour,0,60,null,now-8*hour,0,55,null,null,false,null,span=hour,closed=true,counterOk=false)
        val f = BackupFile("samsung","SM-X",5000,mapOf("1/9/true/38/" to Taught("超级快充 \"2.0\"",5)),
            listOf(empty,charge(now-5*hour)),
            listOf(point(now-hour),Point(now-2*hour,49,null,null,null,1,null,null),Point(now-3*hour,0,0.0,-5.0,9000,8,1,0,true),point(now-4*hour).copy(screen=false)))
        assertEquals(f,read(bytes(f)))
    }

    @Test fun damagedForeignAndNewerFilesAreRefused() {
        val good = bytes(file(listOf(charge(now-5*hour)),listOf(point(now-hour))))
        for (bad in listOf(ByteArray(0),"hello".toByteArray(),good.copyOf(good.size/2),good.copyOf(good.size-12),
            zip("{}"),zip("[1,2]"),zip("{\"format\":\"other\",\"version\":1}"),
            zip("{\"format\":\"voltrise-records\",\"version\":1,\"sessions\":[{}]}"),
            zip("{\"format\":\"voltrise-records\",\"version\":1,\"points\":[[\"x\"]]}")))
            assertTrue(refused(bad)!!.startsWith("这个文件打不开"))
        assertTrue(refused(zip("{\"format\":\"voltrise-records\",\"version\":3}"))!!.contains("请先更新"))
        // Unknown additions of the same version are skipped.
        assertEquals(0,read(zip("{\"format\":\"voltrise-records\",\"version\":1,\"more\":{\"a\":[1]}}")).sessions.size)
    }

    // Files exported by 1.7.0 have eight values for each point.
    @Test fun filesFromTheFirstFormatStillOpen() {
        val f = read(zip("{\"format\":\"voltrise-records\",\"version\":1,\"points\":[[${now-hour},50,-350.5,31.5,3900,0,-350500,2500000]]}"))
        assertEquals(listOf(point(now-hour)),f.points)
        assertNull(f.points.single().screen)
    }

    @Test fun impossibleRowsAreDropped() {
        val s = charge(now-5*hour)
        val f = file(listOf(s,s.copy(start=now-3*hour,last=now-4*hour),s.copy(start=now+hour,last=now+2*hour),
            s.copy(start=now-2*hour,last=now-hour,level=140),s.copy(start=5,last=9),s.copy(start=now-20*hour,last=now-19*hour,kind=7)),
            listOf(point(now-hour),point(now+hour),point(now-2*hour,101)))
        val r = read(bytes(f))
        assertEquals(listOf(s),r.sessions)
        assertEquals(1,r.points.size)
    }

    @Test fun ownRecordsWinAndPhonesAreNeverMixed() {
        val local = listOf(charge(now-10*hour,2),charge(now-3*hour,1,closed=false).copy(last=now-2*hour))
        val before = charge(now-20*hour)
        val inside = charge(now-9*hour)
        val crossing = charge(now-11*hour,2)
        val touching = charge(now-8*hour)          // starts exactly where a local one ended
        val whileOpen = charge(now-hour-1000)      // the open local record runs until now
        val times = listOf(now-31*24*hour,now-20*hour,now-10*hour-10*60_000,now-9*hour,now-5*hour,now-2*hour)
        val f = file(listOf(before,inside,crossing,touching,whileOpen),times.map { point(it) })
        val same = newRecords(f,true,local,now)
        assertEquals(listOf(before,touching),same.sessions)
        assertEquals(listOf(now-20*hour,now-10*hour-10*60_000,now-5*hour),same.points.map { it.time })
        val other = newRecords(f,false,local,now)
        assertEquals(listOf(before,touching).map { it.copy(peakW=null,estimatedCapacity=null) },other.sessions)
        assertEquals(listOf(now-20*hour,now-5*hour),other.points.map { it.time })
        assertEquals(f,newRecords(f,true,emptyList(),now).copy(points=f.points))
    }

    private fun <T> db(block: suspend () -> T): T = runBlocking { block() }
    // Importing finishes on the main thread, so the test must not block it.
    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    private fun merge(f: BackupFile, same: Boolean): BackupState {
        val desk = app.backup
        val job = kotlinx.coroutines.GlobalScope.async(kotlinx.coroutines.Dispatchers.IO) { desk.merge(f,same) }
        ui.waitUntil(20_000) { shadowOf(android.os.Looper.getMainLooper()).idle(); job.isCompleted }
        return runBlocking { job.await() }
    }

    @Test fun exportThenImportAddsOnceAndKeepsHealthApart() {
        app.setDesign(5000)
        val old = charge(now-30*hour)
        val open = Session(now-2*hour,0,80,null,now-hour,5,70,null,null,true,30.0,span=hour)
        db { app.dao.store(old) }; db { app.dao.store(open) }
        db { app.dao.sample(point(now-29*hour)) }; db { app.dao.sample(point(now-hour)) }
        val out = ByteArrayOutputStream()
        assertEquals(1,db { app.backup.store(out,now) })
        val saved = read(out.toByteArray())
        assertEquals(5000,saved.design)
        assertEquals(listOf(old,open.finish(true)),saved.sessions)
        assertEquals(2,saved.points.size)

        // The same phone: nothing is new, and the record in progress stays open.
        assertTrue(merge(saved,true).message!!.contains("没有重复添加"))
        assertEquals(open,db { app.dao.open() })
        assertEquals(0,app.backup.imports.value)

        // Emptied, as after a reinstall: everything returns and health is back.
        app.db.openHelper.writableDatabase.apply { execSQL("DELETE FROM sessions"); execSQL("DELETE FROM samples") }
        app.setDesign(null)
        assertEquals("已导入 1 次充电记录。",merge(saved,true).message)
        assertEquals(saved.sessions,db { app.dao.allSessions() })
        assertEquals(5000,app.design.value.mah)
        assertEquals(1,app.backup.imports.value)
        assertTrue(merge(saved,true).message!!.contains("没有重复添加"))

        // Another phone: the record is shown, its battery is not used.
        app.db.openHelper.writableDatabase.execSQL("DELETE FROM sessions")
        merge(saved.copy(names=mapOf("k" to Taught("名字",1))),false)
        assertNull(db { app.dao.allSessions() }.first().estimatedCapacity)
        assertNull(db { app.dao.allSessions() }.first().peakW)
        assertEquals("名字",BrandCharging.learned["k"]?.name)
        app.teach("k","我的")
        merge(saved.copy(names=mapOf("k" to Taught("别的",9))),false)
        assertEquals("我的",BrandCharging.learned["k"]?.name)
    }

    @Test fun chosenFileIsWrittenAndReadBack() {
        fun done(): BackupState {
            ui.waitUntil(20_000) { shadowOf(android.os.Looper.getMainLooper()).idle(); app.backup.state.value.busy == null }
            return app.backup.state.value
        }
        db { app.dao.store(charge(now-30*hour)) }
        db { app.dao.sample(point(now-29*hour)) }
        val target = java.io.File(app.cacheDir,"picked.voltrise").apply { writeText("x".repeat(100_000)) } // longer, to be replaced
        app.backup.save(android.net.Uri.fromFile(target))
        assertEquals("已导出，共 1 次充电记录。",done().message)
        assertEquals(1,read(target.readBytes()).points.size)
        assertTrue(app.cacheDir.listFiles()!!.none { it.name.startsWith("records") }) // the draft is gone
        app.backup.open(android.net.Uri.fromFile(target))
        assertEquals(1,done().pending!!.charges)
        app.backup.add(true)
        assertTrue(done().message!!.contains("没有重复添加"))
        target.writeText("not a record")
        app.backup.open(android.net.Uri.fromFile(target))
        assertTrue(done().failed)
        assertNull(app.backup.state.value.pending)
        app.backup.save(android.net.Uri.fromFile(java.io.File(app.cacheDir,"no/such/folder")))
        assertTrue(done().message!!.startsWith("没有导出成功"))
    }

    @Test fun importAsksWhichPhoneOnlyForTheSameModel() {
        val host = ui.activity
        ui.runOnIdle {
            app.prefs.edit().putBoolean("intro",true).commit()
            host.setContent { VoltTheme { BatteryRoot(host,Screen.BACKUP) } }
        }
        ui.onNodeWithText("导出").assertIsEnabled()
        ui.runOnIdle { app.backup.state.value = BackupState(pending = file(listOf(charge(now-5*hour)))) }
        ui.onNodeWithText("导入").assertIsNotEnabled()
        ui.onNodeWithText("就是这台手机").performClick()
        ui.onNodeWithText("导入").assertIsEnabled()
        ui.onNodeWithText("取消").performClick()
        assertNull(app.backup.state.value.pending)
        ui.runOnIdle { app.backup.state.value = BackupState(pending = file(listOf(charge(now-5*hour)),model="Pixel 99")) }
        ui.onNodeWithText("就是这台手机").assertDoesNotExist()
        ui.onNodeWithText("Pixel 99").assertExists()
        ui.onNodeWithText("导入").performClick()
        ui.waitUntil(10_000) { app.backup.state.value.message != null }
        ui.onNodeWithText("已导入 1 次充电记录。").assertExists()
    }

    @Test fun startAfterSwitchingOffStillShowsThePromisedNotification() {
        app.enabled = false
        val c = Robolectric.buildService(CollectorService::class.java).create()
        val shadow = shadowOf(c.get())
        assertEquals(101,shadow.lastForegroundNotificationId)
        assertTrue(shadow.isForegroundStopped)
        assertTrue(shadow.isStoppedBySelf)
        assertFalse(app.running.value)
        c.destroy()
    }

    @Test fun unchangedWordsDoNotRepostTheNotification() {
        app.enabled = true
        val c = Robolectric.buildService(CollectorService::class.java).create()
        try {
            val notices = Notices(c.get())
            notices.start()
            val manager = shadowOf(app.getSystemService(NotificationManager::class.java)!!)
            val raw = Raw(now,0,1,51,android.os.BatteryManager.BATTERY_STATUS_DISCHARGING,4000,30.0,0,-763,5_100_000,null,null,emptyMap(),"")
            val s = Session(now-1000,0,51,null,now,1000,51,null,null,true,30.0,span=1000)
            val live = Live(raw,s,-763.0,-3.052,Eta.UNKNOWN,null,null,Calibration(),true,ChargePercent(51.0,LevelSource.WHOLE))
            notices.update(live)
            val first = manager.getNotification(101)
            notices.update(live.copy(watts=-4.0))
            assertSame(first,manager.getNotification(101))
            notices.update(live.copy(raw=raw.copy(level=50)))
            assertNotSame(first,manager.getNotification(101))
        } finally { app.enabled = false; c.destroy() }
    }

    // Doubled text on a narrow phone: every choice stays on one line and can still be pressed.
    @Test fun rangeButtonsUseMoreLinesForLargeText() {
        var chosen = 0
        fun show(scale: Float) = ui.runOnIdle {
            ui.activity.setContent { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,scale)) {
                VoltTheme { Sheet { Segments(listOf("1 小时","6 小时","24 小时","7 天","30 天"),chosen) { chosen = it }
                    TimeAxis(listOf("00:00","04:07","08:15","12:23"),Modifier.width(androidx.compose.ui.unit.Dp(230f))) } }
            } }
        }
        fun top(text: String) = ui.onNodeWithText(text).getUnclippedBoundsInRoot().top
        show(1f)
        assertEquals(top("1 小时"),top("30 天"))
        ui.onNodeWithText("04:07").assertExists()
        show(2f)
        assertTrue(top("30 天") > top("1 小时"))
        ui.onNodeWithText("04:07").assertDoesNotExist()
        ui.onNodeWithText("12:23").assertExists()
        ui.onNodeWithText("30 天").performClick()
        assertEquals(4,chosen)
    }
}
