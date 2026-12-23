package dev.voltlog.s25

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
private fun DeviceCard(onClick: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val fallback = deviceText("这台手机")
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
    Page {
        DeviceCard { host.show(Screen.ABOUT) }
        Group {
            Box(Modifier.padding(horizontal = 19.dp)) { Toggle("持续监测",running,Symbol.BATTERY,app::monitor) }
        }
        Group {
            SettingRow(Symbol.BELL,"充电和温度提醒",listOfNotNull(
                if (c.fullAlert) "${c.limit}%" else null,if (c.hotAlert) "${c.heat} °C" else null
            ).joinToString("   ·   ").ifEmpty { "已关闭" }) { host.show(Screen.REMINDERS) }
            RowDivider()
            SettingRow(Symbol.SHIELD,"后台运行") { host.show(Screen.ACCESS) }
        }
        Group {
            SettingRow(Symbol.BATTERY,"电池健康") { host.show(Screen.HEALTH) }
            RowDivider()
            SettingRow(Symbol.HISTORY,"历史记录") { host.show(Screen.HISTORY) }
            RowDivider()
            SettingRow(Symbol.SAVE,"备份和恢复") { host.show(Screen.BACKUP) }
            RowDivider()
            SettingRow(Symbol.REPORT,"今日应用耗电") { host.show(Screen.USAGE) }
            RowDivider()
            if (BrandCharging.learned.isNotEmpty()) {
                SettingRow(Symbol.PLUG,"充电名称") { host.show(Screen.NAMES) }
                RowDivider()
            }
            SettingRow(Symbol.TUNE,"进阶功能") { host.show(Screen.LINK) }
        }
        Group {
            SettingRow(Symbol.SKY,"天气风景",if (!sky.on) "已关闭" else if (sky.widget != null) deviceText("跟随手机天气") else sky.place?.name ?: "当前位置") { host.show(Screen.SKY) }
            RowDivider()
            SettingRow(Symbol.INFO,"关于 Voltrise") { host.show(Screen.ABOUT) }
        }
        Box(Modifier.padding(horizontal = 19.dp)) {
            Help("持续监测会记录什么？","亮屏时约每 3 秒读取一次电池状态，熄屏后通常每分钟一次。关闭监测会结束本次记录，已保存的历史会保留。")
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
            Title("Voltrise")
            Box(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable {
                val now = android.os.SystemClock.elapsedRealtime()
                taps = if (now-last > 2000) 1 else taps+1
                last = now
                if (taps == 7) {
                    app.prefs.edit().putBoolean("developer",true).apply()
                    enabled = true
                }
            }, contentAlignment=Alignment.CenterStart) {
                PairLine("版本号",app.versionLabel())
            }
            PairLine("设备",Build.MODEL)
            PairLine("系统","Android ${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}")
            CapacityRow(app)
            Help("测到的最高充电功率","只看已经结束的有线充电记录。这是实际进入电池的功率，通常会低于充电头上标的数字。",
                peak?.let { "${it.f(2)} W" } ?: "还没有记录")
        }
        Group {
            SettingRow(Symbol.REPORT,"识别情况") { host.show(Screen.RECOGNITION) }
        }
        Sheet {
            Title("数据与隐私")
            Hint(deviceText("记录仅保存在手机上。曲线保留 30 天，充电记录长期保存。"))
            Help("哪些数据会保留？",deviceText("电池记录不会上传。只有开启「天气风景」后才会联网查天气，会发送大致位置或你选的城市；跟随手机天气时，直接读取手机天气小组件上的文字。进阶功能需单独授权才能读取应用耗电。卸载或清除数据会移除本机记录，请先在「备份和恢复」里导出。"))
        }
        if (enabled) Group {
            SettingRow(Symbol.TUNE,"真机调试","开发者模式已开启") { host.show(Screen.DEBUG) }
            RowDivider()
            SettingRow(Symbol.SHIELD,"关闭开发者模式","隐藏真机调试，不影响记录") {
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
    Page {
        if (!host.allowed) Group {
            SettingRow(Symbol.BELL,"允许通知","需要通知权限才能显示提醒") { host.notifications() }
        }
        Group {
            Box(Modifier.padding(horizontal = 19.dp)) {
                Toggle("目标电量",c.fullAlert,Symbol.BATTERY) { app.configure(c.copy(fullAlert = it)) }
            }
            AnimatedVisibility(visible = c.fullAlert) {
                SystemRange("目标电量",c.limit,50,100,"%") { app.configure(app.config.value.copy(limit = it)) }
            }
        }
        Group {
            Box(Modifier.padding(horizontal = 19.dp)) {
                Toggle("电池高温",c.hotAlert,Symbol.BELL) { app.configure(c.copy(hotAlert = it)) }
            }
            AnimatedVisibility(visible = c.hotAlert) {
                SystemRange("电池高温",c.heat,32,50," °C") { app.configure(app.config.value.copy(heat = it)) }
            }
        }
        Box(Modifier.padding(horizontal = 19.dp)) {
            Help("提醒什么时候会响？","电量达到目标时提醒拔线，每次充电提醒一次。高温提醒在温度降到设定值以下 2 °C 后恢复。充电上限由系统控制。")
        }
        Group {
            SettingRow(Symbol.TUNE,"通知类别和声音") { host.notifications() }
        }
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
            Text("Voltrise",fontSize = 30.sp,fontWeight = FontWeight.Bold,lineHeight = 40.sp)
            Text(deviceText("记录电量变化和每次充电情况。所有记录仅保存在此手机上。"),color = Dim,fontSize = 15.sp)
        }
        AccessGuide(host)
        Box(Modifier.padding(horizontal = 19.dp)) {
            Hint("首次使用时，请先拔线使用约 15 秒，再插线充电。")
        }
        Button(onClick = start,modifier = Modifier.fillMaxWidth().padding(horizontal = 19.dp).heightIn(min = 52.dp)) {
            Text("开始监测",fontSize = 17.sp,fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun AccessGuide(host: BatteryActivity) {
    val guide = remember { backgroundGuide(Build.MANUFACTURER,Build.BRAND) }
    Group {
        SettingRow(Symbol.BELL,"通知",if (host.allowed) "已允许" else "允许通知以接收提醒") { host.notifications() }
        RowDivider()
        SettingRow(Symbol.SHIELD,"允许后台运行",if (host.unrestricted) "已开启" else "去开启") {
            if (host.unrestricted) host.batterySettings() else host.optimize()
        }
        RowDivider()
        if (guide.samsung) SettingRow(Symbol.BATTERY,guide.title,"打开电池设置") { host.batterySettings() }
        else SettingRow(Symbol.BATTERY,guide.title,"打开应用信息") { host.appSettings() }
    }
    Sheet {
        Title("怎样保持后台运行？")
        guide.steps.forEachIndexed { i,step ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${i+1}.",color=Blue,fontSize=15.sp,lineHeight=21.sp)
                Text(step,fontSize=15.sp,lineHeight=21.sp)
            }
        }
        if (!guide.samsung) Hint(deviceText("不同手机的菜单名字可能不一样。Voltrise 无法查看这些开关，请在系统设置里确认。"))
    }
}

@Composable
internal fun RecordingSummary(app: VoltApp) {
    val gaps by app.recordingHistory.gaps.collectAsStateWithLifecycle()
    val install = remember(app) { app.packageManager.getPackageInfo(app.packageName,0).firstInstallTime }
    val now = System.currentTimeMillis()
    val recent = gaps.filter { it.end > maxOf(install,now - 7 * DAY_MS) && it.end <= now }
    val period = "最近 ${recentDays(install,now)} 天"
    Sheet {
        val last = recent.lastOrNull()
        if (last == null) Title("${period}记录完整")
        else {
            Title("${period}记录中断了 ${recent.size} 次")
            Hint("最近一次 · " + gapRange(last,withDate=true))
            Text(last.reason.detail + "。",fontSize=15.sp,lineHeight=21.sp)
        }
    }
}

@Composable
fun ShizukuPanel(app: VoltApp) {
    val state by app.bridge.state.collectAsStateWithLifecycle()
    Title("Shizuku · 可选")
    Hint("不装也不影响使用",Mint)
    PairLine("连接状态",state.status,if (state.ready) Mint else Amber)
    if (android.os.Build.VERSION.SDK_INT >= 37) {
        Help("连接遇到问题？","Android 17 / One UI 9 上请使用支持当前固件的 Shizuku。若扩展服务启动超时，已授权时会自动尝试备用读取。基础监测可独立运行。")
    }
    if (state.ready) {
        Hint("已启用电池原始报告、SOH 读取尝试和今日应用耗电。可在 Shizuku 中撤销授权。")
        if (state.status.contains("Binder")) TextButton(onClick = { app.bridge.checkLink(true) }) { Text("重试主连接") }
    }
    else {
        Help("如何连接？",deviceText("安装 Shizuku 13 或更新版，在开发者选项中开启无线调试，完成配对并启动。重启手机后需重新启动 Shizuku。"))
        val context = androidx.compose.ui.platform.LocalContext.current
        Button(onClick = {
            app.bridge.checkLink(true)
            val status = app.bridge.state.value.status
            if (status == "请先启动 Shizuku") {
                val start = app.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                android.app.AlertDialog.Builder(context).setTitle("未连接到 Shizuku")
                    .setMessage("请在 Shizuku 中完成配对并点「启动」。确认正在运行后，回到这里再次请求授权。仅查看电池健康、温度和充电记录可以跳过此步骤。")
                    .setNegativeButton("关闭",null)
                    .apply {
                        if (start != null) setPositiveButton("打开 Shizuku") { _,_ ->
                            runCatching { context.startActivity(start) }.onFailure {
                                android.widget.Toast.makeText(context,"请手动打开 Shizuku",android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                    }.show()
            } else android.widget.Toast.makeText(context,status,android.widget.Toast.LENGTH_SHORT).show()
        }) { Text("连接并请求授权") }
    }
}
