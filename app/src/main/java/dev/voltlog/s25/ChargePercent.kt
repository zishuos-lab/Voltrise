package dev.voltlog.s25

import kotlin.math.abs

// Keep fractional readings below the next whole point out of the alert logic.
// Integer arithmetic also avoids an edge case at an exact threshold such as 85%.
fun wholePercent(level: Int, scale: Int): Int? =
    if (scale > 0 && level in 0..scale) (level * 100L / scale).toInt() else null

enum class LevelSource(private val words: Int, val estimated: Boolean = false) {
    RATIO(R.string.source_ratio),
    COUNTER(R.string.source_counter,true),
    INTEGRAL(R.string.source_integral,true),
    WHOLE(R.string.source_whole);
    val label get() = tr(words)
}

data class ChargePercent(val percent: Double, val source: LevelSource, val capacity: Double? = null) {
    val text get() = percent.f(2) + "%"
}

/**
 * Estimate movement inside one system percentage step, not an absolute SOC
 * from charge_counter / design capacity. The fuel gauge and UI may have
 * different zero points. Keep estimates out of notifications that trigger alerts,
 * health calculations, session boundaries and persistent records.
 */
class PercentTracker {
    private var anchor: Long? = null
    private var prior: Long? = null
    private var lastTime = -1L
    private var lastLevel = -1
    private var lastSession = -1L
    private var lastMa: Double? = null
    private var integral = 0.0
    private var counterMoved = false

    fun update(level: Int, mono: Long, session: Long, counter: Long?, trustedMa: Double?,
               capacity: Double?, numerator: Int?, scale: Int?, full: Boolean,
               design: DesignCapacity = DesignCapacity(), counterWasMah: Boolean = false,
               grain: Long = 0): ChargePercent {
        val integer = ChargePercent(level.toDouble(),LevelSource.WHOLE)
        val precise = if (scale != null && scale > 0 && scale != 100 && numerator != null && numerator in 0..scale)
            ChargePercent(100.0 * numerator / scale,LevelSource.RATIO) else null
        val dt = mono - lastTime
        val ma = trustedMa?.takeIf { it.isFinite() && abs(it) <= 15500 }
        val previousMa = lastMa
        val old = prior
        val delta = if (counter != null && old != null) counter - old else null
        // Coarse counters may repeat for minutes, then move by 15 mAh in one tick.
        val allowance = maxOf(if (counterWasMah) 20_000.0 else 2_000.0, grain * 1.25)
        val reset = lastLevel != level || session != lastSession || dt !in 0L..180000L ||
            full || precise != null || capacity == null || capacity !in design.range ||
            (delta != null && abs(delta) > allowance + dt * 4.5)
        lastLevel = level
        lastSession = session
        lastTime = mono
        prior = counter
        lastMa = ma
        if (reset) {
            anchor = counter
            counterMoved = false
            integral = 0.0
            return precise ?: integer
        }
        // A calibration may become available while the integer reading stays
        // constant. Only integrate consecutive verified pairs, never bridge a gap.
        if (ma != null && previousMa != null) {
            integral += (ma + previousMa) * 0.5 * dt / 3_600_000
        } else integral = 0.0
        if (counter == null || old == null) {
            anchor = counter
            counterMoved = false
        }
        if (delta != null && delta != 0L) counterMoved = true
        val start = anchor
        val change: Double
        val source: LevelSource
        if (start != null && counter != null && counterMoved) {
            change = (counter - start) / 1000.0
            source = LevelSource.COUNTER
        } else if (abs(integral) > 0) {
            change = integral
            source = LevelSource.INTEGRAL
        } else return integer
        val portion = 100 * change / capacity
        // Do not extend a stale integer indefinitely or predict a full battery.
        if (!portion.isFinite() || abs(portion) >= 1.5 || abs(portion) < 0.005) return integer
        val value = level + portion.coerceIn(-0.99,0.99)
        if (value !in 0.0..100.0) return integer
        return ChargePercent(value,source,capacity)
    }
}
