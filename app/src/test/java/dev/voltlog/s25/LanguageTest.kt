package dev.voltlog.s25

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.BatteryManager as BM
import android.os.LocaleList
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.runBlocking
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
@Config(sdk = [37],qualifiers = "zh-rCN-w384dp-h832dp-xhdpi")
class LanguageTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.app
    private val han = Regex("[\\u3000-\\u303f\\u4e00-\\u9fff\\uff00-\\uffef]")

    private fun ids() = R.string::class.java.fields.filter { f ->
        runCatching { app.resources.getResourceEntryName(f.getInt(null)) }.isSuccess && File("src/main/res/values").listFiles()!!
            .any { "name=\"${f.name}\"" in it.readText() }
    }.associate { it.name to it.getInt(null) }
    private fun words(tag: String) = app.createConfigurationContext(
        Configuration(app.resources.configuration).apply { setLocales(LocaleList.forLanguageTags(tag)) }).resources

    @Test fun everyLanguageSaysTheSameThings() {
        val ids = ids()
        assertTrue("${ids.size}",ids.size > 500)
        val mark = Regex("%\\d\\\$s")
        val english = words("en")
        for (l in Language.entries.map { it.tag } + "es-MX" + "fr") {
            val r = words(l)
            for ((name,id) in ids) {
                val s = r.getString(id)
                assertTrue("$l $name",s.isNotBlank())
                assertEquals("$l $name",mark.findAll(english.getString(id)).map { it.value }.sorted().toList(),mark.findAll(s).map { it.value }.sorted().toList())
                if (l != "zh-CN" && name != "language_title") assertNull("$l $name $s",han.find(s))
                if (mark.containsMatchIn(s)) String.format(s,1,2,3,4,5,6)
            }
        }
        assertEquals("a language nobody translated shows English",english.getString(R.string.battery_full),words("fr").getString(R.string.battery_full))
    }

    @Test fun chargerNamesFollowTheLanguage() {
        for (p in Preset.entries) for (w in Words.everywhere(p.words)) assertNotNull(w,Preset.of(w))
        for (l in Language.entries) {
            val names = Preset.entries.map { words(l.tag).getString(it.words) }
            for (n in names) assertTrue("${l.tag} $n",n.length <= MAX_NAME)
        }
        // A name saved in Chinese is shown in the language that is used now.
        org.robolectric.RuntimeEnvironment.setQualifiers("+en-rUS")
        assertEquals(tr(Preset.SUPER2.words),Preset.shown("\u8d85\u7ea7\u5feb\u901f\u5145\u7535\u5668 2.0"))
        assertNull(han.find(Preset.shown("\u8d85\u7ea7\u5feb\u901f\u5145\u7535\u5668 2.0")))
        assertEquals("Turbo 9000",Preset.shown("Turbo 9000"))
        assertEquals("SUPERVOOC",Preset.shown("\u8d85\u7ea7\u95ea\u5145"))
        org.robolectric.RuntimeEnvironment.setQualifiers("+zh-rCN")
        assertEquals("a brand name the user typed stays","SUPERVOOC",Preset.shown("SUPERVOOC"))
    }

    @Test fun choosingAndGoingBackToThePhone() {
        assertNull(Language.current)
        ui.runOnIdle { ui.activity.setContent { VoltTheme(false) { BatteryRoot(ui.activity,Screen.LANGUAGE) } } }
        for (l in Language.entries) {
            ui.onNodeWithText(l.own).performClick(); ui.waitForIdle()
            assertEquals(l,Language.current)
        }
        ui.runOnIdle { Language.current = null }
        assertNull(Language.current)
    }

    private fun seed(now: Long) = runBlocking {
        for (i in 0..660 step 2) {
            if (i in 500..570) continue
            val level = when { i < 300 -> 90-i*56/300; i < 380 -> 34+(i-300)*48/80; else -> 82-(i-380)*20/280 }
            app.dao.sample(Point(now-(660-i)*60_000L,level,-400.0,30.0+(i%60)/10.0,4000,if (i in 300..379) 1 else 0,null,null))
        }
        val last = Session(start=now-360*60_000L,kind=1,initial=34,initialCount=2112000L,last=now-281*60_000L,mono=1000,level=82,
            counter=4608000L,lastMa=-20.0,screen=false,maxTemp=37.4,span=79*60_000L,screenTime=120000L,mode=Mode.SUPER2,
            basis=Basis.LIMIT,evidenceWatts=45.0,peakW=33.4,closed=true,estimatedCapacity=4800.0,countChanges=7,signals="1/4/true/1/38=600000")
        for (i in 0..3) app.dao.store(last.copy(start=last.start-86_400_000L*i,last=last.last-86_400_000L*i))
    }
    private fun live(now: Long, plugged: Boolean): Live {
        val plug = if (plugged) 1 else 0
        val raw = Raw(now,500000,plug,62,if (plugged) BM.BATTERY_STATUS_CHARGING else BM.BATTERY_STATUS_DISCHARGING,4100,31.0,110,
            if (plugged) 5_800_000 else -378_000,2_000_000,null,null,emptyMap(),"")
        val s = Session(now-1_800_000,plug,21,1_000_000,now,500000,62,2_000_000,300.0,true,31.0,span=1_800_000,
            signals=if (plugged) "1/4/true/1/38=600000" else null)
        val w = if (plugged) 23.9 else -1.55
        return Live(raw,s,w*240,w,Eta.LEFT,null,null,Calibration(Scale.MICRO,5,5,true),true,ChargePercent(62.0,LevelSource.WHOLE),
            if (plugged) 34*60_000L else 39_060_000L,if (plugged) 20*60_000L else null)
    }
    private fun shot(name: String) {
        val dir = System.getenv("VOLTLOG_TEST_SHOTS") ?: return
        val bmp = ui.runOnIdle {
            val v = ui.activity.window.decorView
            Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        }
        File(dir,"$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
    }
    // Every page of the app: no Chinese left over, and no word cut off, also with large letters.
    private fun pages(lang: String) {
        org.robolectric.shadows.ShadowBuild.setManufacturer("samsung")
        org.robolectric.shadows.ShadowBuild.setBrand("samsung")
        org.robolectric.shadows.ShadowBuild.setModel("SM-S9380")
        val now = System.currentTimeMillis(); seed(now)
        val page = mutableStateOf(Screen.BATTERY); val scale = mutableStateOf(1f)
        ui.runOnIdle {
            app.prefs.edit().putBoolean("intro",true).commit()
            app.running.value = true
            app.live.value = live(now,false)
            app.sky.state.value = app.sky.state.value.copy(asked = true,on = true,weather = Weather(61,19.0,now))
            val rows = listOf(Drain(12345,"Maps",100.0),Drain(12346,"Camera",60.0))
            app.bridge.ranking.value = Ranking(Daily(now-1000,now,now-2000,rows,rows,1,Daily.dayOf(now)))
            app.bridge.state.value = Link(R.string.link_adb,granted = true,ready = true)
            ui.activity.allowed = true; ui.activity.unrestricted = true
            ui.activity.setContent {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,scale.value),LocalSkyTime provides 2f) {
                    VoltTheme(false) { key(page.value) { BatteryRoot(ui.activity,page.value) } }
                }
            }
        }
        val bad = mutableListOf<String>()
        fun check(where: String) {
            ui.waitForIdle()
            for (n in ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),useUnmergedTree = true).fetchSemanticsNodes()) {
                val text = n.config[SemanticsProperties.Text].joinToString(" ")
                if (lang != "zh" && Language.CHINESE.own != text && !text.contains("Language") && han.containsMatchIn(text)) bad += "$where Chinese: $text"
                val out = mutableListOf<TextLayoutResult>()
                n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
                out.firstOrNull()?.let { r ->
                    val all = r.layoutInput.text.length
                    if ((0 until r.lineCount).any { r.isLineEllipsized(it) || r.getLineRight(it)-r.getLineLeft(it) > r.size.width+2 } ||
                        r.lineCount > 0 && r.getLineEnd(r.lineCount-1) < all) bad += "$where cut off: $text"
                    // A long word broken in the middle, or a value squeezed into a column of letters.
                    for (i in 0 until r.lineCount-1) {
                        val e = r.getLineEnd(i); val s = r.layoutInput.text.text
                        if (e in 1 until s.length && s[e-1].isLetter() && s[e].isLetter() && !han.matches(s[e].toString())) bad += "$where broken word: $text"
                    }
                }
            }
            for (n in ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription),useUnmergedTree = true).fetchSemanticsNodes())
                n.config[SemanticsProperties.ContentDescription].forEach { if (lang != "zh" && han.containsMatchIn(it)) bad += "$where description: $it" }
        }
        for (big in listOf(1f,1.3f)) {
            ui.runOnIdle { scale.value = big }
            for (s in Screen.entries) {
                if (s == Screen.DEBUG) continue // for the developer, Chinese and English only
                ui.runOnIdle { page.value = s }
                ui.waitForIdle(); Thread.sleep(150)
                check("$lang $s $big")
                if (big == 1f || s == Screen.BATTERY) shot("$lang-${s.name.lowercase()}-${if (big == 1f) "" else "big"}")
            }
        }
        ui.runOnIdle { scale.value = 1f; page.value = Screen.BATTERY; app.live.value = live(now,true) }
        check("$lang charging"); shot("$lang-charging")
        ui.runOnIdle { app.live.value = live(now,true).copy(eta = Eta.SLOW,slow = true,remainingMs = null,targetMs = null,watts = -1.2) }
        check("$lang slow"); shot("$lang-slow")
        assertTrue(bad.distinct().joinToString("\n","\n"),bad.isEmpty())
    }
    @Test @Config(qualifiers = "zh-rCN-w384dp-h1900dp-xhdpi") fun chinese() = pages("zh")
    @Test @Config(qualifiers = "en-rUS-w384dp-h1900dp-xhdpi") fun english() = pages("en")
    @Test @Config(qualifiers = "ru-rRU-w384dp-h1900dp-xhdpi") fun russian() = pages("ru")
    @Test @Config(qualifiers = "es-rES-w384dp-h1900dp-xhdpi") fun spanish() = pages("es")
    @Test @Config(qualifiers = "ar-rEG-ldrtl-w384dp-h1900dp-xhdpi") fun arabic() = pages("ar")

    @Test fun weatherWordsOfOtherLanguages() {
        fun read(vararg words: String) = WidgetWords.parse(words.map { Piece("",it,"") },1000L)
        assertEquals(61,read("London","19°","Light rain","Feels like 17°")!!.code)
        assertEquals(63,read("Москва","-3°","Дождь")!!.code)
        assertEquals(-3.0,read("Москва","-3°","Дождь")!!.temp!!,.01)
        assertEquals(0,read("Madrid","28°","Soleado")!!.code)
        assertEquals(95,read("القاهرة","٣١°","عاصفة رعدية")!!.code)
        assertEquals(31.0,read("القاهرة","٣١°","مشمس")!!.temp!!,.01)
        assertEquals("only °F goes above 57",20.0,read("Boston","68°","Sunny")!!.temp!!,.01)
        assertNull("a sentence about later is not the weather now",read("Boston","68°","Rain expected later"))
    }
}
