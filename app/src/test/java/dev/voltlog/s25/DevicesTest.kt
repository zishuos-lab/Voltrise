package dev.voltlog.s25

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.BatteryManager as BM
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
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

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37],qualifiers = "zh-rCN-w384dp-h832dp-xxhdpi")
class DevicesTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.app
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    // As read from a real pair of earbuds: each side is its own entry, and only one of them has heard from the case.
    private val left = Found("Galaxy Buds4 Pro",Shape.HEADPHONES,null,mapOf(Part.LEFT to 82,Part.CASE to 64),true,"R640")
    private val right = Found("小明的 Buds4 Pro",Shape.HEADPHONES,null,mapOf(Part.RIGHT to 79,Part.CASE to 0),false,"R640")
    private val watch = Found("Galaxy Watch7",Shape.WATCH,null)

    @Test fun theStandardNamesTheSides() {
        assertEquals(Part.LEFT,partOf(bytes(4,0,0xAD,0x27,1,0x0D,1)))
        assertEquals(Part.LEFT,partOf(bytes(0,0,0,0,1,0x0D,1)))
        assertEquals(Part.RIGHT,partOf(bytes(0,0,0,0,1,0x0E,1)))
        assertEquals(Part.CASE,partOf(bytes(0,0,0,0,1,0x10,1)))
        assertNull("another name space",partOf(bytes(0,0,0,0,2,0x0D,1)))
        assertNull(partOf(bytes(0,0,0,0,1,0,0))); assertNull(partOf(bytes(1,2))); assertNull(partOf(null))
    }
    @Test fun twoEarbudsAreOneDevice() {
        for (order in listOf(listOf(left,right,watch),listOf(watch,right,left))) {
            val all = gather(order)
            assertEquals(2,all.size)
            assertEquals(Gadget("小明的 Buds4 Pro",Shape.EARBUDS,null,mapOf(Part.LEFT to 82,Part.RIGHT to 79,Part.CASE to 64)),all[0])
            assertEquals(Gadget("Galaxy Watch7",Shape.WATCH,null),all[1])
        }
        // A case nobody has heard from is not an empty case. One earbud alone still counts, also an empty one.
        assertEquals(mapOf(Part.RIGHT to 79),gather(listOf(right)).single().parts)
        assertEquals(mapOf(Part.LEFT to 0),gather(listOf(left.copy(parts = mapOf(Part.LEFT to 0)))).single().parts)
    }
    @Test fun twoPairsAreNeverMixed() {
        val l2 = left.copy(name = "B",parts = mapOf(Part.LEFT to 10),model = "X"); val r2 = right.copy(name = "B",parts = mapOf(Part.RIGHT to 12),model = "X")
        val all = gather(listOf(left,l2,right,r2))
        assertEquals(2,all.size)
        assertEquals(mapOf(Part.LEFT to 10,Part.RIGHT to 12),all.first { it.name == "B" }.parts)
        assertEquals("different models stay apart",2,gather(listOf(left,r2)).size)
        // Without a model it is only clear while there is one pair.
        assertEquals(1,gather(listOf(left.copy(model = null),right.copy(model = null))).size)
    }
    @Test fun otherDevices() {
        val a = Found("WH-1000XM5",Shape.HEADPHONES,70); val b = Found("LE_WH-1000XM5",Shape.HEADPHONES,null,lowEnergy = true)
        assertEquals(listOf(Gadget("WH-1000XM5",Shape.HEADPHONES,70)),gather(listOf(a,b)))
        assertEquals(listOf(Gadget("WH-1000XM5",Shape.HEADPHONES,70)),gather(listOf(b,a)))
        assertEquals("a computer without a level is not worth a line",emptyList<Gadget>(),gather(listOf(Found("PC",Shape.OTHER,null))))
        assertEquals(1,gather(listOf(Found("Mouse",Shape.OTHER,55))).size)
        assertEquals(Shape.WATCH,shapeOf(0x704)); assertEquals(Shape.HEADPHONES,shapeOf(0x404)); assertEquals(Shape.HEADPHONES,shapeOf(0x418))
        assertEquals(Shape.OTHER,shapeOf(0x10C)); assertEquals(Shape.OTHER,shapeOf(null))
    }
    @Test fun theWatchAnswersForItself() {
        assertEquals(24,watchLevel(bytes(24))); assertEquals(0,watchLevel(bytes(0))); assertEquals(100,watchLevel(bytes(100)))
        for (bad in listOf(null,bytes(),bytes(101),bytes(200),bytes(1,2))) assertNull(watchLevel(bad))
        val a = WatchAnswer("Galaxy Watch7 (M1NZ)",24)
        assertEquals("the name stays the one the phone shows",listOf(left,right,watch.copy(level = 24)),withWatches(listOf(left,right,watch),listOf(a)))
        assertEquals(listOf(watch),withWatches(listOf(watch),emptyList()))
        assertEquals("linked in another way",listOf(Found(a.name,Shape.WATCH,24)),withWatches(emptyList(),listOf(a)))
        val two = listOf(watch,watch.copy(name = "Other"))
        assertEquals("never a guess between two",listOf(null,null,24),withWatches(two,listOf(a)).map { it.level })
        assertEquals(listOf(null,24),withWatches(two,listOf(a.copy(name = "Other"))).map { it.level })
    }
    @Test fun nothingIsReadWithoutTheSwitchAndThePermission() {
        val desk = app.devices; var reads = 0
        desk.reader = { reads++; listOf(left,right) }
        runBlocking { desk.refresh() }
        assertEquals(emptyList<Gadget>(),desk.state.value.list)
        ui.runOnIdle { desk.turn(true) }
        assertFalse("no permission",desk.state.value.on)
        grant()
        ui.runOnIdle { desk.turn(true) }
        assertTrue(desk.state.value.on)
        runBlocking { desk.refresh() }
        assertEquals(1,desk.state.value.list.size)
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        ui.runOnIdle { desk.load() }
        assertFalse(desk.state.value.on); assertTrue(desk.state.value.list.isEmpty())
        desk.reader = { throw SecurityException("gone") }
        runBlocking { desk.refresh() }
    }
    private fun grant() = shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)

    private fun picture() = ui.runOnIdle { ui.activity.window.decorView.let { v -> Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) } } }
    private fun shot(name: String) {
        ui.waitForIdle()
        val dir = System.getenv("VOLTLOG_TEST_SHOTS") ?: return
        File(dir,"$name.png").outputStream().use { picture().compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    private fun page(night: Boolean = false,font: Float = 1f,content: @Composable () -> Unit) = ui.runOnIdle {
        ui.activity.setContent { CompositionLocalProvider(LocalSkyTime provides 2f,LocalDensity provides Density(LocalDensity.current.density,font)) { VoltTheme(night,content) } }
    }
    private fun battery() = ui.runOnIdle {
        val now = System.currentTimeMillis()
        val raw = Raw(now,500000,0,62,BM.BATTERY_STATUS_DISCHARGING,4100,31.0,110,-378_000,2_000_000,null,null,emptyMap(),"")
        val s = Session(now-60_000,0,62,null,now,500000,62,null,null,true,31.0,span = 60_000)
        app.running.value = true
        app.live.value = Live(raw,s,-378.0,-1.55,Eta.LEFT,null,null,Calibration(Scale.MICRO,5,5,true),true,ChargePercent(62.0,LevelSource.WHOLE),110*60_000L)
        app.prefs.edit().putBoolean("intro",true).putBoolean("skyAsked",true).commit()
        app.sky.turnOff()
        ui.activity.allowed = true; ui.activity.unrestricted = true
    }
    @Test fun theCardOnTheHomePage() = cards("zh")
    @Test @Config(sdk = [37],qualifiers = "ru-rRU-w384dp-h832dp-xxhdpi") fun russian() = cards("ru")
    @Test @Config(sdk = [37],qualifiers = "es-rES-w384dp-h832dp-xxhdpi") fun spanish() = cards("es")
    @Test @Config(sdk = [37],qualifiers = "en-rUS-w384dp-h832dp-xxhdpi") fun english() = cards("en")
    @Test @Config(sdk = [37],qualifiers = "ar-rEG-ldrtl-w384dp-h832dp-xxhdpi") fun arabic() = cards("ar")
    private fun cards(l: String) {
        battery(); grant()
        app.devices.reader = { listOf(left,right.copy(parts = mapOf(Part.RIGHT to 18,Part.CASE to 0)),watch,Found("WH-1000XM5",Shape.HEADPHONES,70)) }
        page { BatteryRoot(ui.activity,Screen.BATTERY) }
        ui.onNodeWithTag("devices").assertDoesNotExist()
        ui.runOnIdle { app.devices.turn(true) }
        ui.waitUntil(5000) { app.devices.state.value.list.size == 3 }
        ui.onNodeWithTag("devices").performScrollTo().assertIsDisplayed()
        for (w in listOf(R.string.devices_title,R.string.device_no_level)) ui.onNodeWithText(tr(w),substring = true).assertExists()
        shot("near-$l")
        page(font = 1.6f) { BatteryRoot(ui.activity,Screen.BATTERY) }; ui.onNodeWithTag("devices").performScrollTo(); shot("near-$l-big")
        page { Page { DevicesQuestion(ui.activity) } }; shot("near-$l-ask")
        app.devices.reader = { listOf(left.copy(parts = mapOf(Part.LEFT to 100,Part.CASE to 100)),right.copy(parts = mapOf(Part.RIGHT to 100))) }
        runBlocking { app.devices.refresh() }
        page { BatteryRoot(ui.activity,Screen.BATTERY) }; ui.onNodeWithTag("devices").performScrollTo(); shot("near-$l-full")
        page { BatteryRoot(ui.activity,Screen.SETTINGS) }; ui.onNodeWithText(tr(R.string.devices_switch)).performScrollTo().assertIsDisplayed(); shot("near-$l-settings")
        if (l == "zh") { page(true) { BatteryRoot(ui.activity,Screen.BATTERY) }; ui.onNodeWithTag("devices").performScrollTo(); shot("near-$l-dark") }
        ui.runOnIdle { app.devices.turn(false) }
        page { BatteryRoot(ui.activity,Screen.BATTERY) }
        ui.onNodeWithTag("devices").assertDoesNotExist()
    }
}
