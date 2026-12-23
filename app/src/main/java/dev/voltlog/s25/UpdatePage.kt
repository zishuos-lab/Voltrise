package dev.voltlog.s25

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch

@Composable
private fun Wide(label: String,enabled: Boolean = true,action: () -> Unit) =
    Button(onClick = action,enabled = enabled,modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Text(label,fontSize = 17.sp,fontWeight = FontWeight.SemiBold)
    }

// One button at a time, for people who have never installed anything by hand.
@Composable
fun UpdatePage(host: BatteryActivity) {
    val desk = host.app.updates
    val s by desk.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    var auto by remember { mutableStateOf(desk.auto) }
    // Back from the system settings with the switch on, the download starts by itself.
    var asking by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(asking,host.installs) {
        if (asking && host.installs) { asking = false; desk.download() }
    }
    // The system's question can only appear while this page is in front.
    LaunchedEffect(s.step,owner) {
        if (s.step == UpdateStep.READY) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { if (desk.wanted) desk.install() }
    }
    val r = s.release
    Page {
        Sheet {
            if (r == null) {
                Title(if (s.checked) tr(R.string.update_latest) else tr(R.string.update_current,host.app.versionLabel()))
                if (s.checked) Hint(tr(R.string.update_current,host.app.versionLabel()))
                s.trouble?.let { Hint(tr(it),Amber) }
                if (s.step == UpdateStep.CHECKING) LinearProgressIndicator(Modifier.fillMaxWidth())
                Wide(if (s.step == UpdateStep.CHECKING) tr(R.string.update_checking) else tr(R.string.update_check),s.step == UpdateStep.IDLE) {
                    scope.launch { desk.check(true) }
                }
            } else {
                Text(tr(R.string.update_found,r.version),fontSize = 20.sp,lineHeight = 27.sp,fontWeight = FontWeight.Bold)
                Hint(r.megabytes?.let { tr(R.string.update_size,it,host.app.versionLabel()) } ?: tr(R.string.update_current,host.app.versionLabel()))
                s.trouble?.let { Hint(tr(it),Amber) }
                when {
                    s.step == UpdateStep.LOADING -> {
                        Text(tr(R.string.update_loading,s.percent),fontSize = 16.sp)
                        LinearProgressIndicator({ s.percent/100f },Modifier.fillMaxWidth())
                    }
                    s.step == UpdateStep.READY -> {
                        Hint(tr(R.string.update_ready))
                        Wide(tr(R.string.update_install)) { desk.install() }
                    }
                    !host.installs -> {
                        Text(tr(R.string.update_allow),fontSize = 16.sp,lineHeight = 23.sp)
                        Wide(tr(R.string.update_allow_button)) { asking = true; host.installSettings() }
                    }
                    else -> Wide(tr(R.string.update_button),s.step == UpdateStep.IDLE) { desk.download() }
                }
            }
        }
        // Also the way out when the app itself cannot fetch the new version.
        if (r != null || s.trouble != null) Group {
            SettingRow(Symbol.GLOBE,tr(R.string.update_page),tr(R.string.update_page_note)) { host.browse(DOWNLOAD_PAGE) }
        }
        Group {
            Box(Modifier.padding(horizontal = 19.dp)) {
                Toggle(tr(R.string.update_auto),auto,Symbol.UPDATE) { desk.auto = it; auto = it }
            }
        }
        Box(Modifier.padding(horizontal = 19.dp)) { Hint(tr(R.string.update_auto_note)) }
    }
}
