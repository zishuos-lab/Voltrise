package dev.voltlog.s25

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*

@Composable
fun UsagePage(host: BatteryActivity) {
    val app = host.app
    val design by app.design.collectAsStateWithLifecycle()
    val state by app.bridge.state.collectAsStateWithLifecycle()
    val info by app.bridge.ranking.collectAsStateWithLifecycle()
    var day by remember { mutableStateOf(Daily.dayOf(System.currentTimeMillis())) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(state.ready,lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (state.ready) {
                day = Daily.dayOf(System.currentTimeMillis())
                app.bridge.refreshUsage()
                delay(30000)
            }
        }
    }
    val daily = info.day?.takeIf { it.day == day }
    val totals = daily?.totals.orEmpty()
    LazyColumn(contentPadding = PagePadding,
        verticalArrangement = Arrangement.spacedBy(0.dp)) {
        if (!state.ready) {
            item { Sheet {
                SettingRow(Symbol.REPORT,"打开系统电池用量") { host.batterySettings() }
            } }
        } else {
            item {
                Sheet {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Hint("应用合计 · 系统估算")
                            Text(if (totals.isEmpty()) "— mAh" else "${totals.sumOf { it.mah }.f()} mAh",
                                fontSize = 26.sp,fontWeight = FontWeight.Bold,color = Mint)
                        }
                        OutlinedButton(enabled = !info.busy,onClick = { app.bridge.refreshUsage(true) }) { Text("刷新") }
                    }
                    if (info.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    info.error?.let { Hint("暂时无法读取应用耗电，请稍后重试。",Amber) }
                    if (daily != null) {
                        PairLine("今日覆盖","${stamp(daily.start)} – ${stamp(daily.end)}")
                        if (daily.resets > 0) Hint("系统已重置统计 ${daily.resets} 次，部分时段可能缺失。",Amber)
                    }
                    val basis = design.label?.let { "百分比按 $it 的设计容量换算。" }
                        ?: "还不知道电池容量，先显示耗电量（mAh）。"
                    Help("应用耗电怎么算？","按本地日期统计，约 15 分钟更新一次。${basis}共用同一系统编号的应用会合并显示。")
                    if (totals.isEmpty() && !info.busy && info.error == null)
                        Hint("正在建立今天的用量基线。拔线使用一段时间后刷新。",Blue)
                }
            }
            item { Spacer(Modifier.height(20.dp)) }
            itemsIndexed(totals,key = { _,item -> item.uid }) { index, item ->
                val top = if (index == 0) 26.dp else 0.dp
                val bottom = if (index == totals.lastIndex) 26.dp else 0.dp
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(top,top,bottom,bottom)).background(Panel)) {
                    if (index > 0) RowDivider()
                    DrainRow(app,item,true)
                }
            }
        }
    }
}

private data class Installed(val name: String,val icon: androidx.compose.ui.graphics.ImageBitmap)

@Composable
fun DrainRow(app: VoltApp,entry: Drain,detail: Boolean) {
    val pkg = entry.names.substringBefore(" + ")
    val installed by produceState<Installed?>(null,pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val pm = app.packageManager
                val info = pm.getApplicationInfo(pkg,0)
                Installed(pm.getApplicationLabel(info).toString(),
                    info.loadIcon(pm).toBitmap(108,108).asImageBitmap())
            }.getOrNull()
        }
    }
    val item = installed
    val design by app.design.collectAsStateWithLifecycle()
    val percent = design.mah?.let { entry.mah * 100 / it }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 19.dp,vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (item != null) Image(item.icon,null,Modifier.size(28.dp))
        else RoundIcon(Symbol.REPORT)
        Spacer(Modifier.width(15.dp))
        Column(Modifier.weight(1f)) {
            Text(item?.name ?: pkg.ifEmpty { "UID ${entry.uid}" },fontSize = 17.sp)
            if (detail && (item != null || " + " in entry.names)) Text(entry.names,color = Dim,fontSize = 14.sp,
                lineHeight = 16.sp)
        }
        Spacer(Modifier.width(6.dp))
        Column(horizontalAlignment = Alignment.End) {
            if (percent == null) Text(entry.mah.f(2) + " mAh",fontSize = 16.sp)
            else {
                Text(if (percent in 0.0..0.049999) "<0.1%" else percent.f(1)+"%",fontSize = 16.sp)
                if (detail) Hint(entry.mah.f(2) + " mAh")
            }
        }
    }
}
