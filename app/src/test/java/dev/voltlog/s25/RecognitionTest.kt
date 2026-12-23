package dev.voltlog.s25

import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // for the words in the resources
@org.robolectric.annotation.Config(sdk = [37])
class RecognitionTest {
    @Test fun absoluteUnitsAndVoltageBounds() {
        for (level in listOf(1,50,100)) for (capacity in listOf(1000,5000,10100,12450,20000)) {
            val mah = capacity * level / 100L
            assertEquals(CounterReading(mah*1000,CounterUnit.MILLI),normalizeCounter(mah,level))
            assertEquals(CounterReading(mah*1000,CounterUnit.MICRO),normalizeCounter(mah*1000,level))
        }
        for (v in listOf(4.1,4100.0,4100000.0)) assertEquals(4100,millivolts(v))
        assertEquals(10000,millivolts(10.0))
        assertEquals(8100,millivolts(8100000.0))
        assertNull(millivolts(1999.0))
        assertNull(millivolts(10001.0))
        assertNull(normalizeCounter(25_000_001,100))
        assertNull(normalizeCounter(250000,60))
        assertNull(normalizeCounter(-50,1))
    }

    // A computer port barely covers the phone's own use, so the current keeps passing zero.
    @Test fun currentAroundZeroKeepsThePower() {
        val known = Calibration(Scale.MICRO,3,3,true,Polarity.POS,unit=CounterUnit.MICRO,moving=true,grain=4900,voltage=VoltageUnit.MV)
        val small = ReadingRecognizer(known)
        fun at(i: Int, ua: Int) = small.update(Reading(i*10_000L,94,ua,4_610_900,4200.0,true,false,5000)).ma
        assertEquals(392.968,at(0,392_968)!!,.001)
        at(1,156)
        assertEquals(405.468,at(2,405_468)!!,.001)
        at(3,-312)
        assertEquals(-263.281,at(4,-263_281)!!,.001)
        // A real change of the unit stays under suspicion: these are milliamps now.
        for (i in 5..8) assertNull(at(i,300))

        for (seed in 0 until 60) {
            val random = kotlin.random.Random(seed)
            val reader = ReadingRecognizer(known)
            var held = 0
            var charge = 4_610_900.0
            var seen = 0
            var asked = 0
            for (s in 0 until 3600) {
                if (s % 10 == 0) held = (random.nextDouble(-600.0,700.0) * 1000).toInt().let { if (random.nextInt(6) == 0) it / 900 else it }
                charge += held / 3600.0
                val r = reader.update(Reading(s*1000L,94,held,(charge/4900).toLong()*4900,4200.0,true,false,5000))
                if (kotlin.math.abs(held) < 20_000) continue
                asked++
                r.ma?.let { seen++; assertEquals(held/1000.0,it,.001) }
            }
            assertTrue("seed $seed: $seen of $asked",seen == asked)
        }
    }

    @Test fun usbDrainWithoutEverUnplugging() {
        val reader = ReadingRecognizer()
        // Three supplied raw pairs. Intervals and 4 V are simulated, not device logs.
        fun at(t: Long,ma: Int,q: Long) = reader.update(Reading(t,60,ma,q,4.0,true,false,10100))
        assertNull(at(0,-763,5855).watts)
        assertNull(at(30000,-763,5855).watts)
        assertNull(at(75000,-646,5840).watts)
        val learned = at(86000,-677,5838)
        assertEquals(Polarity.POS,learned.profile.counterDirection)
        assertEquals(Scale.MILLI,learned.profile.inferred)
        assertEquals(5838000L,learned.uah)
        assertEquals(-677.0,learned.ma!!,0.0)
        assertEquals(-3.052,at(89000,-763,5838).watts!!,.001)
        val ref = learned.profile.reference!!
        assertTrue(ref in 9700..9800)
        val unknown = CapacityStats(DesignCapacity(),reference=ref)
        assertEquals(ref.toDouble(),unknown.fullMah(null)!!,.01)
        assertNull(unknown.health(null))
        assertTrue(CapacityStats(DesignCapacity(5000),reference=ref).check)
    }

    @Test fun slowStepsFeedDecimalAndHealthWithoutInflatingPeak() {
        val d = DesignCapacity(10100)
        val tracker = PercentTracker()
        fun decimal(t: Long,q: Long) = tracker.update(60,t,1,q,null,10100.0,60,100,false,d,true)
        decimal(0,5855000)
        assertEquals("59.85%",decimal(1000,5840000).text)
        assertEquals(LevelSource.WHOLE,decimal(2000,5300000).source)
        val reader = ReadingRecognizer()
        fun sample(i: Int): Measure {
            val t = 30000L*i
            val level = 40 + (25.0*i/168).toInt()
            val r = reader.update(Reading(t,level,1800,4040L+15*i,4000.0,true,false,d.mah))
            return Measure(Point(t,level,r.ma,30.0,r.mv,1,1800,r.uah),t,true,Evidence(),
                r.ma != null,1,grain=r.profile.grain)
        }
        var s = Session.start(sample(0))
        for (i in 1..168) s = s.advance(sample(i))
        assertTrue(s.byCounter)
        val measured = s.finish(false,d).estimatedCapacity!!
        assertEquals(10080.0,measured,.001)
        assertEquals("99.8%",CapacityStats(d,listOf(measured)).health(null))
        assertEquals(7.2,s.peakW!!,.01)
    }

    @Test fun currentOnlyNeedsCapacityAndTwoCompletePercentIntervals() {
        for (sign in listOf(1,-1)) {
            val r = ReadingRecognizer()
            for (i in 0..5) {
                val v = r.update(Reading(i*60000L,40+i,3000*sign,null,4000.0,true,false,5000))
                if (i < 5) assertNull(v.ma) else assertEquals(3000.0,v.ma!!,0.0)
            }
        }
    }

    @Test fun halfNeedsAbsoluteCapacityAndThreeConsistentChecks() {
        val reader = ReadingRecognizer()
        var last: Recognized? = null
        for (i in 0..6) {
            last = reader.update(Reading(i*30000L,50+i/5,600000,2500000L+i*10000,4000.0,true,false,5000))
            if (i < 3) assertEquals(1,last.profile.factor)
        }
        assertEquals(2,last!!.profile.factor)
        assertEquals(1200.0,last.ma!!,0.0)
        val restored = ReadingRecognizer(last.profile)
        assertEquals(1200.0,restored.update(Reading(0,51,600000,2560000,4000.0,true)).ma!!,0.0)
    }

    @Test fun rejectsFrozenAndOpposingCounters() {
        for (step in listOf(0L,-50000L)) {
            val r = ReadingRecognizer()
            for (i in 0..3) {
                val v = r.update(Reading(i*60000L,50+i,null,2500000L+i*step,4000.0,true,false,5000))
                if (i==3) { assertTrue(v.profile.rejected); assertNull(v.uah); assertNull(v.watts) }
            }
        }
    }

    @Test fun relativeCounterStaysContinuousAndNeverSuggestsCapacity() {
        val reader = ReadingRecognizer()
        var previous: Long? = null
        for (i in 0..15) {
            val v = reader.update(Reading(i*60000L,40+i,null,-5000000L+i*50000,4000.0,true))
            assertNull(v.profile.reference)
            if (i>=6) {
                assertTrue(v.profile.relative)
                previous?.let { assertEquals(50000L,v.uah!!-it) }
                previous = v.uah
            }
            if (i>=8) {
                assertTrue(v.averaged)
                assertEquals(12.0,v.watts!!,.01)
            }
        }
    }

    @Test fun unsupportedAfterValidObservationThenRecovers() {
        val reader = ReadingRecognizer()
        for (i in 0..15) {
            val r = reader.update(Reading(i*60000L,60,0,null,4.0,false))
            assertNull(r.watts)
            assertEquals(if (i<15) Availability.LEARNING else Availability.ABSENT,
                r.profile.availability(false,r.profile.withoutPower))
        }
        val gap = ReadingRecognizer()
        gap.update(Reading(0,60,null,null,4.0,false))
        assertEquals(0L,gap.update(Reading(1800000,60,null,null,4.0,false)).profile.observed)
        repeat(4) { i ->
            val r = reader.update(Reading(960000+i*30000L,60,null,3000000L-i*10000,4.0,false))
            if (i>=2) {
                assertTrue(r.averaged)
                assertTrue(r.averageMs>=60000)
                assertEquals(-4.8,r.watts!!,.01)
                assertEquals(0L,r.profile.withoutPower)
            }
        }
    }

    @Test fun mixedUnitsAndLegacyCalibration() {
        for (micro in listOf(true,false)) {
            val reader = ReadingRecognizer()
            repeat(4) { i ->
                val q = 2500L+i*10
                val r = reader.update(Reading(i*30000L,50,if(micro) 1200000 else 1200,
                    if(micro) q else q*1000,4000.0,true))
                if (i>=2) assertEquals(1200.0,r.ma!!,.01)
            }
        }
        val old = Calibration(Scale.MICRO,8,8,true)
        val r = ReadingRecognizer(old).update(Reading(0,28,-878125,1406300,4100.0,false))
        assertEquals(-878.125,r.ma!!,.0001)
        assertEquals(-3.6003125,r.watts!!,.0001)
        assertEquals(1406300L,r.uah)
        assertEquals("98.9%",CapacityStats(DesignCapacity(5000),listOf(4943.0)).health(null))
    }
}
