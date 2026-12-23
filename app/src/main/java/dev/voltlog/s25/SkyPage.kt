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
        Title(tr(R.string.sky_card))
        Hint(if (phone) tr(R.string.sky_card_phone)
            else tr(R.string.sky_card_other))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp),verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { host.startSky() }) { Text(tr(R.string.sky_on),fontSize = 16.sp) }
            TextButton(onClick = { host.app.sky.turnOff() }) { Text(tr(R.string.no_thanks),fontSize = 16.sp) }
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
                Toggle(tr(R.string.sky_switch),s.on,Symbol.SKY) { if (it) host.startSky() else sky.turnOff() }
            }
        }
        if (s.on) {
            Sheet {
                val w = s.weather?.takeIf { it.usable(System.currentTimeMillis()) }
                Title(if (w != null) (if (s.widget != null && s.trouble == null) tr(R.string.sky_phone) else s.place?.name ?: tr(R.string.sky_here)) + " · " + w.text
                    else if (s.busy) tr(R.string.sky_loading) else tr(R.string.sky_none))
                s.trouble?.let { Hint(it.text,Amber) }
                w?.let { Hint("${tr(R.string.sky_updated)} " + stamp(it.at,"HH:mm")) }
            }
            Group {
                if (phone) {
                    SettingRow(Symbol.SKY,tr(R.string.sky_follow_phone),if (s.widget != null) tr(R.string.in_use) else tr(R.string.sky_same)) {
                        if (s.widget != null) scope.launch { sky.refresh(true) } else host.linkPhone()
                    }
                    RowDivider()
                }
                SettingRow(Symbol.SKY,tr(R.string.sky_use_here),when {
                    s.place != null || s.widget != null -> null
                    sky.canLocate() -> tr(R.string.in_use)
                    else -> tr(R.string.sky_allow_here)
                }) { host.locateSky() }
            }
            Sheet {
                Title(s.place?.let { tr(R.string.city_chosen,it.name) } ?: tr(R.string.city_choose))
                OutlinedTextField(text,{ text = it.take(30) },Modifier.fillMaxWidth(),singleLine = true,
                    label = { Text(tr(R.string.city_field)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { search() }))
                Button(onClick = search,enabled = text.isNotBlank() && !searching) {
                    Text(if (searching) tr(R.string.searching) else tr(R.string.search),fontSize = 16.sp)
                }
                if (failed) Hint(tr(R.string.sky_offline),Amber)
                if (found?.isEmpty() == true) Hint(tr(R.string.city_none),Amber)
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
            Help(tr(R.string.sky_help),tr(R.string.sky_help_text))
        }
        Group {
            SettingRow(Symbol.INFO,tr(R.string.sky_source),"Open-Meteo.com · CC BY 4.0") {
                runCatching { host.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://open-meteo.com/"))) }
            }
        }
    }
}
