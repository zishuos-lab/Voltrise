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
                Title("电池健康")
                Spacer(Modifier.weight(1f))
                if (value != null) Hint(if(l?.soh!=null) "系统读数" else "估算",Mint)
            }
            val unavailable = value == null && l?.noHealthSource == true
            if (unavailable) {
                Text(Availability.ABSENT.label,fontWeight=FontWeight.Bold,lineHeight=32.sp,fontSize=22.sp)
                Hint("没有可用的电流和电荷量，暂时算不出健康度。")
            } else if (value==null && caps.prompt==null) {
                Text("正在了解你的电池",fontWeight=FontWeight.Bold,lineHeight=32.sp,fontSize=22.sp)
                Help("怎样才能看到估算结果？","开启持续监测，连续充电至少 5 分钟，让电量增加至少 20 个百分点（比如从 40% 充到 60%），然后拔线。")
            } else if (value!=null) Text(value,fontWeight=FontWeight.Bold,lineHeight=42.sp,fontSize=36.sp)
            r?.cycles?.takeIf { it>0 }?.let { PairLine("循环次数","$it 次") }
            CapacityRow(app,caps.prompt?.takeIf { (value==null && !unavailable) || caps.check })
            if (caps.check) Help("为什么要核对？",deviceText("有些手机有两块电芯，却只报了一块的容量。请按手机盒子或官网写的总容量填写。"))
            if(avg!=null) {
                PairLine("满充容量（估算）","${avg.f(0)} mAh")
                PairLine("有效充电记录","${caps.count} 次")
            }
            Help("健康度怎么算？",deviceText("优先使用手机提供的健康度。手机没有提供时，根据最近最多 10 次有效充电的平均容量估算。记录中断或读数不足时，需要再充一次。"))
        }
        Sheet {
            Title("电池温度")
            val temperature=l?.raw?.temp
            val hot=(temperature ?: -100.0)>=config.heat
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(temperature?.let { it.f()+" °C" } ?: "—",fontSize=29.sp,lineHeight=36.sp,
                    fontWeight=FontWeight.Bold,color=if(hot) Amber else White)
                Spacer(Modifier.weight(1f))
                Hint(if(hot) "已到提醒温度" else if(config.hotAlert) "到 ${config.heat} °C 提醒" else "高温提醒已关闭",
                    if(hot) Amber else Dim)
            }
            Hint("过去 24 小时")
            TracePlot(data,true)
            if(temps.isNotEmpty()) {
                PairLine("最低 / 最高","${temps.min().f()} °C   /   ${temps.max().f()} °C")
                PairLine("最高温度时间",stamp(data!!.rows.maxBy { it.temp ?: -100.0 }.time,"MM/dd  HH:mm"))
            }
        }
        Group {
            SettingRow(Symbol.BELL,"充电和温度提醒") { go(Screen.REMINDERS) }
            RowDivider()
            SettingRow(Symbol.HISTORY,"历史记录") { go(Screen.HISTORY) }
        }
    }
}

fun timeSpan(ms:Long):String {
    val n=ms.coerceAtLeast(0)/1000
    return when {
        n<60 -> "$n 秒"
        n<3600 -> "${n/60} 分 ${n%60} 秒"
        else -> "${n/3600} 小时 ${(n/60)%60} 分"
    }
}

fun sessionWindow(s:Session):String {
    val start=stamp(s.start,"MM/dd  HH:mm")
    val end=when {
        !s.closed -> "现在"
        stamp(s.start,"yyyyMMdd")==stamp(s.last,"yyyyMMdd") -> stamp(s.last,"HH:mm")
        else -> stamp(s.last,"MM/dd  HH:mm")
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
                Title(if(active!=null) "本次充电" else if(previous!=null) "上次充电" else "充电记录")
                Spacer(Modifier.weight(1f))
                Text("全部记录  ›",fontSize=14.sp,color=Blue)
            }
            if(s==null) Hint("开启监测后，插线开始计时，拔线自动保存。")
            else {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    RoundIcon(Symbol.PLUG)
                    Spacer(Modifier.width(10.dp))
                    Spread(Modifier.weight(1f)) {
                        Text("${s.initial}%  →  ${s.level}%",Modifier.padding(end=8.dp),fontSize=19.sp,fontWeight=FontWeight.SemiBold)
                        Column(horizontalAlignment=Alignment.End) {
                            Text(timeSpan(s.span),fontSize=16.sp,fontWeight=FontWeight.Medium)
                            Caption(if(s.interrupted) "记录中断" else "充电时长")
                        }
                    }
                }
                Caption(sessionWindow(s))
                if(active!=null) {
                    Hint(modeTitle(s),Mint)
                    l?.targetMs?.let { Hint("充至 ${c.limit}% 预计还需 "+duration(it)) }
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
            Text(if(open) "收起  ⌃" else "详情  ›",color=Blue,fontSize=14.sp)
        }
        Spread {
            Text("${s.initial}%  →  ${s.level}%",Modifier.padding(end=8.dp),fontSize=18.sp,fontWeight=FontWeight.Bold,color=if(s.kind==0) Blue else Mint)
            Text(timeSpan(s.span),fontSize=16.sp,fontWeight=FontWeight.Medium)
        }
        if(!open) Hint(recordTitle(s))
        if(s.interrupted) Hint("记录中断，结束时间为最后一次采样。",Amber)
        AnimatedVisibility(visible=open) {
            Column(verticalArrangement=Arrangement.spacedBy(11.dp)) {
                HorizontalDivider()
                if (s.kind != 0) {
                    val found by produceState<Pair<ChargeTime,List<Band>>?>(null,s.start,s.closed,s.last/60000) {
                        value=withContext(Dispatchers.IO) { app.dao.readings(s.start,s.last).let { measuredTime(it) to chargeBands(it) } }
                    }
                    val timing=found?.first
                    timing?.takeIf { it.measuredMs>0 }?.let {
                        PairLine("实际充电时间（估算）",timeSpan(it.netInMs),Blue)
                        Help("为什么时间不一样？","充电时长包含充满后没有拔线的时间。实际充电时间只计算电量流入电池的时间。有效采样覆盖 ${timeSpan(it.measuredMs)}。")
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

