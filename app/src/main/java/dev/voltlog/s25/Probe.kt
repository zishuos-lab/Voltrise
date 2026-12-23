package dev.voltlog.s25

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager as BM
import android.os.Build
import android.os.SystemClock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

fun Double.f(decimals: Int = 1) = String.format(Locale.US, "%.${decimals}f", this)
fun stamp(t: Long, pattern: String = "HH:mm:ss"): String = DateTimeFormatter.ofPattern(pattern,Words.locale)
    .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(t))
fun duration(ms: Long): String {
    val minutes = ms / 60000
    return when {
        minutes < 1 -> tr(R.string.dur_s,ms / 1000)
        minutes < 60 -> tr(R.string.dur_min,minutes)
        else -> tr(R.string.dur_h_min,minutes / 60,minutes % 60)
    }
}
// The same with whole words, for the home page.
fun durationLong(ms: Long): String {
    val minutes = ms / 60000
    return when {
        minutes < 1 -> duration(ms)
        minutes < 60 -> tr(R.string.long_min,minutes)
        else -> tr(R.string.long_h_min,minutes / 60,minutes % 60)
    }
}
// Dates in the order the language uses.
fun dayStamp(t: Long): String = stamp(t,tr(R.string.pattern_day))
fun dayTime(t: Long): String = stamp(t,tr(R.string.pattern_short)) + "  " + stamp(t,"HH:mm")
// Home shows the tier in use now; history shows the one that lasted longest.
fun modeTitle(s: Session, brand: String = Build.MANUFACTURER) = BrandCharging.current(brand,s)
fun recordTitle(s: Session, brand: String = Build.MANUFACTURER) = BrandCharging.longest(brand,s)
fun modeChanged(s: Session, brand: String = Build.MANUFACTURER) = BrandCharging.changed(brand,s)

data class Raw(
    val time: Long, val mono: Long, val plugged: Int, val level: Int, val status: Int,
    val mv: Int?, val temp: Double?, val cycles: Int?, val current: Int?, val counter: Long?,
    val maxCurrent: Long?, val maxVoltage: Long?, val extras: Map<String,String>,
    val typedExtras: String, val reportedLevel: Int = level, val reportedScale: Int = 100,
    val originalCounter: Long? = counter, val originalVoltage: Double? = mv?.toDouble(),
    val counterUnit: CounterUnit = CounterUnit.UNKNOWN
) {
    val counterSource get() = originalCounter?.let { "$it ${counterUnit.label}" } ?: tr(R.string.unavailable)
    val reportedPercent get() = if (reportedScale == 100) "${level}%"
        else (reportedLevel * 100.0 / reportedScale).f(2) + "%"
    val kind get() = when {
        plugged == 0 -> 0
        plugged and BM.BATTERY_PLUGGED_WIRELESS != 0 -> 2
        else -> 1
    }
    val direction get() = when {
        status == BM.BATTERY_STATUS_CHARGING && plugged != 0 -> 1
        status == BM.BATTERY_STATUS_DISCHARGING && plugged == 0 -> -1
        else -> 0
    }
    val power get() = when (status) {
        BM.BATTERY_STATUS_CHARGING -> Power.CHARGING
        BM.BATTERY_STATUS_FULL -> Power.FULL
        BM.BATTERY_STATUS_NOT_CHARGING -> if (plugged != 0) Power.PAUSED else Power.IDLE
        BM.BATTERY_STATUS_DISCHARGING -> Power.IDLE
        else -> Power.UNKNOWN
    }
    val statusLabel get() = power.label
    val limit get() = Charger.negotiated(maxCurrent, maxVoltage)
    fun report(): String = listOf(
        "${Build.MODEL}  ·  Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}",
        tr(R.string.raw_firmware,Build.DISPLAY),
        "${stamp(time,"yyyy-MM-dd HH:mm:ss")}  ·  $reportedPercent  $statusLabel",
        "CURRENT_NOW = ${current ?: tr(R.string.unavailable)}",
        tr(R.string.raw_counter,counterSource,counter?.let { "$it µAh" } ?: tr(R.string.unavailable)),
        tr(R.string.raw_limit,limit?.f(2) ?: "—"),"","ACTION_BATTERY_CHANGED",typedExtras).joinToString("\n")
}
enum class Power(private val words: Int) {
    CHARGING(R.string.status_charging), FULL(R.string.status_full), PAUSED(R.string.status_paused), IDLE(R.string.not_charging), UNKNOWN(R.string.status_unknown);
    val label get() = tr(words)
}
data class Live(
    val raw: Raw, val session: Session, val ma: Double?, val watts: Double?,
    val eta: Eta, val soh: Int?, val sohOrigin: String?, val calibration: Calibration,
    val screen: Boolean, val charge: ChargePercent,
    val remainingMs: Long? = null, val targetMs: Long? = null, val slow: Boolean = false,
    // Steady versions for titles and labels. The power value itself stays live.
    val draining: Boolean = slow || (watts ?: 0.0) < 0, val status: Power = raw.power, val averageMs: Long = 0
)

val Live.statusText get() = when {
    raw.kind == 0 -> tr(R.string.not_charging)
    status == Power.FULL -> status.label // The phone runs on the cable then; a small drain is normal.
    draining -> tr(R.string.power_connected)
    else -> status.label
}

// The heading on the home page: the phone's own name for this charger, once it is known.
private val plainNames get() = setOf(tr(R.string.identifying),tr(R.string.wired_charging),tr(R.string.wireless_charging),tr(R.string.plain_charging),tr(R.string.not_charging))
val Live.heading get() = if (raw.kind != 0 && !draining && status == Power.CHARGING)
    modeTitle(session).takeUnless { it in plainNames } ?: statusText else statusText
// 0 when nothing goes into the battery, otherwise how strongly. Works without a power reading too.
val Live.flow get() = when {
    raw.kind == 0 || raw.level >= 100 || draining || raw.direction <= 0 -> 0f
    watts == null -> .5f
    else -> (.35 + .65 * (watts / 30).coerceIn(0.0,1.0)).toFloat()
}

class Probe(private val context: Context) {
    private val manager = requireNotNull(context.getSystemService(BM::class.java))
    fun sticky(): Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    private fun int(id: Int) = runCatching { manager.getIntProperty(id) }.getOrNull()?.takeUnless { it == Int.MIN_VALUE }
    fun health() = int(SOH_ID)?.takeIf { it in 1..110 }
    fun fullTime() = runCatching { manager.computeChargeTimeRemaining() }.getOrNull()?.takeIf { it in 1..604800000L }
    @Suppress("DEPRECATION")
    fun read(intent: Intent? = null): Raw? {
        val i = intent ?: sticky() ?: return null
        val now = System.currentTimeMillis()
        val mono = SystemClock.elapsedRealtime()
        val scale = i.getIntExtra(BM.EXTRA_SCALE,100)
        val level = i.getIntExtra(BM.EXTRA_LEVEL,-1)
        val whole = wholePercent(level,scale) ?: return null
        val bundle = i.extras
        val extras = sortedMapOf<String,String>()
        val detail = buildString {
            for (k in bundle?.keySet().orEmpty().sorted()) {
                val v = runCatching { bundle?.get(k) }.getOrElse { it.javaClass.simpleName }
                val raw = if (v != null && v.javaClass.isArray)
                    (0 until java.lang.reflect.Array.getLength(v)).joinToString(", ", "[", "]") {
                        java.lang.reflect.Array.get(v,it)?.toString() ?: "null"
                    } else v?.toString() ?: "null"
                extras[k] = raw
                appendLine("$k = $raw  [${v?.javaClass?.simpleName ?: "null"}]")
            }
        }.trimEnd()
        val original = int(BM.BATTERY_PROPERTY_CHARGE_COUNTER)?.toLong()?.takeUnless { it == 0L }
            ?: extras["charge_counter"]?.toLongOrNull()
        val charge = normalizeCounter(original,whole)
        val voltage = extras[BM.EXTRA_VOLTAGE]?.toDoubleOrNull()
        return Raw(now,mono,i.getIntExtra(BM.EXTRA_PLUGGED,0),whole,
            i.getIntExtra(BM.EXTRA_STATUS, 1),
            millivolts(voltage),
            i.getIntExtra(BM.EXTRA_TEMPERATURE,Int.MIN_VALUE).takeIf { it in -400..1000 }?.div(10.0),
            i.getIntExtra(BM.EXTRA_CYCLE_COUNT, -1).takeIf { it >= 0 },
            int(BM.BATTERY_PROPERTY_CURRENT_NOW),
            charge?.uah,
            extras["max_charging_current"]?.toLongOrNull(),extras["max_charging_voltage"]?.toLongOrNull(),
            extras, detail,level,scale,original,voltage,charge?.unit ?: CounterUnit.UNKNOWN)
    }
    fun properties(revealSerial: Boolean = false): String {
        val ids = listOf("CHARGE_COUNTER","CURRENT_NOW","CURRENT_AVERAGE","CAPACITY",
            "ENERGY_COUNTER","STATUS","MANUFACTURING_DATE","FIRST_USAGE_DATE","CHARGING_POLICY",
            "STATE_OF_HEALTH","SERIAL_NUMBER","PART_STATUS") +
            if (Build.VERSION.SDK_INT >= 37)
                listOf("MANUFACTURER","MODEL_NAME","VOLTAGE_MIN_DESIGN") else emptyList()
        fun value(block: () -> Any?): String = runCatching {
            when (val raw = block()) {
                Int.MIN_VALUE, Long.MIN_VALUE -> tr(R.string.raw_unsupported,raw)
                null -> "null"
                else -> raw?.toString() ?: "null"
            }
        }.getOrElse { it.javaClass.simpleName }
        return buildString {
            ids.forEachIndexed { index, label ->
                val id = index + 1
                val text = when (id) {
                    5, 7, 8 -> value { manager.getLongProperty(id) }
                    13, 14 -> if (Build.VERSION.SDK_INT >= 37) value { manager.getStringProperty(id) }
                        else "API < 37"
                    11 -> if (!revealSerial) tr(R.string.hidden) else if (Build.VERSION.SDK_INT >= 35)
                        value { manager.getStringProperty(id) } else "API < 35"
                    else -> value { manager.getIntProperty(id) }
                }
                appendLine("$id  $label = $text")
            }
            appendLine("isCharging = " + value { manager.isCharging })
            append("computeChargeTimeRemaining (ms) = " + value { manager.computeChargeTimeRemaining() })
        }
    }
}

// The ongoing notification. A full battery comes first: a weak port is no problem then.
val Live.noticeText get() = when {
    raw.kind != 0 && status == Power.FULL -> status.label
    slow -> tr(R.string.too_slow)
    raw.kind != 0 && draining -> tr(R.string.draining)
    else -> statusText
}

// Second line of the notification after plugging in. The first one is the charger.
val Live.plugText get() = listOfNotNull("${raw.level}%",
    if (status == Power.FULL) status.label else watts?.takeIf { it > 0 }?.let(::powerText)).joinToString(" · ")
