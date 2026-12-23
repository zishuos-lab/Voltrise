package dev.voltlog.s25

import org.junit.Assert.*
import org.junit.Test

// Rules added in 1.3.1. Field values come from a Galaxy S25 Ultra on Android 17 / One UI 9.
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // for the words in the resources
@org.robolectric.annotation.Config(sdk = [37])
class ChargeRulesTest {
    private val fast45 = ChargerSignal(1,"4","true","1","38")
    private val fast25 = ChargerSignal(1,"3","true","1","38")
    private val fast = ChargerSignal(1,"1","true","1","6")
    private val fast12 = ChargerSignal(1,"2","true","1","41")
    private val pc = ChargerSignal(2,"0","false","1","4")
    private fun SignalSpans.text(vararg v: Pair<ChargerSignal,Long>) = encode(v.map { SignalSpan(it.first,it.second) })

    private fun row(start: Long, end: Long, kind: Int, a: Int, b: Int, signals: String? = if (kind == 0) null else "") =
        Session(start,kind,a,null,end,end,b,null,null,false,null,span=end-start,closed=true,signals=signals)
    private fun charge(start: Long, end: Long, a: Int, b: Int, s: ChargerSignal) =
        row(start,end,1,a,b,SignalSpans.text(s to end-start))
    private fun mergedAfter(gap: Long, a: ChargerSignal, b: ChargerSignal, drop: Int = 0) = mergeRecords(listOf(
        charge(600000+gap,1200000+gap,60-drop,70,b), row(600000,600000+gap,0,60,60-drop), charge(0,600000,50,60,a)))

    // ---- names
    @Test fun everyTableRowUsesThePhonesOwnWords() {
        val expected = mapOf(fast45 to "超级快速充电器 2.0",fast25 to "超级快速充电器",fast to "快速充电器",fast12 to "快速充电器",pc to "USB",pc.copy(plug=1) to "普通充电")
        for ((s,name) in expected) {
            val v = charge(0,600000,50,60,s)
            assertEquals(name,modeTitle(v,"samsung"))
            assertEquals(name,recordTitle(v,"SAMSUNG"))
            assertFalse(modeChanged(v,"samsung"))
            assertEquals(if (s == pc) (if (v.closed) "USB" else "USB 已连接") else "有线充电",modeTitle(v,"xiaomi"))
        }
    }
    // Verbatim from the battery page of One UI 9, including the odd word order of the second one.
    @Test fun pluggedInShowsTheSettingsPageLine() {
        val expected = mapOf(fast45 to "超级快速充电器 2.0 已连接",fast25 to "已连接超级快速充电器",
            fast to "快速充电器已连接",fast12 to "快速充电器已连接",pc to "USB 已连接",pc.copy(plug=1) to "充电器已连接")
        for ((s,line) in expected) {
            val v = charge(0,600000,50,60,s).copy(closed=false)
            assertEquals(line,modeTitle(v,"samsung"))
            assertEquals(line,recordTitle(v,"samsung"))
            assertEquals(if (s == pc) (if (v.closed) "USB" else "USB 已连接") else "有线充电",modeTitle(v,"xiaomi"))
        }
    }
    @Test fun unknownTypesStayNeutralEvenAtHighPower() {
        val odd = ChargerSignal(1,"9","true","1","99")
        val strong = Evidence(Mode.SUPER2,Basis.LIMIT,45.0)
        val v = charge(0,600000,50,60,odd).copy(mode=strong.mode,basis=strong.basis,evidenceWatts=45.0)
        assertEquals("有线充电",modeTitle(v,"samsung"))
        assertEquals("有线充电",modeTitle(v.copy(basis=Basis.BROADCAST),"samsung"))
        assertEquals("无线充电",modeTitle(v.copy(kind=2,signals=SignalSpans.text(fast45.copy(plug=4) to 5L)),"samsung"))
        assertEquals("有线充电",modeTitle(v.copy(signals=SignalSpans.text(ChargerSignal(1,null,null,null,null) to 5L)),"samsung"))
    }
    @Test fun oldRecordsKeepTheirNames() {
        val v = row(0,600000,1,50,60,null)
        assertEquals("快充",recordTitle(v.copy(mode=Mode.SUPER2,basis=Basis.LIMIT),"samsung"))
        assertEquals("普通充电",recordTitle(v.copy(mode=Mode.NORMAL,basis=Basis.BROADCAST),"samsung"))
        assertEquals("未充电",recordTitle(row(0,5,0,50,50),"samsung"))
    }
    @Test fun typeSettlesBeforeItIsNamed() {
        for ((first,then) in listOf(pc.copy(plug=1,online="3") to fast, fast12 to fast45)) {
            val t = SignalTracker("samsung")
            assertNull(t.observe(1000,first))
            assertTrue(t.pending)
            assertNull(t.observe(2000,then))
            assertNull(t.observe(4999,then))
            assertEquals(then,t.observe(5000,then))
            assertFalse(t.pending)
        }
    }
    @Test fun typeChangeWhileChargingUpdatesAndReplugResets() {
        val t = SignalTracker("samsung",fast45)
        assertEquals(fast45,t.observe(0,fast45))
        assertEquals(fast45,t.observe(3000,fast12))
        assertEquals(fast45,t.observe(4000,fast45))
        assertEquals(fast45,t.observe(5000,fast12))
        assertEquals(fast12,t.observe(8000,fast12))
        assertNull(t.observe(9000,null))
        assertNull(t.observe(10000,fast12))
    }
    @Test fun chargeTypeAloneDoesNotLoseTheName() {
        val t = SignalTracker("samsung",fast25)
        assertEquals(fast25,t.observe(0,fast25.copy(type="3")))
        assertEquals(fast25,t.observe(60000,fast25.copy(type="3")))
        val u = SignalTracker("samsung")
        u.observe(0,fast25.copy(type="3")); u.observe(3000,fast25.copy(type="3"))
        u.observe(6000,fast25)
        assertEquals(fast25,u.observe(9000,fast25))
    }

    private fun measure(sec: Long, s: ChargerSignal?) = Measure(Point(sec*1000,50,2000.0,30.0,4000,1,null,null),
        sec*1000,true,Evidence(),true,1,s)
    @Test fun fourToTwoWithoutUnplugging() {
        var v = Session.start(measure(0,null))
        assertEquals("正在识别",modeTitle(v,"samsung"))
        v = v.advance(measure(3,fast45)).advance(measure(63,fast45)).advance(measure(66,fast12)).advance(measure(86,fast12))
        assertEquals("快速充电器已连接",modeTitle(v,"samsung"))
        assertEquals("超级快速充电器 2.0",recordTitle(v,"samsung"))
        assertTrue(modeChanged(v,"samsung"))
        assertEquals(listOf(SignalSpan(fast45,66000),SignalSpan(fast12,20000)),v.spans)
        v = v.advance(measure(90,null),boundary=true).finish(false)
        assertEquals(v.span,v.spans.sumOf { it.ms })
    }
    @Test fun unpluggedBeforeItSettled() {
        val v = Session.start(measure(0,null)).advance(measure(1,null),boundary=true).finish(false)
        assertEquals("",v.signals)
        assertEquals("有线充电",recordTitle(v,"samsung"))
    }
    @Test fun spansSurviveStorageAndStayBounded() {
        val partial = ChargerSignal(8,null,"x/=;y",null,"4")
        assertEquals(listOf(SignalSpan(partial.copy(hv="xy"),7)),SignalSpans.decode(SignalSpans.text(partial to 7L)))
        assertTrue(SignalSpans.decode(null).isEmpty() && SignalSpans.decode("bad;1/2=3;/=").isEmpty())
        var text = ""
        for (i in 0 until 5000) text = SignalSpans.advance(text,if (i % 2 == 0) fast45 else fast12,1000)
        val all = SignalSpans.decode(text)
        assertTrue(all.size <= 48)
        assertEquals(5000000L,all.sumOf { it.ms })
        assertEquals(fast45,all.first().signal)
        assertEquals(fast12,all.last().signal)
    }

    // ---- merging
    @Test fun twoSecondDropJoinsEvenIfTheTierChanged() {
        assertEquals(1,mergedAfter(2000,fast45,fast45).size)
        val v = mergedAfter(2000,fast45,fast).single()
        assertEquals("快速充电器",modeTitle(v,"samsung"))
        assertTrue(modeChanged(v,"samsung"))
        assertEquals(1200000L,v.span)
        assertEquals(3,mergedAfter(2000,fast45,pc).size)  // AC to USB is a known difference
        assertEquals(3,mergedAfter(2000,fast45,fast45,1).size) // the level moved
    }
    @Test fun fiveSecondsNeedTheSameCharger() {
        assertEquals(1,mergedAfter(5000,fast45,fast45).size)
        assertEquals(3,mergedAfter(5000,fast45,fast).size)
        assertEquals(1,mergedAfter(10000,fast45,fast45).size)
        val none = ChargerSignal(1,null,null,null,null)
        assertEquals(3,mergedAfter(5000,none,none).size)
        assertEquals(1,mergedAfter(3000,none,none).size)
    }
    @Test fun longerGapsAlwaysSplit() {
        assertEquals(3,mergedAfter(10001,fast45,fast45).size)
        assertEquals(3,mergedAfter(20000,fast45,fast).size)
    }
    @Test fun wiredAndWirelessNeverJoin() {
        val rows = mergedAfter(2000,fast45,fast45).single()
        assertEquals(1,rows.kind)
        assertEquals(3,mergeRecords(listOf(row(602000,900000,2,60,62),row(600000,602000,0,60,60),
            charge(0,600000,50,60,fast45))).size)
    }
    // The real case: several chargers tried in a row must stay separate records.
    @Test fun tryingSeveralChargersKeepsEachOne() {
        val rows = listOf(charge(0,180000,50,52,fast45),row(180000,210000,0,52,52),
            charge(210000,230000,52,52,fast25),row(230000,250000,0,52,52),charge(250000,900000,52,60,pc))
        val merged = mergeRecords(rows.reversed())
        assertEquals(listOf("USB","超级快速充电器","超级快速充电器 2.0"),merged.filter { it.kind != 0 }.map { recordTitle(it,"samsung") })
        assertEquals(rows.reversed(),merged)
    }
    @Test fun joinedRowWaitsForTheNewType() {
        val a = charge(0,600000,50,60,fast45); val gap = row(600000,602000,0,60,60)
        val open = row(602000,603000,1,60,60,"").copy(closed=false)
        assertEquals("正在识别",modeTitle(mergeRecords(listOf(open,gap,a)).single(),"samsung"))
    }

    // ---- time estimate
    private class Run(val system: Long? = null, val level: Int = 70) {
        val f = PowerForecast(); var t = 0L
        fun feed(seconds: Int, ma: (Int) -> Double): List<Forecast> = (0 until seconds/3).map { i ->
            f.update(t,true,true,level,85,ma(i),5000.0,system?.minus(t)).also { t += 3000 }
        }
    }
    @Test fun briefReversalKeepsCountingDown() {
        for (system in listOf(null,7200000L)) {
            val r = Run(system)
            val before = r.feed(60) { 2000.0 }.last().remaining!!
            val dip = r.feed(9) { -900.0 }
            assertTrue(dip.all { it.remaining != null && !it.slow && !it.weak })
            assertTrue(dip.last().remaining!! < before)
            assertTrue(r.feed(60) { 2000.0 }.all { it.remaining != null })
        }
    }
    @Test fun usbLikeAlternationStillGivesATime() {
        val r = Run(9000000L)
        r.feed(30) { 400.0 }
        assertTrue(r.feed(600) { i -> if (i % 3 == 2) -250.0 else 500.0 }.all { it.remaining != null })
    }
    @Test fun alternationAroundZeroGetsAnAnswer() {
        for (system in listOf(null,9000000L)) for (size in listOf(200.0,600.0,1000.0)) {
            val out = Run(system).feed(900) { i -> if (i % 2 == 0) size else -size }
            assertTrue("$system $size",out.drop(40).all { it.weak || it.slow })
            assertTrue(out.drop(40).count { it.weak } > 200)
        }
    }
    @Test fun lastingDrainWarnsAndRecovers() {
        val r = Run(7200000L)
        r.feed(60) { 1500.0 }
        val drain = r.feed(90) { -500.0 }
        assertTrue(drain.last().slow && drain.last().remaining == null)
        val at = drain.indexOfFirst { it.slow } * 3
        assertTrue("$at",at in 27..45)
        assertTrue(r.feed(60) { 1500.0 }.last().remaining != null)
    }
    @Test fun fastChargerIsNotCalledWeakAfterABadFirstReading() {
        val out = Run().feed(60) { i -> if (i == 0) -400.0 else 4000.0 }
        assertTrue(out.none { it.weak || it.slow })
        assertNotNull(out[6].remaining)
    }
    @Test fun trickleAtTheEndUsesTheSystemTime() {
        val out = Run(1200000L,98).feed(120) { 30.0 }
        assertTrue(out.drop(5).all { it.remaining != null })
    }
    @Test fun changedLoadSwitchesWithoutABlank() {
        val r = Run()
        val slow = r.feed(60) { 500.0 }.last().remaining!!
        val out = r.feed(60) { 3000.0 }
        assertTrue(out.all { it.remaining != null })
        assertTrue(out.last().remaining!! < slow/3)
    }

    @Test fun statusHoldsTenSeconds() {
        val s = Steady("a")
        assertEquals("a",s.update(0,"b")); assertEquals("a",s.update(6000,"b"))
        assertEquals("a",s.update(8000,"a")); assertEquals("a",s.update(9000,"b"))
        assertEquals("a",s.update(18999,"b")); assertEquals("b",s.update(19000,"b"))
        assertEquals("c",s.update(19001,"c",true))
    }
}
