package dev.voltlog.s25

import android.Manifest
import android.app.Application
import android.appwidget.AppWidgetManager
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.LocaleList
import android.os.SystemClock
import android.util.SizeF
import android.view.View
import android.view.View.MeasureSpec.EXACTLY
import android.view.View.MeasureSpec.makeMeasureSpec
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.RemoteViews
import android.widget.TextView
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37],qualifiers = "zh-rCN-w384dp-h832dp-xxhdpi")
class DeviceWidgetTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.app
    private val kinds = WidgetKind.entries.filter { it.devices }
    private fun buds(l: Int = 82,r: Int = 79,c: Int = 60,here: Boolean = true) = Kept(Gadget("小明的 Buds4 Pro",Shape.EARBUDS,null,mapOf(Part.LEFT to l,Part.RIGHT to r,Part.CASE to c)),here,0)
    private fun watch(n: Int? = 64,here: Boolean = true) = Kept(Gadget("Galaxy Watch7",Shape.WATCH,n),here,0)
    private fun near(vararg k: Kept) = Nearby(true,true,read = true,kept = k.toList())

    private fun built(v: RemoteViews,size: SizeF,dark: Boolean = false): View {
        val c: Context = ui.activity.createConfigurationContext(Configuration(ui.activity.resources.configuration).apply {
            uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO })
        val d = c.resources.displayMetrics.density
        val box = FrameLayout(c); box.addView(v.apply(c,box))
        repeat(2) { box.measure(makeMeasureSpec((size.width*d).toInt(),EXACTLY),makeMeasureSpec((size.height*d).toInt(),EXACTLY)); box.layout(0,0,box.measuredWidth,box.measuredHeight) }
        return box
    }
    private fun View.all(): List<View> = if (visibility != View.VISIBLE) emptyList() else listOf(this)+((this as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).all() } } ?: emptyList())
    private fun View.words() = all().filterIsInstance<TextView>().map { it.text.toString().filter { c -> c.code !in 0x2066..0x2069 && c.code != 0x200E } }
    private fun save(name: String,v: View) {
        val dir = System.getenv("VOLTLOG_TEST_SHOTS") ?: return
        val b = Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        File(dir,"$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    private fun fits(v: View,what: String) = v.all().filterIsInstance<TextView>().forEach { t ->
        val l = t.layout
        assertTrue("$what cut: ${t.text}",t.width > 0 && l.height <= t.height-t.paddingTop-t.paddingBottom+2 && (0 until l.lineCount).all { l.getEllipsisCount(it) == 0 && l.getLineMax(it) <= t.width-t.paddingLeft-t.paddingRight+2 })
    }

    @Test fun everyStateFitsAndShows() = ui.runOnIdle {
        val states = listOf("use" to near(buds(),watch()),"gone" to near(buds(here = false),watch()),"low" to near(buds(46,18,30),watch(12)),"full" to near(buds(100,100,100),watch(100)),
            "unknown" to near(watch(null)),"none" to near(),"off" to Nearby(),"wait" to Nearby(true,true))
        for (k in kinds) for (dark in listOf(false,true)) for ((name,n) in states) {
            val v = built(devicePicture(app,k,k.size,1,n),k.size,dark)
            fits(v,"$k $name"); save("device-$k-${if (dark) "dark" else "light"}-$name",v)
        }
        for ((k,s) in listOf(WidgetKind.DEVICE_ROW to SizeF(401f,97f),WidgetKind.DEVICE_ROW to SizeF(320f,60f),WidgetKind.DEVICE_ROW to SizeF(188f,97f),WidgetKind.DEVICE_LIST to SizeF(401f,219f),WidgetKind.DEVICE_PAIR to SizeF(188f,219f),WidgetKind.DEVICE_PAIR to SizeF(401f,97f)))
            built(devicePicture(app,k,s,1,states[0].second),s).let { fits(it,"$k $s"); save("device-size-$k-${s.width.toInt()}x${s.height.toInt()}",it) }
        for (k in kinds) save("preview-$k",built(devicePicture(app,k,k.size,1,near(buds(),watch()),true),k.size))
    }

    @Test fun theNumbersAreTheRightOnes() = ui.runOnIdle {
        fun words(k: WidgetKind,vararg d: Kept) = built(devicePicture(app,k,k.size,1,near(*d)),k.size).words()
        assertEquals(listOf("82%","左耳","79%","右耳","60%","充电盒","64%","手表"),words(WidgetKind.DEVICE_ROW,buds(),watch()))
        assertEquals("an old number says so",listOf("82%","上次","79%","上次","60%","上次","64%","手表"),words(WidgetKind.DEVICE_ROW,buds(here = false),watch()))
        assertEquals("the one that runs out first",listOf("79%","64%"),words(WidgetKind.DEVICE_PAIR,buds(),watch()))
        assertEquals("the case is not an earbud",listOf("79%"),words(WidgetKind.DEVICE_PAIR,buds(c = 5)))
        assertEquals(listOf("—","手表"),words(WidgetKind.DEVICE_ROW,watch(null)))
        assertEquals(listOf("小明的 Buds4 Pro · 上次","左耳","82%","右耳","79%","充电盒","60%","Galaxy Watch7","64%"),words(WidgetKind.DEVICE_LIST,buds(here = false),watch()))
        // Too narrow for every part: one number for the earbuds, and the watch stays.
        val s = SizeF(188f,97f); assertEquals(listOf("79%","耳机","64%","手表"),built(devicePicture(app,WidgetKind.DEVICE_ROW,s,1,near(buds(),watch())),s).words())
        assertEquals(listOf("没有连着的蓝牙设备"),words(WidgetKind.DEVICE_PAIR))
    }

    @Test fun lastLevelsAreKeptForADay() {
        val b = buds().gadget; val w = watch().gadget; val h = 3_600_000L
        val a = keep(emptyList(),listOf(w,b),0)
        assertEquals("the order never jumps",listOf(b to true,w to true),a.map { it.gadget to it.here })
        val gone = keep(a,listOf(w.copy(level = 60)),h)
        assertEquals(listOf(b to false,w.copy(level = 60) to true),gone.map { it.gadget to it.here })
        assertEquals("connected but silent",w to false,keep(a,listOf(b,w.copy(level = null)),h)[1].let { it.gadget to it.here })
        assertEquals(0,keep(gone,emptyList(),30*h).size)
        // One earbud alone comes under its own name and is not a second pair.
        val one = Gadget("Galaxy Buds4 Pro",Shape.EARBUDS,null,mapOf(Part.LEFT to 80))
        val alone = keep(a,listOf(one,w),h); assertEquals(listOf(one,w),alone.map { it.gadget })
        assertEquals(listOf(b,w),keep(alone,listOf(b,w),2*h).map { it.gadget })
    }

    @Test fun itReadsOnlyForAWidgetAndNotOften() {
        var reads = 0; val scope = kotlinx.coroutines.MainScope()
        val desk = app.devices
        desk.reader = { reads++; listOf(Found("Galaxy Watch7",Shape.WATCH,64)) }
        fun tend(wanted: Boolean): Int { ui.runOnIdle { desk.tend(scope,wanted) }; repeat(30) { ui.waitForIdle(); shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(100)); Thread.sleep(5) }; return reads }
        assertEquals("switched off",0,tend(true))
        shadowOf(app as Application).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        ui.runOnIdle { desk.turn(true) }
        assertEquals("no widget",0,tend(false))
        assertEquals(1,tend(true)); assertEquals("not again at once",1,tend(true))
        app.sendBroadcast(Intent(BluetoothDevice.ACTION_ACL_CONNECTED)); shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(desk.news); assertEquals("a device came",2,tend(true)); assertFalse(desk.news)
        SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis()+6*60_000)
        assertEquals("some minutes later",3,tend(true))
        tend(false); app.sendBroadcast(Intent(BluetoothDevice.ACTION_ACL_CONNECTED)); shadowOf(android.os.Looper.getMainLooper()).idle()
        assertFalse("nobody listens any more",desk.news)
    }

    @Test fun aWidgetFollowsTheDevices() {
        val shadow = shadowOf(AppWidgetManager.getInstance(app))
        shadowOf(app as Application).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        app.devices.reader = { listOf(Found("Galaxy Watch7",Shape.WATCH,64)) }
        val ids = ui.runOnIdle { kinds.associateWith { shadow.createWidget(it.provider,it.layout) } }
        fun await(what: String) { val end = System.nanoTime()+8_000_000_000; fun all() = kinds.map { shadow.getViewFor(ids.getValue(it)).words() }
            while (System.nanoTime() < end) { ui.waitForIdle(); if (all().all { what in it }) return; Thread.sleep(20) }; fail("$what: ${all()}") }
        await("点一下，开启蓝牙设备电量")
        ui.runOnIdle { app.devices.turn(true) }
        runBlocking { app.devices.refresh() }; await("64%")
        app.devices.reader = { listOf(Found("Galaxy Watch7",Shape.WATCH,63)) }
        runBlocking { app.devices.refresh() }; await("63%")
        ui.runOnIdle { app.devices.turn(false) }; await("点一下，开启蓝牙设备电量")
    }

    @Test fun picturesStayWithinTheLimitOfTheSystem() = ui.runOnIdle {
        val m = app.resources.displayMetrics
        val sizes = listOf(SizeF(360f,360f),SizeF(700f,160f),SizeF(361f,361f),SizeF(800f,400f))
        val many = near(buds(),watch(),watch().copy(gadget = Gadget("Mouse",Shape.OTHER,50)),watch().copy(gadget = Gadget("WH-1000XM5",Shape.HEADPHONES,70)))
        for (k in kinds) sizes.sumOf { s -> built(devicePicture(app,k,s,sizes.size,many),s).all().filterIsInstance<ImageView>().sumOf { 2L*it.drawable.intrinsicWidth*it.drawable.intrinsicHeight*4 } }
            .let { assertTrue("$k $it",it < m.widthPixels.toLong()*m.heightPixels*4*3/2) }
    }

    @Test fun everyLanguageFits() = ui.runOnIdle {
        for (l in Language.entries) {
            @Suppress("DEPRECATION")
            app.resources.updateConfiguration(Configuration(app.resources.configuration).apply { setLocales(LocaleList.forLanguageTags(l.tag)) },app.resources.displayMetrics)
            for (k in kinds) for ((name,n) in listOf("full" to near(buds(100,100,100),watch(100)),"gone" to near(buds(here = false),watch()),"none" to near(),"off" to Nearby())) {
                val v = built(devicePicture(app,k,k.size,1,n),k.size); fits(v,"$l $k $name"); save("device-lang-${l.tag}-$k-$name",v)
            }
        }
    }

    @Test fun thePageAsksFirst() {
        val shadow = shadowOf(AppWidgetManager.getInstance(app))
        ui.runOnIdle { shadow.setRequestPinAppWidgetSupported(true); app.prefs.edit().putBoolean("intro",true).commit(); ui.activity.allowed = true; ui.activity.unrestricted = true
            ui.activity.setContent { VoltTheme(false) { BatteryRoot(ui.activity,Screen.WIDGETS) } } }
        ui.onNodeWithTag("addDEVICE_ROW").performScrollTo().assertTextEquals("先开启蓝牙设备电量")
        ui.onNodeWithTag("addDEVICE_LIST").performScrollTo(); ui.waitForIdle(); ui.runOnIdle { save("device-page",ui.activity.window.decorView) }
        shadowOf(app as Application).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        app.devices.reader = { listOf(Found("Galaxy Watch7",Shape.WATCH,64)) }
        ui.onNodeWithTag("addDEVICE_ROW").performScrollTo().performClick()
        ui.onNodeWithTag("addDEVICE_ROW").assertTextEquals("添加到桌面").performClick()
        ui.runOnIdle { assertEquals(1,AppWidgetManager.getInstance(app).getAppWidgetIds(android.content.ComponentName(app,DeviceRowWidget::class.java)).size) }
    }
}
