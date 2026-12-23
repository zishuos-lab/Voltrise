package dev.voltlog.s25

import org.junit.Assert.*
import org.junit.Test
import java.time.*

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // for the words in the resources
@org.robolectric.annotation.Config(sdk = [37])
class PrecisionTest {
    private val gauge = PercentTracker()
    private fun at(time: Long,level: Int = 82,count: Long? = null,ma: Double? = null,
                   session: Long = 1,full: Boolean = false) =
        gauge.update(level,time,session,count,ma,5000.0,level,100,full)

    @Test fun rawScaleHasPriority() {
        val p = gauge.update(82,1,1,4000000,null,5000.0,8217,10000,false)
        assertEquals("82.17%",p.text)
        assertFalse(p.source.estimated)
        assertEquals(LevelSource.RATIO,p.source)
    }
    @Test fun noEarlyNotificationForNonHundredScale() {
        val config = Config(limit = 85)
        for (n in listOf(8400,8460,8499,8500,8501,10000)) {
            val whole = requireNotNull(wholePercent(n,10000))
            assertEquals(n >= 8500,AlertState().next(config,true,whole,null).reached)
        }
        assertEquals(100,wholePercent(Int.MAX_VALUE,Int.MAX_VALUE))
        assertNull(wholePercent(-1,100))
        assertNull(wholePercent(0,0))
        assertNull(wholePercent(110,100))
    }
    @Test fun lateCalibrationAndMissingCounterReanchor() {
        at(0,count = 4100000)
        assertEquals(LevelSource.WHOLE,at(3000,count = null,ma = 600.0).source)
        assertEquals("82.10%",at(33000,count = 4010000,ma = 600.0).text)
        assertEquals("82.14%",at(48000,count = 4017000,ma = 600.0).text)
        assertEquals("82.00%",at(50000,count = null,ma = null).text)
    }
    @Test fun baseThenDeltaWithoutAssumingDesignCapacityIsFull() {
        assertEquals("82.00%",at(0,count = 3833000).text)
        val up = at(10000,count = 3846500)
        assertEquals(LevelSource.COUNTER,up.source)
        assertEquals("83.00%",at(20000,83,3876500).text)
        assertEquals("82.90%",at(30000,83,3871500).text)
    }
    @Test fun calibratedIntegralWhenMeterCannotMove() {
        at(0,count = 4200000,ma = -600.0)
        val sample = at(30000,count = 4200000,ma = -600.0)
        assertEquals(LevelSource.INTEGRAL,sample.source)
        assertEquals("81.90%",sample.text)
        assertEquals(LevelSource.COUNTER,at(60000,count = 4189000,ma = -600.0).source)
    }
    @Test fun integerFallbackAtGapsStepsAndBoundaries() {
        at(0,count = 4100000)
        assertEquals(LevelSource.WHOLE,at(250000,count = 4090000).source)
        assertEquals(LevelSource.WHOLE,at(251000,count = 4060000).source)
        assertEquals(LevelSource.WHOLE,at(252000,count = 4059000,session = 3).source)
        assertEquals("100.00%",at(300000,100,4950000,1400.0,full = true).text)
        assertEquals("100.00%",at(310000,100,4954000,1400.0,full = true).text)
        assertEquals("0.00%",at(320000,0,3000,-400.0).text)
        assertEquals("0.00%",at(330000,0,2000,-400.0).text)
    }
    @Test fun weeklyCountsRespectChargingAndMidnight() {
        val zone = ZoneId.of("Asia/Shanghai")
        val t = LocalDate.of(2026,12,20)
        val start = t.atStartOfDay(zone).toInstant().toEpochMilli()
        val week = WeekCounter(t,zone)
        fun point(min: Int,level: Int,plug: Int = 0) = LevelPoint(start + min * 60000L,level,plug)
        val history = listOf(point(-8,41),point(-3,39),point(0,38),point(2,38,1),point(10,50,1))
        assertEquals(DayUsage(1,12),week.append(history).days.last())
        val result = week.append(history + listOf(point(11,50),point(14,47),point(98,14)))
        assertNull(result.days[0])
        assertEquals(DayUsage(2,0),result.days[12])
        assertEquals(DayUsage(4,12),result.days[13])
    }
}

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // for the words in the resources
@org.robolectric.annotation.Config(sdk = [37])
class JournalTest {
    @Test fun targetForecast() {
        assertEquals(1800000L,targetTime(65,85,3150000L))
        assertNull(targetTime(85,85,1000L))
        assertNull(targetTime(95,85,1000L))
        assertNull(targetTime(90,100,0L))
    }
    private fun p(t:Long,ma:Double?,plug:Int=1,temp:Double=30.0) = Point(t,50,ma,temp,null,plug,null,null)
    @Test fun excludeMissingAndUnpluggedTime() {
        val rows=listOf(p(0,400.0),p(10000,400.0),p(30000,-400.0),p(35000,-400.0),
            p(40000,null),p(50000,400.0),p(300000,400.0),p(310000,-300.0,0))
        assertEquals(ChargeTime(20000,35000),measuredTime(rows))
        assertEquals(ChargeTime(0,0),measuredTime(emptyList()))
    }
    @Test fun keepTemperaturePeaksAndPowerTransitions() {
        val input=(0L..3600L).map { p(it,300.0,if(it in 41..58) 1 else 0,if(it==99L) 44.0 else 29.0) }
        val compact=compactTrace(input,3600,true)
        assertTrue(compact.size<input.size)
        assertEquals(44.0,compact.maxOf { it.temp!! },.001)
        assertTrue(compact.map { it.time }.containsAll(listOf(0L,40L,41L,58L,59L,3600L)))
    }
}
