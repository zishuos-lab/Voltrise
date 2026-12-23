package dev.voltlog.s25

import kotlin.math.*
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class) // for the words in the resources
@org.robolectric.annotation.Config(sdk = [37])
class VirtualDeviceTest {
    enum class Meter { MICRO, MILLI, NONE, STUCK, OFFSET }
    enum class Amps { MICRO, MILLI, NONE, ZERO, HALF }
    enum class Volts { V, MV, UV, SERIES }
    enum class Cadence { LIVE, BATCH, NOISE }
    enum class Use { BOTH, STRONG, USB, FULL, NIGHT }
    data class Device(val meter: Meter, val amps: Amps, val sign: Int, val volts: Volts,
        val mah: Int, val cadence: Cadence, val use: Use, val load: Double = 1.0)
    private fun matrix() = sequence {
        for (q in Meter.entries) for (a in Amps.entries) for (sign in listOf(1,-1))
            for (v in Volts.entries) for (n in listOf(3000,5000,7500,10100,20000))
                for (c in Cadence.entries) for (s in Use.entries) yield(Device(q,a,sign,v,n,c,s))
        val random = Random(161)
        repeat(600) {
            yield(Device(Meter.entries.random(random),Amps.entries.random(random),
                if (random.nextBoolean()) 1 else -1,Volts.entries.random(random),random.nextInt(3000,20001),
                Cadence.entries.random(random),Use.entries.random(random),random.nextDouble(.7,1.12)))
        }
    }
    private data class Summary(var total: Int = 0,val times: MutableList<Int> = mutableListOf())
    @Test fun everyPublishedPowerMatchesGroundTruth() {
        val byType = sortedMapOf<String,Summary>()
        val errors = mutableListOf<String>()
        val random = Random(20261221)
        var units = 0
        var ticks = 0
        var shown = 0
        var averages = 0
        var bad = 0
        var delayed = 0
        var missed = 0
        val missing = sortedMapOf<String,Int>()
        for (d in matrix()) {
            units++
            val reader = ReadingRecognizer()
            val start = when (d.use) { Use.FULL -> 96.0; Use.NIGHT -> 9.0; else -> 50.0 }
            var charge = start * d.mah / 100
            var held = charge
            var first: Int? = null
            var hadCurrent = false
            var hadCharge = false
            var hadDrain = false
            val noisy = d.cadence == Cadence.NOISE
            for (t in 0..1800 step 10) {
                ticks++
                val plugged = when (d.use) { Use.BOTH -> t >= 600; Use.NIGHT -> false; else -> true }
                val full = charge >= d.mah
                val rate = when (d.use) {
                    Use.BOTH -> if (plugged) .60 else -.40
                    Use.STRONG,Use.FULL -> .60
                    Use.USB -> -.16
                    Use.NIGHT -> -.012
                }
                val ma = if (full) 0.0 else d.mah * rate * d.load
                val volts = if (d.volts == Volts.SERIES) 8.0 else 4.0
                val trueW = ma * volts / 1000
                if (d.cadence != Cadence.BATCH || t%120 == 0) held = charge
                val uah = (held * 1000).roundToLong() + if (noisy) random.nextInt(-8,9) else 0
                val q = when (d.meter) {
                    Meter.NONE -> null
                    Meter.STUCK -> (d.mah*start*10).roundToLong()
                    Meter.OFFSET -> uah - 25_000_000L
                    Meter.MILLI -> (uah/1000.0).roundToLong()
                    Meter.MICRO -> uah
                }
                val sensed = ma * d.sign * if (noisy) random.nextDouble(.985,1.015) else 1.0
                val current = when (d.amps) {
                    Amps.MICRO -> (sensed*1000).roundToInt()
                    Amps.MILLI -> sensed.roundToInt()
                    Amps.NONE -> null
                    Amps.ZERO -> 0
                    Amps.HALF -> (sensed*500).roundToInt()
                }
                val v = when (d.volts) { Volts.V -> volts; Volts.UV -> volts*1e6; else -> volts*1000 }
                val level = (100*charge/d.mah).roundToInt()
                val result = reader.update(Reading(t*1000L,level,current,q,v,plugged,full,d.mah))
                val w = result.watts
                if (w != null) {
                    shown++
                    if (result.averaged) {
                        averages++
                        assertTrue(result.averageMs >= 60000)
                    } else hadCurrent = true
                    if (first == null) first = t
                    if (w > 0) hadCharge = true else hadDrain = true
                    val wrongSign = w*trueW <= 0
                    val wrongSize = abs(w-trueW) > abs(trueW)*.20
                    if (wrongSign || wrongSize) {
                        // A two-minute batch can straddle the unplug/plug transition.
                        if (!wrongSign && result.averaged && d.cadence == Cadence.BATCH &&
                            d.use == Use.BOTH && t in 600..720) delayed++
                        else {
                            bad++
                            if (errors.size < 30) errors += "$d t=$t expected=$trueW observed=$w $result"
                        }
                    }
                }
                charge = (charge + ma*10/3600).coerceIn(0.0,d.mah.toDouble())
            }
            val realMeter = d.meter == Meter.MICRO || d.meter == Meter.MILLI
            val realCurrent = d.amps == Amps.MICRO || d.amps == Amps.MILLI
            val enough = (d.meter == Meter.OFFSET && d.use in listOf(Use.STRONG,Use.USB)) ||
                (realMeter && d.use != Use.FULL) ||
                (realCurrent && d.use in listOf(Use.BOTH,Use.STRONG,Use.USB))
            if (enough && (first == null || (d.use == Use.BOTH && (!hadCharge || !hadDrain)))) {
                missed++
                if (errors.size < 30) errors += "no usable reading $d: ${reader.state}"
            }
            if (first == null) {
                val reason = when {
                    d.meter in listOf(Meter.NONE,Meter.STUCK) && d.amps in listOf(Amps.NONE,Amps.ZERO) -> "NO_SENSORS"
                    d.meter in listOf(Meter.NONE,Meter.STUCK) && d.amps == Amps.HALF -> "NO_CELL_PROOF"
                    d.use == Use.FULL -> "FULL"
                    d.use == Use.NIGHT -> "NIGHT"
                    else -> "SHORT_WINDOW"
                }
                missing[reason] = missing.getOrDefault(reason,0)+1
            }
            if (realMeter && (realCurrent || d.amps == Amps.HALF) && d.use == Use.STRONG)
                assertTrue("$d",hadCurrent)
            for (key in listOf("ALL","use=${d.use}","meter=${d.meter}","amps=${d.amps}",
                "cadence=${d.cadence}","group=${d.meter}-${d.amps}-${d.cadence}-${d.use}")) {
                val stat = byType.getOrPut(key) { Summary() }
                stat.total++
                first?.let { stat.times.add(it) }
            }
        }
        println("unresolved=$missing")
        println("devices=$units ticks=$ticks shown=$shown averages=$averages wrong=$bad delayed=$delayed missed=$missed")
        for ((key,stat) in byType) {
            val times = stat.times.sorted()
            println("$key ${times.size}/${stat.total} seconds=${times.firstOrNull()}/${times.getOrNull(times.size/2)}/${times.lastOrNull()}")
        }
        assertEquals(errors.joinToString("\n"),0,bad+missed)
        assertEquals(15600,units)
    }

    @Test fun changesUnitsInBothDirectionsWithoutPublishingTheWrongValue() {
        val reader = ReadingRecognizer()
        for (i in 0..48) {
            val micro = i < 15 || i >= 32
            val q = 2500L + i*5
            val r = reader.update(Reading(i*10000L,50+i/10,if (micro) 1800000 else 1800,
                if (micro) q*1000 else q,if (micro) 4000000.0 else 4.0,true,false,5000))
            r.watts?.let { assertEquals(7.2,it,.01) }
            if (i in listOf(14,31,48)) {
                assertEquals(1800.0,r.ma!!,.01)
                assertEquals(if (micro) Scale.MICRO else Scale.MILLI,r.profile.inferred)
            }
        }
    }
}
