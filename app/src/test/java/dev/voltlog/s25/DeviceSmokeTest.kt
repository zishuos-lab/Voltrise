package dev.voltlog.s25

import android.content.Intent
import android.app.Notification
import android.app.NotificationManager
import androidx.activity.compose.setContent
import androidx.compose.runtime.key
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.runtime.mutableStateOf
import java.time.LocalDate
import java.time.ZoneId
import android.os.BatteryManager as BM
import android.os.Looper
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.*
import android.graphics.Bitmap
import android.graphics.Canvas
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35,36,37],qualifiers = "zh-rCN-w411dp-h891dp-xxhdpi")
class DeviceSmokeTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test @Config(sdk = [37],qualifiers = "zh-rCN-sw600dp-w800dp-h1100dp-night-xhdpi")
    fun gapTablet() = checkGapScreen(true)

    @Test @Config(sdk = [37],qualifiers = "zh-rCN-sw360dp-w360dp-h740dp-night-xxhdpi")
    fun gapPhone() = checkGapScreen(false)

    private fun checkGapScreen(tablet: Boolean) {
        val host = ui.activity
        val app = host.app
        val prefix = if (tablet) "tablet" else "phone"
        val page = mutableStateOf(Screen.BATTERY)
        val now = System.currentTimeMillis()
        val gap = RecordingGap(now-735000,now,StopReason.SYSTEM)
        val raw = Raw(now,0,1,51,BM.BATTERY_STATUS_DISCHARGING,4000,30.0,0,-763,5100000,null,null,
            emptyMap(),"")
        val session = Session(now-1000,0,51,null,now,1000,51,null,null,true,30.0,span=1000)
        val live = Live(raw,session,-763.0,-3.052,Eta.UNKNOWN,null,null,Calibration(),true,
            ChargePercent(51.0,LevelSource.WHOLE))
        org.robolectric.shadows.ShadowBuild.setManufacturer(if (tablet) "HONOR" else "Xiaomi")
        ui.runOnIdle {
            host.allowed=true
            host.unrestricted=true
            app.live.value=live
            app.prefs.edit().putBoolean("intro",true).commit()
            app.recordingHistory.record(gap)
            host.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,1.3f)) {
                    VoltTheme(true) { key(page.value) { BatteryRoot(host,page.value) } }
                }
            }
        }
        ui.onNodeWithText("记录中断了 13 分钟").assertExists()
        ui.onNodeWithText("系统为了省电",substring=true).assertExists()
        ui.onNodeWithText("让风景跟着天气变").assertDoesNotExist()
        ui.onNodeWithText("去设置").performScrollTo().assertIsDisplayed()
        screenshot("$prefix-gap-")
        ui.onNodeWithText("实际消耗可能更多",substring=true).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText(if (tablet) "去设置" else "知道了").performScrollTo().performClick()
        if (tablet) assertEquals(Screen.ACCESS.name,shadowOf(host).nextStartedActivity.getStringExtra("screen"))
        ui.onNodeWithText("记录中断了 13 分钟").assertDoesNotExist()
        ui.onNodeWithText("让风景跟着天气变").assertExists()
        ui.runOnIdle { page.value=Screen.ACCESS }
        val title = if (tablet) "启动管理" else "自启动和后台运行"
        ui.onNodeWithText(title).assertExists()
        ui.onNodeWithText("从不自动休眠的应用程序").assertDoesNotExist()
        ui.onNodeWithText(if (tablet) "不同平板的菜单" else "不同手机的菜单",substring=true).assertExists()
        ui.onNodeWithText("锁形图标",substring=true).assertExists()
        screenshot("$prefix-guide-")
        ui.onNodeWithText("记录中断了 1 次",substring=true).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("系统为了省电",substring=true).performScrollTo().assertIsDisplayed()
        screenshot("$prefix-summary-")
        ui.onNodeWithText(title).performScrollTo().performClick()
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,shadowOf(host).nextStartedActivity.action)
        ui.runOnIdle { page.value=Screen.BATTERY }
        ui.onNodeWithText("记录中断了 13 分钟").assertDoesNotExist()
        ui.runOnIdle { page.value=Screen.ABOUT }
        ui.runOnIdle { app.prefs.edit().putBoolean("intro",false).commit(); page.value=Screen.BATTERY }
        ui.onNodeWithText(title).assertExists()
    }

    @Test @Config(sdk=[37])
    fun gapHistoryPersistsAndLimitsPrompts() {
        val prefs = ui.activity.app.prefs
        val time = System.currentTimeMillis()
        val log = RecordingHistory(prefs,time)
        val first = RecordingGap(time-800000,time,StopReason.SYSTEM)
        log.record(first)
        assertEquals(first,log.claim(time))
        val reopened = RecordingHistory(prefs,time)
        assertNull(reopened.claim(time+2*DAY_MS))
        val second = first.copy(start=time+5000,end=time+900000,reason=StopReason.ERROR)
        reopened.record(second)
        assertNull(reopened.claim(time+DAY_MS-1))
        assertEquals(second,RecordingHistory(prefs,time+DAY_MS).claim(time+DAY_MS))
        reopened.record(RecordingGap(time+DAY_MS,time+2*DAY_MS,StopReason.REBOOT))
        assertNull(reopened.claim(time+3*DAY_MS))
        val stopped = RecordingGap(time+2*DAY_MS+1,time+3*DAY_MS,StopReason.USER)
        reopened.record(stopped)
        assertEquals(stopped,reopened.claim(time+3*DAY_MS))
        assertEquals(4,RecordingHistory(prefs,time+3*DAY_MS).gaps.value.size)
        assertTrue(RecordingHistory(prefs,time+33*DAY_MS).gaps.value.isEmpty())
    }

    @Test @Config(sdk=[37])
    fun gapJobCannotOverrideSwitchOrDuplicateStarts() {
        val app = ui.activity.app
        val scheduler = requireNotNull(app.getSystemService(android.app.job.JobScheduler::class.java))
        val shadow=shadowOf(app)
        app.enabled=true
        val task = requireNotNull(scheduler.getPendingJob(RECOVERY_JOB))
        assertTrue(task.isPersisted)
        assertEquals(900000L,task.intervalMillis)
        // A phone that comes from an older version still has the longer interval.
        scheduler.schedule(android.app.job.JobInfo.Builder(RECOVERY_JOB,task.service).setPeriodic(1800000L).setPersisted(true).build())
        app.syncRecovery()
        assertEquals(900000L,scheduler.getPendingJob(RECOVERY_JOB)!!.intervalMillis)
        assertEquals(RecoveryJob::class.java.name,task.service.className)
        app.running.value=true
        app.restoreRecorder()
        assertNull(shadow.nextStartedService)
        app.running.value=false
        app.restoreRecorder()
        app.restoreRecorder()
        assertEquals(CollectorService::class.java.name,shadow.nextStartedService.component!!.className)
        assertNull(shadow.nextStartedService)
        app.monitor(false)
        assertNull(scheduler.getPendingJob(RECOVERY_JOB))
        app.restoreRecorder()
        BootReceiver().onReceive(app,Intent(Intent.ACTION_BOOT_COMPLETED))
        assertFalse(app.enabled)
        assertNull(shadow.nextStartedService)
    }

    @Test @Config(sdk=[37])
    fun gapUpgrade161PreservesCalibrationHistoryAndActiveSession() {
        val app=ui.activity.app
        val now=System.currentTimeMillis()
        val mono=android.os.SystemClock.elapsedRealtime()
        app.prefs.edit().putInt("limit",89).putInt("designMah",5000)
            .putString("detected","MICRO").putString("counterUnit","MICRO")
            .putString("counterDirection","POS").putBoolean("moving",true)
            .putInt("checks",17).putInt("in",6).putInt("out",6).putBoolean("cross",true)
            .putBoolean("enabled",true).commit()
        app.loadSavedSettings()
        val open = Session(now-300000,1,54,2700000,now,mono,55,2750000,500.0,true,30.0,span=300000)
        val history = open.copy(start=now-600000,closed=true)
        runBlocking {
            app.dao.store(history)
            app.dao.store(open)
            app.dao.sample(Point(now-1000,55,500.0,30.0,4000,1,500000,2750000))
        }
        val bm=shadowOf(requireNotNull(app.getSystemService(BM::class.java)))
        bm.setIntProperty(BM.BATTERY_PROPERTY_CURRENT_NOW,500000)
        bm.setIntProperty(BM.BATTERY_PROPERTY_CHARGE_COUNTER,2750000)
        @Suppress("DEPRECATION")
        app.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BM.EXTRA_PLUGGED,1)
            .putExtra(BM.EXTRA_LEVEL,55).putExtra(BM.EXTRA_SCALE,100).putExtra(BM.EXTRA_VOLTAGE,4000)
            .putExtra(BM.EXTRA_STATUS,BM.BATTERY_STATUS_CHARGING))
        BootReceiver().onReceive(app,Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        val service=Robolectric.buildService(CollectorService::class.java).create()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            ui.waitUntil(10000) { app.live.value != null || app.issue.value != null }
            assertNull(app.issue.value)
            assertEquals(open.start,app.live.value!!.session.start)
            assertEquals(89,app.config.value.limit)
            assertEquals(17,app.calibration.value.checks)
            assertTrue(app.calibration.value.both)
            assertEquals(500.0,app.live.value!!.ma!!,.001)
            assertTrue(app.recordingHistory.gaps.value.isEmpty())
            runBlocking {
                assertEquals(history,app.dao.sessions(true,10).first().single())
                assertEquals(1,app.dao.readings(now-1000,now-1000).size)
                assertEquals(3,app.db.openHelper.readableDatabase.version)
            }
        } finally { service.destroy(); app.enabled=false }
    }

    @Test @Config(sdk=[37])
    fun gapServiceReadsSystemExitAndSplitsExactlyOnce() {
        val app = ui.activity.app
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMinutes(25))
        val now = System.currentTimeMillis()
        val last = now-735000
        val mono = android.os.SystemClock.elapsedRealtime()
        val open = Session(last-60000,0,60,3000000,last,mono-735000,60,3000000,-500.0,true,30.0,span=60000)
        runBlocking {
            app.dao.store(open)
            app.dao.sample(Point(last,60,-500.0,30.0,4000,0,-500000,3000000))
        }
        val am = shadowOf(requireNotNull(app.getSystemService(android.app.ActivityManager::class.java)))
        fun exit(name: String,reason: Int,at: Long) {
            am.addApplicationExitInfo(org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder
                .newBuilder().setProcessName(name).setPackageUid(app.applicationInfo.uid)
                .setPid(123).setReason(reason).setStatus(9).setTimestamp(at).build())
        }
        exit(app.packageName+":other",4,last+1)
        exit(app.packageName,2,last+1000)
        @Suppress("DEPRECATION")
        app.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BM.EXTRA_PLUGGED,0)
            .putExtra(BM.EXTRA_LEVEL,51).putExtra(BM.EXTRA_SCALE,100).putExtra(BM.EXTRA_VOLTAGE,4000)
            .putExtra(BM.EXTRA_STATUS,BM.BATTERY_STATUS_DISCHARGING))
        app.enabled=true
        val controller=Robolectric.buildService(CollectorService::class.java).create()
        try {
            repeat(2) { controller.get().onStartCommand(Intent(),0,it+1) }
            shadowOf(Looper.getMainLooper()).idle()
            ui.waitUntil(10000) { app.live.value != null || app.issue.value != null }
            assertNull(app.issue.value)
            val gap = app.recordingHistory.gaps.value.single()
            assertEquals(last,gap.start)
            assertEquals(StopReason.SYSTEM,gap.reason)
            assertEquals("13 分钟",missingTime(gap.end-gap.start))
            runBlocking {
                assertEquals(open.finish(true),app.dao.sessions(false,10).first().single())
                assertEquals(51,app.dao.open()!!.initial)
                assertEquals(gap.end,app.dao.open()!!.start)
            }
            assertEquals(gap,RecordingHistory(app.prefs).gaps.value.single())
            controller.get().onStartCommand(Intent(CollectorService.STOP),0,3)
            assertFalse(app.enabled)
            assertNull(app.getSystemService(android.app.job.JobScheduler::class.java)!!.getPendingJob(RECOVERY_JOB))
        } finally { controller.destroy(); app.enabled=false }
    }

    private fun screenshot(label: String) {
        val dir = System.getenv("VOLTLOG_TEST_SHOTS") ?: return
        val bmp = ui.runOnIdle {
            val v = ui.activity.window.decorView
            Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        }
        File(dir, label + android.os.Build.VERSION.SDK_INT + ".png").outputStream().use {
            bmp.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
        }
    }

    @Test fun startMonitorInspectPagesAndVerifyNotifications() {
        val app = ui.activity.app
        app.setDesign(5000)
        assertEquals(37,app.applicationInfo.targetSdkVersion)
        val requested = app.packageManager.getPackageInfo(app.packageName,android.content.pm.PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty()
        assertTrue("android.permission.INTERNET" in requested) // version check, and the weather landscape once the user agrees
        assertFalse("android.permission.ACCESS_FINE_LOCATION" in requested)
        assertFalse("android.permission.ACCESS_BACKGROUND_LOCATION" in requested)
        assertFalse(app.sky.state.value.on)
        assertFalse(app.bridge.state.value.ready)
        val propertyDump = Probe(app).properties()
        assertTrue(propertyDump.contains("10  STATE_OF_HEALTH"))
        assertTrue(propertyDump.contains("11  SERIAL_NUMBER = 已隐藏"))
        assertEquals(android.os.Build.VERSION.SDK_INT >= 37,propertyDump.contains("15  VOLTAGE_MIN_DESIGN"))
        val bm = requireNotNull(app.getSystemService(BM::class.java))
        val shadow = shadowOf(bm)
        shadow.setIntProperty(BM.BATTERY_PROPERTY_CURRENT_NOW, 3000000)
        shadow.setIntProperty(BM.BATTERY_PROPERTY_CHARGE_COUNTER, 3250000)
        val intent = Intent(Intent.ACTION_BATTERY_CHANGED).apply {
            putExtra(BM.EXTRA_PLUGGED,1); putExtra(BM.EXTRA_LEVEL,65); putExtra(BM.EXTRA_SCALE,100)
            putExtra(BM.EXTRA_VOLTAGE,4100); putExtra(BM.EXTRA_TEMPERATURE,317)
            putExtra(BM.EXTRA_STATUS,BM.BATTERY_STATUS_CHARGING)
            putExtra(BM.EXTRA_CYCLE_COUNT,110)
            putExtra("max_charging_current",4500000)
            putExtra("max_charging_voltage",10000000)
            putExtra("test_samsung_field",11)
        }
        @Suppress("DEPRECATION")
        app.sendStickyBroadcast(intent)
        val first = requireNotNull(Probe(app).read(intent))
        assertEquals(110, first.cycles)
        assertEquals(45.0, first.limit!!,0.001)
        assertTrue(first.typedExtras.contains("test_samsung_field = 11"))
        app.configure(Config(direction = Polarity.POS, scale = Scale.MICRO))
        screenshot("intro")
        ui.onNodeWithText("开始监测").performScrollTo().performClick()
        ui.waitForIdle()
        app.getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
            android.app.NotificationChannel("live","实时监测",NotificationManager.IMPORTANCE_LOW))
        val controller = Robolectric.buildService(CollectorService::class.java).create()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            ui.waitUntil(10000) { app.live.value != null || app.issue.value != null }
            assertNull(app.issue.value,app.issue.value)
            assertEquals(Mode.SUPER2, app.live.value?.session?.mode)
            assertEquals(12.3, app.live.value!!.watts!!,0.001)
            assertEquals("正在识别",modeTitle(app.live.value!!.session,"samsung"))
            assertFalse(app.live.value!!.draining)
            ui.onNodeWithTag("liveWatts",useUnmergedTree = true).assertTextEquals("充入 12.30 W")
            ui.onNodeWithTag("levelPercent",useUnmergedTree=true).assertTextEquals("65%")
            screenshot("charging")
            val notices = shadowOf(requireNotNull(app.getSystemService(NotificationManager::class.java)))
            val ongoing = notices.getNotification(101)
            assertEquals(Notification.VISIBILITY_SECRET,ongoing.visibility)
            assertEquals("65% · 充电中",ongoing.extras.getCharSequence(Notification.EXTRA_TITLE))
            assertNull(ongoing.extras.getCharSequence(Notification.EXTRA_TEXT))
            assertEquals("live",ongoing.channelId)
            fun postLevel(n: Int,text: String) {
                val changed = Intent(intent).putExtra(BM.EXTRA_LEVEL,n).putExtra(BM.EXTRA_SCALE,10000)
                @Suppress("DEPRECATION")
                app.sendStickyBroadcast(changed)
                shadowOf(Looper.getMainLooper()).idle()
                ui.waitUntil(10000) {
                    app.live.value?.raw?.reportedLevel == n &&
                        notices.getNotification(101)?.extras?.getCharSequence(Notification.EXTRA_TITLE)
                            ?.startsWith(text) == true
                }
                ui.onNodeWithTag("levelPercent",useUnmergedTree=true).assertTextEquals(text)
                assertNull(notices.getNotification(101).extras.getCharSequence(Notification.EXTRA_SUB_TEXT))
            }
            postLevel(8460,"84%")
            assertNull(notices.getNotification(102))
            postLevel(8500,"85%")
            assertEquals(Notification.VISIBILITY_PUBLIC,notices.getNotification(102).visibility)
            assertEquals("电量已到 85%",notices.getNotification(102).extras.getCharSequence(Notification.EXTRA_TITLE))
            val hot=Intent(intent).putExtra(BM.EXTRA_LEVEL,85).putExtra(BM.EXTRA_TEMPERATURE,430)
            @Suppress("DEPRECATION")
            app.sendStickyBroadcast(hot)
            shadowOf(Looper.getMainLooper()).idle()
            ui.waitUntil(10000) { notices.getNotification(103) != null }
            assertEquals(Notification.VISIBILITY_PUBLIC,notices.getNotification(103).visibility)
            val start = app.live.value!!.session.start
            app.prefs.edit().putBoolean("privateLive",true).commit()
            ui.runOnIdle {
                controller.get().onStartCommand(Intent(CollectorService.PRIVATE_CHANNEL),0,2)
            }
            assertEquals("live_secret",notices.getNotification(101).channelId)
            assertEquals(Notification.VISIBILITY_SECRET,notices.getNotification(101).visibility)
            assertNull(app.getSystemService(NotificationManager::class.java)!!.getNotificationChannel("live"))
            assertEquals(start,app.live.value!!.session.start)
            assertTrue(app.running.value)
            assertNotNull(notices.getNotification(102))
            assertNotNull(notices.getNotification(103))
            ui.onNodeWithContentDescription("设置").performClick()
            val next = shadowOf(ui.activity).nextStartedActivity
            assertEquals(DetailsActivity::class.java.name,next.component!!.className)
            assertEquals(Screen.SETTINGS.name,next.getStringExtra("screen"))
            shadow.setIntProperty(BM.BATTERY_PROPERTY_CURRENT_NOW,-450000)
            val unplugged = Intent(intent).putExtra(BM.EXTRA_PLUGGED,0)
                .putExtra(BM.EXTRA_STATUS,BM.BATTERY_STATUS_DISCHARGING)
            @Suppress("DEPRECATION")
            app.sendStickyBroadcast(unplugged)
            shadowOf(Looper.getMainLooper()).idle()
            ui.waitUntil(10000) { app.live.value?.session?.kind == 0 }
            assertNull(notices.getNotification(102))
            assertTrue(app.live.value!!.watts!! < 0)
            runBlocking {
                assertEquals(0,app.dao.open()?.kind)
                assertTrue(app.dao.trends(0,System.currentTimeMillis()+1000,15000).isNotEmpty())
            }
            val screen = mutableStateOf(Screen.SETTINGS)
            ui.runOnIdle {
                val host = ui.activity
                host.setContent { VoltTheme { key(screen.value) { BatteryRoot(host,screen.value) } } }
            }
            ui.onNodeWithText("持续监测").assertExists()
            screenshot("settings")
            ui.onNodeWithText("历史记录").performScrollTo().performClick()
            assertEquals(Screen.HISTORY.name,shadowOf(ui.activity).nextStartedActivity.getStringExtra("screen"))
            fun visit(destination: Screen,expected: String,file: String) {
                ui.runOnIdle { screen.value = destination }
                ui.onNodeWithText(expected).assertExists()
                screenshot(file)
            }
            visit(Screen.HEALTH,"循环次数","healthEmpty")
            ui.onNodeWithText("正在了解你的电池").assertExists()
            ui.onNodeWithText("0 / 10").assertDoesNotExist()
            visit(Screen.LIVE,"耗电功率","live")
            visit(Screen.HISTORY,"近 7 天充电","history")
            visit(Screen.USAGE,"打开系统电池用量","apps")
            visit(Screen.ABOUT,"版本号","aboutLocked")
            repeat(6) { ui.onNodeWithText("版本号").performClick() }
            ui.onNodeWithText("真机调试").assertDoesNotExist()
            ui.onNodeWithText("版本号").performClick()
            ui.onNodeWithText("真机调试").performClick()
            assertEquals(Screen.DEBUG.name,shadowOf(ui.activity).nextStartedActivity.getStringExtra("screen"))
            visit(Screen.DEBUG,"读数快照","debug")
            visit(Screen.REMINDERS,"目标电量","alerts")
            org.robolectric.shadows.ShadowBuild.setManufacturer("samsung")
            visit(Screen.ACCESS,"从不自动休眠的应用程序","access")
            ui.onNodeWithText("后台使用限制",substring=true).assertExists()
            visit(Screen.LINK,"连接并请求授权","link")
            ui.onNodeWithText("连接并请求授权").performScrollTo().performClick()
            ui.runOnIdle {
                val prompt = org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                assertTrue(prompt.isShowing)
                prompt.dismiss()
            }
            visit(Screen.ABOUT,"设计容量","about")
            ui.onNodeWithText("关闭开发者模式").performScrollTo().performClick()
            ui.onNodeWithText("真机调试").assertDoesNotExist()
            assertFalse(app.prefs.getBoolean("developer",true))
        } finally { controller.destroy() }
    }

    private fun dialogShot(label: String) {
        val dir = System.getenv("VOLTLOG_TEST_SHOTS") ?: return
        val bmp = ui.runOnIdle {
            val v = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
            Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        }
        File(dir,"$label.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
    }

    @Test @Config(sdk = [37])
    fun teachNameLight() = teachName(false)
    @Test @Config(sdk = [37],qualifiers = "zh-rCN-w360dp-h740dp-night-xxhdpi")
    fun teachNameNightNarrow() = teachName(true)

    private fun teachName(night: Boolean) {
        val app = ui.activity.app
        val prefix = if (night) "name-dark" else "name-light"
        app.prefs.edit().putBoolean("intro",true).remove("names").commit()
        app.loadSavedSettings()
        app.running.value = true
        val now = System.currentTimeMillis()
        val odd = ChargerSignal(1,"5","true","1","50")
        val raw = Raw(now,500,1,70,BM.BATTERY_STATUS_CHARGING,4100,31.0,0,null,null,null,null,emptyMap(),"")
        val session = Session(now-60000,1,69,null,now,500,70,null,null,true,31.0,span=60000,
            signals=SignalSpans.encode(listOf(SignalSpan(odd,60000))))
        app.live.value = Live(raw,session,4000.0,16.4,Eta.LEFT,null,null,Calibration(),true,ChargePercent(70.0,LevelSource.WHOLE),2313000L)
        val page = mutableStateOf(Screen.BATTERY)
        ui.runOnIdle {
            ui.activity.allowed = true; ui.activity.unrestricted = true
            ui.activity.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,1.3f)) {
                    VoltTheme(night) { key(page.value) { BatteryRoot(ui.activity,page.value) } }
                }
            }
        }
        ui.onNodeWithText("去选择").performScrollTo()
        screenshot("$prefix-1-card-")
        ui.onNodeWithText("去选择").performClick()
        ui.onNodeWithText("记住").assertIsNotEnabled()
        ui.onNodeWithText("超级快充").performScrollTo().performClick()
        ui.onNodeWithText("记住").assertIsEnabled()
        dialogShot("$prefix-2-dialog")
        ui.onNodeWithText("记住").performClick()
        ui.onNodeWithText("去选择").assertDoesNotExist()
        ui.onAllNodesWithText("超级快充").assertCountEquals(2) // on the landscape and in the charge card
        // Survives a restart of the app, then can be changed and removed.
        BrandCharging.learned = emptyMap()
        app.loadSavedSettings()
        assertEquals("超级快充",BrandCharging.learned.getValue(odd.key).name)
        ui.runOnIdle { page.value = Screen.SETTINGS }
        ui.onNodeWithText("充电名称").performScrollTo().performClick()
        assertEquals(Screen.NAMES.name,shadowOf(ui.activity).nextStartedActivity.getStringExtra("screen"))
        ui.runOnIdle { page.value = Screen.NAMES }
        screenshot("$prefix-3-list-")
        ui.onNodeWithText("超级快充").performClick()
        ui.onNode(hasSetTextAction()).performScrollTo().performTextInput("  SUPERVOOC ")
        dialogShot("$prefix-4-edit")
        ui.onNodeWithText("记住").performClick()
        assertEquals("SUPERVOOC",BrandCharging.learned.getValue(odd.key).name)
        ui.onNodeWithText("SUPERVOOC").performClick()
        ui.onNodeWithText("删除这条，下次再问").performScrollTo().performClick()
        assertTrue(BrandCharging.learned.isEmpty())
        ui.runOnIdle { page.value = Screen.BATTERY }
        ui.onNodeWithText("不用了").performScrollTo().performClick()
        ui.onNodeWithText("去选择").assertDoesNotExist()
        ui.onNodeWithText("有线充电").assertExists()
        ui.runOnIdle { app.forget(odd.key) }
    }

    @Test @Config(sdk = [37])
    fun upgrade160RetainsOpenRowPreferencesAndCalibration() {
        val app = ui.activity.app
        val now = System.currentTimeMillis()
        val mono = android.os.SystemClock.elapsedRealtime()
        app.prefs.edit().putInt("limit",89).putBoolean("skyAsked",true).putInt("designMah",10100)
            .putString("detected","MICRO").putInt("in",5).putInt("out",7).putBoolean("cross",true).commit()
        app.loadSavedSettings()
        val legacy = app.calibration.value
        assertEquals(Calibration(Scale.MICRO,5,7,true),legacy)
        assertEquals(-878.125,ReadingRecognizer(legacy).update(Reading(0,28,-878125,1406300,4.1,false)).ma!!,.001)
        assertEquals(89,app.config.value.limit)
        assertTrue(app.sky.state.value.asked)
        assertEquals(DesignCapacity(10100,true),app.design.value)
        val open = Session(now-600000,1,40,4000,now,mono,60,5855,null,true,30.0,
            span=600000,countChanges=8,signals="2/0/false/1/4=600000")
        val closed = open.copy(start=now-1600000,closed=true)
        runBlocking {
            app.dao.store(closed)
            app.dao.store(open)
        }
        val bm = shadowOf(requireNotNull(app.getSystemService(BM::class.java)))
        bm.setIntProperty(BM.BATTERY_PROPERTY_CURRENT_NOW,-763)
        bm.setIntProperty(BM.BATTERY_PROPERTY_CHARGE_COUNTER,5840)
        val intent = Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BM.EXTRA_PLUGGED,2).putExtra(BM.EXTRA_LEVEL,60)
            .putExtra(BM.EXTRA_SCALE,100).putExtra(BM.EXTRA_VOLTAGE,4000000)
            .putExtra(BM.EXTRA_STATUS,BM.BATTERY_STATUS_CHARGING)
        val raw = Probe(app).read(intent)!!
        assertEquals(5840000L,raw.counter)
        assertEquals(4000,raw.mv)
        assertTrue(raw.report().contains("5840 mAh"))
        bm.setIntProperty(BM.BATTERY_PROPERTY_CHARGE_COUNTER,10100000)
        assertEquals(10100000L,Probe(app).read(intent)!!.counter)
        bm.setIntProperty(BM.BATTERY_PROPERTY_CHARGE_COUNTER,5840)
        @Suppress("DEPRECATION")
        app.sendStickyBroadcast(intent)
        app.enabled = true
        val controller = Robolectric.buildService(CollectorService::class.java).create()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            ui.waitUntil(10000) { app.live.value != null || app.issue.value != null }
            assertNull(app.issue.value)
            val current = app.live.value!!.session
            assertEquals(open.start,current.start)
            assertEquals(4000000L,current.initialCount)
            assertEquals(1840.0,current.net!!,.01)
            assertEquals(9200.0,current.finish(false,app.design.value).estimatedCapacity!!,.01)
            runBlocking {
                assertEquals(closed,app.dao.sessions(true,10).first().single())
                assertEquals(3,app.db.openHelper.readableDatabase.version)
            }
        } finally { controller.destroy(); app.enabled = false }
        val learned = Calibration(Scale.MILLI,0,0,true,Polarity.POS,checks=3,unit=CounterUnit.MILLI,
            moving=true,reference=9760,voltage=VoltageUnit.MV,grain=15000,observed=900000)
        app.learn(learned)
        app.calibration.value = Calibration()
        app.loadSavedSettings()
        assertEquals(learned,app.calibration.value)
        // After a restart a drain while plugged in is checked against the charge again first.
        val restored = ReadingRecognizer(app.calibration.value)
        fun at(t: Long, q: Long) = restored.update(Reading(t,60,-763,q,4000.0,true,false,10100)).ma
        assertNull(at(0,5855))
        assertNull(at(70000,5840))
        assertEquals(-763.0,at(140000,5825)!!,.01)
    }

    @Test @Config(sdk = [37],qualifiers = "zh-rCN-sw600dp-w800dp-h1100dp-night-xhdpi")
    fun recognitionTabletDark() = checkRecognition(true)

    @Test @Config(sdk = [37],qualifiers = "zh-rCN-sw360dp-w360dp-h740dp-night-xxhdpi")
    fun recognitionPhoneDark() = checkRecognition(false)

    private fun checkRecognition(tablet: Boolean) {
        val host = ui.activity
        val app = host.app
        val word = if (tablet) "平板" else "手机"
        val prefix = if (tablet) "tablet" else "phone"
        val page = mutableStateOf(Screen.BATTERY)
        val now = System.currentTimeMillis()
        val raw = Raw(now,0,1,60,BM.BATTERY_STATUS_CHARGING,4000,30.0,0,-763,5855000,null,null,
            mapOf("city" to "PRIVATE_CITY","serial" to "PRIVATE_SERIAL"),"PRIVATE_LOCATION PRIVATE_APP",
            originalCounter=5855,counterUnit=CounterUnit.MILLI)
        val s = Session(now-30000,1,60,null,now,30000,60,null,null,true,30.0,span=30000,
            signals="1/9/true/1/90=30000")
        val profile = Calibration(Scale.MILLI,counterChecked=true,counterDirection=Polarity.POS,checks=4,
            unit=CounterUnit.MILLI,voltage=VoltageUnit.MV,moving=true,reference=9760)
        val l = Live(raw,s,null,-3.0,Eta.UNKNOWN,null,null,profile,true,ChargePercent(60.0,LevelSource.WHOLE),
            averageMs=120000)
        ui.runOnIdle {
            host.allowed=true; host.unrestricted=true
            app.setDesign(10100)
            app.learn(profile)
            app.live.value = l
            app.prefs.edit().putBoolean("intro",false).commit()
            host.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,1.3f)) {
                    VoltTheme(true) { key(page.value) { BatteryRoot(host,page.value) } }
                }
            }
        }
        ui.onNodeWithText("所有记录仅保存在此${word}上",substring=true).assertExists()
        ui.runOnIdle { app.prefs.edit().putBoolean("intro",true).commit(); page.value=Screen.ABOUT }
        ui.onNodeWithText("设计容量").performScrollTo().performClick()
        ui.onNodeWithText("${word}盒子或官网参数里有，例如 5000").assertExists()
        ui.onNodeWithText("测到大约 9,800 mAh，可以参考").assertExists()
        val field=ui.onNode(hasSetTextAction())
        for (v in listOf("12450","20000")) {
            field.performTextReplacement(v)
            ui.onNodeWithText("保存").assertIsEnabled()
        }
        field.performTextReplacement("20001")
        ui.onNodeWithText("保存").assertIsNotEnabled()
        dialogShot("$prefix-capacity161")
        ui.onNodeWithText("取消").performClick()
        ui.onNodeWithText("识别情况").performScrollTo().performClick()
        assertEquals(Screen.RECOGNITION.name,shadowOf(host).nextStartedActivity.getStringExtra("screen"))
        ui.runOnIdle { page.value = Screen.BATTERY }
        ui.onNodeWithText("平均功率").assertExists()
        ui.onNodeWithText("你的${word}管这种充电叫什么？").assertExists()
        ui.runOnIdle {
            android.provider.Settings.Global.putString(app.contentResolver,android.provider.Settings.Global.DEVICE_NAME,"PRIVATE_NAME")
            app.teach(s.spans.single().signal.key,"PRIVATE_TAG")
            page.value = Screen.RECOGNITION
        }
        for (label in listOf("电量","温度","功率","电荷量","电池容量","健康度","充电名称"))
            ui.onNodeWithText(label).assertExists()
        ui.onNodeWithText("复制识别报告").performScrollTo().assertIsDisplayed()
        screenshot("$prefix-recognition-")
        ui.onNodeWithText("复制识别报告").performClick()
        val clipboard = app.getSystemService(android.content.ClipboardManager::class.java)!!
        val report = clipboard.primaryClip!!.getItemAt(0).text.toString()
        assertFalse(report.contains("PRIVATE"))
        assertTrue(report.startsWith("Voltrise ${app.versionLabel()} · 识别报告"))
        for (expected in listOf("CURRENT_NOW = -763","CHARGE_COUNTER = 5855","mAh","充电为正","核对次数 4","平均功率"))
            assertTrue(expected,report.contains(expected))
        ui.runOnIdle {
            app.live.value = l.copy(watts=null,averageMs=0,ma=null)
            page.value = Screen.LIVE
        }
        ui.onNodeWithText(LEARNING_NOTE).performScrollTo().assertIsDisplayed()
        ui.runOnIdle {
            app.live.value = l.copy(watts=null,averageMs=0,ma=null,raw=raw.copy(counter=null,current=null),
                calibration=Calibration(observed=900000,withoutPower=900000))
            page.value = Screen.HEALTH
        }
        ui.onNodeWithText("这台设备不提供").assertExists()
        ui.runOnIdle { app.forget(s.spans.single().signal.key) }
    }

    // Found on the phone after updating to 1.3.1: the status was blank until the next plug change.
    @Test @Config(sdk = [37])
    fun serviceRestartDuringChargeKeepsStatusAndRecord() {
        val app = ui.activity.app
        val now = System.currentTimeMillis()
        val mono = android.os.SystemClock.elapsedRealtime()
        runBlocking { app.dao.store(Session(now-1000,1,64,null,now,mono,65,null,null,true,30.0,
            signals="2/0/false/1/4=1000")) }
        val intent = Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BM.EXTRA_PLUGGED,2).putExtra(BM.EXTRA_LEVEL,65)
            .putExtra(BM.EXTRA_SCALE,100).putExtra(BM.EXTRA_STATUS,BM.BATTERY_STATUS_CHARGING)
            .putExtra("charger_type",0).putExtra("hv_charger",false).putExtra("charge_type",1).putExtra("online",4)
        @Suppress("DEPRECATION")
        app.sendStickyBroadcast(intent)
        app.enabled = true
        val controller = Robolectric.buildService(CollectorService::class.java).create()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            ui.waitUntil(10000) { app.live.value != null || app.issue.value != null }
            assertNull(app.issue.value,app.issue.value)
            val l = app.live.value!!
            assertEquals(now-1000,l.session.start)
            assertEquals("充电中",l.statusText)
            assertEquals("USB 已连接",modeTitle(l.session,"samsung"))
            val manager = shadowOf(app.getSystemService(NotificationManager::class.java)!!)
            ui.waitUntil(10000) { manager.getNotification(101).extras.getCharSequence(Notification.EXTRA_TITLE) == "65% · 充电中" }
        } finally { controller.destroy(); app.enabled = false }
    }

    @Test @Config(sdk = [37])
    fun opensExistingV1DatabaseWithoutRecreatingTables() {
        // Fixed SQL extracted from the archived 1.0.0 Room schema, including its
        // identity hash. Never regenerate it from the version under test.
        val app = ui.activity.app
        app.getSharedPreferences("device",0).edit().putInt("limit",87).putInt("temp",41)
            .putBoolean("full",false).putBoolean("hot",true).putBoolean("intro",true).commit()
        app.loadSavedSettings()
        assertEquals(Config(87,41,false,true),app.config.value)
        assertTrue(app.prefs.getBoolean("intro",false))
        val fixture = requireNotNull(javaClass.getResourceAsStream("/voltlog-v1.sql"))
        app.openOrCreateDatabase("voltlog.db",0,null).use { db ->
            fixture.bufferedReader().useLines { rows ->
                rows.filter(String::isNotBlank).forEach { db.execSQL(it) }
            }
            db.execSQL("INSERT INTO samples(time,level,plugged) VALUES(10000,35,1),(20000,75,1)")
            db.execSQL("""INSERT INTO sessions(start,kind,initial,last,mono,level,screen,span,screenTime,
                netIntegral,covered,verified,counterOk,countChanges,mode,basis,closed,interrupted,
                estimatedCapacity,notified) VALUES(10000,1,35,20000,3000,75,0,10000,0,1900,10000,10000,
                1,9,'SUPER2','LIMIT',1,0,4750,0)""")
            db.version = 1
        }
        runBlocking {
            val saved = app.dao.sessions(true,10).first().single()
            assertEquals(Mode.SUPER2,saved.mode)
            assertNull(saved.signals)
            assertEquals("快充",recordTitle(saved,"samsung"))
            val kept = saved.copy(start=40000,signals="1/4/true/1/38=5000")
            app.dao.store(kept)
            assertEquals(kept,app.dao.sessions(true,10).first().first())
            assertEquals(3,app.db.openHelper.readableDatabase.version)
            assertEquals(2,app.dao.capacityCandidates(1000.0,12000.0).first().size)
            assertEquals(listOf(35,75),app.dao.levels(0,20000).map { it.level })
            app.dao.sample(Point(30000,74,-365.0,30.0,4100,0,null,null))
            assertEquals(listOf(35,75,74),app.dao.levels(0,30000).map { it.level })
        }
    }

    @Test @Config(sdk = [37])
    fun opens150HistorySettingsAndReselectsTenValidCharges() {
        val app = ui.activity.app
        org.robolectric.shadows.ShadowBuild.setModel("SM-S9380")
        app.prefs.edit().putInt("limit",88).putInt("temp",43).putBoolean("intro",true)
            .putBoolean("skyAsked",true).putBoolean("privateLive",true).putString("unit","MICRO")
            .putString("names","""{"1/5/true/50/":{"name":"测试充电器","at":123}}""").commit()
        // Frozen schema-v2 fixture from the 1.5.0 baseline, no destructive migration.
        app.openOrCreateDatabase("voltlog.db",0,null).use { db ->
            requireNotNull(javaClass.getResourceAsStream("/voltlog-v1.5.0.sql")).bufferedReader()
                .useLines { rows -> rows.filter(String::isNotBlank).forEach { db.execSQL(it) } }
            db.execSQL("INSERT INTO samples(time,level,plugged) VALUES(10000,35,2),(20000,75,2)")
            db.execSQL("""INSERT INTO sessions(start,kind,initial,last,mono,level,screen,span,screenTime,
                netIntegral,covered,verified,counterOk,countChanges,mode,basis,closed,interrupted,
                estimatedCapacity,notified,peakW,signals) VALUES(10000,1,35,610000,600000,75,0,600000,0,1900,
                600000,600000,1,9,'NORMAL','BROADCAST',1,0,4750,0,3.5,'2/0/false/1/4=600000')""")
            db.version = 2
        }
        app.loadSavedSettings()
        assertEquals(DesignCapacity(5000),app.design.value)
        assertEquals(88,app.config.value.limit)
        assertEquals(43,app.config.value.heat)
        assertEquals(Scale.MICRO,app.config.value.scale)
        assertTrue(app.sky.state.value.asked)
        assertTrue(app.prefs.getBoolean("privateLive",false))
        assertEquals("测试充电器",BrandCharging.learned.getValue("1/5/true/50/").name)
        runBlocking {
            val old = app.dao.sessions(true,10).first().single()
            assertEquals("USB",recordTitle(old,"samsung"))
            assertEquals(4750.0,old.estimatedCapacity!!,0.0)
            assertEquals(listOf(35,75),app.dao.levels(0,20000).map { it.level })
            assertTrue(app.dao.readings(0,20000).all { it.screen == null })
            app.dao.sample(Point(20001,74,null,null,null,0,null,null,false))
            assertEquals(false,app.dao.readings(20001,20001).single().screen)
            assertEquals(3,app.db.openHelper.readableDatabase.version)
            app.dao.store(old.copy(start=20000,kind=2,peakW=70.0,estimatedCapacity=null))
            app.dao.store(old.copy(start=30000,closed=false,peakW=80.0,estimatedCapacity=null))
            assertEquals(3.5,app.dao.wiredPeak().first()!!,0.0)
            repeat(10) { app.dao.store(old.copy(start=40000L+it,estimatedCapacity=4000.0,peakW=12.5)) }
            repeat(12) { app.dao.store(old.copy(start=50000L+it,estimatedCapacity=6000.0)) }
            assertEquals(12.5,app.dao.wiredPeak().first()!!,0.0)
            val d = DesignCapacity(4000,true)
            val stats = CapacityStats(d,app.dao.capacityCandidates(d.range.start,d.range.endInclusive).first())
            assertEquals(10,stats.count)
            assertEquals("100.0%",stats.health(null))
        }
        app.setDesign(4000)
        app.loadSavedSettings()
        assertEquals(DesignCapacity(4000,true),app.design.value)
        app.setDesign(null)
        app.loadSavedSettings()
        assertEquals(DesignCapacity(5000),app.design.value)
        assertFalse(app.prefs.contains("designMah"))
        assertEquals(88,app.config.value.limit)
        assertTrue(app.prefs.getBoolean("intro",false))
    }

    @org.robolectric.annotation.Implements(className = "com.android.internal.os.PowerProfile",isInAndroidSdk = false)
    class BlockedProfile {
        @org.robolectric.annotation.Implementation
        fun getBatteryCapacity(): Double = throw SecurityException()
    }

    @Test @Config(sdk = [37],qualifiers = "zh-rCN-w360dp-h740dp-night-xxhdpi",shadows = [BlockedProfile::class])
    fun unavailableCapacityDarkLargeText() {
        val app = ui.activity.app
        app.prefs.edit().putBoolean("intro",true).commit()
        app.loadSavedSettings()
        assertNull(app.design.value.mah)
        val now = System.currentTimeMillis()
        val r = Raw(now,1,0,71,BM.BATTERY_STATUS_DISCHARGING,4100,31.0,0,null,null,null,null,emptyMap(),"")
        val s = Session(now,0,71,null,now,1,71,null,null,true,31.0)
        val l = Live(r,s,null,null,Eta.UNKNOWN,null,null,Calibration(),true,ChargePercent(71.0,LevelSource.WHOLE))
        val page = mutableStateOf(Screen.BATTERY)
        ui.runOnIdle {
            app.live.value = l
            val rows = listOf(Drain(12345,"测试应用",100.0))
            app.bridge.ranking.value = Ranking(Daily(now-1000,now,now-2000,rows,rows,0,Daily.dayOf(now)))
            app.bridge.state.value = Link(R.string.link_adb,granted=true,ready=true)
            ui.activity.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,1.3f)) {
                    VoltTheme(true) { key(page.value) { BatteryRoot(ui.activity,page.value) } }
                }
            }
        }
        ui.onNodeWithText("需要电池容量").assertIsDisplayed()
        screenshot("capacity-home-")
        ui.onNodeWithText("100.00 mAh").performScrollTo().assertIsDisplayed()
        ui.runOnIdle { app.live.value = l.copy(soh=97) }
        ui.onNodeWithTag("health",useUnmergedTree=true).assertTextEquals("97%")
        ui.runOnIdle { page.value = Screen.USAGE }
        ui.onNodeWithText("100.00 mAh").assertExists()
        ui.onNodeWithText("2.0%").assertDoesNotExist()
        screenshot("capacity-usage-")
        ui.runOnIdle { page.value = Screen.ABOUT }
        ui.onNodeWithText("还没有记录").performScrollTo().assertIsDisplayed()
        screenshot("capacity-about-")
        ui.runOnIdle { page.value = Screen.HEALTH }
        ui.onNodeWithText("97%").assertExists()
        ui.runOnIdle { app.live.value = l }
        ui.onNodeWithText("需要电池容量").assertIsDisplayed()
        screenshot("capacity-health-")
        ui.onNodeWithText("点这里填写").performClick()
        val field = ui.onNode(hasSetTextAction())
        for (bad in listOf("999","20001","4.5")) {
            field.performTextReplacement(bad)
            ui.onNodeWithText("保存").assertIsNotEnabled()
        }
        field.performTextReplacement("4000")
        dialogShot("capacity-editor")
        ui.onNodeWithText("保存").performClick()
        ui.onNodeWithText("你填写的").assertExists()
        ui.runOnIdle { page.value = Screen.USAGE }
        ui.onNodeWithText("2.5%").assertExists()
        ui.runOnIdle { page.value = Screen.ABOUT }
        ui.onNodeWithText("4,000 mAh").performScrollTo().performClick()
        dialogShot("capacity-reset")
        ui.onNodeWithText("恢复为自动读取").performScrollTo().performClick()
        ui.onNodeWithText("点这里填写").assertExists()
        assertNull(app.design.value.mah)
    }

    @org.robolectric.annotation.Implements(className = "com.android.internal.os.PowerProfile",isInAndroidSdk = false)
    class HalfProfile {
        @org.robolectric.annotation.Implementation
        fun getBatteryCapacity(): Double = 2500.0
    }

    @Test @Config(sdk = [37],qualifiers = "zh-rCN-w360dp-h740dp-night-xxhdpi",shadows = [HalfProfile::class])
    fun correctedCapacityReusesSplitCellReadingOnScreen() {
        val app = ui.activity.app
        app.loadSavedSettings()
        val auto = DesignCapacity(2500)
        assertEquals(auto,app.design.value)
        val s = Session(10000,1,20,null,610000,600000,70,null,null,true,30.0,
            span=600000,netIntegral=2490.0,covered=600000,verified=600000)
        runBlocking { app.dao.store(s.finish(false,auto)) }
        ui.runOnIdle {
            ui.activity.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,1.3f)) {
                    VoltTheme(true) { BatteryRoot(ui.activity,Screen.HEALTH) }
                }
            }
        }
        ui.waitUntil(10000) { ui.onAllNodesWithText("请核对电池容量").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("自动读取").assertExists()
        ui.onNodeWithText("199.2%").assertDoesNotExist()
        screenshot("capacity-split-")
        ui.onNodeWithText("请核对电池容量").performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement("5000")
        ui.onNodeWithText("保存").performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithText("99.6%").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("你填写的").assertExists()
        ui.onNodeWithText("请核对电池容量").assertDoesNotExist()
        screenshot("capacity-corrected-")
    }

    // These samples only exist in the test source set.
    @Test @Config(sdk = [37])
    fun renderUsageAndToggleTheme() = usageScreen(false)

    @Test @Config(sdk = [37],qualifiers = "zh-rCN-w411dp-h891dp-night-xxhdpi")
    fun renderDeviceNightMode() = usageScreen(true)

    @Test @Config(sdk = [37])
    fun pagesDay() = usageScreen(false,1f)

    @Test @Config(sdk = [37],qualifiers = "zh-rCN-w411dp-h891dp-night-xxhdpi")
    fun pagesNight() = usageScreen(true,1f)

    @Test @Config(sdk = [37])
    fun pagesLarge() = usageScreen(false,1.3f)

    @Test @Config(sdk = [37],qualifiers = "zh-rCN-w411dp-h891dp-night-xxhdpi")
    fun pagesNightLarge() = usageScreen(true,1.3f)

    private fun usageScreen(deviceNight: Boolean, scale:Float?=null) {
        val app = ui.activity.app
        org.robolectric.shadows.ShadowBuild.setModel("SM-S9380")
        app.loadSavedSettings() // Fixture: 4800 mAh at 96% health.
        assertEquals(DesignCapacity(5000),app.design.value)
        assertEquals(deviceNight,ui.activity.resources.configuration.isNightModeActive)
        app.prefs.edit().putBoolean("intro",true).commit()
        app.running.value = true
        if (scale != null) {
            val host=ui.activity
            val prefix=(if(deviceNight) "dark" else "light")+(if(scale>1) "130" else "100")
            val now=System.currentTimeMillis()
            val raw=Raw(now,500,0,70,BM.BATTERY_STATUS_DISCHARGING,4100,31.0,0,null,null,null,null,emptyMap(),"")
            val session=Session(now,0,70,null,now,500,70,null,null,true,31.0)
            app.live.value=Live(raw,session,null,null,Eta.UNKNOWN,null,null,Calibration(),true,ChargePercent(70.0,LevelSource.WHOLE))
            ui.runOnIdle {
                host.setContent {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,scale)) {
                        VoltTheme(deviceNight) { BatteryRoot(host,Screen.HEALTH) }
                    }
                }
            }
            ui.onNodeWithText("正在了解你的电池").assertExists()
            ui.onNodeWithText("循环次数").assertDoesNotExist()
            ui.onNodeWithText("有效充电记录").assertDoesNotExist()
            screenshot("$prefix-31-first-charge-api")
        }
        val date = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val t = System.currentTimeMillis()
        val midnight = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val window=(t-midnight-1000).coerceAtLeast(600)
        runBlocking {
            for (i in 1..13) {
                val start = date.minusDays(i.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
                val count=listOf(57,83,46,92,73,62,80)[i%7]
                for (n in 0..count) {
                    app.dao.sample(Point(start+3600000+60000L*n,98-n,-470.0,30.0,4070,0,null,null))
                }
            }
            val knots=listOf(0 to 94,13 to 91,18 to 82,32 to 78,39 to 61,43 to 60,50 to 46,56 to 44,
                59 to 44,62 to 70,65 to 88,67 to 96,69 to 96,77 to 94,86 to 90,91 to 84,100 to 82)
            for (i in 0..600) {
                val x=i/6.0
                val (a,b)=knots.zipWithNext().first { x <= it.second.first }
                val pct=(a.second+(b.second-a.second)*(x-a.first)/(b.first-a.first)).roundToInt()
                val plug=if(i in 354..414) 1 else 0
                val temp=29.5+.7*sin(x/2)+.2*cos(x*2)+3*exp(-((x-41)/6).pow(2))+
                    7.2*exp(-((x-65)/5).pow(2))+2.6*exp(-((x-98)/6).pow(2))
                val ma=when { plug==0 -> -378.0; x>=67 -> -20.0; else -> 3500.0 }
                app.dao.sample(Point(midnight+window*i/600,pct,ma,temp,4100,plug,null,null))
            }
            val last=Session(start=midnight+window*59/100,kind=1,initial=44,initialCount=2112000L,
                last=midnight+window*69/100,mono=1000,level=96,counter=4608000L,lastMa=-20.0,screen=false,
                maxTemp=37.4,span=window/10,screenTime=min(window/10,120000L),mode=Mode.SUPER2,basis=Basis.LIMIT,
                evidenceWatts=45.0,peakW=33.4,closed=true,estimatedCapacity=4800.0,countChanges=7)
            app.dao.store(last)
            for(i in 1..3) {
                val begin=last.start-86400000L*i
                val span=2400000L+i*150000
                app.dao.store(last.copy(start=begin,last=begin+span,span=span,estimatedCapacity=4800.0))
            }
        }
        val raw = Raw(t,500,0,82,BM.BATTERY_STATUS_DISCHARGING,4100,31.7,110,-378000,
            4086500,null,null,emptyMap(),"")
        val s = Session(t,0,82,4_100_000,t,500,82,4_086_500,-378.0,true,31.7)
        app.live.value = Live(raw,s,-378.0,-1.5498,Eta.LEFT,null,null,
            Calibration(Scale.MICRO,5,5,true),true,ChargePercent(81.73,LevelSource.COUNTER,4800.0),39060000L)
        val dark = mutableStateOf(deviceNight)
        val screen = mutableStateOf(Screen.BATTERY)
        ui.runOnIdle {
            val host = ui.activity
            host.allowed = true
            host.unrestricted = true
            host.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,scale ?: 1f)) {
                    VoltTheme(dark.value) { key(screen.value) { BatteryRoot(host,screen.value) } }
                }
            }
        }
        ui.waitUntil(15000) { ui.onAllNodesWithText("消耗  64%").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("levelPercent",useUnmergedTree=true).assertTextEquals("82%")
        ui.waitUntil(15000) { ui.onAllNodesWithText("点曲线查看读数").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("电量轨迹").assertIsDisplayed()
        ui.onNodeWithTag("health",useUnmergedTree=true).assertTextEquals("96.0%")
        if (scale != null) {
            checkPages(deviceNight,scale)
            return
        }
        if (deviceNight) {
            screenshot("night")
            return
        }
        screenshot("home")
        ui.onNodeWithTag("tracePlot").performScrollTo().performTouchInput { click(androidx.compose.ui.geometry.Offset(width*.62f,center.y)) }
        ui.onNodeWithText("点曲线查看读数").assertDoesNotExist()
        ui.onNodeWithText("   充电",substring=true).assertExists()
        ui.onNodeWithTag("tracePlot").performTouchInput { click(androidx.compose.ui.geometry.Offset(width*.62f,center.y)) }
        ui.onNodeWithText("点曲线查看读数").assertExists()
        ui.runOnIdle { dark.value = true }
        ui.onNodeWithTag("levelPercent",useUnmergedTree=true).assertTextEquals("82%")
        val drains = listOf(Drain(10090,"相机",108.0),Drain(10091,"地图",31.0),Drain(10092,"音乐",24.0))
        ui.runOnIdle {
            app.bridge.ranking.value = Ranking(Daily(t-60000,t,t-120000,drains,drains,0,Daily.dayOf(t)))
        }
        ui.onNodeWithText("相机").assertDoesNotExist()
        ui.runOnIdle { app.bridge.state.value = Link(R.string.link_adb,granted = true,ready = true) }
        ui.onNodeWithText("相机").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("2.2%").assertExists()
        ui.runOnIdle { app.bridge.state.value = Link() }
        ui.onNodeWithText("相机").assertDoesNotExist()
        ui.onNodeWithText(date.minusDays(6).dayOfMonth.toString()).performScrollTo().performClick()
        ui.onNodeWithText("查看历史曲线").assertExists()
        ui.onNodeWithText("今").performScrollTo().performClick()
        ui.onNodeWithText("持续监测").assertDoesNotExist()
        ui.onNodeWithText("真机调试").assertDoesNotExist()
        ui.runOnIdle { dark.value = false }
        ui.onNodeWithText("今日应用耗电").performScrollTo().performClick()
        assertEquals(Intent.ACTION_POWER_USAGE_SUMMARY,shadowOf(ui.activity).nextStartedActivity.action)
        screenshot("details")
        ui.onNodeWithTag("chargeShortcut").performScrollTo().performClick()
        assertEquals(Screen.HISTORY.name,shadowOf(ui.activity).nextStartedActivity.getStringExtra("screen"))
        ui.runOnIdle { screen.value=Screen.HEALTH }
        ui.waitUntil(15000) { ui.onAllNodesWithText("最高温度时间").fetchSemanticsNodes().isNotEmpty() }
        screenshot("health")
        ui.runOnIdle { screen.value=Screen.HISTORY }
        ui.onNodeWithText("仅看充电").performScrollTo().performClick()
        ui.waitUntil(15000) { ui.onAllNodesWithText("详情  ›").fetchSemanticsNodes().isNotEmpty() }
        ui.onAllNodesWithText("详情  ›").onFirst().performScrollTo().performClick()
        ui.waitUntil(15000) { ui.onAllNodesWithText("实际充电时间（估算）").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("实际充电时间（估算）").performScrollTo()
        screenshot("records")
    }

    private fun checkPages(night:Boolean, scale:Float) {
        val app=ui.activity.app
        val prefix=(if (night) "dark" else "light")+(if(scale>1) "130" else "100")+"-"
        fun shot(name:String) {
            ui.waitForIdle()
            val nodes=ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree=true).fetchSemanticsNodes()
            ui.runOnIdle {
                for (node in nodes) {
                    val result=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                    node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(result)
                    result.forEach { layout ->
                        val paragraph = layout.multiParagraph
                        // Compose may report the width constraint as paragraph.width.
                        // Check actual line widths and the laid-out glyph height.
                        val wide = (0 until layout.lineCount).any {
                            layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width + 2
                        }
                        assertFalse("Clipped $prefix$name ${layout.layoutInput.text.text.take(30)}",
                            paragraph.didExceedMaxLines || paragraph.height > layout.size.height+2 || wide)
                    }
                }
            }
            screenshot(prefix+name+"-api")
        }
        fun visit(page:Screen,name:String) {
            ui.runOnIdle {
                // Production gives each page its own Activity / ComposeView.
                val host=ui.activity
                val view=androidx.compose.ui.platform.ComposeView(host)
                host.setContentView(view)
                view.setContent {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,scale)) {
                        VoltTheme(night) { BatteryRoot(host,page) }
                    }
                }
            }
            ui.waitForIdle()
            shot(name)
        }
        fun bottom(label:String,name:String) {
            ui.onNodeWithText(label).performScrollTo()
            shot(name)
        }
        shot("01-home")
        bottom("今日应用耗电","02-curve")
        ui.runOnIdle { ui.activity.allowed=false; ui.activity.unrestricted=false }
        ui.onNodeWithText("开启通知").performScrollTo()
        shot("03-permission")
        ui.runOnIdle { ui.activity.allowed=true; ui.activity.unrestricted=true }
        ui.onNodeWithText("开启通知").assertDoesNotExist()
        ui.onNodeWithText("允许后台运行").assertDoesNotExist()
        visit(Screen.SETTINGS,"04-settings")
        ui.onNodeWithText("真机调试").assertDoesNotExist()
        ui.onNodeWithText("Shizuku",substring=true).assertDoesNotExist()
        bottom("持续监测会记录什么？","05-settings-end")
        ui.runOnIdle { app.configure(Config(hotAlert=false)) }
        visit(Screen.REMINDERS,"06-switches")
        ui.onNodeWithText("电池高温").performClick()
        ui.onNodeWithText("目标电量").performClick()
        ui.waitForIdle()
        shot("07-switches-reversed")
        ui.runOnIdle { app.configure(dev.voltlog.s25.Config()) }
        visit(Screen.ACCESS,"08-background")
        visit(Screen.LINK,"09-advanced")
        visit(Screen.ABOUT,"10-about")
        repeat(7) { ui.onNodeWithText("版本号").performClick() }
        bottom("真机调试","11-developer")
        visit(Screen.DEBUG,"12-debug")
        bottom("电流校验","13-debug-current")
        bottom("BatteryManager 原始属性","14-debug-system")
        bottom("保存映射","15-debug-end")
        visit(Screen.HEALTH,"16-health")
        ui.waitUntil(10000) { ui.onAllNodesWithText("最高温度时间").fetchSemanticsNodes().isNotEmpty() }
        shot("17-health-loaded")
        bottom("历史记录","18-temperature")
        visit(Screen.LIVE,"19-live")
        bottom("最高温度","20-live-end")
        visit(Screen.HISTORY,"21-history")
        ui.waitUntil(10000) { ui.onAllNodesWithText("怎么看曲线？").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("50%").assertExists()
        ui.onNodeWithText("24 小时",useUnmergedTree=true).fetchSemanticsNode().let { node ->
            val out=mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            ui.runOnIdle { node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(out) }
            assertEquals(1,out.single().lineCount)
        }
        shot("22-trends")
        ui.onNodeWithText("仅看充电").performScrollTo().performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithText("详情  ›").fetchSemanticsNodes().isNotEmpty() }
        ui.onAllNodesWithText("详情  ›").onFirst().performScrollTo().performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithText("实际充电时间（估算）").fetchSemanticsNodes().isNotEmpty() }
        bottom("实际充电时间（估算）","23-charge")
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(3)
        shot("24-charge-detail")
        val t=System.currentTimeMillis()
        val drains=listOf(Drain(10090,"相机",108.0),Drain(10091,"地图",31.0),Drain(10092,"音乐",24.0))
        ui.runOnIdle {
            app.bridge.ranking.value=Ranking(Daily(t-60000,t,t-120000,drains,drains,0,Daily.dayOf(t)))
            app.bridge.state.value=Link(R.string.link_adb,granted=true,ready=true)
        }
        visit(Screen.USAGE,"25-usage")
        val current=app.live.value!!
        val charging=current.copy(raw=current.raw.copy(plugged=1,status=BM.BATTERY_STATUS_CHARGING,level=70),
            session=current.session.copy(kind=1,signals="1/3/true/1/38=800000",initial=51,level=70,mode=Mode.FAST,span=840000,start=t-840000),
            eta=Eta.LEFT,remainingMs=2313000,targetMs=1156500,watts=19.07,ma=4418.75)
        ui.runOnIdle { app.live.value=charging }
        visit(Screen.BATTERY,"26-charging")
        ui.runOnIdle { app.live.value=charging.copy(eta=Eta.SLOW,slow=true,remainingMs=null,targetMs=null,watts=-1.23,ma=-300.0) }
        shot("27-slow")
        visit(Screen.LIVE,"28-slow-live")
        ui.runOnIdle {
            app.prefs.edit().putBoolean("intro",false).commit()
            ui.activity.allowed=false
            ui.activity.unrestricted=false
        }
        visit(Screen.BATTERY,"29-intro")
        bottom("开始监测","30-intro-end")
    }
}
