package dev.voltlog.s25

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // for the words in the resources
@org.robolectric.annotation.Config(sdk = [37])
class LogicTest {
    @Test fun negotiatedUnitsAndLimits() {
        assertEquals(45.0,Charger.negotiated(4500000,10000000)!!,1e-6)
        assertNull(Charger.negotiated(4500,10000))
        assertNull(Charger.negotiated(0,9000000))
        assertNull(Charger.negotiated(null,9000000))
        assertEquals(12.0,power(3000.0,4000)!!,1e-6)
        assertEquals(-4.1,power(-1000.0,4100)!!,1e-6)
        assertNull(power(null,4100))
    }
    @Test fun sixDistinctModes() {
        val modes = listOf(5.0,15.0,25.0,45.0).map { Charger.detect(false,it,null,3.0).mode }
        assertEquals(listOf(Mode.NORMAL,Mode.FAST,Mode.SUPER,Mode.SUPER2),modes)
        assertEquals(Mode.WIRELESS,Charger.detect(true,null,null,3.0).mode)
        assertEquals(Mode.WIRELESS_FAST,Charger.detect(true,15.0,null,4.0).mode)
        assertEquals(Mode.UNKNOWN,Charger.detect(false,null,null,null).mode)
    }
    @Test fun lockAtThreeMinutesAndKeepEarlyEvidence() {
        val low = Charger.detect(false,null,null,10.0)
        val high = Charger.detect(false,45.0,null,10.0)
        assertEquals(high,Charger.best(low,high,179999))
        assertEquals(low,Charger.best(low,high,180000))
        assertEquals(high,Charger.best(high,low,80000))
        assertEquals(high,Charger.best(high,low,640000))
        assertEquals(high,Charger.best(Evidence(),high,500000))
    }
    @Test fun dumpDoesNotConfuseHealthCodeWithSoh() {
        val f = Charger.fields("  Max charging current: 3000000\n Max charging voltage: 9000000\n health: 2\n")
        assertEquals(27.0,Charger.dumpLimit(f)!!,1e-6)
        assertNull(Charger.dumpHealth(f))
        assertEquals(96,Charger.dumpHealth(f + ("State of health" to "96%")))
        assertEquals(Basis.DUMP,Charger.detect(false,null,27.0,5.0).basis)
    }
    @Test fun verifiedLocalMappingWinsOnlyOnMatchingTransport() {
        val f = mapOf("unknown_type" to "5")
        val rules = listOf(Rule("unknown_type","5",Mode.SUPER2))
        assertEquals(Mode.SUPER2,Charger.detect(false,15.0,null,6.0,f,rules).mode)
        assertEquals(Mode.WIRELESS,Charger.detect(true,null,null,4.0,f,rules).mode)
        assertEquals(Mode.NORMAL,Charger.detect(false,null,null,6.0,f).mode)
        assertEquals(Mode.SUPER2,Charger.detect(false,null,null,null,
            mapOf("charging_type" to "Super fast charging 2.0")).mode)
    }
    @Test fun reverseMicroampsAndManualOverride() {
        val learner = ReadingRecognizer()
        repeat(3) { learner.update(Reading(it*30000L,50,-2400000,2500000L+it*20000,4000.0,true)) }
        repeat(4) { learner.update(Reading(it*3000L+70000,50,900000,null,4000.0,false)) }
        val v = learner.state
        assertTrue(v.both)
        assertEquals(2400.0,v.current(-2400000,Config())!!,0.001)
        assertEquals(-900.0,v.current(900000,Config())!!,0.001)
        assertEquals(-500.0,v.current(-500,Config(scale=Scale.MILLI,direction=Polarity.POS))!!,0.001)
        assertNull(v.current(Int.MIN_VALUE,Config()))
    }
    @Test fun tinyRawDoesNotImplyMilliampsWithoutCounter() {
        val l = ReadingRecognizer()
        repeat(5) { l.update(Reading(it * 3000L,50,1200,null,4000.0,true)) }
        assertNull(l.state.current(1200,Config()))
        repeat(21) { l.update(Reading(15000 + it * 3000L,50,1200,1000000L + it*1000,4000.0,true)) }
        assertTrue(l.state.counterChecked)
        assertEquals(Scale.MILLI,l.state.inferred)
        assertEquals(1200.0,l.state.current(1200,Config())!!,0.01)
    }
    @Test fun conflictingDirectionsAreNotSilentlyFlipped() {
        val v = Calibration(Scale.MICRO,5,-4)
        assertFalse(v.both)
        assertFalse(v.trusted(Config()))
        assertEquals(-2100.0,v.current(2100000,Config())!!,0.0)
    }

    private fun measure(step: Int, counter: Boolean = true, charge: Boolean = true) = Measure(
        Point(step*60000L,20 + step*2,if(charge) 6000.0 else -600.0,30.0+step,4000,1,null,
            if (counter) 1000000L+step*96000 else null),
        step*60000L,step<4,Evidence(Mode.SUPER2,Basis.LIMIT,45.0),true,if(charge)1 else 0)
    @Test fun capacityScreenTimeAndPeak() {
        var s = Session.start(measure(0))
        for (i in 1..10) s = s.advance(measure(i))
        assertEquals(240000L,s.screenTime)
        assertEquals(360000L,s.span - s.screenTime)
        assertEquals(40.0,s.maxTemp!!,0.0)
        assertEquals(24.0,s.peakW!!,0.0)
        assertEquals(960.0,s.net!!,0.01)
        assertEquals(4800.0,s.finish(false).estimatedCapacity!!,0.01)
        assertNull(s.finish(true).estimatedCapacity)
        assertTrue(s.locked)
    }
    @Test fun trapezoidsAndMissingSamples() {
        var s = Session.start(measure(0,false))
        for (i in 1..10) s = s.advance(measure(i,false))
        assertEquals(1000.0,s.net!!,0.01)
        assertEquals(5000.0,s.finish(false).estimatedCapacity!!,0.01)
        assertNull(s.copy(verified = 0).finish(false).estimatedCapacity)
        assertNull(s.copy(level = 35).finish(false).estimatedCapacity)
        assertNull(Session.start(measure(0,false)).advance(measure(10,false)).net)
        val out = Session.start(measure(0,false,false)).advance(measure(1,false,false))
        assertEquals(-10.0,out.net!!,0.01)
    }
    @Test fun estimatesRespectDirection() {
        assertEquals(60,estimateMinutes(80,5000.0,1000.0,true))
        assertEquals(300,estimateMinutes(50,5000.0,-500.0,false))
        assertNull(estimateMinutes(90,5000.0,-900.0,true))
        assertNull(estimateMinutes(50,5000.0,0.0,false))
    }
    @Test fun alertsLatchUntilUnplugAndCoolDown() {
        val c = Config()
        val first = AlertState().next(c,true,85,42.5)
        assertTrue(first.reached && first.hot)
        assertEquals(first,first.next(c,true,84,41.0))
        assertEquals(AlertState(),first.next(c,false,85,39.9))
        assertEquals(AlertState(),AlertState().next(c.copy(fullAlert=false,hotAlert=false),true,98,46.0))
    }
    @Test fun parseCheckinAndMergeSharedUids() {
        val sample = listOf("9,0,i,uid,10123,com.one","9,0,i,uid,10123,com.two",
            "9,0,l,bt,5,10,10,10,10,1700000000000,1,2",
            "9,10123,l,pwi,uid,45.67,0,1,2","9,0,l,pwi,screen,42","9,1000,l,pwi,uid,8,1,1")
        val s = UsageParser.parse(sample.asSequence())
        assertEquals(1700000000000L,s.since)
        assertEquals(listOf(Drain(10123,"com.one + com.two",45.67)),s.apps)
        assertTrue(runCatching { UsageParser.parse(sequenceOf("Permission denied")) }.isFailure)
    }
    @Test fun subtractPreMidnightAndHandleReset() {
        val t = Instant.parse("2026-02-02T08:00:00Z").toEpochMilli()
        val epoch = t - 86400000L
        fun next(old: Daily?,time: Long,since: Long,v: Double) =
            Daily.add(old,Counters(since,listOf(Drain(10321,"app",v))),time,ZoneOffset.UTC)
        val initial = next(null,t,epoch,135.0)
        assertTrue(initial.totals.isEmpty())
        val after = next(initial,t+10000,epoch,140.0)
        assertEquals(5.0,after.totals.single().mah,0.01)
        val reset = next(after,t+20000,t+15000,1.25)
        assertEquals(6.25,reset.totals.single().mah,0.01)
        val tomorrow = next(reset,t+86400000L,t+15000,88.0)
        assertTrue(tomorrow.totals.isEmpty())
        assertEquals(1,reset.resets)
    }
}
