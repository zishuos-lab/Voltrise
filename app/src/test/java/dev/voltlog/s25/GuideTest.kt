package dev.voltlog.s25

import android.net.Uri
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37],qualifiers = "zh-rCN-w384dp-h3000dp-xhdpi")
class GuideTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private fun show(s: Screen) = ui.runOnIdle {
        ui.activity.app.prefs.edit().putBoolean("intro",true).commit()
        ui.activity.setContent { VoltTheme(false) { BatteryRoot(ui.activity,s) } }
    }
    private fun opened() = shadowOf(ui.activity).nextStartedActivity

    @Test fun theBulbOpensTheGuide() {
        show(Screen.BATTERY)
        ui.onNodeWithContentDescription("使用说明").performClick()
        assertEquals("GUIDE",opened().getStringExtra("screen"))
        ui.onNodeWithContentDescription("设置").performClick()
        assertEquals("SETTINGS",opened().getStringExtra("screen"))
    }
    @Test fun everyChapterLeadsToItsPage() {
        show(Screen.GUIDE)
        for (c in Chapter.entries) {
            ui.onNodeWithText(tr(c.title)).assertExists()
            val page = c.page ?: continue
            ui.onNodeWithText(page.title).performScrollTo().performClick()
            assertEquals(page.name,opened().getStringExtra("screen"))
        }
        // The guide names a button of the home page. Both have to be the same word.
        assertTrue(tr(R.string.review) in tr(R.string.guide_review_text))
    }
    @Test fun feedbackFillsInTheFormOnGitHub() {
        show(Screen.ABOUT)
        ui.onNodeWithText("反馈问题或建议").performScrollTo().performClick()
        assertEquals("FEEDBACK",opened().getStringExtra("screen"))
        show(Screen.FEEDBACK)
        ui.onNodeWithText("去 GitHub 提交").assertIsNotEnabled()
        ui.onNodeWithTag("feedback").performTextInput("锁屏上没有电量 & 100%\n充电的时候")
        ui.onNodeWithText("去 GitHub 提交").performClick()
        val link = Uri.parse(opened().dataString)
        assertEquals("github.com",link.host)
        assertEquals("/zishuos-lab/Voltrise/issues/new",link.path)
        assertEquals("锁屏上没有电量 & 100%",link.getQueryParameter("title"))
        val body = link.getQueryParameter("body")!!
        assertTrue(body,body.startsWith("锁屏上没有电量 & 100%\n充电的时候\n\n---\n"))
        assertTrue(body,body.endsWith("Voltrise "+ui.activity.app.versionLabel()))
    }
    @Test fun longTextsStayWithinWhatGitHubTakes() {
        for (s in listOf("电","\uD83D\uDD0B","ب","a")) {
            val link = feedbackLink(s.repeat(1000),"1.11.0")
            assertTrue("${link.length}",link.length < 4400)
            assertFalse("half a character","\uFFFD" in Uri.parse(link).getQueryParameter("title")!!)
        }
    }
}
