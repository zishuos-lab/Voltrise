package dev.voltlog.s25

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.*
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlin.math.*
import java.time.*

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics

@Composable
private fun rememberWeeks(app: VoltApp,running: Boolean): Pair<Weeks?,Boolean> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var data by remember { mutableStateOf<Weeks?>(null) }
    var failed by remember { mutableStateOf(false) }
    val imports by app.backup.imports.collectAsStateWithLifecycle()
    LaunchedEffect(lifecycle,running,imports) {
        var cache: WeekCounter? = null
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                try {
                    data = withContext(Dispatchers.IO) {
                        val zone = ZoneId.systemDefault()
                        val date = LocalDate.now(zone)
                        val time = System.currentTimeMillis()
                        val counter = cache?.takeIf { it.today == date && it.zone == zone && it.next <= time+1 }
                            ?: WeekCounter(date,zone).also { cache = it }
                        counter.append(app.dao.levels(counter.next,time))
                    }
                    failed = false
                } catch (ex: CancellationException) { throw ex }
                catch (_: Exception) { failed = true }
                delay(if (running && data?.days?.all { it == null } == true) 18_000 else 60_000)
            }
        }
    }
    return data to failed
}

data class DayTrace(val since:Long,val end:Long,val rows:List<Point>,val error:Boolean=false)

@Composable
fun trace(app:VoltApp,date:LocalDate,rolling:Boolean=false):DayTrace? {
    var trace by remember(date,rolling) { mutableStateOf<DayTrace?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle,date,rolling) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while(isActive) {
                val now=System.currentTimeMillis()
                val zone=ZoneId.systemDefault()
                val start=if(rolling) now-86400000L else date.atStartOfDay(zone).toInstant().toEpochMilli()
                val end=if(rolling) now else min(now,date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()-1)
                try {
                    trace=DayTrace(start,end,app.dao.readings(start,end))
                } catch(ex:CancellationException) { throw ex }
                catch(_:Exception) { trace=DayTrace(start,end,emptyList(),true) }
                delay(if((trace?.rows?.size ?: 0)<2) 18000L else 60000L)
            }
        }
    }
    return trace
}

// Keep extrema, the beginning of every segment and both sides of a cable change.
fun compactTrace(rows:List<Point>,window:Long,temperature:Boolean):List<Point> {
    val data=if(temperature) rows.filter { it.temp!=null } else rows
    if(data.size<320) return data
    fun value(p:Point)=if(temperature) p.temp!! else p.level.toDouble()
    return data.groupBy { it.time/max(1,window/180) }.values.flatMap { g ->
        val ends=listOf(g.first(),g.minBy(::value),g.maxBy(::value),g.last())
        (ends + g.zipWithNext().flatMap { (a,b) ->
            if(a.plugged!=b.plugged || b.time-a.time>GAP_LIMIT) listOf(a,b) else emptyList()
        }).distinctBy { it.time }.sortedBy { it.time }
    }
}

@Composable
fun TracePlot(data:DayTrace?,temperature:Boolean=false) {
    val ink=if(temperature) Color(0xFFEB8652) else Blue
    val charge=if(Mint.luminance()>.3f) Mint else Color(0xFF089C81)
    val grid=Hairline
    val paper=Panel
    if(data==null || data.error || data.rows.none { !temperature || it.temp!=null }) {
        Box(Modifier.fillMaxWidth().height(72.dp),contentAlignment=Alignment.Center) {
            Hint(when {
                data==null -> tr(R.string.curve_loading)
                data.error -> tr(R.string.curve_unreadable)
                temperature -> tr(R.string.curve_no_heat)
                else -> tr(R.string.curve_no_day)
            })
        }
        return
    }
    val start=data.since
    val end=max(start+60000L,data.end)
    val window=end-start
    val readings=remember(data,temperature) { if(temperature) data.rows.filter { it.temp!=null } else data.rows }
    val points=remember(data,temperature) { compactTrace(readings,window,temperature) }
    fun value(p:Point) = if(temperature) p.temp!! else p.level.toDouble()
    val low=if(temperature) floor(points.minOf(::value))-1 else 0.0
    val high=if(temperature) ceil(points.maxOf(::value))+1 else 100.0
    var selected by remember(data.since.takeUnless { temperature }) { mutableStateOf<Long?>(null) }
    val instant=selected
    val focus=if(instant==null) readings.last() else readings.minBy { abs(it.time-instant) }
    val caption = stamp(focus.time,"HH:mm")+"   "+(if(temperature) value(focus).f()+" °C" else "${focus.level}%")+
        if(focus.plugged!=0) "   ${tr(R.string.charging)}" else "   ${tr(R.string.not_charging)}"
    TimeFlow { Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            Canvas(Modifier.fillMaxWidth().height(112.dp).testTag("tracePlot").semantics { contentDescription=caption }
                .pointerInput(readings,window,start) {
                    detectTapGestures { pos ->
                        val t=start+(pos.x / size.width * window).toLong()
                        val candidate=readings.minBy { abs(it.time-t) }
                        selected=if(selected==candidate.time) null else candidate.time
                    }
                }.padding(vertical=6.dp)) {
                fun xy(p:Point)=Offset(size.width*((p.time-start).toDouble()/window).toFloat(),
                    size.height*((high-value(p))/(high-low)).toFloat())
                for(i in 0..2) {
                    val y=i*size.height/2
                    drawLine(grid,Offset(0f,y),Offset(size.width,y),.7.dp.toPx(),
                        pathEffect=if(i==2) null else PathEffect.dashPathEffect(floatArrayOf(8f,8f)))
                }
                var i=0
                while(i<points.size) {
                    val first=points[i]
                    val plugged=first.plugged!=0
                    val tint=if(!temperature && plugged) charge else ink
                    val path=Path()
                    val a=xy(first)
                    path.moveTo(a.x,a.y)
                    var j=i
                    while(j<points.lastIndex && points[j+1].time-points[j].time<=GAP_LIMIT &&
                        (temperature || (points[j].plugged!=0)==plugged)) {
                        val p=xy(points[++j])
                        path.lineTo(p.x,p.y)
                    }
                    val b=xy(points[j])
                    if(i==j) drawCircle(tint,1.8.dp.toPx(),a)
                    else {
                        val area=Path().apply {
                            addPath(path); lineTo(b.x,size.height); lineTo(a.x,size.height); close()
                        }
                        drawPath(area,Brush.verticalGradient(listOf(tint.copy(alpha=.25f),tint.copy(alpha=.012f))))
                        drawPath(path,tint,style=Stroke(2.4.dp.toPx(),cap=StrokeCap.Round,join=StrokeJoin.Round))
                    }
                    i=if(j>i && j<points.lastIndex && points[j+1].time-points[j].time<=GAP_LIMIT) j else j+1
                }
                val spot=xy(focus)
                val tint=if(!temperature && focus.plugged!=0) charge else ink
                if(selected!=null) drawLine(tint,Offset(spot.x,0f),Offset(spot.x,size.height),1.dp.toPx())
                drawCircle(tint.copy(alpha=.16f),8.dp.toPx(),spot)
                drawCircle(paper,5.dp.toPx(),spot)
                drawCircle(tint,3.5.dp.toPx(),spot)
            }
        }
        Column(Modifier.padding(start=10.dp).height(118.dp),horizontalAlignment=Alignment.End,
            verticalArrangement=Arrangement.SpaceBetween) {
            for(n in listOf(high,(low+high)/2,low)) Caption(n.f(if(n%1==0.0) 0 else 1)+if(temperature) "°" else "%")
        }
    }
    TimeAxis(List(4) { stamp(start+window*it/3,"HH:mm") },Modifier.padding(end=34.dp)) }
    Spacer(Modifier.height(8.dp))
    if(selected!=null) Hint(caption,ink)
    else if(points.size<2) Hint(tr(R.string.curve_first))
    else if(!temperature) Spread {
        Caption("● ${tr(R.string.not_charging)}  ",ink); Caption("● ${tr(R.string.charging)}  ",charge); Caption(tr(R.string.curve_tap))
    } else Hint(tr(R.string.curve_tap_heat))
}

private fun dayOf(d:LocalDate) = d.format(java.time.format.DateTimeFormatter.ofPattern(tr(R.string.pattern_day),Words.locale))

@Composable
fun DailyCard(app:VoltApp,running:Boolean,go:(Screen)->Unit) {
    val (data,failed)=rememberWeeks(app,running)
    val week=data ?: Weeks(LocalDate.now(),List(14){null})
    var offset by rememberSaveable(week.today.toString()) { mutableIntStateOf(0) }
    val date=week.today.minusDays(offset.toLong())
    val gaps by app.recordingHistory.gaps.collectAsStateWithLifecycle()
    val missing = missingOn(date,ZoneId.systemDefault(),gaps)
    val day=week.days[week.todayIndex+7-offset]
    val link by app.bridge.state.collectAsStateWithLifecycle()
    val usage by app.bridge.ranking.collectAsStateWithLifecycle()
    val list=usage.day?.takeIf { link.ready && it.day==Daily.dayOf(System.currentTimeMillis()) }?.totals.orEmpty()
    Group {
        Column(Modifier.fillMaxWidth().padding(horizontal=19.dp,vertical=16.dp)) {
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Title(tr(R.string.day_title))
                Spacer(Modifier.weight(1f))
                Caption(if(offset==0) tr(R.string.today) else dayOf(date),Blue)
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                for(i in 6 downTo 0) {
                    val d=week.today.minusDays(i.toLong())
                    val on=offset==i
                    val selectedDay=week.days[week.todayIndex+7-i]
                    val label=if(i==0) tr(R.string.today_short) else d.dayOfMonth.toString()
                    val desc=dayOf(d)+(selectedDay?.let { "  ${tr(R.string.day_sum,it.used,it.gained)}" } ?: "  ${tr(R.string.no_data)}")
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(15.dp))
                        .background(if(on) Blue.copy(alpha=.11f) else Color.Transparent)
                        .semantics { contentDescription=desc }.selectable(selected=on,role=Role.Tab) { offset=i }.padding(vertical=6.dp),
                        horizontalAlignment=Alignment.CenterHorizontally) {
                        Text(label,fontSize=if(label.length>3) 12.sp else 14.sp,lineHeight=19.sp,softWrap=false,fontWeight=if(on) FontWeight.Bold else FontWeight.Normal,
                            color=if(on) Blue else if(selectedDay==null) Dim else White)
                        Spacer(Modifier.height(5.dp))
                        Box(Modifier.size(width=26.dp,height=4.dp).clip(CircleShape).background(Hairline.copy(alpha=.54f))) {
                            selectedDay?.let { entry ->
                                Box(Modifier.fillMaxHeight().fillMaxWidth((entry.used/100f).coerceAtMost(1f)).background(Blue))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            if(failed) Hint(tr(R.string.week_failed),Amber)
            else Row(horizontalArrangement=Arrangement.spacedBy(20.dp),verticalAlignment=Alignment.CenterVertically) {
                Text("${tr(R.string.used)}  "+(day?.let { "${it.used}%" } ?: "—"),color=Blue,fontWeight=FontWeight.SemiBold,fontSize=16.sp)
                Text("${tr(R.string.gained)}  "+(day?.let { "${it.gained}%" } ?: "—"),color=Mint,fontWeight=FontWeight.SemiBold,fontSize=16.sp)
            }
            if (missing > 0) {
                Spacer(Modifier.height(5.dp))
                Caption(tr(R.string.day_missing,missingTime(missing)))
            }
            Spacer(Modifier.height(6.dp))
            TracePlot(trace(app,date))
            val last=week.days.getOrNull(week.todayIndex-offset)
            if(last!=null) {
                Spacer(Modifier.height(5.dp))
                Caption(tr(R.string.week_ago,last.used,last.gained))
            }
        }
        if(offset==0 && list.isNotEmpty()) list.take(3).forEach { entry ->
            key(entry.uid) { RowDivider(false); DrainRow(app,entry,false) }
        }
        GroupAction(if(offset==0) tr(R.string.usage_today) else tr(R.string.see_history)) { go(if(offset==0) Screen.USAGE else Screen.HISTORY) }
    }
}
