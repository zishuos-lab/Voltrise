package dev.voltlog.s25

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.BatteryManager as BM
import android.os.Looper
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import dev.voltlog.s25.PlugPopup.Step
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

class PlugPopupTest {
    private val p = PlugPopup()
    private fun plug(t: Long, name: String? = "A", power: Boolean = true, visible: Boolean = true, connected: Boolean = false) =
        p.next(t,true,connected,name,power,visible)
    private fun out(t: Long) = p.next(t,false,false,null,false,true)

    @Test fun waitsForTheTypeThenShowsOnceAndLeaves() {
        assertEquals(Step.NONE,out(0))
        assertEquals(Step.NONE,plug(1000,null,connected=true))
        assertTrue(p.busy)
        assertEquals(Step.NONE,plug(3000,null))
        assertEquals(Step.SHOW,plug(4000))
        assertEquals(Step.REFRESH,plug(5000))
        assertEquals(5000L,p.left(5000))
        assertEquals(Step.NONE,plug(10000))
        assertFalse(p.busy)
        assertEquals(Step.NONE,plug(60000))
    }
    @Test fun aRestartDuringAChargeIsSilent() {
        for (t in 0L..20000L step 1000) assertEquals(Step.NONE,plug(t))
        assertFalse(p.busy)
    }
    @Test fun withoutAPowerReadingItComesAfterFiveSeconds() {
        plug(0,power=false,connected=true)
        assertEquals(Step.NONE,plug(4000,power=false))
        assertEquals(Step.SHOW,plug(5000,power=false))
    }
    @Test fun aLockedPhoneStaysQuietButUnlockingAtOnceShowsIt() {
        plug(0,visible=false,connected=true)
        assertEquals(Step.NONE,plug(5000,visible=false))
        assertEquals(Step.SHOW,plug(7000))
        val q = PlugPopup()
        q.next(0,true,true,"A",true,false)
        assertEquals(Step.NONE,q.next(11000,true,false,"A",true,true))
        assertEquals(Step.NONE,q.next(12000,true,false,"A",true,true))
        assertFalse(q.busy)
    }
    @Test fun aLoosePlugShowsOnceButAnotherChargerShowsAgain() {
        plug(0,null,connected=true)
        assertEquals(Step.SHOW,plug(3000))
        assertEquals(Step.CLEAR,out(5000))
        plug(6000,null,connected=true)
        assertEquals(Step.NONE,plug(9000))
        assertEquals(Step.NONE,out(10000))
        plug(11000,null,connected=true)
        assertEquals(Step.SHOW,plug(14000,"B"))
        assertEquals(Step.CLEAR,out(15000))
        plug(40000,null,connected=true)
        assertEquals(Step.SHOW,plug(43000,"B"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37],qualifiers = "zh-rCN-w360dp-h740dp-xxhdpi")
class PlugNoticeTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val app get() = ui.activity.app
    private val manager get() = app.getSystemService(NotificationManager::class.java)!!
    private fun note() = shadowOf(manager).getNotification(Notices.PLUG)
    private fun battery(plugged: Int) = @Suppress("DEPRECATION") app.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED)
        .putExtra(BM.EXTRA_LEVEL,58).putExtra(BM.EXTRA_SCALE,100).putExtra(BM.EXTRA_VOLTAGE,4000).putExtra(BM.EXTRA_TEMPERATURE,300)
        .putExtra(BM.EXTRA_PLUGGED,plugged).putExtra(BM.EXTRA_STATUS,if (plugged == 0) BM.BATTERY_STATUS_DISCHARGING else BM.BATTERY_STATUS_CHARGING))
    // Real seconds pass for the recording loop, the phone's clock is moved by hand.
    private fun pass(seconds: Int) = repeat(seconds) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        Thread.sleep(1100)
    }
    private fun record(body: () -> Unit) {
        app.enabled = true
        battery(0)
        val c = Robolectric.buildService(CollectorService::class.java).create()
        try {
            shadowOf(Looper.getMainLooper()).idle()
            ui.waitUntil(10000) { app.live.value?.raw?.kind == 0 }
            body()
        } finally { c.destroy(); app.enabled = false }
    }
    private fun plugIn() {
        battery(BM.BATTERY_PLUGGED_AC)
        shadowOf(Looper.getMainLooper()).idle()
        ui.waitUntil(10000) { app.live.value?.raw?.kind == 1 }
        pass(7)
    }

    @Test fun pluggingInPopsUpAndUnpluggingTakesItAway() = record {
        assertNull(note())
        plugIn()
        val n = note()
        assertEquals("有线充电",n.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertTrue(n.extras.getCharSequence(Notification.EXTRA_TEXT).toString().startsWith("58%"))
        assertEquals("plug",n.channelId)
        assertTrue(n.timeoutAfter in 1..POPUP_MS)
        val channel = manager.getNotificationChannel("plug")
        assertEquals(NotificationManager.IMPORTANCE_HIGH,channel.importance)
        assertNull(channel.sound)
        assertFalse(channel.shouldVibrate())
        battery(0)
        shadowOf(Looper.getMainLooper()).idle()
        ui.waitUntil(10000) { note() == null }
    }
    @Test fun switchedOffNothingPopsUp() = record {
        app.configure(app.config.value.copy(plugAlert = false))
        app.loadSavedSettings()
        assertFalse(app.config.value.plugAlert)
        plugIn()
        assertNull(note())
    }
    @Test fun aLockedScreenGetsNothing() = record {
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        plugIn()
        assertNull(note())
    }
}
