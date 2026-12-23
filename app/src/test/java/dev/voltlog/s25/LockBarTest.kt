package dev.voltlog.s25

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.BatteryManager as BM
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37],qualifiers = "zh-rCN-w384dp-h832dp-xhdpi")
class LockBarTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.app
    private val manager get() = app.getSystemService(NotificationManager::class.java)!!
    private val lock get() = shadowOf(app.getSystemService(KeyguardManager::class.java))
    private fun note() = shadowOf(manager).getNotification(Notices.BAR)
    private fun battery(plugged: Int) {
        @Suppress("DEPRECATION") app.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED)
            .putExtra(BM.EXTRA_LEVEL,58).putExtra(BM.EXTRA_SCALE,100).putExtra(BM.EXTRA_VOLTAGE,4000).putExtra(BM.EXTRA_TEMPERATURE,300)
            .putExtra(BM.EXTRA_PLUGGED,plugged).putExtra(BM.EXTRA_STATUS,if (plugged == 0) BM.BATTERY_STATUS_DISCHARGING else BM.BATTERY_STATUS_CHARGING))
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.nanoTime() + 12_000_000_000L
        while (!ok()) {
            assertTrue(what,System.nanoTime() < end)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200)); Thread.sleep(100)
        }
    }
    private fun charge(on: Boolean = true, body: () -> Unit) {
        app.enabled = true
        app.configure(app.config.value.copy(lockBar = on))
        app.loadSavedSettings()
        assertEquals(on,app.config.value.lockBar)
        battery(0)
        val c = Robolectric.buildService(CollectorService::class.java).create()
        try {
            until("started") { app.live.value?.raw?.kind == 0 }
            battery(BM.BATTERY_PLUGGED_AC)
            until("charging") { app.live.value?.raw?.kind == 1 }
            body()
        } finally { c.destroy(); app.enabled = false }
        assertNull("gone with the service",note())
    }
    @Test fun onlyOnTheLockScreenAndOnlyWhileCharging() = charge {
        Thread.sleep(500)
        assertNull("in use",note())
        lock.setKeyguardLocked(true)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        until("shown") { note() != null }
        val n = note()
        assertEquals("bar",n.channelId)
        assertEquals(Notification.VISIBILITY_PUBLIC,n.visibility)
        assertNull("covers nothing",n.fullScreenIntent)
        assertTrue(n.extras.getCharSequence(Notification.EXTRA_TITLE).toString().startsWith("58%"))
        assertNotNull(n.contentView)
        assertEquals("never lights up the screen",NotificationManager.IMPORTANCE_LOW,manager.getNotificationChannel("bar").importance)
        lock.setKeyguardLocked(false)
        app.sendBroadcast(Intent(Intent.ACTION_USER_PRESENT))
        until("unlocked") { note() == null }
        lock.setKeyguardLocked(true)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        until("locked again") { note() != null }
        battery(0)
        until("unplugged") { note() == null }
    }
    @Test fun switchedOffThereIsNothing() = charge(false) {
        lock.setKeyguardLocked(true)
        app.sendBroadcast(Intent(Intent.ACTION_SCREEN_OFF))
        shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(2500)
        assertNull(note())
    }
    @Test fun noPermissionToCoverTheScreen() {
        val asked = app.packageManager.getPackageInfo(app.packageName,android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse("android.permission.USE_FULL_SCREEN_INTENT" in asked)
        assertFalse("android.permission.SYSTEM_ALERT_WINDOW" in asked)
    }

    private fun live(level: Int = 58, watts: Double? = 23.9, status: Int = BM.BATTERY_STATUS_CHARGING, eta: Eta = Eta.LEFT, plugged: Int = 1): Live {
        val now = System.currentTimeMillis()
        val raw = Raw(now,500000,plugged,level,status,4100,31.0,110,5_800_000,2_000_000,null,null,emptyMap(),"")
        val s = Session(now-1_800_000,plugged,21,1_000_000,now,500000,level,2_000_000,300.0,true,31.0,span=1_800_000,signals="1/4/true/1/38=600000")
        return Live(raw,s,watts?.times(240),watts,eta,null,null,Calibration(Scale.MICRO,5,5,true),true,ChargePercent(level.toDouble(),LevelSource.WHOLE),
            if (eta == Eta.LEFT) 94*60_000L else null,null)
    }
    // A notification leaves about 300 dp of a normal phone for its content.
    private fun picture(name: String, l: Live, wide: Int = 300): View {
        val context = ui.activity
        val k = context.resources.displayMetrics.density
        val box = FrameLayout(context)
        val view = chargeBar(app,l).apply(context,box)
        box.addView(view)
        box.setPadding((14*k).toInt(),(12*k).toInt(),(14*k).toInt(),(12*k).toInt())
        box.setBackgroundColor(context.getColor(if (Words.app.resources.configuration.isNightModeActive) android.R.color.system_neutral1_900 else android.R.color.white))
        ui.runOnUiThread {
            box.measure(View.MeasureSpec.makeMeasureSpec(((wide+28)*k).toInt(),View.MeasureSpec.EXACTLY),View.MeasureSpec.UNSPECIFIED)
            box.layout(0,0,box.measuredWidth,box.measuredHeight)
        }
        System.getenv("VOLTLOG_TEST_SHOTS")?.let { dir ->
            val bmp = Bitmap.createBitmap(box.width,box.height,Bitmap.Config.ARGB_8888).also { ui.runOnUiThread { box.draw(Canvas(it)) } }
            File(dir,"bar-$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
        for (id in listOf(R.id.bar_level,R.id.bar_power,R.id.bar_left)) view.findViewById<TextView>(id).let { t ->
            if (t.visibility == View.VISIBLE) assertEquals("$name ${t.text}",0,t.layout.getEllipsisCount(0))
        }
        assertTrue("$name fits into a folded notification: ${view.height/k}",view.height/k <= 50)
        return view
    }
    private fun all(name: String) {
        val v = picture(name,live())
        val share = v.findViewById<LinearLayout>(R.id.bar_share)
        assertEquals(.58f,share.getChildAt(0).width/share.width.toFloat(),.01f)
        val light = v.findViewById<ProgressBar>(R.id.bar_light)
        assertTrue(light.isIndeterminate && light.visibility == View.VISIBLE)
        assertTrue(light.indeterminateDrawable is android.graphics.drawable.AnimatedVectorDrawable)
        assertEquals("the light fills its part",share.getChildAt(0).width,light.indeterminateDrawable.bounds.width())
        picture("$name-one",live(1))
        val full = picture("$name-full",live(100,0.0,BM.BATTERY_STATUS_FULL,Eta.FULL))
        assertEquals(View.GONE,full.findViewById<View>(R.id.bar_light).visibility)
        assertEquals(full.findViewById<LinearLayout>(R.id.bar_share).width,full.findViewById<LinearLayout>(R.id.bar_share).getChildAt(0).width)
        val slow = picture("$name-slow",live(watts = -1.2,eta = Eta.SLOW).copy(slow = true))
        assertEquals(View.GONE,slow.findViewById<View>(R.id.bar_light).visibility)
        slow.findViewById<TextView>(R.id.bar_power).let {
            assertEquals(View.VISIBLE,it.visibility)
            assertTrue("${it.text}","-1.2 W" in it.text)
            assertEquals(12f,(it.layoutParams as LinearLayout.LayoutParams).marginStart/it.resources.displayMetrics.density,.5f)
        }
        picture("$name-early",live(eta = Eta.UNKNOWN,watts = null))
        // A computer port: little or nothing arrives, and the number is still there.
        for ((w,text) in listOf(1.6 to "1.6 W",-0.4 to "0.0 W")) {
            val weak = picture("$name-weak",live(94,w).copy(draining = false)).findViewById<TextView>(R.id.bar_power)
            assertEquals(View.VISIBLE,weak.visibility)
            assertTrue("${weak.text}",text in weak.text)
        }
    }
    // Seen on the phone: a computer port that takes and gives. The power has to be there the whole time,
    // and the warning has to go within half a minute once the battery fills again.
    @Test fun aWeakPortKeepsItsNumber() {
        assertEquals("1.5 W",live(97,1.5).copy(draining = true,slow = true).barPower)
        assertEquals("0.0 W",live(97,-.02).copy(draining = true).barPower)
        assertEquals("-1.2 W",live(97,-1.2).copy(draining = true).barPower)
        assertEquals("0.0 W",live(97,-1.2).copy(draining = false).barPower)
        assertNull(live(100,0.0,BM.BATTERY_STATUS_FULL,Eta.FULL).barPower)
        assertEquals(15_000L,readPause(false,false,true))
        assertEquals(60_000L,readPause(false,false,false))
        assertEquals(3_000L,readPause(false,true,true))
        for (before in listOf(-125.0,-400.0,-600.0)) {
            val f = PowerForecast(); val steady = Steady(false)
            var t = 0L; var warned = false; var gone = -1L
            repeat(8) { warned = steady.update(t,f.update(t,true,true,97,null,before,5000.0,1_200_000).slow || before < 0); t += 15_000 }
            assertTrue(warned)
            val turned = t
            while (gone < 0 && t < turned+300_000) {
                val slow = f.update(t,true,true,97,null,380.0,5000.0,1_200_000).slow
                if (!steady.update(t,slow)) gone = t-turned
                t += 15_000
            }
            assertTrue("after $before mA gone in $gone ms",gone in 0..30_000)
        }
    }
    @Test fun chinese() = all("zh")
    @Test fun chineseLarge() { org.robolectric.RuntimeEnvironment.setFontScale(1.3f); all("zh-big") }
    @Test @Config(qualifiers = "zh-rCN-w384dp-h832dp-night-xhdpi") fun night() = all("night")
    @Test @Config(qualifiers = "en-rUS-w360dp-h740dp-xhdpi") fun english() = all("en")
    @Test @Config(qualifiers = "ru-rRU-w360dp-h740dp-xhdpi") fun russian() { org.robolectric.RuntimeEnvironment.setFontScale(1.3f); all("ru-big") }
    @Test @Config(qualifiers = "es-rES-w360dp-h740dp-xhdpi") fun spanish() { org.robolectric.RuntimeEnvironment.setFontScale(1.3f); all("es-big") }
    @Test @Config(qualifiers = "ar-rEG-ldrtl-w384dp-h832dp-xhdpi") fun arabic() = all("ar")

    @Test fun theSwitchShowsWhatItLooksLike() {
        ui.runOnIdle {
            app.live.value = live()
            ui.activity.setContent { VoltTheme(false) { BatteryRoot(ui.activity,Screen.REMINDERS) } }
        }
        ui.onNodeWithTag("bar").assertExists()
        System.getenv("VOLTLOG_TEST_SHOTS")?.let { dir ->
            val v = ui.activity.window.decorView
            val bmp = Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888)
            ui.runOnIdle { v.draw(Canvas(bmp)) }
            File(dir,"bar-page.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
        }
        ui.runOnIdle { app.live.value = live(73) }
        ui.waitForIdle()
        ui.runOnIdle { app.live.value = live(plugged = 0,status = BM.BATTERY_STATUS_DISCHARGING) }
        ui.onNodeWithTag("bar").assertDoesNotExist()
    }
}
