package dev.voltlog.s25

import android.content.Context
import android.os.Build
import android.provider.Settings
import java.util.Locale
import kotlin.math.roundToInt

private data class Model(val name: String, val mah: Int)
private fun knownModel(model: String) = when {
    model.startsWith("SM-S938", ignoreCase = true) -> Model("Galaxy S25 Ultra",5000)
    else -> null
}

// The global name may contain a person's name. Resolve it only for the settings card.
private fun String?.usableName() = this?.trim()?.takeUnless {
    it.isEmpty() || it.equals("unknown",true) || it.equals("null",true)
}

internal fun displayName(model: String, manufacturer: String, market: () -> String?, device: () -> String?,
                         fallback: String = tr(R.string.this_phone)): String =
    knownModel(model)?.name
        ?: runCatching { market().usableName() }.getOrNull()
        ?: runCatching { device().usableName() }.getOrNull()
        ?: listOfNotNull(manufacturer.usableName(),model.usableName()).joinToString(" ").ifEmpty { fallback }

fun Context.deviceCardName(fallback: String) = displayName(Build.MODEL, Build.MANUFACTURER, market = {
    Class.forName("android.os.SystemProperties").getMethod("get",String::class.java)
        .invoke(null,"ro.product.marketname") as? String
}, device = {
    Settings.Global.getString(contentResolver,Settings.Global.DEVICE_NAME)
}, fallback = fallback)

internal val designRange = 1000..20000
private val fullRange = designRange.first.toDouble()..designRange.last.toDouble()
internal fun parseCapacity(text: String): Int? = text.trim().takeIf { s -> s.all { it in '0'..'9' } }
    ?.toIntOrNull()?.takeIf { it in designRange }

data class DesignCapacity(val mah: Int? = null, val manual: Boolean = false) {
    init {
        require(if (mah == null) !manual else mah in designRange)
    }
    val label get() = mah?.let { String.format(Locale.US,"%,d mAh",it) }
    // Multiply first to keep the inclusive endpoints exact for e.g. 5000 -> 5750.
    val range = mah?.let { (it * 30 / 100.0)..(it * 115 / 100.0) } ?: fullRange
    fun suspicious(value: Double) = !manual && mah != null && value.isFinite() && value > mah * 130 / 100.0

    companion object {
        fun resolve(manual: Int?, model: String, profile: () -> Double?): DesignCapacity {
            if (manual != null && manual in designRange) return DesignCapacity(manual,true)
            knownModel(model)?.let { return DesignCapacity(it.mah) }
            val reported = runCatching { profile() }.getOrNull()
            return DesignCapacity(reported?.takeIf { it in fullRange }?.roundToInt())
        }
    }
}

// Normal reflection only. A missing class, blocked member or vendor exception means unknown.
internal fun Context.readDesign(manual: Int?) = DesignCapacity.resolve(manual, Build.MODEL) {
    val type = Class.forName("com.android.internal.os.PowerProfile")
    val profile = type.getConstructor(Context::class.java).newInstance(this)
    (type.getMethod("getBatteryCapacity").invoke(profile) as? Number)?.toDouble()
}
