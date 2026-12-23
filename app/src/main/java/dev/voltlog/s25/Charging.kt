package dev.voltlog.s25

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.roundToInt

const val LOCK_MS = 180_000L
const val SOH_ID = 10 // AOSP BatteryManager, not a public constant in SDK 37.

enum class Mode(private val words: Int, val rank: Int, val wireless: Boolean = false) {
    UNKNOWN(R.string.mode_unknown, -1), NORMAL(R.string.plain_charging, 0), FAST(R.string.fast_charger, 1),
    SUPER(R.string.super_charger, 2), SUPER2(R.string.super_charger_2, 3),
    WIRELESS(R.string.wireless_charging, 0, true), WIRELESS_FAST(R.string.mode_wireless_fast, 1, true);
    val label get() = tr(words)
}
enum class Basis(private val words: Int) {
    NONE(R.string.basis_none), CELL(R.string.basis_cell), DUMP(R.string.basis_dump),
    LIMIT(R.string.basis_limit), TEXT(R.string.basis_text), RULE(R.string.basis_rule), BROADCAST(R.string.basis_broadcast);
    val label get() = tr(words)
}
// Charger names this app knows, with the full line a Samsung phone shows while one is plugged in.
// Both follow Samsung's battery settings (com.samsung.android.lool) in every language.
// A name the user picked is saved as text, so it is looked up here again after a language change.
enum class Preset(val words: Int, val connected: Int? = null) {
    PLAIN(R.string.plain_charging,R.string.charger_connected), FAST(R.string.fast_charger,R.string.fast_charger_connected),
    SUPER(R.string.super_charger,R.string.super_charger_connected), SUPER2(R.string.super_charger_2,R.string.super_charger_2_connected),
    SUPER3(R.string.super_charger_3,R.string.super_charger_3_connected), PAD(R.string.pad,R.string.pad_connected),
    PAD_FAST(R.string.pad_fast,R.string.pad_fast_connected), PAD_SUPER(R.string.pad_super,R.string.pad_super_connected),
    AIR(R.string.wireless_charging), AIR_FAST(R.string.wireless_fast), QUICK(R.string.fast_charging), RAPID(R.string.super_fast_charging), FLASH(R.string.super_flash_charging);
    val label get() = tr(words)
    companion object {
        private val meaning: Map<String,Preset> by lazy { buildMap { for (p in Preset.entries) for (w in Words.everywhere(p.words)) putIfAbsent(w,p) } }
        fun of(name: String) = meaning[name]
        // SUPERVOOC and SuperCharge are brand names. Whoever typed one saw it on the phone, so it stays.
        fun shown(name: String) = of(name)?.takeUnless { (it == RAPID || it == FLASH) && name.all { c -> c.code < 128 } }?.label ?: name
    }
}
data class Evidence(val mode: Mode = Mode.UNKNOWN, val basis: Basis = Basis.NONE, val watts: Double? = null)
data class Rule(val key: String, val value: String, val mode: Mode)

// Only tuples observed together with a known mode may select a named tier.
object BrandCharging {
    // Names the user read off their own phone, by ChargerSignal.key. Compose state, so every
    // screen updates when one is added. An empty name means: do not ask about this type again.
    var learned by androidx.compose.runtime.mutableStateOf(emptyMap<String,Taught>())

    data class Signature(val charger: String, val hv: String, val type: String, val online: String)
    // Galaxy S25 Ultra, Android 17 / One UI 9, sampled 2026-12-20. To support another charger,
    // add one line: charger_type, hv_charger, charge_type, online, then the tier the phone showed.
    private val samsung = mapOf(
        Signature("4","true","1","38") to Mode.SUPER2, // measured with a third-party charger, FAST_45W
        Signature("3","true","1","38") to Mode.SUPER,  // measured, FAST_25W
        Signature("1","true","1","6") to Mode.FAST,    // measured, FAST
        // FAST_12V measured for two minutes on 2026-12-20, user confirmed the name.
        Signature("2","true","1","41") to Mode.FAST,
        Signature("0","false","1","4") to Mode.NORMAL  // measured on a PC USB port
    )
    // Never print a watt tier or a name from a power guess. These follow Samsung's battery
    // settings (com.samsung.android.lool, zh-rCN) without the "connected" part, for records.
    private val labels = mapOf("samsung" to mapOf(Mode.NORMAL to Preset.PLAIN,Mode.FAST to Preset.FAST,
        Mode.SUPER to Preset.SUPER,Mode.SUPER2 to Preset.SUPER2))
    // Plain charging reads differently on a USB port (checked on the phone, connected to a PC).
    private fun display(brand: String, name: String, plug: Int, closed: Boolean) = when {
        brand.equals("samsung",true) && Preset.of(name) == Preset.PLAIN && plug == android.os.BatteryManager.BATTERY_PLUGGED_USB ->
            if (closed) "USB" else tr(R.string.usb_connected)
        closed -> name
        brand.equals("samsung",true) -> Preset.of(name)?.connected?.let { tr(it) } ?: name
        else -> name
    }
    private fun label(brand: String, mode: Mode?) = labels[brand.lowercase()]?.get(mode)?.label
    fun exact(brand: String, wireless: Boolean, fields: Map<String,String>): Mode? {
        if (wireless || !brand.equals("samsung", true)) return null
        val key = Signature(fields["charger_type"] ?: return null, fields["hv_charger"] ?: return null,
            fields["charge_type"] ?: return null, fields["online"] ?: return null)
        return samsung[key]
    }
    fun named(brand: String, s: ChargerSignal): String? =
        measured(brand,s) ?: learned[s.key]?.name?.ifEmpty { null }?.let(Preset::shown)
    private fun measured(brand: String, s: ChargerSignal): String? = label(brand, exact(brand,
        ChargerSignal.isWireless(s.key), buildMap {
            s.charger?.let { put("charger_type",it) }; s.hv?.let { put("hv_charger",it) }
            s.type?.let { put("charge_type",it) }; s.online?.let { put("online",it) }
        }))
    // The type worth asking about: charging steadily, recognisable, and without any name yet.
    fun question(brand: String, s: Session, charging: Boolean): ChargerSignal? {
        val last = s.spans.lastOrNull() ?: return null
        val v = last.signal
        if (!charging || s.kind == 0 || s.closed || last.ms < 10_000 || !v.identifiable || v.key in learned) return null
        // A charger we know, reporting another charge_type for a moment, is not a new one.
        val known = brand.equals("samsung",true) && samsung.keys.any {
            it.charger == v.charger && it.hv == v.hv && it.online == v.online }
        return v.takeIf { !known && name(brand,s,v) == generic(s.kind) }
    }
    private fun plainUsb(brand: String, s: Session, v: ChargerSignal) =
        !brand.equals("samsung",true) && s.kind == 1 &&
            v.plug == android.os.BatteryManager.BATTERY_PLUGGED_USB && s.mode.rank <= Mode.NORMAL.rank &&
            v.hv != "true" && !v.vendor.orEmpty().split(',').any { field ->
                fastFlag.containsMatchIn(field.substringBefore(':')) &&
                    field.substringAfter(':').lowercase() !in setOf("0","false","none","unknown","null")
            }
    private val fastFlag = Regex("fast|quick|turbo|flash|vooc|dash|hvdcp",RegexOption.IGNORE_CASE)

    private fun name(brand: String, s: Session, signal: ChargerSignal): String =
        named(brand,signal) ?: if (plainUsb(brand,s,signal)) "USB"
        else label(brand,s.mode).takeIf { s.basis == Basis.TEXT || s.basis == Basis.RULE } ?: generic(s.kind)
    private fun generic(kind: Int) = if (kind == 2) tr(R.string.wireless_charging) else tr(R.string.wired_charging)

    fun current(brand: String, s: Session): String = when {
        s.kind == 0 -> tr(R.string.not_charging)
        s.signals == null -> legacy(brand,s.kind,s.mode,s.basis)
        // A joined row may end with a part that is still being detected.
        s.spans.isEmpty() || (s.detecting && !s.closed) -> if (s.closed) generic(s.kind) else tr(R.string.identifying)
        else -> s.spans.last().signal.let { v ->
            if (!s.closed && plainUsb(brand,s,v) && named(brand,v) == null) tr(R.string.usb_connected)
            else display(brand,name(brand,s,v),v.plug,s.closed)
        }
    }
    private fun totals(brand: String, s: Session) = s.spans.groupBy {
        display(brand,name(brand,s,it.signal),it.signal.plug,closed = true)
    }
        .mapValues { (_,v) -> v.sumOf { it.ms } }
    fun longest(brand: String, s: Session): String =
        if (s.kind == 0 || s.spans.isEmpty()) current(brand,s)
        else if (!s.closed && totals(brand,s).size == 1) current(brand,s)
        else totals(brand,s).maxBy { it.value }.key
    fun changed(brand: String, s: Session) = s.kind != 0 && totals(brand,s).size > 1

    // Records made before 1.3.1 have no charger fields. Keep the name they always had.
    fun legacy(brand: String, kind: Int, mode: Mode, basis: Basis): String {
        if (kind == 0) return tr(R.string.not_charging)
        if (basis == Basis.BROADCAST || basis == Basis.TEXT || basis == Basis.RULE)
            if (mode == Mode.NORMAL) label(brand,mode)?.let { return it }
        return when {
            kind == 2 -> tr(R.string.wireless_charging)
            mode.rank >= 1 -> tr(R.string.quick_charging)
            else -> tr(R.string.plain_charging)
        }
    }
}

data class Taught(val name: String, val at: Long)
const val MAX_NAME = 60
fun cleanName(v: String) = v.trim().replace(Regex("\\s+")," ").take(MAX_NAME).trim()

object Charger {
    fun negotiated(current: Long?, voltage: Long?): Double? {
        // AOSP reports microamps and microvolts. Reject values from other unit systems.
        if (current == null || voltage == null || current !in 50_000L..6_000_000L ||
            voltage !in 3_500_000L..22_000_000L) return null
        return (current.toDouble() * voltage / 1e12).takeIf { it in 0.2..110.0 }
    }
    fun fields(dump: String): Map<String, String> = dump.lineSequence().mapNotNull {
        val i = it.indexOfAny(charArrayOf(':', '='))
        if (i < 1) null else it.substring(0, i).trim() to it.substring(i + 1).trim()
    }.toMap()
    fun dumpLimit(fields: Map<String, String>): Double? {
        fun find(key: String) = fields.entries.firstOrNull {
            it.key.replace('_',' ').equals(key, true)
        }?.value?.substringBefore(' ')?.toLongOrNull()
        return negotiated(find("Max charging current"), find("Max charging voltage"))
    }
    fun dumpHealth(fields: Map<String, String>): Int? {
        val entry = fields.entries.firstOrNull {
            it.key.lowercase().replace(Regex("[ _-]"),"") in
                setOf("stateofhealth", "batterystateofhealth", "soh", "batterysoh")
        }
        return entry?.value?.removeSuffix("%")?.trim()?.toIntOrNull()?.takeIf { it in 1..110 }
    }
    private fun fromPower(w: Double, wireless: Boolean, cell: Boolean): Mode = when {
        wireless -> if (w >= (if (cell) 7.5 else 9.0)) Mode.WIRELESS_FAST else Mode.WIRELESS
        w >= (if (cell) 27.0 else 32.0) -> Mode.SUPER2
        w >= (if (cell) 15.5 else 19.0) -> Mode.SUPER
        w >= (if (cell) 9.5 else 12.0) -> Mode.FAST
        else -> Mode.NORMAL
    }
    fun detect(wireless: Boolean, limit: Double?, dumpLimit: Double?, netPower: Double?,
               fields: Map<String,String> = emptyMap(), rules: List<Rule> = emptyList(), brand: String = ""): Evidence {
        BrandCharging.exact(brand, wireless, fields)?.let { return Evidence(it, Basis.BROADCAST) }
        rules.firstOrNull { it.mode.wireless == wireless && it.mode != Mode.UNKNOWN &&
            fields[it.key] == it.value }?.let { return Evidence(it.mode, Basis.RULE) }
        for ((key, value) in fields) {
            if (!key.contains("charg", true) && !key.contains("fast", true)) continue
            val name = value.lowercase().replace(Regex("[ _-]"),"")
            val mode = when (name) {
                "superfastcharging2.0", "superfastcharging20", "superfastcharging2" -> Mode.SUPER2
                "superfastcharging" -> Mode.SUPER
                "fastcharging" -> Mode.FAST
                "fastwirelesscharging", "wirelessfastcharging" -> Mode.WIRELESS_FAST
                else -> null
            }
            if (mode?.wireless == wireless) return Evidence(mode, Basis.TEXT)
        }
        val choices = listOf(Basis.LIMIT to limit, Basis.DUMP to dumpLimit, Basis.CELL to netPower)
            .mapNotNull { (origin, w) ->
                if (w == null || !w.isFinite() || w < 0.2) null
                else Evidence(fromPower(w, wireless, origin == Basis.CELL), origin, w)
            }
        return choices.reduceOrNull { a, b -> best(a, b, 0) }
            ?: if (wireless) Evidence(Mode.WIRELESS) else Evidence()
    }
    fun best(old: Evidence, next: Evidence, age: Long): Evidence {
        if (next.basis == Basis.BROADCAST) return next
        if (old.basis == Basis.BROADCAST) return old
        if (old.basis != Basis.NONE && age >= LOCK_MS) return old
        if (next.basis == Basis.RULE || old.basis == Basis.RULE)
            return if (old.basis == Basis.RULE) old else next
        // A low late reading is not evidence against the earlier, higher negotiated tier.
        return when {
            next.mode.rank != old.mode.rank -> if (next.mode.rank > old.mode.rank) next else old
            next.basis != old.basis -> if (next.basis.ordinal > old.basis.ordinal) next else old
            (next.watts ?: 0.0) > (old.watts ?: 0.0) -> next
            else -> old
        }
    }
}

data class Config(
    val limit: Int = 85, val heat: Int = 42, val fullAlert: Boolean = true, val hotAlert: Boolean = true,
    val scale: Scale = Scale.AUTO, val direction: Polarity = Polarity.AUTO, val rules: List<Rule> = emptyList(),
    val plugAlert: Boolean = true, val lockBar: Boolean = true
)
fun Calibration.polarity(c: Config) = direction(c.direction)
fun Calibration.scale(c: Config) = if (c.scale == Scale.AUTO) inferred else c.scale
fun Calibration.trusted(c: Config) = (established || c.direction != Polarity.AUTO) && scale(c) != Scale.AUTO
fun Calibration.current(raw: Int?, c: Config) = convert(raw,scale(c),polarity(c))

fun estimateMinutes(level: Int, capacity: Double, meanMa: Double?, charging: Boolean): Int? {
    val ma = meanMa ?: return null
    if (if (charging) ma < 50 else ma > -35) return null
    val left = if (charging) 100 - level else level
    return (capacity * left * 0.6 / abs(ma)).roundToInt().takeIf { it in 1..10080 }
}

data class AlertState(val reached: Boolean = false, val hot: Boolean = false) {
    fun next(c: Config, plugged: Boolean, level: Int, temp: Double?) = AlertState(
        c.fullAlert && plugged && (reached || level >= c.limit),
        c.hotAlert && (temp?.let { it >= c.heat - (if (hot) 2 else 0) } ?: hot)
    )
}
