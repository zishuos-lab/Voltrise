package dev.voltlog.s25

import kotlinx.coroutines.delay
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.*
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlin.math.*
import java.time.*

import android.app.AlertDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput

private fun wallEnd(time:Long,ms:Long):String {
    val sign = when ((Instant.ofEpochMilli(time+ms).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay() -
        Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()).toInt()) {
        0 -> ""
        1 -> "明天 "
        else -> stamp(time+ms,"M月d日 ")
    }
    return sign + stamp(time+ms,"HH:mm")
}

@Composable
fun Caption(text:String,color:Color = Dim) {
    Text(text,fontSize=14.sp,lineHeight=20.sp,color=color)
}

@Composable
private fun Metric(title:String,value:String,color:Color,tag:String,modifier:Modifier,action:()->Unit) {
    Column(modifier.clickable(role=Role.Button,onClick=action).padding(vertical=15.dp),
        horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).background(color,CircleShape))
            Spacer(Modifier.width(5.dp))
            Caption(title)
        }
        Text(value,Modifier.testTag(tag),fontSize=if (tag=="health" && value.length>=6 && !value.endsWith('%')) 16.sp else 18.sp,fontWeight=FontWeight.SemiBold,
            textAlign=androidx.compose.ui.text.style.TextAlign.Center,
            letterSpacing=(-.4).sp,color=if (color==Amber) Amber else White)
    }
}

@Composable
private fun Snapshot(l:Live,c:Config,caps:CapacityStats,weather:Weather?,saying:Saying?,review:Review?,onReview:()->Unit,go:(Screen)->Unit) {
    val context=LocalContext.current
    val r=l.raw
    val dark=Base.luminance()<.3f
    val ink=if(dark) Color(0xFFF6F6FF) else Color(0xFF222447)
    val plugged=r.plugged!=0
    val health=caps.health(l.soh) ?: if (l.noHealthSource) Availability.ABSENT.label else caps.prompt ?: "了解中"
    val eta=if(l.status=="已充满" && plugged) "可以拔线了" else l.eta.replace(Regex(" 分$")," 分钟").replace("预计可用","大约还能用")
    val timingNote = deviceText("\n\n使用手机和温度变化都会影响预计时间。")
    val details = {
        AlertDialog.Builder(context).setTitle("电量与时间")
            .setMessage("当前电量 ${r.level}%"+"\n\n"+l.eta+
                (l.remainingMs?.let { "\n预计"+(if(plugged) "充满时间" else "可用至")+"  "+wallEnd(r.time,it) } ?: "")+
                (l.targetMs?.let { "\n达到 ${c.limit}% 约需 "+duration(it) } ?: "")+
                (r.counter?.takeIf { l.hasMeter && !l.calibration.relative }?.let { "\n剩余电量  "+(it/1000.0).f(0)+" mAh" } ?: "")+
                timingNote)
            .setPositiveButton("知道了",null).show()
        Unit
    }
    Group {
        val past=review?.point
        val wired=if(review==null) plugged else past?.plugged?.let { it!=0 } ?: false
        Box(Modifier.fillMaxWidth().heightIn(min=262.dp).then(
            if(review==null) Modifier.clickable(role=Role.Button,onClick=details)
            else Modifier.pointerInput(review) {
                detectHorizontalDragGestures { change,x -> change.consume(); review.share+=x/size.width }
            }).testTag("reading")) {
            if(review==null) Horizon(r.level/100f,plugged,Modifier.matchParentSize(),weather,l.flow)
            else Horizon(review.level/100f,wired,Modifier.matchParentSize(),calm=true)
            Column(Modifier.fillMaxWidth().padding(start=21.dp,end=18.dp,top=17.dp,bottom=118.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).background(if(wired) Color(0xFF14AC84) else Blue,CircleShape))
                    Spacer(Modifier.width(7.dp))
                    Text(review?.label ?: l.heading,Modifier.weight(1f).testTag("heading"),color=ink,fontSize=15.sp,lineHeight=21.sp,fontWeight=FontWeight.Medium)
                    if (weather!=null && review==null) Text(weather.text,Modifier.testTag("weather")
                        .background(if(dark) Color(0x8C191D3D) else Color(0xA6FFFFFF),CircleShape).padding(horizontal=10.dp,vertical=2.dp),
                        color=ink,fontSize=14.sp,lineHeight=20.sp)
                }
                Text(if(review==null) "${r.level}%" else past?.let { "${it.level}%" } ?: "—",Modifier.testTag("levelPercent").padding(vertical=3.dp),
                    fontSize=46.sp,letterSpacing=(-1.8).sp,fontWeight=FontWeight.Bold,lineHeight=54.sp,color=ink)
                Text(review?.state ?: eta,Modifier.fillMaxWidth(if(l.slow || review!=null) .93f else .78f),color=ink,fontSize=16.sp,lineHeight=21.sp,fontWeight=FontWeight.Medium)
            }
            ReviewButton(review!=null,Modifier.align(Alignment.BottomEnd).padding(end=12.dp,bottom=4.dp),onReview)
        }
        if(review!=null) { ReviewBar(review); return@Group }
        if(saying!=null) { SayingRow(saying); RowDivider(false) }
        Row(Modifier.fillMaxWidth().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically) {
            Metric("电池温度",r.temp?.let { it.f()+" °C" } ?: l.calibration.availability(false).label,
                if((r.temp ?: 0.0)>=c.heat) Amber else Color(0xFFF79955),"temp",Modifier.weight(1f)) { go(Screen.HEALTH) }
            VerticalDivider(Modifier.height(32.dp))
            Metric(if (l.soh==null && caps.prompt==null && caps.average!=null) "健康度·估算" else "电池健康",health,Color(0xFF2EB891),
                "health",Modifier.weight(1f)) { go(Screen.HEALTH) }
        }
        RowDivider(false)
        Row(Modifier.fillMaxWidth().heightIn(min=56.dp).clickable(role=Role.Button) { go(Screen.LIVE) }
            .padding(horizontal=20.dp,vertical=8.dp),verticalAlignment=Alignment.CenterVertically) {
            Spread(Modifier.weight(1f)) {
                Text(l.powerLabel,Modifier.padding(end=8.dp),fontSize=16.sp)
                Text(l.powerValue,Modifier.testTag("liveWatts"),fontSize=17.sp,
                    color=if ((l.watts ?: 0.0)>0) Mint else Blue,fontWeight=FontWeight.SemiBold)
            }
            Chevron()
        }
    }
}

internal fun gapRange(gap: RecordingGap, withDate: Boolean = false): String {
    val overnight = stamp(gap.start,"yyyyMMdd") != stamp(gap.end,"yyyyMMdd")
    fun label(time: Long, date: Boolean) = stamp(time,if (date) "M月d日 HH:mm" else "HH:mm")
    return label(gap.start,withDate || overnight) + " 到 " + label(gap.end,overnight)
}

@Composable
fun Home(host:BatteryActivity) {
    val app=host.app
    val go=host::show
    val live by app.live.collectAsStateWithLifecycle()
    val c by app.config.collectAsStateWithLifecycle()
    val running by app.running.collectAsStateWithLifecycle()
    val caps by app.capacity.collectAsStateWithLifecycle()
    val records = displayRecords(app,live?.session)
    val l=live
    val sky by app.sky.state.collectAsStateWithLifecycle()
    val owner=androidx.lifecycle.compose.LocalLifecycleOwner.current
    var notice by remember { mutableStateOf<RecordingGap?>(null) }
    LaunchedEffect(owner,app) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            app.recordingHistory.gaps.collect {
                app.recordingHistory.claim(System.currentTimeMillis())?.let { notice = it }
            }
        }
    }
    // Weather is looked up only while this page is in front.
    LaunchedEffect(sky.on,owner) {
        if (sky.on) owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) { app.sky.refresh(); delay(if (app.sky.state.value.widget!=null) 5*60_000L else WeatherDesk.FRESH_MS+1000) }
        }
    }
    var review by remember { mutableStateOf<Review?>(null) }
    val scope=rememberCoroutineScope()
    BackHandler(review!=null) { review=null }
    // Coming back to the app always shows the present.
    androidx.lifecycle.compose.LifecycleEventEffect(Lifecycle.Event.ON_STOP) { review=null }
    val look: () -> Unit = {
        if (review!=null) review=null else scope.launch {
            val now=System.currentTimeMillis()
            val rows=runCatching { withContext(Dispatchers.IO) { app.dao.readings(now-REVIEW_MS,now) } }.getOrDefault(emptyList())
            review=Review.of(rows,now)
            if (review==null) host.runOnUiThread {
                android.widget.Toast.makeText(host,"记录还太少，用一阵子再来回看",android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }
    // Compared again every few minutes, only while this page is in front.
    val imports by app.backup.imports.collectAsStateWithLifecycle()
    val usage by produceState<Saying?>(null,owner,imports) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val now=System.currentTimeMillis()
                try { value=withContext(Dispatchers.IO) { usageSaying(app.dao.levels(now-(PAST_DAYS+1)*DAY_MS,now),now) } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { value=null }
                delay(5*60_000L)
            }
        }
    }
    val charging=records.firstOrNull { !it.closed && it.kind!=0 }
    val full by produceState<FullCharge?>(null,charging?.start,l?.raw?.level==100) {
        value=if (charging==null || l?.raw?.level!=100) null
            else withContext(Dispatchers.IO) { runCatching { fullCharge(app.dao.readings(charging.start,System.currentTimeMillis()),charging.start,charging.initial) }.getOrNull() }
    }
    Page {
        if(l!=null) Snapshot(l,c,caps,sky.weather?.takeIf { sky.on && it.usable(System.currentTimeMillis()) },
            liveSaying(l,c,full) ?: usage.takeIf { l.raw.kind==0 },review,look,go) else Sheet {
            Title(if(running) "正在读取电池…" else "监测已停止")
            if(!running) Button(onClick={app.monitor(true)}) { Text("开始监测") }
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (!host.allowed || !host.unrestricted) Group {
            if (!host.allowed) SettingRow(Symbol.BELL,"开启通知","接收充电和高温提醒",host::notifications)
            if (!host.allowed && !host.unrestricted) RowDivider()
            if (!host.unrestricted) SettingRow(Symbol.SHIELD,"允许后台运行","点这里并选择允许，熄屏也能继续记录",host::optimize)
        }
        val gap = notice
        if (gap != null) {
            Sheet {
                Title("记录中断了 ${missingTime(gap.end-gap.start)}")
                Hint(gapRange(gap) + "，" + gap.reason.detail + "。")
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,
                    verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick={ notice=null }) { Text("知道了") }
                    Spacer(Modifier.width(10.dp))
                    Button(onClick={ notice=null; go(Screen.ACCESS) }) { Text("去设置") }
                }
            }
        } else if (l != null) {
            // One question at a time.
            if (BrandCharging.question(android.os.Build.MANUFACTURER,l.session,l.raw.direction>0)==null) SkyCard(host)
            TypeQuestion(app,l)
        }
        ChargeSummary(l,records.firstOrNull { it.kind != 0 },c) { go(Screen.HISTORY) }
        DailyCard(app,running,go)
    }
}

@Composable
fun LivePage(app:VoltApp) {
    val live by app.live.collectAsStateWithLifecycle()
    val c by app.config.collectAsStateWithLifecycle()
    val l=live
    val records=displayRecords(app,l?.session)
    Page {
        if(l==null) Sheet { Hint("请先在首页开启监测。") } else {
            val r=l.raw
            val s=records.firstOrNull { !it.closed } ?: l.session
            Sheet {
                Title(if (r.kind==0) "剩余时长" else "充电时间")
                Text(l.eta,fontSize=22.sp,fontWeight=FontWeight.Bold,color=Blue)
                l.remainingMs?.let { PairLine(if (r.kind==0) "预计可用至" else "预计充满时间",wallEnd(r.time,it)) }
                l.targetMs?.let { PairLine("充至 ${c.limit}% 还需",duration(it)) }
                Help("预计时间准确吗？",deviceText("手机会根据最近的充电速度更新预计时间。温度、正在使用的应用和电池保护设置都可能影响结果。"))
            }
            Sheet {
                Title("实时数据")
                // The value already says which way it flows, so the title never has to flip while plugged in.
                PairLine(if (l.averageMs>0) "平均功率" else if (r.kind==0) "耗电功率" else "实时功率",
                    l.powerValue,if((l.watts ?: 0.0) > 0) Mint else Blue)
                if (l.averageMs>0) Hint("按最近 ${timeSpan(l.averageMs)} 的电荷量变化计算。")
                if (l.watts==null) Hint(if (l.noHealthSource) "暂时读不到有效数据。之后有了读数会自动更新。" else LEARNING_NOTE)
                PairLine("电流",l.ma?.let { (if (it > 0) "+" else "") + it.f(1) + " mA" }
                    ?: l.calibration.availability(false).label)
                PairLine("电压",r.mv?.let { mv -> (mv/1000.0).f(3)+" V" } ?: "—")
                PairLine("温度",r.temp?.let { it.f()+" °C" } ?: "—",if ((r.temp ?: 0.0) >= c.heat) Amber else White)
                Hint("更新于 ${stamp(r.time)}")

            }
            Sheet { Title(if(s.kind==0) "本次未充电" else "本次充电"); SessionStats(s,true) }
        }
    }
}

@Composable
fun SessionStats(s: Session, live: Boolean = false) {
    PairLine("电量变化","${s.initial}% → ${s.level}%  (${if (s.level > s.initial) "+" else ""}${s.level - s.initial}%)")
    PairLine("记录时长",timeSpan(s.span))
    val consumed = s.net?.let { it < 0 } ?: (s.kind == 0)
    PairLine(if (consumed) "消耗电量" else "充进电量",
        s.net?.let { "${abs(it).f()} mAh" } ?: "数据不足", Mint)
    PairLine("亮屏",timeSpan(s.screenTime))
    PairLine("熄屏",timeSpan(s.span - s.screenTime))
    PairLine("最高温度",s.maxTemp?.let { "${it.f()} °C" } ?: "—")
    if (s.kind != 0) {
        PairLine("充电模式",if (live) modeTitle(s) else recordTitle(s))
        if (modeChanged(s)) Hint("充电中档位有变化")
        PairLine("最高充电功率",s.peakW?.let { "${it.f(2)} W" } ?: "—")

    }
}
