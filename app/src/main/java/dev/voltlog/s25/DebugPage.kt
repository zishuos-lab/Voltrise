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
        appendLine(tr(R.string.debug_unit,v.scale(c).label,if (c.scale == Scale.AUTO) tr(R.string.automatic) else tr(R.string.manual)))
        appendLine(tr(R.string.debug_sign,v.polarity(c).label,if (c.direction == Polarity.AUTO) tr(R.string.automatic) else tr(R.string.manual)))
        appendLine(tr(R.string.debug_votes,v.into,v.out))
        appendLine(tr(R.string.debug_both,if (v.both) tr(R.string.debug_same) else tr(R.string.debug_differ)))
        appendLine(tr(R.string.debug_counter_sign,if (v.counterDirection == Polarity.AUTO) tr(R.string.unchecked) else v.counterDirection.label))
        appendLine(tr(R.string.debug_cross,if (v.counterChecked) tr(R.string.passed) else tr(R.string.unchecked)))
        append(tr(R.string.debug_ma,v.current(raw?.current,c)?.takeIf { v.trusted(c) }?.f(2) ?: "—"))
    }
    val details = report?.properties.orEmpty()
    val dumpText = dump?.let { "dumpsys battery  ·  ${stamp(it.at)}\n" + "Shell property #10 = ${it.shellHealth ?: tr(R.string.unavailable)}" + "\n${it.text}" }
    Page {
        Sheet {
            Title(tr(R.string.debug_snapshot))
            Hint(tr(R.string.debug_snapshot_note))
            PairLine(tr(R.string.debug_system),raw?.let { "${stamp(it.time)}  ·  ${it.reportedPercent}  ${it.statusLabel}" } ?: tr(R.string.debug_waiting))
            report?.monitor?.let { PairLine(tr(R.string.debug_level),it) }
            PairLine(tr(R.string.debug_counter),raw?.counterSource ?: tr(R.string.not_provided))
            PairLine(tr(R.string.debug_left),if (v.relative) tr(R.string.only_changes) else if (v.rejected) tr(R.string.unavailable) else raw?.counter?.let { "$it µAh" } ?: tr(R.string.not_provided))
            PairLine(tr(R.string.debug_now),raw?.current?.toString() ?: "—",Mint)
            PairLine(tr(R.string.debug_limit),raw?.limit?.let { "${it.f(2)} W" } ?: tr(R.string.not_provided))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = {
                    if (!frozen) { heldDump = freshDump; captured = cal }
                    frozen = !frozen
                },enabled = report != null) { Text(if (frozen) tr(R.string.debug_go_on) else tr(R.string.debug_freeze)) }
                OutlinedButton(onClick = {
                    frozen = false
                    refresh++
                    app.bridge.refreshDump()
                }) { Text(tr(R.string.debug_refresh)) }
            }
            Button(onClick = {
                val safeDetails = details.lineSequence().map {
                    if (it.startsWith("11  SERIAL_NUMBER")) tr(R.string.debug_serial) else it
                }.joinToString("\n")
                copyText(app,listOfNotNull(raw?.report(),report?.monitor?.let { tr(R.string.debug_level_line,it) },
                    calibration,"BatteryManager\n$safeDetails",dumpText)
                    .joinToString("\n\n"))
            },enabled = raw != null,modifier = Modifier.fillMaxWidth()) { Text(tr(R.string.debug_copy)) }
            Hint(tr(R.string.debug_copy_note),Amber)
        }
        Sheet {
            Title(tr(R.string.debug_check))
            RawText(calibration)
            Hint(tr(R.string.debug_check_note))
            Hint(tr(R.string.debug_raw_unit))
            Segments(Scale.entries.map { it.label },c.scale.ordinal) { app.configure(c.copy(scale = Scale.entries[it])) }
            Hint(tr(R.string.debug_raw_sign))
            Segments(Polarity.entries.map { it.label },c.direction.ordinal) { app.configure(c.copy(direction = Polarity.entries[it])) }
            Hint(tr(R.string.debug_manual_note))
            TextButton(onClick = {
                frozen = false
                app.learn(Calibration())
                app.configure(c.copy(scale = Scale.AUTO,direction = Polarity.AUTO))
            }) { Text(tr(R.string.debug_again)) }
        }
        Sheet {
            Title(tr(R.string.debug_broadcast))
            RawText(raw?.report() ?: tr(R.string.debug_no_broadcast))
        }
        Sheet {
            Title(tr(R.string.debug_properties))
            RawText(details)
            if (!frozen) Toggle(tr(R.string.debug_show_serial),showSerial) {
                report = null
                showSerial = it
            }
            Hint(tr(R.string.debug_properties_note))
        }
        Sheet {
            Title(tr(R.string.debug_shizuku))
            if (!link.ready) Hint(tr(R.string.debug_shizuku_off))
            else {
                problem?.let { Hint(it,Amber) }
                RawText(dumpText ?: tr(R.string.debug_dump_waiting))
                Hint(tr(R.string.debug_dump_note))
            }
        }
        savedPeak?.let { text ->
            Sheet {
                var expanded by remember { mutableStateOf(false) }
                Title(tr(R.string.debug_peak))
                Hint(text.lineSequence().take(2).joinToString("\n"))
                Row {
                    TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) tr(R.string.show_less) else tr(R.string.debug_expand)) }
                    TextButton(onClick = { copyText(app,text) }) { Text(tr(R.string.debug_copy_snapshot)) }
                }
                if (expanded) RawText(text)
            }
        }
        if (!app.prefs.getBoolean("privateLive",false)) Sheet {
            Title(tr(R.string.debug_lock))
            Hint(tr(R.string.debug_lock_note))
            Button(onClick = {
                app.prefs.edit().putBoolean("privateLive",true).apply()
                if (app.running.value) app.startService(android.content.Intent(app,CollectorService::class.java)
                    .setAction(CollectorService.PRIVATE_CHANNEL))
                refresh++
            }) { Text(tr(R.string.debug_lock_do)) }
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
    Title(tr(R.string.debug_map))
    Hint(tr(R.string.debug_map_note))
    c.rules.forEach { r ->
        HorizontalDivider()
        Hint("${r.key} = ${r.value}  →  ${r.mode.label}",Mint)
        TextButton(onClick = { app.configure(c.copy(rules = c.rules - r)) }) { Text(tr(R.string.debug_map_delete)) }
    }
    Box {
        OutlinedButton(onClick = { choosing = true },enabled = fields.isNotEmpty()) {
            Text(source?.let { "${it.first} = ${it.second}" } ?: tr(R.string.debug_map_choose))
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
    }) { Text(tr(R.string.debug_map_save)) }
}
