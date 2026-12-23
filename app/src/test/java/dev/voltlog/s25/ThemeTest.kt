package dev.voltlog.s25

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.BatteryManager as BM
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37],qualifiers = "zh-rCN-w384dp-h832dp-xxhdpi")
class ThemeTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.app

    private fun picture() = ui.runOnIdle { ui.activity.window.decorView.let { v -> Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) } } }
    private fun shot(name: String) {
        ui.waitForIdle()
        val dir = System.getenv("VOLTLOG_TEST_SHOTS") ?: return
        File(dir,"$name.png").outputStream().use { picture().compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    // One place for all pages: Compose may take two literal pages in one function for the same one.
    private fun page(night: Boolean = false,moment: Float = 2f,font: Float = 1f,content: @Composable () -> Unit) = ui.runOnIdle {
        ui.activity.setContent { CompositionLocalProvider(LocalSkyTime provides moment,LocalDensity provides Density(LocalDensity.current.density,font)) { VoltTheme(night,content) } }
    }
    private fun battery(level: Int,plugged: Boolean) = ui.runOnIdle {
        val now = System.currentTimeMillis()
        val raw = Raw(now,500000,if (plugged) 1 else 0,level,if (plugged) BM.BATTERY_STATUS_CHARGING else BM.BATTERY_STATUS_DISCHARGING,4100,31.0,110,
            if (plugged) 5_800_000 else -378_000,2_000_000,null,null,emptyMap(),"")
        val s = Session(now-60_000,if (plugged) 1 else 0,level,null,now,500000,level,null,null,true,31.0,span = 60_000)
        app.running.value = true
        app.live.value = Live(raw,s,if (plugged) 5600.0 else -378.0,if (plugged) 23.9 else -1.55,Eta.LEFT,null,null,Calibration(Scale.MICRO,5,5,true),true,ChargePercent(level.toDouble(),LevelSource.WHOLE),110*60_000L)
        app.prefs.edit().putBoolean("intro",true).commit()
        ui.activity.allowed = true; ui.activity.unrestricted = true
    }

    @Test fun theSeaRisesWithTheLevel() {
        for (x in 0..390 step 10) {
            val line = (0..100).map { tideLine(x.toFloat(),it/100f) }
            assertTrue("$x",line.last() > line.first()+70 && line.zipWithNext().all { (a,b) -> b > a-.05f })
        }
        assertEquals(1f,aground(.05f),0f)
        assertEquals(1f,aground(.15f),0f)
        assertEquals(0f,aground(.5f),0f)
        assertEquals(0f,aground(1f),0f)
        val lift = (0..100).map { aground(it/100f) }
        assertTrue(lift.zipWithNext().all { (a,b) -> b <= a+.01f })
    }

    @Test fun theChoiceIsKept() {
        assertEquals("the lake stays for everyone who chose nothing",Landscape.LAKE,app.landscape.value)
        page { BatteryRoot(ui.activity,Screen.THEME) }
        ui.onNodeWithTag("themeLAKE").assertIsSelected()
        ui.onNodeWithTag("themeTIDE").assertIsNotSelected().performClick().assertIsSelected()
        ui.onNodeWithTag("themeLAKE").assertIsNotSelected()
        ui.runOnIdle {
            assertEquals(Landscape.TIDE,app.landscape.value)
            app.landscape.value = Landscape.LAKE
            app.loadSavedSettings()
            assertEquals("still there after a restart",Landscape.TIDE,app.landscape.value)
            app.prefs.edit().putString("landscape","SOMETHING NEWER").commit(); app.loadSavedSettings()
            assertEquals("an unknown name never breaks the page",Landscape.LAKE,app.landscape.value)
        }
    }

    @Test fun theHomePageShowsTheChosenPicture() {
        battery(62,false)
        val seen = Landscape.entries.map { l ->
            ui.runOnIdle { app.choose(l) }
            page { BatteryRoot(ui.activity,Screen.BATTERY) }
            ui.waitForIdle(); picture()
        }
        assertFalse(seen[0].sameAs(seen[1]))
        ui.onNodeWithContentDescription("Voltrise").assertIsDisplayed()
        for ((name,night,level,plugged) in listOf(listOf("home-light",false,62,false),listOf("home-dark",true,62,false),listOf("home-charging",false,62,true),listOf("home-low",false,12,false))) {
            battery(level as Int,plugged as Boolean)
            page(night as Boolean) { BatteryRoot(ui.activity,Screen.BATTERY) }
            shot("theme-$name")
        }
        page(font = 1.3f) { BatteryRoot(ui.activity,Screen.BATTERY) }; shot("theme-home-big")
        for (night in listOf(false,true)) { page(night) { BatteryRoot(ui.activity,Screen.THEME) }; shot("theme-page-$night") }
        page { BatteryRoot(ui.activity,Screen.SETTINGS) }; ui.onNodeWithText("首页主题").performScrollTo(); shot("theme-settings")
        page { BatteryRoot(ui.activity,Screen.ABOUT) }; shot("theme-about")
        ui.onNodeWithTag("logo").assertIsDisplayed().assertWidthIsAtLeast(100.dp)
        ui.runOnIdle { app.prefs.edit().putBoolean("intro",false).commit() }
        page { BatteryRoot(ui.activity,Screen.BATTERY) }; shot("theme-intro")
        ui.onNodeWithTag("logo").assertIsDisplayed().assertWidthIsAtLeast(120.dp)
    }

    // The logo never runs into the two buttons, whatever the size of the letters.
    @Test fun theLogoLeavesRoomForTheButtons() {
        battery(62,false)
        for (font in listOf(1f,1.3f,2f)) {
            page(font = font) { BatteryRoot(ui.activity,Screen.BATTERY) }
            ui.waitForIdle()
            val logo = ui.onNodeWithTag("logo").getUnclippedBoundsInRoot()
            val bulb = ui.onNodeWithContentDescription(tr(R.string.guide_title)).getUnclippedBoundsInRoot()
            assertTrue("$font $logo $bulb",logo.right <= bulb.left+13.dp)
        }
    }

    @Test fun theTideInEveryHourAndWeather() {
        fun row(name: String,night: Boolean = false,moment: Float = 2f,items: List<@Composable (Modifier) -> Unit>) {
            page(night,moment) { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { for (i in items) i(Modifier.fillMaxWidth().height(200.dp)) } }
            shot(name)
        }
        fun sea(level: Float,plugged: Boolean,w: Weather?,flow: Float,p: Phase): @Composable (Modifier) -> Unit =
            { Horizon(level,plugged,it,w,flow,hour = Daylight.of(p),look = Landscape.TIDE) }
        row("tide-levels",items = listOf(1f,.6f,.3f,.08f).map { sea(it,false,null,0f,Phase.AFTERNOON) })
        row("tide-flow",items = listOf(.1f,.4f,1f).map { sea(.5f,true,null,it,Phase.MORNING) }+sea(.5f,true,null,.4f,Phase.EVENING))
        val order = Phase.entries.drop(1)+Phase.NIGHT
        for (night in listOf(false,true)) for ((part,some) in order.chunked(4).withIndex())
            row("tide-hours-${if (night) "dark" else "light"}-$part",night,items = some.map { sea(.7f,it.ordinal%2 == 0,null,.4f,it) })
        for (p in listOf(Phase.AFTERNOON,Phase.NIGHT)) for ((part,codes) in listOf(listOf(0,2,3,45),listOf(63,75,95)).withIndex())
            row("tide-weather-$p-$part",moment = 7.1f,items = codes.map { sea(.6f,false,Weather(it,3.0,0),0f,p) })
    }

    @Test fun theHomePageArrivesInLayers() {
        val starts = (0..2000 step 20).map { layerStart(it.toFloat()) }
        assertTrue(starts.zipWithNext().all { (a,b) -> b >= a })
        assertTrue("the name comes before everything else",starts.first() > 0f)
        assertEquals("all there at the end",1f,layerShown(OPENING_MS-1f,layerStart(2000f,170f)),.01f)
        assertEquals("nothing is hidden without an opening",OPENING_MS,ui.activity.opening.floatValue,0f)
        battery(62,false)
        page { BatteryRoot(ui.activity,Screen.BATTERY) }
        ui.waitForIdle()
        // How much there is to see between two heights, in dp.
        fun seen(from: Int,to: Int) = picture().let { b -> val empty = b.getPixel(3,b.height-3)
            (from*3 until to*3 step 6).sumOf { y -> (0 until b.width step 6).count { x -> b.getPixel(x,y) != empty } } }
        fun at(ms: Float) { ui.runOnIdle { ui.activity.opening.floatValue = ms }; ui.waitForIdle(); shot("opening-${ms.toInt()}") }
        at(0f); assertEquals(0,seen(0,800))
        at(100f); assertTrue(seen(10,55) > 0); assertEquals(0,seen(70,800))
        at(300f); assertTrue(seen(70,250) > 0); assertEquals(0,seen(480,800))
        at(450f); at(600f); at(800f)
        at(OPENING_MS); assertTrue(seen(480,800) > 0)
    }
}
