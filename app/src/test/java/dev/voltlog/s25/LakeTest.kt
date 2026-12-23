package dev.voltlog.s25

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.BatteryManager as BM
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37],qualifiers = "zh-rCN-w384dp-h832dp-xxhdpi")
class LakeTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.app
    private val zone = ZoneId.of("Asia/Shanghai")
    private val minute = 60_000L
    private val today = LocalDate.of(2026,12,23)
    private fun at(d: Long, h: Int, m: Int = 0) = LocalDateTime.of(today.minusDays(d),LocalTime.of(h,m)).atZone(zone).toInstant().toEpochMilli()
    private fun p(time: Long, level: Int, plug: Int = 0, temp: Double? = 31.0) = Point(time,level,null,temp,4000,plug,null,null)

    @Test fun lakeFollowsTheLevel() {
        val sizes = (0..100).map { lakeSize(it/100f) }
        assertTrue(sizes.zipWithNext().all { (a,b) -> b >= a })
        val widths = listOf(.15f,.4f,.7f).map { shoreline(lakeSize(it)).getBounds().width }
        assertTrue(widths[0]*1.4f < widths[1] && widths[1]*1.2f < widths[2])
        val full = shoreline(lakeSize(1f)).getBounds()
        assertTrue(full.left < 0 && full.right > LAKE_W && full.bottom > LAKE_H)
        val low = shoreline(lakeSize(0f)).getBounds()
        assertTrue(low.width > 20 && low.top > 176 && low.bottom < LAKE_H)
    }

    @Test fun lookingBackNeverInventsAReading() {
        val rows = listOf(p(0,80),p(20*minute,70),p(100*minute,40,1),p(101*minute,41,1))
        assertEquals(80,readingAt(rows,0)!!.level)
        assertEquals(80,readingAt(rows,9*minute)!!.level)
        assertEquals(70,readingAt(rows,11*minute)!!.level)
        assertEquals(70,readingAt(rows,21*minute)!!.level)
        assertNull(readingAt(rows,60*minute)) // eighty minutes without records
        assertEquals(40,readingAt(rows,99*minute)!!.level)
        assertNull(readingAt(rows,110*minute))
        assertNull(readingAt(emptyList(),5))
        assertNull(Review.of(rows,10*minute)); assertNull(Review.of(emptyList(),0))
        val r = Review.of(rows,120*minute)!!
        r.share = 5f; assertEquals(120*minute,r.at)
        r.share = .5f; assertNull(r.point); assertEquals(70,r.level); assertEquals("这段时间没有记录",r.state)
        r.share = -1f; assertEquals(80,r.level)
        assertEquals("昨天 23:59",momentLabel(at(1,23,59),at(0,1),zone))
        assertEquals("今天 00:00",momentLabel(at(0,0),at(0,1),zone))
    }

    // One day of readings every five minutes, from midnight. drop: percent per hour.
    private fun day(ago: Long, drop: Double, until: Int = 24, from: Int = 0, chargeAt: Int? = null): List<LevelPoint> {
        var level = 100.0
        return (from*12 until until*12).map { i ->
            val plugged = chargeAt != null && i/12 == chargeAt
            level = if (plugged) minOf(100.0,level+5) else maxOf(0.0,level-drop/12)
            LevelPoint(at(ago,0)+i*5*minute,level.toInt(),if (plugged) 1 else 0)
        }
    }
    private fun say(vararg d: List<LevelPoint>, h: Int = 14) = usageSaying(d.toList().flatten().sortedBy { it.time },at(0,h),zone)

    @Test fun todayIsComparedWithThisPhoneOnly() {
        assertNull(say())
        assertNull("two days are not enough",say(day(2,3.0),day(1,3.0),day(0,3.0,14)))
        val usual = arrayOf(day(4,3.0),day(3,3.2),day(2,2.8),day(1,3.0))
        assertEquals("今天用得和平时差不多",say(*usual,day(0,3.1,14))!!.text)
        val fast = say(*usual,day(0,5.0,14))!!
        assertEquals("今天用得比平时快",fast.text); assertTrue(fast.warn)
        assertTrue(fast.detail!!.contains("之前 4 天"))
        val slow = say(*usual,day(0,1.5,14))!!
        assertEquals("今天比平时省电",slow.text); assertFalse(slow.warn)
        // Charging in between does not hide what was used.
        assertEquals("今天用得比平时快",say(*usual,day(0,5.5,14,chargeAt = 9))!!.text)
        // Days with holes do not count, neither as history nor as today.
        assertNull(say(day(4,3.0,from = 9),day(3,3.0,from = 8),day(2,3.0),day(1,3.0),day(0,3.0,14)))
        assertNull(say(*usual,day(0,3.0,14,from = 9)))
        assertNull("too early in the day",say(*usual,day(0,3.0,2),h = 2))
    }
    @Test fun aBadNightIsMentionedInTheMorning() {
        val usual = arrayOf(day(4,.5),day(3,.5),day(2,.6),day(1,.5))
        val bad = say(*usual,day(0,2.0,8),h = 8)!!
        assertTrue(bad.text,bad.text.startsWith("昨晚掉了 1") && bad.warn)
        assertFalse(say(*usual,day(0,.6,8),h = 8)!!.text.contains("昨晚"))
        assertFalse("not at noon",say(*usual,day(0,2.0,13),h = 13)!!.text.contains("昨晚"))
        assertFalse("a night on the charger is no comparison",say(*usual,day(0,2.0,8,chargeAt = 2),h = 8)?.text.orEmpty().contains("昨晚"))
    }

    private fun live(level: Int, plugged: Boolean, status: Int = if (plugged) BM.BATTERY_STATUS_CHARGING else BM.BATTERY_STATUS_DISCHARGING,
                     watts: Double? = if (plugged) 23.9 else -1.55, eta: String = if (plugged) "充满还需 34 分" else "预计可用 1 小时 50 分",
                     left: Long? = 34*minute, goal: Long? = null, slow: Boolean = false, temp: Double = 31.0, start: Long? = null): Live {
        val t = System.currentTimeMillis()
        val plug = if (plugged) 1 else 0
        val raw = Raw(t,500000,plug,level,status,4100,temp,110,if (plugged) 5_800_000 else -378_000,2_000_000,null,null,emptyMap(),"")
        val s = Session(start ?: t,plug,21,1_000_000,t,500000,level,2_000_000,300.0,true,temp,span=t-(start ?: t),
            signals = if (plugged) "1/4/true/1/38=600000" else null)
        return Live(raw,s,watts?.times(240),watts,eta,null,null,Calibration(Scale.MICRO,5,5,true),true,
            ChargePercent(level.toDouble(),LevelSource.WHOLE),left,goal,slow)
    }
    @Test fun theMostImportantThingIsSaidFirst() {
        val c = Config(limit = 85,heat = 42)
        assertNull(liveSaying(live(50,false),c,null))
        assertTrue(liveSaying(live(50,false,temp = 42.0),c,null)!!.text.contains("歇"))
        assertTrue(liveSaying(live(50,true,temp = 43.0,slow = true),c,null)!!.text.contains("拔线"))
        assertTrue(liveSaying(live(50,true,slow = true),c,null)!!.warn)
        assertTrue(liveSaying(live(50,true),c,null)!!.text.matches(Regex("大约 \\d\\d:\\d\\d 充满")))
        assertTrue(liveSaying(live(50,true,goal = 20*minute),c,null)!!.text.matches(Regex("大约 \\d\\d:\\d\\d 到 85%，\\d\\d:\\d\\d 充满")))
        assertNull(liveSaying(live(50,true,left = null),c,null))
        assertNull(liveSaying(live(100,true),c,null))
        assertEquals("从 21% 充满，用了 1 小时 12 分",liveSaying(live(100,true),c,FullCharge(21,72*minute))!!.text)
        // Time on the charger after 100% is not charging time.
        val rows = listOf(p(0,21,1),p(60*minute,99,1),p(72*minute,100,1),p(300*minute,100,1))
        assertEquals(FullCharge(21,72*minute),fullCharge(rows,0,21))
        assertNull(fullCharge(rows.take(2),0,21)); assertNull(fullCharge(rows,0,95))
    }
    @Test fun waterOnlyFallsWhenTheBatteryGains() {
        assertEquals(0f,live(50,false).flow,0f)
        assertEquals(0f,live(100,true).flow,0f)
        assertEquals(0f,live(50,true,watts = -2.0).flow,0f)
        assertEquals(0f,live(50,true,status = BM.BATTERY_STATUS_NOT_CHARGING).flow,0f)
        assertTrue(live(50,true,watts = null).flow > 0)
        assertTrue(live(50,true,watts = 25.0).flow > live(50,true,watts = 5.0).flow)
        org.robolectric.shadows.ShadowBuild.setManufacturer("samsung")
        assertEquals("未充电",live(50,false).heading)
        assertEquals("已连接电源",live(50,true,watts = -2.0).heading)
    }

    @Test fun chargePartsUseRealTimes() {
        // 15 to 100: one percent every 30 s up to 80, then every 60 s, the last ten every 150 s.
        var t = 0L
        val rows = (15..100).map { l -> p(t,l,1).also { t += if (l < 80) 30_000 else if (l < 90) 60_000 else 150_000 } } + p(t+90*minute,100,1)
        assertEquals(listOf(Band(15,20,150_000),Band(20,50,15*minute),Band(50,80,15*minute),Band(80,90,10*minute),Band(90,100,25*minute)),chargeBands(rows))
        assertEquals(listOf(18 to 50,50 to 79),chargeBands(rows.filter { it.level in 18..79 }).map { it.from to it.to })
        assertTrue(chargeBands(rows.take(8)).isEmpty())
        assertTrue(chargeBands(emptyList()).isEmpty())
        assertTrue(chargeBands(rows.map { it.copy(plugged = 0) }).isEmpty())
        // A hole in the records removes only the part it falls into.
        assertEquals(listOf(15,20,80,90),chargeBands(rows.map { if (it.level >= 60) it.copy(time = it.time+GAP_LIMIT+1) else it }).map { it.from })
    }

    private fun shot(name: String) {
        ui.waitForIdle()
        val dir = System.getenv("VOLTLOG_TEST_SHOTS") ?: return
        val bmp = ui.runOnIdle {
            val v = ui.activity.window.decorView
            Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        }
        File(dir,"$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    private fun home(l: Live, night: Boolean = false, scale: Float = 1f, w: Weather? = null) {
        ui.runOnIdle {
            app.live.value = l
            app.running.value = true
            app.sky.state.value = app.sky.state.value.copy(asked = true,on = w != null,weather = w)
            ui.activity.allowed = true; ui.activity.unrestricted = true
            ui.activity.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,scale),LocalSkyTime provides 2f) {
                    VoltTheme(night) { androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Base)) { Home(ui.activity) } }
                }
            }
        }
        ui.waitForIdle()
    }
    private fun seed() = runBlocking {
        val now = System.currentTimeMillis()
        // Eleven hours: used from 90 to 34, charged to 82, a hole, used again.
        for (i in 0..660 step 2) {
            if (i in 500..570) continue
            val level = when { i < 300 -> 90-i*56/300; i < 380 -> 34+(i-300)*48/80; else -> 82-(i-380)*20/280 }
            app.dao.sample(Point(now-(660-i)*minute,level,null,30.0+(i%60)/10.0,4000,if (i in 300..379) 1 else 0,null,null))
        }
        now
    }

    @Test fun lookBackAndReturn() {
        seed()
        home(live(62,false))
        ui.onNodeWithTag("levelPercent",useUnmergedTree = true).assertTextEquals("62%")
        shot("home-now")
        ui.onNodeWithTag("review").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("reviewSlider").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("电池健康").assertDoesNotExist()
        fun slide(f: Float) { ui.onNodeWithTag("reviewSlider").performSemanticsAction(SemanticsActions.SetProgress) { it(f) }; ui.waitForIdle() }
        slide(300/660f)
        ui.onNodeWithTag("levelPercent",useUnmergedTree = true).assertTextEquals("34%")
        shot("review-low")
        slide(340/660f)
        ui.onNodeWithText("已接电源",substring = true).assertExists()
        shot("review-charge")
        slide(535/660f)
        ui.onNodeWithTag("levelPercent",useUnmergedTree = true).assertTextEquals("—")
        ui.onNodeWithText("这段时间没有记录").assertExists()
        shot("review-gap")
        // A finger on the picture moves the time too.
        ui.onNodeWithTag("reading").performTouchInput { swipeLeft(startX = width*.9f,endX = width*.1f) }
        ui.waitForIdle()
        val earlier = ui.onNodeWithTag("levelPercent",useUnmergedTree = true).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Text].single().text
        assertTrue(earlier,earlier != "—" && earlier.removeSuffix("%").toInt() > 80)
        // New readings do not pull the picture back to now.
        ui.runOnIdle { app.live.value = live(61,false) }
        ui.onNodeWithTag("levelPercent",useUnmergedTree = true).assertTextEquals(earlier)
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithTag("levelPercent",useUnmergedTree = true).assertTextEquals("61%")
        assertFalse(ui.activity.isFinishing)
        ui.onNodeWithTag("review").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithText("回到现在").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("review").performClick()
        ui.onNodeWithText("电池健康").assertExists()
    }
    @Test fun nothingToLookBackAt() {
        home(live(62,false))
        ui.onNodeWithTag("review").performClick()
        ui.waitUntil(10_000) { ui.waitForIdle(); org.robolectric.shadows.ShadowToast.getTextOfLatestToast() != null }
        assertTrue(org.robolectric.shadows.ShadowToast.getTextOfLatestToast().contains("记录还太少"))
        ui.onNodeWithTag("reviewSlider").assertDoesNotExist()
        ui.onNodeWithTag("saying").assertDoesNotExist()
    }
    @Test fun homeInEveryLook() {
        org.robolectric.shadows.ShadowBuild.setManufacturer("samsung")
        home(live(100,true,BM.BATTERY_STATUS_FULL,.0,"电池已满",null)); ui.onNodeWithText("可以拔线了").assertExists(); shot("full")
        home(live(15,false,temp = 43.0),w = Weather(0,29.0,System.currentTimeMillis())); ui.onNodeWithTag("saying").assertExists()
        ui.onNodeWithText("大约还能用 1 小时 50 分钟").assertExists(); shot("low")
        home(live(58,true,goal = 20*minute),w = Weather(0,29.0,System.currentTimeMillis())); shot("charge")
        ui.onNodeWithTag("heading",useUnmergedTree = true).assertTextContains("2.0",substring = true)
        home(live(15,true)); shot("charge-low")
        for ((n,l) in listOf("full" to live(100,true,BM.BATTERY_STATUS_FULL,.0,"电池已满",null),"low" to live(15,false),"charge" to live(58,true))) {
            home(l,true,w = Weather(0,22.0,System.currentTimeMillis())); shot("dark-$n")
        }
        for ((n,code) in listOf("rain" to 63,"snow" to 73,"cloudy" to 3,"fog" to 45,"thunder" to 95)) {
            home(live(if (n == "cloudy") 34 else 72,n == "snow"),w = Weather(code,4.0,System.currentTimeMillis())); shot("sky-$n")
        }
        home(live(58,true,goal = 20*minute),scale = 1.3f); shot("large")
        home(live(15,false),scale = 2f,w = Weather(0,29.0,System.currentTimeMillis())); shot("huge")
    }
    @Test @Config(qualifiers = "zh-rCN-w1100dp-h800dp-xhdpi") fun tabletKeepsShapes() { home(live(58,true)); shot("tablet") }

    @Test fun partsAppearInTheRecord() {
        val now = System.currentTimeMillis()
        val start = now-120*minute
        val s = Session(start,1,15,null,start+75*minute,1000,100,null,-20.0,false,37.0,span = 75*minute,closed = true,counterOk = false)
        runBlocking {
            var t = start
            for (l in 15..100) { app.dao.sample(p(t,l,1)); t += if (l < 80) 30_000 else if (l < 90) 60_000 else 150_000 }
            app.dao.store(s)
        }
        ui.runOnIdle { ui.activity.setContent { VoltTheme(false) { androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Base).padding(11.dp)) { ChargeRow(s,app) } } } }
        ui.onNodeWithText("详情  ›").performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithTag("bands",useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("90% → 100%",useUnmergedTree = true).assertExists()
        ui.onNodeWithText("25 分",useUnmergedTree = true).assertExists()
        ui.onNodeWithText("为什么最后一段最慢？",useUnmergedTree = true).assertExists()
        shot("bands")
    }
}
