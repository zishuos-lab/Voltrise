package dev.voltlog.s25

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun CapacityRow(app: VoltApp, prompt: String? = null) {
    val design by app.design.collectAsStateWithLifecycle()
    val stats by app.capacity.collectAsStateWithLifecycle()
    var edit by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { edit = true }) {
        if (prompt != null) Text(prompt,fontSize = 21.sp,lineHeight = 30.sp,
            fontWeight = FontWeight.SemiBold,color = if (design.mah == null) Blue else Amber)
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp),verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr(R.string.capacity_design),fontSize = 15.sp,color = Dim)
                if (design.mah != null) Hint(if (design.manual) tr(R.string.capacity_yours) else tr(R.string.capacity_auto))
            }
            Text(design.label ?: tr(R.string.capacity_enter),fontSize = 16.sp,color = Blue)
            Chevron()
        }
    }
    if (edit) {
        var input by rememberSaveable { mutableStateOf(design.mah?.toString().orEmpty()) }
        val value = parseCapacity(input)
        val invalid = input.isNotEmpty() && value == null
        AlertDialog(onDismissRequest = { edit = false },containerColor = Panel,
            title = { Text(tr(R.string.capacity_title),fontSize = 20.sp) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Hint(tr(R.string.capacity_where))
                    stats.reference?.let {
                        val rounded = ((it+50)/100)*100
                        Hint(tr(R.string.capacity_measured,String.format(java.util.Locale.US,"%,d",rounded)),Blue)
                    }
                    OutlinedTextField(input,{ input = it },Modifier.fillMaxWidth(),
                        label = { Text(tr(R.string.capacity_field)) },singleLine = true,isError = invalid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Hint(tr(R.string.capacity_range,designRange.first,designRange.last),if (invalid) Amber else Dim)
                    if (design.manual) TextButton(onClick = { app.setDesign(null); edit = false }) {
                        Text(tr(R.string.capacity_reset),fontSize = 16.sp)
                    }
                }
            },
            confirmButton = { TextButton(enabled = value != null,onClick = {
                if (value != null) { app.setDesign(value); edit = false }
            }) { Text(tr(R.string.save),fontSize = 16.sp) } },
            dismissButton = { TextButton(onClick = { edit = false }) { Text(tr(R.string.cancel),fontSize = 16.sp) } })
    }
}
