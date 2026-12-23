package dev.voltlog.s25

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*

private data class Report(val raw: Raw?, val properties: String, val monitor: String?)
internal fun copyText(app: VoltApp, text: String) {
    val clip = ClipData.newPlainText("Voltrise",text)
    clip.description.extras = android.os.PersistableBundle().apply {
        putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE,true)
    }
    app.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

@Composable
fun DebugPage(app: VoltApp) {
    val c by app.config.collectAsStateWithLifecycle()
    val cal by app.calibration.collectAsStateWithLifecycle()
    val link by app.bridge.state.collectAsStateWithLifecycle()
    val freshDump by app.bridge.dump.collectAsStateWithLifecycle()
    val problem by app.bridge.error.collectAsStateWithLifecycle()
    val savedPeak by app.peak.collectAsStateWithLifecycle()
    val life = LocalLifecycleOwner.current
    val probe = remember { Probe(app) }
    var frozen by remember { mutableStateOf(false) }
    var showSerial by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var report by remember { mutableStateOf<Report?>(null) }
    var heldDump by remember { mutableStateOf<Dump?>(null) }
    var captured by remember { mutableStateOf<Calibration?>(null) }
    val dump = if (!link.ready) null else if (frozen) heldDump else freshDump
    val v = if (frozen) captured ?: cal else cal
    LaunchedEffect(link.ready) { if (link.ready) app.bridge.refreshDump() }
    LaunchedEffect(frozen,refresh,showSerial,life) {
        life.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!frozen) while (isActive) {
                report = withContext(Dispatchers.IO) {
                    val last = app.live.value
                    Report(probe.read(),probe.properties(showSerial),last?.let {
                        "${stamp(it.raw.time)}  ·  ${it.charge.text}  ${it.charge.source.label}"
                    })
                }
                delay(3000)
            }
        }
    }
    val raw = report?.raw
    val calibration = buildString {
        appendLine("电流单位    ${v.scale(c).label}  ·  ${if (c.scale == Scale.AUTO) "自动" else "手动"}")
        appendLine("电流方向    ${v.polarity(c).label}  ·  ${if (c.direction == Polarity.AUTO) "自动" else "手动"}")
        appendLine("充电 / 放电方向票    ${v.into} / ${v.out}")
        appendLine("双向核对    ${if (v.both) "一致" else "未完成或不一致"}")
        appendLine("电量变化核对方向    ${if (v.counterDirection == Polarity.AUTO) "待核对" else v.counterDirection.label}")
        appendLine("单位与电量计交叉核对    ${if (v.counterChecked) "通过" else "待核对"}")
        append("换算电流    ${v.current(raw?.current,c)?.takeIf { v.trusted(c) }?.f(2) ?: "—"} mA")
    }
    val details = report?.properties.orEmpty()
    val dumpText = dump?.let { "dumpsys battery  ·  ${stamp(it.at)}\nShell property #10 = ${it.shellHealth ?: "不可用"}\n${it.text}" }
    Page {
        Sheet {
            Title("读数快照")
            Hint("先拔线，再分别接入不同充电头。用「冻结」暂停本页刷新，后台仍继续采集。")
            PairLine("系统读数",raw?.let { "${stamp(it.time)}  ·  ${it.reportedPercent}  ${it.statusLabel}" } ?: "等待读取")
            report?.monitor?.let { PairLine("监测电量",it) }
            PairLine("电荷量原值",raw?.counterSource ?: "未提供")
            PairLine("剩余电荷量",if (v.relative) "只看变化" else if (v.rejected) "不可用" else raw?.counter?.let { "$it µAh" } ?: "未提供")
            PairLine("CURRENT_NOW 原值",raw?.current?.toString() ?: "—",Mint)
            PairLine("协商上限",raw?.limit?.let { "${it.f(2)} W" } ?: "未提供")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = {
                    if (!frozen) { heldDump = freshDump; captured = cal }
                    frozen = !frozen
                },enabled = report != null) { Text(if (frozen) "继续刷新" else "冻结") }
                OutlinedButton(onClick = {
                    frozen = false
                    refresh++
                    app.bridge.refreshDump()
                }) { Text("立即刷新") }
            }
            Button(onClick = {
                val safeDetails = details.lineSequence().map {
                    if (it.startsWith("11  SERIAL_NUMBER")) "11  SERIAL_NUMBER = [已隐藏]" else it
                }.joinToString("\n")
                copyText(app,listOfNotNull(raw?.report(),report?.monitor?.let { "监测电量  $it" },
                    calibration,"BatteryManager\n$safeDetails",dumpText)
                    .joinToString("\n\n"))
            },enabled = raw != null,modifier = Modifier.fillMaxWidth()) { Text("复制本次调试报告") }
            Hint("复制会包含系统原始字段。分享前检查序列号等标识信息，遮住敏感内容。",Amber)
        }
        Sheet {
            Title("电流校验")
            RawText(calibration)
            Hint("在监测开启时，分别正常充电和拔线使用至少 15 秒。两组票数都 ≥ 3 表示充电为正，都 ≤ −3 表示充电为负。小读数的单位可能需要数分钟才可核对。")
            Hint("原始电流单位")
            Segments(Scale.entries.map { it.label },c.scale.ordinal) { app.configure(c.copy(scale = Scale.entries[it])) }
            Hint("原始电流方向")
            Segments(Polarity.entries.map { it.label },c.direction.ordinal) { app.configure(c.copy(direction = Polarity.entries[it])) }
            Hint("只在核实后更改。手动选择优先，旧历史不会重算。")
            TextButton(onClick = {
                frozen = false
                app.learn(Calibration())
                app.configure(c.copy(scale = Scale.AUTO,direction = Polarity.AUTO))
            }) { Text("重新自动校验") }
        }
        Sheet {
            Title("广播全部字段")
            RawText(raw?.report() ?: "未收到 ACTION_BATTERY_CHANGED")
        }
        Sheet {
            Title("BatteryManager 原始属性")
            RawText(details)
            if (!frozen) Toggle("显示电池序列号",showSerial) {
                report = null
                showSerial = it
            }
            Hint("SecurityException 表示无权限。负极值通常表示设备不支持。第 10 项为 SOH，health 状态码不参与换算。")
        }
        Sheet {
            Title("Shizuku 原文")
            if (!link.ready) Hint("可在设置的进阶功能中连接。")
            else {
                problem?.let { Hint(it,Amber) }
                RawText(dumpText ?: "等待读取 dumpsys battery…")
                Hint("系统报告和电池广播的更新时间可能不同，以各自时间戳为准。")
            }
        }
        savedPeak?.let { text ->
            Sheet {
                var expanded by remember { mutableStateOf(false) }
                Title("最近接电 · 档位证据")
                Hint(text.lineSequence().take(2).joinToString("\n"))
                Row {
                    TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "收起" else "展开快照") }
                    TextButton(onClick = { copyText(app,text) }) { Text("复制快照") }
                }
                if (expanded) RawText(text)
            }
        }
        if (!app.prefs.getBoolean("privateLive",false)) Sheet {
            Title("锁屏仍显示实时监测？")
            Hint("仅在锁屏仍能看到常驻通知时使用。会替换实时监测通知类别，保留两种提醒。")
            Button(onClick = {
                app.prefs.edit().putBoolean("privateLive",true).apply()
                if (app.running.value) app.startService(android.content.Intent(app,CollectorService::class.java)
                    .setAction(CollectorService.PRIVATE_CHANNEL))
                refresh++
            }) { Text("更换实时监测通知类别") }
        }
        Sheet { Mapping(app,c,raw?.extras.orEmpty() + dump?.fields.orEmpty().mapKeys { "dump/${it.key}" }) }
    }
}

@Composable
private fun RawText(text: String) {
    SelectionContainer {
        Text(text,fontFamily = FontFamily.Monospace,fontSize = 14.sp,lineHeight = 19.sp,color = White)
    }
}

@Composable
private fun Mapping(app: VoltApp,c: Config,fields: Map<String,String>) {
    var choosing by remember { mutableStateOf(false) }
    var types by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf<Pair<String,String>?>(null) }
    var mode by remember { mutableStateOf(Mode.SUPER2) }
    Title("本机充电字段映射")
    Hint("仅给已反复核实的三星专有字段设置映射。按字段名与原值精确匹配，优先于功率推测。更改后请重新插线。")
    c.rules.forEach { r ->
        HorizontalDivider()
        Hint("${r.key} = ${r.value}  →  ${r.mode.label}",Mint)
        TextButton(onClick = { app.configure(c.copy(rules = c.rules - r)) }) { Text("删除这条映射") }
    }
    Box {
        OutlinedButton(onClick = { choosing = true },enabled = fields.isNotEmpty()) {
            Text(source?.let { "${it.first} = ${it.second}" } ?: "选择当前字段和原值")
        }
        DropdownMenu(expanded = choosing,onDismissRequest = { choosing = false },
            modifier = Modifier.heightIn(max = 320.dp)) {
            fields.toSortedMap().forEach { (k,v) ->
                DropdownMenuItem(text = { Text("$k = $v",fontSize = 14.sp) },onClick = {
                    source = k to v; choosing = false
                })
            }
        }
    }
    Box {
        OutlinedButton(onClick = { types = true }) { Text(mode.label) }
        DropdownMenu(expanded = types,onDismissRequest = { types = false }) {
            Mode.entries.drop(1).forEach { m -> DropdownMenuItem(text = { Text(m.label) },
                onClick = { mode = m; types = false }) }
        }
    }
    Button(enabled = source != null,onClick = {
        source?.let { (k,v) ->
            app.configure(c.copy(rules = listOf(Rule(k,v,mode)) + c.rules.filterNot { it.key == k && it.value == v }))
            source = null
        }
    }) { Text("保存映射") }
}
