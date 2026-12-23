package dev.voltlog.s25

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

internal val LEARNING_NOTE get() = tr(R.string.learning_note)
internal val Live.powerLabel get() = if (averageMs > 0) tr(R.string.power_average) else tr(R.string.power_live)
internal val Live.powerValue get() = if (watts != null) powerText(watts) else calibration.availability(false,calibration.withoutPower).label
internal val Live.hasMeter get() = raw.counter != null && (calibration.moving || calibration.counterActive) && !calibration.rejected
internal val Live.noHealthSource get() = soh == null && ma == null && !hasMeter &&
    calibration.availability(false,calibration.withoutPower) == Availability.ABSENT

internal fun recognitionRows(l: Live?, stats: CapacityStats): List<Pair<String,Availability>> {
    val profile = l?.calibration ?: Calibration()
    val signal = l?.session?.spans?.lastOrNull()?.signal
    val named = l != null && signal != null && (BrandCharging.named(Build.MANUFACTURER,signal) != null ||
        modeTitle(l.session) == tr(R.string.usb_connected))
    return listOf(
        tr(R.string.level) to profile.availability(l != null),
        tr(R.string.temperature) to profile.availability(l?.raw?.temp != null),
        tr(R.string.power) to profile.availability(l?.watts != null,profile.withoutPower),
        tr(R.string.charge) to profile.availability(l?.hasMeter == true),
        tr(R.string.battery_capacity) to if (stats.check) Availability.LEARNING else profile.availability(stats.design.mah != null),
        tr(R.string.health) to when {
            stats.health(l?.soh) != null -> Availability.READY
            l?.noHealthSource == true -> Availability.ABSENT
            else -> Availability.LEARNING
        },
        tr(R.string.charge_names) to if (l == null || l.raw.kind == 0 || l.session.span < 10000)
            Availability.LEARNING else profile.availability(named)
    )
}

// Strict allow-list. Never include extras, device name, debug reports or user labels.
internal fun recognitionReport(l: Live?, stats: CapacityStats, c: Config, version: String): String = buildString {
    appendLine(tr(R.string.report_title,version))
    appendLine(tr(R.string.report_model,Build.MODEL,Build.VERSION.RELEASE,Build.VERSION.SDK_INT))
    for ((title,status) in recognitionRows(l,stats)) appendLine("$title  ${status.label}")
    if (l == null) { appendLine(tr(R.string.report_none)); return@buildString }
    val r = l.raw
    val p = l.calibration
    appendLine(tr(R.string.report_level,r.reportedLevel,r.reportedScale,r.temp ?: "—",r.plugged,r.status))
    appendLine(tr(R.string.report_now,r.current ?: "—",p.scale(c).label,p.polarity(c).label,p.factor))
    appendLine("CHARGE_COUNTER = ${r.originalCounter ?: "—"} · ${p.unit.label} · " +
        when { p.rejected -> tr(R.string.unavailable); p.relative -> tr(R.string.only_changes); p.moving || p.counterActive -> tr(R.string.report_moving); else -> tr(R.string.unchecked) })
    appendLine("VOLTAGE = ${r.originalVoltage ?: "—"} · ${p.voltage.label}")
    appendLine(tr(R.string.report_capacity,stats.design.mah ?: "—",p.reference ?: "—",l.soh ?: "—"))
    appendLine(tr(R.string.report_power,l.powerLabel,l.powerValue,l.averageMs/1000))
    appendLine(tr(R.string.report_check,if (p.established) tr(R.string.passed) else tr(R.string.unchecked),c.scale.label,c.direction.label))
    appendLine(tr(R.string.report_votes,p.checks,p.into,p.out,p.observed/1000))
}

@Composable
fun RecognitionPage(app: VoltApp) {
    val live by app.live.collectAsStateWithLifecycle()
    val stats by app.capacity.collectAsStateWithLifecycle()
    val config by app.config.collectAsStateWithLifecycle()
    val l = live
    Page {
        Sheet {
            if (l == null) Hint(tr(R.string.monitoring_first))
            recognitionRows(l,stats).forEach { (label,status) ->
                PairLine(label,status.label,when (status) {
                    Availability.READY -> Mint
                    Availability.LEARNING -> Blue
                    Availability.ABSENT -> Dim
                })
            }
            if (l != null && l.averageMs > 0) Hint(tr(R.string.power_window,l.averageMs/1000))
            if (l?.calibration?.relative == true) Hint(tr(R.string.charge_relative))
            if (stats.check) Hint(tr(R.string.check_in_health),Amber)
            if (l?.raw?.kind == 0) Hint(tr(R.string.names_need_charger))
            if (recognitionRows(l,stats).any { it.second == Availability.LEARNING }) Help(tr(R.string.learning_why),tr(R.string.learning_help,LEARNING_NOTE,Availability.ABSENT.label))
        }
        Sheet {
            Hint(tr(R.string.report_note))
            Button(onClick = {
                copyText(app,recognitionReport(l,stats,config,app.versionLabel()))
                Toast.makeText(app,tr(R.string.report_copied),Toast.LENGTH_SHORT).show()
            },modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) { Text(tr(R.string.report_copy)) }
        }
    }
}
