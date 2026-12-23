package dev.voltlog.s25

import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // for the words in the resources
@org.robolectric.annotation.Config(sdk = [37])
class CapacityTest {
    private fun charge(mah: Double) = Session(1,1,20,null,600001,600000,70,null,null,true,30.0,
        span=600000,netIntegral=mah / 2,covered=600000,verified=600000)
    private fun estimate(mah: Double, d: DesignCapacity) = charge(mah).finish(false,d).estimatedCapacity

    @Test fun namesFollowPriorityAndTolerateBlockedProperties() {
        assertEquals("Galaxy S25 Ultra", displayName("SM-S9380","samsung",{"market"},{"device"}))
        assertEquals("market", displayName("SM-S937","brand",{" market "},{"device"}))
        assertEquals("device", displayName("X","brand",{throw SecurityException()},{"device"}))
        assertEquals("brand X", displayName("X","brand",{"unknown"},{"  "}))
        assertEquals("brand X", displayName("X","brand",{null},{throw SecurityException()}))
    }

    @Test fun inputAndProfileBounds() {
        for (bad in listOf("","999","20001","4.000","5000mAh","1e4","-3000","999999999999"))
            assertNull(parseCapacity(bad))
        for (n in listOf(1000,4000,12000,12450,20000)) assertEquals(n,parseCapacity(" $n "))
        for (bad in listOf(null,Double.NaN,Double.POSITIVE_INFINITY,999.9,20000.1))
            assertNull(DesignCapacity.resolve(null,"other") { bad }.mah)
        assertNull(DesignCapacity.resolve(null,"other") { throw SecurityException() }.mah)
        assertEquals(DesignCapacity(6000),DesignCapacity.resolve(999,"other") { 6000.0 })
        assertEquals(DesignCapacity(4000,true),DesignCapacity.resolve(4000,"SM-S9380") { 2345.0 })
    }

    @Test fun s25UsesTheSameHealthCounterAndForecastAs150() {
        val design = DesignCapacity.resolve(null,"SM-S9380") { 2500.0 }
        assertEquals(DesignCapacity(5000),design)
        assertEquals(1500.0..5750.0,design.range)
        val stats = CapacityStats(design,listOf(4700.0,4900.0))
        assertEquals("96.0%",stats.health(null))
        assertEquals("99%",stats.health(99))
        assertEquals(4950.0,stats.fullMah(99)!!,0.0)
        val cap = stats.fullMah(null)
        val tracker = PercentTracker()
        fun at(t: Long,c: Long) = tracker.update(82,t,1,c,null,cap,82,100,false,design)
        at(0,3833000)
        assertEquals("82.25%",at(10000,3845000).text)
        val forecast = PowerForecast()
        fun time(t: Long) = forecast.update(t,true,true,80,85,960.0,cap,null)
        time(0); time(3000)
        assertEquals(3595835L,time(6000).remaining)
    }

    @Test fun estimatesAndDecimalTrackingScaleToTheBattery() {
        for (n in listOf(1000,4000,5000,6000,12000,12450,20000)) {
            val design = DesignCapacity(n)
            val low = n * .30
            val high = n * 115 / 100.0
            assertEquals(low,estimate(low,design)!!,0.001)
            assertEquals(high,estimate(high,design)!!,0.001)
            assertNull(estimate(low-1,design))
            assertNull(estimate(high+1,design))
            val stats = CapacityStats(design,listOf(estimate(n.toDouble(),design)!!))
            assertEquals("100.0%",stats.health(null))
            val tracker = PercentTracker()
            fun at(t: Long,c: Long) = tracker.update(60,t,1,c,null,stats.fullMah(null),60,100,false,design)
            at(0,1000000)
            assertEquals("60.20%",at(10000,1000000L + n*2).text)
        }
    }

    @Test fun noDesignNoHistoryNeverAssumesABattery() {
        val unknown = CapacityStats(DesignCapacity())
        assertNull(unknown.health(null))
        assertEquals("需要电池容量",unknown.prompt)
        assertEquals("92%",unknown.health(92))
        assertNull(unknown.fullMah(92))
        val tracker = PercentTracker()
        fun at(t: Long) = tracker.update(60,t,1,1000000+t,1200.0,null,60,100,false)
        at(0)
        assertEquals(LevelSource.WHOLE,at(10000).source)
        val forecast = PowerForecast()
        repeat(5) { forecast.update(3000L*it,true,true,60,80,900.0,4000.0,null) }
        assertNull(forecast.update(15000,true,true,60,80,900.0,null,null).remaining)
        val system = forecast.update(18000,true,true,60,80,900.0,null,1800000)
        assertEquals(1800000L,system.remaining)
        assertEquals(900000L,system.target)
        assertNull(forecast.update(21000,true,true,60,80,900.0,null,null).remaining)
    }

    @Test fun unknownDesignUsesOnlyMeasuredCapacityUntilCorrected() {
        val d = DesignCapacity()
        assertNull(estimate(999.0,d))
        assertNull(estimate(20001.0,d))
        val rows = listOf(estimate(6000.0,d)!!,estimate(20000.0,d)!!,estimate(1000.0,d)!!)
        val before = CapacityStats(d,rows)
        assertNull(before.health(null))
        assertEquals(27000.0 / 3,before.fullMah(98)!!,0.001)
        val after = CapacityStats(DesignCapacity(6000,true),rows)
        assertEquals(1,after.count)
        assertEquals("100.0%",after.health(null))
    }

    @Test fun halfReportedBatteryPromptsAndRecoversWithoutAnotherCharge() {
        val d = DesignCapacity(2500)
        assertFalse(d.suspicious(3250.0))
        assertTrue(d.suspicious(3250.01))
        val rows = listOf(estimate(4980.0,d)!!,2400.0)
        val half = CapacityStats(d,rows)
        assertEquals("请核对电池容量",half.prompt)
        assertNull(half.health(null))
        assertNull(half.fullMah(null))
        assertEquals("96%",half.health(96))
        assertEquals(2400.0,half.average!!,0.0)
        val corrected = DesignCapacity(5000,true)
        assertEquals("99.6%",CapacityStats(corrected,rows.take(1)).health(null))
        // 2400 is also within 30–115% of 5000, so both count when present.
        assertEquals("73.8%",CapacityStats(corrected,rows).health(null))
        assertNull(estimate(4980.0,DesignCapacity(2500,true)))
        assertNull(charge(4980.0).finish(true,d).estimatedCapacity)
    }
}
