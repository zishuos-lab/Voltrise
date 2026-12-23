package dev.voltlog.s25

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.BatteryManager as BM
import android.os.LocaleList
import android.util.SizeF
import android.view.View
import android.view.View.MeasureSpec.EXACTLY
import android.view.View.MeasureSpec.makeMeasureSpec
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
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
import org.robolectric.annotation.GraphicsMode
import java.io.File

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37],qualifiers = "zh-rCN-w384dp-h832dp-xxhdpi")
class WidgetTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.app
    private val manager get() = AppWidgetManager.getInstance(app)
    private val noon = Daylight.of(Phase.MORNING)

    private fun live(level: Int,plugged: Boolean,left: Long? = 7*3_600_000L+40*60_000,status: Power? = null,draining: Boolean = false,slow: Boolean = false,mono: Long = 500000): Live {
        val now = 1_766_282_880_000L
        val raw = Raw(now,mono,if (plugged) 1 else 0,level,if (plugged) BM.BATTERY_STATUS_CHARGING else BM.BATTERY_STATUS_DISCHARGING,4100,31.0,110,
            if (plugged) 5_800_000 else -378_000,2_000_000,null,null,emptyMap(),"")
        val s = Session(now-60_000,if (plugged) 1 else 0,level,null,now,500000,level,null,null,true,31.0,span = 60_000)
        return Live(raw,s,if (plugged) 5600.0 else -378.0,if (plugged) 23.9 else -1.55,if (left == null) Eta.UNKNOWN else Eta.LEFT,null,null,
            Calibration(Scale.MICRO,5,5,true),true,ChargePercent(level.toDouble(),LevelSource.WHOLE),left,null,slow,draining,
            status ?: if (plugged) Power.CHARGING else raw.power)
    }
    private fun night(on: Boolean): Context = ui.activity.createConfigurationContext(Configuration(ui.activity.resources.configuration).apply {
        uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or if (on) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO })
    private fun built(v: RemoteViews,size: SizeF,dark: Boolean = false): View {
        val c = night(dark); val d = c.resources.displayMetrics.density
        val box = FrameLayout(c); val view = v.apply(c,box); box.addView(view)
        repeat(2) { box.measure(makeMeasureSpec((size.width*d).toInt(),EXACTLY),makeMeasureSpec((size.height*d).toInt(),EXACTLY)); box.layout(0,0,box.measuredWidth,box.measuredHeight) }
        return box
    }
    private fun View.picture() = Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }
    private fun View.words(id: Int) = findViewById<TextView>(id).text.toString()
    private fun save(name: String,b: Bitmap) {
        val dir = System.getenv("VOLTLOG_TEST_SHOTS") ?: return
        File(dir,"$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    private fun fits(v: TextView,what: String) {
        val l = v.layout
        assertTrue("$what cut: ${v.text}",l.height <= v.height-v.paddingTop-v.paddingBottom+2 && (0 until l.lineCount).all { l.getEllipsisCount(it) == 0 && l.getLineMax(it) <= v.width-v.paddingLeft-v.paddingRight+2 } &&
            l.getLineEnd(l.lineCount-1) >= v.text.trimEnd().length)
    }

    @Test fun everyStateHasItsPicture() = ui.runOnIdle {
        val states = listOf("use" to live(62,false),"charge" to live(62,true,34*60_000),"low" to live(12,false,70*60_000),"full" to live(100,true,null,Power.FULL),"empty" to live(1,false,null),"slow" to live(55,true,null,draining = true,slow = true))
        for (k in WidgetKind.entries) for (dark in listOf(false,true)) {
            val seen = states.map { (name,l) ->
                built(app.widgets.picture(k,k.size,g = glance(l),day = if (dark) Daylight.of(Phase.NIGHT) else noon),k.size,dark).also { v ->
                    fits(v.findViewById(R.id.widget_level),"$k $name"); fits(v.findViewById(R.id.widget_note),"$k $name")
                }.picture().also { save("widget-$k-${if (dark) "dark" else "light"}-$name",it) }
            }
            for (i in seen.indices) for (j in 0 until i) assertFalse("$k $i $j",seen[i].sameAs(seen[j]))
        }
        for (l in Landscape.entries) save("widget-SCENE-$l",built(app.widgets.picture(WidgetKind.SCENE,SizeF(340f,160f),g = glance(states[0].second),look = l,day = noon),SizeF(340f,160f)).picture())
        val plain = Glance(62,true,true,.8f,"","")
        for (k in WidgetKind.entries) save("preview-$k",built(app.widgets.picture(k,k.size,g = plain,day = noon),k.size).picture())
    }

    @Test fun theSunAndTheMoonAreNeverCut() = ui.runOnIdle {
        val moon = 0xFFE3F7FF.toInt()
        for (l in Landscape.entries) for (part in listOf(.05f,.3f,.5f,.7f,.95f)) {
            val b = built(app.widgets.picture(WidgetKind.SCENE,WidgetKind.SCENE.size,g = glance(live(62,false)),look = l,day = Daylight(Phase.NIGHT,Phase.NIGHT,0f,1.5f,part)),WidgetKind.SCENE.size).picture()
            assertTrue("$l $part",(0 until b.height/2).none { y -> (b.width-12 until b.width).any { x -> b.getPixel(x,y) == moon } })
            save("widget-moon-$l-$part",b)
        }
    }

    @Test fun theWaterStandsAtTheLevel() = ui.runOnIdle {
        fun wet(level: Int): Double {
            val b = built(app.widgets.picture(WidgetKind.BAR,WidgetKind.BAR.size,g = Glance(level,true,true,0f,"","")),WidgetKind.BAR.size).picture()
            val y = b.height*9/10; val dry = 0xFFD9EFEA.toInt()
            val from = b.width/20
            return (from until b.width-from).count { b.getPixel(it,y).let { p -> maxOf(Math.abs(Color.red(p)-Color.red(dry)),Math.abs(Color.green(p)-Color.green(dry))) > 6 } }/(b.width-2.0*from)
        }
        val seen = listOf(0,10,30,50,70,90,100).map(::wet)
        assertTrue("$seen",seen.zipWithNext().all { (a,b) -> b > a-.001 } && seen.last() > .995 && seen[3] in .4..0.62)
    }

    @Test fun theWordsAreShortAndTrue() = ui.runOnIdle {
        assertEquals("还能用 7 小时",glance(live(62,false)).time)
        assertEquals("34 分钟充满",glance(live(62,true,34*60_000)).time)
        assertEquals("1 小时 20 分钟充满",glance(live(62,true,80*60_000)).time)
        assertEquals("正在估算",glance(live(62,false,null)).time)
        assertEquals("充电中",glance(live(62,true,null)).time)
        assertEquals("a charger that loses never promises a full battery",tr(R.string.draining),glance(live(62,true,34*60_000,draining = true)).time)
        assertFalse(glance(live(62,true,34*60_000,draining = true)).charging)
        assertFalse(glance(live(100,true,60_000,Power.FULL)).charging)
        assertTrue(glance(live(20,false)).low); assertFalse(glance(live(21,false)).low); assertFalse(glance(live(12,true,60_000)).low)
    }

    @Test fun aWidgetFollowsTheBattery() {
        val shadow = shadowOf(manager)
        val ids = ui.runOnIdle { app.enabled = true; app.live.value = live(62,false)
            WidgetKind.entries.associateWith { shadow.createWidget(it.provider,it.layout) } }
        fun level(k: WidgetKind) = shadow.getViewFor(ids.getValue(k)).words(R.id.widget_level)
        fun await(what: String) { val end = System.nanoTime()+8_000_000_000; while (System.nanoTime() < end) { ui.waitForIdle(); if (WidgetKind.entries.all { level(it) == what }) return; Thread.sleep(20) }; fail("$what: ${WidgetKind.entries.map(::level)}") }
        await("62%")
        ui.runOnIdle { live(61,false,mono = 501000).let { app.live.value = it; app.widgets.follow(it,false) } }
        await("61%")
        ui.runOnIdle { app.enabled = false }
        await("—")
        ui.runOnIdle { assertEquals("监测已停止",shadow.getViewFor(ids.getValue(WidgetKind.CIRCLE)).words(R.id.widget_note)) }
        ui.runOnIdle { shadow.getViewFor(ids.getValue(WidgetKind.BAR)).findViewById<View>(android.R.id.background).performClick()
            assertEquals(MainActivity::class.java.name,shadowOf(app as Application).nextStartedActivity.component?.className) }
    }

    @Test fun smallChangesWait() {
        val shadow = shadowOf(manager)
        val id = ui.runOnIdle { app.enabled = true; app.live.value = live(62,false); shadow.createWidget(CircleWidget::class.java,R.layout.widget_circle) }
        fun note(): String { repeat(40) { ui.waitForIdle(); Thread.sleep(10) }; return shadow.getViewFor(id).words(R.id.widget_note) }
        fun next(left: Long,mono: Long,screen: Boolean) = ui.runOnIdle { live(62,false,left,mono = mono).let { app.live.value = it; app.widgets.follow(it,screen) } }
        next(7*3_600_000L,500000,true); assertEquals("还能用 7 小时",note())
        next(6*3_600_000L,530000,true); assertEquals("not twice a minute","还能用 7 小时",note())
        next(6*3_600_000L,700000,false); assertEquals("nobody looks","还能用 7 小时",note())
        next(6*3_600_000L,701000,true); assertEquals("还能用 6 小时",note())
    }

    @Test fun picturesStayWithinTheLimitOfTheSystem() = ui.runOnIdle {
        val m = app.resources.displayMetrics
        for (k in WidgetKind.entries) {
            val parcel = android.os.Parcel.obtain()
            val sizes = listOf(SizeF(360f,360f),SizeF(700f,160f),SizeF(361f,361f),SizeF(800f,400f))
            sizes.sumOf { s -> val v = built(app.widgets.picture(k,s,sizes.size,glance(live(62,true))),s).findViewById<android.widget.ImageView>(R.id.widget_picture).drawable
                2L*v.intrinsicWidth*v.intrinsicHeight*4 }.let { assertTrue("$k $it",it < m.widthPixels.toLong()*m.heightPixels*4*3/2) }
            parcel.recycle()
        }
    }

    @Test fun everyLanguageFits() = ui.runOnIdle {
        for (l in Language.entries) {
            @Suppress("DEPRECATION")
            app.resources.updateConfiguration(Configuration(app.resources.configuration).apply { setLocales(LocaleList.forLanguageTags(l.tag)) },app.resources.displayMetrics)
            for (k in WidgetKind.entries) for ((i,g) in listOf(glance(live(62,false)),glance(live(100,true,100*60_000)),glance(live(55,true,null,draining = true,slow = true)),Glance(null,false,false,0f,tr(R.string.monitoring_off),tr(R.string.monitoring_off))).withIndex()) {
                val v = built(app.widgets.picture(k,k.size,g = g,day = noon),k.size)
                fits(v.findViewById(R.id.widget_level),"$l $k $i"); fits(v.findViewById(R.id.widget_note),"$l $k $i")
                assertEquals(if (l == Language.ARABIC) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR,v.findViewById<View>(android.R.id.background).layoutDirection)
                save("widget-lang-${l.tag}-$k-$i",v.picture())
            }
        }
    }

    @Test fun thePageOffersAllThree() {
        val shadow = shadowOf(manager)
        ui.runOnIdle { app.enabled = true; app.running.value = true; app.live.value = live(62,false); shadow.setRequestPinAppWidgetSupported(true)
            app.prefs.edit().putBoolean("intro",true).commit(); ui.activity.allowed = true; ui.activity.unrestricted = true }
        fun page(dark: Boolean) = ui.runOnIdle { ui.activity.setContent { VoltTheme(dark) { BatteryRoot(ui.activity,Screen.WIDGETS) } } }
        page(false)
        ui.waitForIdle(); ui.runOnIdle { save("widget-page-top",ui.activity.window.decorView.picture()) }
        for (k in WidgetKind.entries) ui.onNodeWithTag("add${k.name}").performScrollTo().assertIsDisplayed()
        ui.onNodeWithTag("addCIRCLE").performScrollTo()
        ui.waitForIdle(); ui.runOnIdle { save("widget-page",ui.activity.window.decorView.picture()) }
        ui.onNodeWithTag("addSCENE").performScrollTo().performClick()
        ui.waitForIdle(); ui.runOnIdle { save("widget-page-end",ui.activity.window.decorView.picture())
            assertEquals(1,manager.getAppWidgetIds(ComponentName(app,SceneWidget::class.java)).size) }
    }
}
