package dev.voltlog.s25

import android.os.Build

// How many bolts a charger gets: 0 is a hollow one, then one to three. A charger with a known name
// follows the name, so picture and words never disagree. Any other phone goes by the measured power.
private val Preset.speed get() = when (this) {
    Preset.PLAIN, Preset.PAD, Preset.AIR -> 0
    Preset.FAST, Preset.PAD_FAST, Preset.AIR_FAST, Preset.QUICK -> 1
    Preset.SUPER, Preset.PAD_SUPER, Preset.RAPID -> 2
    Preset.SUPER2, Preset.SUPER3, Preset.FLASH -> 3
}
internal fun chargeSpeed(s: Session, brand: String = Build.MANUFACTURER): Int {
    val signal = s.spans.lastOrNull()?.signal?.takeUnless { s.detecting && !s.closed }
    return signal?.let { BrandCharging.named(brand,it) }?.let(Preset::of)?.speed ?: s.mode.rank.coerceIn(0,3)
}
// null while nothing goes into the battery.
internal val Live.speed get() = if (raw.kind != 0 && !draining && status == Power.CHARGING) chargeSpeed(session) else null
internal val SPEED = intArrayOf(R.drawable.speed_0,R.drawable.speed_1,R.drawable.speed_2,R.drawable.speed_3)
// The same bolts on a square, for the places that expect an icon.
internal val SPEED_ICON = intArrayOf(R.drawable.speed_icon_0,R.drawable.speed_icon_1,R.drawable.speed_icon_2,R.drawable.speed_icon_3)
