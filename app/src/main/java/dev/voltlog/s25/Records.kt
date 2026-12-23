package dev.voltlog.s25

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items

@Composable
fun HealthPage(app:VoltApp,go:(Screen)->Unit) {
    val live by app.live.collectAsStateWithLifecycle()
    val caps by app.capacity.collectAsStateWithLifecycle()
    val config by app.config.collectAsStateWithLifecycle()
    val l=live
    val data=trace(app,LocalDate.now(),true)
    val temps=remember(data) { data?.rows.orEmpty().mapNotNull { it.temp } }
    Page {
        Sheet {
            val r=l?.raw
            val avg=caps.average
            val value=caps.health(l?.soh)
            Row(verticalAlignment=Alignment.CenterVertically) {
                RoundIcon(Symbol.BATTERY)
                Spacer(Modifier.width(10.dp))
                Title(tr(R.string.battery_health))
                Spacer(Modifier.weight(1f))
                if (value != null) Hint(if(l?.soh!=null) tr(R.string.debug_system) else tr(R.string.estimate),Mint)
            }
            val unavailable = value == null && l?.noHealthSource == true
            if (unavailable) {
                Text(Availability.ABSENT.label,fontWeight=FontWeight.Bold,lineHeight=32.sp,fontSize=22.sp)
                Hint(tr(R.string.health_none))
            } else if (value==null && caps.prompt==null) {
                Text(tr(R.string.health_learning),fontWeight=FontWeight.Bold,lineHeight=32.sp,fontSize=22.sp)
                Help(tr(R.string.health_how),tr(R.string.health_how_text))
            } else if (value!=null) Text(value,fontWeight=FontWeight.Bold,lineHeight=42.sp,fontSize=36.sp)
            r?.cycles?.takeIf { it>0 }?.let { PairLine(tr(R.string.cycles),tr(R.string.times,it)) }
            CapacityRow(app,caps.prompt?.takeIf { (value==null && !unavailable) || caps.check })
            if (caps.check) Help(tr(R.string.capacity_why),tr(R.string.capacity_why_text))
            if(avg!=null) {
                PairLine(tr(R.string.capacity_full),"${avg.f(0)} mAh")
                PairLine(tr(R.string.charges_valid),tr(R.string.times,caps.count))
            }
            Help(tr(R.string.health_help),tr(R.string.health_help_text))
        }
        Sheet {
            Title(tr(R.string.battery_temperature))
            val temperature=l?.raw?.temp
            val hot=(temperature ?: -100.0)>=config.heat
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(temperature?.let { it.f()+" °C" } ?: "—",fontSize=29.sp,lineHeight=36.sp,
                    fontWeight=FontWeight.Bold,color=if(hot) Amber else White)
                Spacer(Modifier.weight(1f))
                Hint(if(hot) tr(R.string.heat_reached) else if(config.hotAlert) tr(R.string.heat_at,config.heat) else tr(R.string.heat_off),
                    if(hot) Amber else Dim)
            }
            Hint(tr(R.string.last_day))
            TracePlot(data,true)
            if(temps.isNotEmpty()) {
                PairLine(tr(R.string.low_high),"${temps.min().f()} °C   /   ${temps.max().f()} °C")
                PairLine(tr(R.string.hottest_at),dayTime(data!!.rows.maxBy { it.temp ?: -100.0 }.time))
            }
        }
        Group {
            SettingRow(Symbol.BELL,tr(R.string.alerts_title)) { go(Screen.REMINDERS) }
            RowDivider()
            SettingRow(Symbol.HISTORY,tr(R.string.history)) { go(Screen.HISTORY) }
        }
    }
}

fun timeSpan(ms:Long):String {
    val n=ms.coerceAtLeast(0)/1000
    return when {
        n<60 -> tr(R.string.dur_s,n)
        n<3600 -> tr(R.string.dur_min_s,n/60,n%60)
        else -> tr(R.string.dur_h_min,n/3600,(n/60)%60)
    }
}

fun sessionWindow(s:Session):String {
    val start=dayTime(s.start)
    val end=when {
        !s.closed -> tr(R.string.now)
        stamp(s.start,"yyyyMMdd")==stamp(s.last,"yyyyMMdd") -> stamp(s.last,"HH:mm")
        else -> dayTime(s.last)
    }
    return "$start – $end"
}

// Count only observed plugged intervals with valid battery-side current.
// Missing samples and long gaps never count as a zero-current interval.
data class ChargeTime(val netInMs:Long,val measuredMs:Long)
fun measuredTime(rows:List<Point>):ChargeTime {
    var net=0L
    var covered=0L
    for(i in 1 until rows.size) {
        val a=rows[i-1]; val b=rows[i]
        val dt=b.time-a.time
        if(dt !in 1..180000 || a.plugged==0 || b.plugged==0 || a.ma==null || b.ma==null) continue
        covered+=dt
        if(a.ma>0 && b.ma>0) net+=dt
        else if(a.ma>0 || b.ma>0) net+=(dt*max(a.ma,b.ma)/(abs(a.ma)+abs(b.ma))).roundToLong()
    }
    return ChargeTime(net,covered)
}

@Composable
fun ChargeSummary(l:Live?,previous:Session?,c:Config,open:()->Unit) {
    val active=previous?.takeIf { !it.closed } ?: l?.session?.takeIf { it.kind!=0 }
    val s=active ?: previous
    Group(Modifier.clickable(onClick=open).testTag("chargeShortcut")) {
        Column(Modifier.padding(horizontal=19.dp,vertical=16.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Title(if(active!=null) tr(R.string.this_charge) else if(previous!=null) tr(R.string.last_charge) else tr(R.string.charges))
                Spacer(Modifier.weight(1f))
                Text("${tr(R.string.all_records)}  ›",fontSize=14.sp,color=Blue)
            }
            if(s==null) Hint(tr(R.string.records_how))
            else {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    RoundIcon(Symbol.PLUG)
                    Spacer(Modifier.width(10.dp))
                    Spread(Modifier.weight(1f)) {
                        Text(ltr("${s.initial}%  →  ${s.level}%"),Modifier.padding(end=8.dp),fontSize=19.sp,fontWeight=FontWeight.SemiBold)
                        Column(horizontalAlignment=Alignment.End) {
                            Text(timeSpan(s.span),fontSize=16.sp,fontWeight=FontWeight.Medium)
                            Caption(if(s.interrupted) tr(R.string.interrupted) else tr(R.string.plugged_time))
                        }
                    }
                }
                Caption(sessionWindow(s))
                if(active!=null) {
                    Hint(modeTitle(s),Mint)
                    l?.targetMs?.let { Hint(tr(R.string.goal_line,c.limit,duration(it))) }
                }
            }
        }
    }
}

@Composable
fun ChargeRow(s:Session,app:VoltApp) {
    var open by rememberSaveable(s.start) { mutableStateOf(!s.closed) }
    Sheet(Modifier.clickable { open=!open }) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(sessionWindow(s),fontSize=15.sp,modifier=Modifier.weight(1f))
            Text(if(open) "${tr(R.string.show_less)}  ⌃" else "${tr(R.string.details)}  ›",color=Blue,fontSize=14.sp)
        }
        Spread {
            Text(ltr("${s.initial}%  →  ${s.level}%"),Modifier.padding(end=8.dp),fontSize=18.sp,fontWeight=FontWeight.Bold,color=if(s.kind==0) Blue else Mint)
            Text(timeSpan(s.span),fontSize=16.sp,fontWeight=FontWeight.Medium)
        }
        if(!open) Hint(recordTitle(s))
        if(s.interrupted) Hint(tr(R.string.interrupted_note),Amber)
        AnimatedVisibility(visible=open) {
            Column(verticalArrangement=Arrangement.spacedBy(11.dp)) {
                HorizontalDivider()
                if (s.kind != 0) {
                    val found by produceState<Pair<ChargeTime,List<Band>>?>(null,s.start,s.closed,s.last/60000) {
                        value=withContext(Dispatchers.IO) { app.dao.readings(s.start,s.last).let { measuredTime(it) to chargeBands(it) } }
                    }
                    val timing=found?.first
                    timing?.takeIf { it.measuredMs>0 }?.let {
                        PairLine(tr(R.string.real_time),timeSpan(it.netInMs),Blue)
                        Help(tr(R.string.real_time_help),tr(R.string.real_time_text,timeSpan(it.measuredMs)))
                    }
                    found?.second?.takeIf { it.isNotEmpty() }?.let {
                        ChargeBands(it)
                        HorizontalDivider()
                    }
                }
                SessionStats(s)
            }
        }
    }
}

