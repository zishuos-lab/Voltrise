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
internal fun nameChoices(brand: String, wireless: Boolean): List<Pair<String,String>> = when {
    brand.equals("samsung",true) -> if (wireless) listOf("无线充电器","快速无线充电器","超级快速无线充电器").map { it to it }
        else listOf("只写着“充电器已连接”" to "普通充电") +
            listOf("快速充电器","超级快速充电器","超级快速充电器 2.0","超级快速充电器 3.0").map { it to it }
    wireless -> listOf("无线充电","快速无线充电").map { it to it }
    else -> listOf("只写着“正在充电”" to "普通充电") + listOf("快速充电","超级快充","超级闪充").map { it to it }
}

@Composable
fun TypeQuestion(app: VoltApp, l: Live) {
    // Keep the dialog on the type it was opened for, even if the cable is pulled meanwhile.
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    val signal = BrandCharging.question(Build.MANUFACTURER,l.session,l.raw.direction > 0)
    if (signal != null) Sheet {
        Title(deviceText("你的手机管这种充电叫什么？"))
        Hint("第一次遇到这种充电方式。告诉我一次，以后就会自动显示。")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { open = signal.key }) { Text("去选择",fontSize = 16.sp) }
            TextButton(onClick = { app.teach(signal.key,"") }) { Text("不用了",fontSize = 16.sp) }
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
        title = { Text(deviceText("手机上写的是什么？"),fontSize = 20.sp,lineHeight = 28.sp) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Hint(if (Build.MANUFACTURER.equals("samsung",true)) "保持充电，打开系统「设置」里的「电池」，看充电器那一行写的字，然后回来选。"
                    else "保持充电，按一下电源键熄屏，再按亮，看锁屏上的字，然后回来选。")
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
                    label = { Text(deviceText("都不是，照着手机写")) })
                if (onDelete != null) TextButton(onClick = onDelete) { Text("删除这条，下次再问",color = Amber) }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(result) },enabled = result.isNotEmpty()) { Text("记住",fontSize = 16.sp) } },
        dismissButton = { TextButton(onClick = onClose) { Text("取消",fontSize = 16.sp) } })
}

@Composable
fun NamesPage(app: VoltApp) {
    val names = BrandCharging.learned
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    Page {
        if (names.isEmpty()) Sheet { Hint("还没有记住的名称。遇到没见过的充电方式时，首页会问一次。") }
        else Group {
            names.entries.sortedByDescending { it.value.at }.forEachIndexed { i,(key,v) ->
                if (i > 0) RowDivider()
                SettingRow(Symbol.PLUG,v.name.ifEmpty { "未填写名称" },
                    (if (ChargerSignal.isWireless(key)) "无线" else "有线") + " · " + stamp(v.at,"M 月 d 日 HH:mm")) { editing = key }
            }
        }
        Box(Modifier.padding(horizontal = 19.dp)) {
            Help("选错了怎么办？",deviceText("点开那一条，重新选择或删除。改名后，同一种充电方式的记录会一起更新。有些手机不会告诉应用具体的充电类型，这时只显示“有线充电”或“无线充电”。"))
        }
    }
    editing?.let { key -> NameDialog(key,names[key]?.name?.ifEmpty { null },
        onSave = { app.teach(key,it); editing = null },
        onDelete = { app.forget(key); editing = null },onClose = { editing = null }) }
}
