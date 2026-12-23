package dev.voltlog.s25

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

internal const val LEARNING_NOTE = "一般要几分钟，拔线用一会儿会更快"
internal val Live.powerLabel get() = if (averageMs > 0) "平均功率" else "实时功率"
internal val Live.powerValue get() = if (watts != null) powerText(watts) else calibration.availability(false,calibration.withoutPower).label
internal val Live.hasMeter get() = raw.counter != null && (calibration.moving || calibration.counterActive) && !calibration.rejected
internal val Live.noHealthSource get() = soh == null && ma == null && !hasMeter &&
    calibration.availability(false,calibration.withoutPower) == Availability.ABSENT

internal fun recognitionRows(l: Live?, stats: CapacityStats): List<Pair<String,Availability>> {
    val profile = l?.calibration ?: Calibration()
    val signal = l?.session?.spans?.lastOrNull()?.signal
    val named = l != null && signal != null && (BrandCharging.named(Build.MANUFACTURER,signal) != null ||
        modeTitle(l.session) == "USB 已连接")
    return listOf(
        "电量" to profile.availability(l != null),
        "温度" to profile.availability(l?.raw?.temp != null),
        "功率" to profile.availability(l?.watts != null,profile.withoutPower),
        "电荷量" to profile.availability(l?.hasMeter == true),
        "电池容量" to if (stats.check) Availability.LEARNING else profile.availability(stats.design.mah != null),
        "健康度" to when {
            stats.health(l?.soh) != null -> Availability.READY
            l?.noHealthSource == true -> Availability.ABSENT
            else -> Availability.LEARNING
        },
        "充电名称" to if (l == null || l.raw.kind == 0 || l.session.span < 10000)
            Availability.LEARNING else profile.availability(named)
    )
}

// Strict allow-list. Never include extras, device name, debug reports or user labels.
internal fun recognitionReport(l: Live?, stats: CapacityStats, c: Config, version: String): String = buildString {
    appendLine("Voltrise $version · 识别报告")
    appendLine("型号 ${Build.MODEL} · Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}")
    for ((title,status) in recognitionRows(l,stats)) appendLine("$title  ${status.label}")
    if (l == null) { appendLine("尚无监测读数"); return@buildString }
    val r = l.raw
    val p = l.calibration
    appendLine("电量 ${r.reportedLevel}/${r.reportedScale} · 温度 ${r.temp ?: "—"} °C · 电源 ${r.plugged} · 状态 ${r.status}")
    appendLine("CURRENT_NOW = ${r.current ?: "—"} · ${p.scale(c).label} · ${p.polarity(c).label} · 倍数 ${p.factor}")
    appendLine("CHARGE_COUNTER = ${r.originalCounter ?: "—"} · ${p.unit.label} · " +
        when { p.rejected -> "不可用"; p.relative -> "只看变化"; p.moving || p.counterActive -> "有变化"; else -> "待核对" })
    appendLine("VOLTAGE = ${r.originalVoltage ?: "—"} · ${p.voltage.label}")
    appendLine("设计容量 ${stats.design.mah ?: "—"} mAh · 参考容量 ${p.reference ?: "—"} mAh · SOH ${l.soh ?: "—"}")
    appendLine("${l.powerLabel} ${l.powerValue} · 平均窗口 ${l.averageMs/1000} 秒")
    appendLine("电流核对 ${if (p.established) "通过" else "待核对"} · 手动单位 ${c.scale.label} · 手动方向 ${c.direction.label}")
    appendLine("核对次数 ${p.checks} · 充电票 ${p.into} · 放电票 ${p.out} · 已观察 ${p.observed/1000} 秒")
}

@Composable
fun RecognitionPage(app: VoltApp) {
    val live by app.live.collectAsStateWithLifecycle()
    val stats by app.capacity.collectAsStateWithLifecycle()
    val config by app.config.collectAsStateWithLifecycle()
    val l = live
    Page {
        Sheet {
            if (l == null) Hint("请先在首页开启监测。")
            recognitionRows(l,stats).forEach { (label,status) ->
                PairLine(label,status.label,when (status) {
                    Availability.READY -> Mint
                    Availability.LEARNING -> Blue
                    Availability.ABSENT -> Dim
                })
            }
            if (l != null && l.averageMs > 0) Hint("功率按最近 ${l.averageMs/1000} 秒的电荷量变化取平均。")
            if (l?.calibration?.relative == true) Hint("电荷量只能看变化，不能看剩余多少。")
            if (stats.check) Hint("请在电池健康里核对容量。",Amber)
            if (l?.raw?.kind == 0) Hint("接上充电器后才能识别充电名称。")
            if (recognitionRows(l,stats).any { it.second == Availability.LEARNING }) Help("为什么还在了解？","$LEARNING_NOTE。观察满 15 分钟仍然读不到时，会显示「这台设备不提供」。之后有了读数，还会自动更新。")
        }
        Sheet {
            Hint("报告包含型号、系统版本和电池读数。只会复制到剪贴板。")
            Button(onClick = {
                copyText(app,recognitionReport(l,stats,config,app.versionLabel()))
                Toast.makeText(app,"识别报告已复制",Toast.LENGTH_SHORT).show()
            },modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text("复制识别报告") }
        }
    }
}
