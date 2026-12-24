package dev.voltlog.s25

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
private fun DeviceCard(onClick: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val fallback = tr(R.string.this_phone)
    val name = remember(context,fallback) { context.deviceCardName(fallback) }
    Group {
        Row(Modifier.fillMaxWidth().heightIn(min = 91.dp).clickable(onClick = onClick)
            .padding(start = 21.dp,end = 12.dp,top = 11.dp,bottom = 11.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(name,fontSize = 19.sp,lineHeight = 26.sp,fontWeight = FontWeight.Bold)
                Hint("Voltrise")
            }
            RoundIcon(Symbol.BATTERY,Modifier.size(50.dp))
            Chevron()
        }
    }
}

@Composable
fun Preferences(host: BatteryActivity) {
    val app = host.app
    val running by app.monitoring.collectAsStateWithLifecycle()
    val c by app.config.collectAsStateWithLifecycle()
    val sky by app.sky.state.collectAsStateWithLifecycle()
    val near by app.devices.state.collectAsStateWithLifecycle()
    val look by app.landscape.collectAsStateWithLifecycle()
    val update by app.updates.state.collectAsStateWithLifecycle()
    Page {
        DeviceCard { host.show(Screen.ABOUT) }
        Group {
            Box(Modifier.padding(horizontal = 19.dp)) { Toggle(tr(R.string.monitoring),running,Symbol.BATTERY,app::monitor) }
        }
        Group {
            SettingRow(Symbol.BELL,tr(R.string.alerts_title),listOfNotNull(
                if (c.fullAlert) "${c.limit}%" else null,if (c.hotAlert) "${c.heat} °C" else null
            ).joinToString("   ·   ").ifEmpty { tr(if (c.plugAlert) R.string.on else R.string.off) }) { host.show(Screen.REMINDERS) }
            RowDivider()
            SettingRow(Symbol.SHIELD,tr(R.string.background)) { host.show(Screen.ACCESS) }
        }
        Group {
            SettingRow(Symbol.BATTERY,tr(R.string.battery_health)) { host.show(Screen.HEALTH) }
            RowDivider()
            SettingRow(Symbol.HISTORY,tr(R.string.history)) { host.show(Screen.HISTORY) }
            RowDivider()
            SettingRow(Symbol.SAVE,tr(R.string.backup_title)) { host.show(Screen.BACKUP) }
            RowDivider()
            SettingRow(Symbol.REPORT,tr(R.string.usage_today)) { host.show(Screen.USAGE) }
            RowDivider()
            if (BrandCharging.learned.isNotEmpty()) {
                SettingRow(Symbol.PLUG,tr(R.string.charge_names)) { host.show(Screen.NAMES) }
                RowDivider()
            }
            SettingRow(Symbol.TUNE,tr(R.string.advanced)) { host.show(Screen.LINK) }
        }
        Group {
            SettingRow(Symbol.GLOBE,tr(R.string.language_title),Language.current?.own ?: tr(R.string.follow_system)) { host.show(Screen.LANGUAGE) }
            RowDivider()
            SettingRow(Symbol.THEME,tr(R.string.theme_title),tr(look.title)) { host.show(Screen.THEME) }
            RowDivider()
            SettingRow(Symbol.WIDGET,tr(R.string.widget_title)) { host.show(Screen.WIDGETS) }
            RowDivider()
            SettingRow(Symbol.SKY,tr(R.string.sky_title),if (!sky.on) tr(R.string.off) else if (sky.widget != null) tr(R.string.sky_follow_phone) else sky.place?.name ?: tr(R.string.sky_here)) { host.show(Screen.SKY) }
            RowDivider()
            Box(Modifier.padding(horizontal = 19.dp)) {
                Toggle(tr(R.string.devices_switch),near.on,Symbol.PODS) { if (it) host.startDevices() else app.devices.turn(false) }
            }
            RowDivider()
            SettingRow(Symbol.UPDATE,tr(R.string.update_title),update.release?.let { tr(R.string.update_found,it.version) }) { host.show(Screen.UPDATE) }
            RowDivider()
            SettingRow(Symbol.INFO,tr(R.string.about)) { host.show(Screen.ABOUT) }
        }
        Box(Modifier.padding(horizontal = 19.dp)) {
            Help(tr(R.string.monitoring_help),tr(R.string.monitoring_help_text))
        }
    }
}
@Composable
fun About(host: BatteryActivity) {
    val app = host.app
    val peak by remember(app) { app.dao.wiredPeak() }.collectAsStateWithLifecycle(initialValue = null)
    var enabled by remember { mutableStateOf(app.prefs.getBoolean("developer",false)) }
    var taps by remember { mutableIntStateOf(0) }
    var last by remember { mutableLongStateOf(0) }
    Page {
        Sheet {
            AppMark(Modifier.size(64.dp))
            Logo(height = 34.sp)
            Box(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable {
                val now = android.os.SystemClock.elapsedRealtime()
                taps = if (now-last > 2000) 1 else taps+1
                last = now
                if (taps == 7) {
                    app.prefs.edit().putBoolean("developer",true).apply()
                    enabled = true
                }
            }, contentAlignment=Alignment.CenterStart) {
                PairLine(tr(R.string.version),app.versionLabel())
            }
            PairLine(tr(R.string.device),Build.MODEL)
            PairLine(tr(R.string.system),"Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}")
            CapacityRow(app)
            Help(tr(R.string.peak_seen),tr(R.string.peak_text),
                peak?.let { "${it.f(2)} W" } ?: tr(R.string.no_record))
        }
        Group {
            SettingRow(Symbol.BULB,tr(R.string.guide_title)) { host.show(Screen.GUIDE) }
            RowDivider()
            SettingRow(Symbol.TALK,tr(R.string.feedback_title)) { host.show(Screen.FEEDBACK) }
            RowDivider()
            SettingRow(Symbol.REPORT,tr(R.string.detection)) { host.show(Screen.RECOGNITION) }
        }
        Sheet {
            Title(tr(R.string.privacy))
            Hint(tr(R.string.privacy_note))
            Help(tr(R.string.privacy_help),tr(R.string.privacy_text))
        }
        if (enabled) Group {
            SettingRow(Symbol.TUNE,tr(R.string.debug_title),tr(R.string.developer_on)) { host.show(Screen.DEBUG) }
            RowDivider()
            SettingRow(Symbol.SHIELD,tr(R.string.developer_off),tr(R.string.developer_off_note)) {
                app.prefs.edit().putBoolean("developer",false).apply()
                enabled = false
                taps = 0
            }
        }
    }
}

@Composable
fun Reminders(host: BatteryActivity) {
    val app = host.app
    val c by app.config.collectAsStateWithLifecycle()
    val live by app.live.collectAsStateWithLifecycle()
    Page {
        if (!host.allowed) Group {
            SettingRow(Symbol.BELL,tr(R.string.notify_allow),tr(R.string.notify_needed)) { host.notifications() }
        }
        Group {
            Box(Modifier.padding(horizontal = 19.dp)) {
                Toggle(tr(R.string.goal_level),c.fullAlert,Symbol.BATTERY) { app.configure(c.copy(fullAlert = it)) }
            }
            AnimatedVisibility(visible = c.fullAlert) {
                SystemRange(tr(R.string.goal_level),c.limit,50,100,"%") { app.configure(app.config.value.copy(limit = it)) }
            }
        }
        Group {
            Box(Modifier.padding(horizontal = 19.dp)) {
                Toggle(tr(R.string.heat_alert),c.hotAlert,Symbol.BELL) { app.configure(c.copy(hotAlert = it)) }
            }
            AnimatedVisibility(visible = c.hotAlert) {
                SystemRange(tr(R.string.heat_alert),c.heat,32,50," °C") { app.configure(app.config.value.copy(heat = it)) }
            }
        }
        Group {
            Box(Modifier.padding(horizontal = 19.dp)) {
                Toggle(tr(R.string.plug_alert),c.plugAlert,Symbol.PLUG) { app.configure(c.copy(plugAlert = it)) }
            }
        }
        Group {
            Box(Modifier.padding(horizontal = 19.dp)) {
                Toggle(tr(R.string.lock_bar),c.lockBar,Symbol.BATTERY) { app.configure(c.copy(lockBar = it)) }
            }
            // The same picture as in the notification, as long as a charger is connected.
            val charging = live?.takeIf { it.raw.kind != 0 }
            AnimatedVisibility(visible = c.lockBar) {
                Column(Modifier.padding(start = 19.dp,end = 19.dp,bottom = 17.dp),verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (charging != null) AndroidView({ android.widget.FrameLayout(it) },Modifier.fillMaxWidth().testTag("bar")) { box ->
                        val view = chargeBar(box.context,charging)
                        if (box.childCount == 0) box.addView(view.apply(box.context,box)) else view.reapply(box.context,box.getChildAt(0))
                    }
                    Hint(tr(R.string.lock_bar_note))
                }
            }
        }
        Box(Modifier.padding(horizontal = 19.dp)) {
            Help(tr(R.string.alerts_help),tr(R.string.alerts_help_text))
        }
        Group {
            SettingRow(Symbol.TUNE,tr(R.string.notify_kinds)) { host.notifications() }
        }
    }
}
// Both pictures, each the way it looks with some of the charge used.
@Composable
fun ThemePage(app: VoltApp) {
    val chosen by app.landscape.collectAsStateWithLifecycle()
    Page {
        for (l in Landscape.entries) {
            val on = l == chosen
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Panel)
                .border(2.5.dp,if (on) Blue else Color.Transparent,RoundedCornerShape(26.dp))
                .selectable(selected = on,role = Role.RadioButton) { app.choose(l) }.testTag("theme${l.name}").padding(12.dp)) {
                Horizon(.6f,false,Modifier.fillMaxWidth().aspectRatio(1.72f).clip(RoundedCornerShape(16.dp)).mirrored(),calm = true,look = l)
                Row(Modifier.padding(start = 6.dp,end = 4.dp,top = 11.dp),verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(l.title),Modifier.weight(1f),fontSize = 18.sp,lineHeight = 25.sp,fontWeight = FontWeight.SemiBold)
                    RadioButton(selected = on,onClick = null)
                }
                Box(Modifier.padding(start = 6.dp,end = 6.dp,top = 3.dp,bottom = 4.dp)) { Hint(tr(l.note)) }
            }
        }
        Box(Modifier.padding(horizontal = 19.dp)) { Hint(tr(R.string.theme_note)) }
    }
}
// The launcher icon, cropped to the part a launcher shows.
@Composable
fun AppMark(modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(30)),contentAlignment = Alignment.Center) {
        for (layer in intArrayOf(R.drawable.mark_back,R.drawable.mark))
            Image(painterResource(layer),null,Modifier.fillMaxSize().scale(1.5f))
    }
}

@Composable
fun Intro(host: BatteryActivity,start: () -> Unit) {
    Page {
        Column(Modifier.padding(start = 19.dp,end = 19.dp,top = 34.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AppMark(Modifier.size(64.dp))
            Logo(height = 42.sp)
            Text(tr(R.string.intro),color = Dim,fontSize = 15.sp)
        }
        AccessGuide(host)
        Box(Modifier.padding(horizontal = 19.dp)) {
            Hint(tr(R.string.intro_note))
        }
        Button(onClick = start,modifier = Modifier.fillMaxWidth().padding(horizontal = 19.dp).heightIn(min = 52.dp)) {
            Text(tr(R.string.monitoring_start),fontSize = 17.sp,fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun AccessGuide(host: BatteryActivity) {
    val guide = remember { backgroundGuide(Build.MANUFACTURER,Build.BRAND) }
    Group {
        SettingRow(Symbol.BELL,tr(R.string.notifications),if (host.allowed) tr(R.string.allowed) else tr(R.string.notify_allow_note)) { host.notifications() }
        RowDivider()
        SettingRow(Symbol.SHIELD,tr(R.string.background_allow),if (host.unrestricted) tr(R.string.on) else tr(R.string.turn_on)) {
            if (host.unrestricted) host.batterySettings() else host.optimize()
        }
        RowDivider()
        if (guide.samsung) SettingRow(Symbol.BATTERY,guide.title,tr(R.string.open_battery)) { host.batterySettings() }
        else SettingRow(Symbol.BATTERY,guide.title,tr(R.string.open_app_info)) { host.appSettings() }
    }
    Sheet {
        Title(tr(R.string.background_how))
        guide.steps.forEachIndexed { i,step ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${i+1}.",color=Blue,fontSize=15.sp,lineHeight=21.sp)
                Text(step,fontSize=15.sp,lineHeight=21.sp)
            }
        }
        if (!guide.samsung) Hint(tr(R.string.background_note))
    }
}

@Composable
internal fun RecordingSummary(app: VoltApp) {
    val gaps by app.recordingHistory.gaps.collectAsStateWithLifecycle()
    val install = remember(app) { app.packageManager.getPackageInfo(app.packageName,0).firstInstallTime }
    val now = System.currentTimeMillis()
    val recent = gaps.filter { it.end > maxOf(install,now - 7 * DAY_MS) && it.end <= now }
    val days = recentDays(install,now)
    Sheet {
        val last = recent.lastOrNull()
        if (last == null) Title(tr(R.string.week_complete,days))
        else {
            Title(tr(R.string.week_gaps,days,recent.size))
            Hint("${tr(R.string.last_time)} " + gapRange(last,withDate=true))
            Text(last.reason.detail,fontSize=15.sp,lineHeight=21.sp)
        }
    }
}

@Composable
fun ShizukuPanel(app: VoltApp) {
    val state by app.bridge.state.collectAsStateWithLifecycle()
    Title(tr(R.string.shizuku_optional))
    Hint(tr(R.string.shizuku_fine),Mint)
    PairLine(tr(R.string.connection),tr(state.status),if (state.ready) Mint else Amber)
    if (android.os.Build.VERSION.SDK_INT >= 37) {
        Help(tr(R.string.connection_help),tr(R.string.connection_help_text))
    }
    if (state.ready) {
        Hint(tr(R.string.shizuku_on))
        if (state.status == R.string.link_binder) TextButton(onClick = { app.bridge.checkLink(true) }) { Text(tr(R.string.retry_main)) }
    }
    else {
        Help(tr(R.string.connect_how),tr(R.string.connect_how_text))
        val context = androidx.compose.ui.platform.LocalContext.current
        Button(onClick = {
            app.bridge.checkLink(true)
            val status = app.bridge.state.value.status
            if (status == R.string.link_start) {
                val start = app.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                android.app.AlertDialog.Builder(context).setTitle(tr(R.string.shizuku_missing))
                    .setMessage(tr(R.string.shizuku_missing_text))
                    .setNegativeButton(tr(R.string.close),null)
                    .apply {
                        if (start != null) setPositiveButton(tr(R.string.shizuku_open)) { _,_ ->
                            runCatching { context.startActivity(start) }.onFailure {
                                android.widget.Toast.makeText(context,tr(R.string.shizuku_open_hand),android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                    }.show()
            } else android.widget.Toast.makeText(context,tr(status),android.widget.Toast.LENGTH_SHORT).show()
        }) { Text(tr(R.string.shizuku_connect)) }
    }
}
