package dev.voltlog.s25

import android.Manifest
import android.content.Context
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
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37],qualifiers = "zh-rCN-w360dp-h740dp-xxhdpi")
class WeatherTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val urls = mutableListOf<String>()
    private val app get() = ui.activity.app
    private val rain = """{"current":{"time":"2026-12-20T14:30","interval":900,"weather_code":63,"temperature_2m":-0.6,"precipitation":0.9,"cloud_cover":100}}"""
    // Shape copied from a real answer of the service.
    private val cities = """{"results":[
        {"name":"北京","latitude":30.72608,"longitude":108.67483,"country":"中国","admin1":"重庆市","admin2":"重庆市"},
        {"name":"北京","latitude":39.9075,"longitude":116.39723,"population":18960744,"country":"中国","admin1":"北京市","admin2":"北京市"}]}"""

    @Before fun noNetwork() {
        app.prefs.edit().putBoolean("intro",true).remove("sky").remove("skyAsked").remove("skyPlace").remove("skySeen").remove("skyWidget").commit()
        app.loadSavedSettings()
        app.sky.http = { urls += it; if ("geocoding" in it) cities else rain }
        app.sky.position = { 12.3456 to 65.4321 }
    }

    @Test fun codesHaveNamesAndScenes() {
        fun w(code: Int) = Weather(code,3.4,0)
        assertEquals(listOf("晴","晴","多云","阴"),(0..3).map { w(it).label })
        assertEquals(listOf(Sky.CLEAR,Sky.CLEAR,Sky.PARTLY,Sky.CLOUDY),(0..3).map { w(it).sky })
        for (c in listOf(51,53,55,56,57,61,63,65,66,67,80,81,82)) assertEquals("$c",Sky.RAIN,w(c).sky)
        for (c in listOf(71,73,75,77,85,86)) { assertEquals("$c",Sky.SNOW,w(c).sky); assertTrue(w(c).label.endsWith("雪")) }
        for (c in listOf(95,96,99)) assertEquals("雷雨",w(c).label)
        assertEquals(listOf(0,1,2),listOf(61,63,65).map { w(it).strength })
        assertEquals("小雨 3 °C",w(61).text)
        assertEquals("雾",Weather(45,null,0).text)
        assertTrue(w(0).usable(Weather.KEEP_MS) && !w(0).usable(Weather.KEEP_MS+1))
    }
    @Test fun requestsCarryOnlyARoughPosition() {
        val url = OpenMeteo.forecast(12.3456,-65.4321)
        assertTrue(url,"latitude=12.3&longitude=-65.4&" in url && url.startsWith("https://"))
        assertTrue(OpenMeteo.search("北 京&x=1").endsWith("name=%E5%8C%97+%E4%BA%AC%26x%3D1"))
    }
    // Numbers as the service sent them for public cities on 2026-12-20.
    @Test fun rainTooLightToNoticeIsDrawnAsClouds() {
        fun label(code: Int, mm: Double, cloud: Int) = OpenMeteo.weather(
            """{"current":{"interval":900,"weather_code":$code,"temperature_2m":29.0,"precipitation":$mm,"cloud_cover":$cloud}}""",0).label
        assertEquals("阴",label(51,.03,100))
        assertEquals("多云",label(51,.03,43))
        assertEquals("阴",label(51,.1,100))
        assertEquals("阴",label(80,.0,100))
        assertEquals("晴",label(51,.03,10))
        assertEquals("小雨",label(53,.13,87))
        assertEquals("小雨",label(61,.4,100))
        assertEquals("阵雨",label(80,.38,97))
        // Light snow is easy to see, and thunder matters without rain.
        assertEquals("小雪",label(71,.03,100))
        assertEquals("雷雨",label(95,.0,100))
        assertEquals("小雨",OpenMeteo.weather("""{"current":{"weather_code":51}}""",0).label)
    }
    @Test fun largestCityComesFirst() {
        val v = OpenMeteo.places(cities)
        assertEquals(listOf("北京市","重庆市"),v.map { it.area })
        assertTrue(OpenMeteo.places("""{"generationtime_ms":0.1}""").isEmpty())
    }
    @Test fun offMeansNoRequests(): Unit = runBlocking {
        app.sky.refresh(true)
        assertTrue(urls.isEmpty())
        app.sky.choose(Place("北京","",39.9,116.4)); app.sky.turnOff(); app.sky.refresh(true)
        assertTrue(urls.isEmpty())
        assertNull(app.sky.state.value.weather)
    }
    @Test fun fallsBackAndRecovers(): Unit = runBlocking {
        val sky = app.sky
        val t = System.currentTimeMillis()
        sky.choose(null)
        sky.refresh(true,t)
        assertEquals(Trouble.PERMISSION,sky.state.value.trouble)
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        val here = sky.position
        sky.position = { null }
        sky.refresh(true,t)
        assertEquals(Trouble.LOCATION,sky.state.value.trouble)
        assertTrue(urls.isEmpty())
        sky.position = here
        sky.refresh(false,t+1000)
        assertTrue("no second try within a minute",urls.isEmpty())
        sky.refresh(false,t+61_000)
        assertEquals("中雨 -1 °C",sky.state.value.weather!!.text)
        assertNull(sky.state.value.trouble)
        sky.refresh(false,t+20*60_000)
        assertEquals(1,urls.size)
        // Offline keeps the last weather, and a restart does too.
        val answer = sky.http
        sky.http = { throw java.io.IOException("offline") }
        sky.refresh(false,t+40*60_000)
        assertEquals(Trouble.NETWORK,sky.state.value.trouble)
        assertEquals(63,sky.state.value.weather!!.code)
        sky.load()
        assertEquals(63,sky.state.value.weather!!.code)
        sky.http = { "<html>login page</html>" }
        sky.refresh(true,t+41*60_000)
        assertEquals(Trouble.NETWORK,sky.state.value.trouble)
        sky.http = answer
        // Another place never shows the old place's weather.
        sky.choose(Place("上海","",31.2,121.5))
        assertNull(sky.state.value.weather)
        sky.refresh()
        assertTrue(urls.last().contains("latitude=31.2&longitude=121.5"))
        sky.load()
        assertEquals("上海",sky.state.value.place!!.name)
    }
    // Made-up widgets: the real one is checked on the phone.
    @Test fun wordsOnTheWidgetBecomeWeather() {
        fun read(vararg p: Piece) = WidgetWords.parse(p.toList(),5)
        assertEquals("晴 30 °C",read(Piece("widget_current_city_name","某市",""),Piece("widget_current_temp","30°",""),
            Piece("widget_current_weather_icon","","晴"),Piece("hourly_weather_0","","阵雨"),Piece("hourly_temp_0","28°",""))!!.text)
        assertEquals("阵雨 29 °C",read(Piece("","今晚可能有雷雨，请带伞",""),Piece("","","29°，阵雨"))!!.text)
        assertEquals("小雪 -3 °C",read(Piece("","-3°",""),Piece("","小雪",""))!!.text)
        assertNull(read(Piece("","选择位置","")))
        assertNull(read(Piece("","30°","")))
        assertNull(read(Piece("","晴","")))
        val scenes = mapOf("晴" to Sky.CLEAR,"大部晴朗" to Sky.CLEAR,"局部多云" to Sky.PARTLY,"大部多云" to Sky.CLOUDY,"阴" to Sky.CLOUDY,
            "阵雨" to Sky.RAIN,"暴雨" to Sky.RAIN,"雷阵雨" to Sky.THUNDER,"雨夹雪" to Sky.SNOW,"大雪" to Sky.SNOW,"霾" to Sky.FOG)
        for ((name,sky) in scenes) assertEquals(name,sky,Weather(WidgetWords.code(name),1.0,0,name).sky)
        assertFalse("某某市" in WidgetWords.masked(Piece("widget_current_city_name","某某市","")))
    }
    @Test fun viewsAreReadInOrderAndHiddenOnesSkipped() {
        val c = ui.activity
        val root = android.widget.LinearLayout(c).apply {
            addView(android.widget.TextView(c).apply { text = "18°"; visibility = android.view.View.GONE })
            addView(android.widget.TextView(c).apply { text = "30°" })
            addView(android.widget.ImageView(c).apply { contentDescription = "晴" })
        }
        assertEquals(listOf(Piece("","30°",""),Piece("","","晴")),WidgetWords.collect(root))
    }
    @Test fun phoneWeatherWinsAndFallsBack(): Unit = runBlocking {
        val sky = app.sky
        val t = System.currentTimeMillis()
        var answer: Weather? = Weather(0,30.0,t,"晴")
        sky.readPhone = { _,_ -> answer }
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        sky.link(7)
        sky.refresh(true,t)
        assertEquals("晴 30 °C",sky.state.value.weather!!.text)
        assertTrue("no network while following the phone",urls.isEmpty())
        sky.load()
        assertEquals(7,sky.state.value.widget)
        assertEquals("晴 30 °C",sky.state.value.weather!!.text)
        answer = null
        sky.refresh(false,t+61_000)
        assertEquals("中雨 -1 °C",sky.state.value.weather!!.text)
        assertEquals(Trouble.PHONE,sky.state.value.trouble)
        sky.choose(null)
        assertNull(sky.state.value.widget)
        assertNull(sky.state.value.weather)
    }
    @Test fun fullBatteryOnTheCableSaysFull() {
        val raw = Raw(0,-20,2,100,BM.BATTERY_STATUS_FULL,4400,31.0,0,null,null,null,null,emptyMap(),"")
        val s = Session(0,1,90,null,0,0,100,null,null,true,31.0)
        fun live(status: Power) = Live(raw,s,-20.0,-.1,Eta.FULL,null,null,Calibration(),true,
            ChargePercent(100.0,LevelSource.WHOLE),draining=true,status=status)
        assertEquals("已充满",live(Power.FULL).statusText)
        assertEquals("已连接电源",live(Power.CHARGING).statusText)
        // Seen on the phone: full on a PC's USB port, and the notification said "充电太慢".
        assertEquals("已充满",live(Power.FULL).copy(slow=true).noticeText)
        assertEquals("充电太慢",live(Power.CHARGING).copy(slow=true).noticeText)
        assertEquals("正在耗电",live(Power.CHARGING).noticeText)
        assertEquals("未充电",live(Power.FULL).let { it.copy(raw=it.raw.copy(plugged=0)) }.noticeText)
    }

    private fun shot(name: String) {
        val dir = System.getenv("VOLTLOG_TEST_SHOTS") ?: return
        val bmp = ui.runOnIdle {
            val v = ui.activity.window.decorView
            Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        }
        File(dir,"$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    private fun page(night: Boolean, scale: Float, still: Float? = 2f, content: @Composable () -> Unit) = ui.runOnIdle {
        ui.activity.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,scale),LocalSkyTime provides still) {
                VoltTheme(night) { content() }
            }
        }
    }
    @Test fun everySkyDraws() {
        for (night in listOf(false,true)) for ((part,codes) in listOf(listOf(null,0,2,3),listOf(45,61,65),listOf(71,75,95)).withIndex()) {
            page(night,1f,if (part == 2) 7.1f else 2f) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (c in codes) Horizon(.7f,c != 2,Modifier.fillMaxWidth().height(165.dp),c?.let { Weather(it,3.0,0) })
                }
            }
            shot("sky-${if (night) "dark" else "light"}-$part")
        }
    }
    // The animation must move while the page is in front, and stop when it is not.
    @Test fun movesOnlyInFront() {
        ui.mainClock.autoAdvance = false
        fun frame() = ui.runOnUiThread {
            val v = ui.activity.window.decorView
            Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        }
        fun step() { repeat(10) { org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(40)); ui.mainClock.advanceTimeBy(40) } }
        ui.runOnUiThread {
            ui.activity.setContent { VoltTheme(false) { Horizon(.7f,true,Modifier.fillMaxWidth().height(180.dp),Weather(63,3.0,0)) } }
        }
        step()
        val a = frame(); step(); val b = frame()
        assertFalse("rain should move",a.sameAs(b))
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.STARTED)
        step()
        val c = frame(); step(); val d = frame()
        assertTrue("rain should stop in the background",c.sameAs(d))
    }
    @Test fun askChooseCityAndTurnOffLight() = flow(false)
    @Test @Config(qualifiers = "zh-rCN-w360dp-h740dp-night-xxhdpi") fun askChooseCityAndTurnOffNight() = flow(true)

    private fun flow(night: Boolean) {
        val name = if (night) "skyflow-dark" else "skyflow-light"
        val now = System.currentTimeMillis()
        val raw = Raw(now,500,1,100,BM.BATTERY_STATUS_CHARGING,4100,31.0,0,null,null,null,null,emptyMap(),"")
        val signal = ChargerSignal(1,null,null,null,null) // nothing to ask about
        app.running.value = true
        app.live.value = Live(raw,Session(now-60000,1,69,null,now,500,70,null,null,true,31.0,span=60000,
            signals=SignalSpans.encode(listOf(SignalSpan(signal,60000)))),4000.0,16.4,Eta.LEFT,null,null,
            Calibration(),true,ChargePercent(70.0,LevelSource.WHOLE),2313000L)
        val screen = mutableStateOf(Screen.BATTERY)
        ui.runOnIdle { ui.activity.allowed = true; ui.activity.unrestricted = true }
        page(night,1.3f) { key(screen.value) { BatteryRoot(ui.activity,screen.value) } }
        ui.onNodeWithText("让风景跟着天气变").performScrollTo()
        shot("$name-1-card")
        assertTrue("nothing is sent before the user agrees",urls.isEmpty())
        ui.runOnIdle { app.sky.choose(null); screen.value = Screen.SKY }
        ui.onNodeWithText(Trouble.PERMISSION.text).assertExists()
        ui.onNode(hasSetTextAction()).performScrollTo().performTextInput("北京")
        ui.onNodeWithText("查找").performScrollTo().performClick()
        ui.onNodeWithText("重庆市").performScrollTo()
        shot("$name-2-search")
        ui.onNodeWithText("北京市").performScrollTo().performClick()
        ui.onNodeWithText("北京 · 中雨 -1 °C").assertExists()
        shot("$name-3-city")
        ui.runOnIdle { screen.value = Screen.BATTERY }
        ui.onNodeWithText("让风景跟着天气变").assertDoesNotExist()
        ui.onNodeWithTag("weather",useUnmergedTree = true).assertTextEquals("中雨 -1 °C")
        shot("$name-4-home")
        ui.runOnIdle { screen.value = Screen.SETTINGS }
        ui.onNodeWithText("天气风景").performScrollTo()
        ui.onNodeWithText("北京").assertExists()
        shot("$name-5-settings")
        ui.runOnIdle { app.sky.turnOff(); screen.value = Screen.BATTERY }
        ui.onNodeWithTag("weather",useUnmergedTree = true).assertDoesNotExist()
        ui.onNodeWithText("让风景跟着天气变").assertDoesNotExist()
    }
}
