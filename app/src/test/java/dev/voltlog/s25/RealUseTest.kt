package dev.voltlog.s25
import kotlin.math.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

// VirtualDeviceTest covers every reporting style at a constant load. This one covers a few
// styles with the load people really cause: screen on and off, bursts, taper and a weak charger.
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // for the words in the resources
@org.robolectric.annotation.Config(sdk = [37])
class RealUseTest {
    class Tally(val name: String) { var n=0; var shown=0; var direct=0; var wrongDir=0; var wrongUnit=0; var absent=0; var hides=0
        val first=mutableListOf<Int>(); var never=0; var devices=0; var longest=0; val bad=mutableListOf<String>()
        fun print() { val f=first.sorted()
            println("REAL $name devices=$devices shown=${100*shown/max(n,1)}% direct=${100*direct/max(n,1)}% wrongDir=$wrongDir wrongUnit=$wrongUnit hides/device=${"%.1f".format(hides.toDouble()/devices)} longestHiddenMin=${longest/60} absentLabel=${"%.1f".format(100.0*absent/max(n,1))}% firstMin(min/med/max)=${f.firstOrNull()?.div(60)}/${f.getOrNull(f.size/2)?.div(60)}/${f.lastOrNull()?.div(60)} never=$never"); bad.take(3).forEach { println("   BAD $it") } } }
    // Varying load: screen on/off, bursts, and the extra draw while the app itself wakes to read.
    fun run(t: Tally, seed: Int, start: Calibration, qUnit: Int, aUnit: Int, sign: Int, mah: Int, design: Int?, startPct: Double,
            plugAt: (Int)->Int, hours: Int, half: Boolean=false, unsigned: Boolean=false, batch: Int=0, wake: Double=120.0) {
        val r=Random(seed); val rec=ReadingRecognizer(start); t.devices++
        var q=mah*startPct/100; var held=q; var screen=true; var flip=60+r.nextInt(400); var base=600.0; var burst=0
        var next=0; var first=-1; var hid=0; var was=false
        for (s in 0 until hours*3600) {
            if (s>=flip) { screen=!screen; flip=s+if (screen) 30+r.nextInt(500) else 60+r.nextInt(1500) }
            if (screen) { if (r.nextInt(8)==0) base=300+700*exp(r.nextDouble(-1.0,1.0)) } else { base=14.0; if (burst<=0 && r.nextInt(25)==0) burst=1+r.nextInt(4) }
            var load=base; if (!screen && burst>0) { load+=r.nextDouble(100.0,500.0); burst-- }
            val sampling = s>=next
            if (sampling && !screen) load+=wake
            val input=plugAt(s); val pct=100*q/mah
            var i=-load
            if (input>0) { val lim=if (pct>80) input*max(.02,(100-pct)/20) else input.toDouble(); i=if (input<1000) input-load else lim*r.nextDouble(.97,1.03) }
            val full=input>0 && q>=mah*.9995
            if (full) i=0.0
            if (batch==0 || s%batch==0) held=q
            if (sampling) {
                next=s+if (screen) 3 else 30
                val raw=(i*sign*(if (half) .5 else 1.0)*(if (aUnit==1000) 1000 else 1)).roundToInt().let { if (unsigned) abs(it) else it }
                val c=if (qUnit==0) null else if (qUnit==1000) (held*10).roundToLong()*100 else held.roundToLong()
                val v=rec.update(Reading(s*1000L,pct.roundToInt().coerceIn(1,100),if (aUnit==0) null else raw,c,4000.0,input>0,full,design))
                if (!full && abs(i)>1) {
                    t.n++; val x=v.ma ?: v.averageMa
                    if (x!=null) { t.shown++; if (first<0) first=s; was=true; hid=0
                        if (v.ma!=null) { t.direct++; if (x*i<0) { t.wrongDir++; t.bad+="dir seed=$seed s=$s true=$i got=$x ${v.profile}" }
                            else if (x/i !in .7..1.4 && abs(x-i)>3) { t.wrongUnit++; t.bad+="size seed=$seed s=$s true=$i got=$x ${v.profile}" } }
                    } else { if (was) { t.hides++; was=false }; hid+=if (screen) 3 else 30; if (first>=0) t.longest=max(t.longest,hid)
                        if (v.profile.withoutPower>=900_000) t.absent++ }
                }
            }
            q=(q+i/3600).coerceIn(0.0,mah.toDouble())
        }
        if (first<0) t.never++ else t.first+=first
    }
    @Test fun realUse() {
        val day={ s:Int -> if (s in 18000..25200) 4200 else 0 }          // 5 h on battery, then a charger
        val old=Calibration(Scale.MICRO,8,8,true)
        val sets=listOf<(Tally,Int)->Unit>(
            { t,i -> run(t,i,old,1000,1000,1,5000,5000,80.0,day,8) },
            { t,i -> run(t,i,Calibration(),1000,1000,1,5000,5000,80.0,day,8) },
            { t,i -> run(t,i,Calibration(),1000,1000,-1,5000,5000,80.0,day,8) },
            { t,i -> run(t,i,Calibration(),1,1,1,10100,10100,60.0,{500},4,batch=60) },
            { t,i -> run(t,i,Calibration(),1,1,1,10100,10100,80.0,day,8,batch=60) },
            { t,i -> run(t,i,Calibration(),1000,1,1,5000,5000,80.0,day,8) },
            { t,i -> run(t,i,Calibration(),0,1000,-1,5000,5000,80.0,day,8) },
            { t,i -> run(t,i,Calibration(),1000,1000,1,5000,5000,80.0,day,8,half=true) },
            { t,i -> run(t,i,Calibration(),1000,1000,1,5000,null,80.0,day,8) },
            { t,i -> run(t,i,Calibration(),1000,1000,1,5000,5000,20.0,{4200},2) },
            { t,i -> run(t,i,Calibration(),1000,1000,1,5000,5000,80.0,day,8,wake=0.0) },
            { t,i -> run(t,i,Calibration(),1000,1000,1,5000,5000,80.0,day,8,unsigned=true) },
            { t,i -> run(t,i,Calibration(),0,1000,1,5000,5000,20.0,{4200},2) })
        val names=listOf("S25 already calibrated","new phone uA/uAh +","new phone uA/uAh -","Honor tablet on PC","Honor tablet day","uAh counter mA current",
            "no counter uA","half current","no design capacity","first use on charger","new phone, no wake draw","always positive current","no counter, on charger")
        // Share of readings that must show a power value. Without a charge counter learning takes hours.
        val least=listOf(99,97,97,90,93,97,55,93,97,93,97,93,85)
        assertEquals(sets.size,names.size); assertEquals(sets.size,least.size)
        sets.forEachIndexed { k,f -> val t=Tally(names[k]); repeat(40) { f(t,1000*k+it) }; t.print()
            assertEquals(t.name + t.bad.take(5).joinToString("\n","\n"),0,t.wrongDir+t.wrongUnit)
            assertEquals(t.name,0,t.never)
            assertEquals("${t.name}: a live current is never called missing",0,t.absent)
            assertTrue("${t.name}: shown ${100*t.shown/t.n}%",100.0*t.shown/t.n >= least[k])
            if (k == 0) assertEquals("a calibrated phone never hides its power",0,t.hides)
        }
    }
}
