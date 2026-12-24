package dev.voltlog.s25

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.BatteryManager
import android.os.Bundle
import android.text.SpannableString
import android.text.style.RelativeSizeSpan
import android.util.SizeF
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.time.ZoneId
import kotlin.math.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch

// The home screen widgets. Each is a still picture with words on it, drawn again only when there is
// something new to show, so nothing runs for them in the background.
enum class WidgetKind(val title: Int,val note: Int,internal val layout: Int,internal val provider: Class<out BatteryWidget>,internal val size: SizeF) {
    CIRCLE(R.string.widget_circle,R.string.widget_circle_note,R.layout.widget_circle,CircleWidget::class.java,SizeF(160f,160f)),
    BAR(R.string.widget_bar,R.string.widget_bar_note,R.layout.widget_bar,BarWidget::class.java,SizeF(320f,76f)),
    SCENE(R.string.widget_scene,R.string.widget_scene_note,R.layout.widget_scene,SceneWidget::class.java,SizeF(160f,160f)),
    DEVICE_ROW(R.string.widget_device_row,R.string.widget_device_row_note,R.layout.widget_near_row,DeviceRowWidget::class.java,SizeF(320f,92f)),
    DEVICE_LIST(R.string.widget_device_list,R.string.widget_device_list_note,R.layout.widget_near_column,DeviceListWidget::class.java,SizeF(320f,160f)),
    DEVICE_PAIR(R.string.widget_device_pair,R.string.widget_device_pair_note,R.layout.widget_near_column,DevicePairWidget::class.java,SizeF(160f,160f));
    // Shows earbuds and watches, not the phone.
    val devices get() = this >= DEVICE_ROW
}

// The system calls these when a widget is added or resized, after a restart and after an update.
abstract class BatteryWidget(private val kind: WidgetKind) : AppWidgetProvider() {
    override fun onUpdate(context: Context,manager: AppWidgetManager,ids: IntArray) = show(context,ids)
    override fun onAppWidgetOptionsChanged(context: Context,manager: AppWidgetManager,id: Int,options: Bundle) = show(context,intArrayOf(id))
    private fun show(context: Context,ids: IntArray) {
        val hold: PendingResult? = goAsync()
        (context.applicationContext as VoltApp).widgets.show(kind,ids) { hold?.finish() }
    }
}
class CircleWidget : BatteryWidget(WidgetKind.CIRCLE)
class BarWidget : BatteryWidget(WidgetKind.BAR)
class SceneWidget : BatteryWidget(WidgetKind.SCENE)

// What a widget says. level is null while monitoring is off: an old number would only mislead.
internal data class Glance(val level: Int?,val charging: Boolean,val plugged: Boolean,val flow: Float,val state: String,val time: String) {
    val share get() = (level ?: 0)/100f
    val low get() = level != null && level <= 20 && !charging
}
// From three hours on, minutes would only make it look more certain than it is.
internal fun roughly(ms: Long) = if (ms >= 3*3_600_000L) tr(R.string.long_h,ms/3_600_000) else durationLong(ms)
internal fun glance(l: Live): Glance {
    val left = l.remainingMs?.takeIf { l.eta == Eta.LEFT && it > 0 && l.status != Power.FULL }?.let(::roughly)
    val time = when {
        l.raw.kind == 0 -> left?.let { tr(R.string.widget_lasts,it) } ?: tr(R.string.estimating)
        l.draining || left == null -> l.noticeText
        else -> tr(R.string.widget_full,left)
    }
    return Glance(l.raw.level,l.speed != null,l.raw.plugged != 0,l.flow,l.noticeText,time)
}
internal fun VoltApp.glance(): Glance {
    if (!enabled) return tr(R.string.monitoring_off).let { Glance(null,false,false,0f,it,it) }
    live.value?.let { return glance(it) }
    // Right after a restart the recording has not begun yet. The level is known all the same.
    val i = Probe(this).sticky()
    val level = i?.let { wholePercent(it.getIntExtra("level",-1),it.getIntExtra("scale",100)) }
    val plugged = (i?.getIntExtra("plugged",0) ?: 0) != 0
    val charging = plugged && i?.getIntExtra("status",0) == BatteryManager.BATTERY_STATUS_CHARGING
    val state = tr(if (charging) R.string.status_charging else R.string.estimating)
    return Glance(level,charging,plugged,if (charging) .5f else 0f,state,state)
}

internal class WidgetDesk(private val app: VoltApp,private val scope: CoroutineScope) {
    private val manager by lazy { AppWidgetManager.getInstance(app) }
    @OptIn(ExperimentalCoroutinesApi::class)
    private val line = Dispatchers.Default.limitedParallelism(1)
    private var shown: List<Any?>? = null
    private var words: List<Any?>? = null
    private var at = 0L
    private var asked = 0L

    private fun placed(k: WidgetKind) = runCatching { manager.getAppWidgetIds(ComponentName(app,k.provider)) }.getOrNull() ?: IntArray(0)
    val canAdd get() = runCatching { manager.isRequestPinAppWidgetSupported }.getOrDefault(false)

    // After each reading. A new level or a charger shows at once, also with the screen off. The time
    // left and the light of the day only while somebody can see them, and at most once a minute.
    fun follow(l: Live,screen: Boolean) {
        // Earbuds and watches are asked only for a widget that is there, and only while somebody can see it.
        if (screen && (app.devices.news || l.raw.mono-asked !in 0..<30_000)) {
            asked = l.raw.mono
            app.devices.tend(scope,WidgetKind.entries.any { it.devices && placed(it).isNotEmpty() })
        }
        val g = glance(l)
        val main = listOf(g.level,g.charging,g.plugged,g.flow > 0)
        val rest = listOf(g.state,g.time,l.raw.time/600_000)
        val urgent = main != shown
        if (!urgent && (rest == words || !screen || l.raw.mono-at in 0..<60_000)) return
        shown = main; words = rest; at = l.raw.mono
        refresh(WidgetKind.entries.filter { !it.devices })
    }
    fun devices() = refresh(WidgetKind.entries.filter { it.devices })
    fun refresh(kinds: List<WidgetKind> = WidgetKind.entries) {
        val all = kinds.map { it to placed(it) }.filter { it.second.isNotEmpty() }
        if (all.isNotEmpty()) scope.launch(line) { for ((k,ids) in all) draw(k,ids) }
    }
    fun show(k: WidgetKind,ids: IntArray,done: () -> Unit) {
        scope.launch(line) { try { draw(k,ids) } finally { done() } }
        if (k.devices) app.devices.tend(scope,true)
    }
    internal fun draw(k: WidgetKind,ids: IntArray) {
        for (id in ids) runCatching {
            val sizes = manager.getAppWidgetOptions(id).getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES,SizeF::class.java)
                .orEmpty().filter { it.width >= 40 && it.height >= 30 }.distinct().take(8)
            manager.updateAppWidget(id,if (sizes.size < 2) picture(k,sizes.firstOrNull() ?: k.size)
                else RemoteViews(sizes.associateWith { picture(k,it,sizes.size) }))
        }.onFailure { android.util.Log.w("Voltrise","widget",it) }
    }
    // The system asks the user where to put it.
    fun add(k: WidgetKind): Boolean = runCatching {
        manager.requestPinAppWidget(ComponentName(app,k.provider),Bundle().apply {
            putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW,picture(k,k.size))
        },null)
    }.getOrDefault(false)

    // share: how many sizes are sent together. All pictures of one widget have a common limit.
    fun picture(k: WidgetKind,size: SizeF,share: Int = 1,g: Glance = app.glance(),look: Landscape = app.landscape.value,day: Daylight = now()): RemoteViews {
        if (k.devices) return devicePicture(app,k,size,share)
        val rtl = Words.rtl
        val v = RemoteViews(app.packageName,k.layout)
        fun image(w: Float,h: Float,draw: DrawScope.(Boolean) -> Unit) {
            val scale = minOf(app.resources.displayMetrics.density,sqrt(500_000f/share/(w*h)))
            fun one(night: Boolean) = Icon.createWithBitmap(paint((w*scale).roundToInt(),(h*scale).roundToInt()) { draw(night) })
            // The home screen picks the right one by itself when the phone turns dark.
            v.setIcon(R.id.widget_picture,"setImageIcon",one(false),one(true))
        }
        val (w,h) = size.width to size.height
        when (k) {
            WidgetKind.CIRCLE -> minOf(w,h).let { d -> image(d*.5f,d*.5f) { basin(g,it) } }
            WidgetKind.BAR -> {
                image(w,h) { if (rtl) scale(-1f,1f) { channel(g,it) } else channel(g,it) }
                v.setViewVisibility(R.id.widget_bolt,if (g.charging) View.VISIBLE else View.GONE)
                v.setViewVisibility(R.id.widget_note,if (w < 210f) View.GONE else View.VISIBLE)
            }
            WidgetKind.SCENE -> {
                image(w,h) { night ->
                    // At its own proportions the landscape is wider than a square. The boat, the lake and the sun stay in sight.
                    val wide = maxOf(this.size.width,this.size.height*LAKE_W/LAKE_H)
                    val w0 = this.size.width
                    val left = (wide-this.size.width)*if (look == Landscape.TIDE) .2f else .55f
                    fun DrawScope.view() = translate(-left,0f) {
                        inset(0f,0f,this.size.width-wide,0f) { still(look,day,night,g.share,g.plugged,g.flow,LAKE_W*(left+w0)/wide) }
                    }
                    if (rtl) scale(-1f,1f) { view() } else view()
                }
                val ink = if (day.dark) 0xFFF6F6FF.toInt() else 0xFF222447.toInt()
                for (id in intArrayOf(R.id.widget_level,R.id.widget_note)) v.setColorInt(id,"setTextColor",ink,0xFFF6F6FF.toInt())
            }
            else -> {}
        }
        v.setTextViewText(R.id.widget_level,percentText(g.level))
        v.setTextViewText(R.id.widget_note,numbers(if (k == WidgetKind.SCENE) g.state else g.time))
        v.setInt(android.R.id.background,"setLayoutDirection",if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR)
        v.setOnClickPendingIntent(android.R.id.background,PendingIntent.getActivity(app,40,
            Intent(app,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        return v
    }
    private fun now(): Daylight {
        val (lat,lon) = Zones.place(app,ZoneId.systemDefault())
        return Daylight.at(System.currentTimeMillis(),lat,lon)
    }
}

internal fun percentText(level: Int?): CharSequence = level?.let { n -> ltr("$n%").let { s ->
    SpannableString(s).apply { s.indexOf('%').let { setSpan(RelativeSizeSpan(.58f),it,it+1,0) } }
} } ?: "—"

internal fun paint(w: Int,h: Int,draw: DrawScope.() -> Unit): Bitmap {
    val b = Bitmap.createBitmap(w.coerceAtLeast(1),h.coerceAtLeast(1),Bitmap.Config.ARGB_8888)
    CanvasDrawScope().draw(Density(1f),LayoutDirection.Ltr,Canvas(b.asImageBitmap()),Size(b.width.toFloat(),b.height.toFloat()),draw)
    return b
}

private class Tones(val empty: Color,val back: List<Color>,val front: List<Color>)
private fun two(a: Long,b: Long) = listOf(Color(a),Color(b))
private val BOLT by lazy { PathParser().parsePathString("M13.6,1.5L4.2,13.4h6.3L9.6,22.5L19.6,10h-6.4z").toPath() }
// Waves flatten out towards empty and full, so 100% is really full.
private fun swell(level: Float) = (minOf(level,1f-level)*9f).coerceIn(0f,1f)

// The round lake of the app icon with as much water as there is charge.
internal fun DrawScope.basin(g: Glance,night: Boolean) {
    val c = if (g.low) Tones(if (night) Color(0xFF3A2A1C) else Color(0xFFFBE9D8),two(0xFFFFC98A,0xFFFFA64D),two(0xFFFF9A35,0xFFEE7A1C))
        else Tones(if (night) Color(0xFF17333A) else Color(0xFFD9EFEA),two(0xFF6BE0AE,0xFF38C7A8),two(0xFF1FAFB6,0xFF0E86A8))
    val d = size.minDimension
    val r = d/2
    val level = if (g.level == null) 0f else g.share.coerceIn(.04f,1f)
    clipPath(Path().apply { addOval(Rect(center,r)) }) {
        drawRect(c.empty)
        if (level == 0f) return@clipPath
        val top = d*(1-level)
        fun wave(base: Float,high: Float,phase: Float,tones: List<Color>) {
            val p = Path().apply {
                moveTo(0f,d)
                for (i in 0..60) (i/60f).let { x -> lineTo(d*x,base+high*sin((x*2-1)*2.6f+phase)) }
                lineTo(d,d); close()
            }
            drawPath(p,Brush.linearGradient(tones,Offset(d*.65f,base),Offset(d*.38f,d)))
        }
        wave(top,d*.043f*swell(level),.4f,c.back)
        wave(top+(d-top)*.42f,d*.05f*(level*9f).coerceAtMost(1f),2.9f,c.front)
    }
    if (g.charging) scale(d*.65f/24f,d*.65f/24f,Offset.Zero) { translate(center.x/(d*.65f/24f)-12f,center.y/(d*.65f/24f)-12f) { drawPath(BOLT,Color.White) } }
}

// The same water on its way from one end of the bar to the other.
internal fun DrawScope.channel(g: Glance,night: Boolean) {
    val c = when {
        g.low && night -> Tones(Color(0xFF3A2A1C),two(0xFF8A4B14,0xFFC97327),two(0xFF7A3F0E,0xFFA85C18))
        g.low -> Tones(Color(0xFFFBE9D8),two(0xFFFFD6A6,0xFFFFC98A),two(0xFFFFB765,0xFFFFC27A))
        night -> Tones(Color(0xFF17333A),two(0xFF1C6F70,0xFF23846F),two(0xFF0E5F78,0xFF15788A))
        else -> Tones(Color(0xFFD9EFEA),two(0xFFA9EACF,0xFF93E3C3),two(0xFF6FD6C3,0xFF7ADFC0))
    }
    drawRect(c.empty)
    if (g.level == null) return
    val (w,h) = size.width to size.height
    val level = g.share.coerceIn(.04f,1f)
    fun wave(ahead: Float,high: Float,phase: Float,tones: List<Color>) {
        val x = w*level+ahead*h*swell(level)
        val p = Path().apply {
            moveTo(0f,0f)
            for (i in 0..60) (i/60f).let { y -> lineTo(x+high*h*swell(level)*sin(y*5.4f+phase),h*y) }
            lineTo(0f,h); close()
        }
        drawPath(p,Brush.horizontalGradient(tones,0f,x))
    }
    wave(.115f,.051f,.5f,c.back)
    wave(-.064f,.064f,2.4f,c.front)
}

@Composable
fun WidgetPage(host: BatteryActivity) {
    val app = host.app
    val near by app.devices.state.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(near.on,owner) { if (near.on) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { app.devices.watch() } }
    // Something to look at while no device is connected.
    val sample = !near.on || near.kept.isEmpty()
    val shown = if (sample) Nearby(true,read = true,kept = SAMPLE) else near
    val context = LocalContext.current
    val live by app.live.collectAsStateWithLifecycle()
    val on by app.monitoring.collectAsStateWithLifecycle()
    val look by app.landscape.collectAsStateWithLifecycle()
    val seen = remember(live,on) { app.glance() }
    val canAdd = remember { app.widgets.canAdd }
    Page {
        for (k in WidgetKind.entries) Group {
            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                // The real widget on a piece of home screen.
                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(Brush.linearGradient(two(0xFFAFC6DA,0xFFDFD6E0))).padding(horizontal = 14.dp,vertical = 18.dp),contentAlignment = Alignment.Center) {
                    val views = if (k.devices) remember(k,shown,context) { devicePicture(app,k,k.size,1,shown) }
                        else remember(k,seen,look,context) { app.widgets.picture(k,k.size,g = seen,look = look) }
                    AndroidView({ FrameLayout(it) },Modifier.then(if (k.size.width > 300f) Modifier.widthIn(max = k.size.width.dp).fillMaxWidth() else Modifier.width(k.size.width.dp))
                        .height(k.size.height.dp).testTag("widget${k.name}")) { box ->
                        box.removeAllViews()
                        box.addView(views.apply(box.context,box))
                    }
                }
                Text(tr(k.title),Modifier.padding(start = 7.dp,top = 12.dp).semantics { heading() },fontSize = 18.sp,lineHeight = 25.sp,fontWeight = FontWeight.SemiBold)
                Box(Modifier.padding(start = 7.dp,end = 7.dp,top = 3.dp,bottom = if (canAdd) 12.dp else 4.dp)) { Hint(if (k.devices && sample) "${tr(k.note)} ${tr(R.string.near_sample)}" else tr(k.note)) }
                if (canAdd) Button(onClick = { if (k.devices && !near.on) host.startDevices() else if (!app.widgets.add(k)) Toast.makeText(context,tr(R.string.widget_by_hand),Toast.LENGTH_LONG).show() },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("add${k.name}")) {
                    Text(tr(if (k.devices && !near.on) R.string.near_turn_on else R.string.widget_add),fontSize = 17.sp,fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Column(Modifier.padding(horizontal = 19.dp),verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!canAdd) Hint(tr(R.string.widget_by_hand))
            Hint(tr(R.string.widget_tip))
            Hint(tr(R.string.widget_hold))
            Hint(tr(R.string.near_tip))
        }
    }
}
