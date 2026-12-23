package dev.voltlog.s25

import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.BatteryManager as BM
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBuild
import java.io.File

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37],qualifiers = "zh-rCN-w384dp-h832dp-xhdpi")
class SpeedTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val types = listOf("2/0/false/1/4","1/1/true/1/6","1/3/true/1/38","1/4/true/1/38")
    @After fun reset() { BrandCharging.learned = emptyMap() }
    private fun session(signals: String?, mode: Mode = Mode.UNKNOWN, basis: Basis = Basis.NONE, kind: Int = 1): Session {
        val now = System.currentTimeMillis()
        return Session(now-600_000,kind,21,1_000_000,now,500000,58,2_000_000,300.0,true,31.0,span=600_000,signals=signals,mode=mode,basis=basis)
    }
    private fun live(s: Session, watts: Double? = 23.9, status: Int = BM.BATTERY_STATUS_CHARGING, plug: Int = 1): Live {
        val raw = Raw(s.last,500000,plug,58,status,4100,31.0,110,5_800_000,2_000_000,null,null,emptyMap(),"")
        return Live(raw,s,watts?.times(240),watts,Eta.LEFT,null,null,Calibration(Scale.MICRO,5,5,true),true,
            ChargePercent(58.0,LevelSource.WHOLE),94*60_000L,null)
    }
    @Test fun aKnownNameDecides() {
        types.forEachIndexed { i,t -> assertEquals(t,i,chargeSpeed(session("$t=600000"),"samsung")) }
        assertEquals("another fast type",1,chargeSpeed(session("1/2/true/1/41=600000"),"samsung"))
        // A weak moment does not take a bolt away from a charger with a name.
        assertEquals(3,live(session("1/4/true/1/38=600000",Mode.NORMAL,Basis.CELL),2.0).let { chargeSpeed(it.session,"samsung") })
        assertEquals("the newest part counts",1,chargeSpeed(session("1/4/true/1/38=600000;1/1/true/1/6=20000"),"samsung"))
    }
    @Test fun otherPhonesGoByPowerOrByTheirOwnName() {
        val modes = listOf(Mode.UNKNOWN to 0,Mode.NORMAL to 0,Mode.FAST to 1,Mode.SUPER to 2,Mode.SUPER2 to 3,Mode.WIRELESS to 0,Mode.WIRELESS_FAST to 1)
        for ((m,n) in modes) assertEquals(m.name,n,chargeSpeed(session("1////=600000",m,Basis.CELL),"honor"))
        for ((w,n) in listOf(5.0 to 0,12.0 to 1,20.0 to 2,40.0 to 3))
            assertEquals("$w W",n,Charger.detect(false,null,null,w).let { chargeSpeed(session(null,it.mode,it.basis),"honor") })
        val s = session("1/77/true/1/9=600000",Mode.NORMAL,Basis.CELL)
        BrandCharging.learned = mapOf(s.spans.last().signal.key to Taught("超级快充",1))
        assertEquals(2,chargeSpeed(s,"honor"))
        BrandCharging.learned = mapOf(s.spans.last().signal.key to Taught("我的头",1))
        assertEquals("a name without a meaning",0,chargeSpeed(s,"honor"))
    }
    @Test fun noBoltsWhenNothingGoesIn() {
        val s = session("1/4/true/1/38=600000")
        assertNotNull(live(s).speed)
        assertNull(live(s,-1.0).speed)
        assertNull(live(s,0.0,BM.BATTERY_STATUS_FULL).speed)
        assertNull(live(s,0.0,BM.BATTERY_STATUS_NOT_CHARGING).speed)
        assertNull(live(session(null,kind = 0),-1.0,BM.BATTERY_STATUS_DISCHARGING,0).speed)
    }
    private fun save(name: String, b: Bitmap) = System.getenv("VOLTLOG_TEST_SHOTS")?.let { d ->
        File(d,"speed-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) } }
    private fun bars(name: String) {
        ShadowBuild.setManufacturer("samsung")
        val k = ui.activity.resources.displayMetrics.density
        var last = 0
        types.forEachIndexed { i,t ->
            val box = FrameLayout(ui.activity)
            val v = chargeBar(ui.activity.app,live(session("$t=600000"),listOf(4.5,14.2,21.6,38.0)[i])
                .copy(remainingMs = listOf(154,58,41,27)[i]*60_000L)).apply(ui.activity,box)
            box.addView(v)
            box.setPadding(28,24,28,24)
            box.setBackgroundColor(ui.activity.getColor(if (ui.activity.resources.configuration.isNightModeActive) android.R.color.system_neutral1_900 else android.R.color.white))
            ui.runOnUiThread {
                box.measure(View.MeasureSpec.makeMeasureSpec((300*k).toInt()+56,View.MeasureSpec.EXACTLY),0)
                box.layout(0,0,box.measuredWidth,box.measuredHeight)
            }
            val b = Bitmap.createBitmap(box.width,box.height,Bitmap.Config.ARGB_8888)
            ui.runOnUiThread { box.draw(Canvas(b)) }
            save("$name-$i",b)
            val bolt = v.findViewById<ImageView>(R.id.bar_bolt)
            assertEquals(View.VISIBLE,bolt.visibility)
            if (i > 1) assertTrue("more bolts are wider",bolt.width > last)
            last = bolt.width
            for (id in listOf(R.id.bar_level,R.id.bar_power,R.id.bar_left)) v.findViewById<TextView>(id).let {
                assertEquals("$name-$i ${it.text}",0,it.layout.getEllipsisCount(0)) }
            assertTrue(v.height/k <= 50)
        }
    }
    @Test fun barChinese() = bars("zh")
    @Test @Config(qualifiers = "zh-rCN-w384dp-h832dp-night-xhdpi") fun barNight() = bars("night")
    @Test @Config(qualifiers = "ru-rRU-w360dp-h740dp-xhdpi") fun barRussian() { RuntimeEnvironment.setFontScale(1.3f); bars("ru-big") }
    @Test @Config(qualifiers = "es-rES-w360dp-h740dp-xhdpi") fun barSpanish() { RuntimeEnvironment.setFontScale(1.3f); bars("es-big") }
    @Test @Config(qualifiers = "ar-rEG-ldrtl-w384dp-h832dp-xhdpi") fun barArabic() = bars("ar")

    private fun home(name: String) {
        ShadowBuild.setManufacturer("samsung")
        val app = ui.activity.app
        app.prefs.edit().putBoolean("intro",true).commit()
        types.forEachIndexed { i,t ->
            ui.runOnIdle {
                app.live.value = live(session("$t=600000"))
                ui.activity.setContent { VoltTheme(ui.activity.resources.configuration.isNightModeActive) { BatteryRoot(ui.activity,Screen.BATTERY) } }
            }
            ui.onNodeWithTag("speed$i",useUnmergedTree = true).assertIsDisplayed()
            val v = ui.activity.window.decorView
            val b = Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888)
            ui.runOnIdle { v.draw(Canvas(b)) }
            save("home-$name-$i",Bitmap.createBitmap(b,0,0,v.width,(v.height*.42).toInt()))
        }
        ui.runOnIdle { app.live.value = live(session("1/4/true/1/38=600000"),0.0,BM.BATTERY_STATUS_FULL) }
        ui.onNodeWithTag("speed3",useUnmergedTree = true).assertDoesNotExist()
    }
    @Test fun homeChinese() = home("zh")
    @Test @Config(qualifiers = "zh-rCN-w384dp-h832dp-night-xhdpi") fun homeNight() = home("night")
    @Test @Config(qualifiers = "ru-rRU-w360dp-h740dp-xhdpi") fun homeRussian() { RuntimeEnvironment.setFontScale(1.3f); home("ru-big") }

    @Test fun popUpAndBarCarryTheSameIcon() {
        ShadowBuild.setManufacturer("samsung")
        val service = Robolectric.buildService(CollectorService::class.java).get()
        val notices = Notices(service)
        val manager = ui.activity.app.getSystemService(NotificationManager::class.java)!!
        types.forEachIndexed { i,t ->
            val l = live(session("$t=600000"))
            notices.plugged(l,6000,true)
            notices.bar(l)
            val plug: Notification = shadowOf(manager).getNotification(Notices.PLUG)
            assertEquals(SPEED_ICON[i],plug.smallIcon.resId)
            assertEquals(SPEED_ICON[i],plug.getLargeIcon().resId)
            assertEquals(SPEED_ICON[i],shadowOf(manager).getNotification(Notices.BAR).smallIcon.resId)
        }
        val b = Bitmap.createBitmap(96*4,96,Bitmap.Config.ARGB_8888)
        SPEED_ICON.forEachIndexed { i,r -> ui.activity.getDrawable(r)!!.apply { setBounds(i*96+8,8,i*96+88,88) }.draw(Canvas(b)) }
        save("icons",b)
    }
}
