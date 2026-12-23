package dev.voltlog.s25

import kotlin.math.abs
import kotlin.math.roundToInt

enum class Scale(private val unit: String? = null) {
    AUTO, MICRO("µA"), MILLI("mA");
    val label get() = unit ?: tr(R.string.automatic)
}
enum class Polarity(private val words: Int) {
    AUTO(R.string.automatic), POS(R.string.sign_positive), NEG(R.string.sign_negative);
    val label get() = tr(words)
}
enum class CounterUnit(private val unit: String?, val multiplier: Long) {
    UNKNOWN(null,0), MICRO("µAh",1), MILLI("mAh",1000);
    val label get() = unit ?: tr(R.string.unconfirmed)
}
enum class VoltageUnit(private val unit: String? = null) {
    UNKNOWN, V("V"), MV("mV"), UV("µV");
    val label get() = unit ?: tr(R.string.unconfirmed)
}
enum class Availability(private val words: Int) {
    READY(R.string.detected), LEARNING(R.string.measuring), ABSENT(R.string.absent);
    val label get() = tr(words)
}

data class Calibration(
    val inferred: Scale = Scale.AUTO, val into: Int = 0, val out: Int = 0,
    val counterChecked: Boolean = false, val counterDirection: Polarity = Polarity.AUTO,
    val factor: Int = 1, val checks: Int = 0, val unit: CounterUnit = CounterUnit.UNKNOWN,
    val relative: Boolean = false, val rejected: Boolean = false, val reference: Int? = null,
    val grain: Long = 0, val observed: Long = 0, val voltage: VoltageUnit = VoltageUnit.UNKNOWN,
    val moving: Boolean = false, val withoutPower: Long = 0, val counterActive: Boolean = false
) {
    val both get() = abs(into) >= 3 && abs(out) >= 3 && into * out > 0
    val established get() = both || counterChecked
    fun direction(manual: Polarity) = when {
        manual != Polarity.AUTO -> manual
        both -> if (out > 0) Polarity.POS else Polarity.NEG
        counterDirection != Polarity.AUTO -> counterDirection
        abs(out) >= 2 -> if (out > 0) Polarity.POS else Polarity.NEG
        else -> Polarity.AUTO
    }
    fun convert(raw: Int?, scale: Scale, polarity: Polarity): Double? {
        if (raw == null || raw == 0 || polarity == Polarity.AUTO || scale == Scale.AUTO) return null
        val ma = raw.toDouble() / (if (scale == Scale.MICRO) 1000 else 1) * factor
        return (if (polarity == Polarity.POS) ma else -ma).takeIf { abs(it) <= 15500 }
    }
    fun availability(ok: Boolean, elapsed: Long = observed) = when {
        ok -> Availability.READY
        elapsed >= 900_000 -> Availability.ABSENT
        else -> Availability.LEARNING
    }
}

// The engine takes elapsed milliseconds and unmodified hardware values. No manufacturer,
// Android services, wall clock or CHARGING flag participates in recognition.
data class Reading(val time: Long, val level: Int, val current: Int?, val counter: Long?,
    val voltage: Double?, val plugged: Boolean, val full: Boolean = false, val capacity: Int? = null)

data class Recognized(val profile: Calibration, val ma: Double?, val uah: Long?, val mv: Int?,
    val averageMa: Double? = null, val averageMs: Long = 0) {
    val watts = (ma ?: averageMa)?.let { current -> mv?.let { current * it / 1_000_000 } }
    val averaged = ma == null && averageMa != null
}

data class CounterReading(val uah: Long, val unit: CounterUnit) {
    val wasMah get() = unit == CounterUnit.MILLI
}

fun normalizeCounter(value: Long?, level: Int): CounterReading? {
    if (value == null || level !in 1..100) return null
    // The reported integer level is rounded. A 20 Ah battery at 50.4% can
    // legitimately report more than 10 Ah while the display still says 50%.
    val lower = maxOf(1,level-1)
    val upper = minOf(100,level+1)
    val unit = when (value) {
        in 10L*lower..200L*upper -> CounterUnit.MILLI
        in 10000L*lower..200000L*upper -> CounterUnit.MICRO
        else -> return null
    }
    return CounterReading(value * unit.multiplier,unit).takeIf { it.uah in 1..25_000_000L }
}

fun voltageUnit(v: Double?) = when {
    v == null -> VoltageUnit.UNKNOWN
    v in 2.0..10.0 -> VoltageUnit.V
    v in 2000.0..10000.0 -> VoltageUnit.MV
    v in 2e6..1e7 -> VoltageUnit.UV
    else -> VoltageUnit.UNKNOWN
}

fun millivolts(v: Double?): Int? = when (voltageUnit(v)) {
    VoltageUnit.V -> (v!! * 1000).roundToInt()
    VoltageUnit.MV -> v!!.roundToInt()
    VoltageUnit.UV -> (v!! / 1000).roundToInt()
    else -> null
}

// A comparison spans two independent endpoints. Integrate by elapsed time, not by
// number of callbacks. A sign change, missing sample or disconnect starts a new span.
private class Window(val first: Reading) {
    private var integral = 0.0
    var longest = 0L
        private set
    private var complete = first.current != null && first.current != 0
    fun add(previous: Reading, now: Reading) {
        longest = maxOf(longest,now.time-previous.time)
        val a = previous.current ?: 0
        val b = now.current ?: 0
        if (a.toLong() * b <= 0) complete = false
        integral += (a.toDouble() + b) * .5 * (now.time - previous.time)
    }
    fun mean(now: Reading) = if (complete && now.time > first.time) integral / (now.time-first.time) else null
}

private data class Candidate(val unit: Scale, val direction: Polarity, val factor: Int)
private data class Rate(val ma: Double, val duration: Long)

// Keep the two sources separate: a percentage boundary and a counter jump
// covering the same time interval are not two independent confirmations.
private class Checks {
    private var previous: Candidate? = null
    private var count = 0
    fun add(next: Candidate): Int {
        count = if (previous == next) count+1 else 1
        previous = next
        return count
    }
    fun clear() { previous = null; count = 0 }
}

class ReadingRecognizer(initial: Calibration = Calibration()) {
    var state = initial
        private set
    private var last: Reading? = null
    private var levelStart: Reading? = null
    private var percent: Window? = null
    // A changing charge counter can be valid even when every current window
    // is interrupted by a sign flip. Never use this UI flag to calibrate current.
    private var counterAnchor: Reading? = null
    private var meter: Window? = null
    private var previousRate: Rate? = null
    private var lastMove = 0L
    private var average: Rate? = null
    private val meterChecks = Checks()
    private val percentChecks = Checks()
    private var suspect = false
    // The doubt comes only from a jump in size. A weak charger makes such jumps too, because
    // the current passes zero. A size that only fits the known unit then settles it.
    private var jumped = false
    private var tinyMicro = false
    private var pluggedChecked = false
    private var pendingCounter = CounterUnit.UNKNOWN
    private var counterVotes = 0
    private var relativeZero: Long? = null
    private var relativeVote = CounterUnit.UNKNOWN
    private var lastReferenceAt = -1L
    private val references = ArrayDeque<Int>()

    private fun resetWindows(now: Reading) {
        meter = null
        previousRate = null
        average = null
        lastMove = now.time
        percent = null
        levelStart = now
        meterChecks.clear()
        percentChecks.clear()
        relativeVote = CounterUnit.UNKNOWN
    }

    private fun resetCounter(unit: CounterUnit, relative: Boolean, rejected: Boolean = false) {
        counterAnchor = null
        state = state.copy(unit=unit,relative=relative,rejected=rejected,reference=null,moving=false,grain=0,counterActive=false)
        references.clear()
        relativeZero = null
        meter = null
        average = null
        previousRate = null
    }

    private fun counter(now: Reading): Long? {
        val raw = now.counter ?: return null
        val start = levelStart ?: now
        val change = now.level - start.level
        val origin = start.counter
        // Two disjoint changes can validate a relative meter. Allow a stalled
        // gauge a full three percentage points before declaring it unusable.
        val relativeEvidence = abs(change) >= 2 && origin != null && raw != origin &&
            (raw > origin) == (change > 0) && normalizeCounter(raw,now.level) == null
        if ((abs(change) >= 3 || relativeEvidence) && origin != null) {
            val difference = raw - origin
            if (difference == 0L || (difference > 0) != (change > 0)) {
                resetCounter(CounterUnit.UNKNOWN,false,true)
                relativeVote = CounterUnit.UNKNOWN
            } else {
                // A biased counter can only supply differences. Never interpret its offset
                // as remaining charge or divide it by the percentage.
                val perPoint = abs(difference.toDouble()/change)
                val deltaUnit = when (perPoint) {
                    in 5.0..300.0 -> CounterUnit.MILLI
                    in 5000.0..300000.0 -> CounterUnit.MICRO
                    else -> CounterUnit.UNKNOWN
                }
                if (deltaUnit != CounterUnit.UNKNOWN && deltaUnit == relativeVote &&
                    (state.rejected || state.unit != deltaUnit || (!state.relative && normalizeCounter(raw,now.level) == null)))
                    resetCounter(deltaUnit,true)
                relativeVote = deltaUnit
            }
            levelStart = now
        }
        if (origin == null) levelStart = now
        if (state.rejected) return null
        val absolute = normalizeCounter(raw,now.level)
        if (!state.relative) {
            // Delayed updates can trail the percentage by more than a point.
            val u = absolute?.unit ?: state.unit.takeIf {
                it != CounterUnit.UNKNOWN && state.moving && now.level > 0 &&
                    raw * it.multiplier in (10000L * maxOf(1,now.level-3))..(200000L * (now.level+3))
            } ?: return null
            counterVotes = if (pendingCounter == u) counterVotes+1 else 1
            pendingCounter = u
            if (u != state.unit && counterVotes >= 2) {
                if (state.unit == CounterUnit.UNKNOWN) state = state.copy(unit=u) else resetCounter(u,false)
            }
            if (u != state.unit && state.unit != CounterUnit.UNKNOWN) return null
        }
        // The first absolute sample can anchor a session but cannot authorize power.
        val unit = if (state.relative) state.unit else absolute?.unit ?: state.unit
        if (raw !in -100_000_000L..100_000_000L) return null
        // A relative sensor's zero is arbitrary. Center its range locally. It must
        // never appear as a remaining capacity or span a process restart.
        val converted = if (state.relative) {
            val zero = relativeZero ?: raw.also { relativeZero = it }
            12_500_000L + (raw-zero) * unit.multiplier
        } else raw * unit.multiplier
        return converted.takeIf { it in 1L..25_000_000L }
    }

    private fun observeCounterActivity(now: Reading, q: Long?, restart: Boolean) {
        if (state.moving || state.counterActive) return
        val start = counterAnchor
        if (restart || q == null || start == null || state.rejected) {
            counterAnchor = if (q == null) null else now.copy(counter=q)
            return
        }
        val elapsed = now.time - start.time
        val delta = q - requireNotNull(start.counter)
        if (elapsed < 30_000 || abs(delta) < 2_000) return
        counterAnchor = now.copy(counter=q)
        if (state.unit != CounterUnit.UNKNOWN && abs(delta) * 3600.0 / elapsed <= 15500 &&
            delta * (now.level - start.level) >= 0 && (now.plugged || delta < 0)) {
            state = state.copy(counterActive=true)
        }
    }

    private fun reference(now: Reading, q: Long) {
        if (state.relative || now.level < 20 ||
            (lastReferenceAt >= 0 && now.time-lastReferenceAt < 30_000)) return
        val estimate = (q / (10.0 * now.level)).roundToInt()
        if (estimate !in 1000..20000) return
        references.addLast(estimate)
        if (references.size > 9) references.removeFirst()
        lastReferenceAt = now.time
        if (references.size >= 3 && state.moving) {
            val sorted = references.sorted()
            val median = (sorted[(sorted.size-1)/2] + sorted[sorted.size/2])/2
            state = state.copy(reference=median)
        }
    }

    private fun compare(raw: Double?, rate: Double, now: Reading, fromCounter: Boolean, spacing: Long) {
        val checks = if (fromCounter) meterChecks else percentChecks
        if (raw == null || rate == 0.0 || abs(rate) > 15500) {
            checks.clear()
            return
        }
        // Reading the gauge wakes the device. Sparse samples of a light load are biased
        // and cannot tell a half-reported current from a full one.
        if (spacing > 10_000 && abs(rate) < (now.capacity ?: 5000) * .05) return
        val ratio = abs(raw / rate)
        val scale = when (ratio) {
            in 0.32..1.6 -> Scale.MILLI
            in 320.0..1600.0 -> Scale.MICRO
            else -> return
        }
        if (scale == Scale.MILLI && abs(raw) >= 20000) return
        val proportion = if (scale == Scale.MICRO) ratio / 1000 else ratio
        val design = now.capacity
        val full = state.reference
        val factor = when {
            proportion in .84..1.16 -> 1
            proportion in .44.. .56 && fromCounter && !state.relative && design != null &&
                full != null && full.toDouble()/design in .85..1.15 -> 2
            else -> {
                checks.clear()
                return
            }
        }
        val direction = if (raw * rate > 0) Polarity.POS else Polarity.NEG
        val proposal = Candidate(scale,direction,factor)
        val repeats = checks.add(proposal)
        // One odd interval is noise. Hide the value only when the same contradiction repeats.
        if (repeats >= 2 && state.established && (scale != state.inferred ||
                direction != state.direction(Polarity.AUTO) || factor != state.factor)) {
            suspect = true
            jumped = false
        }
        state = state.copy(checks=state.checks+1)
        val contradictsBoth = state.both && direction != state.direction(Polarity.AUTO)
        val changesFactor = state.established && factor != state.factor
        if (repeats < (if (changesFactor) 4 else if (factor == 2 || contradictsBoth) 3 else 2)) return
        val votes = if (direction == Polarity.POS) 3 else -3
        state = state.copy(inferred=scale,counterDirection=direction,counterChecked=true,factor=factor,
            into=if (rate > 0) votes else state.into.takeIf { it*votes > 0 } ?: 0,
            out=if (!now.plugged) votes else state.out.takeIf { it*votes > 0 } ?: 0)
        tinyMicro = scale == Scale.MICRO
        pluggedChecked = now.plugged
        suspect = false
    }

    private fun observeMeter(now: Reading, q: Long?, prev: Reading?) {
        if (q == null || now.full) {
            meter = null
            previousRate = null
            average = null
            return
        }
        val sample = now.copy(counter=q)
        val w = meter
        if (w == null || prev == null) {
            meter = Window(sample)
            lastMove = now.time
            return
        }
        w.add(prev,now)
        val elapsed = now.time-w.first.time
        val delta = q - requireNotNull(w.first.counter)
        val changed = now.counter != prev.counter
        if (!changed) return
        val spacing = now.time-lastMove
        lastMove = now.time
        val levelDelta = now.level - w.first.level
        if (elapsed <= 0 || abs(delta) > 60_000 + 4.5*elapsed ||
            (levelDelta != 0 && delta * levelDelta < 0)) {
            meter = Window(sample)
            previousRate = null
            average = null
            meterChecks.clear()
            return
        }
        // Coarse 1 mAh counters near standby alternate between 1 and 2 mAh.
        // Accumulate several steps instead of treating rounding as a load change.
        val minimum = if (state.unit == CounterUnit.MILLI && elapsed >= 120_000) 6000 else 2000
        val minTime = if ((previousRate?.duration ?: 0) >= 60_000) 10_000 else 30_000
        if (elapsed < minTime || abs(delta) < minimum) return
        val rate = delta * 3600.0 / elapsed
        meter = Window(sample)
        if (abs(rate) > 15500 || (!now.plugged && rate > 0)) {
            previousRate = null
            average = null
            return
        }
        val old = previousRate
        // Two consecutive, non-overlapping intervals. Do not carry an average
        // across a power transition or publish a partial first delayed jump.
        val tolerance = if (minimum == 6000 && old != null && old.duration >= 120_000)
            .75..1.33 else .86..1.14
        average = if (old != null && rate/old.ma in tolerance) {
            val duration = old.duration+elapsed
            Rate((old.ma*old.duration+rate*elapsed)/duration,duration)
        } else null
        previousRate = Rate(rate,elapsed)
        val grain = if (spacing >= 15_000) abs(delta).coerceAtMost(600_000L) else 0L
        state = state.copy(moving=true,grain=maxOf(state.grain,grain))
        compare(w.mean(now),rate,now,true,w.longest)
    }

    private fun observePercent(now: Reading, prev: Reading?) {
        if (prev == null || now.full || now.capacity == null) return
        val w = percent
        w?.add(prev,now)
        if (prev.level == now.level) return
        // Align on the first integer boundary; an arbitrary first fractional step is biased.
        if (w == null || (now.level-prev.level)*(prev.level-w.first.level) < 0) {
            percent = Window(now)
            return
        }
        val gain = now.level-w.first.level
        val elapsed = now.time-w.first.time
        if (abs(gain) < 2 || elapsed < 30_000) return
        if (state.rejected || meter == null || !state.moving || (state.relative && !state.established)) {
            val rate = now.capacity * gain * 36000.0 / elapsed
            if (now.plugged || rate < 0) compare(w.mean(now),rate,now,false,w.longest)
        }
        percent = Window(now)
    }

    fun update(now: Reading, manualScale: Scale = Scale.AUTO, manualDirection: Polarity = Polarity.AUTO): Recognized {
        val prev = last
        val dt = if (prev != null) now.time - prev.time else 0
        val gap = prev == null || dt !in 0..180000L
        val raw = now.current?.takeIf { it in -15500000..15500000 && it != 0 }
        val previous = prev?.current
        val flipped = previous != null && raw != null && previous.toLong()*raw < 0
        val step = if (previous != null && previous != 0 && raw != null) abs(raw.toDouble()/previous) else 1.0
        // A unit change multiplies the same load by about 1000. Screen-off and taper do not.
        val shift = step in 400.0..2500.0 || step in .0004.. .0025
        val reset = gap || prev.plugged != now.plugged || prev.full != now.full ||
            prev.capacity != now.capacity || flipped || shift
        if (reset) resetWindows(now)
        if (gap || prev.plugged != now.plugged) pluggedChecked = false
        if (shift) {
            if (!suspect) jumped = true
            suspect = true
            tinyMicro = false
        }
        state = state.copy(observed=(state.observed + if (gap) 0 else dt).coerceAtMost(900_000),
            voltage=voltageUnit(now.voltage))
        val q = counter(now)
        if (raw != null) {
            // Units cannot change while running without a jump, so one clear reading covers small ones.
            if (abs(raw) >= 20000) {
                tinyMicro = true
                if (jumped && state.inferred == Scale.MICRO) suspect = false
                jumped = false
            }
            if (abs(raw) >= 20000 && state.inferred != Scale.MICRO) {
                state = state.copy(inferred=Scale.MICRO,counterChecked=false)
                if (state.both) suspect = true
            } else if (state.inferred == Scale.AUTO && state.unit == CounterUnit.MILLI && abs(raw) in 30..15500) {
                state = state.copy(inferred=Scale.MILLI)
            }
            if (!now.plugged && dt >= 1000) {
                val vote = if (raw < 0) 1 else -1
                if (state.out * vote < 0) {
                    suspect = true
                    jumped = false
                }
                state = state.copy(out=(state.out + vote).coerceIn(-8,8))
            }
        }
        val prior = if (reset) null else prev
        observeMeter(now,q,prior)
        observeCounterActivity(now,q,gap || prev.plugged != now.plugged || prev.full != now.full)
        if (q != null) reference(now,q)
        observePercent(now,prior)
        last = now
        val scale = if (manualScale == Scale.AUTO) state.inferred else manualScale
        val direction = state.direction(manualDirection)
        val manual = manualScale != Scale.AUTO && manualDirection != Polarity.AUTO
        val ambiguous = raw != null && abs(raw) < 20000 && scale == Scale.MICRO && !tinyMicro
        val ma = state.convert(raw,scale,direction)?.takeIf {
            manual || (!suspect && !now.full && (state.established || manualScale != Scale.AUTO) &&
                (!ambiguous || manualScale != Scale.AUTO) && (now.plugged || it < 0) &&
                // Some gauges report size without a sign. Until both sides agree, a drain
                // while plugged in must be seen in the charge itself.
                (!now.plugged || it > 0 || state.both || pluggedChecked || manualDirection != Polarity.AUTO))
        }
        val avg = average?.takeIf { ma == null && !now.full && now.time-lastMove <= 120_000 &&
            (now.plugged || it.ma < 0) && it.duration >= 60000 }
        val mv = millivolts(now.voltage)
        val ready = (ma != null || avg != null) && mv != null
        state = state.copy(withoutPower=when {
            // A live but unverified current is still being learned, not missing.
            ready || raw != null -> 0L
            gap || now.full -> state.withoutPower
            else -> (state.withoutPower + dt).coerceAtMost(900_000)
        })
        return Recognized(state,ma,q,mv,avg?.ma,avg?.duration ?: 0)
    }
}
