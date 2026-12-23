package dev.voltlog.s25

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // for the words in the resources
@org.robolectric.annotation.Config(sdk = [37])
class ChargeNamesTest {
    @Before @After fun reset() { BrandCharging.learned = emptyMap() }
    private val odd = ChargerSignal(1,"5","true","1","50")
    private fun live(s: ChargerSignal, ms: Long = 20000, kind: Int = 1) = Session(0,kind,50,null,ms,ms,51,null,null,true,null,
        span=ms,signals=SignalSpans.encode(listOf(SignalSpan(s,ms))))
    private fun teach(s: ChargerSignal, name: String) { BrandCharging.learned += s.key to Taught(name,1) }

    @Test fun asksOnceForAnUnknownType() {
        assertEquals(odd,BrandCharging.question("samsung",live(odd),true))
        assertNull(BrandCharging.question("samsung",live(odd),false))
        assertNull(BrandCharging.question("samsung",live(odd,9999),true))
        assertNull(BrandCharging.question("samsung",live(odd).copy(closed=true),true))
        teach(odd,"超级快速充电器 3.0")
        assertNull(BrandCharging.question("samsung",live(odd),true))
        assertEquals("超级快速充电器 3.0 已连接",modeTitle(live(odd),"samsung"))
        assertEquals("超级快速充电器 3.0",recordTitle(live(odd).copy(closed=true),"samsung"))
        // charge_type moving does not ask again; another type does
        assertNull(BrandCharging.question("samsung",live(odd.copy(type="3")),true))
        assertNotNull(BrandCharging.question("samsung",live(odd.copy(charger="6")),true))
    }
    @Test fun decliningKeepsTheNeutralName() {
        teach(odd,"")
        assertNull(BrandCharging.question("samsung",live(odd),true))
        assertEquals("有线充电",modeTitle(live(odd),"samsung"))
    }
    @Test fun measuredTypesNeverAskAndCannotBeRenamed() {
        for (s in listOf(ChargerSignal(1,"4","true","1","38"),ChargerSignal(1,"3","true","1","38"),
            ChargerSignal(1,"1","true","1","6"),ChargerSignal(1,"2","true","1","41"),ChargerSignal(2,"0","false","1","4"))) {
            assertNull(BrandCharging.question("samsung",live(s),true))
            assertNull(BrandCharging.question("samsung",live(s.copy(type="3")),true))
            val before = modeTitle(live(s),"samsung")
            teach(s,"别的名字")
            assertEquals(before,modeTitle(live(s),"samsung"))
        }
    }
    @Test fun wirelessHasItsOwnKeyAndChoices() {
        val w = odd.copy(plug=4)
        assertTrue(ChargerSignal.isWireless(w.key) && !ChargerSignal.isWireless(odd.key))
        teach(w,"快速无线充电")
        assertEquals("快速无线充电",modeTitle(live(w,kind=2),"samsung"))
        assertEquals("有线充电",modeTitle(live(odd),"samsung"))
        assertTrue(nameChoices("samsung",true).none { it in nameChoices("samsung",false) })
    }
    // Made-up field names: no other phone has been sampled yet.
    @Test fun otherBrandsUseOnlyTellingFields() {
        val standard = mapOf("plugged" to "1","max_charging_current" to "3000000","max_charging_voltage" to "5000000",
            "charge_counter" to "3200000","android.os.extra.CHARGING_STATUS" to "1","invalid_charger" to "0","level" to "50")
        assertNull(vendorFields(standard))
        assertNull(vendorFields(standard + ("quick_charge_type" to "0")))
        assertEquals("quick_charge_type:3",vendorFields(standard + ("quick_charge_type" to "3") + ("charge_watts" to "66")))
        val plain = ChargerSignal.of(1,standard)!!
        assertFalse(plain.identifiable)
        assertNull(BrandCharging.question("xiaomi",live(plain),true))
        assertEquals("有线充电",modeTitle(live(plain),"xiaomi"))
        val s = ChargerSignal.of(1,standard + ("quick_charge_type" to "3"))!!
        assertEquals(s,BrandCharging.question("xiaomi",live(s),true))
        teach(s,"超级快充")
        assertEquals("超级快充",recordTitle(live(s),"xiaomi"))
        assertNull(ChargerSignal.of(1,mapOf("charger_type" to "4","fast_x" to "1"))!!.vendor)
    }
    @Test fun basicComputerUsbKeepsCustomNamesButNeverAsks() {
        val usb = ChargerSignal.of(2,mapOf("charger_type" to "0"))!!
        val s = live(usb)
        assertNull(BrandCharging.question("Other",s,true))
        assertEquals("USB 已连接",modeTitle(s,"Other"))
        assertEquals("USB",recordTitle(s.copy(closed=true),"Other"))
        val wall = usb.copy(plug=1)
        assertEquals(wall,BrandCharging.question("Other",live(wall),true))
        assertEquals(usb,BrandCharging.question("Other",s.copy(mode=Mode.FAST),true))
        val fast = ChargerSignal.of(2,mapOf("quick_charge_type" to "2"))!!
        assertEquals(fast,BrandCharging.question("Other",live(fast),true))
        teach(usb,"自定义名称")
        assertEquals("自定义名称",modeTitle(s,"Other"))
        assertEquals("自定义名称",recordTitle(s.copy(closed=true),"Other"))
    }

    @Test fun restlessVendorFieldIsDropped() {
        val t = SignalTracker("xiaomi"); var last: ChargerSignal? = null
        for (i in 0 until 20) last = t.observe(i*3000L,ChargerSignal(1,null,null,null,null,"fast_x:$i"))
        assertEquals(ChargerSignal(1,null,null,null,null),last)
    }
    @Test fun oldAndNewRowsDecode() {
        assertEquals(ChargerSignal(1,"4","true","1","38"),SignalSpans.decode("1/4/true/1/38=9").single().signal)
        val v = ChargerSignal(1,null,null,null,null,"a_fast:1,b_quick:x")
        assertEquals(v,SignalSpans.decode(SignalSpans.encode(listOf(SignalSpan(v,5)))).single().signal)
    }
    @Test fun namesAreTidied() {
        assertEquals("超级 快充",cleanName("  超级 \n 快充 "))
        assertEquals("",cleanName("   "))
        assertEquals(MAX_NAME,cleanName("长".repeat(MAX_NAME + 10)).length)
    }
}
