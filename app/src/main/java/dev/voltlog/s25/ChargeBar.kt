package dev.voltlog.s25

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews

// The charging bar on the lock screen: level, power, time left, and light running along the bar while
// the battery really fills. It is an ordinary notification, so nothing covers the lock screen.
// The number is always there until the battery is full. A moment below zero is written as zero, a
// charger that really loses gets its minus, next to the words that say so.
internal val Live.barPower get() = watts?.takeIf { status != Power.FULL }?.let {
    val lost = draining && it <= -.05
    "${(if (lost) it else it.coerceAtLeast(0.0)).f(1)} W"
}
internal val Live.barNote get() = remainingMs?.takeIf { eta == Eta.LEFT && !draining && status != Power.FULL }
    ?.let { tr(R.string.time_to_go,duration(it)) } ?: noticeText
// Words for places that show no picture, and to notice whether anything changed.
internal val Live.barText get() = numbers(listOfNotNull("${raw.level}%",barPower,barNote).joinToString(" · "))

internal fun chargeBar(context: Context, l: Live) = RemoteViews(context.packageName,R.layout.charge_bar).apply {
    setTextViewText(R.id.bar_level,ltr("${l.raw.level}%"))
    setTextViewText(R.id.bar_power,ltr(l.barPower.orEmpty()))
    setViewVisibility(R.id.bar_power,if (l.barPower == null) View.GONE else View.VISIBLE)
    // Without the bolt in between, "58%" and "-1.2 W" would read as one sum.
    setViewLayoutMargin(R.id.bar_power,RemoteViews.MARGIN_START,if (l.speed == null) 12f else 4f,TypedValue.COMPLEX_UNIT_DIP)
    l.speed?.let { setImageViewResource(R.id.bar_bolt,SPEED[it]) }
    setViewVisibility(R.id.bar_bolt,if (l.speed == null) View.GONE else View.VISIBLE)
    setTextViewText(R.id.bar_left,numbers(l.barNote))
    setFloat(R.id.bar_share,"setWeightSum",100f/l.raw.level.coerceIn(3,100))
    setViewVisibility(R.id.bar_light,if (l.flow > 0) View.VISIBLE else View.GONE)
}
