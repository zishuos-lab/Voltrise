package dev.voltlog.s25

import org.junit.Test
import org.junit.Assert.*

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // for the words in the resources
@org.robolectric.annotation.Config(sdk = [37])
class UpdateTest {
    @Test fun wattsKeepTheirDirection() {
        assertEquals("耗电 1.64 W",powerText(power(-400.0,4100)))
        assertEquals("充入 1.64 W",powerText(power(400.0,4100)))
        assertEquals("0.00 W",powerText(0.0))
        assertEquals("正在了解",powerText(null))
    }

    @Test fun negativeMustPersistAndMissingDataResetsTimer() {
        val f = PowerForecast()
        fun at(t:Long, ma:Double? = -400.0) = f.update(t,true,true,70,85,ma,5000.0,2313000)
        assertFalse(at(0).slow)
        assertFalse(at(29999).slow)
        assertEquals(Forecast(slow=true),at(30000))
        assertFalse(at(31000,null).slow)
        assertFalse(at(32000).slow)
        assertFalse(at(300000).slow)
        assertFalse(at(330000,2000.0).slow)
        assertFalse(f.update(400000,false,false,70,85,-400.0,5000.0,null).slow)
    }

    @Test fun weakChargerDoesNotReverseCalibratedSensor() {
        for (sign in listOf(1,-1)) {
            val learner = ReadingRecognizer(Calibration(Scale.MICRO,8*sign,8*sign,true))
            val f = PowerForecast()
            var result = Forecast()
            repeat(16) {
                val raw = -400000*sign
                val ma = learner.update(Reading(it*3000L,70,raw,null,4000.0,true)).ma
                assertEquals(-400.0,ma!!,0.001)
                result = f.update(it*3000L,true,true,67,85,ma,5000.0,2000000)
            }
            assertTrue(result.slow)
        }
    }
    @Test fun oneBriefDipDoesNotWarn() {
        val f=PowerForecast()
        listOf(2000.0,-500.0,2000.0,1800.0,1700.0).forEachIndexed { i, ma ->
            assertFalse(f.update(3000L*i,true,true,60,85,ma,5000.0,null).slow)
        }
    }

    @Test fun systemTimelineAndChangingLoad() {
        val f=PowerForecast()
        fun at(t:Long, ms:Long?)=f.update(t,true,true,70,85,168.0,5000.0,ms)
        assertNull(at(0,12240000).remaining)
        assertNull(at(3000,12237000).target)
        val v=at(6000,12234000)
        assertEquals(12234000L,v.remaining)
        assertEquals(6117000L,v.target)
        val smooth=at(9000,11300000)
        assertTrue(smooth.remaining!! in 11300001L..12233999L)
        // 1.3.1: a sudden change no longer blanks the estimate. The old one keeps counting
        // down until the new one has held.
        assertEquals(smooth.remaining!!-3000,at(12000,3000000).remaining)
        at(15000,2997000)
        assertTrue(at(18000,2994000).remaining!! < 3000000)
    }

    @Test fun currentOnlyAndAllGoalsStayBounded() {
        val f=PowerForecast()
        for (i in 0..2) {
            val v=f.update(3000L*i,true,true,70,85,2000.0,5000.0,null)
            if (i<2) assertNull(v.target) else assertEquals(v.remaining!!/2,v.target)
        }
        for (level in 0..99) for (goal in level+1..100) {
            val t=targetTime(level,goal,2313000)!!
            assertTrue(t in 1L..2313000L)
            if (goal==100) assertEquals(2313000L,t)
        }
    }

    @Test fun onlyConfirmedTuplesOverridePower() {
        val usb=mapOf("charger_type" to "0","hv_charger" to "false","charge_type" to "1","online" to "4")
        val reading=Charger.detect(false,45.0,null,15.0,usb,brand="Samsung")
        assertEquals(Evidence(Mode.NORMAL,Basis.BROADCAST),reading)
        assertEquals(Mode.NORMAL,Charger.best(Evidence(Mode.SUPER2,Basis.CELL),reading,200000).mode)
        for ((v,mode) in listOf("3" to Mode.SUPER,"4" to Mode.SUPER2)) {
            val fields=usb+mapOf("charger_type" to v,"hv_charger" to "true","online" to "38")
            assertEquals(mode,BrandCharging.exact("samsung",false,fields))
            assertNull(BrandCharging.exact("samsung",false,fields+("online" to "39")))
        }
        for (key in usb.keys) assertNull(BrandCharging.exact("samsung",false,usb-key))
        assertNull(BrandCharging.exact("other",false,usb))
        assertNull(BrandCharging.exact("samsung",true,usb))
        assertEquals("快充",BrandCharging.legacy("samsung",1,Mode.SUPER2,Basis.LIMIT))
        assertEquals("无线充电",BrandCharging.legacy("samsung",2,Mode.WIRELESS_FAST,Basis.CELL))
    }

    private fun row(start:Long, end:Long, kind:Int, a:Int, b:Int)=
        Session(start,kind,a,null,end,end,b,null,null,false,null,span=end-start,closed=true)

    @Test fun mergeBriefUnplugWithoutChangingDatabaseObjects() {
        val a=row(0,600000,1,50,60)
        val b=row(600000,603000,0,60,60)
        val c=row(603000,1203000,1,60,70)
        val input=listOf(c,b,a)
        val merged=mergeRecords(input).single()
        assertEquals(1200000L,merged.span)
        assertEquals(50,merged.initial)
        assertEquals(70,merged.level)
        assertEquals(0L,merged.start)
        assertEquals(1203000L,merged.last)
        assertEquals(60,input.last().level)
        assertEquals(3,input.size)
    }
    @Test fun keepRealChangesGapsAndInterruptions() {
        val a=row(0,600000,0,50,45)
        val b=row(600000,610000,1,45,45)
        val c=row(610000,900000,0,45,40)
        assertEquals(0,mergeRecords(listOf(c,b,a)).single().kind)
        // 1.3.1: a charge longer than 10 s is always a record of its own.
        for (r in listOf(b.copy(level=46),b.copy(interrupted=true),
            b.copy(span=10001),b.copy(start=600001))) {
            assertEquals(3,mergeRecords(listOf(c,r,a)).size)
        }
        assertEquals(b,mergeRecords(listOf(b)).single())
    }
    @Test fun initialBlipAndRapidReconnect() {
        val a=row(0,10000,1,45,45)
        val b=row(10000,900000,0,45,40)
        val c=row(900000,910000,1,40,40)
        val d=row(910000,1500000,0,40,38)
        val rows=mergeRecords(listOf(d,c,b,a))
        assertEquals(listOf(a),rows.drop(1))
        val merged=rows.first()
        assertEquals(0,merged.kind)
        assertEquals(1480000L,merged.span)
        assertEquals(38,merged.level)
    }
}
