package dev.voltlog.s25

import kotlin.math.abs
import kotlin.math.roundToLong

val SLOW_CHARGE get() = tr(R.string.slow_charge)
val WEAK_CHARGE get() = tr(R.string.weak_charge)

// What can be said about the time left. The words are made where they are shown.
enum class Eta { FULL, SLOW, PAUSED, WEAK, UNKNOWN, LEFT }
val Live.etaText get() = when (eta) {
    Eta.FULL -> tr(R.string.battery_full)
    Eta.SLOW -> SLOW_CHARGE
    Eta.PAUSED -> tr(R.string.charge_paused)
    Eta.WEAK -> WEAK_CHARGE
    Eta.UNKNOWN -> tr(R.string.estimating)
    Eta.LEFT -> remainingMs?.let { if (raw.kind != 0) tr(R.string.full_in,duration(it)) else tr(R.string.lasts,duration(it)) } ?: tr(R.string.estimating)
}
val Live.etaHome: String get() {
    val left = remainingMs?.takeIf { eta == Eta.LEFT }
    return when {
        status == Power.FULL && raw.plugged != 0 -> tr(R.string.unplug_now)
        left == null -> etaText
        raw.kind != 0 -> tr(R.string.full_in,durationLong(left))
        else -> tr(R.string.lasts_home,durationLong(left))
    }
}

fun powerText(w: Double?): String = when {
    w == null || !w.isFinite() -> tr(R.string.measuring)
    w == 0.0 -> "0.00 W"
    w > 0 -> tr(R.string.power_in,w.f(2))
    else -> tr(R.string.power_out,(-w).f(2))
}

data class Forecast(val remaining: Long? = null, val target: Long? = null, val slow: Boolean = false,
    val weak: Boolean = false)

fun targetTime(level: Int, goal: Int, full: Long): Long? {
    if (level !in 0..99 || goal !in (level+1)..100 || full !in 1..604800000L) return null
    return (full * (goal-level) / (100-level)).coerceIn(1L, full)
}

// One timeline per power connection. Use elapsed time, not the number of broadcasts.
class PowerForecast {
    private companion object {
        const val PATIENCE = 30_000L // a dip or a flat stretch must last this long to count
        const val RECOVER = 9_000L
    }
    private var last = -1L
    private var mean: Double? = null   // about 12 s, drives the estimate
    private var trend: Double? = null  // about 30 s, decides whether the battery moves at all
    private var negativeSince: Long? = null
    private var weakSince: Long? = null
    private var goodSince: Long? = null
    private var direction = 0

    private var shown: Double? = null  // the timeline on screen, counting down
    private var ready = false
    private var samples = 0
    private var firstAt = 0L
    private var stableFrom = 0L
    private var rival: Double? = null  // a clearly different estimate that has to prove itself
    private var rivalFrom = 0L
    private var rivalCount = 0
    private var disputeFrom: Long? = null

    private fun clear() {
        shown = null; ready = false; samples = 0
        rival = null; disputeFrom = null
    }
    private fun far(a: Double, b: Double) = abs(a - b) > maxOf(60000.0, b * .35)

    fun update(now: Long, plugged: Boolean, charging: Boolean, level: Int, goal: Int?,
               ma: Double?, capacity: Double?, systemMs: Long?): Forecast {
        val dt = now - last
        val gap = last < 0 || dt !in 0..180000
        last = now
        val sign = if (plugged) 1 else -1
        val current = ma?.takeIf { it.isFinite() }
        if (gap || current == null || direction != sign) {
            mean = null; trend = null
            negativeSince = null; weakSince = null; goodSince = null
        }
        if (gap || direction != sign) clear()
        direction = sign
        if (current != null) {
            fun blend(old: Double?, tau: Double) =
                old?.let { it + (1 - kotlin.math.exp(-dt.coerceAtLeast(0) / tau)) * (current - it) } ?: current
            mean = blend(mean,12000.0)
            trend = blend(trend,30000.0)
        }
        val avg = mean
        val system = systemMs?.takeIf { charging && it in 1..604800000L }
        if (capacity == null) {
            clear()
            val remaining = system?.takeIf { plugged && level < 100 }
            return Forecast(remaining, if (remaining != null && goal != null) targetTime(level,goal,remaining) else null)
        }
        // The last percent is slow by design, so trust the system there.
        val floor = if (!plugged) 35.0 else if (system != null && level >= 95) 1.0 else 50.0
        val drift = trend
        if (drift != null) {
            if (drift * sign >= floor) {
                val since = goodSince ?: now.also { goodSince = it }
                if (weakSince == null || now - since >= RECOVER) weakSince = null
            } else {
                goodSince = null
                if (weakSince == null) weakSince = now
            }
        }
        if (plugged && avg != null && avg < 0) {
            if (negativeSince == null) negativeSince = now
        } else negativeSince = null
        val flat = weakSince?.let { now - it >= PATIENCE } == true
        val slow = plugged && (negativeSince?.let { now - it >= PATIENCE } == true ||
            (flat && drift != null && drift <= -50))
        if (slow || flat || (plugged && (!charging || level >= 100))) {
            clear()
            return Forecast(slow = slow, weak = flat && !slow && plugged && charging && level < 100)
        }
        val candidate = when {
            avg != null && avg * sign <= 0 -> null
            system != null -> system.toDouble()
            avg == null || abs(avg) < floor -> null
            else -> capacity * (if (plugged) 100-level else level) * 36000.0 / abs(avg)
        }?.takeIf { it in 1.0..604800000.0 }
        val predicted = shown?.let { (it - dt).coerceAtLeast(1.0) }
        when {
            // A short dip. Keep counting down; "flat" above ends this if it lasts.
            candidate == null -> {
                if (!ready) clear() else shown = predicted
                rival = null
            }
            predicted == null -> {
                shown = candidate; samples = 1
                firstAt = now; stableFrom = now
            }
            !ready -> {
                if (far(candidate,predicted)) { shown = candidate; stableFrom = now; samples = 1 }
                else if (dt > 0) { shown = .78 * predicted + .22 * candidate; samples++ }
            }
            !far(candidate,predicted) -> {
                if (dt > 0) shown = .78 * predicted + .22 * candidate
                rival = null; disputeFrom = null
            }
            else -> dispute(now,dt,candidate,predicted)
        }
        if (shown != null && !ready)
            ready = (samples >= 3 && now - stableFrom >= 6000) || now - firstAt >= 15000
        if (!ready) return Forecast()
        val remaining = requireNotNull(shown).roundToLong()
        return Forecast(remaining, if (plugged && goal != null) targetTime(level, goal, remaining) else null)
    }

    // Do not go back to "estimating" when the load changes. Switch once the new value holds,
    // or after a while if it keeps jumping.
    private fun dispute(now: Long, dt: Long, candidate: Double, predicted: Double) {
        val from = disputeFrom ?: now.also { disputeFrom = it }
        val next = rival?.let { (it - dt).coerceAtLeast(1.0) }
        if (next == null || far(candidate,next)) {
            rival = candidate; rivalFrom = now; rivalCount = 1
        } else if (dt > 0) { rival = .78 * next + .22 * candidate; rivalCount++ }
        val accepted = (rivalCount >= 3 && now - rivalFrom >= 6000) || now - from >= PATIENCE
        shown = if (accepted) rival else predicted
        if (accepted) { rival = null; disputeFrom = null }
    }
}
