package dev.voltlog.s25

const val SETTLE_MS = 3_000L
private const val MAX_SPANS = 48

// What the phone itself reports about the connected charger. Missing extras stay null.
data class ChargerSignal(val plug: Int, val charger: String?, val hv: String?, val type: String?, val online: String?,
                         // Other brands: their own charging fields as "name:value,...". Unused on Samsung.
                         val vendor: String? = null) {
    val complete get() = (charger != null && hv != null && online != null) || vendor != null
    // Without any of these, two chargers look the same and a learned name could be wrong.
    val identifiable get() = charger != null || vendor != null
    fun sameCharger(o: ChargerSignal) = plug == o.plug && charger == o.charger && hv == o.hv &&
        online == o.online && vendor == o.vendor
    // charge_type can move during one charge, so it is not part of what the user names.
    val key get() = listOf(plug.toString(),charger,hv,online,vendor).joinToString("/") { it.orEmpty() }
    companion object {
        fun isWireless(key: String) = ((key.substringBefore('/').toIntOrNull() ?: 0) and
            android.os.BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0
        fun of(plug: Int, fields: Map<String,String>) = if (plug == 0) null else ChargerSignal(plug,
            fields["charger_type"],fields["hv_charger"],fields["charge_type"],fields["online"],
            if (fields["charger_type"] == null) vendorFields(fields) else null)
    }
}

private val vendorKey = Regex("charg|fast|quick|turbo|flash|vooc|dash|hvdcp",RegexOption.IGNORE_CASE)
// Readings that change all the time, and standard fields that say nothing about the charger.
private val notAType = Regex("current|volt|watt|power|counter|time|temp|cycle|level|count|remain|capacity|" +
    "invalid_charger|android\\.os|^hv_charger$|^charge_type$",RegexOption.IGNORE_CASE)
private val shortValue = Regex("true|false|\\d{1,3}|[A-Za-z][A-Za-z0-9_ .+-]{0,23}")
private val nothing = setOf("0","false","none","unknown","null")

internal fun vendorFields(fields: Map<String,String>): String? {
    val found = fields.filter { (k,v) -> vendorKey.containsMatchIn(k) && !notAType.containsMatchIn(k) &&
        shortValue.matches(v) }.toSortedMap()
    // All zero means the phone has such fields but says nothing about this charger.
    if (found.values.all { it.lowercase() in nothing }) return null
    return clean(found.entries.joinToString(",") { "${it.key}:${it.value}" },120)
}
private fun clean(v: String?, max: Int = 16) = v?.filterNot { it in "/=;" }?.take(max).orEmpty()

// Consecutive stretches of one charge, oldest first. The last one is the current tier.
data class SignalSpan(val signal: ChargerSignal, val ms: Long)

object SignalSpans {
    fun encode(spans: List<SignalSpan>) = spans.joinToString(";") { (s,ms) ->
        (listOf(s.plug.toString(),clean(s.charger),clean(s.hv),clean(s.type),clean(s.online)) +
            listOfNotNull(s.vendor?.let { clean(it,120) })).joinToString("/") + "=$ms"
    }
    fun decode(text: String?): List<SignalSpan> = text.orEmpty().split(';').mapNotNull { part ->
        val ms = part.substringAfter('=',"").toLongOrNull() ?: return@mapNotNull null
        val v = part.substringBefore('=').split('/')
        val plug = v.firstOrNull()?.toIntOrNull()
        if (v.size !in 5..6 || plug == null) return@mapNotNull null
        fun field(i: Int) = v[i].ifEmpty { null }
        SignalSpan(ChargerSignal(plug,field(1),field(2),field(3),field(4),
            v.getOrNull(5)?.ifEmpty { null }),ms)
    }
    // dt belongs to the tier that was active until now; the first tier also owns the detection time.
    fun advance(text: String?, next: ChargerSignal?, dt: Long): String {
        val spans = decode(text).toMutableList()
        if (spans.isEmpty()) {
            if (next != null) spans.add(SignalSpan(next,dt))
        } else {
            spans[spans.lastIndex] = spans.last().let { it.copy(ms = it.ms + dt) }
            if (next != null && next != spans.last().signal) spans.add(SignalSpan(next,0))
        }
        // A port that renegotiates for hours must not grow the row forever. Fold an inner
        // stretch into an earlier one of the same tier; keep the first and the current one.
        while (spans.size > MAX_SPANS) {
            val i = (1 until spans.lastIndex).lastOrNull { n -> spans.take(n).any { it.signal == spans[n].signal } } ?: break
            val into = spans.take(i).indexOfFirst { it.signal == spans[i].signal }
            spans[into] = spans[into].copy(ms = spans[into].ms + spans[i].ms)
            spans.removeAt(i)
        }
        return encode(spans)
    }
}

// Right after plugging in the type jumps (0 to 1, 2 to 4). Accept it after it has held still.
class SignalTracker(private val brand: String, private var settled: ChargerSignal? = null) {
    private var candidate: ChargerSignal? = settled
    private var since = 0L
    private var lastVendor: String? = settled?.vendor
    private var vendorMoves = 0
    val pending get() = candidate != settled
    fun observe(now: Long, raw: ChargerSignal?): ChargerSignal? {
        // An unknown brand may publish a value that never holds still. Stop using it then,
        // otherwise the type would never settle.
        if (raw?.vendor != null && raw.vendor != lastVendor) {
            if (lastVendor != null) vendorMoves++
            lastVendor = raw.vendor
        }
        val next = if (vendorMoves >= 6) raw?.copy(vendor = null) else raw
        if (next == null) { candidate = null; settled = null; return null }
        val old = settled
        // Only charge_type moved: same charger, so a known name must not fall back to a generic one.
        val same = old != null && (next == old || (next.sameCharger(old) &&
            BrandCharging.named(brand,old) != null && BrandCharging.named(brand,next) == null))
        if (same) { candidate = old; return old }
        if (next != candidate) { candidate = next; since = now }
        if (now - since >= SETTLE_MS) settled = candidate
        return settled
    }
}

// Shows a new value only after it has held for a while. Plugging in or out bypasses it.
class Steady<T>(private var shown: T, private val hold: Long = 10_000L) {
    private var candidate = shown
    private var since = 0L
    fun update(now: Long, next: T, immediate: Boolean = false): T {
        if (immediate || next == shown) { shown = next; candidate = next; return shown }
        if (next != candidate) { candidate = next; since = now }
        if (now - since >= hold) shown = next
        return shown
    }
}
