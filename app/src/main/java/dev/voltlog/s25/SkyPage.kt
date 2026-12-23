package dev.voltlog.s25

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun SkyCard(host: BatteryActivity) {
    val s by host.app.sky.state.collectAsStateWithLifecycle()
    if (s.asked || s.on) return
    val phone = remember { host.app.sky.phone.available() }
    Sheet {
        Title("让风景跟着天气变")
        Hint(if (phone) deviceText("跟你手机天气应用显示的一样。接下来系统会问要不要允许使用小组件，选允许就行。")
            else "外面下雨，图里也下雨。查天气要用到大致位置，不想给也可以自己选城市。")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { host.startSky() }) { Text("开启",fontSize = 16.sp) }
            TextButton(onClick = { host.app.sky.turnOff() }) { Text("不用了",fontSize = 16.sp) }
        }
    }
}

@Composable
fun SkyPage(host: BatteryActivity) {
    val sky = host.app.sky
    val s by sky.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val phone = remember { sky.phone.available() }
    var text by rememberSaveable { mutableStateOf("") }
    var found by remember { mutableStateOf<List<Place>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { sky.refresh() }
    val search: () -> Unit = {
        if (text.isNotBlank() && !searching) scope.launch {
            searching = true
            failed = false
            found = try { sky.search(text) } catch (e: CancellationException) { throw e }
                catch (e: Exception) { failed = true; null }
            searching = false
        }
    }
    Page {
        Group {
            Box(Modifier.padding(horizontal = 19.dp)) {
                Toggle("风景跟随天气",s.on,Symbol.SKY) { if (it) host.startSky() else sky.turnOff() }
            }
        }
        if (s.on) {
            Sheet {
                val w = s.weather?.takeIf { it.usable(System.currentTimeMillis()) }
                Title(if (w != null) (if (s.widget != null && s.trouble == null) deviceText("手机天气") else s.place?.name ?: "当前位置") + " · " + w.text
                    else if (s.busy) "正在查天气…" else "还没有查到天气")
                s.trouble?.let { Hint(deviceText(it.text),Amber) }
                w?.let { Hint("更新于 " + stamp(it.at,"HH:mm")) }
            }
            Group {
                if (phone) {
                    SettingRow(Symbol.SKY,deviceText("跟随手机天气"),if (s.widget != null) "正在使用" else deviceText("跟手机天气应用显示的一样")) {
                        if (s.widget != null) scope.launch { sky.refresh(true) } else host.linkPhone()
                    }
                    RowDivider()
                }
                SettingRow(Symbol.SKY,"使用当前位置",when {
                    s.place != null || s.widget != null -> null
                    sky.canLocate() -> "正在使用"
                    else -> "点这里允许定位"
                }) { host.locateSky() }
            }
            Sheet {
                Title(s.place?.let { "已选城市：${it.name}" } ?: "手动选择城市")
                OutlinedTextField(text,{ text = it.take(30) },Modifier.fillMaxWidth(),singleLine = true,
                    label = { Text("输入城市名，例如 北京") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }))
                Button(onClick = search,enabled = text.isNotBlank() && !searching) {
                    Text(if (searching) "正在查找…" else "查找",fontSize = 16.sp)
                }
                if (failed) Hint("暂时连不上天气服务，请稍后再试。",Amber)
                if (found?.isEmpty() == true) Hint("没有找到，换个写法试试，比如只写市名。",Amber)
                found?.forEach { p ->
                    Column(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable {
                        sky.choose(p)
                        found = null
                        text = ""
                        scope.launch { sky.refresh(true) }
                    }.padding(vertical = 6.dp),verticalArrangement = Arrangement.Center) {
                        Text(p.name,fontSize = 17.sp,color = White)
                        if (p.area.isNotEmpty()) Hint(p.area)
                    }
                }
            }
        }
        Box(Modifier.padding(horizontal = 19.dp)) {
            Help("会用到哪些数据？",deviceText("「跟随手机天气」只读取手机天气小组件上的文字，不用定位。没有读到时，才会用下面的方式查。\n\n其他方式只在打开应用时查天气，最多约半小时一次。会把大致位置（精确到约 10 公里）或你输入的城市名发给天气服务 Open-Meteo。电池记录不会上传。关闭这个功能后，应用不会联网。"))
        }
        Group {
            SettingRow(Symbol.INFO,"天气数据来源","Open-Meteo.com · CC BY 4.0") {
                runCatching { host.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://open-meteo.com/"))) }
            }
        }
    }
}
