package dev.voltlog.s25

import androidx.compose.ui.res.painterResource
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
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
        1 -> "${tr(R.string.tomorrow)} "
        else -> dayStamp(time+ms) + " "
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
            letterSpacing=if (Words.rtl) 0.sp else (-.4).sp,color=if (color==Amber) Amber else White)
    }
}

@Composable
private fun Snapshot(l:Live,c:Config,caps:CapacityStats,weather:Weather?,saying:Saying?,review:Review?,onReview:()->Unit,go:(Screen)->Unit) {
    val context=LocalContext.current
    val app=context.applicationContext as VoltApp
    val r=l.raw
    // The picture shows the hour. Looking back, it is the hour of that moment.
    val minute=(review?.at ?: r.time)/60_000
    val day=remember(minute,java.time.ZoneId.systemDefault()) {
        val (lat,lon)=Zones.place(context)
        Daylight.at(minute*60_000,lat,lon)
    }
    // At night the words on it turn white, also in the light theme.
    val look by app.landscape.collectAsStateWithLifecycle()
    val soft=Base.luminance()<.3f
    val dark=soft || day.dark
    val ink=if(dark) Color(0xFFF6F6FF) else Color(0xFF222447)
    val plugged=r.plugged!=0
    val health=caps.health(l.soh) ?: if (l.noHealthSource) Availability.ABSENT.label else caps.prompt ?: tr(R.string.learning_short)
    val eta=l.etaHome
    val timingNote = tr(R.string.time_note)
    val details = {
        AlertDialog.Builder(context).setTitle(tr(R.string.level_and_time))
            .setMessage(listOfNotNull(tr(R.string.level_now,r.level),"",l.etaText,
                l.remainingMs?.let { (if(plugged) tr(R.string.full_at) else tr(R.string.lasts_until))+"  "+wallEnd(r.time,it) },
                l.targetMs?.let { tr(R.string.goal_in,c.limit,duration(it)) },
                r.counter?.takeIf { l.hasMeter && !l.calibration.relative }?.let { "${tr(R.string.charge_left)}  "+(it/1000.0).f(0)+" mAh" },
                "",timingNote).joinToString("\n"))
            .setPositiveButton(tr(R.string.got_it),null).show()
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
            if(review==null) Horizon(r.level/100f,plugged,Modifier.matchParentSize().mirrored(),weather,l.flow,hour=day,look=look)
            else Horizon(review.level/100f,wired,Modifier.matchParentSize().mirrored(),calm=true,hour=day,look=look)
            VoltTheme(dark) {
            Column(Modifier.fillMaxWidth().layered(170f).padding(start=21.dp,end=18.dp,top=17.dp,bottom=118.dp)) {
                val heading=review?.label ?: l.heading
                val sky=weather?.takeIf { review==null }
                // More bolts for a faster charger, a plain dot when nothing goes in.
                val speed=l.speed.takeIf { review==null }
                val mark=if (speed==null) 7.dp else (15f*(16+15*(maxOf(speed,1)-1))/22).dp
                val headingStyle=TextStyle(fontSize=15.sp,lineHeight=21.sp,fontWeight=FontWeight.Medium)
                val measurer=rememberTextMeasurer()
                BoxWithConstraints { val room=maxWidth; Row(verticalAlignment=Alignment.CenterVertically) {
                    if (speed!=null) Image(painterResource(SPEED[speed]),null,Modifier.height(15.dp).width(mark).testTag("speed$speed"))
                    else Box(Modifier.size(mark).background(if(wired) Color(0xFF14AC84) else Blue,CircleShape))
                    Spacer(Modifier.width(7.dp))
                    Text(heading,Modifier.weight(1f).testTag("heading"),color=ink,fontSize=15.sp,lineHeight=21.sp,fontWeight=FontWeight.Medium)
                    if (sky!=null) {
                        // Next to a long charger name only the temperature is written, the picture shows the rest.
                        val width=with(LocalDensity.current) { (room-27.dp-mark).roundToPx() }-
                            measurer.measure(sky.text,TextStyle(fontSize=14.sp)).size.width
                        val fits=width>0 && measurer.measure(heading,headingStyle,constraints=Constraints(maxWidth=width))
                            .let { it.lineCount<=2 && it.multiParagraph.minIntrinsicWidth<=width }
                        Text(if(fits) sky.text else sky.degrees ?: sky.text,Modifier.testTag("weather").semantics { contentDescription=sky.text }
                            .background(if(dark) Color(0x8C191D3D) else Color(0xA6FFFFFF),CircleShape).padding(horizontal=10.dp,vertical=2.dp),
                            color=ink,fontSize=14.sp,lineHeight=20.sp)
                    }
                } }
                Text(if(review==null) "${r.level}%" else past?.let { "${it.level}%" } ?: "—",Modifier.testTag("levelPercent").padding(vertical=3.dp),
                    fontSize=46.sp,letterSpacing=(-1.8).sp,fontWeight=FontWeight.Bold,lineHeight=54.sp,color=ink)
                Text(review?.state ?: eta,Modifier.fillMaxWidth(if(l.slow || review!=null) .93f else .78f),color=ink,fontSize=16.sp,lineHeight=21.sp,fontWeight=FontWeight.Medium)
            }
            ReviewButton(review!=null,Modifier.align(Alignment.BottomEnd).padding(end=12.dp,bottom=4.dp),onReview)
            }
        }
        if(review!=null) { ReviewBar(review); return@Group }
        if(saying!=null) { SayingRow(saying); RowDivider(false) }
        Row(Modifier.fillMaxWidth().layered().padding(horizontal=4.dp),verticalAlignment=Alignment.CenterVertically) {
            Metric(tr(R.string.battery_temperature),r.temp?.let { it.f()+" °C" } ?: l.calibration.availability(false).label,
                if((r.temp ?: 0.0)>=c.heat) Amber else Color(0xFFF79955),"temp",Modifier.weight(1f)) { go(Screen.HEALTH) }
            VerticalDivider(Modifier.height(32.dp))
            Metric(if (l.soh==null && caps.prompt==null && caps.average!=null) tr(R.string.health_estimate) else tr(R.string.battery_health),health,Color(0xFF2EB891),
                "health",Modifier.weight(1f)) { go(Screen.HEALTH) }
        }
        RowDivider(false)
        Row(Modifier.fillMaxWidth().layered().heightIn(min=56.dp).clickable(role=Role.Button) { go(Screen.LIVE) }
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
    fun label(time: Long, date: Boolean) = (if (date) dayStamp(time) + " " else "") + stamp(time,"HH:mm")
    return tr(R.string.from_to,label(gap.start,withDate || overnight),label(gap.end,overnight))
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
    val near by app.devices.state.collectAsStateWithLifecycle()
    val update by app.updates.state.collectAsStateWithLifecycle()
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
                android.widget.Toast.makeText(host,tr(R.string.review_too_early),android.widget.Toast.LENGTH_LONG).show()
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
            Title(if(running) tr(R.string.reading_battery) else tr(R.string.monitoring_off))
            if(!running) Button(onClick={app.monitor(true)}) { Text(tr(R.string.monitoring_start)) }
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        DevicesCard(host)
        update.release?.let { r -> Group {
            SettingRow(Symbol.UPDATE,tr(R.string.update_found,r.version),tr(R.string.update_tap)) { go(Screen.UPDATE) }
        } }
        if (!host.allowed || !host.unrestricted) Group {
            if (!host.allowed) SettingRow(Symbol.BELL,tr(R.string.notify_on),tr(R.string.notify_on_note),host::notifications)
            if (!host.allowed && !host.unrestricted) RowDivider()
            if (!host.unrestricted) SettingRow(Symbol.SHIELD,tr(R.string.background_allow),tr(R.string.background_allow_note),host::optimize)
        }
        val gap = notice
        if (gap != null) {
            Sheet {
                Title(tr(R.string.gap_title,missingTime(gap.end-gap.start)))
                Hint(tr(R.string.gap_line,gapRange(gap),gap.reason.detail))
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End,
                    verticalAlignment=Alignment.CenterVertically) {
                    TextButton(onClick={ notice=null }) { Text(tr(R.string.got_it)) }
                    Spacer(Modifier.width(10.dp))
                    Button(onClick={ notice=null; go(Screen.ACCESS) }) { Text(tr(R.string.go_settings)) }
                }
            }
        } else if (l != null) {
            // One question at a time.
            if (BrandCharging.question(android.os.Build.MANUFACTURER,l.session,l.raw.direction>0)==null) {
                if (!sky.asked && !sky.on) SkyCard(host)
                else if (remember(l.raw.time/60_000,near) { app.devices.worthAsking() }) DevicesQuestion(host)
            }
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
        if(l==null) Sheet { Hint(tr(R.string.monitoring_first)) } else {
            val r=l.raw
            val s=records.firstOrNull { !it.closed } ?: l.session
            Sheet {
                Title(if (r.kind==0) tr(R.string.time_left) else tr(R.string.charging_time))
                Text(l.etaText,fontSize=22.sp,fontWeight=FontWeight.Bold,color=Blue)
                l.remainingMs?.let { PairLine(if (r.kind==0) tr(R.string.lasts_until) else tr(R.string.full_at),wallEnd(r.time,it)) }
                l.targetMs?.let { PairLine(tr(R.string.goal_remaining,c.limit),duration(it)) }
                Help(tr(R.string.time_help),tr(R.string.time_help_text))
            }
            Sheet {
                Title(tr(R.string.live_data))
                // The value already says which way it flows, so the title never has to flip while plugged in.
                PairLine(if (l.averageMs>0) tr(R.string.power_average) else if (r.kind==0) tr(R.string.power_drain) else tr(R.string.power_live),
                    l.powerValue,if((l.watts ?: 0.0) > 0) Mint else Blue)
                if (l.averageMs>0) Hint(tr(R.string.power_from_change,timeSpan(l.averageMs)))
                if (l.watts==null) Hint(if (l.noHealthSource) tr(R.string.power_none) else LEARNING_NOTE)
                PairLine(tr(R.string.current),l.ma?.let { (if (it > 0) "+" else "") + it.f(1) + " mA" }
                    ?: l.calibration.availability(false).label)
                PairLine(tr(R.string.voltage),r.mv?.let { mv -> (mv/1000.0).f(3)+" V" } ?: "—")
                PairLine(tr(R.string.temperature),r.temp?.let { it.f()+" °C" } ?: "—",if ((r.temp ?: 0.0) >= c.heat) Amber else White)
                Hint(tr(R.string.updated_at,stamp(r.time)))

            }
            Sheet { Title(if(s.kind==0) tr(R.string.this_use) else tr(R.string.this_charge)); SessionStats(s,true) }
        }
    }
}

@Composable
fun SessionStats(s: Session, live: Boolean = false) {
    PairLine(tr(R.string.level_change),ltr("${s.initial}% → ${s.level}%  (${if (s.level > s.initial) "+" else ""}${s.level - s.initial}%)"))
    PairLine(tr(R.string.recorded_for),timeSpan(s.span))
    val consumed = s.net?.let { it < 0 } ?: (s.kind == 0)
    PairLine(if (consumed) tr(R.string.charge_used) else tr(R.string.charge_added),
        s.net?.let { "${abs(it).f()} mAh" } ?: tr(R.string.not_enough), Mint)
    PairLine(tr(R.string.screen_on),timeSpan(s.screenTime))
    PairLine(tr(R.string.screen_off),timeSpan(s.span - s.screenTime))
    PairLine(tr(R.string.temperature_max),s.maxTemp?.let { "${it.f()} °C" } ?: "—")
    if (s.kind != 0) {
        PairLine(tr(R.string.charge_mode),if (live) modeTitle(s) else recordTitle(s))
        if (modeChanged(s)) Hint(tr(R.string.mode_changed))
        PairLine(tr(R.string.power_max),s.peakW?.let { "${it.f(2)} W" } ?: "—")

    }
}
