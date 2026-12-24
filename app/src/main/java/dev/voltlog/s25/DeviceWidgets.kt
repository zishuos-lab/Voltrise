package dev.voltlog.s25

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import kotlin.math.*

// The widgets for earbuds, watches and other Bluetooth devices, in the water of the battery widgets.
class DeviceRowWidget : BatteryWidget(WidgetKind.DEVICE_ROW)
class DeviceListWidget : BatteryWidget(WidgetKind.DEVICE_LIST)
class DevicePairWidget : BatteryWidget(WidgetKind.DEVICE_PAIR)

// Line pictures of 24 by 24. The right earbud is the left one in a mirror.
internal enum class Sign(val path: String,val mirrored: Boolean = false) {
    LEFT("M9.6 3a4.9 4.9 0 0 0 -4.9 4.9c0 2.7 2 4.7 4.6 4.9V19a2.1 2.1 0 0 0 4.2 0V7.9A4.6 4.6 0 0 0 9.6 3Z"), RIGHT(LEFT.path,true),
    CASE("M7 5.5h10a4.5 4.5 0 0 1 4.5 4.5v4a4.5 4.5 0 0 1 -4.5 4.5H7A4.5 4.5 0 0 1 2.5 14v-4A4.5 4.5 0 0 1 7 5.5ZM2.5 10.6h7.2M14.3 10.6h7.2M12 9.4a1.2 1.2 0 1 0 0 2.4a1.2 1.2 0 1 0 0 -2.4"),
    EARBUDS("M8 4.5a3.6 3.6 0 0 0 -3.6 3.6c0 2 1.6 3.5 3.4 3.5V18a1.6 1.6 0 0 0 3.2 0V8.1A3.6 3.6 0 0 0 8 4.5ZM16 4.5a3.6 3.6 0 0 1 3.6 3.6c0 2 -1.6 3.5 -3.4 3.5V18a1.6 1.6 0 0 1 -3.2 0V8.1A3.6 3.6 0 0 1 16 4.5Z"),
    HEADPHONES("M4.5 16.5V12.5a7.5 7.5 0 0 1 15 0V16.5M4.5 14h2.2a1 1 0 0 1 1 1v3.6a1 1 0 0 1 -1 1H6a1.5 1.5 0 0 1 -1.5 -1.5ZM19.5 14h-2.2a1 1 0 0 0 -1 1v3.6a1 1 0 0 0 1 1H18a1.5 1.5 0 0 0 1.5 -1.5Z"),
    WATCH("M12 6.4a5.6 5.6 0 1 0 0 11.2a5.6 5.6 0 1 0 0 -11.2ZM9 7l.6 -4h4.8L15 7M9 17l.6 4h4.8l.6 -4M12 9.6V12l1.6 1.2"),
    OTHER("M6.8 7.8l10.2 8.6L12 21V3l5 4.6L6.8 16.2");
    val shape by lazy { PathParser().parsePathString(path).toPath() }
}
internal val Shape.sign get() = when (this) { Shape.EARBUDS -> Sign.EARBUDS; Shape.HEADPHONES -> Sign.HEADPHONES; Shape.WATCH -> Sign.WATCH; Shape.OTHER -> Sign.OTHER }

internal data class Cell(val sign: Sign,val label: String,val level: Int?,val here: Boolean)

// apart: left, right and case on their own. Otherwise one number, that of the earbud which runs out first.
internal fun cells(list: List<Kept>,apart: Boolean): List<Cell> = list.flatMap { k ->
    val g = k.gadget
    if (g.parts.isEmpty() || !apart) listOf(Cell(g.shape.sign,tr(when (g.shape) { Shape.WATCH -> R.string.near_watch; Shape.OTHER -> R.string.near_other; else -> R.string.near_earbuds }),
        g.level ?: listOfNotNull(g.parts[Part.LEFT],g.parts[Part.RIGHT]).minOrNull() ?: g.parts[Part.CASE],k.here))
    else g.parts.toSortedMap().map { (p,n) -> Cell(when (p) { Part.LEFT -> Sign.LEFT; Part.RIGHT -> Sign.RIGHT; Part.CASE -> Sign.CASE },tr(p.title),n,k.here) }
}
internal val SAMPLE get() = listOf(Kept(Gadget(tr(R.string.near_earbuds),Shape.EARBUDS,null,mapOf(Part.LEFT to 82,Part.RIGHT to 79,Part.CASE to 60)),true,0),
    Kept(Gadget(tr(R.string.near_watch),Shape.WATCH,64),true,0))

private const val LOW = 20
private const val FADED = .45f

// blank: without words, for the picture in the system's own list of widgets.
internal fun devicePicture(app: VoltApp,k: WidgetKind,size: SizeF,share: Int,near: Nearby = app.devices.state.value,blank: Boolean = false): RemoteViews {
    val rtl = Words.rtl
    val v = RemoteViews(app.packageName,k.layout)
    val list = near.kept
    val density = app.resources.displayMetrics.density
    fun part(layout: Int) = RemoteViews(app.packageName,layout)
    // many: how many pictures this widget has. All of them together share the limit of the system.
    fun RemoteViews.image(id: Int,w: Float,h: Float,many: Int,mirror: Boolean = rtl,draw: DrawScope.(Boolean) -> Unit) {
        val scale = minOf(density,sqrt(500_000f/share/many/(w*h)))
        fun one(night: Boolean) = Icon.createWithBitmap(paint((w*scale).roundToInt(),(h*scale).roundToInt()) { if (mirror) scale(-1f,1f) { draw(night) } else draw(night) })
        setIcon(id,"setImageIcon",one(false),one(true))
    }
    fun RemoteViews.level(id: Int,n: Int?,colour: Boolean = true) {
        setTextViewText(id,percentText(n))
        if (colour && n != null && n <= LOW) setColorInt(id,"setTextColor",0xFFC25A10.toInt(),0xFFFFA552.toInt())
    }
    v.removeAllViews(R.id.widget_cells)
    val words = when {
        !near.on -> tr(R.string.near_off)
        list.isNotEmpty() -> null
        near.read -> tr(R.string.near_none)
        else -> tr(R.string.near_waiting)
    }
    v.setViewVisibility(R.id.widget_note,if (words == null) View.GONE else View.VISIBLE)
    v.setViewVisibility(R.id.widget_cells,if (words == null) View.VISIBLE else View.GONE)
    v.setTextViewText(R.id.widget_note,words ?: "")
    val (w,h) = size.width to size.height
    if (words == null) when (k) {
        WidgetKind.DEVICE_ROW -> {
            val room = ((w-16)/64).toInt().coerceIn(1,6)
            val show = cells(list,true).takeIf { it.size <= room } ?: cells(list,false).take(room)
            val names = h >= 78 && !blank
            val d = minOf((w-16)/show.size-8,h*if (names) .46f else .58f)
            for (c in show) v.addView(R.id.widget_cells,part(R.layout.near_cell).apply {
                image(R.id.near_picture,d,d,show.size,false) { bowl(c,it) }
                level(R.id.near_level,c.level)
                setViewVisibility(R.id.near_label,if (names) View.VISIBLE else View.GONE)
                setTextViewText(R.id.near_label,if (c.here) c.label else tr(R.string.near_last))
                setContentDescription(R.id.near_picture,if (c.here) null else c.label)
                setFloat(R.id.near_cell,"setAlpha",if (c.here) 1f else FADED)
            })
        }
        WidgetKind.DEVICE_PAIR -> {
            val show = cells(list,false).take(((h-18)/38).toInt().coerceIn(1,5))
            for (c in show) v.addView(R.id.widget_cells,part(R.layout.near_bar).apply {
                val high = (h-20)/show.size-8
                image(R.id.near_picture,w-28,high,show.size+1) { night ->
                    val whole = this.size
                    // Rounded here as well as in the layout, for home screens that do not cut the corners.
                    clipPath(Path().apply { addRoundRect(RoundRect(Rect(Offset.Zero,whole),CornerRadius(18f*whole.height/high))) }) {
                        channel(Glance(c.level,false,false,0f,"",""),night)
                    }
                }
                val air = ((34f-high)/2/28).coerceIn(0f,.25f)
                image(R.id.near_sign,28f,28f,12*show.size,false) { night -> inset(this.size.width*air) { sign(c.sign,if (night) Color.White else Color(0xFF12323A)) } }
                level(R.id.near_level,c.level,false)
                setContentDescription(R.id.near_level,numbers(listOfNotNull(c.label,if (c.here) null else tr(R.string.near_last),c.level?.let { "$it%" }).joinToString(" ")))
                setFloat(R.id.near_cell,"setAlpha",if (c.here) 1f else FADED)
            })
        }
        else -> {
            val show = list.take(((h-16)/62).toInt().coerceIn(1,6))
            for (o in show) v.addView(R.id.widget_cells,part(R.layout.near_line).apply {
                val g = o.gadget; val many = show.size*8
                image(R.id.near_sign,38f,38f,many,false) { night ->
                    val ink = if (night) Color(0xFF4FC6D3) else Color(0xFF1597A6)
                    drawCircle(ink.copy(alpha = .14f)); inset(this.size.width*.2f) { sign(g.shape.sign,ink) }
                }
                setTextViewText(R.id.near_label,if (blank) "" else if (o.here) g.name else "${g.name} · ${tr(R.string.near_last)}")
                setViewVisibility(R.id.near_level,if (g.parts.isEmpty()) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.near_gauge,if (g.parts.isEmpty()) View.VISIBLE else View.GONE)
                removeAllViews(R.id.near_parts)
                val wide = w-88
                if (g.parts.isEmpty()) { level(R.id.near_level,g.level); image(R.id.near_gauge,wide,6f,many) { gauge(g.level,it) } }
                for ((p,n) in g.parts.toSortedMap()) addView(R.id.near_parts,part(R.layout.near_part).apply {
                    setTextViewText(R.id.near_label,if (blank) "" else tr(p.title)); level(R.id.near_level,n)
                    image(R.id.near_gauge,wide/g.parts.size-12,6f,many) { gauge(n,it) }
                })
                setFloat(R.id.near_cell,"setAlpha",if (o.here) 1f else FADED)
            })
        }
    }
    v.setInt(android.R.id.background,"setLayoutDirection",if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR)
    // Without the switch the tap leads to it.
    val to = if (near.on) Intent(app,MainActivity::class.java) else Intent(app,DetailsActivity::class.java).putExtra("screen",Screen.SETTINGS.name)
    v.setOnClickPendingIntent(android.R.id.background,PendingIntent.getActivity(app,if (near.on) 40 else 41,to.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
    return v
}

private fun DrawScope.sign(s: Sign,ink: Color,width: Float = 1.7f) {
    val k = size.minDimension/24f
    scale(if (s.mirrored) -k else k,k,Offset.Zero) { translate(if (s.mirrored) -24f else 0f,0f) {
        drawPath(s.shape,ink,style = Stroke(width,cap = StrokeCap.Round,join = StrokeJoin.Round))
    } }
}
private fun DrawScope.bowl(c: Cell,night: Boolean) {
    val g = Glance(c.level,false,false,0f,"","")
    inset(size.minDimension*.015f) { basin(g,night) }
    // White on water, dark on the empty glass.
    val ink = when {
        night -> if (g.low) Color(0xFFFFD9B0) else Color.White
        g.low -> Color(0xFFB4570F)
        g.share > .45f -> Color.White
        else -> Color(0xFF0B6A80)
    }
    inset(size.minDimension*.22f) { sign(c.sign,ink,1.8f) }
}
private fun DrawScope.gauge(level: Int?,night: Boolean) {
    val r = CornerRadius(size.height/2)
    drawRoundRect(if (night) Color(0x24FFFFFF) else Color(0x12000000),cornerRadius = r)
    val w = size.width*(level ?: return).coerceIn(0,100)/100f
    if (w <= 0f) return
    val wide = Size(maxOf(w,size.height),size.height)
    if (level <= LOW) drawRoundRect(Color(0xFFF28A2E),size = wide,cornerRadius = r)
    else drawRoundRect(Brush.horizontalGradient(listOf(Color(0xFF24BE8C),Color(0xFF0E96BE)),0f,wide.width),size = wide,cornerRadius = r)
}
