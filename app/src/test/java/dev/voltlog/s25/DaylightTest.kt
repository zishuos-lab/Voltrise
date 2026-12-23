package dev.voltlog.s25

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.BatteryManager as BM
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37],qualifiers = "zh-rCN-w384dp-h832dp-xhdpi")
class DaylightTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.app
    private val home = TimeZone.getDefault()
    @After fun back() = TimeZone.setDefault(home)

    private fun at(zone: String,month: Int,day: Int,h: Int,m: Int = 0): Daylight {
        val id = ZoneId.of(zone)
        val (lat,lon) = Zones.place(app,id)
        return Daylight.at(LocalDateTime.of(2026,month,day,h,m).atZone(id).toInstant().toEpochMilli(),lat,lon)
    }
    // Minutes after midnight at which the sun comes up and goes down.
    private fun sun(zone: String,month: Int,day: Int): Pair<Int,Int> {
        val up = (0 until 1440).filter { at(zone,month,day,it/60,it%60).sun in 0f..1f }
        return up.first() to up.last()
    }
    private fun near(h: Int,m: Int,found: Int) = assertTrue("$h:$m, found ${found/60}:${found%60}",kotlin.math.abs(h*60+m-found) <= 6)

    // Published times for the main city of each zone.
    @Test fun sunriseAndSunsetFollowTheTimeZone() {
        sun("Asia/Shanghai",12,21).let { (a,b) -> near(6,48,a); near(16,55,b) }
        sun("Asia/Shanghai",6,21).let { (a,b) -> near(4,51,a); near(19,1,b) }
        sun("Africa/Nairobi",12,21).let { (a,b) -> near(6,25,a); near(18,37,b) }
        sun("Europe/London",6,21).let { (a,b) -> near(4,43,a); near(21,21,b) }
        sun("America/New_York",12,21).let { (a,b) -> near(7,17,a); near(16,32,b) }
        // Names Android uses for zones that were renamed, and zones without a city.
        for (z in listOf("Asia/Calcutta","Asia/Saigon","Europe/Kiev")) assertTrue(z,at(z,3,20,12).sun in .3f.. .7f)
        assertTrue(at("Etc/GMT-8",3,20,12).sun in .4f.. .6f)
    }
    @Test fun everyPartOfTheDayComesInOrder() {
        for (z in listOf("Asia/Shanghai","Africa/Nairobi","Europe/Moscow","Arctic/Longyearbyen")) for (month in listOf(6,12)) {
            val seen = (0 until 1440).map { at(z,month,21,it/60,it%60).let { d -> if (d.mix < .5f) d.from else d.to } }
            val order = seen.filterIndexed { i,p -> i == 0 || p != seen[i-1] }
            val turn = order.indexOf(Phase.DAWN)
            assertEquals("$z $month: $order",Phase.entries.size,seen.toSet().size)
            assertEquals("$z $month",listOf(Phase.DAWN,Phase.MORNING,Phase.NOON,Phase.AFTERNOON,Phase.EVENING,Phase.DUSK),order.drop(turn).take(6))
        }
        // No jumps from one minute to the next, also around midnight.
        for (m in 0 until 1440) {
            val a = at("Asia/Shanghai",12,21,m/60,m%60).blend { it.sky[0] }
            val b = at("Asia/Shanghai",12,21,(m+1)%1440/60,(m+1)%60).blend { it.sky[0] }
            assertTrue("minute $m",listOf(a.red-b.red,a.green-b.green,a.blue-b.blue).all { kotlin.math.abs(it) < .03f })
        }
    }
    // The words lie on the sky behind a veil. Measured on the colours at that place, at any minute.
    @Test fun wordsStayReadableAtAnyHour() {
        var worst = 99.0
        for (m in 0 until 1440 step 2) {
            val d = at("Asia/Shanghai",12,21,m/60,m%60)
            val ink = if (d.dark) Color(0xFFF6F6FF) else Color(0xFF222447)
            val veil = if (d.dark) Color(0xFF191D3D) else Color(0xFFFAF9FF)
            for (i in 0..2) {
                // The veil is half as strong where the longest line ends.
                val under = lerp(d.blend { it.sky[i] },veil,if (i == 2) .42f else .5f)
                val (hi,lo) = listOf(ink.luminance(),under.luminance()).sortedDescending()
                worst = minOf(worst,(hi+.05)/(lo+.05))
            }
        }
        assertTrue("contrast $worst",worst >= 3.0)
    }

    private fun shot(name: String) {
        ui.waitForIdle()
        val dir = System.getenv("VOLTLOG_TEST_SHOTS") ?: return
        val bmp = ui.runOnIdle { ui.activity.window.decorView.let { v -> Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) } } }
        File(dir,"$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    @Test fun theThemeCanChangeBothWays() {
        fun pixel(): Color { ui.waitForIdle(); return ui.runOnIdle { ui.activity.window.decorView.let { v ->
            Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) } }.getPixel(300,20).let { Color(it) } } }
        fun show(night: Boolean,w: Weather?) = ui.runOnIdle { ui.activity.setContent { CompositionLocalProvider(LocalSkyTime provides 2f) { VoltTheme(night) {
            Horizon(.7f,false,Modifier.fillMaxWidth().height(200.dp),w,hour = Daylight.of(Phase.EVENING)) } } } }
        val seen = listOf(false,true,false).map { show(it,null); pixel().luminance() } + listOf(false,true,false).map { show(it,Weather(0,3.0,0)); pixel().luminance() }
        assertEquals("$seen",listOf(true,false,true,true,false,true),seen.map { it > .3f })
    }

    // One place for all pages: Compose may take two literal pages in one function for the same one.
    private fun page(night: Boolean,moment: Float,content: @androidx.compose.runtime.Composable () -> Unit) = ui.runOnIdle {
        ui.activity.setContent { CompositionLocalProvider(LocalSkyTime provides moment) { VoltTheme(night,content) } }
    }
    private val order = Phase.entries.drop(1)+Phase.NIGHT
    @Test fun everyHourDraws() {
        for (night in listOf(false,true)) for ((part,some) in order.chunked(4).withIndex()) {
            page(night,2f) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (p in some) Horizon(.7f,p.ordinal%2 == 0,Modifier.fillMaxWidth().height(200.dp),hour = Daylight.of(p)) }
            }
            shot("hours-${if (night) "dark" else "light"}-$part")
        }
        for ((part,codes) in listOf(listOf(0,2,3,45),listOf(63,75,95)).withIndex()) for (p in listOf(Phase.EVENING,Phase.NIGHT)) {
            page(false,7.1f) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (c in codes) Horizon(.7f,false,Modifier.fillMaxWidth().height(200.dp),Weather(c,3.0,0),hour = Daylight.of(p)) }
            }
            shot("hours-weather-$p-$part")
        }
    }
    @Test fun theHomePageShowsTheHour() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
        for ((name,h,m) in listOf(Triple("dawn",6,20),Triple("noon",12,0),Triple("evening",16,20),Triple("switch",16,48),Triple("dusk",17,12),Triple("night",23,0),Triple("weather-morning",8,30),Triple("weather-noon",12,0),Triple("weather-night",23,30),Triple("weather-midnight",1,30))) {
            val t = LocalDateTime.of(2026,12,21,h,m).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
            val raw = Raw(t,500000,0,62,BM.BATTERY_STATUS_DISCHARGING,4100,31.0,110,-378_000,2_000_000,null,null,emptyMap(),"")
            val s = Session(t-60_000,0,70,null,t,500000,62,null,null,true,31.0,span = 60_000)
            ui.runOnIdle {
                app.running.value = true
                app.live.value = Live(raw,s,-378.0,-1.55,Eta.LEFT,null,null,Calibration(Scale.MICRO,5,5,true),true,ChargePercent(62.0,LevelSource.WHOLE),110*60_000L)
                app.sky.state.value = app.sky.state.value.copy(asked = true,on = name.startsWith("weather"),weather = Weather(0,26.0,System.currentTimeMillis()).takeIf { name.startsWith("weather") })
                ui.activity.allowed = true; ui.activity.unrestricted = true
                ui.activity.setContent { CompositionLocalProvider(LocalSkyTime provides 2f) {
                    VoltTheme(false) { Box(Modifier.fillMaxSize().background(Base)) { Home(ui.activity) } } } }
            }
            ui.onNodeWithTag("levelPercent",useUnmergedTree = true).assertTextEquals("62%")
            shot("hour-home-$name")
        }
    }
}
