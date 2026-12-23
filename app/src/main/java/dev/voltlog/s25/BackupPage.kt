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
            android.widget.Toast.makeText(context,"没有找到系统的文件管理",android.widget.Toast.LENGTH_LONG).show()
        }
    }
    Page {
        if (s.busy != null || s.message != null) Sheet(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(deviceText(s.busy ?: s.message.orEmpty()),fontSize = 16.sp,lineHeight = 23.sp,
                color = if (s.failed) Amber else White)
            if (s.busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        Sheet {
            Title("导出记录")
            Hint(deviceText("把所有充电记录和最近 30 天的曲线存成一个文件。换手机、恢复出厂设置或卸载前，先存一份。"))
            Button(enabled = s.busy == null,modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),onClick = {
                launch { save.launch("Voltrise记录-${stamp(System.currentTimeMillis(),"yyyy-MM-dd")}.voltrise") }
            }) { Text("导出",fontSize = 16.sp) }
        }
        Sheet {
            Title("导入记录")
            Hint("选择以前导出的文件。现有的记录不会被删除或覆盖。")
            OutlinedButton(enabled = s.busy == null,modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),onClick = {
                launch { open.launch(arrayOf("*/*")) }
            }) { Text("选择文件",fontSize = 16.sp) }
        }
        Box(Modifier.padding(horizontal = 19.dp)) {
            Help("文件里有什么？",deviceText("有电量、温度、屏幕亮灭、充电时间等记录，还有手机型号、你填写的电池容量和充电名称。没有位置、账号和密码。\n\n文件没有加密，请存在自己信得过的地方。存在这台手机里的文件，恢复出厂设置时也会被删掉，换机前记得发到别处。"))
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
        title = { Text("导入这些记录？",fontSize = 20.sp,lineHeight = 28.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = Arrangement.spacedBy(10.dp)) {
                PairLine("来自",file.model.ifEmpty { "未知设备" })
                PairLine("充电记录","${file.charges} 次")
                PairLine("时间",stamp(first,"yyyy/MM/dd") + " – " + stamp(last,"yyyy/MM/dd"))
                if (ask) {
                    Text(deviceText("这是哪台手机的记录？"),fontSize = 16.sp,color = White)
                    for ((label,value) in listOf("就是这台手机" to true,"另一台同型号的手机" to false)) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .selectable(selected = same == value,role = Role.RadioButton) { same = value },
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = same == value,onClick = null)
                            Spacer(Modifier.width(12.dp))
                            Text(deviceText(label),fontSize = 16.sp,color = White)
                        }
                    }
                }
                if (same != true) Hint(deviceText("另一台手机的电池不一样，所以它的健康度和最高充电功率不会算进来。"))
            }
        },
        confirmButton = { TextButton(enabled = same != null,onClick = { same?.let(add) }) { Text("导入",fontSize = 16.sp) } },
        dismissButton = { TextButton(onClick = close) { Text("取消",fontSize = 16.sp) } })
}
