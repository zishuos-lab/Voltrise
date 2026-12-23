package dev.voltlog.s25

import android.app.ApplicationExitInfo as Exit
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // for the words in the resources
@org.robolectric.annotation.Config(sdk = [37])
class RecordingGapTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val date = LocalDate.of(2026,12,21)
    private val midnight = date.atStartOfDay(zone).toInstant().toEpochMilli()
    private val last = midnight + 33 * 60_000 + 45_000
    private val now = midnight + 46 * 60_000
    private val uptime = 3_600_000L
    private fun gap(vararg exits: ExitEvent, updated: Long = 0, stopped: Long = 0) =
        recordingGap(last,uptime,now,uptime+now-last,true,stopped,updated,true,exits.toList())

    @Test fun lowMemorySignalBeforeUpdateStillCounts() {
        val g = gap(exitEvent(last,2),exitEvent(now-2000,Exit.REASON_PACKAGE_UPDATED),updated=now-1000)!!
        assertEquals("13 分钟",missingTime(g.end-g.start))
        assertEquals(StopReason.SYSTEM,g.reason)
        assertTrue(g.reason.prompt)
        assertEquals("系统为了省电或腾出内存，关掉了 Voltrise",g.reason.detail)
        assertEquals(StopReason.SYSTEM,gap(exitEvent(last+1,Exit.REASON_LOW_MEMORY))!!.reason)
        assertEquals(StopReason.SYSTEM,gap(exitEvent(last+1,Exit.REASON_EXCESSIVE_RESOURCE_USAGE))!!.reason)
    }

    @Test fun absentStaleOrUnsupportedExitDoesNotImplySystemKill() {
        assertEquals(StopReason.UNKNOWN,gap()!!.reason)
        assertTrue(gap()!!.reason.prompt)
        assertEquals(StopReason.UNKNOWN,gap(exitEvent(last-1,2),exitEvent(now+1,2))!!.reason)
        assertEquals(StopReason.UNKNOWN,gap(exitEvent(last+1,Exit.REASON_OTHER))!!.reason)
    }

    @Test fun appErrorsAreNotBlamedOnBatteryManagement() {
        for (code in listOf(Exit.REASON_CRASH,Exit.REASON_CRASH_NATIVE,Exit.REASON_ANR)) {
            val g = gap(exitEvent(last+1,code))!!
            assertEquals(StopReason.ERROR,g.reason)
            assertTrue(g.reason.prompt)
        }
    }

    @Test fun outsideStopsPromptWithoutBlameAndRebootStaysQuiet() {
        for (code in listOf(Exit.REASON_USER_REQUESTED,Exit.REASON_USER_STOPPED)) {
            val g = gap(exitEvent(last+1,code))!!
            assertEquals(StopReason.USER,g.reason)
            assertTrue(g.reason.prompt)
            assertEquals("Voltrise 被停止过，可能是清理了后台",g.reason.detail)
        }
        val reboot = recordingGap(last,uptime,now,60_000,true,exits=listOf(exitEvent(last+1,2)))!!
        assertEquals(StopReason.REBOOT,reboot.reason)
        assertFalse(reboot.reason.prompt)
        assertEquals(StopReason.REBOOT,recordingGap(last,5000,now,30000,true,sameBoot=false)!!.reason)
    }

    @Test fun updateOrDeliberateStopNeverPrompts() {
        assertNull(gap(exitEvent(last+1,Exit.REASON_PACKAGE_UPDATED)))
        assertNull(gap(updated=last+1))
        assertNull(gap(stopped=last+1))
        assertNull(gap(exitEvent(last+1,2),stopped=last))
    }

    @Test fun liveSleepClockEditsAndShortBreaksAreExcluded() {
        assertNull(recordingGap(last,uptime,now,uptime+now-last,false,exits=listOf(exitEvent(last+1,2))))
        assertNull(recordingGap(last,uptime,last+GAP_LIMIT,uptime+GAP_LIMIT,true))
        assertNotNull(recordingGap(last,uptime,last+GAP_LIMIT+1,uptime+GAP_LIMIT+1,true))
        assertNull(recordingGap(last,uptime,last-1000,uptime+1000,true))
        assertNull(recordingGap(last,uptime,now,uptime+5000,true))
        assertNull(recordingGap(last,uptime,now+DAY_MS,uptime+now-last,true,sameBoot=true))
    }

    @Test fun midnightSplitsDurationsAndConsecutiveGapsAccumulate() {
        val items = listOf(RecordingGap(midnight-300000,midnight+480000,StopReason.USER),
            RecordingGap(last,now,StopReason.SYSTEM))
        assertEquals(300000L,missingOn(date.minusDays(1),zone,items))
        assertEquals(480000+now-last,missingOn(date,zone,items))
        assertEquals(0L,missingOn(date.plusDays(1),zone,items))
        assertEquals(1L,recentDays(now-1000,now))
        assertEquals(1L,recentDays(now-DAY_MS,now))
        assertEquals(2L,recentDays(now-DAY_MS-1,now))
        assertEquals(7L,recentDays(now-20*DAY_MS,now))
    }

    @Test fun neverBridgeMissingEnergyInEitherDirection() {
        val counter = WeekCounter(date,zone)
        val back = last + USAGE_LIMIT + 1
        val charged = back + 120000 + USAGE_LIMIT + 1
        val usage = counter.append(listOf(LevelPoint(last-60000,61,0),LevelPoint(last,60,0),
            LevelPoint(back,51,0),LevelPoint(back+60000,50,0),LevelPoint(back+120000,50,1),
            LevelPoint(charged,80,1),LevelPoint(charged+60000,82,1)))
        assertEquals(DayUsage(2,2),usage.days[usage.todayIndex+7])
    }

    @Test fun idleNightWithSparseSamplesKeepsItsDrain() {
        for (minutes in listOf(1,5,10,12,15,20,30)) {
            val counter = WeekCounter(date,zone)
            val usage = counter.append((0..480 step minutes).map {
                LevelPoint(midnight+it*60_000L,80-it/60,0)
            })
            assertEquals("sample every $minutes min",DayUsage(8,0),usage.days[usage.todayIndex+7])
        }
    }

    @Test fun keepsFiftyUniqueRecentEvents() {
        val items = (1..60).map { RecordingGap(now-it*3600000,now-it*3600000+700000,StopReason.ERROR) }
        val saved = retainedGaps(items+items,now)
        assertEquals(50,saved.size)
        assertEquals(items.first(),saved.last())
        assertTrue(retainedGaps(items,now+30*DAY_MS).isEmpty())
    }

    @Test fun brandOrManufacturerSelectsOnlyDocumentedInstructions() {
        val samsung=backgroundGuide(" SAMSUNG ","unknown")
        assertTrue(samsung.samsung)
        assertEquals("从不自动休眠的应用程序",samsung.title)
        assertTrue(samsung.steps.joinToString().contains("后台使用限制"))
        val honor=backgroundGuide("unknown","HONOR")
        assertEquals(honor,backgroundGuide("HUAWEI","other"))
        assertTrue("允许关联启动" in honor.steps[2])
        val generic=backgroundGuide("Xiaomi","Redmi")
        assertEquals(generic,backgroundGuide("Other","unknown"))
        assertTrue("耗电" in generic.steps[1])
        assertFalse("启动管理" in generic.steps.joinToString())
        assertTrue(listOf(honor,generic).all { "锁形图标" in it.steps.last() })
    }

    @Test fun usbCounterMovesEvenWhenCurrentWindowsKeepResetting() {
        val engine = ReadingRecognizer(Calibration(Scale.MICRO,6,6,true))
        val stationary = ReadingRecognizer()
        for (i in 0..40) {
            val r = Reading(i*5000L,50,if (i%2==0) 800000 else -300000,2500000L+i*360,4100.0,true)
            val sample = engine.update(r)
            assertNotNull(sample.ma)
            assertEquals(0,sample.profile.checks)
            if (i>=6) assertTrue(sample.profile.counterActive)
            assertFalse(stationary.update(r.copy(counter=2500000L)).profile.counterActive)
        }
    }

    @Test fun onlyOneStartRequestAndNoImmediateRetryAfterDenial() {
        val start=RecorderStart()
        var calls=0
        assertFalse(start.request(false,false,0){calls++})
        assertFalse(start.request(true,true,0){calls++})
        assertEquals(0,calls)
        assertFalse(start.request(true,false,1){calls++; throw IllegalStateException("background denied")})
        assertEquals(1,calls)
        assertFalse(start.request(true,false,RECOVERY_PERIOD){calls++; throw SecurityException()})
        assertTrue(start.request(true,false,2*RECOVERY_PERIOD){calls++})
        assertFalse(start.request(true,false,2*RECOVERY_PERIOD+1){calls++})
        assertEquals(3,calls)
    }
}
