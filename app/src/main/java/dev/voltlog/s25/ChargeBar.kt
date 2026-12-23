package dev.voltlog.s25

import android.content.Context
import android.view.View
import android.widget.RemoteViews

// The charging bar on the lock screen: level, power, time left, and light running along the bar while
// the battery really fills. It is an ordinary notification, so nothing covers the lock screen.
internal val Live.barPower get() = watts?.takeIf { it > 0 && !draining && status != Power.FULL }?.let { "${it.f(1)} W" }
internal val Live.barNote get() = remainingMs?.takeIf { eta == Eta.LEFT && !draining && status != Power.FULL }
    ?.let { tr(R.string.time_to_go,duration(it)) } ?: noticeText
// Words for places that show no picture, and to notice whether anything changed.
internal val Live.barText get() = numbers(listOfNotNull("${raw.level}%",barPower,barNote).joinToString(" · "))

internal fun chargeBar(context: Context, l: Live) = RemoteViews(context.packageName,R.layout.charge_bar).apply {
    setTextViewText(R.id.bar_level,ltr("${l.raw.level}%"))
    setTextViewText(R.id.bar_power,ltr(l.barPower.orEmpty()))
    setViewVisibility(R.id.bar_power,if (l.barPower == null) View.GONE else View.VISIBLE)
    l.speed?.let { setImageViewResource(R.id.bar_bolt,SPEED[it]) }
    setViewVisibility(R.id.bar_bolt,if (l.speed == null) View.GONE else View.VISIBLE)
    setTextViewText(R.id.bar_left,numbers(l.barNote))
    setFloat(R.id.bar_share,"setWeightSum",100f/l.raw.level.coerceIn(3,100))
    setViewVisibility(R.id.bar_light,if (l.flow > 0) View.VISIBLE else View.GONE)
}
