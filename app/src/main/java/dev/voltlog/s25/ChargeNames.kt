package dev.voltlog.s25

import android.os.Build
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Shown text to saved name. These are things to look for on the phone, not claims about a brand.
internal fun nameChoices(brand: String, wireless: Boolean): List<Pair<String,String>> {
    fun named(vararg p: Preset) = p.map { it.label to it.label }
    return when {
        brand.equals("samsung",true) -> if (wireless) named(Preset.PAD,Preset.PAD_FAST,Preset.PAD_SUPER)
            else listOf(tr(R.string.only_connected) to Preset.PLAIN.label) + named(Preset.FAST,Preset.SUPER,Preset.SUPER2,Preset.SUPER3)
        wireless -> named(Preset.AIR,Preset.AIR_FAST)
        else -> listOf(tr(R.string.only_charging) to Preset.PLAIN.label) + named(Preset.QUICK,Preset.RAPID,Preset.FLASH)
    }
}

@Composable
fun TypeQuestion(app: VoltApp, l: Live) {
    // Keep the dialog on the type it was opened for, even if the cable is pulled meanwhile.
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val signal = BrandCharging.question(Build.MANUFACTURER,l.session,l.raw.direction > 0)
    if (signal != null) Sheet {
        Title(tr(R.string.name_question))
        Hint(tr(R.string.name_question_note))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { open = signal.key }) { Text(tr(R.string.choose),fontSize = 16.sp) }
            TextButton(onClick = { app.teach(signal.key,"") }) { Text(tr(R.string.no_thanks),fontSize = 16.sp) }
        }
    }
    open?.let { key -> NameDialog(key,null,onSave = { app.teach(key,it); open = null },onClose = { open = null }) }
}

@Composable
fun NameDialog(key: String, old: String?, onSave: (String) -> Unit, onDelete: (() -> Unit)? = null, onClose: () -> Unit) {
    val choices = remember(key) { nameChoices(Build.MANUFACTURER,ChargerSignal.isWireless(key)) }
    val listed = choices.any { it.second == old }
    var picked by rememberSaveable(key) { mutableStateOf(old.takeIf { listed }) }
    var typed by rememberSaveable(key) { mutableStateOf(if (listed) "" else old.orEmpty()) }
    val result = cleanName(typed).ifEmpty { picked.orEmpty() }
    AlertDialog(onDismissRequest = onClose,containerColor = Panel,
        title = { Text(tr(R.string.name_title),fontSize = 20.sp,lineHeight = 28.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Hint(if (Build.MANUFACTURER.equals("samsung",true)) tr(R.string.name_where_samsung)
                    else tr(R.string.name_where))
                Spacer(Modifier.height(6.dp))
                for ((label,name) in choices) {
                    val on = typed.isBlank() && picked == name
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp)
                        .selectable(selected = on,role = Role.RadioButton) { picked = name; typed = "" },
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = on,onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(label,fontSize = 17.sp,lineHeight = 23.sp,color = White)
                    }
                }
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(typed,{ typed = it.take(MAX_NAME) },Modifier.fillMaxWidth(),singleLine = true,
                    label = { Text(tr(R.string.name_other)) })
                if (onDelete != null) TextButton(onClick = onDelete) { Text(tr(R.string.name_delete),color = Amber) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(result) },enabled = result.isNotEmpty()) { Text(tr(R.string.remember),fontSize = 16.sp) } },
        dismissButton = { TextButton(onClick = onClose) { Text(tr(R.string.cancel),fontSize = 16.sp) } })
}

@Composable
fun NamesPage(app: VoltApp) {
    val names = BrandCharging.learned
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    Page {
        if (names.isEmpty()) Sheet { Hint(tr(R.string.names_empty)) }
        else Group {
            names.entries.sortedByDescending { it.value.at }.forEachIndexed { i,(key,v) ->
                if (i > 0) RowDivider()
                SettingRow(Symbol.PLUG,Preset.shown(v.name).ifEmpty { tr(R.string.name_none) },
                    (if (ChargerSignal.isWireless(key)) tr(R.string.wireless) else tr(R.string.wired)) + " · " + dayStamp(v.at) + " " + stamp(v.at,"HH:mm")) { editing = key }
            }
        }
        Box(Modifier.padding(horizontal = 19.dp)) {
            Help(tr(R.string.name_wrong),tr(R.string.name_wrong_text))
        }
    }
    editing?.let { key -> NameDialog(key,names[key]?.name?.ifEmpty { null }?.let(Preset::shown),
        onSave = { app.teach(key,it); editing = null },
        onDelete = { app.forget(key); editing = null },onClose = { editing = null }) }
}
