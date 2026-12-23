package dev.voltlog.s25

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun BackupPage(app: VoltApp) {
    val desk = app.backup
    val s by desk.state.collectAsStateWithLifecycle()
    // A neutral type keeps the file name as it is and never greys the file out when picking it.
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        if (it != null) desk.save(it)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) desk.open(it) }
    val context = androidx.compose.ui.platform.LocalContext.current
    fun launch(action: () -> Unit) {
        runCatching(action).onFailure {
            android.widget.Toast.makeText(context,tr(R.string.no_file_manager),android.widget.Toast.LENGTH_LONG).show()
        }
    }
    Page {
        if (s.busy != null || s.message != null) Sheet(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(s.busy ?: s.message.orEmpty(),fontSize = 16.sp,lineHeight = 23.sp,
                color = if (s.failed) Amber else White)
            if (s.busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Sheet {
            Title(tr(R.string.export_title))
            Hint(tr(R.string.export_note))
            Button(enabled = s.busy == null,modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),onClick = {
                launch { save.launch(tr(R.string.export_file,stamp(System.currentTimeMillis(),"yyyy-MM-dd"))) }
            }) { Text(tr(R.string.export_do),fontSize = 16.sp) }
        }
        Sheet {
            Title(tr(R.string.import_title))
            Hint(tr(R.string.import_note))
            OutlinedButton(enabled = s.busy == null,modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),onClick = {
                launch { open.launch(arrayOf("*/*")) }
            }) { Text(tr(R.string.choose_file),fontSize = 16.sp) }
        }
        Box(Modifier.padding(horizontal = 19.dp)) {
            Help(tr(R.string.file_help),tr(R.string.file_help_text))
        }
    }
    s.pending?.let { ImportDialog(it,desk::add,desk::cancel) }
}

@Composable
private fun ImportDialog(file: BackupFile, add: (Boolean) -> Unit, close: () -> Unit) {
    // Two phones of the same model look alike in the file, so only the user can tell.
    val ask = file.model == Build.MODEL && file.brand.equals(Build.MANUFACTURER,true)
    var same by rememberSaveable(file.model) { mutableStateOf(if (ask) null else false) }
    val first = file.sessions.minOfOrNull { it.start } ?: file.points.first().time
    val last = file.sessions.maxOfOrNull { it.last } ?: file.points.last().time
    AlertDialog(onDismissRequest = close,containerColor = Panel,
        title = { Text(tr(R.string.import_question),fontSize = 20.sp,lineHeight = 28.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PairLine(tr(R.string.import_from),file.model.ifEmpty { tr(R.string.unknown_device) })
                PairLine(tr(R.string.charges),tr(R.string.times,file.charges))
                PairLine(tr(R.string.period),stamp(first,"yyyy/MM/dd") + " – " + stamp(last,"yyyy/MM/dd"))
                if (ask) {
                    Text(tr(R.string.import_whose),fontSize = 16.sp,color = White)
                    for ((label,value) in listOf(tr(R.string.import_this) to true,tr(R.string.import_other) to false)) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = same == value,role = Role.RadioButton) { same = value },
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = same == value,onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(label,fontSize = 16.sp,color = White)
                        }
                    }
                }
                if (same != true) Hint(tr(R.string.import_other_note))
            }
        },
        confirmButton = { TextButton(enabled = same != null,onClick = { same?.let(add) }) { Text(tr(R.string.import_do),fontSize = 16.sp) } },
        dismissButton = { TextButton(onClick = close) { Text(tr(R.string.cancel),fontSize = 16.sp) } })
}
